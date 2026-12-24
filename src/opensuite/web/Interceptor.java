package opensuite.web;

import opensuite.core.HttpMessage;
import opensuite.core.Json;
import opensuite.core.Settings;
import opensuite.proxy.InterceptQueue;
import opensuite.proxy.InterceptQueue.Action;
import opensuite.proxy.InterceptQueue.Pending;
import opensuite.proxy.ProxyOption;
import opensuite.proxy.ProxyServer;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Holding messages for every browser tab at once. All tabs see the same queue, and the first to forward or drop a
 * message decides. Closing the tabs releases nothing: what is held waits until a tab comes back or holding is switched off.
 */
final class Interceptor {

    private final ProxyServer proxy;
    private final InterceptQueue queue;
    private final Settings settings;
    /** What the browser calls each held message. A number is never used twice, so a late click cannot hit another message. */
    private final Map<Pending, Long> ids = new HashMap<>();
    private long lastId;
    private volatile Runnable onChange = () -> { };

    Interceptor(ProxyServer proxy, Settings settings) {
        this.proxy = proxy;
        this.queue = proxy.interceptQueue();
        this.settings = settings;
        queue.setPresenter(held -> {
            // One that was on its way into the queue when holding was switched off would wait there unseen.
            if (!proxy.interceptingEnabled && !held.isEmpty()) queue.releaseAll();
            onChange.run();
        });
    }

    /** Told, on any thread, when the held messages or the switches change. */
    void onChange(Runnable r) { onChange = r; }

    /** Hold messages or stop; stopping forwards all that are held. */
    void hold(boolean on) {
        proxy.interceptingEnabled = on;
        if (!on) queue.releaseAll();
        onChange.run();
    }

    void holdRequests(boolean on) { set(ProxyOption.INTERCEPT_REQUESTS, on); }

    void holdResponses(boolean on) { set(ProxyOption.INTERCEPT_RESPONSES, on); }

    /** Kept in the desktop's Proxy settings, so a project holds the same messages in both. */
    private void set(ProxyOption option, boolean on) {
        option.apply(proxy, on);
        settings.setBool(option.key, on);
        onChange.run();
    }

    /** False when the message was already released. */
    boolean forward(long id, byte[] edited, boolean holdResponse) {
        Optional<Pending> found = find(id);
        if (found.isEmpty()) return false;
        Pending p = found.get();
        if (holdResponse && isHttpRequest(p)) {
            try { p.holdResponse(true); }
            catch (IllegalStateException e) { return false; }   // released by another tab a moment ago
        }
        return queue.release(p, Action.FORWARD, edited);
    }

    /** False when the message was already released. */
    boolean drop(long id) {
        return find(id).map(p -> queue.release(p, Action.DROP, null)).orElse(false);
    }

    void releaseAll(boolean forward) { queue.resolveAll(forward ? Action.FORWARD : Action.DROP); }

    Optional<byte[]> bytes(long id) { return find(id).map(p -> p.message.raw()); }

    String json() {
        StringBuilder held = new StringBuilder();
        numbered().forEach((p, id) -> held.append(held.isEmpty() ? "" : ",").append(row(id, p)));
        return "{\"enabled\":" + proxy.interceptingEnabled + ",\"requests\":" + proxy.interceptRequests + ",\"responses\":" + proxy.interceptResponses + ",\"held\":[" + held + "]}";
    }

    private static String row(long id, Pending p) {
        HttpMessage request = p.isRequest ? p.message : p.relatedRequest;
        return "{\"id\":" + id
                + ",\"kind\":\"" + (p.isRequest ? "request" : "response") + "\""
                + ",\"heldAt\":" + p.heldAt
                + ",\"method\":" + Json.quote(request == null ? "" : request.method())
                + ",\"host\":" + Json.quote(p.service.url())
                + ",\"path\":" + Json.quote(request == null ? "" : request.requestTarget())
                + ",\"status\":" + (p.isRequest ? 0 : p.message.statusCode())
                + ",\"length\":" + p.message.length() + "}";
    }

    private static boolean isHttpRequest(Pending p) { return p.isRequest && p.frame == null; }

    private Optional<Pending> find(long id) {
        for (Map.Entry<Pending, Long> e : numbered().entrySet()) if (e.getValue() == id) return Optional.of(e.getKey());
        return Optional.empty();
    }

    /** The messages held now with their numbers, oldest first. */
    private synchronized Map<Pending, Long> numbered() {
        List<Pending> held = queue.held();
        ids.keySet().retainAll(held);
        Map<Pending, Long> out = new java.util.LinkedHashMap<>();
        for (Pending p : held) out.put(p, ids.computeIfAbsent(p, x -> ++lastId));
        return out;
    }
}
