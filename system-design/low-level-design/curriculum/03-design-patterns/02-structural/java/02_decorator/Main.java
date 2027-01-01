/*
 * DECORATOR: add a responsibility to ONE object by wrapping it in another object of the SAME
 * interface that always forwards the call and adds something around it. Chosen and stacked at runtime.
 *
 * Part A, parking fees
 *   Before: a subclass per combination of rules (EvWeekendHourlyPricing...). n optional rules need 2^n classes.
 *   After:  one PricingPolicy interface, one base policy, one small decorator per rule.
 *           5 classes below build all 16 combinations (checked), and ORDER is a business decision (checked).
 * Part B, java.io: the JDK's own decorator family, plus the two traps that come with it
 *   (a custom FilterOutputStream that counts twice, and reading the bytes before the gzip stream is closed).
 *
 * Run:  javac -Xlint:all -d out Main.java && java -cp out Main
 */
import java.io.BufferedOutputStream;
import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.FilterOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

record Stay(long minutes, boolean ev, boolean weekend) {}

final class Before {
    /** Inheritance: each combination is a class, and each one bakes in an order. */
    static class HourlyPricing {
        long fee(Stay s) { return (s.minutes() + 59) / 60 * 400; }
    }

    static class EvHourlyPricing extends HourlyPricing {
        @Override long fee(Stay s) { return super.fee(s) + (s.ev() ? 300 : 0); }
    }

    static class WeekendHourlyPricing extends HourlyPricing {
        @Override long fee(Stay s) { return s.weekend() ? super.fee(s) * 80 / 100 : super.fee(s); }
    }

    /** Needs BOTH rules but has one superclass: the weekend rule is copy-pasted. A third rule means 8 classes, a fourth 16. */
    static class EvWeekendHourlyPricing extends EvHourlyPricing {
        @Override long fee(Stay s) { return s.weekend() ? super.fee(s) * 80 / 100 : super.fee(s); }   // duplicated rule
    }
}

final class After {
    interface PricingPolicy { long fee(Stay stay); }   // cents

    static class HourlyPricing implements PricingPolicy {
        private final long ratePerHour;

        HourlyPricing(long ratePerHour) { this.ratePerHour = ratePerHour; }

        public long fee(Stay s) { return (s.minutes() + 59) / 60 * ratePerHour; }
    }

    // Each decorator: same interface in, same interface out, holds the inner policy by interface (the composition-over-inheritance module).
    static class EvSurcharge implements PricingPolicy {
        private final PricingPolicy inner;
        private final long surcharge;

        EvSurcharge(PricingPolicy inner, long surcharge) { this.inner = inner; this.surcharge = surcharge; }

        public long fee(Stay s) { return inner.fee(s) + (s.ev() ? surcharge : 0); }
    }

    static class WeekendDiscount implements PricingPolicy {
        private final PricingPolicy inner;
        private final int percentOff;

        WeekendDiscount(PricingPolicy inner, int percentOff) { this.inner = inner; this.percentOff = percentOff; }

        public long fee(Stay s) { return s.weekend() ? inner.fee(s) * (100 - percentOff) / 100 : inner.fee(s); }
    }

    static class DailyCap implements PricingPolicy {
        private final PricingPolicy inner;
        private final long cap;

        DailyCap(PricingPolicy inner, long cap) { this.inner = inner; this.cap = cap; }

        public long fee(Stay s) { return Math.min(inner.fee(s), cap); }
    }

    static class Tax implements PricingPolicy {
        private final PricingPolicy inner;
        private final int percent;

        Tax(PricingPolicy inner, int percent) { this.inner = inner; this.percent = percent; }

        public long fee(Stay s) { return inner.fee(s) * (100 + percent) / 100; }
    }
}

/** Part B: wrappers over java.io streams. */
final class StreamParts {
    /** CORRECT: delegates the bulk write to the INNER stream and counts once. */
    static class CountingStream extends FilterOutputStream {
        long count;

        CountingStream(OutputStream out) { super(out); }

        @Override public void write(int b) throws IOException { count++; out.write(b); }

        @Override public void write(byte[] b, int off, int len) throws IOException { count += len; out.write(b, off, len); }
    }

    /** WRONG: the bulk write counts, then calls super, which calls THIS.write(int) once per byte. Same fragile-base-class bug as the composition-over-inheritance module. */
    static class DoubleCountingStream extends FilterOutputStream {
        long count;

        DoubleCountingStream(OutputStream out) { super(out); }

        @Override public void write(int b) throws IOException { count++; out.write(b); }

        @Override public void write(byte[] b, int off, int len) throws IOException { count += len; super.write(b, off, len); }
    }

    static byte[] gzip(String text) throws IOException {
        ByteArrayOutputStream sink = new ByteArrayOutputStream();
        try (OutputStream out = new BufferedOutputStream(new GZIPOutputStream(sink))) {   // closing the OUTERMOST closes the chain
            out.write(text.getBytes(StandardCharsets.UTF_8));
        }
        return sink.toByteArray();
    }

