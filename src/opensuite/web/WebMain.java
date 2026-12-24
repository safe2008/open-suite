package opensuite.web;

import opensuite.core.Debug;
import opensuite.core.Launch;
import opensuite.core.Migration;
import opensuite.core.NetworkConfig;
import opensuite.core.Os;
import opensuite.core.Settings;
import opensuite.proxy.ProxyServer;
import opensuite.ui.StateIO;
import opensuite.ui.WebLinks;

import java.io.File;
import java.io.IOException;
import java.net.BindException;
import java.nio.file.Path;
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
        if (java.util.List.of(args).contains("--help")) { System.out.print(usage); return; }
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
        WebSession session = new WebSession(Path.of(System.getProperty("user.home"), ".opensuite"), options.project(), options.proxyPort());
        WebServer server;
        try { server = new WebServer(session, options.port(),
                    next -> System.out.println("Signed in. For another browser, open: " + next)); }
        catch (BindException e) {
            session.close();
            throw new IOException("port " + options.port() + " is in use. Choose another with --port.", e);
        }
        Runtime.getRuntime().addShutdownHook(new Thread(() -> stop(session, server), "web-stop"));

        System.out.println("Project: " + (options.project() == null ? "temporary, gone when Open Suite stops" : options.project()));
        System.out.println(session.proxyPort() > 0 ? "Proxy:   127.0.0.1:" + session.proxyPort() : "Proxy:   could not start");
        String link = server.loginUrl();
        System.out.println("Web App: " + link);
        System.out.println("Press Ctrl+C to save and stop.");
        if (options.open()) openBrowser(link);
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

    private static void openBrowser(String link) {
        // Java's own way of opening a browser needs a display, which this process goes without.
        if (!Os.WINDOWS) { WebLinks.launch(link); return; }
        try { new ProcessBuilder("rundll32", "url.dll,FileProtocolHandler", link).start(); }
        catch (IOException e) { Debug.log("could not open a browser: " + e); }
    }
}
