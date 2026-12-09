/*
 * Builder has TWO shapes that share a name:
 *
 * Part A, the fluent builder (Effective Java, Item 2): many parameters, some optional, rules across fields.
 *   Before: a 6-argument constructor. Two int arguments swapped: it compiles, runs, and is wrong.
 *   After:  named setters, validation once in build(), immutable result.
 *   Pitfall: a builder that hands its own mutable list to the product lets later builder calls change the "immutable" result.
 *
 * Part B, the GoF Builder: ONE construction process (the Director), several representations (the Builders).
 *   The result type is NOT on the Builder interface because different builders return different types.
 *
 * Run:  javac -Xlint:all -d out Main.java && java -cp out Main
 */
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

// ---------------------------------------------------------------- Part A

final class Before {
    static final class LotConfig {
        final String name;
        final int floors, spotsPerFloor, evSpotsPerFloor, hourlyRateMinor, graceMinutes;

        LotConfig(String name, int floors, int spotsPerFloor, int evSpotsPerFloor, int hourlyRateMinor, int graceMinutes) {
            this.name = name; this.floors = floors; this.spotsPerFloor = spotsPerFloor;
            this.evSpotsPerFloor = evSpotsPerFloor; this.hourlyRateMinor = hourlyRateMinor; this.graceMinutes = graceMinutes;
        }
    }
}

final class LotConfig {
    private final String name;
    private final int floors, spotsPerFloor, evSpotsPerFloor, hourlyRateMinor, graceMinutes;
    private final List<String> zones;

    private LotConfig(Builder b) {
        this.name = b.name; this.floors = b.floors; this.spotsPerFloor = b.spotsPerFloor;
        this.evSpotsPerFloor = b.evSpotsPerFloor; this.hourlyRateMinor = b.hourlyRateMinor;
        this.graceMinutes = b.graceMinutes;
        this.zones = List.copyOf(b.zones);                          // defensive copy: the builder keeps its own list
    }

    String name() { return name; }
    int floors() { return floors; }
    int evSpotsPerFloor() { return evSpotsPerFloor; }
    int graceMinutes() { return graceMinutes; }
    int hourlyRateMinor() { return hourlyRateMinor; }
    List<String> zones() { return zones; }

    /** Required fields go in the factory method; optional ones are chained. */
    static Builder builder(String name, int floors, int spotsPerFloor) { return new Builder(name, floors, spotsPerFloor); }

    static final class Builder {
        private final String name;
        private final int floors, spotsPerFloor;
        private int evSpotsPerFloor = 0, hourlyRateMinor = 2000, graceMinutes = 10;
        private final List<String> zones = new ArrayList<>();

        private Builder(String name, int floors, int spotsPerFloor) {
            this.name = name; this.floors = floors; this.spotsPerFloor = spotsPerFloor;
        }

        Builder evSpotsPerFloor(int n) { this.evSpotsPerFloor = n; return this; }
        Builder hourlyRateMinor(int n) { this.hourlyRateMinor = n; return this; }
        Builder graceMinutes(int n) { this.graceMinutes = n; return this; }
        Builder zone(String z) { this.zones.add(z); return this; }

        LotConfig build() {                                          // every cross-field rule, checked once, here
            if (floors < 1) throw new IllegalStateException("floors must be >= 1");
            if (evSpotsPerFloor > spotsPerFloor) throw new IllegalStateException("evSpotsPerFloor exceeds spotsPerFloor");
            if (hourlyRateMinor < 0 || graceMinutes < 0) throw new IllegalStateException("rate and grace must be >= 0");
            return new LotConfig(this);
        }
    }
}

/** The pitfall: build() forgets the defensive copy. */
final class LeakyConfig {
    private final List<String> zones;
    LeakyConfig(List<String> zones) { this.zones = zones; }          // aliases the builder's list
    List<String> zones() { return zones; }
}

// ---------------------------------------------------------------- Part B

record Ticket(String plate, int hours, long feeMinor) {}

/** GoF Builder interface: construction steps only. No getResult() here, because result types differ. */
interface ReceiptBuilder {
    void header(String lotName);
    void line(String label, String value);
    void footer(String text);
}

