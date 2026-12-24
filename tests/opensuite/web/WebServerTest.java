package opensuite.web;

import com.sun.net.httpserver.HttpServer;
import opensuite.core.JsonValue;
import opensuite.core.LogEntry;
import opensuite.core.ScanTask;
import opensuite.core.HttpMessage;
import opensuite.core.HttpService;
import opensuite.core.Issue;
import opensuite.testkit.Expect;
import opensuite.testkit.Harness;

import java.io.BufferedReader;
import java.io.File;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/** The Web App's server: who it answers, and that proxied traffic reaches its pages and its project file. */
public final class WebServerTest {

    private record Answer(int status, String head, String body) {
        String header(String name) {
            for (String line : head.split("\r\n"))
                if (line.toLowerCase(java.util.Locale.ROOT).startsWith(name.toLowerCase(java.util.Locale.ROOT) + ":"))
                    return line.substring(name.length() + 1).trim();
            return null;
        }
    }

    /** One request written by hand, since Java's client will not send a Host or an Origin of the test's choosing. */
    private static Answer ask(int port, String method, String target, String... headers) throws Exception {
        return exchange(port, method, target, "", headers);
    }

    /** A POST as the pages make it. */
    private static Answer post(WebServer server, String key, String target, String body) throws Exception {
        return exchange(server.port(), "POST", target, body, key, "Origin: http://127.0.0.1:" + server.port(), "Content-Length: " + body.length());
    }

