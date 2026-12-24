package opensuite.web;

import opensuite.core.Json;
import opensuite.core.NetworkConfig;
import opensuite.mcp.McpService;
import opensuite.core.ProjectOptions;
import opensuite.core.Settings;
import opensuite.oast.Collaborator;
import opensuite.proxy.ProxyOption;
import opensuite.repeater.RepeaterSettingsPanel;

import java.util.List;
import java.util.function.UnaryOperator;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

/** The settings the Web App's tools follow. They are the desktop's own, under the same keys and in the same words. */
final class SettingsApi {

    private static final String COLLABORATOR_MODE = "oast.mode";
    private static final int LONGEST = 2000;

    private enum Kind { SWITCH, CHOICE, TEXT, SECRET }

    /** One setting. The check gives the value to keep, or throws what is wrong with the one given. */
    private record Setting(String key, Kind kind, String label, String initially, List<String> values, List<String> labels, UnaryOperator<String> check) { }

    private record Group(String title, String about, List<Setting> settings) { }

    private static final List<Group> GROUPS = List.of(
            new Group("Proxy: requests", "", List.of(
                    proxy(ProxyOption.FIX_NEWLINES, "Automatically fix missing or superfluous new lines at end of request"),
                    proxy(ProxyOption.CL_REQUESTS, "Automatically update Content-Length header when the request is edited"),
                    proxy(ProxyOption.CL_RESPONSES, "Automatically update Content-Length header when the response is edited"),
                    proxy(ProxyOption.HTTP10, "Use HTTP/1.0 in requests to server"),
                    proxy(ProxyOption.HTTP10_RESPONSES, "Use HTTP/1.0 in responses to client"),
                    proxy(ProxyOption.CLOSE_RESPONSES, "Set response header \"Connection: close\""),
                    proxy(ProxyOption.CLOSE_REQUESTS, "Set \"Connection: close\" on incoming requests"),
                    proxy(ProxyOption.STRIP_PROXY_HEADERS, "Strip Proxy-* headers in incoming requests"),
                    proxy(ProxyOption.REMOVE_ENCODINGS, "Remove unsupported encodings from Accept-Encoding headers in incoming requests"),
                    proxy(ProxyOption.STRIP_WS_EXTENSIONS, "Strip Sec-WebSocket-Extensions headers in incoming requests"),
                    proxy(ProxyOption.UNPACK_REQUESTS, "Unpack gzip / deflate in requests"))),
            new Group("Proxy: what pages are changed to", "Changes to responses on their way to the browser.", List.of(
                    proxy(ProxyOption.UNHIDE, "Unhide hidden form fields"),
                    proxy(ProxyOption.HIGHLIGHT_UNHIDDEN, "Prominently highlight unhidden fields"),
                    proxy(ProxyOption.ENABLE_DISABLED, "Enable disabled form fields"),
                    proxy(ProxyOption.REMOVE_LIMITS, "Remove input field length limits"),
                    proxy(ProxyOption.REMOVE_JS_VALIDATION, "Remove JavaScript form validation"),
                    proxy(ProxyOption.REMOVE_ALL_JS, "Remove all JavaScript"),
                    proxy(ProxyOption.REMOVE_OBJECTS, "Remove <object> tags"),
                    proxy(ProxyOption.HTTPS_TO_HTTP, "Convert HTTPS links to HTTP"),
                    proxy(ProxyOption.REMOVE_SECURE, "Remove secure flag from cookies"),
                    proxy(ProxyOption.STRIP_SECURITY_HEADERS, "Strip response security headers (CSP, X-Frame-Options) for a proof of concept"))),
            new Group("Proxy: what is recorded", "", List.of(
                    on(ProjectOptions.LOG_OUT_OF_SCOPE, true, "Record traffic that is out of scope"),
                    proxy(ProxyOption.DONT_LOG, "Don't send items to Proxy history or live tasks"),
                    proxy(ProxyOption.DISABLE_WEB_INTERFACE, "Disable web interface at http://opensuite"),
                    proxy(ProxyOption.SUPPRESS_ERRORS, "Suppress Open Suite error messages in browser"))),
            new Group("Repeater", "", List.of(
                    on(RepeaterSettingsPanel.UPDATE_LENGTH, true, "Update content length"),
                    on(RepeaterSettingsPanel.UNPACK, true, "Unpack compressed responses"),
                    on(RepeaterSettingsPanel.NORMALISE, true, "Normalize HTTP/1 line endings"),
                    on(RepeaterSettingsPanel.STRIP_CONNECTION, true, "Strip Connection header over HTTP/2"),
                    on(RepeaterSettingsPanel.H1_REUSE, false, "HTTP/1 connection reuse"),
                    on(RepeaterSettingsPanel.H2_REUSE, true, "HTTP/2 connection reuse"),
                    on(RepeaterSettingsPanel.ALPN_OVERRIDE, false, "Allow HTTP/2 ALPN override"),
                    choice(RepeaterSettingsPanel.FOLLOW, "Follow redirects", List.of(RepeaterSettingsPanel.FOLLOW_VALUES), List.of(RepeaterSettingsPanel.FOLLOW_LABELS)),
                    on(RepeaterSettingsPanel.REDIRECT_COOKIES, false, "Process cookies in redirects"),
                    on(RepeaterSettingsPanel.REDIRECT_PROTOCOL, false, "Use selected protocol for cross-domain redirects"),
                    number(RepeaterSettingsPanel.STREAM_TIMEOUT, "600", "Streaming response timeout (seconds, 0 for none)", 0, 86_400))),
            new Group("Network", "What every tool that sends requests follows.", List.of(
                    on(NetworkConfig.HTTP2_DEFAULT, true, "Default to HTTP/2 if the server supports it"),
                    on(NetworkConfig.TLS_VERIFY, false, "Verify the certificates of servers"),
                    on(NetworkConfig.SOCKS_ON, false, "Use a SOCKS proxy"),
                    text(NetworkConfig.SOCKS_HOST, Kind.TEXT, "SOCKS proxy host", SettingsApi::host),
                    number(NetworkConfig.SOCKS_PORT, "", "SOCKS proxy port", 1, 65_535))),
            new Group("Collaborator", "An outside service that records who looks up the addresses it gives. The scanner uses it too. A change is followed when the Collaborator is next started.", List.of(
                    choice(COLLABORATOR_MODE, "Server", List.of("default", "private", "none"), List.of("The default public server", "A private server", "Don't use Collaborator")),
                    text(Collaborator.SERVER_KEY, Kind.TEXT, "Private server", SettingsApi::server),
                    text(Collaborator.TOKEN_KEY, Kind.SECRET, "Auth token (optional)", v -> v))),
            new Group("Agents", "The server that agents connect to, on this computer only.", List.of(
                    on(McpService.RUN, true, "Run the MCP server while there is an agent"),
                    number(McpService.PORT, String.valueOf(McpService.DEFAULT_PORT), "MCP server port", 1, 65_535))));

