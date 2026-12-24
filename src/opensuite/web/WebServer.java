package opensuite.web;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import opensuite.core.Debug;
import opensuite.core.HttpMessage;
import opensuite.core.Issue;
import opensuite.core.Json;
import opensuite.core.LogEntry;
import opensuite.core.ScanTask;
import opensuite.core.SuiteContext;
import opensuite.core.WebSocketStore;
import opensuite.organizer.OrganizerItem;
import opensuite.repeater.RepeaterSession;
import opensuite.report.Export;
import opensuite.report.Report;
import opensuite.web.Changes.Topic;

import java.io.BufferedWriter;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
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
 * POST /api/login                      the key for the token in the body, once per token; the rest of the API asks for it in
 *                                      the header {@link Access#KEY_HEADER}
 * GET /api/status                      the project and the proxy
 * GET /api/history?tool=&amp;q=&amp;method=&amp;status=&amp;limit=   the newest matching rows of the proxy's history, or
 *                                      of another tool's traffic; an empty tool is all of them
 * GET /api/history/{number}            one row
 * GET /api/history/{number}/request    its bytes, and /response; the first megabyte unless full=1. /parameters is a list
 * GET /api/history/items/{what}?of=    of the items with these numbers: scope says whether all are in it, links and curl
 *                                      are text to copy, and saved is a file of them
 * POST /api/history/items/{what}?of=   scope?in=, scan?active=, highlight?colour=, notes with them in the body, sitemap or
 *                                      delete; /api/history/clear empties the proxy's history
 * GET /api/intercept                   whether messages are held, and those that are, oldest first
 * GET /api/intercept/{id}              the bytes of a held message; the first megabyte unless full=1
 * POST /api/intercept?enabled=&amp;requests=&amp;responses=   hold messages, and which
 * POST /api/intercept/{id}/forward     let it go on; edited=1 sends the body of this request in its place, and
 *                                      holdResponse=1 holds the answer to it
 * POST /api/intercept/{id}/drop        end it here
 * POST /api/intercept/all/forward      every held message, and /drop
 * GET /api/repeater                    Repeater's tabs
 * GET /api/repeater/{id}/request       a tab's bytes, and /response; the first megabyte unless full=1
 * POST /api/repeater/groups?name=&amp;collapsed=  fold a group of tabs away, or open it
 * POST /api/repeater?from=             a new tab, on an item of the history or blank; gives its id
 * POST /api/repeater/{id}/request?revision=   replace the request with the body, if it is still that revision
 * POST /api/repeater/{id}/send?mode=   send it over HTTP/1 or 2; also /cancel, /close, /title?title=, /back and
 *                                      /forward through its sends, /group?name= and /target?host=&amp;port=&amp;secure=
 * GET /api/sitemap?open=&amp;inScope=      the tree, with the nodes whose ids are listed opened
 * GET /api/sitemap/{id}/items          the addresses at or below a node, and /issues; POST /api/sitemap/{id}/scope?in=
 * GET /api/sitemap/{id}/branch?requested=   the nodes to open to see all of it; /urls and /links are text to copy, and
 *                                      /saved and /report files of its requests and its issues
 * POST /api/sitemap/{id}/delete        take it out of the map; /delete-issues, and /scan?active= audits what was requested
 * GET /api/scope                       its rules; POST /api/scope/{include|exclude}/{add|remove|enable|disable}?rule=
 * GET /api/issue?key=                  an advisory; /api/issue/request and /response for its evidence
 * GET /api/organizer                   what was set aside, and /{id}/request and /response
 * POST /api/organizer?from=            set an item of the history aside; /{id}/{status|notes} has the new one in the body,
 *                                      /{id}/remove, and /{id}/repeat opens a Repeater tab and gives its id
 * GET /api/tasks                       the Dashboard's tasks; /{number} is one with its log and what it audited,
 *                                      /{number}/issues and /{number}/history?q= what it found and sent
 * POST /api/tasks                      start the scan in the body; /{number}/{pause|resume|again|remove}
 * GET /api/decoder                     the names of the transforms; POST /api/decoder runs steps on data and
 *                                      POST /api/decoder/smart names the decodes the data in the body needs
 * POST /api/compare                    the differences of two pieces of data
 * POST /api/issue?key=&amp;false=        mark an issue as a false positive, or as real again
 * GET /api/agents                      the agents, the tools they may use and what they ask to be allowed
 * POST /api/agents?name=               make one; gives its token this once. /{id}/{pause|resume|rename|remove|token|tool}
 * POST /api/agents/all?paused=         pause all, or let them run
 * POST /api/agents/asked/{id}?allow=   answer what one asks
 * GET /api/extensions                  the extensions and scripts the desktop keeps
 * GET /api/settings                    the settings the tools here follow; POST /api/settings?key= has the new value in the body
 * GET /api/collaborator                its state and what it was told; /{id}/{request|response} is one side of an interaction
 * POST /api/collaborator/{what}        start, stop, poll or clear it, or make an address
 * GET /api/locate?q=&amp;type=&amp;parts=     what the Locator finds in all traffic
 * POST /api/tokens                     the Sequencer's analysis of the tokens in the body
 * GET /api/proxy                       the proxy's listeners and rules, and what a rule can be made of
 * POST /api/proxy/rules/{kind}         put the rules in the body in place of the request, response, match or websocket rules
 * POST /api/proxy/listeners?port=&amp;all=  add a listener; /{port}/{start|stop|remove}
 * GET /api/websockets?q=               the WebSocket messages, newest first; /{id} is what one carried
 * GET /api/attacks                     Intruder's attacks; /{id}?sort=&amp;down=&amp;q= is the results of one and
 *                                      /{id}/{number}/{request|response} one side of an exchange
 * GET /api/attacks/lists               the bundled payload lists the "Add from list" chooser offers
 * POST /api/attacks                    start the attack in the body; /{id}/{pause|resume|stop|remove}
 * GET /api/eventlog                    what Open Suite has reported, newest first
 * GET /api/issues                      every issue, most serious first
 * GET /api/memory                      the memory in use
 * GET /api/events                      Server-Sent Events: the name of each {@link Changes.Topic} whenever it changed
 * GET /api/ca.cer                      the proxy's CA certificate; it is no secret, and a download cannot send the key
 * </pre>
 */
public final class WebServer implements AutoCloseable {

    /** Where the built pages are on the class path; see web/ for their source. */
    private static final String PAGES = "/opensuite/web/static";
    private static final Pattern PAGE = Pattern.compile("/(index\\.html|favicon\\.svg|assets/[A-Za-z0-9_.-]+)");
    private static final Pattern ENTRY = Pattern.compile("/api/history/(\\d{1,9})(?:/(request|response|parameters))?");
    private static final Pattern ITEMS = Pattern.compile("/api/history/items/([a-z]+)");
    private static final Pattern HELD = Pattern.compile("/api/intercept/(\\d{1,18})");
    private static final Pattern RELEASE = Pattern.compile("/api/intercept/(\\d{1,18}|all)/(forward|drop)");
    private static final Pattern NODE = Pattern.compile("/api/sitemap/(\\d{1,18})/([a-z-]+)");
    private static final Pattern KEPT = Pattern.compile("/api/organizer/(\\d{1,18})/([a-z]+)");
    private static final Pattern AGENT = Pattern.compile("/api/agents/(\\d{1,9})/([a-z]+)");
    private static final Pattern ASKED = Pattern.compile("/api/agents/asked/(\\d{1,18})");
    private static final Pattern INTERACTION = Pattern.compile("/api/collaborator/(\\d{1,18})/(request|response)");
    private static final Pattern COLLABORATE = Pattern.compile("/api/collaborator/([a-z]+)");
    private static final Pattern LISTENER = Pattern.compile("/api/proxy/listeners/(\\d{1,5})/([a-z]+)");
    private static final Pattern PROXY_RULES = Pattern.compile("/api/proxy/rules/([a-z]+)");
    private static final Pattern MESSAGE = Pattern.compile("/api/websockets/(\\d{1,9})");
    private static final Pattern ATTACK = Pattern.compile("/api/attacks/(\\d{1,18})(?:/([a-z]+))?");
    private static final Pattern RESULT = Pattern.compile("/api/attacks/(\\d{1,18})/(\\d{1,9})/(request|response)");
    private static final Pattern TASK = Pattern.compile("/api/tasks/(\\d{1,9})(?:/([a-z]+))?");
    private static final Pattern RULE = Pattern.compile("/api/scope/(include|exclude)/([a-z]+)");
    private static final Map<String, String> TYPES = Map.of(
            "html", "text/html; charset=utf-8", "js", "text/javascript; charset=utf-8",
            "css", "text/css; charset=utf-8", "svg", "image/svg+xml");
    private static final String JSON = "application/json; charset=utf-8", TEXT = "text/plain; charset=utf-8";

    private static final String GONE = "This is no longer in the site map.", NOT_REQUESTED = "Nothing here has been requested yet.",
            NOT_IN_HISTORY = "This is no longer in the history.";

    static final int SHOWN_BYTES = 1024 * 1024;
    private static final Pattern TAB = Pattern.compile("/api/repeater/(\\d{1,18})/([a-z]+)");
    /** The largest edited message taken. */
    private static final int MOST_EDITED_BYTES = 64 * 1024 * 1024;
    /**
     * The Web App has no service worker, so a browser that asks for one kept it from another program that had this address before,
     * and shows that program's pages in place of these. This one takes its place, leaves, and opens the pages again.
     */
    private static final String LEAVE = """
            self.addEventListener('install', () => self.skipWaiting())
            self.addEventListener('activate', (e) => e.waitUntil((async () => {
              await self.registration.unregister()
              for (const page of await self.clients.matchAll({ type: 'window', includeUncontrolled: true })) {
                const url = new URL(page.url)
                // Another address, as going to the same one with a # does not load it again.
                url.searchParams.set('again', Date.now())
                await page.navigate(url).catch(() => {})
              }
            })()))
            """;
    private static final int MOST_STREAMS = 32;
    private static final long KEEP_ALIVE_MILLIS = 15_000, LEAST_GAP_MILLIS = 250;

    private final WebSession session;
    private final HistoryApi history;
    private final HistoryItems items;
    private final RepeaterApi repeater;
    private final SuiteApi suite;
    private final TargetApi target;
    private final OrganizerApi organizer;
    private final TasksApi tasks;
    private final AttacksApi attacks;
    private final ProxyApi proxy;
    private final SettingsApi settings;
    private final AgentsApi agents;
    private static final long AGENT_WAITS_MILLIS = 120_000;
    private final CollaboratorApi collaborator;
    private final Changes changes = new Changes();
    private final SuiteContext.ScopeListener scopeChanged = () -> { changes.changed(Topic.SCOPE); changes.changed(Topic.SITEMAP); };
    private final WebSocketStore.Listener messageSeen = m -> changes.changed(Topic.WEBSOCKETS);
    private final Consumer<String> settingChanged = key -> changes.changed(Topic.SETTINGS);
    private final SuiteContext.TaskListener taskChanged = t -> changes.changed(Topic.TASKS);
    private final SuiteContext.AlertListener eventLogged = a -> changes.changed(Topic.EVENTLOG);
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
        this.items = new HistoryItems(session.context(), () -> changes.changed(Topic.HISTORY));
        this.repeater = new RepeaterApi(session.repeater());
        this.server = HttpServer.create(new InetSocketAddress(InetAddress.getByName("127.0.0.1"), port), 0);
        this.access = new Access(server.getAddress().getPort());
        this.suite = new SuiteApi(session.context());
        this.target = new TargetApi(session.context(), session.siteMap());
        session.siteMap().onChange(() -> changes.changed(Topic.SITEMAP));
        session.context().addScopeListener(scopeChanged);
        this.tasks = new TasksApi(session);
        this.agents = new AgentsApi(session.context().mcp(), AGENT_WAITS_MILLIS, () -> changes.changed(Topic.AGENTS));
        this.settings = new SettingsApi(session.context().settings(), session::applySettings);
        session.context().settings().addListener(settingChanged);
        this.collaborator = new CollaboratorApi(session.context().collaborator(), () -> changes.changed(Topic.COLLABORATOR));
        this.proxy = new ProxyApi(session.proxy(), session.context().wsStore(), () -> changes.changed(Topic.PROXY));
        session.context().wsStore().addListener(messageSeen);
        this.attacks = new AttacksApi(session.context(), () -> changes.changed(Topic.ATTACKS));
        session.context().addTaskListener(taskChanged);
        this.organizer = new OrganizerApi(session.context().organizer());
        session.context().organizer().addListener(() -> changes.changed(Topic.ORGANIZER));
        session.context().store().addListener(changes);
        session.context().addIssueListener(changes);
        session.context().addAlertListener(eventLogged);
        session.interceptor().onChange(() -> changes.changed(Topic.INTERCEPT));
        session.repeater().onChange(() -> changes.changed(Topic.REPEATER));
        server.setExecutor(threads);
        server.createContext("/", this::handle);
        server.start();
    }

    public int port() { return server.getAddress().getPort(); }

    /** The link that signs a browser in, once. */
    public String loginUrl() { return access.loginUrl(); }

    @Override public void close() {
        session.context().store().removeListener(changes);
        session.context().removeIssueListener(changes);
        session.context().removeAlertListener(eventLogged);
        session.context().removeScopeListener(scopeChanged);
        session.context().removeTaskListener(taskChanged);
        attacks.close();
        agents.close();
        session.context().settings().removeListener(settingChanged);
        session.context().collaborator().stop();
        session.context().wsStore().removeListener(messageSeen);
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
        boolean get = method.equals("GET");
        if (!access.namesThis(ex.getRequestHeaders())) { error(ex, 403, "This address is not the Web App's."); return; }
        if (!get && !method.equals("POST")) { error(ex, 405, "Only GET and POST are answered here."); return; }
        // The pages are the same for everyone and hold nothing of the project's, so a link to them works from anywhere.
        if (get && "script".equals(ex.getRequestHeaders().getFirst("Service-Worker"))) { send(ex, 200, "text/javascript; charset=utf-8", bytes(LEAVE)); return; }
        if (get && !path.startsWith("/api/")) { page(ex, path.equals("/") ? "/index.html" : path); return; }
        if (!access.fromHere(method, ex.getRequestHeaders())) { error(ex, 403, "This request did not come from the Web App."); return; }
        if (path.equals("/api/login") && !get) { signIn(ex); return; }
        if (path.equals("/api/ca.cer") && get) { certificate(ex); return; }
        if (!access.signedIn(ex.getRequestHeaders())) { error(ex, 401, "Not signed in."); return; }
        if (get) read(ex, path);
        else change(ex, path);
    }

    private void change(HttpExchange ex, String path) throws IOException {
        Map<String, String> query = query(ex);
        Interceptor interceptor = session.interceptor();
        Matcher release = RELEASE.matcher(path), tab = TAB.matcher(path);
        Matcher node = NODE.matcher(path), rule = RULE.matcher(path);
        if (node.matches()) { changeNode(ex, Long.parseLong(node.group(1)), node.group(2), query); return; }
        Matcher chosen = ITEMS.matcher(path);
        if (chosen.matches()) { changeItems(ex, items.of(query.getOrDefault("of", "")), chosen.group(1), query); return; }
        if (path.equals("/api/history/clear")) {
            items.clear();
            send(ex, 200, JSON, bytes("{}"));
            return;
        }
        String answer = switch (path) {
            case "/api/decoder" -> DataApi.transform(new String(edited(ex), StandardCharsets.UTF_8));
            case "/api/decoder/smart" -> DataApi.smart(edited(ex));
            case "/api/attacks" -> "{\"id\":" + attacks.start(new String(edited(ex), StandardCharsets.UTF_8)) + "}";
            case "/api/tokens" -> DataApi.tokens(new String(edited(ex), StandardCharsets.UTF_8));
            case "/api/compare" -> DataApi.compare(new String(edited(ex), StandardCharsets.UTF_8));
            default -> null;
        };
        if (answer != null) { send(ex, 200, JSON, bytes(answer)); return; }
        if (path.equals("/api/agents")) { send(ex, 200, JSON, bytes(agents.add(query.getOrDefault("name", "")))); return; }
        if (path.equals("/api/agents/all")) {
            agents.pauseAll(flag(query, "paused"));
            send(ex, 200, JSON, bytes("{}"));
            return;
        }
        Matcher question = ASKED.matcher(path), agent = AGENT.matcher(path);
        if (question.matches()) {
            if (agents.answer(Long.parseLong(question.group(1)), flag(query, "allow"))) send(ex, 200, JSON, bytes("{}"));
            else error(ex, 409, "This was answered already, or its time was up.");
            return;
        }
        if (agent.matches()) {
            String done = agents.change(Integer.parseInt(agent.group(1)), agent.group(2), query);
            if (done == null) error(ex, 409, "This agent was removed.");
            else send(ex, 200, JSON, bytes(done));
            return;
        }
        if (path.equals("/api/settings")) {
            if (settings.set(query.getOrDefault("key", ""), new String(edited(ex), StandardCharsets.UTF_8))) send(ex, 200, JSON, bytes("{}"));
            else error(ex, 404, "There is no such setting here.");
            return;
        }
        if (path.equals("/api/issue")) {
            if (suite.setFalsePositive(query.getOrDefault("key", ""), flag(query, "false"))) send(ex, 200, JSON, bytes("{}"));
            else error(ex, 409, "This issue was removed.");
            return;
        }
        Matcher asked = COLLABORATE.matcher(path);
        if (asked.matches()) {
            Optional<String> done = collaborator.act(asked.group(1));
            if (done.isEmpty()) error(ex, 404, "The Collaborator cannot do this.");
            else send(ex, 200, JSON, bytes(done.get()));
            return;
        }
        Matcher listener = LISTENER.matcher(path), rules = PROXY_RULES.matcher(path);
        if (path.equals("/api/proxy/listeners")) {
            Map<String, String> q = query(ex);
            String port = q.getOrDefault("port", "").strip();
            proxy.addListener(port.matches("\\d{1,5}") ? Integer.parseInt(port) : 0, "1".equals(q.get("all")));
            send(ex, 200, JSON, bytes("{}"));
            return;
        }
        if (listener.matches()) {
            if (proxy.changeListener(Integer.parseInt(listener.group(1)), listener.group(2))) send(ex, 200, JSON, bytes("{}"));
            else error(ex, 409, "This listener was removed.");
            return;
        }
        if (rules.matches() && proxy.setRules(rules.group(1), new String(edited(ex), StandardCharsets.UTF_8))) {
            send(ex, 200, JSON, bytes("{}"));
            return;
        }
        Matcher attack = ATTACK.matcher(path);
        if (attack.matches() && attack.group(2) != null) {
            if (attacks.change(Long.parseLong(attack.group(1)), attack.group(2))) send(ex, 200, JSON, bytes("{}"));
            else error(ex, 409, "This attack was removed.");
            return;
        }
        Matcher task = TASK.matcher(path);
        if (path.equals("/api/tasks")) {
            send(ex, 200, JSON, bytes("{\"number\":" + tasks.start(new String(edited(ex), StandardCharsets.UTF_8)) + "}"));
            return;
        }
        if (task.matches() && task.group(2) != null) {
            Optional<ScanTask> found = tasks.find(Integer.parseInt(task.group(1)));
            if (found.isEmpty() || !tasks.change(found.get(), task.group(2))) error(ex, 409, "This task was removed, or cannot do this now.");
            else send(ex, 200, JSON, bytes("{}"));
            return;
        }
        if (path.startsWith("/api/organizer")) { organize(ex, path, query); return; }
        if (rule.matches()) { changeTarget(ex, target.changeScope(rule.group(1), rule.group(2), query)); return; }
        if (path.equals("/api/repeater/groups")) {
            if (repeater.collapse(query)) send(ex, 200, JSON, bytes("{}"));
            else error(ex, 409, "This group has no tabs any more.");
            return;
        }
        if (path.equals("/api/repeater")) { newTab(ex, query.get("from")); return; }
        if (tab.matches()) { tab(ex, Long.parseLong(tab.group(1)), tab.group(2), query); return; }
        if (path.equals("/api/intercept")) {
            if (query.containsKey("requests")) interceptor.holdRequests(flag(query, "requests"));
            if (query.containsKey("responses")) interceptor.holdResponses(flag(query, "responses"));
            if (query.containsKey("enabled")) interceptor.hold(flag(query, "enabled"));
        } else if (release.matches()) {
            boolean forward = release.group(2).equals("forward");
            if (release.group(1).equals("all")) interceptor.releaseAll(forward);
            else {
                long id = Long.parseLong(release.group(1));
                byte[] edited = null;
                if (forward && flag(query, "edited")) {
                    edited = edited(ex);
                    if (edited.length == 0) throw new IllegalArgumentException("The edited message is empty. Drop it instead.");
                }
                boolean released = forward ? interceptor.forward(id, edited, flag(query, "holdResponse")) : interceptor.drop(id);
                if (!released) { error(ex, 409, "This message was already forwarded or dropped."); return; }
            }
        } else {
            error(ex, 404, "There is nothing at this address.");
            return;
        }
        send(ex, 200, JSON, bytes(interceptor.json()));
    }

    private void organize(HttpExchange ex, String path, Map<String, String> query) throws IOException {
        Matcher kept = KEPT.matcher(path);
        if (path.equals("/api/organizer")) {
            Optional<LogEntry> found = history.find(number(query.getOrDefault("from", ""), "from"));
            if (found.isEmpty()) { error(ex, 404, "This item is no longer in the history."); return; }
            organizer.add(found.get());
        } else if (!kept.matches()) {
            error(ex, 404, "There is nothing at this address.");
            return;
        } else if (kept.group(2).equals("repeat")) {
            Optional<OrganizerItem> found = organizer.find(Long.parseLong(kept.group(1))).filter(i -> i.service != null && i.request != null);
            if (found.isEmpty()) error(ex, 409, "This item was removed, or has no request.");
            else send(ex, 200, JSON, bytes("{\"id\":" + session.repeater().add(found.get().service, found.get().request.raw()) + "}"));
            return;
        } else if (!organizer.change(Long.parseLong(kept.group(1)), kept.group(2), new String(edited(ex), StandardCharsets.UTF_8))) {
            error(ex, 409, "This item was removed.");
            return;
        }
        send(ex, 200, JSON, bytes("{}"));
    }

    private void changeNode(HttpExchange ex, long id, String what, Map<String, String> query) throws IOException {
        switch (what) {
            case "scope" -> changeTarget(ex, target.setInScope(id, flag(query, "in")));
            case "delete" -> changeTarget(ex, target.delete(id));
            case "delete-issues" -> {
                var here = target.issuesOf(id);
                here.ifPresent(session.context()::removeIssuesWhere);
                changeTarget(ex, here.isPresent());
            }
            case "scan" -> {
                boolean active = flag(query, "active");
                var requested = target.requested(id);
                if (requested.isEmpty()) error(ex, 409, GONE);
                else scan(ex, requested.get(), active);
            }
            default -> error(ex, 404, "There is nothing at this address.");
        }
    }

    private void node(HttpExchange ex, long id, String what) throws IOException {
        Optional<String> found;
        switch (what) {
            case "items" -> found = target.items(id);
            case "issues" -> found = target.issuesOf(id).map(suite::issues);
            case "branch" -> found = target.branch(id, flag(query(ex), "requested"));
            case "urls" -> found = target.urls(id);
            case "links" -> found = target.links(id);
            case "saved" -> { saved(ex, id); return; }
            case "report" -> { report(ex, id); return; }
            default -> { error(ex, 404, "There is nothing at this address."); return; }
        }
        if (found.isEmpty()) error(ex, 404, GONE);
        else send(ex, 200, JSON, bytes(found.get()));
    }

    private void scan(HttpExchange ex, List<LogEntry> requested, boolean active) throws IOException {
        if (requested.isEmpty()) error(ex, 409, NOT_REQUESTED);
        else send(ex, 200, JSON, bytes("{\"number\":" + tasks.audit(requested, active) + "}"));
    }

    private void changeItems(HttpExchange ex, List<LogEntry> chosen, String what, Map<String, String> query) throws IOException {
        if (chosen.isEmpty()) { error(ex, 409, NOT_IN_HISTORY); return; }
        switch (what) {
            case "scope" -> items.setInScope(chosen, flag(query, "in"));
            case "highlight" -> items.highlight(chosen, query.getOrDefault("colour", ""));
            case "notes" -> items.setNotes(chosen, new String(edited(ex), StandardCharsets.UTF_8));
            case "sitemap" -> items.addToSiteMap(chosen);
            case "delete" -> items.delete(chosen);
            case "scan" -> { scan(ex, HistoryItems.requested(chosen), flag(query, "active")); return; }
            default -> { error(ex, 404, "There is nothing at this address."); return; }
        }
        send(ex, 200, JSON, bytes("{}"));
    }

    private void items(HttpExchange ex, List<LogEntry> chosen, String what) throws IOException {
        if (chosen.isEmpty()) { error(ex, 404, NOT_IN_HISTORY); return; }
        switch (what) {
            case "scope" -> send(ex, 200, JSON, bytes("{\"inScope\":" + items.inScope(chosen) + "}"));
            case "links" -> send(ex, 200, JSON, bytes(TargetApi.linksIn(chosen)));
            case "curl" -> send(ex, 200, JSON, bytes(HistoryItems.curl(chosen)));
            case "saved" -> save(ex, HistoryItems.requested(chosen));
            default -> error(ex, 404, "There is nothing at this address.");
        }
    }

    /** The requests and responses of a node, written as they are read, since a site's can be more than fits in memory. */
    private void saved(HttpExchange ex, long id) throws IOException {
        var requested = target.requested(id);
        if (requested.isEmpty()) error(ex, 404, GONE);
        else save(ex, requested.get());
    }

    private static void save(HttpExchange ex, List<LogEntry> requested) throws IOException {
        if (requested.isEmpty()) { error(ex, 409, NOT_REQUESTED); return; }
        ex.getResponseHeaders().set("Content-Type", "application/octet-stream");
        ex.getResponseHeaders().set("Content-Disposition", "attachment; filename=\"items.xml\"");
        ex.sendResponseHeaders(200, 0);
        try (Writer out = new BufferedWriter(new OutputStreamWriter(ex.getResponseBody(), StandardCharsets.UTF_8))) {
            Export.writeItems(out, requested, true);
        }
    }

    private void report(HttpExchange ex, long id) throws IOException {
        var here = target.issuesOf(id);
        if (here.isEmpty()) { error(ex, 404, GONE); return; }
        Report.Options options = new Report.Options();
        List<Issue> issues = Report.chosen(session.context().issues().stream().filter(here.get()).toList(), options);
        if (issues.isEmpty()) { error(ex, 409, "There are no issues here to report."); return; }
        ex.getResponseHeaders().set("Content-Disposition", "attachment; filename=\"report.html\"");
        send(ex, 200, "application/octet-stream", bytes(Report.html(issues, options)));
    }

    private void changeTarget(HttpExchange ex, boolean done) throws IOException {
        if (done) send(ex, 200, JSON, bytes(target.scope()));
        else error(ex, 409, "This is no longer there.");
    }

    private void issue(HttpExchange ex, String side) throws IOException {
        Optional<Issue> found = suite.find(query(ex).getOrDefault("key", ""));
        if (found.isEmpty()) { error(ex, 404, "This issue is no longer there."); return; }
        if (side.isEmpty()) { send(ex, 200, JSON, bytes(SuiteApi.advisory(found.get()))); return; }
        HttpMessage message = side.equals("/request") ? found.get().request() : found.get().response();
        captured(ex, message == null ? new byte[0] : message.raw(), "issue-" + side.substring(1));
    }

    private void newTab(HttpExchange ex, String from) throws IOException {
        long id;
        if (from == null) id = session.repeater().addBlank();
        else {
            Optional<LogEntry> found = history.find(number(from, "from"));
            if (found.isEmpty()) { error(ex, 404, "Item " + from + " is no longer in the history."); return; }
            id = session.repeater().add(found.get().service(), HistoryApi.bytes(found.get(), true));
        }
        send(ex, 200, JSON, bytes("{\"id\":" + id + "}"));
    }

    private void tab(HttpExchange ex, long id, String what, Map<String, String> query) throws IOException {
        if (what.equals("request")) {
            long revision = session.repeater().edit(id, number(query.getOrDefault("revision", ""), "revision"), edited(ex));
            if (revision < 0) error(ex, 409, "This tab was changed or closed in another window.");
            else send(ex, 200, JSON, bytes("{\"revision\":" + revision + "}"));
        } else if (repeater.change(id, what, query)) {
            send(ex, 200, JSON, bytes("{}"));
        } else {
            error(ex, 409, "This tab was closed, or is not ready for that.");
        }
    }

    private static int number(String given, String name) {
        try { return Integer.parseInt(given); }
        catch (NumberFormatException e) { throw new IllegalArgumentException(name + " must be a number"); }
    }

    private static byte[] edited(HttpExchange ex) throws IOException {
        byte[] body = ex.getRequestBody().readNBytes(MOST_EDITED_BYTES + 1);
        if (body.length > MOST_EDITED_BYTES) throw new IllegalArgumentException("The edited message is too large.");
        return body;
    }

    private static boolean flag(Map<String, String> query, String name) {
        String given = query.getOrDefault(name, "0");
        if (!given.equals("0") && !given.equals("1")) throw new IllegalArgumentException(name + " must be 0 or 1");
        return given.equals("1");
    }

    private void read(HttpExchange ex, String path) throws IOException {
        Matcher held = HELD.matcher(path);
        if (held.matches()) {
            Optional<byte[]> raw = session.interceptor().bytes(Long.parseLong(held.group(1)));
            if (raw.isEmpty()) error(ex, 404, "This message was already forwarded or dropped.");
            else captured(ex, raw.get(), "held-" + held.group(1));
            return;
        }
        Matcher tab = TAB.matcher(path);
        if (tab.matches() && (tab.group(2).equals("request") || tab.group(2).equals("response"))) {
            Optional<RepeaterSession.Tab> found = session.repeater().tab(Long.parseLong(tab.group(1)));
            if (found.isEmpty()) error(ex, 404, "This tab was closed.");
            else {
                ex.getResponseHeaders().set("X-Revision", String.valueOf(found.get().revision()));
                captured(ex, tab.group(2).equals("request") ? found.get().request() : found.get().response(), "repeater-" + tab.group(2));
            }
            return;
        }
        Matcher interaction = INTERACTION.matcher(path);
        if (interaction.matches()) {
            Optional<byte[]> found = collaborator.raw(Long.parseLong(interaction.group(1)), interaction.group(2).equals("request"));
            if (found.isEmpty()) error(ex, 404, "This interaction was cleared.");
            else captured(ex, found.get(), "interaction-" + interaction.group(2));
            return;
        }
        Matcher frame = MESSAGE.matcher(path);
        if (frame.matches()) {
            Optional<byte[]> found = proxy.webSocketMessage(Integer.parseInt(frame.group(1)));
            if (found.isEmpty()) error(ex, 404, "There is no such message.");
            else captured(ex, found.get(), "websocket-message");
            return;
        }
        Matcher attack = ATTACK.matcher(path), result = RESULT.matcher(path);
        if (attack.matches() && attack.group(2) == null) {
            Optional<String> found = attacks.results(Long.parseLong(attack.group(1)), query(ex));
            if (found.isEmpty()) error(ex, 404, "This attack was removed.");
            else send(ex, 200, JSON, bytes(found.get()));
            return;
        }
        if (result.matches()) {
            Optional<byte[]> found = attacks.message(Long.parseLong(result.group(1)), Integer.parseInt(result.group(2)), result.group(3).equals("request"));
            if (found.isEmpty()) error(ex, 404, "This result was removed.");
            else captured(ex, found.get(), "attack-" + result.group(3));
            return;
        }
        Matcher task = TASK.matcher(path);
        if (task.matches()) {
            Optional<ScanTask> found = tasks.find(Integer.parseInt(task.group(1)));
            if (found.isEmpty()) { error(ex, 404, "This task was removed."); return; }
            switch (task.group(2) == null ? "" : task.group(2)) {
                case "" -> send(ex, 200, JSON, bytes(tasks.detail(found.get())));
                case "issues" -> send(ex, 200, JSON, bytes(suite.issues(TasksApi.issuesOf(found.get()))));
                case "history" -> send(ex, 200, JSON, bytes(history.list(HistoryApi.Filter.from(query(ex)), TasksApi.trafficOf(found.get()))));
                default -> error(ex, 404, "There is nothing at this address.");
            }
            return;
        }
        Matcher kept = KEPT.matcher(path);
        if (kept.matches()) {
            Optional<OrganizerItem> found = organizer.find(Long.parseLong(kept.group(1)));
            if (found.isEmpty()) { error(ex, 404, "This item was removed."); return; }
            HttpMessage message = kept.group(2).equals("request") ? found.get().request : kept.group(2).equals("response") ? found.get().response : null;
            captured(ex, message == null ? new byte[0] : message.raw(), "organizer-" + kept.group(2));
            return;
        }
        Matcher chosen = ITEMS.matcher(path);
        if (chosen.matches()) { items(ex, items.of(query(ex).getOrDefault("of", "")), chosen.group(1)); return; }
        Matcher node = NODE.matcher(path);
        if (node.matches()) { node(ex, Long.parseLong(node.group(1)), node.group(2)); return; }
        Matcher entry = ENTRY.matcher(path);
        if (entry.matches()) { entry(ex, Integer.parseInt(entry.group(1)), entry.group(2)); return; }
        switch (path) {
            case "/api/status" -> send(ex, 200, JSON, bytes(status()));
            case "/api/history" -> send(ex, 200, JSON, bytes(history.list(HistoryApi.Filter.from(query(ex)))));
            case "/api/intercept" -> send(ex, 200, JSON, bytes(session.interceptor().json()));
            case "/api/repeater" -> send(ex, 200, JSON, bytes(repeater.json()));
            case "/api/sitemap" -> {
                Map<String, String> query = query(ex);
                send(ex, 200, JSON, bytes(target.tree(query.getOrDefault("open", ""), flag(query, "inScope"))));
            }
            case "/api/agents" -> send(ex, 200, JSON, bytes(agents.json()));
            case "/api/extensions" -> send(ex, 200, JSON, bytes(ExtensionsApi.json(session.home(), session.context().settings())));
            case "/api/settings" -> send(ex, 200, JSON, bytes(settings.json()));
            case "/api/collaborator" -> send(ex, 200, JSON, bytes(collaborator.json()));
            case "/api/locate" -> send(ex, 200, JSON, bytes(HistoryApi.locate(session.context(), query(ex))));
            case "/api/proxy" -> send(ex, 200, JSON, bytes(proxy.json()));
            case "/api/websockets" -> send(ex, 200, JSON, bytes(proxy.webSockets(query(ex).get("q"))));
            case "/api/attacks" -> send(ex, 200, JSON, bytes(attacks.list()));
            case "/api/attacks/lists" -> send(ex, 200, JSON, bytes(attacks.predefined()));
            case "/api/tasks" -> send(ex, 200, JSON, bytes(tasks.list()));
            case "/api/decoder" -> send(ex, 200, JSON, bytes(DataApi.transforms()));
            case "/api/organizer" -> send(ex, 200, JSON, bytes(organizer.list()));
            case "/api/scope" -> send(ex, 200, JSON, bytes(target.scope()));
            case "/api/issue", "/api/issue/request", "/api/issue/response" -> issue(ex, path.substring("/api/issue".length()));
            case "/api/eventlog" -> send(ex, 200, JSON, bytes(suite.eventLog()));
            case "/api/issues" -> send(ex, 200, JSON, bytes(suite.issues(i -> true)));
            case "/api/memory" -> send(ex, 200, JSON, bytes(SuiteApi.memory()));
            case "/api/events" -> events(ex);
            default -> error(ex, 404, "There is nothing at this address.");
        }
    }

    private void signIn(HttpExchange ex) throws IOException {
        String key = access.signIn(new String(ex.getRequestBody().readNBytes(200), StandardCharsets.UTF_8));
        if (key == null) { error(ex, 403, "This link has been used or is not valid."); return; }
        send(ex, 200, JSON, bytes("{\"key\":" + Json.quote(key) + "}"));
        nextLink.accept(access.loginUrl());
    }

    private String status() {
        java.io.File project = session.context().projectFile();
        return "{\"project\":" + (project == null ? "null" : Json.quote(project.getName()))
                + ",\"proxyPort\":" + session.proxyPort()
                + ",\"recording\":" + !session.proxy().dontLog + "}";
    }

    private void entry(HttpExchange ex, int number, String side) throws IOException {
        Optional<LogEntry> found = history.find(number);
        if (found.isEmpty()) { error(ex, 404, "Item " + number + " is no longer in the history."); return; }
        if (side == null) { send(ex, 200, JSON, bytes(HistoryApi.row(found.get()))); return; }
        if (side.equals("parameters")) { send(ex, 200, JSON, bytes(HistoryApi.parameters(found.get()))); return; }
        captured(ex, HistoryApi.bytes(found.get(), side.equals("request")), number + "-" + side);
    }

    /** Bytes from a site under test: cut unless asked for whole, and a download if anything opens them directly, never a page. */
    private static void captured(HttpExchange ex, byte[] raw, String name) throws IOException {
        ex.getResponseHeaders().set("X-Full-Length", String.valueOf(raw.length));
        boolean cut = raw.length > SHOWN_BYTES && !"1".equals(query(ex).get("full"));
        ex.getResponseHeaders().set("Content-Disposition", "attachment; filename=\"" + name + ".txt\"");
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
            Map<Topic, Long> seen = changes.counts();
            write(out, events(EnumSet.allOf(Topic.class)));
            while (true) {
                Map<Topic, Long> now = changes.await(seen, KEEP_ALIVE_MILLIS);
                Set<Topic> changed = Changes.between(seen, now);
                write(out, changed.isEmpty() ? ": still here\n\n" : events(changed));
                seen = now;
                Thread.sleep(LEAST_GAP_MILLIS);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();   // the server is closing
        } finally {
            streams.release();
        }
    }

    private static String events(Set<Topic> topics) {
        StringBuilder b = new StringBuilder();
        for (Topic t : topics) b.append("event: ").append(t.event()).append("\ndata: {}\n\n");
        return b.toString();
    }

    private static void page(HttpExchange ex, String path) throws IOException {
        if (!PAGE.matcher(path).matches()) { error(ex, 404, "There is nothing at this address."); return; }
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
