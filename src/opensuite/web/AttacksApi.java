package opensuite.web;

import opensuite.core.Bytes;
import opensuite.core.HttpMessage;
import opensuite.core.HttpMode;
import opensuite.core.HttpService;
import opensuite.core.Json;
import opensuite.core.JsonValue;
import opensuite.core.NetworkConfig;
import opensuite.core.ResourcePool;
import opensuite.core.SuiteContext;
import opensuite.intruder.AttackEngine;
import opensuite.intruder.AttackResults;
import opensuite.intruder.AttackType;
import opensuite.intruder.NumberRange;
import opensuite.intruder.PayloadProcessor;
import opensuite.intruder.ResponseGrep;
import opensuite.intruder.ResultsWindow.Result;
import opensuite.intruder.lists.PredefinedLists;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentSkipListMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Collectors;

/** Intruder's attacks. They last as long as the session does: their traffic is in the project's history, and their results are not. */
final class AttacksApi {

    /** Stands for a position's mark in the engine's text, in which every other character is a byte. */
    private static final char MARK = '\uE000';
    private static final int MOST_POSITIONS = 100, MOST_PAYLOADS = 100_000, MOST_ROWS = 2000;
    /** Caps on what the resource pool and the settings may ask for, so a page cannot exhaust the machine. */
    private static final int MOST_CONCURRENT = 50, LONGEST_DELAY_MS = 60_000, MOST_RETRIES = 10, MOST_GREP = 100;

    private final SuiteContext ctx;
    private final Runnable changed;
    private final Map<Long, Attack> attacks = new ConcurrentSkipListMap<>();
    private final AtomicLong lastId = new AtomicLong();

    AttacksApi(SuiteContext ctx, Runnable changed) {
        this.ctx = ctx;
        this.changed = changed;
    }

    /** One attack and what came of it. */
    private final class Attack implements AttackResults {
        final long id = lastId.incrementAndGet();
        final AttackType type;
        final HttpService service;
        final Map<Integer, Result> results = new ConcurrentSkipListMap<>();
        /** The grep-match expressions, in the order of the flag column each one adds to a result. */
        final List<String> grepColumns;
        AttackEngine engine;
        volatile int total;
        volatile boolean over, stopped;

        Attack(AttackType type, HttpService service, List<String> grepColumns) {
            this.type = type;
            this.service = service;
            this.grepColumns = List.copyOf(grepColumns);
        }

        @Override public void setTotal(int n) { total = n; changed.run(); }
        @Override public void addResult(Result r) { results.put(r.number(), r); changed.run(); }
        @Override public void note(String how) { }
        @Override public void autoPaused(int number) { changed.run(); }
        @Override public void finished() { over = true; changed.run(); }

        String state() { return stopped ? "Stopped" : over ? "Finished" : engine.isPaused() ? "Paused" : "Running"; }

        String json() {
            return "{\"id\":" + id + ",\"type\":" + Json.quote(type.toString()) + ",\"target\":" + Json.quote(service.url())
                    + ",\"state\":" + Json.quote(state()) + ",\"total\":" + total + ",\"done\":" + results.size() + "}";
        }
    }

    String list() { return attacks.values().stream().map(Attack::json).collect(Collectors.joining(",", "{\"attacks\":[", "]}")); }

    /** The results in the order asked for, or empty when there is no such attack. */
    Optional<String> results(long id, Map<String, String> query) {
        Attack attack = attacks.get(id);
        if (attack == null) return Optional.empty();
        Comparator<Result> order = switch (query.getOrDefault("sort", "number")) {
            case "number" -> Comparator.comparingInt(Result::number);
            case "payload" -> Comparator.comparing(Result::payload);
            case "status" -> Comparator.comparingInt(Result::status);
            case "length" -> Comparator.comparingInt(Result::length);
            case "millis" -> Comparator.comparingLong(Result::millis);
            default -> throw new IllegalArgumentException("The results cannot be sorted by this.");
        };
        if ("1".equals(query.get("down"))) order = order.reversed();
        String wanted = query.getOrDefault("q", "").toLowerCase(Locale.ROOT);
        List<Result> matching = attack.results.values().stream()
                .filter(r -> wanted.isEmpty() || shown(r.payload()).toLowerCase(Locale.ROOT).contains(wanted) || String.valueOf(r.status()).equals(wanted))
                .sorted(order.thenComparingInt(Result::number)).toList();
        String grep = attack.grepColumns.stream().map(Json::quote).collect(Collectors.joining(",", "[", "]"));
        return Optional.of(matching.stream().limit(MOST_ROWS).map(r -> row(r, attack.grepColumns.size()))
                .collect(Collectors.joining(",", "{\"attack\":" + attack.json() + ",\"grep\":" + grep + ",\"matched\":" + matching.size() + ",\"results\":[", "]}")));
    }

