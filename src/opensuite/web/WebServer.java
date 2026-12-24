package opensuite.web;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import opensuite.core.Debug;
import opensuite.core.Json;
import opensuite.core.LogEntry;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The Web App's own HTTP server: its pages, and the internal API they use. It listens on the loopback address only and
 * answers nobody {@link Access} does not know. The public REST API is another service and shares nothing with it.
 *
 * <pre>
 * GET /login?token=...                 sign a browser in, once per token
 * GET /api/status                      the project and the proxy
 * GET /api/history?q=&amp;method=&amp;status=&amp;limit=   the newest matching rows of the proxy's history
 * GET /api/history/{number}            one row
 * GET /api/history/{number}/request    its bytes, and /response; the first megabyte unless full=1
 * GET /api/events                      Server-Sent Events: "history" whenever the history changed
 * GET /api/ca.cer                      the proxy's CA certificate
 * </pre>
 */
public final class WebServer implements AutoCloseable {

    /** Where the built pages are on the class path; see web/ for their source. */
    private static final String PAGES = "/opensuite/web/static";
    private static final Pattern PAGE = Pattern.compile("/(index\\.html|favicon\\.svg|assets/[A-Za-z0-9_.-]+)");
    private static final Pattern ENTRY = Pattern.compile("/api/history/(\\d{1,9})(?:/(request|response))?");
    private static final Map<String, String> TYPES = Map.of(
            "html", "text/html; charset=utf-8", "js", "text/javascript; charset=utf-8",
            "css", "text/css; charset=utf-8", "svg", "image/svg+xml");
    private static final String JSON = "application/json; charset=utf-8", TEXT = "text/plain; charset=utf-8";

    static final int SHOWN_BYTES = 1024 * 1024;
    private static final int MOST_STREAMS = 32;
    private static final long KEEP_ALIVE_MILLIS = 15_000, LEAST_GAP_MILLIS = 250;

    private final WebSession session;
    private final HistoryApi history;
    private final Changes changes = new Changes();
    private final Semaphore streams = new Semaphore(MOST_STREAMS);
    private final HttpServer server;
    private final ExecutorService threads = Executors.newVirtualThreadPerTaskExecutor();
    private final Access access;
    private final Consumer<String> nextLink;

    /**
     * Start serving {@code session} on this port of the loopback address; 0 takes any free port.
     *
     * @param nextLink given a new sign-in link each time one is used up, for another browser
     */
    public WebServer(WebSession session, int port, Consumer<String> nextLink) throws IOException {
        this.nextLink = nextLink;
        this.session = session;
        this.history = new HistoryApi(session.context().store());
        this.server = HttpServer.create(new InetSocketAddress(InetAddress.getByName("127.0.0.1"), port), 0);
        this.access = new Access(server.getAddress().getPort());
        session.context().store().addListener(changes);
        server.setExecutor(threads);
        server.createContext("/", this::handle);
        server.start();
    }

    public int port() { return server.getAddress().getPort(); }

    /** The link that signs a browser in, once. */
    public String loginUrl() { return access.loginUrl(); }

    @Override public void close() {
        session.context().store().removeListener(changes);
        server.stop(0);
        threads.shutdownNow();
    }

    private void handle(HttpExchange ex) {
        try (ex) {
            secure(ex);
            try { route(ex); }
            catch (IllegalArgumentException e) { error(ex, 400, e.getMessage()); }
            catch (RuntimeException e) {
                Debug.error("the Web App could not answer " + ex.getRequestURI().getPath(), e);
                error(ex, 500, "Something went wrong. The details are in Open Suite's log.");
            }
        } catch (IOException e) {
            Debug.log("a browser went away: " + e);
        }
    }

    /** Traffic shown here comes from the sites under test: nothing in it may run, be framed or be guessed at. */
    private static void secure(HttpExchange ex) {
        var h = ex.getResponseHeaders();
        h.set("Content-Security-Policy", "default-src 'none'; script-src 'self'; style-src 'self'; img-src 'self'; "
                + "connect-src 'self'; base-uri 'none'; form-action 'none'; frame-ancestors 'none'");
        h.set("X-Content-Type-Options", "nosniff");
        h.set("Referrer-Policy", "no-referrer");
        h.set("Cross-Origin-Resource-Policy", "same-origin");
        h.set("Cache-Control", "no-store");
    }

    private void route(HttpExchange ex) throws IOException {
        String method = ex.getRequestMethod(), path = ex.getRequestURI().getPath();
        if (!access.fromHere(method, ex.getRequestHeaders())) { error(ex, 403, "This request did not come from the Web App."); return; }
        if (!method.equals("GET")) { error(ex, 405, "Only GET is answered here."); return; }
        if (path.equals("/login")) { signIn(ex); return; }
        if (!access.signedIn(ex.getRequestHeaders())) {
            if (path.startsWith("/api/")) error(ex, 401, "Not signed in.");
            else send(ex, 401, TEXT, bytes("Not signed in. Open the link Open Suite printed in the terminal.\n"));
            return;
        }
        Matcher entry = ENTRY.matcher(path);
        if (entry.matches()) { entry(ex, Integer.parseInt(entry.group(1)), entry.group(2)); return; }
        switch (path) {
            case "/api/status" -> send(ex, 200, JSON, bytes(status()));
            case "/api/history" -> send(ex, 200, JSON, bytes(history.list(HistoryApi.Filter.from(query(ex)))));
            case "/api/events" -> events(ex);
            case "/api/ca.cer" -> certificate(ex);
            case "/" -> page(ex, "/index.html");
            default -> page(ex, path);
        }
    }