final class TextReceiptBuilder implements ReceiptBuilder {
    private final StringBuilder sb = new StringBuilder();
    public void header(String lotName) { sb.append("== ").append(lotName).append(" ==\n"); }
    public void line(String label, String value) { sb.append(label).append(": ").append(value).append('\n'); }
    public void footer(String text) { sb.append(text); }
    String result() { return sb.toString(); }                          // a String
}

final class FieldsReceiptBuilder implements ReceiptBuilder {
    private final Map<String, String> fields = new LinkedHashMap<>();
    public void header(String lotName) { fields.put("lot", lotName); }
    public void line(String label, String value) { fields.put(label, value); }
    public void footer(String text) { fields.put("note", text); }
    Map<String, String> result() { return fields; }                   // a Map: a different type
}

/** The Director: the one construction process, reused with any builder. */
final class ReceiptDirector {
    void construct(ReceiptBuilder b, String lotName, Ticket t) {
        b.header(lotName);
        b.line("plate", t.plate());
        b.line("hours", String.valueOf(t.hours()));
        b.line("fee", t.feeMinor() / 100 + "." + String.format("%02d", t.feeMinor() % 100));
        b.footer("thank you");
    }
}

public class Main {
    static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    public static void main(String[] args) {
        // Part A, before: the author meant 5 EV spots and 15 minutes of grace. Both are ints, so the swap compiles.
        Before.LotConfig swapped = new Before.LotConfig("Mall", 3, 50, 15, 2000, 5);
        System.out.println("before: evSpotsPerFloor=" + swapped.evSpotsPerFloor + ", graceMinutes=" + swapped.graceMinutes
                + " (intended 5 and 15)");
        check(swapped.evSpotsPerFloor == 15 && swapped.graceMinutes == 5, "before: silent swap");
        new Before.LotConfig("Mall", 3, 50, 60, 2000, 15);          // 60 EV spots in a 50-spot floor: also accepted

        // Part A, after
        LotConfig ok = LotConfig.builder("Mall", 3, 50).evSpotsPerFloor(5).graceMinutes(15).zone("A").zone("B").build();
        check(ok.evSpotsPerFloor() == 5 && ok.graceMinutes() == 15 && ok.hourlyRateMinor() == 2000, "after: named values and defaults");
        try {
            LotConfig.builder("Mall", 3, 50).evSpotsPerFloor(60).build();
            throw new AssertionError("after: an impossible combination must not build");
        } catch (IllegalStateException expected) {
            System.out.println("after:  " + expected.getMessage());
        }

        // the builder can be reused; products are independent
        LotConfig.Builder shared = LotConfig.builder("Mall", 3, 50).zone("A");
        LotConfig first = shared.build();
        shared.zone("B");
        LotConfig second = shared.build();
        check(first.zones().equals(List.of("A")) && second.zones().equals(List.of("A", "B")), "after: later builder calls do not change an earlier product");
        try {
            first.zones().add("X");
            throw new AssertionError("after: the product must be immutable");
        } catch (UnsupportedOperationException expected) { /* immutable, as intended */ }

        // the pitfall
        List<String> builderList = new ArrayList<>(List.of("A"));
        LeakyConfig leaky = new LeakyConfig(builderList);
        builderList.add("B");
        System.out.println("pitfall: 'immutable' config now has zones " + leaky.zones());
        check(leaky.zones().equals(List.of("A", "B")), "pitfall: aliasing");

        // Part B: same Director, two representations
        Ticket ticket = new Ticket("KA01AB1234", 2, 4000);
        ReceiptDirector director = new ReceiptDirector();
        TextReceiptBuilder text = new TextReceiptBuilder();
        FieldsReceiptBuilder fields = new FieldsReceiptBuilder();
        director.construct(text, "Mall", ticket);
        director.construct(fields, "Mall", ticket);
        check(text.result().equals("== Mall ==\nplate: KA01AB1234\nhours: 2\nfee: 40.00\nthank you"), "B: text representation");
        check(fields.result().get("fee").equals("40.00") && fields.result().get("note").equals("thank you"), "B: fields representation");
        check(fields.result().keySet().toString().equals("[lot, plate, hours, fee, note]"), "B: same steps, same order");

        System.out.println("03_builder: all checks passed");
    }
}
