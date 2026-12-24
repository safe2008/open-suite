package opensuite.web;

import opensuite.core.HttpService;
import opensuite.core.Issue;
import opensuite.core.Json;
import opensuite.core.JsonValue;
import opensuite.core.LogEntry;
import opensuite.core.RuleProgress;
import opensuite.core.ScanTask;
import opensuite.core.SiteProgress;
import opensuite.core.SuiteContext;
import opensuite.engine.ScanAuth;
import opensuite.engine.ScanConfig;
import opensuite.engine.ScanRunner;
import opensuite.proxy.EmbeddedBrowser;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Predicate;
import java.util.stream.Collectors;

/** The Dashboard as its page sees it: the tasks, how far each has got, and starting a scan. */
final class TasksApi {

    private static final int MOST_ADDRESSES = 1000, MOST_ITEMS = 1000;

    private final WebSession session;
    private final SuiteContext ctx;

    TasksApi(WebSession session) {
        this.session = session;
        this.ctx = session.context();
    }

    Optional<ScanTask> find(int number) { return ctx.tasks().stream().filter(t -> t.number == number).findFirst(); }

    /** Every task, and what is missing for a scan to be started, if anything is. */
    String list() {
        return ctx.tasks().stream().map(this::row)
                .collect(Collectors.joining(",", "{\"missing\":" + Json.quote(missing()) + ",\"tasks\":[", "]}"));
    }

    /** What has to be installed before a scan can run, or empty when nothing has. */
    private static String missing() {
        if (!ScanRunner.available()) return "The scan engine (ZAP) is not installed. Run ./fetch-zap.sh in Open Suite's folder, then start the Web App again.";
        if (!EmbeddedBrowser.readyForScans()) return "A scan needs Open Suite's browser, which is not installed. Run ./fetch-browser.sh in Open Suite's folder.";
        return "";
    }

    private String row(ScanTask t) {
        // A live task's own progress has no end, and a crawl's is not known.
        double progress = t.state() == ScanTask.State.FINISHED ? 1 : t.progress();
        return "{\"number\":" + t.number
                + ",\"title\":" + Json.quote(t.title())
                + ",\"configuration\":" + Json.quote(t.configuration())
                + ",\"scope\":" + Json.quote(t.scope())
                + ",\"live\":" + (t.type() == ScanTask.Type.LIVE_PASSIVE)
                + ",\"state\":" + Json.quote(t.stateLabel())
                + ",\"progress\":" + progress
                + ",\"high\":" + t.high() + ",\"medium\":" + t.medium() + ",\"low\":" + t.low() + ",\"info\":" + t.info()
                + ",\"requests\":" + t.requests()
                + ",\"locations\":" + t.discoveredLocations()
                + ",\"note\":" + Json.quote(firstOf(t.note(), t.waiting(), t.caution()))
                + ",\"again\":" + session.scans().crawls(t) + "}";
    }

    private static String firstOf(String... texts) {
        for (String text : texts) if (!text.isEmpty()) return text;
        return "";
    }

    /** One task with its log, its sites and the addresses it audited. */
    String detail(ScanTask t) {
        String log = t.events().reversed().stream()
                .map(e -> "{\"time\":" + e.at() + ",\"line\":" + Json.quote(e.line()) + "}").collect(Collectors.joining(","));
        String sites = t.sites().all().stream().map(TasksApi::site).collect(Collectors.joining(","));
        return "{\"task\":" + row(t) + ",\"startedAt\":" + t.startedAt() + ",\"caution\":" + Json.quote(t.cautionDetail())
                + ",\"log\":[" + log + "],\"sites\":[" + sites + "]," + items(t) + "}";
    }

    private static String site(SiteProgress.Site s) {
        return "{\"site\":" + Json.quote(s.site()) + ",\"status\":" + Json.quote(s.status().label())
                + ",\"locations\":" + s.locations() + ",\"note\":" + Json.quote(s.note() == null ? "" : s.note()) + "}";
    }

