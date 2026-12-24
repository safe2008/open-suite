package opensuite.web;

import opensuite.core.PrivateFiles;
import opensuite.core.ProjectOptions;
import opensuite.core.Debug;
import opensuite.core.SuiteContext;
import opensuite.proxy.ProxyListener;
import opensuite.proxy.ProxyOption;
import opensuite.proxy.ProxyServer;
import opensuite.repeater.RepeaterSession;
import opensuite.target.LiveSiteMap;
import opensuite.ui.StateIO;

import java.io.File;
import java.io.IOException;
import java.nio.file.Path;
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
    private final ProxyServer proxy;
    private final Interceptor interceptor;
    private final RepeaterSession repeater;
    /** Here before the project is opened, which hands it the saved history. */
    private final LiveSiteMap siteMap = new LiveSiteMap(ctx);
    private final ScheduledExecutorService autosave = Executors.newSingleThreadScheduledExecutor(
            Thread.ofPlatform().daemon().name("web-autosave").factory());
    private boolean closed;

    /**
     * Open {@code project}, making it if it is not there, and start the proxy.
     *
     * @param home      the folder of the certificate authority and of a temporary project's traffic
     * @param project   the project file, or null for a temporary project that is gone when the session closes
     * @param proxyPort the port the proxy listens on; the next free one is taken when it is in use
     */
    public WebSession(Path home, File project, int proxyPort) throws Exception {
        PrivateFiles.ensureDirectory(home);
        boolean ready = false;
        try {
            openProject(home, project);
            proxy = new ProxyServer(ctx, home.resolve("ca"));
            applySettings();
            ctx.addScopeListener(this::applySettings);
            interceptor = new Interceptor(proxy, ctx.settings());
            repeater = new RepeaterSession(ctx);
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
    private void applySettings() {
        ProxyOption.applyAll(ctx.settings(), proxy);
        proxy.unpackGzip = ctx.settings().getBool("http.unpackGzip", true);
        // With no scope, "do not record what is out of scope" would record nothing.
        proxy.logOutOfScope = ctx.scope().isEmpty() || ProjectOptions.logOutOfScope(ctx.settings());
    }

    public SuiteContext context() { return ctx; }

    public ProxyServer proxy() { return proxy; }

    /** The messages held for the user, and whether any are. */
    Interceptor interceptor() { return interceptor; }

    public RepeaterSession repeater() { return repeater; }

    LiveSiteMap siteMap() { return siteMap; }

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
