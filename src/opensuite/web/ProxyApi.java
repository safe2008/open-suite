package opensuite.web;

import opensuite.core.Json;
import opensuite.core.JsonValue;
import opensuite.core.WebSocketMessage;
import opensuite.core.WebSocketStore;
import opensuite.proxy.MatchReplaceRule;
import opensuite.proxy.ProxyListener;
import opensuite.proxy.ProxyRule;
import opensuite.proxy.ProxyServer;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.function.Function;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/** The proxy's listeners and rules, and the WebSocket messages it saw. As on the desktop, listeners and rules last until the program ends. */
final class ProxyApi {

    private static final int MOST_RULES = 1000, MOST_ROWS = 2000;

    private final ProxyServer proxy;
    private final WebSocketStore messages;
    private final Runnable changed;

    ProxyApi(ProxyServer proxy, WebSocketStore messages, Runnable changed) {
        this.proxy = proxy;
        this.messages = messages;
        this.changed = changed;
        proxy.onListenersChanged(changed);
    }

    String json() {
        return "{\"listeners\":" + array(proxy.listeners().stream(), ProxyApi::listener)
                + ",\"request\":" + array(proxy.requestRules.stream(), ProxyApi::rule)
                + ",\"response\":" + array(proxy.responseRules.stream(), ProxyApi::rule)
                + ",\"match\":" + array(proxy.matchReplace.stream(), ProxyApi::rule)
                + ",\"websocket\":" + array(proxy.wsMatchReplace.stream(), ProxyApi::rule)
                + ",\"requestItems\":" + array(Stream.of(ProxyRule.REQUEST_ITEMS), item -> item(item, false))
                + ",\"responseItems\":" + array(Stream.of(ProxyRule.RESPONSE_ITEMS), item -> item(item, true))
                + ",\"matchTypes\":" + array(Stream.of(MatchReplaceRule.TYPES), ProxyApi::type)
                + ",\"websocketTypes\":" + array(Stream.of(MatchReplaceRule.WS_TYPES), ProxyApi::type) + "}";
    }

    private static <T> String array(Stream<T> of, Function<T, String> json) { return of.map(json).collect(Collectors.joining(",", "[", "]")); }

    private static String listener(ProxyListener l) {
        return "{\"port\":" + l.port + ",\"address\":" + Json.quote(l.interfaceLabel()) + ",\"running\":" + l.running + "}";
    }

    private static String rule(ProxyRule r) {
        return "{\"enabled\":" + r.enabled + ",\"op\":" + Json.quote(r.booleanOp) + ",\"item\":" + Json.quote(r.matchItem)
                + ",\"relationship\":" + Json.quote(r.relationship) + ",\"condition\":" + Json.quote(r.condition) + "}";
    }

    private static String rule(MatchReplaceRule r) {
        return "{\"enabled\":" + r.enabled + ",\"type\":" + Json.quote(r.type) + ",\"match\":" + Json.quote(r.match) + ",\"replace\":" + Json.quote(r.replace)
                + ",\"comment\":" + Json.quote(r.comment) + ",\"literal\":" + r.literal + "}";
    }

    private static String item(String item, boolean response) {
        return "{\"item\":" + Json.quote(item) + ",\"condition\":" + ProxyRule.takesCondition(item)
                + ",\"relationships\":" + array(Stream.of(ProxyRule.relationshipsFor(item, response)), Json::quote) + "}";
    }

    private static String type(String type) { return "{\"value\":" + Json.quote(type) + ",\"label\":" + Json.quote(MatchReplaceRule.shown(type)) + "}"; }

    /** Put the rules in the body in place of those of one kind. False when there is no such kind. */
    synchronized boolean setRules(String kind, String json) {
        List<JsonValue> given = Wire.list(Wire.object(json), "rules");
        if (given.size() > MOST_RULES) throw new IllegalArgumentException("There can be at most " + MOST_RULES + " rules.");
        switch (kind) {
            case "request" -> replace(proxy.requestRules, given.stream().map(r -> interceptRule(r, false)).toList(), ProxyApi::rule);
            case "response" -> replace(proxy.responseRules, given.stream().map(r -> interceptRule(r, true)).toList(), ProxyApi::rule);
            case "match" -> replace(proxy.matchReplace, given.stream().map(r -> matchRule(r, MatchReplaceRule.TYPES)).toList(), ProxyApi::rule);
            case "websocket" -> replace(proxy.wsMatchReplace, given.stream().map(r -> matchRule(r, MatchReplaceRule.WS_TYPES)).toList(), ProxyApi::rule);
            default -> { return false; }
        }
        changed.run();
        return true;
    }

    /** One place at a time: traffic is going through these rules, and at no moment may it find none. */
    private static <T> void replace(List<T> rules, List<T> with, Function<T, String> json) {
        for (int i = 0; i < with.size(); i++) {
            if (i >= rules.size()) rules.add(with.get(i));
            else if (!json.apply(rules.get(i)).equals(json.apply(with.get(i)))) rules.set(i, with.get(i));
        }
        while (rules.size() > with.size()) rules.remove(rules.size() - 1);
    }

