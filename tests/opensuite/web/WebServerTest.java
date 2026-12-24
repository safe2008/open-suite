package opensuite.web;

import com.sun.net.httpserver.HttpServer;
import opensuite.core.JsonValue;
import opensuite.core.LogEntry;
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
    private static Answer post(WebServer server, String cookie, String target, String body) throws Exception {
        return exchange(server.port(), "POST", target, body, cookie, "Origin: http://127.0.0.1:" + server.port(), "Content-Length: " + body.length());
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

    private static String cookie(WebServer server) throws Exception {
        URI link = URI.create(server.loginUrl());
        Answer in = ask(server.port(), "GET", link.getRawPath() + "?" + link.getRawQuery());
        Expect.equal(in.status(), 303, "the link signs in");
        return "Cookie: " + in.header("Set-Cookie").split(";")[0];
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
        frame();
        options();
    }

    private void access() {
        Harness.test("nothing is answered without signing in, and a link signs in once", () -> serving(null, folder(), (session, server) -> {
            for (String path : new String[]{"/", "/api/status", "/api/history", "/api/events", "/api/ca.cer"})
                Expect.equal(ask(server.port(), "GET", path).status(), 401, path + " without a cookie");
            URI link = URI.create(server.loginUrl());
            String target = link.getRawPath() + "?" + link.getRawQuery();
            Answer in = ask(server.port(), "GET", target);
            Expect.isTrue(in.header("Set-Cookie").contains("HttpOnly") && in.header("Set-Cookie").contains("SameSite=Strict"),
                    "the cookie is kept from scripts and other sites");
            Expect.equal(ask(server.port(), "GET", target).status(), 403, "the link a second time");
            Expect.equal(ask(server.port(), "GET", "/login?token=").status(), 403, "an empty token");
            String cookie = "Cookie: " + in.header("Set-Cookie").split(";")[0];
            Expect.equal(ask(server.port(), "GET", "/api/status", cookie).status(), 200, "signed in");
            Expect.equal(ask(server.port(), "GET", "/api/status", cookie + "0").status(), 401, "a wrong cookie");
        }));

        Harness.test("a signed-in browser is refused when another site is asking", () -> serving(null, folder(), (session, server) -> {
            String cookie = cookie(server), at = "127.0.0.1:" + server.port();
            Expect.equal(ask(server.port(), "GET", "/api/history", cookie, "Host: evil.test:" + server.port()).status(), 403, "a rebound name");
            Expect.equal(ask(server.port(), "GET", "/api/history", cookie, "Origin: http://evil.test").status(), 403, "another origin");
            Expect.equal(ask(server.port(), "GET", "/api/history", cookie, "Origin: null").status(), 403, "a sandboxed page");
            Expect.equal(ask(server.port(), "GET", "/api/history", cookie, "Origin: http://127.0.0.1:1").status(), 403, "another port");
            Expect.equal(ask(server.port(), "GET", "/api/history", cookie, "Sec-Fetch-Site: same-site").status(), 403, "a same-site page");
            Expect.equal(ask(server.port(), "GET", "/api/history", cookie, "Sec-Fetch-Site: cross-site").status(), 403, "a cross-site page");
            Expect.equal(ask(server.port(), "POST", "/api/history", cookie).status(), 403, "a change with no origin");
            Expect.equal(ask(server.port(), "GET", "/api/history", cookie, "Origin: http://" + at, "Sec-Fetch-Site: same-origin").status(), 200,
                    "its own page");
        }));

        Harness.test("only the pages' own files are served", () -> serving(null, folder(), (session, server) -> {
            String cookie = cookie(server);
            for (String path : new String[]{"/../WebServer.class", "/assets/../../WebServer.class", "/assets/..%2f..%2fWebServer.class", "/WebServer.class"})
                Expect.equal(ask(server.port(), "GET", path, cookie).status(), 404, path);
        }));
    }

    private void history() {
        Harness.test("the history is newest first, filtered and cut to the limit", () -> serving(null, folder(), (session, server) -> {
            String cookie = cookie(server);
            add(session, "/one", 200, "a");
            add(session, "/two?x=\"quoted\"", 404, "b");
            add(session, "/three", 200, "c");
            JsonValue all = JsonValue.parse(ask(server.port(), "GET", "/api/history?limit=2", cookie).body());
            Expect.equal(all.get("total").asInt(), 3, "all counted");
            Expect.equal(all.get("entries").asArray().size(), 2, "two listed");
            Expect.equal(all.get("entries").at(0).get("path").asString(), "/three", "the newest first");
            JsonValue missing = JsonValue.parse(ask(server.port(), "GET", "/api/history?status=4", cookie).body());
            Expect.equal(missing.get("matched").asInt(), 1, "by status");
            Expect.equal(missing.get("entries").at(0).get("path").asString(), "/two?x=\"quoted\"", "quotes survive");
            Expect.equal(JsonValue.parse(ask(server.port(), "GET", "/api/history?q=ONE", cookie).body()).get("matched").asInt(), 1, "by text");
            Expect.equal(ask(server.port(), "GET", "/api/history?limit=x", cookie).status(), 400, "a limit that is no number");
            Expect.equal(ask(server.port(), "GET", "/api/history/999999", cookie).status(), 404, "an item that is not there");
        }));

        Harness.test("a captured page is handed over as bytes, never as a page", () -> serving(null, folder(), (session, server) -> {
            String cookie = cookie(server);
            add(session, "/x", 200, "<script>alert(1)</script>" + "z".repeat(WebServer.SHOWN_BYTES));
            int n = session.context().store().get(0).number();
            Answer a = ask(server.port(), "GET", "/api/history/" + n + "/response", cookie);
            Expect.equal(a.header("Content-Type"), "application/octet-stream", "its type");
            Expect.equal(a.header("X-Content-Type-Options"), "nosniff", "not to be guessed");
            Expect.isTrue(a.header("Content-Disposition").startsWith("attachment"), "a download if opened");
            Expect.equal(a.body().length(), WebServer.SHOWN_BYTES, "cut");
            Expect.isTrue(Integer.parseInt(a.header("X-Full-Length")) > WebServer.SHOWN_BYTES, "and says how long it was");
            Expect.isTrue(ask(server.port(), "GET", "/api/history/" + n + "/response?full=1", cookie).body().length() > WebServer.SHOWN_BYTES, "whole when asked");
        }));
    }

    private void traffic() {
        Harness.test("proxied traffic is announced, listed, saved and there when the project opens again", () -> {
            Path home = folder();
            File project = home.resolve("work.osuite").toFile();
            serving(project, home, (session, server) -> {
                String cookie = cookie(server);
                HttpServer origin = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
                origin.createContext("/", ex -> { ex.sendResponseHeaders(200, 5); ex.getResponseBody().write("hello".getBytes()); ex.close(); });
                origin.start();
                try (Socket events = new Socket(InetAddress.getLoopbackAddress(), server.port())) {
                    events.setSoTimeout(10_000);
                    events.getOutputStream().write(("GET /api/events HTTP/1.1\r\nHost: 127.0.0.1:" + server.port() + "\r\n" + cookie + "\r\n\r\n").getBytes());
                    BufferedReader lines = new BufferedReader(new InputStreamReader(events.getInputStream(), StandardCharsets.UTF_8));
                    waitForEvent(lines);   // the one sent on connecting

                    URI url = URI.create("http://127.0.0.1:" + origin.getAddress().getPort() + "/through-the-proxy");
                    var via = url.toURL().openConnection(new Proxy(Proxy.Type.HTTP, new InetSocketAddress("127.0.0.1", session.proxyPort())));
                    try (InputStream in = via.getInputStream()) { Expect.equal(new String(in.readAllBytes()), "hello", "the proxy forwards"); }
                    waitForEvent(lines);

                    JsonValue list = JsonValue.parse(ask(server.port(), "GET", "/api/history", cookie).body());
                    Expect.equal(list.get("entries").at(0).get("path").asString(), "/through-the-proxy", "listed");
                } finally { origin.stop(0); }
            });
            serving(project, home, (session, server) -> {
                String cookie = cookie(server);
                JsonValue row = JsonValue.parse(ask(server.port(), "GET", "/api/history", cookie).body()).get("entries").at(0);
                Expect.equal(row.get("path").asString(), "/through-the-proxy", "there after reopening");
                Expect.isTrue(ask(server.port(), "GET", "/api/history/" + row.get("number").asInt() + "/response", cookie).body().endsWith("hello"),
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

    private static List<JsonValue> held(WebServer server, String cookie, int count) throws Exception {
        for (int i = 0; i < 200; i++) {
            List<JsonValue> held = JsonValue.parse(ask(server.port(), "GET", "/api/intercept", cookie).body()).get("held").asArray();
            if (held.size() == count) return held;
            Thread.sleep(25);
        }
        throw new AssertionError("there were never " + count + " messages held");
    }

    private void intercept() {
        Harness.test("a held request waits, and is sent as it was edited", () -> serving(null, folder(), (session, server) -> {
            String cookie = cookie(server);
            try (Visit visit = new Visit(session)) {
                Expect.equal(post(server, cookie, "/api/intercept?enabled=1", "").status(), 200, "switched on");
                var answer = visit.send("/pay");
                JsonValue held = held(server, cookie, 1).get(0);
                Expect.equal(held.get("path").asString() + " " + held.get("kind").asString(), "/pay request", "what is held");
                Expect.isTrue(visit.arrived.isEmpty(), "nothing has reached the site");
                String at = "/api/intercept/" + held.get("id").asInt(), shown = ask(server.port(), "GET", at, cookie).body();
                Expect.isTrue(shown.endsWith("\r\n\r\nabc"), "its bytes are shown");

                Expect.equal(post(server, cookie, at + "/forward?edited=1", shown.replace("/pay", "/free").replace("abc", "abcdef")).status(), 200, "forwarded");
                String got = visit.arrived.poll(10, java.util.concurrent.TimeUnit.SECONDS);
                Expect.isTrue(got != null && got.startsWith("POST /free ") && got.endsWith("abcdef"), "the site gets the edit: " + got);
                Expect.isTrue(got.contains("Content-Length: 6"), "with its length put right");
                Expect.isTrue(answer.get(20, java.util.concurrent.TimeUnit.SECONDS).endsWith("real"), "the browser is answered");
                Expect.equal(post(server, cookie, at + "/drop", "").status(), 409, "a second tab acting on it is told it was late");
            }
        }));

        Harness.test("a dropped request never reaches the site, and a held response can be changed", () -> serving(null, folder(), (session, server) -> {
            String cookie = cookie(server);
            try (Visit visit = new Visit(session)) {
                post(server, cookie, "/api/intercept?enabled=1", "");
                var dropped = visit.send("/dropped");
                post(server, cookie, "/api/intercept/" + held(server, cookie, 1).get(0).get("id").asInt() + "/drop", "");
                Expect.isFalse(dropped.get(20, java.util.concurrent.TimeUnit.SECONDS).contains("real"), "no answer from the site");
                Expect.isTrue(visit.arrived.isEmpty(), "the site saw nothing");

                var changed = visit.send("/changed");
                post(server, cookie, "/api/intercept/" + held(server, cookie, 1).get(0).get("id").asInt() + "/forward?holdResponse=1", "");
                JsonValue response = null;
                for (int i = 0; i < 200 && response == null; i++) {
                    for (JsonValue h : JsonValue.parse(ask(server.port(), "GET", "/api/intercept", cookie).body()).get("held").asArray())
                        if (h.get("kind").asString().equals("response")) response = h;
                    Thread.sleep(25);
                }
                Expect.notNull(response, "the response is held");
                String at = "/api/intercept/" + response.get("id").asInt();
                post(server, cookie, at + "/forward?edited=1", ask(server.port(), "GET", at, cookie).body().replace("real", "faked"));
                Expect.isTrue(changed.get(20, java.util.concurrent.TimeUnit.SECONDS).endsWith("faked"), "the browser gets the edit");
            }
        }));

        Harness.test("switching off, and stopping, let everything held go on", () -> {
            var last = new java.util.concurrent.atomic.AtomicReference<java.util.concurrent.CompletableFuture<String>>();
            Visit[] open = new Visit[1];
            serving(null, folder(), (session, server) -> {
                String cookie = cookie(server);
                open[0] = new Visit(session);
                post(server, cookie, "/api/intercept?enabled=1", "");
                var one = open[0].send("/one");
                var two = open[0].send("/two");
                held(server, cookie, 2);
                post(server, cookie, "/api/intercept?enabled=0", "");
                Expect.isTrue(one.get(20, java.util.concurrent.TimeUnit.SECONDS).endsWith("real")
                        && two.get(20, java.util.concurrent.TimeUnit.SECONDS).endsWith("real"), "both are answered");
                held(server, cookie, 0);
                open[0].send("/not-held").get(20, java.util.concurrent.TimeUnit.SECONDS);
                post(server, cookie, "/api/intercept?enabled=1", "");
                last.set(open[0].send("/at-the-end"));
                held(server, cookie, 1);
            });
            try {
                last.get().handle((a, e) -> a).get(20, java.util.concurrent.TimeUnit.SECONDS);   // no thread is left waiting
                open[0].close();
            } catch (Exception e) { throw new RuntimeException(e); }
        });

        Harness.test("holding is changed by the Web App's own pages only", () -> serving(null, folder(), (session, server) -> {
            String cookie = cookie(server);
            Expect.equal(ask(server.port(), "POST", "/api/intercept?enabled=1", cookie, "Content-Length: 0").status(), 403, "no origin");
            Expect.equal(ask(server.port(), "POST", "/api/intercept?enabled=1", cookie, "Origin: http://evil.test", "Content-Length: 0").status(), 403, "another site");
            Expect.equal(ask(server.port(), "GET", "/api/intercept/all/drop", cookie).status(), 404, "a link");
            Expect.isFalse(session.proxy().interceptingEnabled, "still off");
            Expect.equal(post(server, "Cookie: none=1", "/api/intercept?enabled=1", "").status(), 401, "not signed in");
            Expect.equal(post(server, cookie, "/api/intercept?enabled=yes", "").status(), 400, "neither on nor off");
        }));
    }

    private void repeater() {
        Harness.test("an item of the history is repeated from the pages, and still there when the project opens again", () -> {
            Path home = folder();
            File project = home.resolve("work.osuite").toFile();
            serving(project, home, (session, server) -> {
                String cookie = cookie(server);
                add(session, "/again", 200, "x");
                int n = session.context().store().get(0).number();
                int id = JsonValue.parse(post(server, cookie, "/api/repeater?from=" + n, "").body()).get("id").asInt();
                JsonValue tab = JsonValue.parse(ask(server.port(), "GET", "/api/repeater", cookie).body()).get("tabs").at(0);
                Expect.equal(tab.get("host").asString() + ":" + tab.get("port").asInt(), "shop.test:80", "its target");
                String at = "/api/repeater/" + id;
                Expect.isTrue(ask(server.port(), "GET", at + "/request", cookie).body().startsWith("GET /again "), "its request");
                Expect.equal(post(server, cookie, at + "/request?revision=" + tab.get("revision").asInt(), "GET /edited HTTP/1.1\r\n\r\n").status(), 200, "edited");
                Expect.equal(post(server, cookie, at + "/request?revision=" + tab.get("revision").asInt(), "late").status(), 409, "a late edit");
                Expect.equal(post(server, cookie, at + "/title?title=login%20%26%20pay", "").status(), 200, "named");
                for (String wrong : new String[]{"/target?host=a%2Fb&port=80", "/target?host=a%2520b&port=80", "/target?host=a&port=0", "/title?title=", "/send?mode=3", "/explode"})
                    Expect.equal(post(server, cookie, at + wrong, "").status(), 400, wrong);
                Expect.equal(post(server, cookie, "/api/repeater?from=999999", "").status(), 404, "an item that is not there");
                Expect.equal(post(server, cookie, "/api/repeater/77/send", "").status(), 409, "a tab that is not there");
            });
            serving(project, home, (session, server) -> {
                String cookie = cookie(server);
                JsonValue tab = JsonValue.parse(ask(server.port(), "GET", "/api/repeater", cookie).body()).get("tabs").at(0);
                Expect.equal(tab.get("title").asString(), "login & pay", "its name");
                Expect.isTrue(ask(server.port(), "GET", "/api/repeater/" + tab.get("id").asInt() + "/request", cookie).body().startsWith("GET /edited "), "its edit");
            });
        });
    }

    private void frame() {
        Harness.test("the event log is newest first and the issues most serious first", () -> serving(null, folder(), (session, server) -> {
            String cookie = cookie(server);
            var ctx = session.context();
            ctx.alert("proxy", "first");
            ctx.alert("scanner", "a \"second\"");
            ctx.alert("scanner", "a \"second\"");
            JsonValue log = JsonValue.parse(ask(server.port(), "GET", "/api/eventlog", cookie).body());
            Expect.equal(log.get("events").at(0).get("message").asString(), "a \"second\"", "the newest");
            Expect.equal(log.get("events").at(0).get("repeats").asInt(), 2, "said twice, listed once");
            HttpService shop = new HttpService("shop.test", 443, true);
            ctx.addIssue(Issue.builder("Low one").severity(Issue.Severity.LOW).service(shop).path("/a").build());
            ctx.addIssue(Issue.builder("High one").severity(Issue.Severity.HIGH).service(shop).path("/b").build());
            Issue wrong = Issue.builder("Not one").severity(Issue.Severity.HIGH).service(shop).path("/c").build();
            wrong.setFalsePositive(true);
            ctx.addIssue(wrong);
            JsonValue issues = JsonValue.parse(ask(server.port(), "GET", "/api/issues", cookie).body());
            Expect.equal(issues.get("total").asInt(), 3, "all of them");
            Expect.equal(issues.get("issues").at(0).get("title").asString(), "High one", "the most serious");
            Expect.equal(issues.get("issues").at(2).get("severity").asString(), "False positive", "what was ruled out is last");
            Expect.equal(ask(server.port(), "GET", "/api/memory", cookie).status(), 200, "the memory");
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
