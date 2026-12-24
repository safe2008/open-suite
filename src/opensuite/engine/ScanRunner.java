package opensuite.engine;

import opensuite.core.Debug;
import opensuite.core.HttpService;
import opensuite.core.ScanTask;
import opensuite.core.Scope;
import opensuite.core.SiteProgress;
import opensuite.core.SuiteContext;

import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Starts scans on the ZAP engine and remembers what each was started with. It has no window: whoever asks for a scan
 * says what could not be started. The engine is required, since detection is ZAP's job: there is no home-grown scanner
 * to fall back on.
 */
public final class ScanRunner {

    public static final int USUAL_THREADS = 10;

    /**
     * A crawl of {@code urls}, and an audit of what it finds when {@code audit} is set.
     *
     * @param isolated whether the results stay with the task and out of the site map and the issues
     * @param kind     what the job is called, or null for the usual name
     * @param auth     how the scan logs in, or null when it does not
     * @param custom   what the scan's own scope has beyond its sites, or null
     */
    public record Job(List<String> urls, boolean audit, ScanConfig config, int threads, boolean isolated, String kind,
                      ScanAuth auth, Scope custom) {
        public Job {
            urls = List.copyOf(urls.stream().filter(u -> u != null).toList());
        }

        public static Job of(List<String> urls, boolean audit, ScanConfig config) {
            return new Job(urls, audit, config, USUAL_THREADS, false, null, null, null);
        }

        public Job with(ScanAuth login) { return new Job(urls, audit, config, threads, isolated, kind, login, custom); }

        /** The same with a login of its own: a scan changes the login it was given as it runs. */
        private Job fresh() { return auth == null ? this : with(auth.copy()); }
    }

    /** What came of asking for a crawl: its task, or null when no address could be read, and the addresses that could not. */
    public record Started(ScanTask task, List<String> unread) {}

    private final SuiteContext ctx;
    private final Map<ScanTask, Job> jobs = new ConcurrentHashMap<>();
    private final Map<ScanTask, ScanConfig> configs = new ConcurrentHashMap<>();

    public ScanRunner(SuiteContext ctx) { this.ctx = ctx; }

    /** Whether there is an engine to scan with. */
    public static boolean available() {
        ZapEngine engine = ZapEngine.shared();
        return engine != null && engine.available();
    }

    /** The engine settings a scan runs with, or null when it was not started in this session. */
    public ScanConfig config(ScanTask task) { return configs.get(task); }

    /** Whether the task is a crawl that was started in this session. */
    public boolean crawls(ScanTask task) { return jobs.containsKey(task); }

    /** What a crawl was started with, to start it again as it was first set up, or null. */
    public Job job(ScanTask task) {
        Job job = jobs.get(task);
        return job == null ? null : job.fresh();
    }

    /** Let go of what is remembered of a task that was removed. */
    public void forget(ScanTask task) {
        jobs.remove(task);
        configs.remove(task);
    }

    private static ZapEngine engine() {
        if (!available()) throw new IllegalStateException("The scan engine (ZAP) is not installed.");
        return ZapEngine.shared();
    }

    /**
     * Crawl every address as one job, and audit what the crawl found when the job says so. All of them share one task,
     * scanned one after another, so the thread setting is applied once to the engine and not multiplied by the targets.
     *
     * @throws IllegalStateException when the engine is not installed
     */
    public Started start(Job job) {
        ZapEngine ze = engine();
        ScanConfig cfg = job.config();
        ScanAuth auth = job.auth();
        // Each site (not the whole host: its other ports stay out) goes into the scan's own scope. The project's
        // scope is not touched: that is the user's to set.
        Scope own = new Scope();
        List<ZapScanner.Seed> seeds = new ArrayList<>();
        List<String> unread = new ArrayList<>();
        // An address given twice is scanned once.
        List<String> once = SiteProgress.withoutRepeats(job.urls());
        int repeats = (int) job.urls().stream().filter(u -> !u.isBlank()).count() - once.size();
        for (String raw : once) {
            String url = raw.trim();
            if (url.isEmpty()) continue;
            HttpService svc = HttpService.parse(url);
            if (svc == null) { unread.add(url); continue; }
            own.includeSite(svc);
            seeds.add(new ZapScanner.Seed(svc, svc.url() + path(url)));
        }
        if (seeds.isEmpty()) return new Started(null, unread);
        // What a detailed scope adds to the sites or takes away from them.
        if (job.custom() != null) {
            for (Scope.Rule r : job.custom().include()) own.include().add(r);
            for (Scope.Rule r : job.custom().exclude()) own.exclude().add(r);
        }

        // The card reads: what the job is, of what, and the configuration it runs with, e.g. "Crawl and audit of
        // host" over "Crawl and audit - Lightweight". The port is part of the name when it is not the usual one:
        // two sites on one host are two things.
        HttpService one = seeds.get(0).service();
        String first = one.host() + (one.defaultPort() ? "" : ":" + one.port());
        String what = job.kind() != null ? job.kind() : job.audit() ? "Crawl and audit" : "Crawl";
        Set<String> sites = new TreeSet<>();
        for (ZapScanner.Seed seed : seeds) sites.add(seed.service().url());
        ScanTask task = new ScanTask(ScanTask.Type.LIVE_ACTIVE,
                what + " of " + (sites.size() == 1 ? first : sites.size() + " sites"), what + " - " + cfg.name());
        task.setScope(sites.size() == 1 ? one.url() : sites.size() + " sites");
        // Kept before anyone hears of the task. The login is copied, so that scanning again starts from it as it was
        // set up and not as this run leaves it.
        jobs.put(task, job.fresh());
        configs.put(task, cfg);
        for (ZapScanner.Seed seed : seeds) task.sites().add(seed.service().url(), seed.url());
        ctx.addScan(task);
        if (repeats > 0) task.log("Removed " + repeats + " duplicate URL" + (repeats == 1 ? "" : "s") + ": each address is scanned once");
        if (job.isolated()) task.log("Isolated scan: results are kept with this task and not merged into the site map or issue log.");
        // The login a single-page application keeps in browser storage goes to the crawl's browser.
        if (auth != null) auth.storage.forEach(CrawlWatch::seedStorage);
        task.log("Starting scan engine (first run can take ~30s)...");
        ctx.taskChanged(task);
        Thread.ofPlatform().daemon().name("zap-scan").start(() -> run(ze, job, seeds, own, task));
        return new Started(task, unread);
    }

