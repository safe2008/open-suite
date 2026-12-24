package opensuite.web;

import opensuite.core.HttpService;
import opensuite.core.LogEntry;
import opensuite.core.SuiteContext;
import opensuite.ui.MessageActions;

import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/** What is done with the items chosen in the history. */
final class HistoryItems {

    private static final Set<String> COLOURS = Set.of("", "red", "orange", "yellow", "green", "cyan", "blue", "pink", "magenta", "grey");

    private final SuiteContext ctx;
    /** Told when items were taken out, which the store itself does not say. */
    private final Runnable onRemoved;

    HistoryItems(SuiteContext ctx, Runnable onRemoved) {
        this.ctx = ctx;
        this.onRemoved = onRemoved;
    }

    /** The items with these numbers, a list with commas, without those that were removed. */
    List<LogEntry> of(String numbers) {
        try {
            return Arrays.stream(numbers.split(",")).map(n -> ctx.store().withNumber(Integer.parseInt(n))).filter(Objects::nonNull).toList();
        } catch (NumberFormatException e) { throw new IllegalArgumentException("of must be a list of numbers"); }
    }

    static List<LogEntry> requested(List<LogEntry> items) {
        return items.stream().filter(e -> e.service() != null && e.request() != null).toList();
    }

    boolean inScope(List<LogEntry> items) { return items.stream().allMatch(ctx.scope()::isInScope); }

    void setInScope(List<LogEntry> items, boolean in) {
        for (LogEntry e : requested(items)) {
            HttpService service = e.service();
            if (in) ctx.scope().includeUrl(service, e.requestPath(), false);
            else ctx.scope().removeUrl(service, e.requestPath(), false);
        }
        ctx.scopeChanged();
    }

    /** The commands that send these requests again, one to a line. */
    static String curl(List<LogEntry> items) {
        return TargetApi.text(requested(items).stream().map(e -> MessageActions.curl(e.service(), e.request())).toList());
    }

    void setNotes(List<LogEntry> items, String notes) {
        for (LogEntry e : items) { e.setNotes(notes); ctx.store().updated(e); }
    }

    void highlight(List<LogEntry> items, String colour) {
        if (!COLOURS.contains(colour)) throw new IllegalArgumentException("There is no such colour.");
        for (LogEntry e : items) { e.setHighlight(colour); ctx.store().updated(e); }
    }

    void addToSiteMap(List<LogEntry> items) {
        for (LogEntry e : items) {
            if (e.offSiteMap()) { e.setOffSiteMap(false); ctx.store().updated(e); }
            ctx.siteMapChanged(e);
        }
    }

    void delete(List<LogEntry> items) {
        items.forEach(ctx.store()::remove);
        onRemoved.run();
    }

    /** Empty the proxy's history. What the other tools sent stays in the Logger. */
    void clear() { delete(ctx.store().all().stream().filter(e -> "proxy".equals(e.tool())).toList()); }
}
