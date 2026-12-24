package opensuite.repeater;

import opensuite.core.HttpClient;
import opensuite.core.HttpMessage;
import opensuite.core.HttpMode;
import opensuite.core.HttpService;
import opensuite.core.LogEntry;
import opensuite.core.SuiteContext;

import java.util.function.UnaryOperator;

/** How Repeater sends a request, whichever front end asks: what its settings mean, and what is recorded afterwards. */
final class RepeaterSend {
    private RepeaterSend() {}

    /** Each setting's default, as the string the store would hold. */
    static String defaultOf(String key) {
        switch (key) {
            case RepeaterSettingsPanel.H1_REUSE: case RepeaterSettingsPanel.ALPN_OVERRIDE:
            case RepeaterSettingsPanel.REDIRECT_COOKIES: case RepeaterSettingsPanel.REDIRECT_PROTOCOL: return "false";
            case RepeaterSettingsPanel.FOLLOW: return "never";
            case RepeaterSettingsPanel.STREAM_TIMEOUT: return "600";
            default: return "true";
        }
    }

    /** What one send needs. */
    record Prepared(HttpService svc, HttpMessage req, HttpClient.Options opt) { }

    /** Make {@code typed} ready to go to {@code svc}, with the settings as {@code setting} gives them now. */
    static Prepared prepare(SuiteContext ctx, HttpService svc, byte[] typed, HttpMode chosen, UnaryOperator<String> setting) {
        if (chosen == HttpMode.HTTP_1 && on(setting, RepeaterSettingsPanel.NORMALISE)) typed = HttpClient.normaliseLineEndings(typed);
        HttpMessage req = new HttpMessage(typed);
        boolean updateLength = on(setting, RepeaterSettingsPanel.UPDATE_LENGTH);
        if (updateLength && req.body().length > 0) req.updateContentLength();
        String follow = setting.apply(RepeaterSettingsPanel.FOLLOW);
        HttpClient.Options opt = new HttpClient.Options();
        opt.updateContentLength = updateLength;
        opt.unpackGzip = on(setting, RepeaterSettingsPanel.UNPACK);
        opt.followRedirects = !"never".equals(follow);
        if ("onsite".equals(follow)) {
            opt.redirectFilter = (from, to) -> from.host().equalsIgnoreCase(to.host()) && from.port() == to.port();
        } else if ("inscope".equals(follow)) {
            opt.redirectFilter = (from, to) -> ctx.scope().isInScope(to, "/");
        }
        opt.cookiesInRedirects = on(setting, RepeaterSettingsPanel.REDIRECT_COOKIES);
        opt.modeAcrossHosts = on(setting, RepeaterSettingsPanel.REDIRECT_PROTOCOL);
        opt.keepAlive = on(setting, RepeaterSettingsPanel.H1_REUSE);
        opt.h2Reuse = on(setting, RepeaterSettingsPanel.H2_REUSE);
        opt.h2StripConnection = on(setting, RepeaterSettingsPanel.STRIP_CONNECTION);
        int seconds;
        try { seconds = Integer.parseInt(setting.apply(RepeaterSettingsPanel.STREAM_TIMEOUT).trim()); }
        catch (NumberFormatException ex) { seconds = 600; }
        opt.streamTimeoutMs = (int) Math.min(Integer.MAX_VALUE, Math.max(0, seconds) * 1000L);
        opt.session = ctx.sessions();
        opt.sessionTool = "repeater";
        opt.mode = chosen == HttpMode.HTTP_2 && on(setting, RepeaterSettingsPanel.ALPN_OVERRIDE) ? HttpMode.HTTP_2_IGNORE_ALPN : chosen;
        return new Prepared(svc, req, opt);
    }

    private static boolean on(UnaryOperator<String> setting, String key) { return "true".equals(setting.apply(key)); }

    /** The status line of a send that was answered. */
    static String statusOf(HttpClient.Result r) {
        int redirs = r.redirectsFollowed;
        String text = "Done" + (redirs > 0 ? " (followed " + redirs + " redirect" + (redirs == 1 ? "" : "s") + ")" : "");
        return r.note.isEmpty() ? text : text + ". " + r.note;
    }

    /** Put an answered send in the Logger and the site map. */
    static void record(SuiteContext ctx, Prepared p, HttpClient.Result r, long millis) {
        LogEntry entry = new LogEntry("repeater", p.svc(), p.req());
        entry.setResponse(r.response);
        entry.setRemoteIp(r.remoteIp);
        entry.setDurationMillis(millis);
        ctx.store().add(entry);
        ctx.siteMapChanged(entry);
    }
}
