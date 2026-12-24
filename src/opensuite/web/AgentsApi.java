package opensuite.web;

import opensuite.core.Json;
import opensuite.mcp.Agents;
import opensuite.mcp.Agents.Agent;
import opensuite.mcp.McpServer;
import opensuite.mcp.McpService;

import java.util.Comparator;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentSkipListMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Collectors;

/** The agents that may use Open Suite, and what they ask to be allowed. A page answers; with no answer in time it is refused. */
final class AgentsApi {

    private static final int MOST_CALLS_SHOWN = 100, MOST_ASKED = 20;

    /** Something an agent wants to do that changes something, held until it is answered. */
    private record Asked(String agent, String tool, String detail, CompletableFuture<Boolean> answer) { }

    private final McpService service;
    private final Agents agents;
    private final Runnable changed;
    private final long patienceMillis;
    private final Map<Long, Asked> asked = new ConcurrentSkipListMap<>();
    private final AtomicLong lastAsked = new AtomicLong();
    private volatile boolean closed;

    AgentsApi(McpService service, long patienceMillis, Runnable changed) {
        this.service = service;
        this.agents = service.agents();
        this.patienceMillis = patienceMillis;
        this.changed = changed;
        service.setAsker(this::ask);
        service.addListener(changed);
        agents.addListener(changed);
        agents.addCallListener(changed);
        service.sync();
    }

    boolean ask(String agent, String tool, String detail) {
        // One that asks faster than anyone can answer is refused, not queued up.
        if (closed || asked.size() >= MOST_ASKED) return false;
        long id = lastAsked.incrementAndGet();
        Asked question = new Asked(agent, tool, detail, new CompletableFuture<>());
        asked.put(id, question);
        changed.run();
        try { return question.answer().get(patienceMillis, TimeUnit.MILLISECONDS); }
        catch (InterruptedException e) { Thread.currentThread().interrupt(); return false; }
        catch (ExecutionException | TimeoutException e) { return false; }
        finally {
            // So that an answer after this is told it came too late.
            question.answer().complete(false);
            asked.remove(id);
            changed.run();
        }
    }

    /** False when it was answered already, or its time was up. */
    boolean answer(long id, boolean allow) {
        Asked question = asked.get(id);
        return question != null && question.answer().complete(allow);
    }

    String json() {
        String tools = McpServer.toolNames().stream().map(t -> "{\"name\":" + Json.quote(t) + ",\"asks\":" + !McpServer.readOnly(t) + ",\"about\":" + Json.quote(McpServer.description(t)) + "}")
                .collect(Collectors.joining(",", "[", "]"));
        String questions = asked.entrySet().stream().map(q -> "{\"id\":" + q.getKey() + ",\"agent\":" + Json.quote(q.getValue().agent()) + ",\"tool\":" + Json.quote(q.getValue().tool())
                + ",\"sends\":" + McpServer.sends(q.getValue().tool()) + ",\"about\":" + Json.quote(McpServer.description(q.getValue().tool())) + ",\"detail\":" + Json.quote(q.getValue().detail()) + "}")
                .collect(Collectors.joining(",", "[", "]"));
        return "{\"endpoint\":" + Json.quote(service.endpoint()) + ",\"status\":" + Json.quote(service.status()) + ",\"allPaused\":" + agents.allPaused()
                + ",\"agents\":" + agents.all().stream().map(this::row).collect(Collectors.joining(",", "[", "]")) + ",\"tools\":" + tools + ",\"asked\":" + questions + "}";
    }

    private String row(Agent a) {
        return "{\"id\":" + a.id() + ",\"name\":" + Json.quote(a.name()) + ",\"paused\":" + a.paused() + ",\"refused\":" + agents.refused(a) + ",\"tools\":"
                + McpServer.toolNames().stream().filter(a::mayUse).map(Json::quote).collect(Collectors.joining(",", "[", "]")) + ",\"calls\":"
                + a.calls().stream().sorted(Comparator.comparingLong(Agents.Call::time).reversed()).limit(MOST_CALLS_SHOWN)
                        .map(c -> "{\"time\":" + c.time() + ",\"tool\":" + Json.quote(c.tool()) + ",\"outcome\":" + Json.quote(c.outcome()) + "}").collect(Collectors.joining(",", "[", "]")) + "}";
    }

    /** Make an agent. Its token is in the answer, and nowhere after. */
    synchronized String add(String name) {
        String token = agents.add(name);
        return connection(agents.all().getLast(), token);
    }

    private String connection(Agent a, String token) {
        return "{\"id\":" + a.id() + ",\"token\":" + Json.quote(token) + ",\"endpoint\":" + Json.quote(service.endpoint()) + "}";
    }

    void pauseAll(boolean paused) { agents.setAllPaused(paused); }

    /** What is to be said to the page, or null when there is no such agent. */
    synchronized String change(int id, String what, Map<String, String> query) {
        Agent a = agents.all().stream().filter(o -> o.id() == id).findFirst().orElse(null);
        if (a == null) return null;
        switch (what) {
            case "pause", "resume" -> agents.setPaused(a, what.equals("pause"));
            case "rename" -> agents.rename(a, query.getOrDefault("name", ""));
            case "remove" -> agents.remove(a);
            case "token" -> { return connection(a, agents.renewToken(a)); }
            case "tool" -> {
                String tool = query.getOrDefault("tool", "");
                if (!McpServer.toolNames().contains(tool)) throw new IllegalArgumentException("There is no such tool.");
                agents.setTool(a, tool, "1".equals(query.get("allowed")));
            }
            default -> throw new IllegalArgumentException("Agents cannot be asked to " + what + ".");
        }
        return "{}";
    }

    void close() {
        closed = true;
        for (Asked question : asked.values()) question.answer().complete(false);
        service.close();
    }
}
