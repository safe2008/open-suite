package opensuite.target;

import opensuite.core.HttpService;
import opensuite.core.LogEntry;
import opensuite.core.SuiteContext;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * The site map of a session without a window. It has to be made before the project is opened, which is when the history
 * that was saved is handed over.
 */
public final class LiveSiteMap implements SuiteContext.SiteMapListener, AutoCloseable {

    /** A line of the tree as it is drawn. The id stays the same for as long as the node is there. */
    public record Row(long id, int depth, String label, boolean host, boolean inScope, boolean requested,
                      boolean hasChildren, boolean open) {}

    /** An address in the map, and whether it was requested or only seen as a link. */
    public record Item(LogEntry entry, boolean requested) {}

    /** What a node stands for: a host, or a path on it. */
    public record Place(HttpService service, String path, boolean host) {}

    private final SuiteContext ctx;
    private final SiteMap map = new SiteMap();
    /** Links are looked for here and not on the proxy's threads, which have a browser waiting. */
    private final ExecutorService worker = Executors.newSingleThreadExecutor(Thread.ofPlatform().daemon().name("site-map").factory());
    private volatile Runnable onChange = () -> { };

    // Guarded by the map, like everything read from it.
    private final Map<SiteMap.Node, Long> ids = new IdentityHashMap<>();
    private final Map<Long, SiteMap.Node> nodes = new HashMap<>();
    private long lastId;

    public LiveSiteMap(SuiteContext ctx) {
        this.ctx = ctx;
        ctx.addSiteMapListener(this);
    }

    /** Told, on any thread, when the map changed. */
    public void onChange(Runnable r) { onChange = r; }

    @Override public void siteMapChanged(LogEntry e) { later(() -> { map.add(e); LinkedItems.addFrom(e, map, true); }); }

    @Override public void siteMapSeen(LogEntry e) { later(() -> map.addLinked(e)); }

    @Override public void siteMapReloaded(List<LogEntry> all) {
        later(() -> {
            synchronized (map) {
                map.clear();
                ids.clear();
                nodes.clear();
            }
            for (LogEntry e : all) map.add(e);
            for (LogEntry e : all) LinkedItems.addFrom(e, map, false);
        });
    }

    private void later(Runnable change) {
        if (!worker.isShutdown()) worker.execute(() -> { change.run(); onChange.run(); });
    }

    @Override public void close() {
        ctx.removeSiteMapListener(this);
        worker.shutdownNow();
    }

    /** The hosts, and what is under each node in {@code open}, down to {@code most} lines. */
    public List<Row> rows(Set<Long> open, boolean inScopeOnly, int most) {
        synchronized (map) {
            List<Row> out = new ArrayList<>();
            add(map.root(), 0, open, inScopeOnly, most, out);
            return out;
        }
    }

    private void add(SiteMap.Node parent, int depth, Set<Long> open, boolean inScopeOnly, int most, List<Row> out) {
        for (SiteMap.Node n : parent.children.values()) {
            if (out.size() >= most) return;
            boolean inScope = n.entries().stream().anyMatch(ctx.scope()::isInScope);
            if (inScopeOnly && !inScope) continue;
            long id = idOf(n);
            boolean shown = open.contains(id) && !n.children.isEmpty();
            boolean requested = n.entries().stream().anyMatch(e -> !map.isLinked(e));
            out.add(new Row(id, depth, n.label, n.isHost, inScope, requested, !n.children.isEmpty(), shown));
            if (shown) add(n, depth + 1, open, inScopeOnly, most, out);
        }
    }

    private long idOf(SiteMap.Node n) { return ids.computeIfAbsent(n, k -> { nodes.put(++lastId, k); return lastId; }); }

    /**
     * The nodes to open, at most {@code most}, for all of a branch to be seen, or only as far as something was requested.
     * Empty when the node is gone.
     */
    public Optional<List<Long>> branch(long id, boolean requestedOnly, int most) {
        synchronized (map) {
            SiteMap.Node node = nodes.get(id);
            if (node == null) return Optional.empty();
            List<Long> open = new ArrayList<>();
            branch(node, requestedOnly, open);
            // A folder comes after what is in it; the other way round, a cut leaves out the deepest.
            return Optional.of(open.reversed().stream().limit(most).toList());
        }
    }

    /** Whether the node or anything under it was requested. */
    private boolean branch(SiteMap.Node n, boolean requestedOnly, List<Long> open) {
        boolean under = false;
        for (SiteMap.Node c : n.children.values()) under |= branch(c, requestedOnly, open);
        if (!n.children.isEmpty() && (under || !requestedOnly)) open.add(idOf(n));
        return under || n.entry != null && !map.isLinked(n.entry);
    }

    /** Take a node and all under it out of the map, for good. The history keeps its record. False when it is gone. */
    public boolean delete(long id) {
        Set<String> gone = new HashSet<>();
        synchronized (map) {
            SiteMap.Node node = nodes.get(id);
            if (node == null) return false;
            for (LogEntry e : node.entries()) gone.add(address(e));
            map.remove(node);
            forget(node);
        }
        // The map has the newest exchange of each address; an older one would bring it back when the project is opened again.
        for (LogEntry e : ctx.store().all()) {
            if (e.offSiteMap() || e.service() == null || !e.hasRequest() || !gone.contains(address(e))) continue;
            e.setOffSiteMap(true);
            ctx.store().updated(e);
        }
        onChange.run();
        return true;
    }

    private static String address(LogEntry e) { return e.service().url() + " " + SiteMap.key(e); }

    private void forget(SiteMap.Node n) {
        Long id = ids.remove(n);
        if (id != null) nodes.remove(id);
        n.children.values().forEach(this::forget);
    }

    /** The addresses at or below a node; empty when it is gone. */
    public Optional<List<Item>> items(long id) {
        synchronized (map) {
            return Optional.ofNullable(nodes.get(id))
                    .map(n -> n.entries().stream().map(e -> new Item(e, !map.isLinked(e))).toList());
        }
    }

    public Optional<Place> place(long id) {
        synchronized (map) {
            return Optional.ofNullable(nodes.get(id)).map(n -> new Place(n.service, n.isHost ? "/" : n.path, n.isHost));
        }
    }
}