    private static String row(Result r, int grepColumns) {
        // The grep-match flags are the leading booleans of the result's extra columns, one for each expression.
        StringBuilder flags = new StringBuilder("[");
        Object[] extra = r.extra();
        for (int i = 0; i < grepColumns; i++) {
            if (i > 0) flags.append(',');
            flags.append(extra != null && i < extra.length && extra[i] instanceof Boolean b && b);
        }
        flags.append(']');
        return "{\"number\":" + r.number() + ",\"payload\":" + Json.quote(shown(r.payload())) + ",\"status\":" + r.status()
                + ",\"length\":" + r.length() + ",\"millis\":" + r.millis() + ",\"error\":" + Json.quote(r.error() == null ? "" : r.error())
                + ",\"flags\":" + flags + "}";
    }

    /** The bundled payload lists the "Add from list" chooser offers, by group. */
    String predefined() {
        StringBuilder out = new StringBuilder("{\"groups\":[");
        List<PredefinedLists.Group> groups = PredefinedLists.standard().groups();
        for (int g = 0; g < groups.size(); g++) {
            PredefinedLists.Group group = groups.get(g);
            if (g > 0) out.append(',');
            out.append("{\"name\":").append(Json.quote(group.name())).append(",\"lists\":[");
            List<PredefinedLists.Entry> entries = group.entries();
            for (int e = 0; e < entries.size(); e++) {
                PredefinedLists.Entry entry = entries.get(e);
                if (e > 0) out.append(',');
                out.append("{\"name\":").append(Json.quote(entry.name()))
                        .append(",\"description\":").append(Json.quote(entry.description()))
                        .append(",\"items\":").append(entry.items().stream().map(Json::quote).collect(Collectors.joining(",", "[", "]")))
                        .append('}');
            }
            out.append("]}");
        }
        return out.append("]}").toString();
    }

    /** A payload is held a byte to a character; it is read as the text it was typed as. */
    private static String shown(String payload) {
        return payload == null ? "" : new String(Bytes.bytes(payload), java.nio.charset.StandardCharsets.UTF_8);
    }

    /** One side of an exchange; no bytes when there is none, and empty when there is no such result. */
    Optional<byte[]> message(long id, int number, boolean request) {
        return Optional.ofNullable(attacks.get(id)).map(a -> a.results.get(number)).map(r -> {
            HttpMessage m = request ? r.request() : r.response();
            return m == null ? new byte[0] : m.raw();
        });
    }

    /** False when there is no such attack. */
    boolean change(long id, String what) {
        Attack attack = attacks.get(id);
        if (attack == null) return false;
        switch (what) {
            case "pause", "resume" -> attack.engine.setPaused(what.equals("pause"));
            case "stop" -> stop(attack);
            case "remove" -> { stop(attack); attacks.remove(id); }
            default -> throw new IllegalArgumentException("An attack can be paused, resumed, stopped or removed.");
        }
        changed.run();
        return true;
    }

    private static void stop(Attack attack) {
        if (attack.over) return;
        attack.stopped = true;
        attack.engine.stop();
    }

    void close() { attacks.values().forEach(AttacksApi::stop); }

    /** Start the attack the page describes, and give its id. */
    long start(String json) {
        JsonValue in = Wire.object(json);
        HttpService service = Wire.address(Wire.text(in, "target"));
        AttackType type;
        try { type = AttackType.valueOf(Wire.text(in, "type")); }
        catch (IllegalArgumentException e) { throw new IllegalArgumentException("There is no such type of attack."); }

        // The parts of the request between the marks: every second one is a position.
        List<String> parts = Wire.list(in, "request").stream().map(p -> Bytes.str(Wire.data(p))).toList();
        if (parts.size() % 2 == 0) throw new IllegalArgumentException("A position has a mark at each end, and one of them is missing.");
        int positions = parts.size() / 2;
        if (positions == 0) throw new IllegalArgumentException("Mark at least one position for the payloads.");
        if (positions > MOST_POSITIONS) throw new IllegalArgumentException("An attack has at most " + MOST_POSITIONS + " positions.");

        List<List<String>> sets = new ArrayList<>();
        for (JsonValue set : Wire.list(in, "sets")) sets.add(payloads(set));
        int needed = type.setCount(positions);
        if (sets.size() < needed) throw new IllegalArgumentException("This attack takes " + needed + " payload sets.");
        for (int i = 0; i < needed; i++) if (sets.get(i).isEmpty()) throw new IllegalArgumentException("Payload set " + (i + 1) + " is empty.");
        sets = sets.subList(0, needed);
        long requests = type.requestCount(positions, sets.stream().mapToInt(List::size).toArray());
        if (requests > AttackEngine.MAX_REQUESTS || requests < 0)
            throw new IllegalArgumentException("An attack sends at most " + AttackEngine.MAX_REQUESTS + " requests, and this one has more.");

        // The resource pool: how many requests run at once, and the pause between them. Both are capped.
        JsonValue poolIn = in.get("pool");
        int concurrent = clamp(intOf(poolIn, "concurrent", 10), 1, MOST_CONCURRENT);
        long delay = clamp(intOf(poolIn, "delayMs", 0), 0, LONGEST_DELAY_MS);

        ResponseGrep grep = grep(in.get("grep"));
        AttackEngine.Options options = options(in.get("options"));
        boolean follow = !"never".equals(options.redirects);
        boolean http2 = service.secure() && ctx.settings().getBool(NetworkConfig.HTTP2_DEFAULT, true) && NetworkConfig.speaksHttp2(service);
        // Only the headers: the rewrite gives every line it is handed the same ending, and a body's are its own.
        String text = String.join(String.valueOf(MARK), parts);
        boolean updateHost = !in.isObject() || in.get("updateHost") == null || Wire.flag(in, "updateHost");
        int end = text.indexOf("\r\n\r\n"), body = end < 0 ? text.length() : end + 4;
        String marked = (updateHost ? AttackEngine.withHost(text.substring(0, body), service) : text.substring(0, body)) + text.substring(body);
        Attack attack = new Attack(type, service, matchExpressions(in.get("grep")));
        attack.engine = new AttackEngine(ctx, service, marked, type, positions, sets, grep, concurrent, follow, delay,
                http2 ? HttpMode.HTTP_2 : HttpMode.HTTP_1, attack, options);
        attack.engine.setMark(MARK);
        attacks.put(attack.id, attack);
        attack.engine.start();
        return attack.id;
    }