    private void signIn(HttpExchange ex) throws IOException {
        String cookie = access.signIn(query(ex).get("token"));
        if (cookie == null) {
            send(ex, 403, TEXT, bytes("This link has been used or is not valid. Open the newest one from the terminal.\n"));
            return;
        }
        ex.getResponseHeaders().set("Set-Cookie", cookie);
        ex.getResponseHeaders().set("Location", "/");
        ex.sendResponseHeaders(303, -1);
        nextLink.accept(access.loginUrl());
    }

    private String status() {
        java.io.File project = session.context().projectFile();
        return "{\"project\":" + (project == null ? "null" : Json.quote(project.getName()))
                + ",\"proxyPort\":" + session.proxyPort() + "}";
    }

    private void entry(HttpExchange ex, int number, String side) throws IOException {
        Optional<LogEntry> found = history.find(number);
        if (found.isEmpty()) { error(ex, 404, "Item " + number + " is no longer in the history."); return; }
        if (side == null) { send(ex, 200, JSON, bytes(HistoryApi.row(found.get()))); return; }
        byte[] raw = HistoryApi.bytes(found.get(), side.equals("request"));
        ex.getResponseHeaders().set("X-Full-Length", String.valueOf(raw.length));
        boolean cut = raw.length > SHOWN_BYTES && !"1".equals(query(ex).get("full"));
        // Bytes from a site under test: a download if anything opens them directly, never a page.
        ex.getResponseHeaders().set("Content-Disposition", "attachment; filename=\"" + number + "-" + side + ".txt\"");
        send(ex, 200, "application/octet-stream", cut ? Arrays.copyOf(raw, SHOWN_BYTES) : raw);
    }

    private void certificate(HttpExchange ex) throws IOException {
        byte[] der;
        try { der = session.proxy().ca().caCertificateDer(); }
        catch (Exception e) { throw new IllegalStateException("the CA certificate could not be read", e); }
        ex.getResponseHeaders().set("Content-Disposition", "attachment; filename=\"open-suite-ca.cer\"");
        send(ex, 200, "application/pkix-cert", der);
    }

    private void events(HttpExchange ex) throws IOException {
        if (!streams.tryAcquire()) { error(ex, 503, "Too many tabs are open."); return; }
        try {
            ex.getResponseHeaders().set("Content-Type", "text/event-stream");
            ex.sendResponseHeaders(200, 0);
            OutputStream out = ex.getResponseBody();
            // Sent at once, so a tab that lost the connection catches up on what it missed.
            long seen = changes.stamp();
            write(out, "event: history\ndata: {}\n\n");
            while (true) {
                long now = changes.await(seen, KEEP_ALIVE_MILLIS);
                write(out, now == seen ? ": still here\n\n" : "event: history\ndata: {}\n\n");
                seen = now;
                Thread.sleep(LEAST_GAP_MILLIS);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();   // the server is closing
        } finally {
            streams.release();
        }
    }

    private static void page(HttpExchange ex, String path) throws IOException {
        if (path.startsWith("/api/") || !PAGE.matcher(path).matches()) { error(ex, 404, "There is nothing at this address."); return; }
        try (InputStream in = WebServer.class.getResourceAsStream(PAGES + path)) {
            if (in == null) {
                if (path.equals("/index.html")) send(ex, 503, TEXT, bytes("The Web App's pages were not built. Install Node and run ./build.sh.\n"));
                else error(ex, 404, "There is nothing at this address.");
                return;
            }
            send(ex, 200, TYPES.getOrDefault(path.substring(path.lastIndexOf('.') + 1), "application/octet-stream"), in.readAllBytes());
        }
    }

    private static Map<String, String> query(HttpExchange ex) {
        Map<String, String> out = new HashMap<>();
        String raw = ex.getRequestURI().getRawQuery();
        if (raw == null) return out;
        for (String pair : raw.split("&")) {
            int eq = pair.indexOf('=');
            if (eq > 0) out.put(URLDecoder.decode(pair.substring(0, eq), StandardCharsets.UTF_8),
                    URLDecoder.decode(pair.substring(eq + 1), StandardCharsets.UTF_8));
        }
        return out;
    }

    private static void error(HttpExchange ex, int status, String message) throws IOException {
        send(ex, status, JSON, bytes("{\"error\":" + Json.quote(message) + "}"));
    }

    private static void send(HttpExchange ex, int status, String type, byte[] body) throws IOException {
        ex.getResponseHeaders().set("Content-Type", type);
        ex.sendResponseHeaders(status, body.length == 0 ? -1 : body.length);
        if (body.length > 0) ex.getResponseBody().write(body);
    }

    private static void write(OutputStream out, String text) throws IOException {
        out.write(bytes(text));
        out.flush();
    }

    private static byte[] bytes(String s) { return s.getBytes(StandardCharsets.UTF_8); }
}
