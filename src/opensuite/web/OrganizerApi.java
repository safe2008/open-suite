package opensuite.web;

import opensuite.core.HttpMessage;
import opensuite.core.Json;
import opensuite.core.LogEntry;
import opensuite.organizer.OrganizerItem;
import opensuite.organizer.OrganizerStore;

import java.util.Arrays;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

/** The Organizer as its page sees it: what was set aside, with a status and notes. */
final class OrganizerApi {

    private static final int MOST_NOTES = 20_000;

    private final OrganizerStore store;
    /** What the browser calls each item. An id is never used twice, so a late click cannot hit another item. */
    private final Map<OrganizerItem, Long> ids = new IdentityHashMap<>();
    private long lastId;

    OrganizerApi(OrganizerStore store) { this.store = store; }

    private synchronized long id(OrganizerItem item) { return ids.computeIfAbsent(item, i -> ++lastId); }

    Optional<OrganizerItem> find(long id) { return store.all().stream().filter(i -> id(i) == id).findFirst(); }

    /** The newest first. */
    String list() {
        List<OrganizerItem> all = store.all().reversed();
        synchronized (this) { ids.keySet().removeIf(known -> all.stream().noneMatch(i -> i == known)); }
        return all.stream().map(this::row).collect(Collectors.joining(",", "{\"items\":[", "]}"));
    }

    private String row(OrganizerItem i) {
        HttpMessage response = i.response;
        return "{\"id\":" + id(i)
                + ",\"time\":" + i.time
                + ",\"status\":" + Json.quote(i.statusLabel())
                + ",\"collection\":" + Json.quote(i.collection())
                + ",\"tool\":" + Json.quote(i.sourceTool == null ? "" : i.sourceTool)
                + ",\"method\":" + Json.quote(i.request == null ? "" : i.request.method())
                + ",\"host\":" + Json.quote(i.service == null ? "" : i.service.url())
                + ",\"path\":" + Json.quote(i.path() + (i.query() == null || i.query().isEmpty() ? "" : "?" + i.query()))
                + ",\"code\":" + (response == null ? 0 : response.statusCode())
                + ",\"length\":" + (response == null ? 0 : response.raw().length)
                + ",\"notes\":" + Json.quote(i.notes == null ? "" : i.notes) + "}";
    }

    /** A copy, so that it stays when the history is cleared. */
    void add(LogEntry e) {
        String tool = e.tool().isEmpty() ? "" : Character.toUpperCase(e.tool().charAt(0)) + e.tool().substring(1);
        store.add(new OrganizerItem(e.service(), copy(e.request()), e.hasResponse() ? copy(e.response()) : null, "", tool, e.durationMillis()));
    }

    private static HttpMessage copy(HttpMessage m) { return m == null ? null : m.copy(); }

    /** False when the item is gone. */
    boolean change(long id, String what, String to) {
        Optional<OrganizerItem> found = find(id);
        if (found.isEmpty()) return false;
        OrganizerItem item = found.get();
        switch (what) {
            case "remove" -> { store.remove(item); return true; }
            case "status" -> {
                if (!Arrays.asList(OrganizerItem.STATUSES).contains(to)) throw new IllegalArgumentException("There is no such status.");
                item.status = to;
            }
            case "notes" -> {
                if (to.length() > MOST_NOTES) throw new IllegalArgumentException("The notes are too long.");
                item.notes = to;
            }
            default -> throw new IllegalArgumentException("Items have a status and notes, and can be removed.");
        }
        store.changed();
        return true;
    }
}
