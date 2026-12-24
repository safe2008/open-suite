package opensuite.web;

import opensuite.core.Debug;
import opensuite.core.Launch;
import opensuite.core.Migration;
import opensuite.core.NetworkConfig;
import opensuite.core.Os;
import opensuite.core.PrivateFiles;
import opensuite.core.Settings;
import opensuite.proxy.ProxyServer;
import opensuite.ui.StateIO;

import java.io.File;
import java.io.IOException;
import java.net.BindException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.prefs.BackingStoreException;
import java.util.prefs.Preferences;

/** Starts the Web App: Open Suite in the user's own browser, with no window of its own. */
public final class WebMain {

    static final int DEFAULT_PORT = 8090;
    private static final String USAGE = """
            Usage: ./run-web.sh [project.osuite] [options]

              project.osuite     the project to open, made if it is not there; without one the project is temporary
              --port N           the port of the Web App (%d)
              --proxy-port N     the port of the proxy (%d)
              --no-open          print the sign-in link and do not open a browser
              --debug            write a debug log
            """;

    record Options(File project, int port, int proxyPort, boolean open, boolean debug) {

        static Options parse(String[] args) {
            File project = null;
            int port = DEFAULT_PORT, proxyPort = ProxyServer.defaultPort();
            boolean open = true, debug = false;
            for (int i = 0; i < args.length; i++) {
                switch (args[i]) {
                    case "--port" -> port = port(args, ++i);
                    case "--proxy-port" -> proxyPort = port(args, ++i);
                    case "--no-open" -> open = false;
                    case "--debug" -> debug = true;
                    default -> {
                        if (args[i].startsWith("-")) throw new IllegalArgumentException("Unknown option " + args[i]);
                        if (!StateIO.isProjectName(args[i]))
                            throw new IllegalArgumentException("Not a project file: " + args[i] + " (its name has to end in " + StateIO.EXT + ")");
                        if (project != null) throw new IllegalArgumentException("Only one project can be opened.");
                        project = new File(args[i]).getAbsoluteFile();
                    }
                }
            }
            if (port == proxyPort) throw new IllegalArgumentException("The Web App and the proxy need different ports.");
            return new Options(project, port, proxyPort, open, debug);
        }

        private static int port(String[] args, int i) {
            try {
                int p = Integer.parseInt(args[i]);
                if (p >= 1 && p <= 65535) return p;
            } catch (NumberFormatException | ArrayIndexOutOfBoundsException e) { /* said below */ }
            throw new IllegalArgumentException(args[i - 1] + " needs a port from 1 to 65535.");
        }
    }

    private WebMain() {}

    public static void main(String[] args) {
        System.setProperty("java.awt.headless", "true");
        String usage = USAGE.formatted(DEFAULT_PORT, ProxyServer.defaultPort());
        if (List.of(args).contains("--help")) { System.out.print(usage); return; }
        Options options;
        try { options = Options.parse(args); }
        catch (IllegalArgumentException e) {
            System.err.println(e.getMessage() + "\n\n" + usage);
            System.exit(2);
            return;
        }
        Migration.run();
        Debug.installUncaughtHandler();
        Debug.keepErrorsOnDisk();
        if (options.debug()) Debug.enable();
        Launch.applyTempDir(new Settings());
        NetworkConfig.applyStartup(new Settings());
        java.net.Authenticator.setDefault(NetworkConfig.socksAuthenticator());
        try { start(options); }
        catch (Exception e) {
            Debug.error("the Web App could not start", e);
            System.err.println("Open Suite could not start: " + e.getMessage());
            System.exit(1);
        }
    }

    private static void start(Options options) throws Exception {
        Path home = Path.of(System.getProperty("user.home"), ".opensuite"), opener = home.resolve("open-web-app-" + ProcessHandle.current().pid() + ".html");
        WebSession session = new WebSession(home, options.project(), options.proxyPort());
        session.startLiveTasks();
        WebServer server;
        try { server = new WebServer(session, options.port(),
                    next -> {
                        forget(opener);
                        System.out.println("Signed in. For another browser, open: " + next);
                    }); }
        catch (BindException e) {
            session.close();
            throw new IOException("port " + options.port() + " is in use. Choose another with --port.", e);
        }
        Runtime.getRuntime().addShutdownHook(new Thread(() -> { forget(opener); stop(session, server); }, "web-stop"));

        System.out.println("Project: " + (options.project() == null ? "temporary, gone when Open Suite stops" : options.project()));
        System.out.println(session.proxyPort() > 0 ? "Proxy:   127.0.0.1:" + session.proxyPort() : "Proxy:   could not start");
        String link = server.loginUrl();
        System.out.println("Web App: " + link);
        System.out.println("Press Ctrl+C to save and stop.");
        if (options.open()) openBrowser(opener, link);
        Thread.currentThread().join();
    }

    private static void stop(WebSession session, WebServer server) {
        server.close();
        try { session.close(); }
        catch (IOException | RuntimeException e) {
            Debug.error("could not save the project", e);
            System.err.println("The project could not be saved: " + e.getMessage());
        }
        try { Preferences.userRoot().flush(); }
        catch (BackingStoreException e) { Debug.error("could not write the settings", e); }
    }

    /**
     * Open the link by way of a file only this account can read. Every account can see the command line of a program, so
     * the link itself must not be on one: whoever used it first would be signed in.
     */
    private static void openBrowser(Path opener, String link) {
        try {
            PrivateFiles.writeBytes(opener, ("<!doctype html><meta charset=\"utf-8\"><title>Open Suite</title>"
                    + "<meta http-equiv=\"refresh\" content=\"0; url=" + link + "\">").getBytes(StandardCharsets.UTF_8));
            String file = opener.toUri().toString();
            new ProcessBuilder(Os.WINDOWS ? List.of("rundll32", "url.dll,FileProtocolHandler", file)
                    : List.of(Os.MAC ? "open" : "xdg-open", file)).start();
        } catch (IOException e) {
            Debug.log("could not open a browser: " + e);
        }
    }

    /** Its link has been used, or is of no more use. */
    private static void forget(Path opener) {
        try { Files.deleteIfExists(opener); }
        catch (IOException e) { Debug.log("could not remove " + opener + ": " + e); }
    }
}
