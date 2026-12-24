package opensuite.web;

import opensuite.comparer.Diff;
import opensuite.core.Bytes;
import opensuite.core.Json;
import opensuite.core.JsonValue;
import opensuite.decoder.Transforms;

import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.stream.Collectors;

/** The Decoder and the Comparer. Both are asked with everything they need and keep nothing. Data crosses as Base64. */
final class DataApi {

    private static final int MOST_STEPS = 50;

    private DataApi() {}

    /** The names each kind of step can have. */
    static String transforms() {
        return "{\"decode\":" + names(Transforms.decodeItems()) + ",\"encode\":" + names(Transforms.encodeItems())
                + ",\"hash\":" + names(Transforms.hashItems()) + "}";
    }

    /** The first item is what the desktop's menu is headed. */
    private static String names(String[] items) {
        return Arrays.stream(items).skip(1).map(n -> Json.quote(n.strip())).collect(Collectors.joining(",", "[", "]"));
    }

    /** The result of each step, made from the one before. After one that fails there are no more. */
    static String transform(String json) {
        JsonValue in = Wire.object(json);
        byte[] data = Wire.data(part(in, "data"));
        JsonValue steps = in.get("steps");
        if (steps == null || !steps.isArray() || steps.asArray().size() > MOST_STEPS) throw new IllegalArgumentException("There can be up to " + MOST_STEPS + " steps.");
        StringBuilder results = new StringBuilder();
        for (JsonValue step : steps.asArray()) {
            if (!step.isObject()) throw Wire.unreadable();
            String kind = Wire.text(step, "kind"), name = Transforms.canonical(kind, Wire.text(step, "name"));
            if (name == null) throw new IllegalArgumentException("There is no such step.");
            if (!results.isEmpty()) results.append(',');
            try {
                data = Transforms.apply(kind, name, data);
                results.append("{\"data\":").append(base64(data)).append('}');
            } catch (Exception e) {
                results.append("{\"error\":").append(Json.quote(e.getMessage() == null ? "This could not be done." : e.getMessage())).append('}');
                break;
            }
        }
        return "{\"results\":[" + results + "]}";
    }

    /** The decodes the data looks like it needs, outermost first. */
    static String smart(byte[] data) {
        List<String> layers = Transforms.layers(data);
        return layers.stream().map(n -> Json.quote(n.strip())).collect(Collectors.joining(",", "{\"decode\":[", "]}"));
    }

    /** What is the same and what is not, in order. */
    static String compare(String json) {
        JsonValue in = Wire.object(json);
        List<Diff.Block> blocks = Diff.compare(Wire.data(part(in, "left")), Wire.data(part(in, "right")), Wire.flag(in, "words"));
        return blocks.stream().map(b -> "{\"kind\":" + Json.quote(b.kind().name().toLowerCase(Locale.ROOT))
                        + ",\"left\":" + base64(Bytes.bytes(b.left())) + ",\"right\":" + base64(Bytes.bytes(b.right())) + "}")
                .collect(Collectors.joining(",", "{\"differences\":" + Diff.differences(blocks) + ",\"blocks\":[", "]}"));
    }

    private static String base64(byte[] data) { return "\"" + Base64.getEncoder().encodeToString(data) + "\""; }

    private static JsonValue part(JsonValue in, String name) {
        JsonValue v = in.get(name);
        if (v == null) throw Wire.unreadable();
        return v;
    }
}