    /** The settings pane's error-handling, result and redirection options; missing ones keep their defaults. */
    private static AttackEngine.Options options(JsonValue in) {
        AttackEngine.Options o = new AttackEngine.Options();
        if (in == null || !in.isObject()) return o;
        o.baselineRequest = Wire.flag(in, "baseline");
        if (in.get("storeResponses") != null) o.storeResponses = Wire.flag(in, "storeResponses");
        o.retries = clamp(intOf(in, "retries", 0), 0, MOST_RETRIES);
        String redirects = Wire.text(in, "redirects");
        o.redirects = switch (redirects) {
            case "onsite", "inscope", "always" -> redirects;
            default -> "never";
        };
        return o;
    }

    /** The grep-match analysis: each expression becomes a flag column on every result. */
    private static ResponseGrep grep(JsonValue in) {
        List<String> items = matchExpressions(in);
        if (items.isEmpty()) return ResponseGrep.none();
        return new ResponseGrep(new ResponseGrep.Match(items, Wire.flag(in, "regex"), Wire.flag(in, "caseSensitive"),
                in.get("excludeHeaders") == null || Wire.flag(in, "excludeHeaders")), null, null);
    }

    private static List<String> matchExpressions(JsonValue in) {
        if (in == null || !in.isObject() || !Wire.flag(in, "enabled")) return List.of();
        List<String> items = new ArrayList<>();
        for (JsonValue v : Wire.list(in, "items")) if (v.isString() && !v.asString().isEmpty() && items.size() < MOST_GREP) items.add(v.asString());
        return items;
    }

    private static List<String> payloads(JsonValue set) {
        if (!set.isObject()) throw Wire.unreadable();
        List<String> raw;
        if (Wire.text(set, "kind").equals("numbers")) {
            NumberRange range = new NumberRange(number(set, "from"), number(set, "to"), number(set, "step"), false, Wire.flag(set, "hex"));
            if (range.step() == 0) throw new IllegalArgumentException("The step between two numbers cannot be 0.");
            raw = range.list();
        } else {
            List<JsonValue> items = Wire.list(set, "items");
            if (items.size() > MOST_PAYLOADS) throw new IllegalArgumentException("A payload set has at most " + MOST_PAYLOADS + " payloads.");
            raw = items.stream().map(i -> Bytes.str(i.asString().getBytes(java.nio.charset.StandardCharsets.UTF_8))).toList();
        }
        // URL-encode the given characters in each finished payload, so it travels safely in the request.
        String encode = Wire.text(set, "encode");
        if (encode.isEmpty()) return raw;
        return raw.stream().map(p -> PayloadProcessor.urlEncode(p, encode)).toList();
    }

    private static int clamp(int value, int low, int high) { return Math.max(low, Math.min(high, value)); }

    /** A whole-number field, or its default when it is missing or is neither a number nor a number written as text. */
    private static int intOf(JsonValue in, String name, int fallback) {
        if (in == null || !in.isObject()) return fallback;
        JsonValue v = in.get(name);
        if (v == null || !(v.isNumber() || v.isString())) return fallback;
        if (v.isString() && !v.asString().strip().matches("-?\\d+")) return fallback;
        return v.asInt();
    }

    private static double number(JsonValue in, String name) {
        try {
            double n = Double.parseDouble(Wire.text(in, name).strip());
            if (Double.isFinite(n)) return n;
        } catch (NumberFormatException ignored) { }   // said below
        throw new IllegalArgumentException("Write \"" + name + "\" as a number.");
    }
}
