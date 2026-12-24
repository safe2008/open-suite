package opensuite.web;

import opensuite.core.HttpService;
import opensuite.core.Issue;
import opensuite.core.Json;
import opensuite.core.LogEntry;
import opensuite.core.Scope;
import opensuite.core.SuiteContext;
import opensuite.target.LiveSiteMap;
import opensuite.ui.MessageActions;

import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Predicate;
import java.util.stream.Collectors;

/** Target as its pages see it: the site map and the scope. */
final class TargetApi {

    private static final int MOST_ROWS = 3000, MOST_ITEMS = 1000;

    private final SuiteContext ctx;
    private final LiveSiteMap map;

    TargetApi(SuiteContext ctx, LiveSiteMap map) {
        this.ctx = ctx;
        this.map = map;
    }

    /** The tree with the nodes in {@code open}, a list of their ids, opened. */
    String tree(String open, boolean inScopeOnly) {
        Set<Long> ids = new HashSet<>();
        for (String id : open.split(",")) {
            if (id.isEmpty()) continue;
            try { ids.add(Long.parseLong(id)); }
            catch (NumberFormatException e) { throw new IllegalArgumentException("open must be a list of numbers"); }
        }
        List<LiveSiteMap.Row> rows = map.rows(ids, inScopeOnly, MOST_ROWS);
        return "{\"cut\":" + (rows.size() >= MOST_ROWS) + ",\"rows\":[" + rows.stream().map(TargetApi::row).collect(Collectors.joining(",")) + "]}";
    }

    private static String row(LiveSiteMap.Row r) {
        return "{\"id\":" + r.id() + ",\"depth\":" + r.depth() + ",\"label\":" + Json.quote(r.label()) + ",\"host\":" + r.host()
                + ",\"inScope\":" + r.inScope() + ",\"requested\":" + r.requested()
                + ",\"hasChildren\":" + r.hasChildren() + ",\"open\":" + r.open() + "}";
    }

    /** The addresses at or below a node, the newest first, as rows of the history. */
    Optional<String> items(long id) {
        return map.items(id).map(all -> {
            StringBuilder b = new StringBuilder("{\"total\":" + all.size() + ",\"items\":[");
            int least = Math.max(0, all.size() - MOST_ITEMS);
            for (int i = all.size() - 1; i >= least; i--) {
                b.append(i == all.size() - 1 ? "" : ",").append("{\"requested\":").append(all.get(i).requested())
                        .append(",\"entry\":").append(HistoryApi.row(all.get(i).entry())).append('}');
            }
            return b.append("]}").toString();
        });
    }

    /** The ids of the nodes to open to see all of a branch, or only what was requested in it. */
    Optional<String> branch(long id, boolean requestedOnly) {
        return map.branch(id, requestedOnly, MOST_ROWS)
                .map(ids -> ids.stream().map(String::valueOf).collect(Collectors.joining(",", "{\"ids\":[", "]}")));
    }

    /** What was requested at or below a node, without what was only seen as a link. */
    Optional<List<LogEntry>> requested(long id) {
        return map.items(id).map(all -> all.stream().filter(LiveSiteMap.Item::requested).map(LiveSiteMap.Item::entry).toList());
    }

    /** Every address at or below a node, one to a line. */
    Optional<String> urls(long id) {
        return map.items(id).map(all -> text(all.stream().map(i -> i.entry().url()).toList()));
    }

    /** Every link in the responses at or below a node, once each, one to a line. */
    Optional<String> links(long id) {
        return requested(id).map(TargetApi::linksIn);
    }

    static String linksIn(List<LogEntry> entries) {
        Set<String> found = new LinkedHashSet<>();
        for (LogEntry e : entries) {
            if (e.response() != null) MessageActions.linksIn(e.response(), e.url()).lines().forEach(found::add);
        }
        return text(found);
    }

    static String text(Iterable<String> lines) { return "{\"text\":" + Json.quote(String.join("\n", lines)) + "}"; }

    /** Take a node out of the map. False when it is gone. */
    boolean delete(long id) { return map.delete(id); }

    /** Whether an issue is at or below a node. */
    Optional<Predicate<Issue>> issuesOf(long id) {
        return map.place(id).map(p -> issue -> {
            if (issue.service() == null || !issue.service().url().equals(p.service().url())) return false;
            String path = issue.path() == null ? "/" : issue.path();
            return p.host() || path.equals(p.path()) || path.startsWith(p.path() + "/") || path.startsWith(p.path() + "?");
        });
    }

    String scope() { return "{\"include\":" + rules(ctx.scope().include()) + ",\"exclude\":" + rules(ctx.scope().exclude()) + "}"; }

    private static String rules(List<Scope.Rule> rules) {
        return rules.stream().map(r -> "{\"text\":" + Json.quote(r.describe()) + ",\"enabled\":" + r.enabled
                + ",\"prefix\":" + r.isPrefix() + ",\"subdomains\":" + r.subdomains + "}").collect(Collectors.joining(",", "[", "]"));
    }

    /** Take a node of the map into scope, or out of it. False when it is gone. */
    boolean setInScope(long id, boolean in) {
        Optional<LiveSiteMap.Place> found = map.place(id);
        if (found.isEmpty()) return false;
        HttpService service = found.get().service();
        if (in) ctx.scope().includeUrl(service, found.get().path(), found.get().host());
        else ctx.scope().removeUrl(service, found.get().path(), found.get().host());
        ctx.scopeChanged();
        return true;
    }

    /** Add, remove, enable or disable a rule. False when the rule is not there (any more). */
    boolean changeScope(String list, String what, Map<String, String> query) {
        List<Scope.Rule> rules = list.equals("include") ? ctx.scope().include() : ctx.scope().exclude();
        String text = query.getOrDefault("rule", "").strip();
        if (what.equals("add")) {
            Scope.Rule rule = Scope.Rule.prefix(text, "1".equals(query.get("subdomains")));
            if (rule == null) throw new IllegalArgumentException("Write an address such as https://example.com or example.com/app.");
            if (rules.stream().noneMatch(r -> rule.prefix.equals(r.prefix) && rule.subdomains == r.subdomains)) rules.add(rule);
        } else {
            Optional<Scope.Rule> found = rules.stream().filter(r -> r.describe().equals(text)).findFirst();
            if (found.isEmpty()) return false;
            switch (what) {
                case "remove" -> rules.remove(found.get());
                case "enable" -> found.get().enabled = true;
                case "disable" -> found.get().enabled = false;
                default -> throw new IllegalArgumentException("Rules are added, removed, enabled or disabled.");
            }
        }
        ctx.scopeChanged();
        return true;
    }
}
