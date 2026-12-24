package opensuite.sequencer;

import opensuite.core.Bytes;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** How random a sample of tokens is: the entropy of their characters, and tests on their bits. */
public final class TokenAnalysis {

    private TokenAnalysis() {}

    /** The parts of the analysis that can be left out. */
    public enum Test { COUNT, TRANSITIONS, MONOBIT, POKER, RUNS, LONG_RUN, SPECTRAL, CHI_SQUARE, SERIAL, COMPRESSION }

    /** The sample, its entropy and what that is worth. */
    public static String summary(List<String> t, String title) {
        StringBuilder sb = new StringBuilder();
        sb.append(title).append('\n');
        sb.append("====================\n\n");
        sb.append("Sample\n");
        sb.append("  tokens analysed : ").append(t.size()).append('\n');
        sb.append("  shortest token  : ").append(shortest(t)).append('\n');
        sb.append("  longest token   : ").append(longest(t)).append("\n\n");

        double effective = effectiveEntropy(t);
        sb.append("Effective entropy\n");
        sb.append("  estimated bits of entropy : ").append(fmt(effective)).append("\n\n");

        sb.append("Overall result\n");
        sb.append("  quality grade : ").append(grade(effective)).append('\n');
        sb.append("  reliability   : ").append(reliability(t.size())).append("\n\n");

        sb.append("This grade is derived from the summed per-character-position Shannon\n");
        sb.append("entropy of the sample. See the character-level and bit-level tabs for\n");
        sb.append("the detailed statistics.\n");
        return sb.toString();
    }

    /** What each place in a token contributes. */
    public static String characters(List<String> t, Set<Test> tests) {
        StringBuilder sb = new StringBuilder();
        sb.append("CHARACTER-LEVEL ANALYSIS\n========================\n\n");

        int maxLen = 0;
        for (String s : t) maxLen = Math.max(maxLen, s.length());
        double[] perPos = positionEntropies(t, maxLen);
        double total = 0;
        for (double d : perPos) total += d;

        sb.append("Effective entropy\n");
        sb.append("  summed effective entropy : ").append(fmt(total)).append(" bits\n");
        sb.append("  character positions       : ").append(maxLen).append("\n\n");

        if (tests.contains(Test.COUNT)) {
            sb.append("Character count analysis - significance levels\n");
            sb.append("  per-position Shannon entropy (bits):\n");
            for (int p = 0; p < maxLen; p++) {
                sb.append(String.format("    position %4d : %s%n", p, fmt(perPos[p])));
            }
            sb.append('\n');
        }

        if (tests.contains(Test.TRANSITIONS)) {
            sb.append("Character transition analysis - significance levels\n");
            double[] trans = transitionEntropies(t, maxLen);
            for (int p = 0; p < trans.length; p++) {
                sb.append(String.format("    pos %4d -> %-4d : %s bits%n", p, p + 1, fmt(trans[p])));
            }
            sb.append('\n');
        }

        sb.append("Character set\n");
        java.util.TreeSet<Character> set = new java.util.TreeSet<>();
        for (String s : t) for (int i = 0; i < s.length(); i++) set.add(s.charAt(i));
        sb.append("  distinct characters observed : ").append(set.size()).append('\n');
        double maxBits = set.size() <= 1 ? 0 : (Math.log(set.size()) / Math.log(2));
        sb.append("  maximum entropy per character : ").append(fmt(maxBits)).append(" bits\n");
        return sb.toString();
    }

    /** The randomness tests on the bits of the tokens. */
    public static String bits(List<String> t, Set<Test> tests) {
        StringBuilder sb = new StringBuilder();
        sb.append("BIT-LEVEL ANALYSIS\n==================\n\n");

        boolean[] bits = toBits(t);
        sb.append("Bit conversion\n");
        sb.append("  usable bits of entropy : ").append(bits.length).append("\n\n");

        if (tests.contains(Test.MONOBIT)) {
            sb.append(monobit(bits)).append('\n');
        }
        if (tests.contains(Test.POKER)) {
            sb.append(poker(bits)).append('\n');
        }
        if (tests.contains(Test.RUNS)) {
            sb.append(runs(bits)).append('\n');
        }
        if (tests.contains(Test.LONG_RUN)) {
            sb.append(longRun(bits)).append('\n');
        }
        if (tests.contains(Test.SPECTRAL)) {
            sb.append(spectral(bits)).append('\n');
        }
        if (tests.contains(Test.CHI_SQUARE)) {
            sb.append(chiSquare(bits)).append('\n');
        }
        if (tests.contains(Test.SERIAL)) {
            sb.append(serialCorrelation(bits)).append('\n');
        }
        if (tests.contains(Test.COMPRESSION)) {
            sb.append(compressionTest(t)).append('\n');
        }
        return sb.toString();
    }

