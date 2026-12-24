package opensuite.repeater;

import opensuite.core.Debug;
import opensuite.core.HttpClient;
import opensuite.core.HttpMode;
import opensuite.core.HttpService;
import opensuite.core.SuiteContext;
import opensuite.repeater.RepeaterTool.GroupState;
import opensuite.repeater.RepeaterTool.Snapshot;
import opensuite.repeater.RepeaterTool.TabState;

import java.io.Serializable;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * Repeater without a window: the project's tabs, and sending them. It reads and writes the state {@link RepeaterTool}
 * keeps in a project, so a project's tabs are the same in either front end. What only the desktop shows, WebSocket
 * tabs, is carried along untouched.
 *
 * <p>The state is handed to the context as that of a tool that is not registered, after every change, which is what a
 * saved project then holds.
 */
public final class RepeaterSession implements AutoCloseable {

    private static final String TOOL = "repeater";

    /** The colours a group of tabs can have. */
    static final int[] GROUP_RGB = {
            0xDDDDFB, 0xFBD9D9, 0xFBE2CC, 0xD2EED2, 0xDBE7FB, 0xCDF1F6, 0xF8D8F2, 0xB9B9B9,
            0x8E8EEE, 0xE66278, 0xE69E48, 0x5DB65D, 0x6A8DCE, 0x5DC4D4, 0xD66898};

    /** What is remembered of a tab's sends, while the program runs. */
    private static final int MOST_SENDS = 100;
    private static final long MOST_SENT_BYTES = 64L << 20;

    /** Told, on any thread, when anything shown of a tab changes. */
    public interface Listener { void tabsChanged(); }

    /**
     * A request tab as it stands. The revision moves whenever the request is replaced, and the answers whenever the
     * response is. {@code send} of {@code sends} is the one shown, counted from 1, and 0 when nothing was sent;
     * {@code edited} says the request is no longer that one, and {@code group} is empty for a tab in none.
     */
    public record Tab(long id, String title, HttpService service, byte[] request, byte[] response, long revision,
                      boolean sending, String status, long millis, long answers, int send, int sends, boolean edited, String group) { }

    /** Tabs kept together under a name. */
    public record Group(String name, int rgb, boolean collapsed) { }

    /** What a tab held at one time: a send with its answer, or an edit set aside to look at one. */
    private record Sent(HttpService service, byte[] request, byte[] response, String status, long millis) {
        long size() { return (long) request.length + response.length; }
    }

    /** A tab with what is known of it while it is open. The saved state in it is replaced and never changed, since a save may be reading it. */
    private static final class Open {
        final long id;
        TabState state;
        long revision = 1;
        String status = "";
        long millis = -1;
        long answers;
        HttpClient.Cancel sending;
        final List<Sent> sends = new ArrayList<>();
        /** The place in {@link #sends} of what is shown, before any edit made to it since. */
        int at = -1;
        Open(long id, TabState state) { this.id = id; this.state = state; }
    }

    private final SuiteContext ctx;
    private final List<Open> tabs = new ArrayList<>();
    private List<GroupState> groups = List.of();
    private int counter;
    private long lastId;
    private volatile Listener listener = () -> { };

    /** Take over the tabs of the project open in {@code ctx}. */
    public RepeaterSession(SuiteContext ctx) {
        this.ctx = ctx;
        load(ctx.heldToolStates().get(TOOL));
    }

    public void onChange(Listener l) { listener = l; }

    private void load(Serializable saved) {
        List<?> rows = List.of();
        if (saved instanceof Snapshot snap) {
            if (snap.tabs != null) rows = snap.tabs;
            if (snap.groups != null) groups = List.copyOf(snap.groups);
        } else if (saved instanceof List<?> list) {
            rows = list;   // saved with no groups
        }
        for (Object row : rows) {
            if (!(row instanceof TabState s)) continue;
            tabs.add(new Open(++lastId, s));
            counter = Math.max(counter, s.next);
            if (s.title != null) {
                try { counter = Math.max(counter, Integer.parseInt(s.title.trim())); }
                catch (NumberFormatException named) { /* a tab the user named does not count */ }
            }
        }
    }

    /** The request tabs in order. */
    public synchronized List<Tab> tabs() { return tabs.stream().filter(t -> !t.state.webSocket).map(RepeaterSession::view).toList(); }

    /** How many tabs only the desktop can show. */
    public synchronized int webSocketTabs() { return (int) tabs.stream().filter(t -> t.state.webSocket).count(); }

    public synchronized Optional<Tab> tab(long id) { return open(id).map(RepeaterSession::view); }

    private static Tab view(Open t) {
        TabState s = t.state;
        HttpService service = new HttpService(s.host == null ? "" : s.host, s.port, s.secure);
        byte[] request = s.req == null ? new byte[0] : s.req;
        return new Tab(t.id, s.title == null ? "" : s.title, service, request, s.resp == null ? new byte[0] : s.resp, t.revision, t.sending != null, t.status, t.millis, t.answers,
                t.at + 1, t.sends.size(), t.at >= 0 && !same(t.sends.get(t.at), service, request), s.group == null ? "" : s.group);
    }

