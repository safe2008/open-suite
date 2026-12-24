package opensuite.web;

import opensuite.core.Json;
import opensuite.oast.Collaborator;
import opensuite.oast.Interaction;

import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/** The Collaborator: addresses that report who looks them up. The scanner's own checks use the same session. */
final class CollaboratorApi {

    private static final int MOST_ROWS = 1000;

    private final Collaborator collaborator;
    private final Runnable changed;
    private final Map<Interaction, Long> ids = new IdentityHashMap<>();
    private long lastId;

    CollaboratorApi(Collaborator collaborator, Runnable changed) {
        this.collaborator = collaborator;
        this.changed = changed;
        collaborator.addListener(new Collaborator.Listener() {
            @Override public void interactionsAdded(List<Interaction> added) { changed.run(); }
            @Override public void statusChanged(String status) { changed.run(); }
        });
    }

    /** Newest first. */
    synchronized String json() {
        List<Interaction> all = numbered();
        return "{\"running\":" + collaborator.isRunning() + ",\"status\":" + Json.quote(collaborator.status()) + ",\"server\":" + Json.quote(collaborator.serverInUse())
                + ",\"total\":" + all.size() + ",\"interactions\":"
                + all.reversed().stream().limit(MOST_ROWS).map(i -> row(ids.get(i), i)).collect(Collectors.joining(",", "[", "]")) + "}";
    }

    private List<Interaction> numbered() {
        List<Interaction> all = collaborator.interactions();
        for (Interaction i : all) ids.computeIfAbsent(i, k -> ++lastId);
        if (ids.size() > all.size()) {
            Set<Long> kept = new HashSet<>();
            for (Interaction i : all) kept.add(ids.get(i));
            ids.values().retainAll(kept);
        }
        return all;
    }

    private static String row(long id, Interaction i) {
        return "{\"id\":" + id + ",\"time\":" + i.receivedAt() + ",\"protocol\":" + text(i.protocol()) + ",\"queryType\":" + text(i.queryType())
                + ",\"payload\":" + text(i.fullId()) + ",\"address\":" + text(i.remoteAddress()) + "}";
    }

    private static String text(String s) { return Json.quote(s == null ? "" : s); }

    /** One side of an interaction, or empty when it is gone. */
    synchronized Optional<byte[]> raw(long id, boolean request) {
        return numbered().stream().filter(i -> ids.get(i) == id).findFirst().map(i -> {
            String raw = request ? i.rawRequest() : i.rawResponse();
            return raw == null ? new byte[0] : raw.getBytes(StandardCharsets.UTF_8);
        });
    }

    /** Do what the page asks; what a new address is, or an empty text. Nothing when there is no such thing to do. */
    Optional<String> act(String what) {
        String payload = "";
        switch (what) {
            // Not under this object's lock: it waits for the server, and the page is told how that goes.
            case "start" -> {
                String problem = collaborator.start();
                if (problem != null) throw new IllegalArgumentException(problem);
            }
            case "stop" -> collaborator.stop();
            case "poll" -> collaborator.pollNow();
            case "clear" -> collaborator.clear();
            case "address" -> {
                payload = collaborator.payloadHost();
                if (payload == null) throw new IllegalArgumentException("Start the Collaborator first.");
            }
            default -> { return Optional.empty(); }
        }
        changed.run();
        return Optional.of("{\"address\":" + Json.quote(payload) + "}");
    }
}
