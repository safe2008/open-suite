package opensuite.web;

import opensuite.core.LogEntry;
import opensuite.core.MessageStore;

import java.util.List;

/**
 * Says that the history changed, and not how: a browser asks again for the rows it shows. However fast traffic
 * arrives, a waiting tab is told once for all of it.
 */
final class Changes implements MessageStore.Listener {

    private long stamp;

    @Override public void entryAdded(LogEntry e) { changed(); }
    @Override public void entryUpdated(LogEntry e) { changed(); }
    @Override public void entryRemoved(LogEntry e) { changed(); }
    @Override public void reloaded(List<LogEntry> all) { changed(); }

    private synchronized void changed() { stamp++; notifyAll(); }

    synchronized long stamp() { return stamp; }

    /** Wait until the stamp is no longer {@code seen}, or the time is up; gives the stamp as it is then. */
    synchronized long await(long seen, long millis) throws InterruptedException {
        long deadline = System.nanoTime() + millis * 1_000_000;
        while (stamp == seen) {
            long left = (deadline - System.nanoTime()) / 1_000_000;
            if (left <= 0) break;
            wait(left);
        }
        return stamp;
    }
}
