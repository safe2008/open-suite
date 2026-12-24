package opensuite.web;

import opensuite.core.HttpMode;
import opensuite.core.HttpService;
import opensuite.core.Json;
import opensuite.repeater.RepeaterSession;
import opensuite.repeater.RepeaterSession.Group;
import opensuite.repeater.RepeaterSession.Tab;

import java.util.Map;
import java.util.stream.Collectors;

/** Repeater's tabs as the pages list them, and what the pages may ask of one. */
final class RepeaterApi {

    private static final int LONGEST_TITLE = 100;

    private final RepeaterSession tabs;

    RepeaterApi(RepeaterSession tabs) { this.tabs = tabs; }

    String json() {
        return "{\"tabs\":[" + tabs.tabs().stream().map(RepeaterApi::row).collect(Collectors.joining(","))
                + "],\"groups\":[" + tabs.groups().stream().map(RepeaterApi::row).collect(Collectors.joining(","))
                + "],\"webSocketTabs\":" + tabs.webSocketTabs() + "}";
    }

    private static String row(Tab t) {
        return "{\"id\":" + t.id()
                + ",\"title\":" + Json.quote(t.title())
                + ",\"host\":" + Json.quote(t.service().host())
                + ",\"port\":" + t.service().port()
                + ",\"secure\":" + t.service().secure()
                + ",\"revision\":" + t.revision()
                + ",\"sending\":" + t.sending()
                + ",\"status\":" + Json.quote(t.status())
                + ",\"length\":" + t.response().length
                + ",\"millis\":" + t.millis()
                + ",\"answers\":" + t.answers()
                + ",\"send\":" + t.send()
                + ",\"sends\":" + t.sends()
                + ",\"edited\":" + t.edited()
                + ",\"group\":" + Json.quote(t.group()) + "}";
    }

    private static String row(Group g) {
        return "{\"name\":" + Json.quote(g.name()) + ",\"color\":\"#%06x\"".formatted(g.rgb()) + ",\"collapsed\":" + g.collapsed() + "}";
    }

    boolean collapse(Map<String, String> query) { return tabs.collapse(query.getOrDefault("name", ""), "1".equals(query.get("collapsed"))); }

    /** Do what was asked of a tab; false when the tab is not there or not in a state for it. */
    boolean change(long id, String what, Map<String, String> query) {
        return switch (what) {
            case "send" -> tabs.send(id, mode(query.getOrDefault("mode", "1")));
            case "cancel" -> tabs.cancel(id);
            case "close" -> tabs.close(id);
            case "back" -> tabs.step(id, true);
            case "forward" -> tabs.step(id, false);
            case "group" -> tabs.group(id, query.getOrDefault("name", "").isBlank() ? "" : title(query.get("name")));
            case "title" -> tabs.rename(id, title(query.getOrDefault("title", "")));
            case "target" -> tabs.retarget(id, target(query));
            default -> throw new IllegalArgumentException("Repeater cannot " + what);
        };
    }

    private static HttpMode mode(String given) {
        return switch (given) {
            case "1" -> HttpMode.HTTP_1;
            case "2" -> HttpMode.HTTP_2;
            default -> throw new IllegalArgumentException("mode must be 1 or 2");
        };
    }

    private static String title(String given) {
        String title = given.strip();
        if (title.isEmpty() || title.length() > LONGEST_TITLE) throw new IllegalArgumentException("A name has 1 to " + LONGEST_TITLE + " characters.");
        return title;
    }

    private static HttpService target(Map<String, String> query) {
        String host = query.getOrDefault("host", "").strip();
        if (host.isEmpty() || host.chars().anyMatch(c -> c <= ' ' || c == '/' || c == '@' || c == '%')) throw new IllegalArgumentException("That is not a host name.");
        int port;
        try { port = Integer.parseInt(query.getOrDefault("port", "")); }
        catch (NumberFormatException e) { port = 0; }
        if (port < 1 || port > 65535) throw new IllegalArgumentException("A port is from 1 to 65535.");
        return new HttpService(host, port, "1".equals(query.get("secure")));
    }
}
