package opensuite.web;

import com.sun.net.httpserver.HttpServer;
import opensuite.core.JsonValue;
import opensuite.core.LogEntry;
import opensuite.core.HttpMessage;
import opensuite.core.HttpService;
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
        try (Socket s = new Socket(InetAddress.getLoopbackAddress(), port)) {
            s.setSoTimeout(10_000);
            StringBuilder b = new StringBuilder(method + " " + target + " HTTP/1.1\r\nConnection: close\r\n");
            boolean host = false;
            for (String h : headers) { b.append(h).append("\r\n"); host |= h.startsWith("Host:"); }
            if (!host) b.append("Host: 127.0.0.1:").append(port).append("\r\n");
            s.getOutputStream().write(b.append("\r\n").toString().getBytes(StandardCharsets.ISO_8859_1));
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
