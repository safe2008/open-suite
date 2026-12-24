package opensuite.intruder;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/** Numbers from one to another, in order or at random, written in decimal or hexadecimal. */
public record NumberRange(double from, double to, double step, boolean random, boolean hex) {

    /** How many there are, up to the most a list of payloads can have. */
    public int count() {
        double f = from, t = to, s = step;
        if (s == 0) return 0;
        // Kept as a double until it is capped: a wide from/to, or a small step,
        // runs past Integer.MAX_VALUE, and casting that to an int before adding
        // one wrapped round to a negative count. The tab then showed no payloads
        // and the attack stopped at "The payload list is empty."
        double n = Math.floor(Math.abs(t - f) / Math.abs(s)) + 1;
        if (!(n > 0)) return 0;
        if (n <= PayloadGenerator.CAP && Double.isFinite(s)) {
            // Counted again in decimal, as the numbers were typed: in doubles
            // 0.3 / 0.1 is 2.9999999999999996, and 0 to 0.3 by 0.1 lost the 0.3.
            n = BigDecimal.valueOf(t).subtract(BigDecimal.valueOf(f)).abs()
                    .divideToIntegralValue(BigDecimal.valueOf(Math.abs(s))).doubleValue() + 1;
        }
        return (int) Math.min(n, PayloadGenerator.CAP);
    }

    public List<String> list() {
        double f = from, t = to, s = Math.abs(step);
        List<String> out = new ArrayList<>();
        if (s == 0) return out;
        int n = count();
        boolean whole = f == Math.rint(f) && t == Math.rint(t) && s == Math.rint(s);
        if (random) {
            Random rnd = new Random();
            double lo = Math.min(f, t), hi = Math.max(f, t);
            for (int i = 0; i < n; i++) {
                double v = lo + rnd.nextDouble() * (hi - lo);
                out.add(format(whole ? Math.rint(v) : v, whole));
            }
        } else {
            double dir = t >= f ? 1 : -1;
            if (Double.isFinite(f) && Double.isFinite(s)) {
                // Stepped in decimal too: in doubles 0 to 1 by 0.1 gave 0.30000000000000004.
                BigDecimal first = BigDecimal.valueOf(f), by = BigDecimal.valueOf(dir * s);
                for (int i = 0; i < n; i++) out.add(format(first.add(by.multiply(BigDecimal.valueOf(i))), whole));
            } else {
                for (int i = 0; i < n; i++) out.add(format(f + dir * s * i, whole));
            }
        }
        return out;
    }

    private String format(double v, boolean whole) {
        if (hex) return Long.toHexString((long) v);
        if (whole) return String.valueOf((long) v);
        return String.valueOf(v);
    }

    /** A stepped number, written out in full (0.0001, not 1.0E-4) with at least one decimal place. */
    private String format(BigDecimal v, boolean whole) {
        if (hex || whole) return format(v.doubleValue(), whole);
        BigDecimal plain = v.stripTrailingZeros();
        return (plain.scale() < 1 ? plain.setScale(1) : plain).toPlainString();
    }
}