    private static String path(String url) {
        try {
            String path = URI.create(url).getRawPath();
            if (path != null && !path.isEmpty()) return path.startsWith("/") ? path : "/" + path;
        } catch (IllegalArgumentException ignored) { }   // the site is still scanned, from its root
        return "/";
    }

    private void run(ZapEngine ze, Job job, List<ZapScanner.Seed> seeds, Scope own, ScanTask task) {
        SessionGuard guard = null;
        try {
            ze.start();
            // A scan made paused sends nothing, not even its login, until it is resumed.
            if (!task.awaitRunning()) return;
            // Threads are set once here, not per target.
            try {
                ze.api().setSpiderThreads(job.config().more().pace().speed().threads(job.threads()));
                ze.api().setActiveThreadPerHost(job.threads());
            } catch (Exception ignored) { }
            task.log("Engine ready. Crawling " + seeds.size() + (seeds.size() == 1 ? " site" : " sites"));
            ctx.taskChanged(task);
            // The scan's login: its headers go on the scanner's requests for as long as it runs.
            guard = SessionGuard.forScan(ctx, ze.api(), job.auth(), job.config(), seeds, task);
            try {
                guard.begin();
            } catch (Exception ex) {
                task.log("The scan was not started: " + ex.getMessage());
                task.setNote("Not started: " + ex.getMessage());
                task.setFailure(String.valueOf(ex.getMessage()));
                finished(task);
                ctx.alert("scanner", "Scan " + task.number + " was not started: " + ex.getMessage());
                return;
            }
            ZapScanner scanner = new ZapScanner(ctx, ze);
            guard.logLeftAlone();
            guard.applyFormTokens();
            guard.applyLogoutAvoidance();
            scanner.setSkipRules(guard.skipRules());
            scanner.setLoopCheck(guard.loopCheck());
            scanner.setCrawlThreads(job.threads());
            scanner.setScanScope(own);
            scanner.crawlAndAudit(seeds, job.audit(), job.config(), task);
        } catch (Exception ex) {
            task.log("Scan engine error: " + ex.getMessage());
            Debug.error("scan " + task.number + " stopped on an engine error", ex);
            finished(task);
        } finally {
            if (guard != null) guard.end();
        }
    }

    /**
     * Audit the chosen requests and nothing else, as one task. Each request is scanned as it stands, with the cookies
     * and headers it was sent with.
     *
     * @throws IllegalStateException when the engine is not installed
     */
    public ScanTask audit(List<ZapScanner.Item> items, boolean active) {
        ZapEngine ze = engine();
        ScanConfig cfg = ScanConfig.preset("Balanced");
        ZapScanner.Item one = items.get(0);
        String what = active ? "Audit" : "Passive scan";
        ScanTask task = new ScanTask(ScanTask.Type.AUDIT,
                what + " of " + (items.size() == 1 ? one.service().host() + one.request().path()
                        : items.size() + " requests to " + one.service().host()),
                what + " - " + (active ? cfg.name() : "selected items"));
        task.setScope(items.size() == 1 ? one.service().url() + one.request().requestTarget() : items.size() + " requests");
        configs.put(task, cfg);
        ctx.addScan(task);
        task.log("Starting scan engine (first run can take ~30s)...");
        ctx.taskChanged(task);
        Thread.ofPlatform().daemon().name("zap-audit-items").start(() -> {
            try {
                ze.start();
                new ZapScanner(ctx, ze).auditRequests(items, active, cfg, task);
            } catch (Exception ex) {
                task.log("Scan engine error: " + ex.getMessage());
                finished(task);
            }
        });
        return task;
    }

    private void finished(ScanTask task) {
        task.setState(ScanTask.State.FINISHED);
        ctx.taskChanged(task);
    }
}