    private Optional<Open> open(long id) { return tabs.stream().filter(t -> t.id == id && !t.state.webSocket).findFirst(); }

    /** The groups that have a tab, in the order they were made. */
    public synchronized List<Group> groups() {
        Set<String> used = new HashSet<>();
        for (Open t : tabs) used.add(t.state.group);
        return groups.stream().filter(g -> used.contains(g.name)).map(g -> new Group(g.name, g.rgb & 0xFFFFFF, g.collapsed)).toList();
    }

    /** Put a tab into the group of this name, making it if there is none, or into no group when the name is empty. */
    public boolean group(long id, String name) {
        synchronized (this) {
            Optional<Open> found = open(id);
            if (found.isEmpty()) return false;
            List<Group> now = groups();   // one that lost its last tab is made anew
            if (!name.isEmpty() && now.stream().noneMatch(g -> g.name().equals(name))) {
                List<GroupState> with = new ArrayList<>(groups.stream().filter(g -> !g.name.equals(name)).toList());
                with.add(state(name, 0xFF000000 | GROUP_RGB[now.size() % GROUP_RGB.length], false));
                groups = List.copyOf(with);
            }
            replace(found.get(), s -> s.group = name.isEmpty() ? null : name);
        }
        listener.tabsChanged();
        return true;
    }

    /** Fold a group away or open it. False when there is no such group. */
    public boolean collapse(String name, boolean collapsed) {
        synchronized (this) {
            if (groups().stream().noneMatch(g -> g.name().equals(name))) return false;
            groups = groups.stream().map(g -> g.name.equals(name) ? state(name, g.rgb, collapsed) : g).toList();
            keep();
        }
        listener.tabsChanged();
        return true;
    }

    private static GroupState state(String name, int rgb, boolean collapsed) {
        GroupState g = new GroupState();
        g.name = name;
        g.rgb = rgb;
        g.collapsed = collapsed;
        return g;
    }

    /**
     * Show the send before or after the one shown. A request that was edited since is not lost: it becomes the last
     * place. False when there is none that way, or the tab is waiting for an answer.
     */
    public boolean step(long id, boolean back) {
        synchronized (this) {
            Open tab = open(id).orElse(null);
            if (tab == null || tab.sending != null) return false;
            int to = tab.at + (back ? -1 : 1);
            Tab now = view(tab);
            // From an edit, back is to the send it was made from.
            if (now.edited() && back) to = tab.at;
            if (to < 0 || to >= tab.sends.size()) return false;
            Sent wanted = tab.sends.get(to);
            if (now.edited()) remember(tab, new Sent(now.service(), now.request(), new byte[0], "Not sent", -1));
            tab.at = tab.sends.indexOf(wanted);
            if (tab.at < 0) tab.at = 0;   // it was the oldest, and made room for the edit
            Sent shown = tab.sends.get(tab.at);
            tab.revision++;
            tab.answers++;
            tab.status = shown.status();
            tab.millis = shown.millis();
            replace(tab, s -> {
                s.host = shown.service().host(); s.port = shown.service().port(); s.secure = shown.service().secure();
                s.req = shown.request();
                s.resp = shown.response();
            });
        }
        listener.tabsChanged();
        return true;
    }

    private static boolean same(Sent sent, HttpService service, byte[] request) {
        return java.util.Arrays.equals(sent.request(), request) && sent.service().url().equals(service.url());
    }

    private static void remember(Open tab, Sent sent) {
        tab.sends.add(sent);
        long bytes = 0;
        for (Sent s : tab.sends) bytes += s.size();
        while (tab.sends.size() > 1 && (tab.sends.size() > MOST_SENDS || bytes > MOST_SENT_BYTES)) bytes -= tab.sends.removeFirst().size();
        tab.at = tab.sends.size() - 1;
    }

    /** Open a tab on this request; gives its id. */
    public long add(HttpService service, byte[] request) {
        long id;
        synchronized (this) {
            TabState s = new TabState();
            s.title = String.valueOf(++counter);
            s.host = service.host();
            s.port = service.port();
            s.secure = service.secure();
            s.req = request.clone();
            s.resp = new byte[0];
            id = ++lastId;
            tabs.add(new Open(id, s));
            keep();
        }
        listener.tabsChanged();
        return id;
    }

    /** Open a tab with a plain request to fill in. */
    public long addBlank() {
        return add(new HttpService("example.com", 443, true),
                "GET / HTTP/1.1\r\nHost: example.com\r\n\r\n".getBytes(StandardCharsets.ISO_8859_1));
    }

    /** False when there is no such tab. A send that is out is cancelled. */
    public boolean close(long id) {
        synchronized (this) {
            Optional<Open> found = open(id);
            if (found.isEmpty()) return false;
            if (found.get().sending != null) found.get().sending.cancel();
            tabs.remove(found.get());
            keep();
        }
        listener.tabsChanged();
        return true;
    }

    public boolean rename(long id, String title) { return change(id, s -> s.title = title); }

    public boolean retarget(long id, HttpService service) {
        return change(id, s -> { s.host = service.host(); s.port = service.port(); s.secure = service.secure(); });
    }

