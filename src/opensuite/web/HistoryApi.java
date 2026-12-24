package opensuite.web;

import opensuite.core.HttpMessage;
import opensuite.core.Json;
import opensuite.core.LogEntry;
import opensuite.core.MessageStore;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/** The proxy's history as the Web App lists it: newest first, filtered here so a large project never crosses the wire whole. */
final class HistoryApi {

    static final int DEFAULT_LIMIT = 200, MOST_ROWS = 2000;
    private static final String PROXY = "proxy";

    /** What the list is narrowed to. An empty text matches everything; a status class of 0 is any status. */
    record Filter(String text, String method, int statusClass, int limit) {

        static Filter from(Map<String, String> query) {
            return new Filter(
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

    String list(Filter filter) {
        List<LogEntry> all = store.all();
        StringBuilder rows = new StringBuilder();
        int total = 0, matched = 0;
        for (int i = all.size() - 1; i >= 0; i--) {
            LogEntry e = all.get(i);
            if (!PROXY.equals(e.tool())) continue;
            total++;
            if (!filter.matches(e)) continue;
            if (matched++ < filter.limit()) {
                if (!rows.isEmpty()) rows.append(',');
                rows.append(row(e));
            }
        }
        return "{\"total\":" + total + ",\"matched\":" + matched + ",\"entries\":[" + rows + "]}";
    }

    /** The entry with this number; the numbers rise, but an entry can have been removed. */
    Optional<LogEntry> find(int number) {
        List<LogEntry> all = store.all();
        for (int i = all.size() - 1; i >= 0; i--) if (all.get(i).number() == number) return Optional.of(all.get(i));
        return Optional.empty();
    }

    /** The bytes of one side of an exchange, or empty when there are none (no answer came). */
    static byte[] bytes(LogEntry e, boolean request) {
        if (request ? !e.hasRequest() : !e.hasResponse()) return new byte[0];
        HttpMessage m = request ? e.request() : e.response();
        return m == null ? new byte[0] : m.raw();
    }

    static String row(LogEntry e) {
        return "{\"number\":" + e.number()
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
                + "}";
    }
}