    /** The padding character: one character as typed, or two hex digits naming its code. */
    public static char padChar(String text) {
        String t = text == null ? "" : text;
        if (t.length() == 2) {
            try { return (char) Integer.parseInt(t, 16); } catch (NumberFormatException ignored) { }
        }
        return t.isEmpty() ? '0' : t.charAt(0);
    }

    /**
     * The sample as the analysis sees it: decoded from Base64 if asked, without the tokens whose length strays further
     * than {@code deviation} from the commonest (-1 keeps all), and with the short ones padded out to the longest.
     */
    public static List<String> prepare(List<String> raw, boolean base64, int deviation, boolean padAtStart, char pad) {
        List<String> out = new ArrayList<>(raw.size());
        for (String t : raw) {
            if (base64) {
                try {
                    String clean = t.strip().replace('-', '+').replace('_', '/');
                    out.add(new String(java.util.Base64.getMimeDecoder().decode(clean), java.nio.charset.StandardCharsets.ISO_8859_1));
                    continue;
                } catch (IllegalArgumentException ignored) { }
            }
            out.add(t);
        }
        if (deviation >= 0 && !out.isEmpty()) {
            Map<Integer, Integer> lengths = new java.util.HashMap<>();
            for (String t : out) lengths.merge(t.length(), 1, Integer::sum);
            int usual = 0, most = -1;
            for (Map.Entry<Integer, Integer> e : lengths.entrySet()) {
                if (e.getValue() > most || (e.getValue() == most && e.getKey() > usual)) { most = e.getValue(); usual = e.getKey(); }
            }
            final int centre = usual;
            out.removeIf(t -> Math.abs(t.length() - centre) > deviation);
        }
        int longest = 0;
        for (String t : out) longest = Math.max(longest, t.length());
        for (int k = 0; k < out.size(); k++) {
            String t = out.get(k);
            if (t.length() >= longest) continue;
            String fill = String.valueOf(pad).repeat(longest - t.length());
            out.set(k, padAtStart ? fill + t : t + fill);
        }
        return out;
    }

    /**
     * The spectral test: the discrete Fourier transform of the bit stream, as
     * plus and minus ones, should have about 95% of its peaks under the
     * threshold. Periodic patterns raise peaks above it.
     */
    static String spectral(boolean[] bits) {
        int n = Integer.highestOneBit(Math.min(bits.length, 16384));
        if (n < 64) return "Spectral test\n  (insufficient data)\n";
        double[] re = new double[n], im = new double[n];
        for (int k = 0; k < n; k++) re[k] = bits[k] ? 1 : -1;
        // In-place radix-2 transform.
        for (int a = 1, b = 0; a < n; a++) {
            int bit = n >> 1;
            for (; (b & bit) != 0; bit >>= 1) b ^= bit;
            b ^= bit;
            if (a < b) { double t = re[a]; re[a] = re[b]; re[b] = t; }
        }
        for (int len = 2; len <= n; len <<= 1) {
            double ang = -2 * Math.PI / len;
            double wr = Math.cos(ang), wi = Math.sin(ang);
            for (int a = 0; a < n; a += len) {
                double cr = 1, ci = 0;
                for (int k = 0; k < len / 2; k++) {
                    int u = a + k, v = a + k + len / 2;
                    double xr = re[v] * cr - im[v] * ci, xi = re[v] * ci + im[v] * cr;
                    re[v] = re[u] - xr; im[v] = im[u] - xi;
                    re[u] += xr; im[u] += xi;
                    double nr = cr * wr - ci * wi;
                    ci = cr * wi + ci * wr;
                    cr = nr;
                }
            }
        }
        double threshold = Math.sqrt(Math.log(1 / 0.05) * n);
        double expected = 0.95 * n / 2.0;
        int under = 0;
        for (int k = 0; k < n / 2; k++) if (Math.hypot(re[k], im[k]) < threshold) under++;
        double d = (under - expected) / Math.sqrt(n * 0.95 * 0.05 / 4.0);
        double pv = erfc(Math.abs(d) / Math.sqrt(2.0));
        return "Spectral test\n"
                + "  bits tested          : " + n + "\n"
                + "  peaks under threshold: " + under + " of " + (n / 2) + " (expected " + fmt(expected) + ")\n"
                + "  p-value              : " + fmt(pv) + "\n"
                + "  result               : " + (pv >= 0.01 ? "PASS" : "FAIL") + "\n";
    }

