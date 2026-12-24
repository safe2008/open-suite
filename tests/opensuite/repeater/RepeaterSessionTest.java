package opensuite.repeater;

import opensuite.core.HttpMode;
import opensuite.core.HttpService;
import opensuite.core.LogEntry;
import opensuite.core.SuiteContext;
import opensuite.repeater.RepeaterSession.Tab;
import opensuite.testkit.Expect;
import opensuite.testkit.Harness;
import opensuite.ui.StateIO;

import javax.swing.JTabbedPane;
import javax.swing.SwingUtilities;
import java.io.File;
import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

/** Repeater without a window: the same tabs as the desktop's, whichever of the two saved the project last. */
public final class RepeaterSessionTest {

    private static byte[] get(String path) { return ("GET " + path + " HTTP/1.1\r\nHost: a.test\r\n\r\n").getBytes(StandardCharsets.ISO_8859_1); }

    private static RepeaterTool.TabState saved(String title, String group) {
        RepeaterTool.TabState s = new RepeaterTool.TabState();
        s.title = title; s.host = "a.test"; s.port = 443; s.secure = true;
        s.req = get("/" + title); s.resp = "HTTP/1.1 200 OK\r\n\r\nold".getBytes(StandardCharsets.ISO_8859_1);
        s.next = 7; s.group = group;
        return s;
    }

    /** What the desktop would have saved: a tab in a group, a WebSocket tab in the same group and a tab the user named. */
    private static RepeaterTool.Snapshot desktopProject() {
        RepeaterTool.TabState ws = saved("5", "logins");
        ws.webSocket = true;
        ws.wsUrl = "wss://a.test/live";
        ws.wsFrames = new ArrayList<>();
        RepeaterTool.GroupState group = new RepeaterTool.GroupState();
        group.name = "logins"; group.rgb = 0xff336699; group.collapsed = false;
        RepeaterTool.Snapshot snap = new RepeaterTool.Snapshot();
        snap.tabs = new ArrayList<>(List.of(saved("4", "logins"), ws, saved("admin", null)));
        snap.groups = new ArrayList<>(List.of(group));
        return snap;
    }

    private interface Body { void run(SuiteContext ctx, RepeaterSession session) throws Exception; }

    private static void session(java.io.Serializable saved, Body body) {
        SuiteContext ctx = new SuiteContext();
        ctx.holdToolState("repeater", saved);
        try (RepeaterSession session = new RepeaterSession(ctx)) { body.run(ctx, session); }
        catch (Exception e) { throw new RuntimeException(e); }
    }

    private static Tab settled(RepeaterSession session, long id) throws Exception {
        for (int i = 0; i < 400; i++) {
            Tab t = session.tab(id).orElseThrow();
            if (!t.sending()) return t;
            Thread.sleep(25);
        }
        throw new AssertionError("the tab is still waiting");
    }

