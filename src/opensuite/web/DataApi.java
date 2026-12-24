package opensuite.web;

import opensuite.comparer.Diff;
import opensuite.core.Bytes;
import opensuite.core.Json;
import opensuite.core.JsonValue;
import opensuite.decoder.Transforms;
import opensuite.sequencer.TokenAnalysis;

import java.util.Arrays;
import java.util.Base64;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

/** The Decoder, the Comparer and the Sequencer. They are asked with everything they need and keep nothing. Data crosses as Base64. */
final class DataApi {

    private static final int MOST_STEPS = 50, MOST_TOKENS = 100_000, MOST_TOKEN_BYTES = 8192, MOST_SAMPLE_BYTES = 64 * 1024 * 1024;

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

    /** How random the tokens are: the three pages of the desktop's analysis. */
    static String tokens(String json) {
        JsonValue in = Wire.object(json);
        List<JsonValue> given = Wire.list(in, "tokens");
        if (given.size() > MOST_TOKENS) throw new IllegalArgumentException("There can be at most " + MOST_TOKENS + " tokens.");
        String within = Wire.text(in, "deviation").strip();
        if (!within.matches("\\d{0,6}")) throw new IllegalArgumentException("Write how far a length may be off as a whole number.");
        // A character for each byte, which is what the tests on bits take.
        List<String> tokens = given.stream().map(t -> Bytes.str(t.asString().getBytes(java.nio.charset.StandardCharsets.UTF_8))).filter(t -> !t.isEmpty()).toList();
        if (tokens.stream().anyMatch(t -> t.length() > MOST_TOKEN_BYTES)) throw new IllegalArgumentException("A token has at most " + MOST_TOKEN_BYTES + " characters.");
        // Short ones are padded to the longest, so one long token can make a big sample of many short ones.
        long longest = tokens.stream().mapToInt(String::length).max().orElse(0);
        if (longest * tokens.size() > MOST_SAMPLE_BYTES) throw new IllegalArgumentException("These are too many tokens of this length to analyse at once.");
        List<String> sample = TokenAnalysis.prepare(tokens, Wire.flag(in, "base64"), within.isEmpty() ? -1 : Integer.parseInt(within),
                !Wire.flag(in, "padEnd"), TokenAnalysis.padChar(Wire.text(in, "pad")));
        if (sample.size() < 2) throw new IllegalArgumentException("The analysis needs at least two tokens, and is worth more with thousands.");
        Set<TokenAnalysis.Test> all = EnumSet.allOf(TokenAnalysis.Test.class);
        return "{\"summary\":" + Json.quote(TokenAnalysis.summary(sample, "manual load analysis")) + ",\"characters\":" + Json.quote(TokenAnalysis.characters(sample, all))
                + ",\"bits\":" + Json.quote(TokenAnalysis.bits(sample, all)) + "}";
    }

    private static JsonValue part(JsonValue in, String name) {
        JsonValue v = in.get(name);
        if (v == null) throw Wire.unreadable();
        return v;
    }
}
