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
import opensuite.intruder.ResponseGrep;
import opensuite.intruder.ResultsWindow.Result;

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
        AttackEngine engine;
        volatile int total;
        volatile boolean over, stopped;

        Attack(AttackType type, HttpService service) {
            this.type = type;
            this.service = service;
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
        return Optional.of(matching.stream().limit(MOST_ROWS).map(AttacksApi::row)
                .collect(Collectors.joining(",", "{\"attack\":" + attack.json() + ",\"matched\":" + matching.size() + ",\"results\":[", "]}")));
    }

    private static String row(Result r) {
        return "{\"number\":" + r.number() + ",\"payload\":" + Json.quote(shown(r.payload())) + ",\"status\":" + r.status()
                + ",\"length\":" + r.length() + ",\"millis\":" + r.millis() + ",\"error\":" + Json.quote(r.error() == null ? "" : r.error()) + "}";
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

        ResourcePool pool = ResourcePool.defaultPool();
        boolean http2 = service.secure() && ctx.settings().getBool(NetworkConfig.HTTP2_DEFAULT, true) && NetworkConfig.speaksHttp2(service);
        // Only the headers: the rewrite gives every line it is handed the same ending, and a body's are its own.
        String text = String.join(String.valueOf(MARK), parts);
        int end = text.indexOf("\r\n\r\n"), body = end < 0 ? text.length() : end + 4;
        String marked = AttackEngine.withHost(text.substring(0, body), service) + text.substring(body);
        Attack attack = new Attack(type, service);
        attack.engine = new AttackEngine(ctx, service, marked, type, positions, sets, ResponseGrep.none(), pool.effectiveConcurrent(), false, 0,
                http2 ? HttpMode.HTTP_2 : HttpMode.HTTP_1, attack);
        attack.engine.setMark(MARK);
        attacks.put(attack.id, attack);
        attack.engine.start();
        return attack.id;
    }

    private static List<String> payloads(JsonValue set) {
        if (!set.isObject()) throw Wire.unreadable();
        if (Wire.text(set, "kind").equals("numbers")) {
            NumberRange range = new NumberRange(number(set, "from"), number(set, "to"), number(set, "step"), false, Wire.flag(set, "hex"));
            if (range.step() == 0) throw new IllegalArgumentException("The step between two numbers cannot be 0.");
            return range.list();
        }
        List<JsonValue> items = Wire.list(set, "items");
        if (items.size() > MOST_PAYLOADS) throw new IllegalArgumentException("A payload set has at most " + MOST_PAYLOADS + " payloads.");
        return items.stream().map(i -> Bytes.str(i.asString().getBytes(java.nio.charset.StandardCharsets.UTF_8))).toList();
    }

    private static double number(JsonValue in, String name) {
        try {
            double n = Double.parseDouble(Wire.text(in, name).strip());
            if (Double.isFinite(n)) return n;
        } catch (NumberFormatException ignored) { }   // said below
        throw new IllegalArgumentException("Write \"" + name + "\" as a number.");
    }
}
