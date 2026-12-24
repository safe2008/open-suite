package opensuite.web;

import com.sun.net.httpserver.Headers;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.HexFormat;

/**
 * Who may use the Web App. It listens on this computer only, but every page the user visits can send requests to
 * this computer too, and so can its other accounts. So a request has to name this server as its host (a rebound DNS name
 * does not), must not come from another site's page, and must carry the cookie given for a link that works once.
 */
final class Access {

    private static final SecureRandom RANDOM = new SecureRandom();

    private final int port;
    private final String cookieName;
    private final String session = secret();
    private String loginToken = secret();

    Access(int port) {
        this.port = port;
        // Cookies are shared by every port of a host, so two Web Apps running at once need names of their own.
        this.cookieName = "opensuite_" + port;
    }

    /** The link that signs a browser in. It works once; the next call after that gives a new one. */
    synchronized String loginUrl() { return "http://127.0.0.1:" + port + "/login?token=" + loginToken; }

    /** Use up the login token: the Set-Cookie value when it was right, null when it was not. */
    synchronized String signIn(String token) {
        if (!same(token, loginToken)) return null;
        loginToken = secret();
        return cookieName + "=" + session + "; Path=/; HttpOnly; SameSite=Strict";
    }

    /** Whether the request names this server, and any page that sent it is this server's own. */
    boolean fromHere(String method, Headers headers) {
        String host = headers.getFirst("Host");
        if (host == null || !(host.equals("127.0.0.1:" + port) || host.equalsIgnoreCase("localhost:" + port))) return false;
        String origin = headers.getFirst("Origin");
        if (origin != null && !origin.equalsIgnoreCase("http://" + host)) return false;
        // Another port of this computer counts as the same site for cookies, but not as the same origin.
        String fetchSite = headers.getFirst("Sec-Fetch-Site");
        if (fetchSite != null && !fetchSite.equals("same-origin") && !fetchSite.equals("none")) return false;
        // A browser always names the origin of a request that changes something.
        return method.equals("GET") || origin != null;
    }

    boolean signedIn(Headers headers) {
        for (String line : headers.getOrDefault("Cookie", java.util.List.of())) {
            for (String part : line.split(";")) {
                String cookie = part.trim();
                if (cookie.startsWith(cookieName + "=") && same(cookie.substring(cookieName.length() + 1), session)) return true;
            }
        }
        return false;
    }

    private static boolean same(String given, String expected) {
        return given != null && MessageDigest.isEqual(
                given.getBytes(StandardCharsets.UTF_8), expected.getBytes(StandardCharsets.UTF_8));
    }

    private static String secret() {
        byte[] b = new byte[32];
        RANDOM.nextBytes(b);
        return HexFormat.of().formatHex(b);
    }
}
