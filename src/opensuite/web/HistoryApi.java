package opensuite.web;

import opensuite.core.HttpMessage;
import opensuite.core.Json;
import opensuite.core.LogEntry;
import opensuite.core.MessageStore;
import opensuite.core.SuiteContext;
import opensuite.locator.LocatorSearch;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;
import java.util.stream.Collectors;

/** Recorded traffic as the Web App lists it, for the proxy's history and the Logger: newest first, filtered here so a large project never crosses the wire whole. */
final class HistoryApi {

    static final int DEFAULT_LIMIT = 200, MOST_ROWS = 2000;
    private static final int MOST_HITS = 1000;
    private static final long LONGEST_SEARCH_NANOS = 20_000_000_000L;
    private static final String PROXY = "proxy";

    /** What the list is narrowed to. An empty tool or text matches everything; a status class of 0 is any status. */
    record Filter(String tool, String text, String method, int statusClass, int limit) {

        static Filter from(Map<String, String> query) {
            return new Filter(
                    query.getOrDefault("tool", PROXY),
                    query.getOrDefault("q", "").toLowerCase(Locale.ROOT),
                    query.getOrDefault("method", ""),
                    number(query, "status", 0, 0, 5),
                    number(query, "limit", DEFAULT_LIMIT, 1, MOST_ROWS));
        }

        private static int number(Map<String, String> query, String name, int otherwise, int least, int most) {
            String given = query.get(name);
            if (given == null || given.isEmpty()) return otherwise;
            int n;
            try { n = Integer.parseInt(given); }
            catch (NumberFormatException e) { throw new IllegalArgumentException(name + " must be a number"); }
            if (n < least || n > most) throw new IllegalArgumentException(name + " must be from " + least + " to " + most);
            return n;
        }

        boolean matches(LogEntry e) {
            if (!method.isEmpty() && !method.equalsIgnoreCase(e.method())) return false;
            if (statusClass != 0 && e.status() / 100 != statusClass) return false;
            return text.isEmpty() || e.url().toLowerCase(Locale.ROOT).contains(text);
        }
    }

    private final MessageStore store;

    HistoryApi(MessageStore store) { this.store = store; }

    String list(Filter filter) { return list(filter, e -> filter.tool().isEmpty() || filter.tool().equals(e.tool())); }

    /** The entries that are {@code among} those listed, narrowed by the filter; its tool is not looked at. */
    String list(Filter filter, Predicate<LogEntry> among) {
        List<LogEntry> all = store.all();
        StringBuilder rows = new StringBuilder();
        int total = 0, matched = 0;
        for (int i = all.size() - 1; i >= 0; i--) {
            LogEntry e = all.get(i);
            if (!among.test(e)) continue;
            total++;
            if (!filter.matches(e)) continue;
            if (matched++ < filter.limit()) {
                if (!rows.isEmpty()) rows.append(',');
                rows.append(row(e));
            }
        }
        return "{\"total\":" + total + ",\"matched\":" + matched + ",\"entries\":[" + rows + "]}";
    }

    /** The entry with this number, unless it was removed. */
    Optional<LogEntry> find(int number) { return Optional.ofNullable(store.withNumber(number)); }

    /** The bytes of one side of an exchange, or empty when there are none (no answer came). */
    static byte[] bytes(LogEntry e, boolean request) {
        if (request ? !e.hasRequest() : !e.hasResponse()) return new byte[0];
        HttpMessage m = request ? e.request() : e.response();
        return m == null ? new byte[0] : m.raw();
    }

    /** The parameters of a request, in its order. */
    static String parameters(LogEntry e) {
        if (!e.hasRequest() || e.request() == null) return "[]";
        return e.request().parameters().stream()
                .map(p -> "{\"name\":" + Json.quote(p.name()) + ",\"type\":" + Json.quote(p.type().name()) + "}")
                .collect(Collectors.joining(",", "[", "]"));
    }

    /** What the Locator finds in all recorded traffic, for as long as it may look. */
    static String locate(SuiteContext ctx, Map<String, String> query) {
        LocatorSearch.Type type;
        try { type = LocatorSearch.Type.valueOf(query.getOrDefault("type", "TEXT")); }
        catch (IllegalArgumentException e) { throw new IllegalArgumentException("There is no such kind of search."); }
        Set<String> parts = Set.of(query.getOrDefault("parts", "").split(","));
        LocatorSearch.Options options = new LocatorSearch.Options(type, query.getOrDefault("q", ""), on(query, "regex"), on(query, "case"), on(query, "invert"),
                new LocatorSearch.Parts(parts.contains("requestHeaders"), parts.contains("requestBody"), parts.contains("responseHeaders"), parts.contains("responseBody")));
        String problem = LocatorSearch.problem(options);
        if (problem != null) throw new IllegalArgumentException(problem + ".");
        if (type == LocatorSearch.Type.TEXT && options.text().isEmpty()) throw new IllegalArgumentException("Write what to look for.");
        long until = System.nanoTime() + LONGEST_SEARCH_NANOS;
        BooleanSupplier late = () -> System.nanoTime() > until;
        boolean inScope = on(query, "inScope");
        List<LocatorSearch.Hit> hits = LocatorSearch.search(ctx.store().all(), options, e -> !inScope || ctx.scope().isInScope(e), late);
        return "{\"found\":" + hits.size() + ",\"stopped\":" + (late.getAsBoolean() || hits.size() >= LocatorSearch.MAX_HITS) + ",\"hits\":"
                + hits.stream().limit(MOST_HITS).map(h -> "{\"count\":" + h.count() + ",\"preview\":" + Json.quote(h.preview()) + ",\"entry\":" + row(h.entry()) + "}")
                        .collect(Collectors.joining(",", "[", "]")) + "}";
    }

    private static boolean on(Map<String, String> query, String name) { return "1".equals(query.get(name)); }

    static String row(LogEntry e) {
        return "{\"number\":" + e.number()
                + ",\"tool\":" + Json.quote(e.tool())
                + ",\"time\":" + (e.time() == null ? 0 : e.time().getTime())
                + ",\"method\":" + Json.quote(e.method())
                + ",\"host\":" + Json.quote(e.service().url())
                + ",\"path\":" + Json.quote(e.pathAndQuery())
                + ",\"status\":" + (e.hasResponse() ? e.status() : 0)
                + ",\"length\":" + (e.hasResponse() ? e.responseLen() : 0)
                + ",\"mime\":" + Json.quote(e.hasResponse() ? e.mimeType() : "")
                + ",\"millis\":" + e.durationMillis()
                + ",\"edited\":" + e.edited()
                + ",\"error\":" + Json.quote(e.error())
                + ",\"note\":" + Json.quote(e.bodyNote())
                + ",\"notes\":" + Json.quote(e.notes())
                + ",\"highlight\":" + Json.quote(e.highlight())
                + "}";
    }
}
