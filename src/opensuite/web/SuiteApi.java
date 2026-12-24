package opensuite.web;

import opensuite.core.Alert;
import opensuite.core.Issue;
import opensuite.core.Json;
import opensuite.core.MemoryUse;
import opensuite.core.SuiteContext;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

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
    String issues() {
        List<Issue> all = new ArrayList<>(ctx.issues());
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
                    .append(",\"path\":").append(Json.quote(issue.path() == null ? "" : issue.path()))
                    .append(",\"time\":").append(issue.time()).append('}');
        }
        return b.append("]}").toString();
    }

    /** As the desktop's status bar has it: everything Open Suite runs out of the computer's memory, or itself out of its limit. */
    static String memory() {
        MemoryUse.Reading m = MemoryUse.latest();
        boolean whole = m.whole() && m.machine() > 0;
        return "{\"used\":" + m.total() + ",\"of\":" + (whole ? m.machine() : Runtime.getRuntime().maxMemory())
                + ",\"whole\":" + whole + "}";
    }
}
