package opensuite.core;

import opensuite.testkit.Expect;
import opensuite.testkit.Harness;
import opensuite.ui.StateIO;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;

/** A project is open in one running Open Suite at a time, and saving it keeps what this one has no tool for. */
public final class ProjectLockTest {

    /** Another Open Suite, as far as the lock goes: takes the project, says so, and holds it until its input ends. */
    public static void main(String[] args) throws Exception {
        try (ProjectLock lock = ProjectLock.acquire(new File(args[0]), 0)) {
            System.out.println("held");
            while (System.in.read() >= 0) { }
        }
    }

    private static Process holdElsewhere(File project) throws Exception {
        Process p = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-D" + ProjectLock.DIR_PROPERTY + "=" + System.getProperty(ProjectLock.DIR_PROPERTY),
                "-cp", System.getProperty("java.class.path"), ProjectLockTest.class.getName(), project.getPath())
                .redirectError(ProcessBuilder.Redirect.INHERIT).start();
        Expect.equal(p.inputReader().readLine(), "held", "the other process has the project");
        return p;
    }

    private interface Body { void run(File project) throws Exception; }

    private static void inFolder(Body body) {
        String before = System.getProperty(ProjectLock.DIR_PROPERTY);
        try {
            Path dir = Files.createTempDirectory("project-lock");
            System.setProperty(ProjectLock.DIR_PROPERTY, dir.resolve("locks").toString());
            body.run(dir.resolve("work.osuite").toFile());
        } catch (Exception e) {
            throw new RuntimeException(e);
        } finally {
            if (before == null) System.clearProperty(ProjectLock.DIR_PROPERTY);
            else System.setProperty(ProjectLock.DIR_PROPERTY, before);
        }
    }

    private static boolean refused(File project) {
        try (ProjectLock lock = ProjectLock.acquire(project, 0)) { return false; }
        catch (ProjectLock.InUseException e) { return true; }
    }

    public void run() {
        Harness.suite("one Open Suite per project");

        Harness.test("a project another process has open is refused until that process ends", () -> inFolder(project -> {
            Process other = holdElsewhere(project);
            try { Expect.isTrue(refused(project), "refused while the other has it"); }
            finally { other.destroyForcibly().waitFor(); }
            Expect.isFalse(refused(project), "free once the other is gone, though it was killed");
        }));

        Harness.test("after a restart the project is waited for, once", () -> inFolder(project -> {
            Process other = holdElsewhere(project);
            Thread.ofVirtual().start(() -> {
                try { Thread.sleep(4000); } catch (InterruptedException e) { return; }
                other.destroyForcibly();   // as long as the scan engine can take to stop, and longer than anyone else waits
            });
            System.setProperty(ProjectLock.RESTART_PROPERTY, "true");
            try (ProjectLock lock = ProjectLock.acquire(project)) {
                Expect.isTrue(System.getProperty(ProjectLock.RESTART_PROPERTY) == null, "the next project is not waited for that long");
            } finally { other.destroyForcibly().waitFor(); }
        }));

        Harness.test("opening a project another process has open leaves the file as it was", () -> inFolder(project -> {
            SuiteContext ctx = new SuiteContext();
            StateIO.bindNew(ctx, project, StateIO.SaveOptions.fromSettings(ctx));
            ctx.store().closeStore();
            ctx.wsStore().closeStore();
            ctx.holdProject(null);
            byte[] before = Files.readAllBytes(project.toPath());
            Process other = holdElsewhere(project);
            try {
                String said = "";
                try { StateIO.restore(new SuiteContext(), project); }
                catch (ProjectLock.InUseException e) { said = e.getMessage(); }
                Expect.isTrue(said.contains("already open"), "the refusal says why: " + said);
                Expect.isTrue(java.util.Arrays.equals(before, Files.readAllBytes(project.toPath())), "the file is untouched");
            } finally { other.destroyForcibly().waitFor(); }
        }));

        Harness.test("within one process a project is held until its last holder closes", () -> inFolder(project -> {
            ProjectLock first = ProjectLock.acquire(project, 0), second = ProjectLock.acquire(project, 0);
            first.close();
            first.close();
            Expect.isTrue(heldFrom(project), "still held by the second, though the first closed twice");
            second.close();
            Expect.isFalse(heldFrom(project), "free after the last");
        }));

        Harness.test("saving keeps the state of tools that are not registered", () -> inFolder(project -> {
            SuiteContext desktop = new SuiteContext();
            desktop.holdToolState("repeater", "three tabs");
            StateIO.bindNew(desktop, project, StateIO.SaveOptions.fromSettings(desktop));

            SuiteContext web = new SuiteContext();
            StateIO.restore(web, project);
            StateIO.save(web, project);

            SuiteContext again = new SuiteContext();
            StateIO.restore(again, project);
            Expect.equal(again.takeHeldToolState("repeater"), "three tabs", "the tool's state after a save without the tool");
        }));

        Harness.test("a project does not take over tool state left by the one before", () -> inFolder(project -> {
            SuiteContext empty = new SuiteContext();
            StateIO.bindNew(empty, project, StateIO.SaveOptions.fromSettings(empty));
            SuiteContext ctx = new SuiteContext();
            ctx.holdToolState("repeater", "the last project's tabs");
            StateIO.restore(ctx, project);
            Expect.isTrue(ctx.heldToolStates().isEmpty(), "nothing of the last project is held");
        }));
    }

    /** Whether another process would be refused. */
    private static boolean heldFrom(File project) throws Exception {
        Process p = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-D" + ProjectLock.DIR_PROPERTY + "=" + System.getProperty(ProjectLock.DIR_PROPERTY),
                "-cp", System.getProperty("java.class.path"), ProjectLockTest.class.getName(), project.getPath())
                .redirectError(ProcessBuilder.Redirect.DISCARD).start();
        p.outputWriter().close();
        return p.waitFor() != 0;
    }
}
