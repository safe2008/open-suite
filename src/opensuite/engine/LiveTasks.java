package opensuite.engine;

import opensuite.core.Issue;
import opensuite.core.LogEntry;
import opensuite.core.ScanTask;
import opensuite.core.SuiteContext;
import opensuite.target.PassiveCrawl;

import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The two tasks every session has, both fed by the Proxy: a passive crawl, which adds what the Proxy sees and the links
 * in it to the site map, and a passive audit, which has the engine look at a copy of that traffic. Pausing a task here
 * also stops the work behind it.
 */
public final class LiveTasks {

    private final SuiteContext ctx;
    private final ScanTask crawl = new ScanTask(ScanTask.Type.LIVE_PASSIVE, "Live passive crawl from Proxy (all traffic)",
            "Add links. Add item itself, same domain and URLs in suite scope.");
    private final ScanTask audit = new ScanTask(ScanTask.Type.LIVE_PASSIVE, "Live audit from Proxy (all traffic)",
            "Audit checks - passive");
    private final LivePassiveScanner scanner;
    /** Distinct method and URL pairs the audit has seen: its "locations". */
    private final Set<String> locations = ConcurrentHashMap.newKeySet();

    /** Add both tasks and start them. {@code crawled} is told, on the crawl's thread, each time the crawl has more to show. */
    public LiveTasks(SuiteContext ctx, Runnable crawled) {
        this.ctx = ctx;
        ctx.addTask(crawl);
        PassiveCrawl.reset();
        PassiveCrawl.setEnabled(true);
        PassiveCrawl.listen(crawl::log, crawled);
        audit.log("Capturing in-scope traffic from the Proxy; the passive checks run on every exchange");
        ctx.addTask(audit);
        scanner = new LivePassiveScanner(ctx);
        ctx.setLiveCopies(scanner::offer);
        scanner.setEnabled(true);
    }

    public ScanTask crawl() { return crawl; }
    public ScanTask audit() { return audit; }

    /** Start or stop the work behind a task, if it is one of these two. */
    public void switchWork(ScanTask task, boolean on) {
        if (task == audit) scanner.setEnabled(on);
        if (task == crawl) PassiveCrawl.setEnabled(on);
    }

    /** Pause a task of any kind, or set it running again, with the work behind it. A finished one stays finished. */
    public void setRunning(ScanTask task, boolean on) {
        if (task.state() != (on ? ScanTask.State.PAUSED : ScanTask.State.RUNNING)) return;
        task.setState(on ? ScanTask.State.RUNNING : ScanTask.State.PAUSED);
        switchWork(task, on);
        if (task == audit) task.log(on ? "Capture resumed" : "Capture paused");
        ctx.taskChanged(task);
    }

    public void setAllRunning(boolean on) {
        for (ScanTask task : ctx.tasks()) setRunning(task, on);
    }

    /** Bring the crawl's figures up to date. */
    public void showCrawled() {
        crawl.setDiscoveredLocations(PassiveCrawl.itemsAdded());
        crawl.setItemsDone(PassiveCrawl.responsesProcessed());
        ctx.taskChanged(crawl);
    }

    /**
     * Count traffic of the Proxy's for the audit: every in-scope exchange that arrives while it runs is a request, and
     * each distinct method and URL a location.
     */
    public void count(LogEntry e) {
        if (audit.state() != ScanTask.State.RUNNING) return;
        if (e.service() == null || e.request() == null || !ctx.scope().isInScope(e)) return;
        audit.addRequests(1);
        locations.add(e.request().method() + " " + e.url());
        audit.setDiscoveredLocations(locations.size());
        ctx.taskChanged(audit);
    }

    /** The audit's counts are those of every issue there is. */
    public void showIssues(List<Issue> all) {
        int h = 0, m = 0, l = 0, i = 0;
        for (Issue is : all) switch (is.severity()) {
            case HIGH -> h++; case MEDIUM -> m++; case LOW -> l++; default -> i++;
        }
        audit.setCounts(h, m, l, i);
        ctx.taskChanged(audit);
    }
}
