package opensuite.web;

import com.sun.net.httpserver.Headers;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.HexFormat;

/**
 * Who may use the Web App. It listens on this computer only, but every page the user visits can send requests to
 * this computer too, and so can its other accounts. So a request has to name this server as its host (a rebound DNS name
 * does not), must not come from another site's page, and must carry the key given for a link that works once.
 *
 * <p>The key is a header the pages set, and not a cookie: a browser sends the cookies of 127.0.0.1 to every port of it, so
 * a site under test on this computer would be handed the way in.
 */
final class Access {

    private static final SecureRandom RANDOM = new SecureRandom();

    static final String KEY_HEADER = "X-Open-Suite-Key";

    private final int port;
    private final String key = secret();
    private String loginToken = secret();

    Access(int port) {
        this.port = port;
    }

    /**
     * The link that signs a browser in. It works once; the next call after that gives a new one. The token is in the part
     * of the address that a browser keeps to itself: the page posts it.
     */
    synchronized String loginUrl() { return "http://127.0.0.1:" + port + "/#login=" + loginToken; }

    /** Use up the login token: the key when it was right, null when it was not. */
    synchronized String signIn(String token) {
        if (!same(token, loginToken)) return null;
        loginToken = secret();
        return key;
    }

    /** Whether the request names this server. */
    boolean namesThis(Headers headers) {
        String host = headers.getFirst("Host");
        return host != null && (host.equals("127.0.0.1:" + port) || host.equalsIgnoreCase("localhost:" + port));
    }

    /** Whether any page that sent a request naming this server is this server's own. */
    boolean fromHere(String method, Headers headers) {
        String origin = headers.getFirst("Origin");
        if (origin != null && !origin.equalsIgnoreCase("http://" + headers.getFirst("Host"))) return false;
        // Another port of this computer counts as the same site, but not as the same origin.
        String fetchSite = headers.getFirst("Sec-Fetch-Site");
        if (fetchSite != null && !fetchSite.equals("same-origin") && !fetchSite.equals("none")) return false;
        // A browser always names the origin of a request that changes something.
        return method.equals("GET") || origin != null;
    }

    boolean signedIn(Headers headers) { return same(headers.getFirst(KEY_HEADER), key); }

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
