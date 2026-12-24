package opensuite.web;

import opensuite.core.Issue;
import opensuite.core.LogEntry;
import opensuite.core.MessageStore;
import opensuite.core.SuiteContext;

import java.util.EnumMap;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Says which parts of the session changed, and not how: a browser asks again for what it shows. However fast traffic
 * arrives, a waiting tab is told once for all of it.
 */
final class Changes implements MessageStore.Listener, SuiteContext.IssueListener {

    enum Topic {
        HISTORY, INTERCEPT, REPEATER, EVENTLOG, ISSUES, SITEMAP, SCOPE, ORGANIZER, TASKS, ATTACKS, PROXY, WEBSOCKETS, COLLABORATOR, SETTINGS, AGENTS;

        /** What the pages know it as. */
        String event() { return name().toLowerCase(Locale.ROOT); }
    }

    /** How often each has changed. */
    private final Map<Topic, Long> counts = new EnumMap<>(Topic.class);

    Changes() { for (Topic t : Topic.values()) counts.put(t, 0L); }

    @Override public void entryAdded(LogEntry e) { changed(Topic.HISTORY); }
    @Override public void entryUpdated(LogEntry e) { changed(Topic.HISTORY); }
    @Override public void entryRemoved(LogEntry e) { changed(Topic.HISTORY); }
    @Override public void reloaded(List<LogEntry> all) { changed(Topic.HISTORY); }

    @Override public void issueAdded(Issue i) { changed(Topic.ISSUES); }
    @Override public void issueUpdated(Issue i) { changed(Topic.ISSUES); }
    @Override public void issuesReloaded() { changed(Topic.ISSUES); }

    synchronized void changed(Topic topic) {
        counts.merge(topic, 1L, Long::sum);
        notifyAll();
    }

    synchronized Map<Topic, Long> counts() { return new EnumMap<>(counts); }

    /** The topics that are no longer as they were in {@code seen}. */
    static Set<Topic> between(Map<Topic, Long> seen, Map<Topic, Long> now) {
        Set<Topic> out = EnumSet.noneOf(Topic.class);
        for (Topic t : Topic.values()) if (!now.get(t).equals(seen.get(t))) out.add(t);
        return out;
    }

    /** Wait until something is no longer as {@code seen}, or the time is up; gives the counts as they are then. */
    synchronized Map<Topic, Long> await(Map<Topic, Long> seen, long millis) throws InterruptedException {
        long deadline = System.nanoTime() + millis * 1_000_000;
        while (counts.equals(seen)) {
            long left = (deadline - System.nanoTime()) / 1_000_000;
            if (left <= 0) break;
            wait(left);
        }
        return counts();
    }
}
