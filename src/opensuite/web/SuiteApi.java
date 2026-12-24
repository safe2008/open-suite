package opensuite.web;

import opensuite.core.Alert;
import opensuite.core.Classifications;
import opensuite.core.Issue;
import opensuite.core.Json;
import opensuite.core.MemoryUse;
import opensuite.core.SuiteContext;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.function.Predicate;
import java.util.stream.Collectors;

/** What the frame around the tools shows: the event log, every issue and the memory in use. */
final class SuiteApi {

    /** The most rows of either list that are sent. */
    static final int MOST = 1000;

    private final SuiteContext ctx;

    SuiteApi(SuiteContext ctx) { this.ctx = ctx; }

    /** The newest events first. */
    String eventLog() {
        List<Alert> all = ctx.alerts();
        StringBuilder b = new StringBuilder("{\"total\":" + all.size() + ",\"events\":[");
        int least = Math.max(0, all.size() - MOST);
        for (int i = all.size() - 1; i >= least; i--) {
            Alert a = all.get(i);
            b.append(i == all.size() - 1 ? "" : ",").append("{\"time\":").append(a.time.getTime())
                    .append(",\"tool\":").append(Json.quote(a.tool))
                    .append(",\"message\":").append(Json.quote(a.message))
                    .append(",\"repeats\":").append(a.repeats).append('}');
        }
        return b.append("]}").toString();
    }

    /** The most serious issues first, and the newest first among equals. */
    String issues(Predicate<Issue> wanted) {
        List<Issue> all = new ArrayList<>(ctx.issues());
        all.removeIf(wanted.negate());
        all.sort(Comparator.comparing(Issue::falsePositive).thenComparing(Issue::severity)
                .thenComparing(Comparator.comparingLong(Issue::time).reversed()));
        StringBuilder b = new StringBuilder("{\"total\":" + all.size() + ",\"issues\":[");
        for (int i = 0; i < Math.min(MOST, all.size()); i++) {
            Issue issue = all.get(i);
            b.append(i == 0 ? "" : ",").append("{\"key\":").append(Json.quote(issue.dedupeKey()))
                    .append(",\"title\":").append(Json.quote(issue.title()))
                    .append(",\"severity\":").append(Json.quote(issue.severityLabel()))
                    .append(",\"confidence\":").append(Json.quote(issue.confidence().label()))
                    .append(",\"host\":").append(Json.quote(issue.host()))
                    .append(",\"site\":").append(Json.quote(issue.service() == null ? "" : issue.service().url()))
                    .append(",\"source\":").append(Json.quote(issue.source()))
                    .append(",\"param\":").append(Json.quote(issue.param() == null ? "" : issue.param()))
                    .append(",\"comment\":").append(Json.quote(issue.comment()))
                    .append(",\"path\":").append(Json.quote(issue.path() == null ? "" : issue.path()))
                    .append(",\"time\":").append(issue.time()).append('}');
        }
        return b.append("]}").toString();
    }

    /** The issue with this key, which the list gives. */
    Optional<Issue> find(String key) { return ctx.issues().stream().filter(i -> i.dedupeKey().equals(key)).findFirst(); }

    /** Mark an issue as one that was looked at and dismissed, or as real again. False when it is gone. */
    boolean setFalsePositive(String key, boolean dismissed) {
        Optional<Issue> found = find(key);
        found.ifPresent(i -> { i.setFalsePositive(dismissed); ctx.issuesChanged(); });
        return found.isPresent();
    }

    /** What an advisory says. All of it is text: some of it was sent by the site. */
    static String advisory(Issue i) {
        return "{\"title\":" + Json.quote(i.title())
                + ",\"severity\":" + Json.quote(i.severityLabel())
                + ",\"confidence\":" + Json.quote(i.confidence().label())
                + ",\"host\":" + Json.quote(i.service() == null ? "" : i.service().url())
                + ",\"param\":" + text(i.param())
                + ",\"evidence\":" + text(i.evidence())
                + ",\"detail\":" + text(i.detail())
                + ",\"background\":" + text(i.background())
                + ",\"remediation\":" + text(i.remediation())
                + ",\"locations\":" + strings(i.locations())
                + ",\"references\":" + strings(Classifications.references(i))
                + ",\"classifications\":" + strings(Classifications.of(i).stream().map(Classifications.Entry::label).toList())
                + ",\"hasRequest\":" + (i.request() != null) + "}";
    }

    private static String text(String s) { return Json.quote(s == null ? "" : s); }

    private static String strings(List<String> all) {
        return all.stream().map(SuiteApi::text).collect(Collectors.joining(",", "[", "]"));
    }

    /** As the desktop's status bar has it: everything Open Suite runs out of the computer's memory, or itself out of its limit. */
    static String memory() {
        MemoryUse.Reading m = MemoryUse.latest();
        boolean whole = m.whole() && m.machine() > 0;
        return "{\"used\":" + m.total() + ",\"of\":" + (whole ? m.machine() : Runtime.getRuntime().maxMemory())
                + ",\"whole\":" + whole + "}";
    }
}
