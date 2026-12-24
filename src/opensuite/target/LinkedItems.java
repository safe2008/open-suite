package opensuite.target;

import opensuite.core.HttpMessage;
import opensuite.core.HttpService;
import opensuite.core.LogEntry;

import java.nio.charset.StandardCharsets;
import java.util.Locale;

/**
 * The live passive crawl: adds the links in an HTML response to the site map as items that have not been requested.
 * Nothing is sent.
 */
final class LinkedItems {

    private LinkedItems() {}

    /** @param report whether {@link PassiveCrawl} counts and logs it; not when a restored history is replayed */
    static void addFrom(LogEntry e, SiteMap map, boolean report) {
        if (!PassiveCrawl.enabled() || e.service() == null) return;
        try {
            HttpMessage resp = e.response();
            if (resp == null) return;
            if (report) PassiveCrawl.responseProcessed(e);
            String mime = e.mimeType();
            if (mime == null || !mime.toLowerCase(Locale.ROOT).contains("html")) return;
            byte[] body = resp.body();
            if (body == null || body.length == 0 || body.length > LinkFinder.MAX_CHARS) return;
            for (String link : LinkFinder.links(e.url(), new String(body, StandardCharsets.ISO_8859_1))) {
                String path = LinkFinder.pathOn(e.service().url(), link);
                if (path == null) elsewhere(link, map);
                // The links of an item deleted from the map would bring its site back when the project is opened again.
                else if (!e.offSiteMap() && map.addLinked(item(e.service(), path)) && report)
                    PassiveCrawl.linkAdded(link, e.url(), e.service().host(), path);
            }
        } catch (RuntimeException ignored) {
            // A response that will not parse adds no links; the exchange itself is already in the map.
        }
    }

    /**
     * A link to another site. It is not followed, but it is listed under its own host, as seen and not requested: what an
     * application points at or depends on is part of the map.
     */
    private static void elsewhere(String link, SiteMap map) {
        HttpService other = HttpService.parse(link);
        if (other == null) return;
        String path = LinkFinder.pathOn(other.url(), link);
        if (path == null) path = "/";
        int hash = path.indexOf('#');
        if (hash >= 0) path = path.substring(0, hash);
        map.addLinked(item(other, path.isEmpty() ? "/" : path));
    }

    private static LogEntry item(HttpService service, String path) {
        String host = service.host() + (service.defaultPort() ? "" : ":" + service.port());
        return new LogEntry("link", service, new HttpMessage(
                ("GET " + path + " HTTP/1.1\r\nHost: " + host + "\r\n\r\n").getBytes(StandardCharsets.ISO_8859_1)));
    }
}