    private static Setting proxy(ProxyOption o, String label) { return on(o.key, o.initially, label); }

    private static Setting on(String key, boolean initially, String label) {
        return choice(Kind.SWITCH, key, String.valueOf(initially), label, List.of("true", "false"), List.of());
    }

    private static Setting choice(String key, String label, List<String> values, List<String> labels) {
        return choice(Kind.CHOICE, key, values.get(0), label, values, labels);
    }

    private static Setting choice(Kind kind, String key, String initially, String label, List<String> values, List<String> labels) {
        return new Setting(key, kind, label, initially, values, labels, v -> {
            if (!values.contains(v)) throw Wire.unreadable();
            return v;
        });
    }

    private static Setting text(String key, Kind kind, String label, UnaryOperator<String> check) {
        return new Setting(key, kind, label, "", List.of(), List.of(), check);
    }

    private static Setting number(String key, String initially, String label, int least, int most) {
        return new Setting(key, Kind.TEXT, label, initially, List.of(), List.of(), v -> {
            if (v.isEmpty()) return initially;
            if (!v.matches("\\d{1,9}") || Integer.parseInt(v) < least || Integer.parseInt(v) > most)
                throw new IllegalArgumentException("\"" + label + "\" is a number from " + least + " to " + most + ".");
            return v;
        });
    }

    private static String host(String v) {
        if (v.chars().anyMatch(c -> c <= ' ' || c == '/' || c == '@')) throw new IllegalArgumentException("That is not a host name.");
        return v;
    }

    private static String server(String v) {
        if (!v.isEmpty()) Wire.address(v);
        return v;
    }

    private final Settings settings;
    /** Has the proxy follow the settings as they are now. */
    private final Runnable apply;

    SettingsApi(Settings settings, Runnable apply) {
        this.settings = settings;
        this.apply = apply;
    }

    String json() {
        return GROUPS.stream().map(g -> "{\"title\":" + Json.quote(g.title()) + ",\"about\":" + Json.quote(g.about()) + ",\"settings\":"
                + g.settings().stream().map(this::row).collect(Collectors.joining(",", "[", "]")) + "}").collect(Collectors.joining(",", "{\"groups\":[", "]}"));
    }

    private String row(Setting s) {
        String value = value(s);
        boolean secret = s.kind() == Kind.SECRET;
        return "{\"key\":" + Json.quote(s.key()) + ",\"kind\":\"" + s.kind().name().toLowerCase(java.util.Locale.ROOT) + "\",\"label\":" + Json.quote(s.label())
                // A secret is not given back, only that there is one.
                + ",\"value\":" + Json.quote(secret ? "" : value) + ",\"isSet\":" + !value.isEmpty()
                + ",\"choices\":" + IntStream.range(0, s.labels().size()).mapToObj(i -> "{\"value\":" + Json.quote(s.values().get(i)) + ",\"label\":" + Json.quote(s.labels().get(i)) + "}")
                        .collect(Collectors.joining(",", "[", "]")) + "}";
    }

    private String value(Setting s) {
        String value = settings.get(s.key(), s.initially());
        if (!s.key().equals(COLLABORATOR_MODE) || value.equals("none")) return value;
        // As the desktop reads it: a private server is one that has an address.
        return settings.get(Collaborator.SERVER_KEY, "").isBlank() ? "default" : "private";
    }

    /** False when there is no such setting here. */
    synchronized boolean set(String key, String given) {
        Setting s = GROUPS.stream().flatMap(g -> g.settings().stream()).filter(o -> o.key().equals(key)).findFirst().orElse(null);
        if (s == null) return false;
        if (given.length() > LONGEST) throw new IllegalArgumentException("This is too long.");
        String value = s.check().apply(given.strip());
        if (key.equals(COLLABORATOR_MODE)) {
            if (value.equals("private") && settings.get(Collaborator.SERVER_KEY, "").isBlank()) throw new IllegalArgumentException("Write the address of the private server, and it is used.");
            if (!value.equals("private")) settings.set(Collaborator.SERVER_KEY, "");
        }
        if (key.equals(Collaborator.SERVER_KEY)) settings.set(COLLABORATOR_MODE, value.isEmpty() ? "default" : "private");
        settings.set(key, value);
        apply.run();
        return true;
    }
}