    /**
     * Replace a tab's request, if it is still the one of {@code revision}. Gives the new revision, or -1 when the tab
     * has been closed or its request was replaced meanwhile, by another browser tab.
     */
    public long edit(long id, long revision, byte[] request) {
        long now;
        synchronized (this) {
            Optional<Open> found = open(id);
            if (found.isEmpty() || found.get().revision != revision) return -1;
            now = ++found.get().revision;
            replace(found.get(), s -> s.req = request.clone());
        }
        listener.tabsChanged();
        return now;
    }

    private boolean change(long id, java.util.function.Consumer<TabState> change) {
        synchronized (this) {
            Optional<Open> found = open(id);
            if (found.isEmpty()) return false;
            replace(found.get(), change);
        }
        listener.tabsChanged();
        return true;
    }

    private void replace(Open tab, java.util.function.Consumer<TabState> change) {
        TabState s = copy(tab.state);
        change.accept(s);
        tab.state = s;
        keep();
    }

    /** Send a tab's request; the tab changes when the answer comes, or at once when it has no target. False when there is no such tab or it is still waiting for an answer. */
    public boolean send(long id, HttpMode mode) {
        Open tab;
        Tab asked;
        RepeaterSend.Prepared p;
        HttpClient.Cancel mine = new HttpClient.Cancel();
        synchronized (this) {
            tab = open(id).orElse(null);
            if (tab == null || tab.sending != null) return false;
            Tab now = asked = view(tab);
            if (now.service().host().isBlank()) {
                tab.status = "No target";
                listener.tabsChanged();
                return true;
            }
            p = RepeaterSend.prepare(ctx, now.service(), now.request().clone(), mode,
                    key -> ctx.settings().get(key, RepeaterSend.defaultOf(key)));
            p.opt().cancel = mine;
            tab.sending = mine;
            tab.status = "Waiting";
            tab.millis = -1;
        }
        listener.tabsChanged();
        Thread.ofVirtual().name("repeater-send").start(() -> exchange(tab, asked, p, mine));
        return true;
    }

    private void exchange(Open tab, Tab asked, RepeaterSend.Prepared p, HttpClient.Cancel mine) {
        long t0 = System.currentTimeMillis();
        HttpClient.Result r = null;
        String failure = "";
        try {
            r = new HttpClient().send(p.svc(), p.req(), p.opt());
            if (!r.ok()) failure = r.error.isEmpty() ? "No response" : r.error;
        } catch (RuntimeException e) {
            Debug.error("repeater request failed", e);
            failure = "Failed: " + e.getMessage();
        }
        long millis = System.currentTimeMillis() - t0;
        synchronized (this) {
            if (tab.sending != mine) return;   // cancelled: the tab has moved on
            tab.sending = null;
            tab.status = failure.isEmpty() ? RepeaterSend.statusOf(r) : failure;
            if (failure.isEmpty()) {
                byte[] response = r.response.raw().clone();
                tab.millis = millis;
                tab.answers++;
                replace(tab, s -> s.resp = response);
                remember(tab, new Sent(asked.service(), asked.request(), response, tab.status, millis));
            }
        }
        if (failure.isEmpty()) RepeaterSend.record(ctx, p, r, millis);
        listener.tabsChanged();
    }

    /** Stop waiting for an answer. False when the tab was not waiting. */
    public boolean cancel(long id) {
        HttpClient.Cancel out;
        synchronized (this) {
            Open tab = open(id).orElse(null);
            if (tab == null || tab.sending == null) return false;
            out = tab.sending;
            tab.sending = null;
            tab.status = "Cancelled";
        }
        out.cancel();
        listener.tabsChanged();
        return true;
    }

    @Override public synchronized void close() {
        for (Open t : tabs) if (t.sending != null) { t.sending.cancel(); t.sending = null; }
    }

    /** Give the context the tabs as they are now, for the next save. */
    private void keep() {
        ctx.takeHeldToolState(TOOL);
        ctx.holdToolState(TOOL, state());
        ctx.touch();
    }

    /** The tabs as the desktop's Repeater saves them, null when there are none. */
    private Serializable state() {
        ArrayList<TabState> rows = new ArrayList<>();
        Set<String> used = new HashSet<>();
        for (Open t : tabs) {
            TabState s = copy(t.state);
            s.next = counter;
            rows.add(s);
            if (s.group != null) used.add(s.group);
        }
        ArrayList<GroupState> kept = new ArrayList<>();
        for (GroupState g : groups) if (used.contains(g.name)) kept.add(g);
        if (rows.isEmpty()) return null;
        if (kept.isEmpty()) return rows;
        Snapshot snap = new Snapshot();
        snap.tabs = rows;
        snap.groups = kept;
        return snap;
    }

    private static TabState copy(TabState from) {
        TabState s = new TabState();
        s.title = from.title; s.host = from.host; s.port = from.port; s.secure = from.secure;
        s.req = from.req; s.resp = from.resp;
        s.webSocket = from.webSocket; s.wsUrl = from.wsUrl; s.wsFrames = from.wsFrames;
        s.next = from.next; s.group = from.group;
        return s;
    }
}
