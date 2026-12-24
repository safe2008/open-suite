package opensuite.core;

import java.io.File;
import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.Map;

/**
 * Keeps a project file to one running Open Suite. A project is written in place as traffic is recorded, so two
 * processes recording into one file would write over each other.
 *
 * <p>The lock is taken on a small file of its own under {@code ~/.opensuite/locks}, named after the project's path,
 * and not on the project: a project is moved aside and written afresh when it is compacted, and on POSIX systems a
 * process loses its lock on a file as soon as it closes any handle to it, which reading a project's header does.
 * The system drops the lock when the process ends, however it ends. Lock files are left in place, since deleting one
 * another process is about to lock would let two of them in. It covers one account on one computer, not a shared folder.
 *
 * <p>Within one process a project may be held more than once; it is given up when the last holder closes.
 */
public final class ProjectLock implements AutoCloseable {

    /** The project is open in another running Open Suite. */
    public static final class InUseException extends IOException {
        private static final long serialVersionUID = 1L;
        InUseException(File project) {
            super(project.getName() + " is already open in another Open Suite. Close it there first.");
        }
    }

    /** The folder of the lock files, for a test to keep out of the user's own. */
    static final String DIR_PROPERTY = "opensuite.locks";
    /** Set for the process that takes over in a restart: it opens the project while the old one is still ending. */
    public static final String RESTART_PROPERTY = "opensuite.restarted";
    /** How long to wait for a project to be given up. Ending takes longest with the scan engine, which gets 8 seconds of it. */
    private static final long WAIT_MILLIS = 3000, RESTART_WAIT_MILLIS = 30_000;

    private static final class Held {
        final FileChannel channel;
        int holders = 1;
        Held(FileChannel channel) { this.channel = channel; }
    }

    private static final Map<Path, Held> HELD = new HashMap<>();

    private final Path key;
    private boolean closed;

    private ProjectLock(Path key) { this.key = key; }

    /** Take {@code project} for this process, waiting a moment for another to give it up. */
    public static ProjectLock acquire(File project) throws InUseException {
        // The long wait is for the first project only: whatever is opened later is not held by the process before.
        boolean restarted = System.clearProperty(RESTART_PROPERTY) != null;
        return acquire(project, restarted ? RESTART_WAIT_MILLIS : WAIT_MILLIS);
    }

    static ProjectLock acquire(File project, long waitMillis) throws InUseException {
        Path key = identity(project);
        long deadline = System.nanoTime() + waitMillis * 1_000_000;
        while (true) {
            synchronized (HELD) {
                Held held = HELD.get(key);
                if (held != null) { held.holders++; return new ProjectLock(key); }
                FileChannel channel = null;
                try {
                    channel = open(key);
                    FileLock lock = channel.tryLock();
                    if (lock != null) {
                        HELD.put(key, new Held(channel));
                        return new ProjectLock(key);
                    }
                    channel.close();
                } catch (IOException e) {
                    // A disk that cannot lock (some network homes) must not keep the user out of their own project.
                    Debug.error("could not lock the project " + project.getName() + "; opening it without a lock", e);
                    if (channel != null) try { channel.close(); } catch (IOException ignored) { }
                    return new ProjectLock(null);
                }
            }
            if (System.nanoTime() >= deadline) throw new InUseException(project);
            try { Thread.sleep(100); }
            catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new InUseException(project); }
        }
    }

    @Override public void close() {
        synchronized (HELD) {
            if (closed) return;
            closed = true;
            Held held = key == null ? null : HELD.get(key);
            if (held == null || --held.holders > 0) return;
            HELD.remove(key);
            try { held.channel.close(); } catch (IOException e) { Debug.error("could not give up a project's lock", e); }
        }
    }

    private static FileChannel open(Path project) throws IOException {
        String chosen = System.getProperty(DIR_PROPERTY, "");
        Path dir = chosen.isEmpty() ? Path.of(System.getProperty("user.home"), ".opensuite", "locks") : Path.of(chosen);
        PrivateFiles.ensureDirectory(dir);
        return FileChannel.open(dir.resolve(name(project)), StandardOpenOption.CREATE, StandardOpenOption.WRITE);
    }

    private static String name(Path project) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(project.toString().getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash) + ".lock";
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /** One path for a file however it was named; the file itself need not exist yet. */
    private static Path identity(File project) {
        Path path = project.toPath().toAbsolutePath().normalize();
        try {
            if (Files.exists(path)) return path.toRealPath();
            Path parent = path.getParent();
            if (parent != null && Files.exists(parent)) return parent.toRealPath().resolve(path.getFileName());
        } catch (IOException e) {
            Debug.log("could not resolve " + path + ": " + e);
        }
        return path;
    }
}