    /** Chi-square test of the 0/1 bit distribution (1 degree of freedom) with a p-value. */
    static String chiSquare(boolean[] bits) {
        int n = bits.length;
        if (n == 0) return "Chi-square (bit uniformity)\n  (no bits to test)\n";
        int ones = 0;
        for (boolean b : bits) if (b) ones++;
        double e = n / 2.0;
        double chi = Math.pow(ones - e, 2) / e + Math.pow((n - ones) - e, 2) / e;
        double p = erfc(Math.sqrt(chi / 2.0));
        return "Chi-square (bit uniformity)\n"
                + "  chi-square : " + fmt(chi) + "\n"
                + "  p-value    : " + fmt(p) + "\n"
                + "  result     : " + (p >= 0.01 ? "PASS" : "FAIL") + "\n";
    }

    /** Lag-1 serial correlation of the bit stream; near zero indicates no linear dependence. */
    static String serialCorrelation(boolean[] bits) {
        int n = bits.length;
        if (n < 2) return "Serial correlation (lag-1)\n  (insufficient data)\n";
        double sum = 0, sumSq = 0, prod = 0;
        for (int i = 0; i < n; i++) {
            double x = bits[i] ? 1 : 0;
            sum += x;
            sumSq += x * x;
            prod += x * (bits[(i + 1) % n] ? 1 : 0);
        }
        double den = n * sumSq - sum * sum;
        double scc = den == 0 ? 0 : (n * prod - sum * sum) / den;
        return "Serial correlation (lag-1)\n"
                + "  coefficient : " + fmt(scc) + "\n"
                + "  result      : " + (Math.abs(scc) < 0.10 ? "PASS" : "review") + " (near 0 is ideal)\n";
    }

    /** Compression ratio of the concatenated tokens; a ratio near or above 1.0 means high entropy. */
    static String compressionTest(List<String> tokens) {
        java.io.ByteArrayOutputStream raw = new java.io.ByteArrayOutputStream();
        for (String s : tokens) raw.writeBytes(s.getBytes(java.nio.charset.StandardCharsets.ISO_8859_1));
        byte[] data = raw.toByteArray();
        if (data.length == 0) return "Compression\n  (no data)\n";
        int clen;
        try {
            java.io.ByteArrayOutputStream gz = new java.io.ByteArrayOutputStream();
            try (java.util.zip.GZIPOutputStream g = new java.util.zip.GZIPOutputStream(gz)) { g.write(data); }
            clen = gz.size();
        } catch (Exception e) { return "Compression\n  (failed)\n"; }
        double ratio = (double) clen / data.length;
        return "Compression\n"
                + "  original : " + data.length + " bytes\n"
                + "  gzipped  : " + clen + " bytes\n"
                + "  ratio    : " + fmt(ratio) + "\n"
                + "  result   : " + (ratio >= 0.95 ? "PASS" : "review") + " (ratio near/above 1.0 = high entropy)\n";
    }

    /** Complementary error function (Abramowitz &amp; Stegun 7.1.26), for the chi-square p-value. */
    static double erfc(double x) {
        double z = Math.abs(x);
        double t = 1.0 / (1.0 + 0.5 * z);
        double r = t * Math.exp(-z * z - 1.26551223 + t * (1.00002368 + t * (0.37409196 + t * (0.09678418
                + t * (-0.18628806 + t * (0.27886807 + t * (-1.13520398 + t * (1.48851587
                + t * (-0.82215223 + t * 0.17087277)))))))));
        return x >= 0 ? r : 2.0 - r;
    }