    /** The addresses the engine started a rule on, in the order it first did, with how many of the rules were run. */
    private String items(ScanTask t) {
        RuleProgress rules = t.rules();
        List<String> all = rules.addresses(0);
        Map<String, Integer> issues = new HashMap<>();
        for (Issue i : ctx.issues()) {
            if (i.service() == null || !i.foundBy(source(t))) continue;
            issues.merge(RuleProgress.key(i.service().url() + (i.path() == null ? "/" : i.path())), 1, Integer::sum);
        }
        String rows = all.stream().limit(MOST_ITEMS).map(address -> {
            RuleProgress.Count count = rules.count(address);
            boolean done = count != null && count.done();
            return "{\"url\":" + Json.quote(address)
                    + ",\"status\":" + Json.quote(done ? "Finished" : t.state() == ScanTask.State.FINISHED ? "Stopped" : t.state() == ScanTask.State.PAUSED ? "Paused" : "Scanning")
                    + ",\"run\":" + (count == null ? 0 : count.run()) + ",\"rules\":" + (count == null ? 0 : count.total())
                    + ",\"issues\":" + issues.getOrDefault(address, 0) + "}";
        }).collect(Collectors.joining(","));
        return "\"itemsTotal\":" + all.size() + ",\"items\":[" + rows + "]";
    }

    private static String source(ScanTask t) { return "Scan " + t.number; }

    /** Which issues are a task's: those it found, and all of them for a live task. */
    static Predicate<Issue> issuesOf(ScanTask t) {
        return t.type() == ScanTask.Type.LIVE_PASSIVE ? i -> true : i -> i.foundBy(source(t));
    }

    /** Which traffic is a scan's: what the engine sent to its sites since it started. A live task sends nothing itself. */
    static Predicate<LogEntry> trafficOf(ScanTask t) {
        if (t.type() == ScanTask.Type.LIVE_PASSIVE) return e -> false;
        return e -> ("crawl".equals(e.tool()) || "audit".equals(e.tool()))
                && e.time() != null && e.time().getTime() >= t.startedAt()
                && (t.sites().size() == 0 || t.sites().get(e.service().url()) != null);
    }

    /** False when the task cannot do this now. */
    boolean change(ScanTask t, String what) {
        switch (what) {
            case "pause", "resume" -> {
                if (t.state() == ScanTask.State.FINISHED) return false;
                session.setRunning(t, what.equals("resume"));
            }
            case "again" -> {
                ScanRunner.Job job = session.scans().job(t);
                if (job == null) return false;
                requireEngine();
                session.scans().start(job);
            }
            case "remove" -> session.remove(t);
            default -> throw new IllegalArgumentException("A task can be paused, resumed, run again or removed.");
        }
        return true;
    }

    private static void requireEngine() {
        String missing = missing();
        if (!missing.isEmpty()) throw new IllegalArgumentException(missing);
    }

    /** Start the scan the page describes, and give the number of its task. */
    int start(String json) {
        JsonValue wanted = object(json);
        List<String> urls = new ArrayList<>();
        for (JsonValue url : list(wanted, "urls")) urls.add(address(url.asString()));
        if (urls.isEmpty()) throw new IllegalArgumentException("Write an address to scan.");
        if (urls.size() > MOST_ADDRESSES) throw new IllegalArgumentException("A scan takes at most " + MOST_ADDRESSES + " addresses.");
        String configuration = text(wanted, "configuration");
        if (!ScanConfig.PRESET_NAMES.contains(configuration)) throw new IllegalArgumentException("There is no such scan configuration.");
        requireEngine();
        JsonValue audit = wanted.get("audit");
        ScanRunner.Job job = ScanRunner.Job.of(urls, audit != null && audit.isBoolean() && audit.asBoolean(), ScanConfig.preset(configuration));
        String username = text(wanted, "username");
        if (!username.isEmpty()) {
            ScanAuth login = new ScanAuth();
            login.mode = ScanAuth.Mode.CREDENTIALS;
            login.username = username;
            login.password = text(wanted, "password");
            job = job.with(login);
        }
        return session.scans().start(job).task().number;
    }

    private static JsonValue object(String json) {
        try {
            JsonValue v = JsonValue.parse(json);
            if (v.isObject()) return v;
        } catch (RuntimeException ignored) { }   // said below, without the parser's own words
        throw new IllegalArgumentException("The scan could not be read.");
    }

    private static List<JsonValue> list(JsonValue in, String name) {
        JsonValue v = in.get(name);
        return v == null || !v.isArray() ? List.of() : v.asArray();
    }

    private static String text(JsonValue in, String name) {
        JsonValue v = in.get(name);
        return v == null || !v.isString() ? "" : v.asString();
    }

    private static String address(String given) {
        String url = given == null ? "" : given.trim();
        String lower = url.toLowerCase(java.util.Locale.ROOT);
        HttpService service = lower.startsWith("http://") || lower.startsWith("https://") ? HttpService.parse(url) : null;
        if (service == null || service.host().isBlank() || url.chars().anyMatch(c -> c <= ' '))
            throw new IllegalArgumentException("\"" + url + "\" is not an address to scan. Use the form https://host/path.");
        return url;
    }
}