    static String gunzip(byte[] data) throws IOException {
        // GZIPInputStream decorates the bytes; InputStreamReader ADAPTS bytes to chars (different interface); BufferedReader decorates the chars.
        try (BufferedReader in = new BufferedReader(new InputStreamReader(new GZIPInputStream(new ByteArrayInputStream(data)), StandardCharsets.UTF_8))) {
            List<String> lines = new ArrayList<>();
            for (String line = in.readLine(); line != null; line = in.readLine()) lines.add(line);   // readLine throws IOException; lines() would wrap it
            return String.join("\n", lines);
        }
    }
}

public class Main {
    static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    public static void main(String[] args) throws IOException {
        // ---------- Part A ----------
        Stay fiveHours = new Stay(300, false, false);   // base: 5 * 400 = 2000
        check(new Before.EvWeekendHourlyPricing().fee(new Stay(300, true, true)) == (2000 + 300) * 80 / 100, "before: works, with a duplicated rule");

        // The same combination, by wrapping:
        After.PricingPolicy evWeekend = new After.WeekendDiscount(new After.EvSurcharge(new After.HourlyPricing(400), 300), 20);
        check(evWeekend.fee(new Stay(300, true, true)) == 1840, "after: ev + weekend");

        // 4 rules, 16 combinations, built from 5 classes. Probe stays make each rule observable.
        List<Stay> probes = List.of(new Stay(300, true, true), new Stay(60, false, false), new Stay(60, true, false), new Stay(60, false, true), new Stay(600, false, false));
        List<String> signatures = new ArrayList<>();
        for (int mask = 0; mask < 16; mask++) {
            After.PricingPolicy p = new After.HourlyPricing(400);
            if ((mask & 1) != 0) p = new After.EvSurcharge(p, 300);
            if ((mask & 2) != 0) p = new After.WeekendDiscount(p, 20);
            if ((mask & 4) != 0) p = new After.DailyCap(p, 1500);
            if ((mask & 8) != 0) p = new After.Tax(p, 10);
            final After.PricingPolicy built = p;
            signatures.add(probes.stream().map(s -> String.valueOf(built.fee(s))).collect(Collectors.joining(",")));
        }
        check(signatures.stream().distinct().count() == 16, "after: 5 classes give 16 distinct policies");
        System.out.println("after: 5 classes -> " + signatures.stream().distinct().count() + " distinct policies (inheritance needs one class per combination)");

        // Order is a requirement, not a detail.
        After.PricingPolicy capThenTax = new After.Tax(new After.DailyCap(new After.HourlyPricing(400), 1500), 10);
        After.PricingPolicy taxThenCap = new After.DailyCap(new After.Tax(new After.HourlyPricing(400), 10), 1500);
        check(capThenTax.fee(fiveHours) == 1650, "cap, then tax: 1500 + 10%");
        check(taxThenCap.fee(fiveHours) == 1500, "tax, then cap: 2200 capped to 1500");
        System.out.println("order matters: cap-then-tax = " + capThenTax.fee(fiveHours) + ", tax-then-cap = " + taxThenCap.fee(fiveHours) + " (same rules, same stay)");

        // The outer reference does not reveal what is inside.
        check(!(capThenTax instanceof After.DailyCap), "instanceof on the outer wrapper sees only the outermost decorator");

        // ---------- Part B ----------
        String text = "level-2 EV bay 14\nlevel-2 EV bay 15\n".repeat(50);
        byte[] zipped = StreamParts.gzip(text);
        check(zipped.length < text.length(), "gzip shrank the text");
        check(StreamParts.gunzip(zipped).equals(text.strip()), "round trip through GZIP + Buffered + InputStreamReader");

        // Trap 1: reading the sink before the gzip stream is closed gives an incomplete stream.
        ByteArrayOutputStream sink = new ByteArrayOutputStream();
        GZIPOutputStream gz = new GZIPOutputStream(sink);
        gz.write(text.getBytes(StandardCharsets.UTF_8));
        byte[] early = sink.toByteArray();
        gz.close();
        byte[] complete = sink.toByteArray();
        check(early.length < complete.length, "bytes were still buffered in the decorator");
        try {
            StreamParts.gunzip(early);
            throw new AssertionError("expected the early bytes to be unreadable");
        } catch (EOFException expected) {
            System.out.println("trap: " + early.length + " of " + complete.length + " gzip bytes were visible before close(): " + expected.getMessage());
        }

        // Trap 2: a decorator that overrides the bulk write AND calls super.
        byte[] five = {1, 2, 3, 4, 5};
        StreamParts.CountingStream good = new StreamParts.CountingStream(OutputStream.nullOutputStream());
        StreamParts.DoubleCountingStream bad = new StreamParts.DoubleCountingStream(OutputStream.nullOutputStream());
        good.write(five);
        bad.write(five);
        check(good.count == 5, "counting: delegate to the inner stream");
        check(bad.count == 10, "double counting: super.write(byte[],int,int) re-enters write(int) on JDK 17");
        System.out.println("counting 5 bytes: correct = " + good.count + ", with super call = " + bad.count);

        System.out.println("02_decorator: all checks passed");
    }
}