    /** Summed per-position Shannon entropy of the character distribution. */
    private static double effectiveEntropy(List<String> tokens) {
        int maxLen = 0;
        for (String s : tokens) maxLen = Math.max(maxLen, s.length());
        double total = 0;
        for (double d : positionEntropies(tokens, maxLen)) total += d;
        return total;
    }

    private static double[] positionEntropies(List<String> tokens, int maxLen) {
        double[] out = new double[maxLen];
        for (int p = 0; p < maxLen; p++) {
            Map<Character, Integer> counts = new LinkedHashMap<>();
            int total = 0;
            for (String s : tokens) {
                if (p < s.length()) {
                    char c = s.charAt(p);
                    counts.merge(c, 1, Integer::sum);
                    total++;
                }
            }
            out[p] = shannon(counts.values(), total);
        }
        return out;
    }

    /** Entropy of the (char at p, char at p+1) joint distribution, minus H(p). */
    private static double[] transitionEntropies(List<String> tokens, int maxLen) {
        int n = Math.max(0, maxLen - 1);
        double[] out = new double[n];
        for (int p = 0; p < n; p++) {
            Map<String, Integer> counts = new LinkedHashMap<>();
            Map<Character, Integer> before = new LinkedHashMap<>();
            int total = 0;
            for (String s : tokens) {
                if (p + 1 < s.length()) {
                    counts.merge("" + s.charAt(p) + s.charAt(p + 1), 1, Integer::sum);
                    before.merge(s.charAt(p), 1, Integer::sum);
                    total++;
                }
            }
            out[p] = shannon(counts.values(), total) - shannon(before.values(), total);
        }
        return out;
    }

    private static double shannon(Iterable<Integer> counts, int total) {
        if (total <= 0) return 0;
        double h = 0;
        for (int c : counts) {
            if (c <= 0) continue;
            double pr = (double) c / total;
            h -= pr * (Math.log(pr) / Math.log(2));
        }
        return h;
    }

    private static boolean[] toBits(List<String> tokens) {
        // cap the stream at 20000 bits for FIPS-style tests, but build from all tokens
        int cap = 20000;
        List<Boolean> acc = new ArrayList<>();
        outer:
        for (String s : tokens) {
            byte[] b = Bytes.bytes(s);
            for (byte x : b) {
                for (int bit = 7; bit >= 0; bit--) {
                    acc.add(((x >> bit) & 1) == 1);
                    if (acc.size() >= cap) break outer;
                }
            }
        }
        boolean[] out = new boolean[acc.size()];
        for (int i = 0; i < out.length; i++) out[i] = acc.get(i);
        return out;
    }

    private static String monobit(boolean[] bits) {
        int n = bits.length;
        int ones = 0;
        for (boolean b : bits) if (b) ones++;
        double mean = n / 2.0;
        double sd = Math.sqrt(n) / 2.0;
        double z = sd == 0 ? 0 : (ones - mean) / sd;
        boolean pass = n > 0 && Math.abs(z) < 3.9;
        StringBuilder sb = new StringBuilder();
        sb.append("FIPS monobit test - significance levels\n");
        sb.append("  Test description\n");
        sb.append("    counts the number of 1 bits in the stream (expected ~ n/2)\n");
        sb.append("  Anomalies\n");
        sb.append("    ones = ").append(ones).append(" of ").append(n)
          .append("   z = ").append(fmt(z)).append('\n');
        sb.append("  FIPS result : ").append(pass ? "PASS" : "FAIL").append('\n');
        return sb.toString();
    }

    private static String poker(boolean[] bits) {
        int m = bits.length / 4;
        int[] freq = new int[16];
        for (int i = 0; i < m; i++) {
            int v = 0;
            for (int j = 0; j < 4; j++) v = (v << 1) | (bits[i * 4 + j] ? 1 : 0);
            freq[v]++;
        }
        double sum = 0;
        for (int f : freq) sum += (double) f * f;
        double x = m == 0 ? 0 : (16.0 / m) * sum - m;
        boolean pass = m > 0 && x > 2.16 && x < 46.17;
        StringBuilder sb = new StringBuilder();
        sb.append("FIPS poker test - significance levels\n");
        sb.append("  Test description\n");
        sb.append("    chi-square over the sixteen 4-bit patterns across ").append(m).append(" groups\n");
        sb.append("  Anomalies\n");
        sb.append("    X = ").append(fmt(x)).append("   (FIPS interval 2.16 .. 46.17)\n");
        sb.append("  FIPS result : ").append(pass ? "PASS" : "FAIL").append('\n');
        return sb.toString();
    }

