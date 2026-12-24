package opensuite.web;

import opensuite.core.HttpService;
import opensuite.core.JsonValue;

import java.util.Base64;
import java.util.List;
import java.util.Locale;

/** Reads what the pages send. What does not make sense is an IllegalArgumentException, whose message the user sees. */
final class Wire {

    private Wire() {}

    static IllegalArgumentException unreadable() { return new IllegalArgumentException("This could not be read."); }

    static JsonValue object(String json) {
        JsonValue v;
        try { v = JsonValue.parse(json); }
        catch (RuntimeException e) { throw unreadable(); }
        if (!v.isObject()) throw unreadable();
        return v;
    }

    /** Empty when it is missing or is no text. */
    static String text(JsonValue in, String name) {
        JsonValue v = in.get(name);
        return v == null || !v.isString() ? "" : v.asString();
    }

    static boolean flag(JsonValue in, String name) {
        JsonValue v = in.get(name);
        return v != null && v.isBoolean() && v.asBoolean();
    }

    static List<JsonValue> list(JsonValue in, String name) {
        JsonValue v = in.get(name);
        return v == null || !v.isArray() ? List.of() : v.asArray();
    }

    static byte[] data(JsonValue base64) {
        if (!base64.isString()) throw unreadable();
        try { return Base64.getDecoder().decode(base64.asString()); }
        catch (IllegalArgumentException e) { throw unreadable(); }
    }

    /** The site an http or https address is at. */
    static HttpService address(String given) {
        String url = given == null ? "" : given.trim(), lower = url.toLowerCase(Locale.ROOT);
        HttpService service = lower.startsWith("http://") || lower.startsWith("https://") ? HttpService.parse(url) : null;
        if (service == null || service.host().isBlank() || url.chars().anyMatch(c -> c <= ' '))
            throw new IllegalArgumentException("\"" + url + "\" is not an address. Use the form https://host/path.");
        return service;
    }
}