    private static Answer exchange(int port, String method, String target, String body, String... headers) throws Exception {
        try (Socket s = new Socket(InetAddress.getLoopbackAddress(), port)) {
            s.setSoTimeout(10_000);
            StringBuilder b = new StringBuilder(method + " " + target + " HTTP/1.1\r\nConnection: close\r\n");
            boolean host = false;
            for (String h : headers) { b.append(h).append("\r\n"); host |= h.startsWith("Host:"); }
            if (!host) b.append("Host: 127.0.0.1:").append(port).append("\r\n");
            s.getOutputStream().write(b.append("\r\n").append(body).toString().getBytes(StandardCharsets.ISO_8859_1));
            String all = new String(s.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            int end = all.indexOf("\r\n\r\n");
            return new Answer(Integer.parseInt(all.split(" ")[1]), all.substring(0, end), all.substring(end + 4));
        }
    }

    private static Answer signIn(WebServer server, String token) throws Exception {
        return exchange(server.port(), "POST", "/api/login", token, "Origin: http://127.0.0.1:" + server.port(), "Content-Length: " + token.length());
    }

    /** The header that a signed-in page sends. */
    private static String key(WebServer server) throws Exception {
        String link = server.loginUrl();
        Answer in = signIn(server, link.substring(link.indexOf("#login=") + 7));
        Expect.equal(in.status(), 200, "the link signs in");
        return "X-Open-Suite-Key: " + JsonValue.parse(in.body()).get("key").asString();
    }

    private static int freePort() throws Exception {
        try (ServerSocket s = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) { return s.getLocalPort(); }
    }

    private interface Body { void run(WebSession session, WebServer server) throws Exception; }

    private static void serving(File project, Path home, Body body) {
        try (WebSession session = new WebSession(home, project, freePort()); WebServer server = new WebServer(session, 0, next -> { })) {
            body.run(session, server);
        } catch (Exception e) { throw new RuntimeException(e); }
    }

    private static Path folder() {
        try { return Files.createTempDirectory("web-app"); }
        catch (java.io.IOException e) { throw new java.io.UncheckedIOException(e); }
    }

    private static void add(WebSession session, String path, int status, String body) {
        LogEntry e = new LogEntry("proxy", new HttpService("shop.test", 80, false),
                new HttpMessage(("GET " + path + " HTTP/1.1\r\nHost: shop.test\r\n\r\n").getBytes(StandardCharsets.ISO_8859_1)));
        e.setResponse(new HttpMessage(("HTTP/1.1 " + status + " X\r\nContent-Type: text/html\r\n\r\n" + body).getBytes(StandardCharsets.UTF_8)));
        session.context().store().add(e);
    }

    public void run() {
        Harness.suite("the Web App's server");
        access();
        history();
        traffic();
        intercept();
        repeater();
        projectOptions();
        target();
        organizer();
        tasks();
        data();
        attacks();
        proxyRules();
        lookingInto();
        settings();
        agents();
        frame();
        options();
    }

    private void access() {
        Harness.test("nothing is answered without signing in, and a link signs in once", () -> serving(null, folder(), (session, server) -> {
            for (String path : new String[]{"/api/status", "/api/history", "/api/events", "/api/nothing"})
                Expect.equal(ask(server.port(), "GET", path).status(), 401, path + " without a key");
            String token = server.loginUrl().substring(server.loginUrl().indexOf("#login=") + 7);
            Expect.equal(signIn(server, "").status(), 403, "an empty token");
            Answer in = signIn(server, token);
            Expect.isTrue(in.header("Set-Cookie") == null, "no cookie, which every other port of this computer would be sent");
            Expect.equal(signIn(server, token).status(), 403, "the link a second time");
            String key = "X-Open-Suite-Key: " + JsonValue.parse(in.body()).get("key").asString();
            Expect.equal(ask(server.port(), "GET", "/api/status", key).status(), 200, "signed in");
            Expect.equal(ask(server.port(), "GET", "/api/status", key + "0").status(), 401, "a wrong key");
        }));

        Harness.test("a signed-in browser is refused when another site is asking", () -> serving(null, folder(), (session, server) -> {
            String key = key(server), at = "127.0.0.1:" + server.port();
            Expect.equal(ask(server.port(), "GET", "/api/history", key, "Host: evil.test:" + server.port()).status(), 403, "a rebound name");
            Expect.equal(ask(server.port(), "GET", "/api/history", key, "Origin: http://evil.test").status(), 403, "another origin");
            Expect.equal(ask(server.port(), "GET", "/api/history", key, "Origin: null").status(), 403, "a sandboxed page");
            Expect.equal(ask(server.port(), "GET", "/api/history", key, "Origin: http://127.0.0.1:1").status(), 403, "another port");
            Expect.equal(ask(server.port(), "GET", "/api/history", key, "Sec-Fetch-Site: same-site").status(), 403, "a same-site page");
            Expect.equal(ask(server.port(), "GET", "/api/history", key, "Sec-Fetch-Site: cross-site").status(), 403, "a cross-site page");
            Expect.equal(ask(server.port(), "POST", "/api/history", key).status(), 403, "a change with no origin");
            Expect.equal(ask(server.port(), "GET", "/api/history", key, "Origin: http://" + at, "Sec-Fetch-Site: same-origin").status(), 200,
                    "its own page");
        }));

        Harness.test("only the pages' own files are served", () -> serving(null, folder(), (session, server) -> {
            String key = key(server);
            Expect.equal(ask(server.port(), "GET", "/", "Host: evil.test:" + server.port()).status(), 403, "a page under a rebound name");
            for (String path : new String[]{"/../WebServer.class", "/assets/../../WebServer.class", "/assets/..%2f..%2fWebServer.class", "/WebServer.class"})
                Expect.equal(ask(server.port(), "GET", path, key).status(), 404, path);
        }));
    }

    private void history() {
        Harness.test("the history is newest first, filtered and cut to the limit", () -> serving(null, folder(), (session, server) -> {
            String key = key(server);
            add(session, "/one", 200, "a");
            add(session, "/two?x=\"quoted\"", 404, "b");
            add(session, "/three", 200, "c");
            JsonValue all = JsonValue.parse(ask(server.port(), "GET", "/api/history?limit=2", key).body());
            Expect.equal(all.get("total").asInt(), 3, "all counted");
            Expect.equal(all.get("entries").asArray().size(), 2, "two listed");
            Expect.equal(all.get("entries").at(0).get("path").asString(), "/three", "the newest first");
            JsonValue missing = JsonValue.parse(ask(server.port(), "GET", "/api/history?status=4", key).body());
            Expect.equal(missing.get("matched").asInt(), 1, "by status");
            Expect.equal(missing.get("entries").at(0).get("path").asString(), "/two?x=\"quoted\"", "quotes survive");
            Expect.equal(JsonValue.parse(ask(server.port(), "GET", "/api/history?q=ONE", key).body()).get("matched").asInt(), 1, "by text");
            Expect.equal(ask(server.port(), "GET", "/api/history?limit=x", key).status(), 400, "a limit that is no number");
            Expect.equal(ask(server.port(), "GET", "/api/history/999999", key).status(), 404, "an item that is not there");
        }));

        Harness.test("a captured page is handed over as bytes, never as a page", () -> serving(null, folder(), (session, server) -> {
            String key = key(server);
            add(session, "/x", 200, "<script>alert(1)</script>" + "z".repeat(WebServer.SHOWN_BYTES));
            int n = session.context().store().get(0).number();
            Answer a = ask(server.port(), "GET", "/api/history/" + n + "/response", key);
            Expect.equal(a.header("Content-Type"), "application/octet-stream", "its type");
            Expect.equal(a.header("X-Content-Type-Options"), "nosniff", "not to be guessed");
            Expect.isTrue(a.header("Content-Disposition").startsWith("attachment"), "a download if opened");
            Expect.equal(a.body().length(), WebServer.SHOWN_BYTES, "cut");
            Expect.isTrue(Integer.parseInt(a.header("X-Full-Length")) > WebServer.SHOWN_BYTES, "and says how long it was");
            Expect.isTrue(ask(server.port(), "GET", "/api/history/" + n + "/response?full=1", key).body().length() > WebServer.SHOWN_BYTES, "whole when asked");
        }));
    }

    private void traffic() {
        Harness.test("proxied traffic is announced, listed, saved and there when the project opens again", () -> {
            Path home = folder();
            File project = home.resolve("work.osuite").toFile();
            serving(project, home, (session, server) -> {
                String key = key(server);
                HttpServer origin = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
                origin.createContext("/", ex -> { ex.sendResponseHeaders(200, 5); ex.getResponseBody().write("hello".getBytes()); ex.close(); });
                origin.start();
                try (Socket events = new Socket(InetAddress.getLoopbackAddress(), server.port())) {
                    events.setSoTimeout(10_000);
                    events.getOutputStream().write(("GET /api/events HTTP/1.1\r\nHost: 127.0.0.1:" + server.port() + "\r\n" + key + "\r\n\r\n").getBytes());
                    BufferedReader lines = new BufferedReader(new InputStreamReader(events.getInputStream(), StandardCharsets.UTF_8));
                    waitForEvent(lines);   // the one sent on connecting

                    URI url = URI.create("http://127.0.0.1:" + origin.getAddress().getPort() + "/through-the-proxy");
                    var via = url.toURL().openConnection(new Proxy(Proxy.Type.HTTP, new InetSocketAddress("127.0.0.1", session.proxyPort())));
                    try (InputStream in = via.getInputStream()) { Expect.equal(new String(in.readAllBytes()), "hello", "the proxy forwards"); }
                    waitForEvent(lines);

                    JsonValue list = JsonValue.parse(ask(server.port(), "GET", "/api/history", key).body());
                    Expect.equal(list.get("entries").at(0).get("path").asString(), "/through-the-proxy", "listed");
                } finally { origin.stop(0); }
            });
            serving(project, home, (session, server) -> {
                String key = key(server);
                JsonValue row = JsonValue.parse(ask(server.port(), "GET", "/api/history", key).body()).get("entries").at(0);
                Expect.equal(row.get("path").asString(), "/through-the-proxy", "there after reopening");
                Expect.isTrue(ask(server.port(), "GET", "/api/history/" + row.get("number").asInt() + "/response", key).body().endsWith("hello"),
                        "with its response");
            });
        });
    }

    /** A site that says what it was sent, and a request to it through the proxy that is left running. */
    private static final class Visit implements AutoCloseable {
        final ServerSocket site = new ServerSocket(0, 5, InetAddress.getLoopbackAddress());
        final java.util.concurrent.BlockingQueue<String> arrived = new java.util.concurrent.LinkedBlockingQueue<>();
        final int proxyPort;

        Visit(WebSession session) throws Exception {
            proxyPort = session.proxyPort();
            Thread.ofVirtual().start(() -> {
                while (true) {
                    try (Socket c = site.accept()) {
                        c.setSoTimeout(400);   // whatever has come by then is the whole request
                        java.io.ByteArrayOutputStream got = new java.io.ByteArrayOutputStream();
                        try { for (int b; (b = c.getInputStream().read()) >= 0; ) got.write(b); }
                        catch (java.net.SocketTimeoutException e) { /* the request is in */ }
                        if (got.size() == 0) continue;
                        arrived.add(got.toString(StandardCharsets.ISO_8859_1));
                        c.getOutputStream().write("HTTP/1.1 200 OK\r\nContent-Type: text/plain\r\nContent-Length: 4\r\nConnection: close\r\n\r\nreal".getBytes());
                    } catch (java.io.IOException e) {
                        if (site.isClosed()) return;
                    }
                }
            });
        }

        /** What the visitor's browser gets, once it gets it. */
        java.util.concurrent.CompletableFuture<String> send(String path) {
            String host = "127.0.0.1:" + site.getLocalPort();
            return java.util.concurrent.CompletableFuture.supplyAsync(() -> {
                try (Socket s = new Socket(InetAddress.getLoopbackAddress(), proxyPort)) {
                    s.setSoTimeout(20_000);
                    s.getOutputStream().write(("POST http://" + host + path + " HTTP/1.1\r\nHost: " + host
                            + "\r\nConnection: close\r\nContent-Length: 3\r\n\r\nabc").getBytes());
                    return new String(s.getInputStream().readAllBytes(), StandardCharsets.ISO_8859_1);
                } catch (java.io.IOException e) { throw new java.io.UncheckedIOException(e); }
            });
        }

        @Override public void close() throws Exception { site.close(); }
    }

    private static List<JsonValue> held(WebServer server, String key, int count) throws Exception {
        for (int i = 0; i < 200; i++) {
            List<JsonValue> held = JsonValue.parse(ask(server.port(), "GET", "/api/intercept", key).body()).get("held").asArray();
            if (held.size() == count) return held;
            Thread.sleep(25);
        }
        throw new AssertionError("there were never " + count + " messages held");
    }

    private void intercept() {
        Harness.test("a held request waits, and is sent as it was edited", () -> serving(null, folder(), (session, server) -> {
            String key = key(server);
            try (Visit visit = new Visit(session)) {
                Expect.equal(post(server, key, "/api/intercept?enabled=1", "").status(), 200, "switched on");
                var answer = visit.send("/pay");
                JsonValue held = held(server, key, 1).get(0);
                Expect.equal(held.get("path").asString() + " " + held.get("kind").asString(), "/pay request", "what is held");
                Expect.isTrue(visit.arrived.isEmpty(), "nothing has reached the site");
                String at = "/api/intercept/" + held.get("id").asInt(), shown = ask(server.port(), "GET", at, key).body();
                Expect.isTrue(shown.endsWith("\r\n\r\nabc"), "its bytes are shown");

                Expect.equal(post(server, key, at + "/forward?edited=1", shown.replace("/pay", "/free").replace("abc", "abcdef")).status(), 200, "forwarded");
                String got = visit.arrived.poll(10, java.util.concurrent.TimeUnit.SECONDS);
                Expect.isTrue(got != null && got.startsWith("POST /free ") && got.endsWith("abcdef"), "the site gets the edit: " + got);
                Expect.isTrue(got.contains("Content-Length: 6"), "with its length put right");
                Expect.isTrue(answer.get(20, java.util.concurrent.TimeUnit.SECONDS).endsWith("real"), "the browser is answered");
                Expect.equal(post(server, key, at + "/drop", "").status(), 409, "a second tab acting on it is told it was late");
            }
        }));

        Harness.test("a dropped request never reaches the site, and a held response can be changed", () -> serving(null, folder(), (session, server) -> {
            String key = key(server);
            try (Visit visit = new Visit(session)) {
                post(server, key, "/api/intercept?enabled=1", "");
                var dropped = visit.send("/dropped");
                post(server, key, "/api/intercept/" + held(server, key, 1).get(0).get("id").asInt() + "/drop", "");
                Expect.isFalse(dropped.get(20, java.util.concurrent.TimeUnit.SECONDS).contains("real"), "no answer from the site");
                Expect.isTrue(visit.arrived.isEmpty(), "the site saw nothing");

                var changed = visit.send("/changed");
                post(server, key, "/api/intercept/" + held(server, key, 1).get(0).get("id").asInt() + "/forward?holdResponse=1", "");
                JsonValue response = null;
                for (int i = 0; i < 200 && response == null; i++) {
                    for (JsonValue h : JsonValue.parse(ask(server.port(), "GET", "/api/intercept", key).body()).get("held").asArray())
                        if (h.get("kind").asString().equals("response")) response = h;
                    Thread.sleep(25);
                }
                Expect.notNull(response, "the response is held");
                String at = "/api/intercept/" + response.get("id").asInt();
                post(server, key, at + "/forward?edited=1", ask(server.port(), "GET", at, key).body().replace("real", "faked"));
                Expect.isTrue(changed.get(20, java.util.concurrent.TimeUnit.SECONDS).endsWith("faked"), "the browser gets the edit");
            }
        }));

        Harness.test("switching off, and stopping, let everything held go on", () -> {
            var last = new java.util.concurrent.atomic.AtomicReference<java.util.concurrent.CompletableFuture<String>>();
            Visit[] open = new Visit[1];
            serving(null, folder(), (session, server) -> {
                String key = key(server);
                open[0] = new Visit(session);
                post(server, key, "/api/intercept?enabled=1", "");
                var one = open[0].send("/one");
                var two = open[0].send("/two");
                held(server, key, 2);
                post(server, key, "/api/intercept?enabled=0", "");
                Expect.isTrue(one.get(20, java.util.concurrent.TimeUnit.SECONDS).endsWith("real")
                        && two.get(20, java.util.concurrent.TimeUnit.SECONDS).endsWith("real"), "both are answered");
                held(server, key, 0);
                open[0].send("/not-held").get(20, java.util.concurrent.TimeUnit.SECONDS);
                post(server, key, "/api/intercept?enabled=1", "");
                last.set(open[0].send("/at-the-end"));
                held(server, key, 1);
            });
            try {
                last.get().handle((a, e) -> a).get(20, java.util.concurrent.TimeUnit.SECONDS);   // no thread is left waiting
                open[0].close();
            } catch (Exception e) { throw new RuntimeException(e); }
        });

        Harness.test("holding is changed by the Web App's own pages only", () -> serving(null, folder(), (session, server) -> {
            String key = key(server);
            Expect.equal(ask(server.port(), "POST", "/api/intercept?enabled=1", key, "Content-Length: 0").status(), 403, "no origin");
            Expect.equal(ask(server.port(), "POST", "/api/intercept?enabled=1", key, "Origin: http://evil.test", "Content-Length: 0").status(), 403, "another site");
            Expect.equal(ask(server.port(), "GET", "/api/intercept/all/drop", key).status(), 404, "a link");
            Expect.isFalse(session.proxy().interceptingEnabled, "still off");
            Expect.equal(post(server, "Cookie: none=1", "/api/intercept?enabled=1", "").status(), 401, "not signed in");
            Expect.equal(post(server, key, "/api/intercept?enabled=yes", "").status(), 400, "neither on nor off");
        }));
    }

    private void repeater() {
        Harness.test("an item of the history is repeated from the pages, and still there when the project opens again", () -> {
            Path home = folder();
            File project = home.resolve("work.osuite").toFile();
            serving(project, home, (session, server) -> {
                String key = key(server);
                add(session, "/again", 200, "x");
                int n = session.context().store().get(0).number();
                int id = JsonValue.parse(post(server, key, "/api/repeater?from=" + n, "").body()).get("id").asInt();
                JsonValue tab = JsonValue.parse(ask(server.port(), "GET", "/api/repeater", key).body()).get("tabs").at(0);
                Expect.equal(tab.get("host").asString() + ":" + tab.get("port").asInt(), "shop.test:80", "its target");
                String at = "/api/repeater/" + id;
                Expect.isTrue(ask(server.port(), "GET", at + "/request", key).body().startsWith("GET /again "), "its request");
                Expect.equal(post(server, key, at + "/request?revision=" + tab.get("revision").asInt(), "GET /edited HTTP/1.1\r\n\r\n").status(), 200, "edited");
                Expect.equal(post(server, key, at + "/request?revision=" + tab.get("revision").asInt(), "late").status(), 409, "a late edit");
                Expect.equal(post(server, key, at + "/title?title=login%20%26%20pay", "").status(), 200, "named");
                for (String wrong : new String[]{"/target?host=a%2Fb&port=80", "/target?host=a%2520b&port=80", "/target?host=a&port=0", "/title?title=", "/send?mode=3", "/explode"})
                    Expect.equal(post(server, key, at + wrong, "").status(), 400, wrong);
                Expect.equal(post(server, key, "/api/repeater?from=999999", "").status(), 404, "an item that is not there");
                Expect.equal(post(server, key, "/api/repeater/77/send", "").status(), 409, "a tab that is not there");
            });
            serving(project, home, (session, server) -> {
                String key = key(server);
                JsonValue tab = JsonValue.parse(ask(server.port(), "GET", "/api/repeater", key).body()).get("tabs").at(0);
                Expect.equal(tab.get("title").asString(), "login & pay", "its name");
                Expect.isTrue(ask(server.port(), "GET", "/api/repeater/" + tab.get("id").asInt() + "/request", key).body().startsWith("GET /edited "), "its edit");
            });
        });
    }

    private void projectOptions() {
        Harness.test("a project's Proxy settings count here as they do on the desktop", () -> {
            Path home = folder();
            File project = home.resolve("work.osuite").toFile();
            serving(project, home, (session, server) -> {
                Expect.isTrue(session.proxy().interceptRequests && !session.proxy().http10, "as they are until they are set");
                session.context().settings().setBool("proxy.opt.http10", true);
                session.context().settings().setBool("proxy.opt.dontLog", true);
                post(server, key(server), "/api/intercept?requests=0", "");
            });
            serving(project, home, (session, server) -> {
                Expect.isTrue(session.proxy().http10 && session.proxy().dontLog && !session.proxy().interceptRequests, "applied on opening");
                String key = key(server);
                Expect.isFalse(JsonValue.parse(ask(server.port(), "GET", "/api/status", key).body()).get("recording").asBoolean(), "and the pages are told");
                Expect.isFalse(JsonValue.parse(ask(server.port(), "GET", "/api/intercept", key).body()).get("requests").asBoolean(), "of both");
                for (String name : new String[]{"http10", "dontLog", "interceptRequests"})
                    session.context().settings().remove("proxy.opt." + name);
            });
        });
    }

    /** The tree once it has this many lines; the map is filled on a thread of its own. */
    private static List<JsonValue> tree(WebServer server, String key, String query, int lines) throws Exception {
        List<JsonValue> rows = List.of();
        for (int i = 0; i < 200; i++) {
            rows = JsonValue.parse(ask(server.port(), "GET", "/api/sitemap" + query, key).body()).get("rows").asArray();
            if (rows.size() == lines) return rows;
            Thread.sleep(25);
        }
        throw new AssertionError(lines + " lines were expected, and there are " + rows.size());
    }

    private static String ids(WebServer server, String key, String path) throws Exception {
        return JsonValue.parse(ask(server.port(), "GET", path, key).body()).get("ids").asArray().stream()
                .map(id -> String.valueOf(id.asInt())).collect(java.util.stream.Collectors.joining(","));
    }

    private void target() {
        Harness.test("the site map lists what was requested and linked to, and puts it in scope", () -> {
            Path home = folder();
            File project = home.resolve("work.osuite").toFile();
            serving(project, home, (session, server) -> {
                String key = key(server);
                add(session, "/shop/cart?id=1", 200, "<a href='/shop/pay'>pay</a><a href='http://other.test/x'>x</a>");
                session.context().siteMapChanged(session.context().store().get(0));
                List<JsonValue> hosts = tree(server, key, "", 2);
                Expect.isTrue(hosts.get(0).get("requested").asBoolean() && !hosts.get(1).get("requested").asBoolean(), "a site only linked to is told apart");
                int shop = hosts.get(0).get("id").asInt();
                int folder = tree(server, key, "?open=" + shop, 3).get(1).get("id").asInt();
                List<JsonValue> open = tree(server, key, "?open=" + shop + "," + folder, 5);
                Expect.equal(open.get(2).get("label").asString() + open.get(3).get("label").asString(), "cartpay", "what is in the folder");
                JsonValue items = JsonValue.parse(ask(server.port(), "GET", "/api/sitemap/" + folder + "/items", key).body());
                Expect.equal(items.get("total").asInt(), 2, "both addresses");

                HttpService service = new HttpService("shop.test", 80, false);
                for (String path : new String[]{"/shop/cart", "/shopping", "/"})
                    session.context().addIssue(Issue.builder("At " + path).severity(Issue.Severity.LOW).service(service).path(path).build());
                JsonValue issues = JsonValue.parse(ask(server.port(), "GET", "/api/sitemap/" + folder + "/issues", key).body());
                Expect.equal(issues.get("total").asInt(), 1, "a folder's issues are not those of one whose name begins the same");
                String issue = java.net.URLEncoder.encode(issues.get("issues").at(0).get("key").asString(), StandardCharsets.UTF_8);
                Expect.equal(JsonValue.parse(ask(server.port(), "GET", "/api/issue?key=" + issue, key).body()).get("title").asString(), "At /shop/cart", "its advisory");
                Expect.equal(ask(server.port(), "GET", "/api/issue?key=none", key).status(), 404, "one that is not there");

                Expect.equal(post(server, key, "/api/sitemap/" + folder + "/scope?in=1", "").status(), 200, "into scope");
                Expect.isTrue(session.context().scope().isInScope(service, "/shop/x") && !session.context().scope().isInScope(service, "/else"), "the folder only");
                Expect.equal(tree(server, key, "?inScope=1", 1).get(0).get("label").asString(), "http://shop.test", "the other site is left out");
                Expect.equal(ask(server.port(), "GET", "/api/sitemap?open=x", key).status(), 400, "an id that is no number");
                Expect.equal(post(server, key, "/api/sitemap/999/scope?in=1", "").status(), 409, "a node that is not there");
            });
            serving(project, home, (session, server) -> {
                String key = key(server);
                tree(server, key, "", 2);   // there after reopening, links included
                JsonValue scope = JsonValue.parse(ask(server.port(), "GET", "/api/scope", key).body());
                Expect.equal(scope.get("include").asArray().size(), 1, "and so is the scope");
            });
        });

        Harness.test("a site in the map is opened, copied, saved, reported and deleted for good", () -> {
            Path home = folder();
            File project = home.resolve("work.osuite").toFile();
            serving(project, home, (session, server) -> {
                String key = key(server);
                // The same address twice: the map has the newer, and the older one must not bring the site back.
                for (int i = 0; i < 2; i++) add(session, "/shop/cart", 200, "<a href='/deep/er/pay'>pay</a><a href='http://other.test/x'>x</a>");
                for (LogEntry e : session.context().store().all()) session.context().siteMapChanged(e);
                List<JsonValue> hosts = tree(server, key, "", 2);
                String shop = "/api/sitemap/" + hosts.get(0).get("id").asInt(), other = "/api/sitemap/" + hosts.get(1).get("id").asInt();

                Expect.equal(tree(server, key, "?open=" + ids(server, key, shop + "/branch"), 7).size(), 7, "all of it is opened");
                Expect.equal(tree(server, key, "?open=" + ids(server, key, shop + "/branch?requested=1"), 5).size(), 5, "or what was requested");

                String urls = JsonValue.parse(ask(server.port(), "GET", shop + "/urls", key).body()).get("text").asString();
                Expect.equal(urls, "http://shop.test/shop/cart\nhttp://shop.test/deep/er/pay", "its addresses");
                String links = JsonValue.parse(ask(server.port(), "GET", shop + "/links", key).body()).get("text").asString();
                Expect.equal(links, "http://shop.test/deep/er/pay\nhttp://other.test/x", "the links in it");
                String saved = ask(server.port(), "GET", shop + "/saved", key).body();
                Expect.isTrue(saved.contains("http://shop.test/shop/cart") && !saved.contains("/deep/er/pay]"), "what was requested is saved");
                Expect.equal(ask(server.port(), "GET", other + "/saved", key).status(), 409, "nothing was requested there");
                Expect.equal(post(server, key, other + "/scan?active=1", "").status(), 409, "so nothing is scanned");

                Expect.equal(ask(server.port(), "GET", shop + "/report", key).status(), 409, "no issues yet");
                for (String host : new String[]{"shop.test", "other.test"})
                    session.context().addIssue(Issue.builder("Found on " + host).severity(Issue.Severity.LOW).service(new HttpService(host, 80, false)).path("/").build());
                String report = ask(server.port(), "GET", shop + "/report", key).body();
                Expect.isTrue(report.contains("Found on shop.test") && !report.contains("Found on other.test"), "a report of its issues only");
                Expect.equal(post(server, key, shop + "/delete-issues", "").status(), 200, "its issues are deleted");
                Expect.equal(session.context().issues().stream().map(Issue::title).toList(), List.of("Found on other.test"), "and no others");

                Expect.equal(ask(server.port(), "GET", shop + "/delete", key).status(), 404, "looking deletes nothing");
                Expect.equal(post(server, key, shop + "/delete", "").status(), 200, "deleted");
                tree(server, key, "", 1);
                Expect.equal(post(server, key, shop + "/delete", "").status(), 409, "once");
                Expect.equal(session.context().store().size(), 2, "the history keeps its record");
            });
            serving(project, home, (session, server) -> {
                Thread.sleep(300);   // the map is filled on a thread of its own
                Expect.equal(tree(server, key(server), "", 1).get(0).get("label").asString(), "http://other.test", "still gone after reopening");
            });
        });

        Harness.test("items chosen in the history are marked, copied, saved, scoped and deleted", () -> {
            Path home = folder();
            File project = home.resolve("work.osuite").toFile();
            serving(project, home, (session, server) -> {
                String key = key(server);
                for (String path : new String[]{"/one?a=it's", "/two", "/three"}) add(session, path, 200, "<a href='/next'>x</a>");
                session.context().store().add(new LogEntry("repeater", new HttpService("shop.test", 80, false),
                        new HttpMessage("GET /resent HTTP/1.1\r\n\r\n".getBytes(StandardCharsets.ISO_8859_1))));
                int[] n = session.context().store().all().stream().mapToInt(LogEntry::number).toArray();
                String items = "/api/history/items/", two = "of=" + n[0] + "," + n[1];

                Expect.equal(post(server, key, items + "highlight?colour=red&" + two, "").status(), 200, "highlighted");
                Expect.equal(post(server, key, items + "highlight?colour=plaid&" + two, "").status(), 400, "a colour there is not");
                Expect.equal(post(server, key, items + "notes?of=" + n[0], "look \"here\"").status(), 200, "noted");
                JsonValue row = JsonValue.parse(ask(server.port(), "GET", "/api/history/" + n[0], key).body());
                Expect.equal(row.get("highlight").asString() + row.get("notes").asString(), "redlook \"here\"", "both are in its row");

                String curl = JsonValue.parse(ask(server.port(), "GET", items + "curl?" + two, key).body()).get("text").asString();
                Expect.isTrue(curl.lines().count() == 2 && curl.contains("it'\\''s"), "a command for each, quoted for the shell");
                Expect.equal(JsonValue.parse(ask(server.port(), "GET", items + "links?" + two, key).body()).get("text").asString(), "http://shop.test/next", "each link once");
                String saved = ask(server.port(), "GET", items + "saved?" + two, key).body();
                Expect.isTrue(saved.contains("/two") && !saved.contains("/three"), "only what was chosen is saved");

                Expect.isFalse(JsonValue.parse(ask(server.port(), "GET", items + "scope?of=" + n[1], key).body()).get("inScope").asBoolean(), "not in scope");
                post(server, key, items + "scope?in=1&of=" + n[1], "");
                Expect.isTrue(JsonValue.parse(ask(server.port(), "GET", items + "scope?of=" + n[1], key).body()).get("inScope").asBoolean(), "in scope");
                post(server, key, items + "sitemap?of=" + n[1], "");
                tree(server, key, "", 1);

                Expect.equal(post(server, key, items + "delete?of=" + n[1] + ",999999", "").status(), 200, "deleted");
                Expect.equal(post(server, key, items + "delete?of=" + n[1], "").status(), 409, "once");
                Expect.equal(post(server, key, items + "delete?of=x", "").status(), 400, "a number that is none");
                Expect.equal(session.context().store().size(), 3, "and only that");
            });
            serving(project, home, (session, server) -> {
                String key = key(server);
                Expect.equal(session.context().store().get(0).highlight() + session.context().store().size(), "red3", "kept in the project");
                Expect.equal(post(server, key, "/api/history/clear", "").status(), 200, "cleared");
                Expect.equal(session.context().store().all().stream().map(LogEntry::tool).toList(), List.of("repeater"), "what other tools sent stays");
            });
        });

        Harness.test("scope rules are added, switched off and removed", () -> serving(null, folder(), (session, server) -> {
            String key = key(server);
            var scope = session.context().scope();
            HttpService sub = new HttpService("api.shop.test", 443, true);
            Expect.equal(post(server, key, "/api/scope/include/add?rule=Shop.test&subdomains=1", "").status(), 200, "added");
            Expect.isTrue(scope.isInScope(sub, "/"), "with its subdomains");
            post(server, key, "/api/scope/exclude/add?rule=https%3A%2F%2Fapi.shop.test%2Flogout", "");
            Expect.isFalse(scope.isInScope(sub, "/logout"), "but not what is excluded");
            JsonValue rules = JsonValue.parse(ask(server.port(), "GET", "/api/scope", key).body());
            String rule = java.net.URLEncoder.encode(rules.get("include").at(0).get("text").asString(), StandardCharsets.UTF_8);
            post(server, key, "/api/scope/include/disable?rule=" + rule, "");
            Expect.isFalse(scope.isInScope(sub, "/"), "switched off");
            Expect.equal(post(server, key, "/api/scope/include/remove?rule=" + rule, "").status(), 200, "removed");
            Expect.equal(post(server, key, "/api/scope/include/remove?rule=" + rule, "").status(), 409, "once");
            Expect.equal(post(server, key, "/api/scope/include/add?rule=%20", "").status(), 400, "no address");
        }));
    }

    private void organizer() {
        Harness.test("the Logger has every tool's traffic, and the proxy's history its own", () -> serving(null, folder(), (session, server) -> {
            String key = key(server);
            add(session, "/browsed", 200, "a");
            session.context().store().add(new LogEntry("repeater", new HttpService("shop.test", 80, false),
                    new HttpMessage("GET /resent HTTP/1.1\r\n\r\n".getBytes(StandardCharsets.ISO_8859_1))));
            Expect.equal(JsonValue.parse(ask(server.port(), "GET", "/api/history", key).body()).get("total").asInt(), 1, "the proxy's");
            Expect.equal(JsonValue.parse(ask(server.port(), "GET", "/api/history?tool=", key).body()).get("total").asInt(), 2, "all");
            JsonValue repeated = JsonValue.parse(ask(server.port(), "GET", "/api/history?tool=repeater", key).body());
            Expect.equal(repeated.get("entries").at(0).get("tool").asString() + repeated.get("total").asInt(), "repeater1", "one tool's");
        }));

        Harness.test("an item set aside keeps its status and notes in the project, and outlives the history", () -> {
            Path home = folder();
            File project = home.resolve("work.osuite").toFile();
            serving(project, home, (session, server) -> {
                String key = key(server);
                add(session, "/odd?x=1", 500, "trace");
                LogEntry entry = session.context().store().get(0);
                Expect.equal(post(server, key, "/api/organizer?from=" + entry.number(), "").status(), 200, "set aside");
                session.context().store().remove(entry);
                JsonValue item = JsonValue.parse(ask(server.port(), "GET", "/api/organizer", key).body()).get("items").at(0);
                Expect.equal(item.get("path").asString() + " " + item.get("code").asInt() + " " + item.get("tool").asString(), "/odd?x=1 500 Proxy", "what it is");
                String at = "/api/organizer/" + item.get("id").asInt();
                Expect.equal(post(server, key, at + "/notes", "look \"here\"").status(), 200, "notes");
                Expect.equal(post(server, key, at + "/status", "In progress").status(), 200, "status");
                Expect.equal(post(server, key, at + "/status", "Lost").status(), 400, "a status there is not");
                Expect.isTrue(ask(server.port(), "GET", at + "/response", key).body().endsWith("trace"), "its response");
                int tab = JsonValue.parse(post(server, key, at + "/repeat", "").body()).get("id").asInt();
                Expect.isTrue(ask(server.port(), "GET", "/api/repeater/" + tab + "/request", key).body().startsWith("GET /odd?x=1 "), "in Repeater");
                Expect.equal(post(server, key, "/api/organizer?from=999999", "").status(), 404, "an item that is not there");
            });
            serving(project, home, (session, server) -> {
                String key = key(server);
                JsonValue item = JsonValue.parse(ask(server.port(), "GET", "/api/organizer", key).body()).get("items").at(0);
                Expect.equal(item.get("status").asString() + ": " + item.get("notes").asString(), "In progress: look \"here\"", "there after reopening");
                String at = "/api/organizer/" + item.get("id").asInt() + "/remove";
                Expect.equal(post(server, key, at, "").status(), 200, "removed");
                Expect.equal(post(server, key, at, "").status(), 409, "once");
            });
        });
    }

    /** The scans here are stand-ins: a real one needs the engine and its browser. */
    private void tasks() {
        Harness.test("a task's page has its own issues, traffic and log", () -> serving(null, folder(), (session, server) -> {
            String key = key(server);
            HttpService shop = new HttpService("shop.test", 80, false), other = new HttpService("other.test", 80, false);
            ScanTask scan = new ScanTask(ScanTask.Type.AUDIT, "Crawl and audit of shop.test", "Crawl and audit - Fast");
            scan.sites().add(shop.url(), shop.url() + "/");
            scan.log("first");
            scan.log("second could not be read");
            scan.rules().started("40012", shop.url() + "/a");
            session.context().addTask(scan);
            byte[] request = "GET /a?q=1 HTTP/1.1\r\n\r\n".getBytes(StandardCharsets.ISO_8859_1);
            for (HttpService service : new HttpService[]{shop, other})
                for (String tool : new String[]{"crawl", "audit", "proxy"}) session.context().store().add(new LogEntry(tool, service, new HttpMessage(request)));
            for (String[] found : new String[][]{{"Its own", "Scan " + scan.number}, {"Another's", "Scan 0"}}) {
                Issue issue = Issue.builder(found[0]).severity(Issue.Severity.HIGH).service(shop).path("/a").build();
                issue.addFoundBy(found[1]);
                session.context().addIssue(issue);
            }

            String at = "/api/tasks/" + scan.number;
            JsonValue detail = JsonValue.parse(ask(server.port(), "GET", at, key).body());
            Expect.equal(detail.get("log").at(0).get("line").asString(), "second could not be read", "the newest line first");
            Expect.equal(detail.get("log").at(0).get("type").asString() + detail.get("log").at(1).get("type").asString(), "ErrorInfo", "what went wrong is told apart");
            JsonValue item = detail.get("items").at(0);
            Expect.equal(item.get("requests").asInt() + " " + item.get("parameters").asInt() + " " + item.get("issues").asInt(), "1 1 1", "what the audit sent to the address and found");
            Expect.equal(ask(server.port(), "GET", "/api/history/" + item.get("first").asInt() + "/parameters", key).body(), "[{\"name\":\"q\",\"type\":\"URL\"}]", "the parameters of its first request");
            Expect.equal(JsonValue.parse(ask(server.port(), "GET", at + "/history", key).body()).get("total").asInt(), 2, "what the engine sent to its site");
            JsonValue issues = JsonValue.parse(ask(server.port(), "GET", at + "/issues", key).body());
            Expect.equal(issues.get("total").asInt() + issues.get("issues").at(0).get("title").asString(), "1Its own", "what it found");
            Expect.equal(ask(server.port(), "GET", at + "/else", key).status(), 404, "nothing else");
        }));

        Harness.test("a task is paused, resumed and removed", () -> serving(null, folder(), (session, server) -> {
            String key = key(server);
            ScanTask scan = new ScanTask(ScanTask.Type.AUDIT, "Audit", "Audit - Fast");
            session.context().addTask(scan);
            String at = "/api/tasks/" + scan.number;
            Expect.equal(post(server, key, at + "/pause", "").status(), 200, "paused");
            Expect.equal(scan.state(), ScanTask.State.PAUSED, "it is");
            post(server, key, at + "/resume", "");
            Expect.equal(scan.state(), ScanTask.State.RUNNING, "and runs again");
            Expect.equal(post(server, key, at + "/again", "").status(), 409, "not started here, so not known how to start it again");
            Expect.equal(post(server, key, at + "/burn", "").status(), 400, "no such thing to do");
            scan.setState(ScanTask.State.FINISHED);
            Expect.equal(post(server, key, at + "/resume", "").status(), 409, "a finished task does not run on");
            Expect.equal(post(server, key, at + "/remove", "").status(), 200, "removed");
            Expect.isTrue(scan.cancelled(), "its scan is told to stop");
            Expect.equal(ask(server.port(), "GET", at, key).status(), 404, "gone");
        }));

        Harness.test("a scan that makes no sense is refused before anything is sent", () -> serving(null, folder(), (session, server) -> {
            String key = key(server);
            for (String body : new String[]{"", "[]", "{}", "{\"urls\":[]}",
                    "{\"urls\":[\"shop.test\"],\"configuration\":\"Fast\"}",
                    "{\"urls\":[\"file:///etc/passwd\"],\"configuration\":\"Fast\"}",
                    "{\"urls\":[\"http://\"],\"configuration\":\"Fast\"}",
                    "{\"urls\":[\"http://shop.test/a b\"],\"configuration\":\"Fast\"}",
                    "{\"urls\":[7],\"configuration\":\"Fast\"}",
                    "{\"urls\":[\"http://shop.test/\"],\"configuration\":\"Furious\"}"})
                Expect.equal(post(server, key, "/api/tasks", body).status(), 400, body);
            Expect.equal(session.context().tasks().size(), 0, "no task was made");
        }));
    }

    private static String base64(String latin1) {
        return java.util.Base64.getEncoder().encodeToString(latin1.getBytes(StandardCharsets.ISO_8859_1));
    }

    private void data() {
        Harness.test("data is put through one step after another", () -> serving(null, folder(), (session, server) -> {
            String key = key(server);
            String steps = "\"steps\":[{\"kind\":\"decode\",\"name\":\"URL\"},{\"kind\":\"decode\",\"name\":\"base64\"},{\"kind\":\"hash\",\"name\":\"MD5\"}]";
            JsonValue results = JsonValue.parse(post(server, key, "/api/decoder", "{\"data\":\"" + base64("aGk%3d") + "\"," + steps + "}").body()).get("results");
            Expect.equal(results.at(0).get("data").asString() + " " + results.at(1).get("data").asString(), base64("aGk=") + " " + base64("hi"), "each made from the last");
            byte[] md5 = java.util.Base64.getDecoder().decode(results.at(2).get("data").asString());
            Expect.equal(java.util.HexFormat.of().formatHex(md5), "49f68a5c8493ec2c0bf489821c21fc3b", "the digest of hi");
            results = JsonValue.parse(post(server, key, "/api/decoder", "{\"data\":\"" + base64("zz") + "\",\"steps\":[{\"kind\":\"decode\",\"name\":\"gzip\"},{\"kind\":\"hash\",\"name\":\"MD5\"}]}").body()).get("results");
            Expect.isTrue(results.asArray().size() == 1 && results.at(0).get("error") != null, "it ends at a step that fails");
            Expect.equal(post(server, key, "/api/decoder/smart", "aGVsbG8gd29ybGQ%3D").body(), "{\"decode\":[\"url\",\"base64\"]}", "what it looks like");
            for (String body : new String[]{"", "[]", "{\"data\":\"*\",\"steps\":[]}", "{\"data\":\"\"}", "{\"data\":\"\",\"steps\":[1]}",
                    "{\"data\":\"\",\"steps\":[{\"kind\":\"crypto\",\"name\":\"aes\"}]}"})
                Expect.equal(post(server, key, "/api/decoder", body).status(), 400, body);
        }));

        Harness.test("two pieces of data are compared by words and by bytes", () -> serving(null, folder(), (session, server) -> {
            String key = key(server), sides = "{\"left\":\"" + base64("a cat sat") + "\",\"right\":\"" + base64("a cot sat") + "\",\"words\":";
            JsonValue words = JsonValue.parse(post(server, key, "/api/compare", sides + "true}").body());
            Expect.equal(words.get("differences").asInt(), 1, "one word");
            Expect.equal(words.get("blocks").at(1).get("kind").asString() + words.get("blocks").at(1).get("left").asString(), "modified" + base64("cat"), "the whole word");
            JsonValue bytes = JsonValue.parse(post(server, key, "/api/compare", sides + "false}").body());
            Expect.equal(bytes.get("blocks").at(1).get("left").asString(), base64("a"), "one letter of it");
        }));

        Harness.test("an issue is marked as a false positive and as real again", () -> serving(null, folder(), (session, server) -> {
            String key = key(server);
            Issue issue = Issue.builder("Maybe").severity(Issue.Severity.HIGH).service(new HttpService("shop.test", 80, false)).path("/").build();
            session.context().addIssue(issue);
            String at = "/api/issue?key=" + java.net.URLEncoder.encode(issue.dedupeKey(), StandardCharsets.UTF_8);
            Expect.equal(post(server, key, at + "&false=1", "").status(), 200, "marked");
            Expect.equal(JsonValue.parse(ask(server.port(), "GET", at, key).body()).get("severity").asString(), "False positive", "it says so");
            post(server, key, at + "&false=0", "");
            Expect.isFalse(issue.falsePositive(), "real again");
            Expect.equal(post(server, key, "/api/issue?key=none&false=1", "").status(), 409, "one that is not there");
        }));
    }

    /** A site that answers with the address it was asked for, and keeps every request's query. */
    private static com.sun.net.httpserver.HttpServer echo(java.util.Collection<String> asked) throws java.io.IOException {
        var site = com.sun.net.httpserver.HttpServer.create(new java.net.InetSocketAddress("127.0.0.1", 0), 0);
        site.createContext("/", ex -> {
            asked.add(ex.getRequestURI().getRawQuery());
            byte[] body = ("asked for " + ex.getRequestURI()).getBytes(StandardCharsets.UTF_8);
            ex.sendResponseHeaders(200, body.length);
            ex.getResponseBody().write(body);
            ex.close();
        });
        site.start();
        return site;
    }

    private static JsonValue attackOver(WebServer server, String key, String at) throws Exception {
        for (int i = 0; i < 400; i++) {
            JsonValue found = JsonValue.parse(ask(server.port(), "GET", at, key).body());
            if (!found.get("attack").get("state").asString().equals("Running")) return found;
            Thread.sleep(25);
        }
        throw new AssertionError("the attack did not end");
    }

    private void attacks() {
        Harness.test("an attack puts each payload in its position, and lists what came back", () -> serving(null, folder(), (session, server) -> {
            String key = key(server);
            var asked = new java.util.concurrent.ConcurrentLinkedQueue<String>();
            var site = echo(asked);
            try {
                String target = "http://127.0.0.1:" + site.getAddress().getPort();
                // The section sign is what the desktop marks positions with; here it is a byte like any other.
                String request = "[\"" + base64("GET /\u00a7?a=") + "\",\"" + base64("1") + "\",\"" + base64("&b=") + "\",\"" + base64("2") + "\",\"" + base64(" HTTP/1.1\r\nHost: old\r\n\r\n") + "\"]";
                String start = "{\"target\":\"" + target + "\",\"type\":\"%s\",\"request\":" + request + ",\"sets\":[%s]}";
                String list = "{\"kind\":\"list\",\"items\":[\"x\",\"y\"]}", numbers = "{\"kind\":\"numbers\",\"from\":\"8\",\"to\":\"10\",\"step\":\"1\",\"hex\":true}";
                String at = "/api/attacks/" + JsonValue.parse(post(server, key, "/api/attacks", start.formatted("SNIPER", list)).body()).get("id").asInt();
                JsonValue found = attackOver(server, key, at + "?sort=payload&down=1");
                Expect.equal(new java.util.TreeSet<>(asked).toString(), "[a=1&b=x, a=1&b=y, a=x&b=2, a=y&b=2]", "each position in turn");
                Expect.equal(found.get("results").at(0).get("payload").asString() + found.get("results").at(0).get("status").asInt(), "y200", "sorted, with its answer");
                int number = found.get("results").at(0).get("number").asInt();
                String sent = ask(server.port(), "GET", at + "/" + number + "/request", key).body();
                Expect.isTrue(sent.contains("Host: 127.0.0.1:") && !sent.contains("Host: old"), "the Host is the target's");
                Expect.isTrue(ask(server.port(), "GET", at + "/" + number + "/response", key).body().contains("asked for"), "the response is there");
                Expect.equal(JsonValue.parse(ask(server.port(), "GET", at + "?q=x", key).body()).get("matched").asInt(), 2, "found by payload");

                String post = "[\"" + base64("POST /?c=") + "\",\"\",\"" + base64(" HTTP/1.1\r\nHost: old\r\n\r\none\ntwo\r\nHost: three\n") + "\"]";
                at = "/api/attacks/" + JsonValue.parse(post(server, key, "/api/attacks", start.formatted("SNIPER", list).replace(request, post)).body()).get("id").asInt();
                attackOver(server, key, at);
                Expect.isTrue(ask(server.port(), "GET", at + "/1/request", key).body().endsWith("\r\n\r\none\ntwo\r\nHost: three\n"), "the body keeps its line endings");

                asked.clear();
                at = "/api/attacks/" + JsonValue.parse(post(server, key, "/api/attacks", start.formatted("CLUSTER_BOMB", list + "," + numbers)).body()).get("id").asInt();
                attackOver(server, key, at);
                Expect.equal(new java.util.TreeSet<>(asked).toString(), "[a=x&b=8, a=x&b=9, a=x&b=a, a=y&b=8, a=y&b=9, a=y&b=a]", "every combination");
                Expect.equal(post(server, key, at + "/remove", "").status(), 200, "removed");
                Expect.equal(ask(server.port(), "GET", at, key).status(), 404, "and gone");

                for (String body : new String[]{"", start.formatted("SHOTGUN", list), start.formatted("PITCHFORK", list), start.formatted("SNIPER", ""),
                        start.formatted("SNIPER", "{\"kind\":\"list\",\"items\":[]}"), start.formatted("SNIPER", numbers.replace("\"1\"", "\"0\"")), start.formatted("SNIPER", numbers.replace("\"10\"", "\"60000\"")),
                        start.formatted("SNIPER", numbers.replace("\"8\"", "\"eight\"")), start.formatted("SNIPER", list).replace(target, "shop"),
                        start.formatted("SNIPER", list).replace(",\"" + base64("2") + "\"", ""), start.formatted("SNIPER", list).replace(request, "[\"\"]")})
                    Expect.equal(post(server, key, "/api/attacks", body).status(), 400, body);
            } finally { site.stop(0); }
        }));

        Harness.test("an attack is paused, resumed and stopped", () -> serving(null, folder(), (session, server) -> {
            String key = key(server);
            var asked = new java.util.concurrent.ConcurrentLinkedQueue<String>();
            var site = echo(asked);
            try {
                String body = "{\"target\":\"http://127.0.0.1:" + site.getAddress().getPort() + "\",\"type\":\"SNIPER\",\"request\":[\"" + base64("GET /?a=") + "\",\"\",\""
                        + base64(" HTTP/1.1\r\nHost: x\r\n\r\n") + "\"],\"sets\":[{\"kind\":\"numbers\",\"from\":\"1\",\"to\":\"50000\",\"step\":\"1\"}]}";
                String at = "/api/attacks/" + JsonValue.parse(post(server, key, "/api/attacks", body).body()).get("id").asInt();
                Expect.equal(post(server, key, at + "/pause", "").status(), 200, "paused");
                Expect.equal(attackOver(server, key, at).get("attack").get("state").asString(), "Paused", "it says so");
                post(server, key, at + "/resume", "");
                Expect.equal(post(server, key, at + "/stop", "").status(), 200, "stopped");
                Expect.equal(attackOver(server, key, at).get("attack").get("state").asString(), "Stopped", "for good");
                Thread.sleep(300);   // what was on its way
                int then = asked.size();
                Thread.sleep(300);
                Expect.isTrue(asked.size() == then && then < 50_000, "nothing more is sent");
            } finally { site.stop(0); }
        }));
    }

    private void proxyRules() {
        Harness.test("the proxy's rules are listed, replaced and checked", () -> serving(null, folder(), (session, server) -> {
            String key = key(server);
            JsonValue before = JsonValue.parse(ask(server.port(), "GET", "/api/proxy", key).body());
            Expect.equal(before.get("request").asArray().size(), 4, "the desktop's own rules");
            Expect.isTrue(before.get("responseItems").asArray().size() > before.get("requestItems").asArray().size(), "what a rule can be made of");
            String rule = "{\"enabled\":true,\"op\":\"or\",\"item\":\"URL\",\"relationship\":\"matches\",\"condition\":\"shop\"}";
            Expect.equal(post(server, key, "/api/proxy/rules/request", "{\"rules\":[" + rule + "]}").status(), 200, "replaced");
            Expect.equal(session.proxy().requestRules.size() + session.proxy().requestRules.get(0).condition, "1shop", "only the new one is left");
            String match = "{\"enabled\":true,\"type\":\"request header\",\"match\":\"^X-A.*$\",\"replace\":\"X-A: \u00e9\",\"comment\":\"c\",\"literal\":false}";
            Expect.equal(post(server, key, "/api/proxy/rules/match", "{\"rules\":[" + match.replace("\u00e9", "2") + "]}").status(), 200, "a header rule");
            Expect.equal(session.proxy().matchReplace.get(0).replace, "X-A: 2", "is in use");

            for (String bad : new String[]{rule.replace("shop", "("), rule.replace("shop", " "), rule.replace("URL", "colour"), rule.replace("\"or\"", "\"xor\""),
                    rule.replace("matches", "is https"), "1"})
                Expect.equal(post(server, key, "/api/proxy/rules/request", "{\"rules\":[" + rule + "," + bad + "]}").status(), 400, bad);
            Expect.equal(session.proxy().requestRules.size(), 1, "a list with a bad rule changes nothing");
            for (String bad : new String[]{match.replace("^X-A.*$", "("), match.replace("request header", "request body").replace("^X-A.*$", ""), match.replace("request header", "to server")})
                Expect.equal(post(server, key, "/api/proxy/rules/match", "{\"rules\":[" + bad + "]}").status(), 400, bad);
        }));

        Harness.test("listeners are added, stopped, started and removed", () -> serving(null, folder(), (session, server) -> {
            String key = key(server);
            int port;
            try (var probe = new java.net.ServerSocket(0, 1, java.net.InetAddress.getLoopbackAddress())) {
                port = probe.getLocalPort();
                int count = session.proxy().listeners().size();
                Expect.equal(post(server, key, "/api/proxy/listeners?port=" + port, "").status(), 400, "the port is taken");
                Expect.equal(session.proxy().listeners().size(), count, "and no listener is added");
            }
            Expect.equal(post(server, key, "/api/proxy/listeners?port=" + port, "").status(), 200, "added");
            Expect.isTrue(listens(port), "it listens");
            Expect.equal(session.proxy().listeners().get(1).bindHost(), "127.0.0.1", "to this computer only");
            Expect.equal(post(server, key, "/api/proxy/listeners?port=" + port, "").status(), 400, "not twice");
            Expect.equal(post(server, key, "/api/proxy/listeners/" + port + "/stop", "").status(), 200, "stopped");
            Expect.isTrue(!listens(port), "nothing listens");
            Expect.equal(post(server, key, "/api/proxy/listeners/" + port + "/start", "").status(), 200, "started");
            Expect.isTrue(listens(port), "it listens again");
            Expect.equal(post(server, key, "/api/proxy/listeners/" + port + "/remove", "").status(), 200, "removed");
            Expect.equal(post(server, key, "/api/proxy/listeners/" + port + "/start", "").status(), 409, "and gone");
            for (String bad : new String[]{"", "0", "65536", "x"}) Expect.equal(post(server, key, "/api/proxy/listeners?port=" + bad, "").status(), 400, bad);
        }));

        Harness.test("WebSocket messages are listed newest first, found and read", () -> serving(null, folder(), (session, server) -> {
            String key = key(server);
            for (String text : new String[]{"alpha", "beta"})
                session.context().wsStore().add(new opensuite.core.WebSocketMessage(3, "shop.example", opensuite.core.WebSocketMessage.Direction.C2S,
                        opensuite.core.WebSocketMessage.Op.TEXT, text.getBytes(StandardCharsets.UTF_8), false));
            JsonValue all = JsonValue.parse(ask(server.port(), "GET", "/api/websockets", key).body());
            Expect.equal(all.get("messages").at(0).get("preview").asString(), "beta", "newest first");
            JsonValue found = JsonValue.parse(ask(server.port(), "GET", "/api/websockets?q=ALPHA", key).body());
            Expect.equal(found.get("matched").asInt() + "/" + found.get("total").asInt(), "1/2", "found by its text");
            Expect.equal(ask(server.port(), "GET", "/api/websockets/" + found.get("messages").at(0).get("id").asInt(), key).body(), "alpha", "read");
            Expect.equal(ask(server.port(), "GET", "/api/websockets/2", key).status(), 404, "no such message");
        }));
    }

    private static String setting(WebServer server, String key, String name) throws Exception {
        for (JsonValue g : JsonValue.parse(ask(server.port(), "GET", "/api/settings", key).body()).get("groups").asArray())
            for (JsonValue s : g.get("settings").asArray()) if (s.get("key").asString().equals(name)) return s.get("value").asString() + "|" + s.get("isSet").asBoolean();
        throw new AssertionError("no setting " + name);
    }

    private void settings() {
        Harness.test("settings are the desktop's own, checked, and followed at once", () -> serving(null, folder(), (session, server) -> {
            String key = key(server);
            var settings = session.context().settings();
            Expect.equal(setting(server, key, "proxy.opt.removeAllJs"), "false|true", "as the desktop starts");
            Expect.equal(post(server, key, "/api/settings?key=proxy.opt.removeAllJs", "true").status(), 200, "changed");
            Expect.isTrue(settings.getBool("proxy.opt.removeAllJs", false) && session.proxy().removeAllJavaScript, "kept, and the proxy does it");
            post(server, key, "/api/settings?key=proxy.opt.removeAllJs", "false");
            Expect.isTrue(!session.proxy().removeAllJavaScript, "and stops");
            Expect.equal(post(server, key, "/api/settings?key=repeater.streamTimeout", "").status(), 200, "emptied");
            Expect.equal(settings.get("repeater.streamTimeout", ""), "600", "is the default");

            Expect.equal(post(server, key, "/api/settings?key=oast.mode", "private").status(), 400, "a private server needs an address");
            Expect.equal(post(server, key, "/api/settings?key=oast.server", "https://oast.example").status(), 200, "given one");
            Expect.equal(setting(server, key, "oast.mode"), "private|true", "it is used");
            Expect.equal(post(server, key, "/api/settings?key=oast.token", "s3cret").status(), 200, "a token");
            Expect.equal(setting(server, key, "oast.token"), "|true", "is not given back");
            Expect.isTrue(!ask(server.port(), "GET", "/api/settings", key).body().contains("s3cret"), "anywhere");
            Expect.equal(post(server, key, "/api/settings?key=oast.mode", "none").status(), 200, "turned off");
            Expect.equal(setting(server, key, "oast.mode") + settings.get("oast.server", "?"), "none|true", "with no server left");
            Expect.equal(post(server, key, "/api/collaborator/start", "").status(), 400, "so it does not start");
            post(server, key, "/api/settings?key=oast.mode", "default");
            post(server, key, "/api/settings?key=oast.token", "");

            for (String[] bad : new String[][]{{"proxy.opt.removeAllJs", "yes"}, {"repeater.follow", "sometimes"}, {"repeater.streamTimeout", "-1"}, {"socks.port", "70000"},
                    {"socks.host", "a b"}, {"oast.server", "oast"}})
                Expect.equal(post(server, key, "/api/settings?key=" + bad[0], bad[1]).status(), 400, bad[0]);
            Expect.equal(post(server, key, "/api/settings?key=web.key", "x").status(), 404, "only those listed");
        }));
    }

    /** Call a tool as an agent does; gives what the server said. */
    private static String call(String endpoint, String token, String tool, String arguments) {
        try (var client = java.net.http.HttpClient.newHttpClient()) {
            return client.send(java.net.http.HttpRequest.newBuilder(java.net.URI.create(endpoint)).timeout(java.time.Duration.ofSeconds(20))
                    .header("Content-Type", "application/json").header("Accept", "application/json, text/event-stream").header("Authorization", "Bearer " + token)
                    .POST(java.net.http.HttpRequest.BodyPublishers.ofString("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/call\",\"params\":{\"name\":\"" + tool + "\",\"arguments\":" + arguments + "}}"))
                    .build(), java.net.http.HttpResponse.BodyHandlers.ofString()).body();
        } catch (Exception e) { throw new RuntimeException(e); }
    }

    /** Have the agent call a tool, answer the question it leads to, and give what the agent was told. */
    private static String answered(WebServer server, String key, JsonValue made, String tool, String arguments, String allow) throws Exception {
        var said = java.util.concurrent.CompletableFuture.supplyAsync(() -> call(made.get("endpoint").asString(), made.get("token").asString(), tool, arguments));
        long id = 0;
        for (int i = 0; id == 0 && i < 500; i++) {
            var asked = JsonValue.parse(ask(server.port(), "GET", "/api/agents", key).body()).get("asked").asArray();
            if (!asked.isEmpty()) id = asked.get(0).get("id").asLong(); else Thread.sleep(10);
        }
        Expect.isTrue(id > 0, "the page is asked about " + tool);
        Expect.equal(post(server, key, "/api/agents/asked/" + id + "?allow=" + allow, "").status(), 200, "answered");
        String result = said.get(20, java.util.concurrent.TimeUnit.SECONDS);
        Expect.equal(post(server, key, "/api/agents/asked/" + id + "?allow=1", "").status(), 409, "once only");
        return result;
    }

    private void agents() {
        Harness.test("a service worker another program left is told to leave, and nothing else gets a script", () -> serving(null, folder(), (session, server) -> {
            Answer leave = ask(server.port(), "GET", "/any/sw.js", "Service-Worker: script");
            Expect.equal(leave.status(), 200, "answered at any address");
            Expect.isTrue(leave.body().contains("registration.unregister()"), "with one that removes itself");
            Expect.equal(ask(server.port(), "GET", "/any/sw.js").status(), 404, "asked for otherwise, there is none");
        }));

        Harness.test("an agent's changes wait for the page's answer, and reach the tools", () -> serving(null, folder(), (session, server) -> {
            String key = key(server);
            session.context().settings().set("mcp.port", String.valueOf(freePort()));
            Expect.equal(ask(server.port(), "GET", "/api/agents").status(), 401, "not without the key");
            JsonValue made = JsonValue.parse(post(server, key, "/api/agents?name=Helper", "").body());
            String agent = "/api/agents/" + made.get("id").asLong(), token = made.get("token").asString();
            String listed = ask(server.port(), "GET", "/api/agents", key).body();
            Expect.isTrue(listed.contains("\"Helper\"") && listed.contains("\"Running\"") && !listed.contains(token), "listed, served, and its token not repeated: " + listed.substring(0, 200));

            String on = "{\"intercepting\":true}";
            Expect.isTrue(answered(server, key, made, "set_proxy_intercept_state", on, "0").contains("denied") && !session.proxy().interceptingEnabled, "denied, nothing changes");
            Expect.isTrue(answered(server, key, made, "set_proxy_intercept_state", on, "1").contains("intercepting") && session.proxy().interceptingEnabled, "allowed, it does");
            String draft = "{\"content\":\"GET /draft HTTP/1.1\\r\\nHost: shop.test\\r\\n\\r\\n\",\"targetHostname\":\"shop.test\",\"targetPort\":80,\"usesHttps\":false}";
            Expect.isTrue(answered(server, key, made, "create_repeater_tab", draft, "1").contains("queued"), "a draft");
            Expect.isTrue(session.repeater().tabs().stream().anyMatch(t -> new String(t.request(), java.nio.charset.StandardCharsets.ISO_8859_1).startsWith("GET /draft ")), "is a tab in Repeater");
            Expect.isTrue(answered(server, key, made, "send_to_intruder", draft, "1").contains("cannot be opened in Intruder"), "and one with nowhere to go is not called done");

            String endpoint = made.get("endpoint").asString();
            Expect.equal(post(server, key, agent + "/tool?tool=get_scanner_issues&allowed=0", "").status(), 200, "a tool off");
            Expect.isTrue(call(endpoint, token, "get_scanner_issues", "{}").contains("switched off"), "is refused");
            Expect.equal(post(server, key, agent + "/tool?tool=nonsense&allowed=1", "").status(), 400, "no such tool");
            post(server, key, agent + "/pause", "");
            Expect.isTrue(session.context().mcp().agents().refused(session.context().mcp().agents().all().get(0)), "paused");
            post(server, key, agent + "/resume", "");
            Expect.equal(post(server, key, agent + "/remove", "").status(), 200, "removed");
            Expect.equal(post(server, key, agent + "/pause", "").status(), 409, "gone");
            Expect.isTrue(!session.context().mcp().running(), "with no agent the server stops");
        }));

        Harness.test("an agent that gets no answer is refused, also when Open Suite closes", () -> {
            var ctx = new opensuite.core.SuiteContext();
            AgentsApi impatient = new AgentsApi(ctx.mcp(), 50, () -> { });
            Expect.isTrue(!impatient.ask("a", "set_proxy_intercept_state", ""), "time is up");
            Expect.isTrue(impatient.json().contains("\"asked\":[]"), "and it no longer asks");
            impatient.close();
            AgentsApi patient = new AgentsApi(ctx.mcp(), 60_000, () -> { });
            var waiting = java.util.concurrent.CompletableFuture.supplyAsync(() -> patient.ask("a", "set_proxy_intercept_state", ""));
            for (int i = 0; patient.json().contains("\"asked\":[]") && i < 500; i++) pause();
            patient.close();
            try { Expect.isTrue(!waiting.get(5, java.util.concurrent.TimeUnit.SECONDS), "closed"); }
            catch (Exception e) { throw new RuntimeException(e); }
            Expect.isTrue(!patient.ask("a", "set_proxy_intercept_state", ""), "nor asked after");
        });

        Harness.test("the desktop's extensions are listed without loading them", () -> {
            Path home = folder();
            try { Files.writeString(home.resolve("extensions.tsv"), "Java\t/nowhere/helper.jar\ttrue\n"); }
            catch (java.io.IOException e) { throw new java.io.UncheckedIOException(e); }
            serving(null, home, (session, server) -> {
                JsonValue x = JsonValue.parse(ask(server.port(), "GET", "/api/extensions", key(server)).body()).get("extensions").asArray().get(0);
                Expect.equal(x.get("name").asString() + x.get("found").asBoolean() + x.get("loads").asBoolean(), "helper.jarfalsetrue", "as the desktop left it");
            });
        });
    }

    private static void pause() {
        try { Thread.sleep(10); } catch (InterruptedException e) { throw new RuntimeException(e); }
    }

    private void lookingInto() {
        Harness.test("a sample of tokens is analysed", () -> serving(null, folder(), (session, server) -> {
            String key = key(server);
            JsonValue report = JsonValue.parse(post(server, key, "/api/tokens", "{\"tokens\":[\"aaaa\",\"aaab\",\"aaaaaaaaaaaaaaa\"],\"deviation\":\"5\",\"pad\":\"0\"}").body());
            Expect.isTrue(report.get("summary").asString().contains("tokens analysed : 2"), "the odd length is left out");
            Expect.isTrue(report.get("summary").asString().contains("very poor"), "one bit is graded");
            Expect.isTrue(report.get("characters").asString().contains("position    3 : 1.0000"), "one place differs, by a bit");
            Expect.isTrue(report.get("bits").asString().contains("FIPS monobit") && report.get("bits").asString().contains("Spectral"), "the tests on bits");
            for (String bad : new String[]{"", "{\"tokens\":[]}", "{\"tokens\":[\"a\"]}", "{\"tokens\":[\"a\",\"b\"],\"deviation\":\"x\"}", "{\"tokens\":[\"" + "a".repeat(9000) + "\",\"b\"]}"})
                Expect.equal(post(server, key, "/api/tokens", bad).status(), 400, bad.length() > 80 ? "too long" : bad);
        }));

        Harness.test("the Locator finds text in what every tool sent", () -> serving(null, folder(), (session, server) -> {
            String key = key(server);
            for (String[] seen : new String[][]{{"proxy", "/a", "a <!-- hidden --> Needle"}, {"repeater", "/b", "nothing"}}) {
                LogEntry e = new LogEntry(seen[0], new HttpService("shop.example", 80, false), new HttpMessage(("GET " + seen[1] + " HTTP/1.1\r\nHost: shop.example\r\n\r\n").getBytes(StandardCharsets.ISO_8859_1)));
                e.setResponse(new HttpMessage(("HTTP/1.1 200 OK\r\nContent-Type: text/html\r\n\r\n" + seen[2]).getBytes(StandardCharsets.ISO_8859_1)));
                session.context().store().add(e);
            }
            String all = "&parts=requestHeaders,requestBody,responseHeaders,responseBody";
            JsonValue found = JsonValue.parse(ask(server.port(), "GET", "/api/locate?q=needle" + all, key).body());
            Expect.equal(found.get("found").asInt() + found.get("hits").at(0).get("entry").get("path").asString(), "1/a", "found in a response");
            Expect.equal(JsonValue.parse(ask(server.port(), "GET", "/api/locate?q=needle&case=1" + all, key).body()).get("found").asInt(), 0, "by its case");
            Expect.equal(JsonValue.parse(ask(server.port(), "GET", "/api/locate?q=needle&parts=requestHeaders", key).body()).get("found").asInt(), 0, "only where it was asked to look");
            Expect.equal(JsonValue.parse(ask(server.port(), "GET", "/api/locate?q=needle&invert=1" + all, key).body()).get("hits").at(0).get("entry").get("tool").asString(), "repeater", "those without it");
            Expect.isTrue(JsonValue.parse(ask(server.port(), "GET", "/api/locate?type=COMMENTS", key).body()).get("hits").at(0).get("preview").asString().contains("hidden"), "comments");
            for (String bad : new String[]{"?q=", "?q=(&regex=1", "?type=COLOUR&q=a"}) Expect.equal(ask(server.port(), "GET", "/api/locate" + bad, key).status(), 400, bad);
        }));

        Harness.test("the Collaborator registers, makes addresses and lists who used them", () -> serving(null, folder(), (session, server) -> {
            String key = key(server);
            // A stand-in on this computer: a test registers with nobody else.
            var standIn = com.sun.net.httpserver.HttpServer.create(new java.net.InetSocketAddress("127.0.0.1", 0), 0);
            standIn.createContext("/", ex -> {
                byte[] body = "{}".getBytes(StandardCharsets.UTF_8);
                ex.sendResponseHeaders(200, body.length);
                ex.getResponseBody().write(body);
                ex.close();
            });
            var settings = session.context().settings();
            settings.set("oast.server", "http://127.0.0.1:" + standIn.getAddress().getPort());
            try {
                Expect.equal(post(server, key, "/api/collaborator/address", "").status(), 400, "there is no address before it runs");
                Expect.equal(post(server, key, "/api/collaborator/start", "").status(), 400, "nobody answers yet");
                standIn.start();
                Expect.equal(post(server, key, "/api/collaborator/start", "").status(), 200, "started");
                String first = JsonValue.parse(post(server, key, "/api/collaborator/address", "").body()).get("address").asString();
                String second = JsonValue.parse(post(server, key, "/api/collaborator/address", "").body()).get("address").asString();
                Expect.isTrue(!first.isEmpty() && !first.equals(second), "each address is new");

                var record = opensuite.oast.Collaborator.class.getDeclaredMethod("record", java.util.List.class);
                record.setAccessible(true);
                for (String who : new String[]{"192.0.2.1", "192.0.2.2"})
                    record.invoke(session.context().collaborator(), java.util.List.of(new opensuite.oast.Interaction("dns", first, who, "", "asked by " + who, "", "A")));
                JsonValue state = JsonValue.parse(ask(server.port(), "GET", "/api/collaborator", key).body());
                Expect.isTrue(state.get("running").asBoolean(), "it runs");
                JsonValue newest = state.get("interactions").at(0);
                Expect.equal(newest.get("address").asString(), "192.0.2.2", "newest first");
                Expect.equal(ask(server.port(), "GET", "/api/collaborator/" + newest.get("id").asInt() + "/request", key).body(), "asked by 192.0.2.2", "read");
                Expect.equal(post(server, key, "/api/collaborator/clear", "").status(), 200, "cleared");
                Expect.equal(ask(server.port(), "GET", "/api/collaborator/" + newest.get("id").asInt() + "/request", key).status(), 404, "and gone");
                Expect.equal(post(server, key, "/api/collaborator/stop", "").status(), 200, "stopped");
                Expect.isTrue(!JsonValue.parse(ask(server.port(), "GET", "/api/collaborator", key).body()).get("running").asBoolean(), "it says so");
                Expect.equal(post(server, key, "/api/collaborator/dance", "").status(), 404, "nothing it can do");
            } finally {
                standIn.stop(0);
                settings.set("oast.server", "");
            }
        }));
    }

    private static boolean listens(int port) {
        try (var s = new java.net.Socket(java.net.InetAddress.getLoopbackAddress(), port)) { return true; }
        catch (java.io.IOException e) { return false; }
    }

    private void frame() {
        Harness.test("the event log is newest first and the issues most serious first", () -> serving(null, folder(), (session, server) -> {
            String key = key(server);
            var ctx = session.context();
            ctx.alert("proxy", "first");
            ctx.alert("scanner", "a \"second\"");
            ctx.alert("scanner", "a \"second\"");
            JsonValue log = JsonValue.parse(ask(server.port(), "GET", "/api/eventlog", key).body());
            Expect.equal(log.get("events").at(0).get("message").asString(), "a \"second\"", "the newest");
            Expect.equal(log.get("events").at(0).get("repeats").asInt(), 2, "said twice, listed once");
            HttpService shop = new HttpService("shop.test", 443, true);
            ctx.addIssue(Issue.builder("Low one").severity(Issue.Severity.LOW).service(shop).path("/a").build());
            ctx.addIssue(Issue.builder("High one").severity(Issue.Severity.HIGH).service(shop).path("/b").build());
            Issue wrong = Issue.builder("Not one").severity(Issue.Severity.HIGH).service(shop).path("/c").build();
            wrong.setFalsePositive(true);
            ctx.addIssue(wrong);
            JsonValue issues = JsonValue.parse(ask(server.port(), "GET", "/api/issues", key).body());
            Expect.equal(issues.get("total").asInt(), 3, "all of them");
            Expect.equal(issues.get("issues").at(0).get("title").asString(), "High one", "the most serious");
            Expect.equal(issues.get("issues").at(2).get("severity").asString(), "False positive", "what was ruled out is last");
            Expect.equal(ask(server.port(), "GET", "/api/memory", key).status(), 200, "the memory");
            Expect.equal(ask(server.port(), "GET", "/api/issues").status(), 401, "not without signing in");
        }));
    }

    private static void waitForEvent(BufferedReader lines) throws Exception {
        for (String line; (line = lines.readLine()) != null; ) if (line.equals("event: history")) return;
        throw new AssertionError("the event stream ended");
    }

    private void options() {
        Harness.test("the command line is read, and a mistake is refused", () -> {
            WebMain.Options o = WebMain.Options.parse(new String[]{"a.osuite", "--port", "9001", "--proxy-port", "9002", "--no-open"});
            Expect.equal(o.port() + " " + o.proxyPort() + " " + o.open() + " " + o.project().getName(), "9001 9002 false a.osuite", "as given");
            for (String[] wrong : new String[][]{{"--port"}, {"--port", "0"}, {"--port", "9", "--proxy-port", "9"}, {"notes.txt"}, {"--nonsense"}, {"a.osuite", "b.osuite"}}) {
                boolean refused = false;
                try { WebMain.Options.parse(wrong); } catch (IllegalArgumentException e) { refused = true; }
                Expect.isTrue(refused, String.join(" ", wrong) + " is refused");
            }
        });
    }
}