    private static ProxyRule interceptRule(JsonValue in, boolean response) {
        if (!in.isObject()) throw Wire.unreadable();
        String op = Wire.text(in, "op"), item = Wire.text(in, "item"), relationship = Wire.text(in, "relationship"), condition = Wire.text(in, "condition");
        if (!op.equals("and") && !op.equals("or")
                || !List.of(response ? ProxyRule.RESPONSE_ITEMS : ProxyRule.REQUEST_ITEMS).contains(item)
                || !List.of(ProxyRule.relationshipsFor(item, response)).contains(relationship)) throw Wire.unreadable();
        if (ProxyRule.takesCondition(item) && !relationship.equals("is in target scope")) {
            if (condition.isBlank()) throw new IllegalArgumentException("Write what the " + item + " is compared with.");
            if (!item.equals("ip address")) checkPattern(condition);
        }
        return new ProxyRule(Wire.flag(in, "enabled"), op, item, relationship, condition);
    }

    private static MatchReplaceRule matchRule(JsonValue in, String[] types) {
        if (!in.isObject()) throw Wire.unreadable();
        MatchReplaceRule rule = new MatchReplaceRule(Wire.flag(in, "enabled"), Wire.text(in, "type"), Wire.text(in, "match"), Wire.text(in, "replace"), Wire.text(in, "comment"));
        rule.literal = Wire.flag(in, "literal");
        if (!List.of(types).contains(rule.type)) throw Wire.unreadable();
        // Only a header can be added without one to replace.
        if (rule.match.isBlank() && !rule.isHeaderRule()) throw new IllegalArgumentException("Write what to match.");
        if (rule.match.isBlank() && rule.replace.isBlank()) throw new IllegalArgumentException("Write what to match, or a header to add.");
        if (!rule.literal) checkPattern(rule.match);
        return rule;
    }

    private static void checkPattern(String regex) {
        try { Pattern.compile(regex); }
        catch (PatternSyntaxException e) { throw new IllegalArgumentException("\"" + regex + "\" is not a regular expression: " + e.getDescription() + "."); }
    }

    synchronized void addListener(int port, boolean everywhere) {
        if (port < 1 || port > 65535) throw new IllegalArgumentException("A port is from 1 to 65535.");
        if (find(port).isPresent()) throw new IllegalArgumentException("There is a listener on port " + port + " already.");
        ProxyListener l = new ProxyListener(port);
        l.bind = everywhere ? ProxyListener.Bind.ALL : ProxyListener.Bind.LOOPBACK;
        start(l);   // first: one that cannot start is not worth a row
        proxy.listeners().add(l);
        changed.run();
    }

    /** False when there is no listener on this port. */
    synchronized boolean changeListener(int port, String what) {
        Optional<ProxyListener> found = find(port);
        if (found.isEmpty()) return false;
        switch (what) {
            case "start" -> start(found.get());
            case "stop" -> proxy.stop(found.get());
            case "remove" -> { proxy.stop(found.get()); proxy.listeners().remove(found.get()); }
            default -> throw new IllegalArgumentException("A listener can be started, stopped or removed.");
        }
        changed.run();
        return true;
    }

    private Optional<ProxyListener> find(int port) { return proxy.listeners().stream().filter(l -> l.port == port).findFirst(); }

    private void start(ProxyListener l) {
        if (!proxy.start(l)) throw new IllegalArgumentException("Nothing can listen on " + l.interfaceLabel() + ". Another program may be using this port.");
    }

    /** The newest messages first. A message's id is its place in the project's list, from which none is taken out here. */
    String webSockets(String q) {
        String wanted = q == null ? "" : q.toLowerCase(Locale.ROOT);
        List<WebSocketMessage> all = messages.all();
        List<String> rows = new ArrayList<>();
        int matched = 0;
        for (int i = all.size() - 1; i >= 0; i--) {
            WebSocketMessage m = all.get(i);
            String url = m.url().isEmpty() ? m.host : m.url();
            if (!wanted.isEmpty() && !url.toLowerCase(Locale.ROOT).contains(wanted) && !m.text().toLowerCase(Locale.ROOT).contains(wanted)) continue;
            if (matched++ < MOST_ROWS)
                rows.add("{\"id\":" + i + ",\"connection\":" + m.connectionId + ",\"url\":" + Json.quote(url) + ",\"toServer\":" + (m.direction == WebSocketMessage.Direction.C2S)
                        + ",\"kind\":" + Json.quote(m.op.name().toLowerCase(Locale.ROOT)) + ",\"edited\":" + m.edited + ",\"length\":" + m.length() + ",\"time\":" + m.time
                        + ",\"preview\":" + Json.quote(m.preview()) + "}");
        }
        return "{\"total\":" + all.size() + ",\"matched\":" + matched + ",\"messages\":[" + String.join(",", rows) + "]}";
    }

    Optional<byte[]> webSocketMessage(int id) {
        if (id >= messages.size()) return Optional.empty();
        byte[] payload = messages.get(id).payload();
        return Optional.of(payload == null ? new byte[0] : payload);
    }
}
