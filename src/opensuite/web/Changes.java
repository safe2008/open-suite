package opensuite.web;

import opensuite.core.LogEntry;
import opensuite.core.MessageStore;

import java.util.List;

/**
 * Says that the history, the held messages or Repeater changed, and not how: a browser asks again for what it shows. However
 * fast traffic arrives, a waiting tab is told once for all of it.
 */
final class Changes implements MessageStore.Listener {

    /** How often each has changed. */
    record Stamps(long history, long intercept, long repeater) {}

    private Stamps stamps = new Stamps(0, 0, 0);

    @Override public void entryAdded(LogEntry e) { historyChanged(); }
    @Override public void entryUpdated(LogEntry e) { historyChanged(); }
    @Override public void entryRemoved(LogEntry e) { historyChanged(); }
    @Override public void reloaded(List<LogEntry> all) { historyChanged(); }

    private synchronized void historyChanged() {
        stamps = new Stamps(stamps.history() + 1, stamps.intercept(), stamps.repeater());
        notifyAll();
    }

    synchronized void interceptChanged() {
        stamps = new Stamps(stamps.history(), stamps.intercept() + 1, stamps.repeater());
        notifyAll();
    }

    synchronized void repeaterChanged() {
        stamps = new Stamps(stamps.history(), stamps.intercept(), stamps.repeater() + 1);
        notifyAll();
    }

    synchronized Stamps stamps() { return stamps; }

    /** Wait until something is no longer as {@code seen}, or the time is up; gives the stamps as they are then. */
    synchronized Stamps await(Stamps seen, long millis) throws InterruptedException {
        long deadline = System.nanoTime() + millis * 1_000_000;
        while (stamps.equals(seen)) {
            long left = (deadline - System.nanoTime()) / 1_000_000;
            if (left <= 0) break;
            wait(left);
        }
        return stamps;
    }
}