    public void run() {
        Harness.suite("repeater without a window");

        Harness.test("a project's tabs go through it to a file and back into the desktop's Repeater", () -> session(desktopProject(), (ctx, session) -> {
            Expect.equal(session.tabs().stream().map(Tab::title).toList(), List.of("4", "admin"), "the request tabs");
            Expect.equal(session.webSocketTabs(), 1, "the WebSocket tab is counted, not lost");
            Tab first = session.tabs().get(0);
            Expect.isTrue(session.edit(first.id(), first.revision(), get("/changed")) > first.revision(), "edited");
            session.add(new HttpService("b.test", 80, false), get("/new"));
            Expect.equal(session.tabs().get(2).title(), "8", "numbering goes on from the desktop's counter");

            File file = Files.createTempDirectory("repeater").resolve("p.osuite").toFile();
            StateIO.bindNew(ctx, file, StateIO.SaveOptions.fromSettings(ctx));
            SuiteContext opened = new SuiteContext();
            StateIO.restore(opened, file);
            RepeaterTool[] desktop = new RepeaterTool[1];
            List<String> titles = new ArrayList<>();
            RepeaterTool.Snapshot[] again = new RepeaterTool.Snapshot[1];
            SwingUtilities.invokeAndWait(() -> {
                desktop[0] = new RepeaterTool();
                desktop[0].init(opened);
                desktop[0].tabs();
                desktop[0].restoreState(opened.takeHeldToolState("repeater"));
                try {
                    var f = RepeaterTool.class.getDeclaredField("tabs");
                    f.setAccessible(true);
                    JTabbedPane strip = (JTabbedPane) f.get(desktop[0]);
                    for (int i = 0; i < strip.getTabCount(); i++) titles.add(strip.getTitleAt(i));
                } catch (ReflectiveOperationException e) { throw new RuntimeException(e); }
                again[0] = (RepeaterTool.Snapshot) desktop[0].saveState();
            });
            Expect.isTrue(titles.containsAll(List.of("4", "5", "admin", "8")), "every tab is in the desktop's strip: " + titles);
            Expect.equal(again[0].tabs.stream().map(t -> t.title + ":" + t.group + ":" + t.webSocket).toList(),
                    List.of("4:logins:false", "5:logins:true", "admin:null:false", "8:null:false"), "order, groups and kinds");
            Expect.equal(new String(again[0].tabs.get(0).req, StandardCharsets.ISO_8859_1), new String(get("/changed"), StandardCharsets.ISO_8859_1), "the edit");
            Expect.isTrue(new String(again[0].tabs.get(0).resp, StandardCharsets.ISO_8859_1).endsWith("old"), "the response it had");
            Expect.equal(again[0].tabs.get(1).wsUrl, "wss://a.test/live", "the WebSocket's address");
            Expect.equal(again[0].groups.get(0).rgb, 0xff336699, "the group's colour");
        }));

        Harness.test("an edit on top of another window's edit is refused", () -> session(null, (ctx, session) -> {
            long id = session.addBlank(), revision = session.tab(id).orElseThrow().revision();
            long next = session.edit(id, revision, get("/one"));
            Expect.equal(session.edit(id, revision, get("/two")), -1L, "the second window is late");
            Expect.isTrue(new String(session.tab(id).orElseThrow().request(), StandardCharsets.ISO_8859_1).startsWith("GET /one "), "the first edit stands");
            Expect.isTrue(session.edit(id, next, get("/three")) > next, "and can be edited on");
        }));

        Harness.test("closing the last tab leaves none in the project", () -> session(null, (ctx, session) -> {
            long id = session.addBlank();
            Expect.isTrue(ctx.heldToolStates().containsKey("repeater"), "kept for the save");
            Expect.isTrue(session.close(id) && !session.close(id), "closed once");
            Expect.isFalse(ctx.heldToolStates().containsKey("repeater"), "nothing left to save");
        }));

        Harness.test("a send is answered, recorded and kept, with the length put right", () -> session(null, (ctx, session) -> {
            try (ServerSocket site = new ServerSocket(0, 5, InetAddress.getLoopbackAddress())) {
                StringBuffer got = new StringBuffer();
                Thread.ofVirtual().start(() -> {
                    try (Socket c = site.accept()) {
                        c.setSoTimeout(400);
                        try { for (int b; (b = c.getInputStream().read()) >= 0; ) got.append((char) b); }
                        catch (java.net.SocketTimeoutException whole) { /* the request is in */ }
                        c.getOutputStream().write("HTTP/1.1 201 Made\r\nContent-Length: 3\r\nConnection: close\r\n\r\nnew".getBytes());
                    } catch (IOException e) { throw new java.io.UncheckedIOException(e); }
                });
                long id = session.add(new HttpService("127.0.0.1", site.getLocalPort(), false),
                        "POST /x HTTP/1.1\r\nHost: a\r\nContent-Length: 1\r\n\r\nabcd".getBytes());
                Expect.isTrue(session.send(id, HttpMode.HTTP_1), "sent");
                Expect.isFalse(session.send(id, HttpMode.HTTP_1), "not twice at once");
                Tab t = settled(session, id);
                Expect.equal(t.status(), "Done", "its status");
                Expect.isTrue(new String(t.response()).endsWith("new") && t.answers() == 1, "its response");
                Expect.isTrue(got.toString().contains("Content-Length: 4") && got.toString().endsWith("abcd"), "what the site got: " + got);
                List<LogEntry> log = ctx.store().all();
                Expect.isTrue(log.size() == 1 && log.get(0).tool().equals("repeater") && log.get(0).status() == 201, "in the Logger");
            }
        }));

        Harness.test("the sends of a tab can be gone back to, and an edit is not lost on the way", () -> session(null, (ctx, session) -> {
            var site = com.sun.net.httpserver.HttpServer.create(new java.net.InetSocketAddress("127.0.0.1", 0), 0);
            site.createContext("/", ex -> {
                byte[] body = ("page " + ex.getRequestURI()).getBytes(StandardCharsets.UTF_8);
                ex.sendResponseHeaders(200, body.length);
                ex.getResponseBody().write(body);
                ex.close();
            });
            site.start();
            try {
                long id = session.add(new HttpService("127.0.0.1", site.getAddress().getPort(), false), get("/one"));
                Expect.isTrue(!session.step(id, true) && !session.step(id, false), "nothing was sent yet");
                session.send(id, HttpMode.HTTP_1);
                Tab now = settled(session, id);
                session.edit(id, now.revision(), get("/two"));
                session.send(id, HttpMode.HTTP_1);
                now = settled(session, id);
                Expect.equal(now.send() + " of " + now.sends() + now.edited(), "2 of 2false", "the last is shown");

                long revision = now.revision();
                Expect.isTrue(session.step(id, true), "back");
                now = session.tab(id).orElseThrow();
                Expect.isTrue(new String(now.request(), StandardCharsets.ISO_8859_1).startsWith("GET /one"), "the first request");
                Expect.isTrue(new String(now.response(), StandardCharsets.ISO_8859_1).endsWith("page /one"), "with its response");
                Expect.isTrue(now.revision() > revision, "a page showing the old request takes this one");
                Expect.isTrue(!session.step(id, true), "there is none before it");

                session.edit(id, now.revision(), get("/three"));
                Expect.isTrue(session.tab(id).orElseThrow().edited(), "edited");
                Expect.isTrue(session.step(id, true), "back to what the edit was made from");
                now = session.tab(id).orElseThrow();
                Expect.equal(now.send() + " of " + now.sends() + now.edited(), "1 of 3false", "the edit has a place of its own");
                session.step(id, false);
                Expect.isTrue(session.step(id, false), "forward to the edit");
                now = session.tab(id).orElseThrow();
                Expect.isTrue(new String(now.request(), StandardCharsets.ISO_8859_1).startsWith("GET /three"), "it is all there");
                Expect.equal(now.status() + now.response().length, "Not sent0", "and has no response");
            } finally { site.stop(0); }
        }));

        Harness.test("tabs are put in groups, which the desktop finds in the project", () -> session(desktopProject(), (ctx, session) -> {
            Expect.equal(session.groups().toString(), "[Group[name=logins, rgb=3368601, collapsed=false]]", "the desktop's own");
            long admin = session.tabs().get(1).id();
            Expect.isTrue(session.group(admin, "admins"), "a new group");
            Expect.isTrue(session.collapse("admins", true), "folded");
            var saved = (RepeaterTool.Snapshot) ctx.heldToolStates().get("repeater");
            Expect.equal(saved.groups.get(1).name + saved.groups.get(1).collapsed + (saved.groups.get(1).rgb >>> 24) + saved.tabs.get(2).group, "adminstrue255admins", "saved");
            session.group(admin, "logins");
            Expect.equal(session.groups().size(), 1, "a group with no tabs is gone");
            Expect.isTrue(!session.collapse("admins", false), "and cannot be opened");
            session.group(admin, "admins");
            Expect.isTrue(!session.groups().get(1).collapsed(), "one of the same name starts open");
            session.group(admin, "");
            Expect.equal(session.tab(admin).orElseThrow().group(), "", "out of any group");
        }));

        Harness.test("a send that hangs can be cancelled, and one that fails says why", () -> session(null, (ctx, session) -> {
            int port;
            try (ServerSocket site = new ServerSocket(0, 5, InetAddress.getLoopbackAddress())) {
                port = site.getLocalPort();
                long id = session.add(new HttpService("127.0.0.1", port, false), get("/hang"));
                session.send(id, HttpMode.HTTP_1);
                Socket held = site.accept();
                Expect.isTrue(session.tab(id).orElseThrow().sending(), "waiting");
                Expect.isTrue(session.cancel(id), "cancelled");
                Expect.isFalse(session.cancel(id), "once");
                Thread.sleep(200);   // the freed read must not write over the status
                Expect.equal(session.tab(id).orElseThrow().status(), "Cancelled", "its status");
                held.close();
            }
            long id = session.add(new HttpService("127.0.0.1", port, false), get("/gone"));
            session.send(id, HttpMode.HTTP_1);
            Tab t = settled(session, id);
            Expect.isTrue(!t.status().isEmpty() && !t.status().startsWith("Done"), "the reason: " + t.status());
            long none = session.add(new HttpService("", 80, false), get("/"));
            session.send(none, HttpMode.HTTP_1);
            Expect.equal(session.tab(none).orElseThrow().status(), "No target", "a tab with no target");
        }));
    }
}