    private static final int[][] RUN_INTERVALS = {
        {2315, 2685}, {1114, 1386}, {527, 723}, {240, 384}, {103, 209}, {103, 209}
    };

    private static String runs(boolean[] bits) {
        int[] runs0 = new int[7];
        int[] runs1 = new int[7];
        int i = 0;
        int n = bits.length;
        while (i < n) {
            boolean v = bits[i];
            int len = 1;
            while (i + len < n && bits[i + len] == v) len++;
            int bucket = Math.min(len, 6);
            if (v) runs1[bucket]++; else runs0[bucket]++;
            i += len;
        }
        // compare against FIPS intervals only when the stream is close to 20000 bits
        boolean checkIntervals = n >= 18000 && n <= 22000;
        boolean pass = true;
        StringBuilder sb = new StringBuilder();
        sb.append("FIPS runs test - significance levels\n");
        sb.append("  Test description\n");
        sb.append("    counts runs of consecutive identical bits, by length\n");
        sb.append("  Anomalies\n");
        sb.append(String.format("    %-8s %8s %8s%n", "length", "runs-0", "runs-1"));
        for (int len = 1; len <= 6; len++) {
            int c0 = runs0[len];
            int c1 = runs1[len];
            String flag = "";
            if (checkIntervals) {
                int[] iv = RUN_INTERVALS[len - 1];
                boolean ok = c0 >= iv[0] && c0 <= iv[1] && c1 >= iv[0] && c1 <= iv[1];
                if (!ok) { pass = false; flag = "  <-- outside " + iv[0] + ".." + iv[1]; }
            }
            String label = len == 6 ? "6+" : String.valueOf(len);
            sb.append(String.format("    %-8s %8d %8d%s%n", label, c0, c1, flag));
        }
        if (!checkIntervals) {
            sb.append("    (FIPS pass/fail intervals apply to a 20000-bit stream; "
                + "sample size ").append(n).append(")\n");
        }
        sb.append("  FIPS result : ").append(checkIntervals ? (pass ? "PASS" : "FAIL") : "n/a").append('\n');
        return sb.toString();
    }

    private static String longRun(boolean[] bits) {
        int maxRun = 0;
        int i = 0;
        int n = bits.length;
        while (i < n) {
            boolean v = bits[i];
            int len = 1;
            while (i + len < n && bits[i + len] == v) len++;
            maxRun = Math.max(maxRun, len);
            i += len;
        }
        boolean pass = maxRun < 26;
        StringBuilder sb = new StringBuilder();
        sb.append("FIPS long run test - significance levels\n");
        sb.append("  Test description\n");
        sb.append("    a long run is any run of length 26 or greater; none are permitted\n");
        sb.append("  Anomalies\n");
        sb.append("    longest run observed : ").append(maxRun).append('\n');
        sb.append("  FIPS result : ").append(pass ? "PASS" : "FAIL").append('\n');
        return sb.toString();
    }

    private static String grade(double bits) {
        if (bits < 1)   return "extremely poor";
        if (bits < 8)   return "very poor";
        if (bits < 20)  return "poor";
        if (bits < 40)  return "reasonable";
        if (bits < 64)  return "good";
        if (bits < 96)  return "very good";
        return "excellent";
    }

    private static String reliability(int sampleSize) {
        if (sampleSize < 100)   return "very poor";
        if (sampleSize < 300)   return "poor";
        if (sampleSize < 1000)  return "reasonable";
        if (sampleSize < 5000)  return "good";
        if (sampleSize < 20000) return "very good";
        return "FIPS-compliant";
    }

    static int shortest(List<String> t) {
        if (t.isEmpty()) return 0;
        int m = Integer.MAX_VALUE;
        for (String s : t) m = Math.min(m, s.length());
        return m;
    }

    static int longest(List<String> t) {
        int m = 0;
        for (String s : t) m = Math.max(m, s.length());
        return m;
    }

    private static String fmt(double d) {
        return String.format("%.4f", d);
    }
}
