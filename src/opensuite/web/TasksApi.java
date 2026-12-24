package opensuite.web;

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
import opensuite.engine.ZapScanner;
import opensuite.proxy.EmbeddedBrowser;

import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Predicate;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/** The Dashboard as its page sees it: the tasks, how far each has got, and starting a scan. */
final class TasksApi {

    private static final int MOST_ADDRESSES = 1000, MOST_ITEMS = 1000;

    private static final String NO_ENGINE =
            "The scan engine (ZAP) is not installed. Run ./fetch-zap.sh in Open Suite's folder, then start the Web App again.";

    /** A line that reports something going wrong, as the desktop tells them apart. */
    private static final Pattern WRONG = Pattern.compile("(?i)\\b(error|failed|could not|was not accepted)\\b");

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
        if (!ScanRunner.available()) return NO_ENGINE;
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
                + ",\"kind\":" + Json.quote(kind(t))
                + ",\"state\":" + Json.quote(t.stateLabel())
                + ",\"progress\":" + progress
                + ",\"high\":" + t.high() + ",\"medium\":" + t.medium() + ",\"low\":" + t.low() + ",\"info\":" + t.info()
                + ",\"requests\":" + t.requests()
                + ",\"locations\":" + t.discoveredLocations()
                + ",\"done\":" + t.itemsDone()
                + ",\"note\":" + Json.quote(firstOf(t.note(), t.waiting(), t.caution()))
                + ",\"again\":" + session.scans().crawls(t) + "}";
    }

    /** The crawl or the audit of the Proxy's traffic, or a scan that was started. */
    private static String kind(ScanTask t) {
        if (t.type() != ScanTask.Type.LIVE_PASSIVE) return "scan";
        return t.title().startsWith("Live passive crawl") ? "crawl" : "audit";
    }

    private static String firstOf(String... texts) {
        for (String text : texts) if (!text.isEmpty()) return text;
        return "";
    }

    /** One task with its log, its sites and the addresses it audited. */
    String detail(ScanTask t) {
        String log = t.events().reversed().stream()
                .map(e -> "{\"time\":" + e.at() + ",\"type\":" + (WRONG.matcher(e.line()).find() ? "\"Error\"" : "\"Info\"") + ",\"line\":" + Json.quote(e.line()) + "}").collect(Collectors.joining(","));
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
        Map<String, Sent> sent = all.isEmpty() ? Map.of() : sent(t);
        String rows = all.stream().limit(MOST_ITEMS).map(address -> {
            RuleProgress.Count count = rules.count(address);
            boolean done = count != null && count.done();
            return "{\"url\":" + Json.quote(address)
                    + ",\"status\":" + Json.quote(done ? "Finished" : t.state() == ScanTask.State.FINISHED ? "Stopped" : t.state() == ScanTask.State.PAUSED ? "Paused" : "Scanning")
                    + ",\"run\":" + (count == null ? 0 : count.run()) + ",\"rules\":" + (count == null ? 0 : count.total())
                    + ",\"issues\":" + issues.getOrDefault(address, 0)
                    + sent.getOrDefault(address, NOTHING_SENT).json() + "}";
        }).collect(Collectors.joining(","));
        return "\"itemsTotal\":" + all.size() + ",\"items\":[" + rows + "]";
    }

    /** What the audit sent to one address: the first request, how many there were and how many failed, and when. */
    private static final class Sent {
        private LogEntry first;
        private int requests, errors;
        private Date end;

        void add(LogEntry e) {
            if (first == null) first = e;
            requests++;
            if (!e.error().isEmpty()) errors++;
            end = e.time();
        }

        String json() {
            return ",\"requests\":" + requests + ",\"errors\":" + errors
                    + ",\"first\":" + (first == null ? "null" : first.number())
                    + ",\"parameters\":" + (first == null || first.request() == null ? 0 : first.request().parameters().size())
                    + ",\"start\":" + (first == null ? 0 : first.time().getTime()) + ",\"end\":" + (end == null ? 0 : end.getTime());
        }
    }

    private static final Sent NOTHING_SENT = new Sent();

    private Map<String, Sent> sent(ScanTask t) {
        Predicate<LogEntry> own = trafficOf(t);
        Map<String, Sent> sent = new HashMap<>();
        for (LogEntry e : ctx.store().all()) {
            if ("audit".equals(e.tool()) && own.test(e)) sent.computeIfAbsent(RuleProgress.key(e.service().url() + e.requestPath()), k -> new Sent()).add(e);
        }
        return sent;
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

    /** Scan these requests and nothing else, with attacks or only looking at the answers, and give the number of the task. */
    int audit(List<LogEntry> requested, boolean active) {
        // No crawl, so no browser is needed.
        if (!ScanRunner.available()) throw new IllegalArgumentException(NO_ENGINE);
        return session.scans().audit(requested.stream().map(e -> new ZapScanner.Item(e.service(), e.request().copy())).toList(), active).number;
    }

    /** Start the scan the page describes, and give the number of its task. */
    int start(String json) {
        JsonValue wanted = Wire.object(json);
        List<String> urls = new ArrayList<>();
        for (JsonValue url : Wire.list(wanted, "urls")) {
            Wire.address(url.asString());
            urls.add(url.asString().trim());
        }
        if (urls.isEmpty()) throw new IllegalArgumentException("Write an address to scan.");
        if (urls.size() > MOST_ADDRESSES) throw new IllegalArgumentException("A scan takes at most " + MOST_ADDRESSES + " addresses.");
        String configuration = Wire.text(wanted, "configuration");
        if (!ScanConfig.PRESET_NAMES.contains(configuration)) throw new IllegalArgumentException("There is no such scan configuration.");
        requireEngine();
        ScanRunner.Job job = ScanRunner.Job.of(urls, Wire.flag(wanted, "audit"), ScanConfig.preset(configuration));
        String username = Wire.text(wanted, "username");
        if (!username.isEmpty()) {
            ScanAuth login = new ScanAuth();
            login.mode = ScanAuth.Mode.CREDENTIALS;
            login.username = username;
            login.password = Wire.text(wanted, "password");
            job = job.with(login);
        }
        return session.scans().start(job).task().number;
    }
}
