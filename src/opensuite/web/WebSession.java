package opensuite.web;

import opensuite.core.HttpMode;
import opensuite.core.HttpMessage;
import opensuite.core.HttpService;
import opensuite.core.PrivateFiles;
import opensuite.core.ProjectOptions;
import opensuite.core.Debug;
import opensuite.core.Issue;
import opensuite.core.LogEntry;
import opensuite.core.MessageStore;
import opensuite.core.ScanTask;
import opensuite.core.SuiteContext;
import opensuite.engine.LiveTasks;
import opensuite.engine.ScanRunner;
import opensuite.proxy.ProxyListener;
import opensuite.proxy.ProxyOption;
import opensuite.proxy.ProxyServer;
import opensuite.repeater.RepeaterSession;
import opensuite.target.LiveSiteMap;
import opensuite.ui.StateIO;

import java.io.File;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * The one working session of the Web App: the Core with a project open and the proxy running, and no window.
 * Every browser tab sees this same session.
 */
public final class WebSession implements AutoCloseable {

    private static final int AUTOSAVE_SECONDS = 30;

    private final SuiteContext ctx = new SuiteContext();
    private final Path home;
    private final ProxyServer proxy;
    private final Interceptor interceptor;
    private final RepeaterSession repeater;
    /** Here before the project is opened, which hands it the saved history. */
    private final LiveSiteMap siteMap = new LiveSiteMap(ctx);
    private final ScheduledExecutorService autosave = Executors.newSingleThreadScheduledExecutor(
            Thread.ofPlatform().daemon().name("web-autosave").factory());
    private final ScanRunner scans = new ScanRunner(ctx);
    /** The crawl and the audit of the proxy's traffic, or null until they are started. */
    private volatile LiveTasks live;
    private boolean closed;

    /**
     * Open {@code project}, making it if it is not there, and start the proxy.
     *
     * @param home      the folder of the certificate authority and of a temporary project's traffic
     * @param project   the project file, or null for a temporary project that is gone when the session closes
     * @param proxyPort the port the proxy listens on; the next free one is taken when it is in use
     */
    public WebSession(Path home, File project, int proxyPort) throws Exception {
        this.home = home;
        PrivateFiles.ensureDirectory(home);
        boolean ready = false;
        try {
            openProject(home, project);
            proxy = new ProxyServer(ctx, home.resolve("ca"));
            applySettings();
            ctx.addScopeListener(this::applySettings);
            interceptor = new Interceptor(proxy, ctx.settings());
            repeater = new RepeaterSession(ctx);
            // What an agent asks of these tools reaches them as it does in the desktop's windows.
            ctx.setInterceptSwitch(on -> { interceptor.hold(on); return on; });
            ctx.registerSink("repeater", new SuiteContext.MessageSink() {
                @Override public void receive(HttpService service, HttpMessage request, HttpMessage response, String caption) {
                    receive(service, request, response, caption, null);
                }

                @Override public void receive(HttpService service, HttpMessage request, HttpMessage response, String caption, HttpMode mode) {
                    long id = repeater.add(service, request.raw());
                    // The version is chosen when it is sent, so the name says which was meant.
                    if (caption != null) repeater.rename(id, mode == HttpMode.HTTP_2 ? caption + " (HTTP/2)" : caption);
                }
            });
            proxy.listeners().get(0).port = proxyPort;
            proxy.startAll();
            ctx.setProxyPort(proxyPort());
            autosave.scheduleWithFixedDelay(() -> StateIO.autosave(ctx), AUTOSAVE_SECONDS, AUTOSAVE_SECONDS, TimeUnit.SECONDS);
            ready = true;
        } finally {
            if (!ready) release();
        }
    }

    private void openProject(Path home, File project) throws Exception {
        if (project == null) {
            ctx.store().useDiskStore(home.resolve("traffic"));
            ctx.wsStore().useDiskStore(home.resolve("ws-traffic"));
            return;
        }
        if (project.exists()) StateIO.restore(ctx, project);
        else StateIO.bindNew(ctx, project, StateIO.SaveOptions.fromSettings(ctx));
        ctx.setProjectFile(project);
    }

    /** The project's own proxy settings, as the desktop's Proxy tool applies them. */
    void applySettings() {
        ProxyOption.applyAll(ctx.settings(), proxy);
        proxy.unpackGzip = ctx.settings().getBool("http.unpackGzip", true);
        // With no scope, "do not record what is out of scope" would record nothing.
        proxy.logOutOfScope = ctx.scope().isEmpty() || ProjectOptions.logOutOfScope(ctx.settings());
    }

    public SuiteContext context() { return ctx; }

    public ProxyServer proxy() { return proxy; }

    /** Where Open Suite keeps what is not the project's. */
    Path home() { return home; }

    /** The messages held for the user, and whether any are. */
    Interceptor interceptor() { return interceptor; }

    public RepeaterSession repeater() { return repeater; }

    LiveSiteMap siteMap() { return siteMap; }

    ScanRunner scans() { return scans; }

    /** Start the two live tasks, and with them the scan engine when it is installed. */
    public synchronized void startLiveTasks() {
        if (live != null || closed) return;
        LiveTasks tasks = new LiveTasks(ctx, () -> { LiveTasks l = live; if (l != null) l.showCrawled(); });
        live = tasks;
        ctx.store().addListener(new MessageStore.Listener() {
            @Override public void entryAdded(LogEntry e) { if (e.tool().equals("proxy")) tasks.count(e); }
            @Override public void entryUpdated(LogEntry e) { }
            @Override public void reloaded(List<LogEntry> all) { }
        });
        ctx.addIssueListener(new SuiteContext.IssueListener() {
            @Override public void issueAdded(Issue i) { tasks.showIssues(ctx.issues()); }
            @Override public void issueUpdated(Issue i) { }
            @Override public void issuesReloaded() { tasks.showIssues(ctx.issues()); }
        });
        tasks.showIssues(ctx.issues());
    }

    /** Pause a task or set it running again. */
    void setRunning(ScanTask task, boolean on) {
        LiveTasks l = live;
        if (l != null) { l.setRunning(task, on); return; }
        task.setState(on ? ScanTask.State.RUNNING : ScanTask.State.PAUSED);
        ctx.taskChanged(task);
    }

    /** Stop a task and take it off the Dashboard. The issues it found stay. */
    void remove(ScanTask task) {
        task.cancel();
        LiveTasks l = live;
        if (l != null) l.switchWork(task, false);
        scans.forget(task);
        ctx.removeTask(task);
    }

    /** The port the proxy is listening on, or -1 when it could not start. */
    public int proxyPort() {
        for (ProxyListener l : proxy.listeners()) if (l.running) return l.port;
        return -1;
    }

    /** Save the project and stop. The project can be opened elsewhere once this returns. */
    @Override public synchronized void close() throws IOException {
        if (closed) return;
        closed = true;
        interceptor.hold(false);   // before the proxy stops, so nothing arriving meanwhile is held with nobody to release it
        repeater.close();
        for (ScanTask task : ctx.tasks()) {
            task.cancel();
            if (live != null) live.switchWork(task, false);
        }
        proxy.stopAll();
        try {
            if (ctx.projectFile() != null) StateIO.save(ctx, ctx.projectFile());
        } finally {
            release();
        }
    }

    private void release() {
        autosave.shutdownNow();
        siteMap.close();
        try { StateIO.closeProject(ctx); }
        catch (RuntimeException e) { Debug.error("could not put the user's own settings back", e); }
        ctx.store().closeStore();
        ctx.wsStore().closeStore();
        ctx.holdProject(null);
    }
}
