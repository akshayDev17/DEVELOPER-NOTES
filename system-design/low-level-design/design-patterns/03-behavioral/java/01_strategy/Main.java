/*
 * STRATEGY: put each interchangeable algorithm behind one interface; the caller holds the
 * interface and is never edited when a new algorithm arrives.
 *
 * Before: ExitGate.fee(...) switches on a rule tag. Every new pricing rule edits the gate,
 *         and the gate (which every exit passes through) must be re-tested.
 * After:  PricingStrategy + one class per rule. FirstHourFree is added as a NEW class;
 *         ExitGate is not touched. The one remaining `if` (weekday vs weekend) lives in one
 *         small strategy that is allowed to know both.
 *
 * Also shown: a lambda is a strategy; two hourly rates are ONE class with data, not two
 * classes; the parameter object (ParkingSession) that keeps rules independent of the gate;
 * a second strategy family (slot allocation), the same one the SOLID module's Python uses.
 *
 * Run:  javac -Xlint:all -d out Main.java && java -cp out Main
 */
import java.time.DayOfWeek;
import java.time.Duration;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

enum VehicleType { BIKE, CAR, EV }

/** Everything any pricing rule may need. Adding a field here does not edit existing rules. */
record ParkingSession(VehicleType type, Duration stay, DayOfWeek day) {
    long billableHours() { return (stay.toMinutes() + 59) / 60; }   // round up: 61 min -> 2 h
    boolean isWeekend() { return day == DayOfWeek.SATURDAY || day == DayOfWeek.SUNDAY; }
}

final class Before {
    enum Rule { HOURLY, WEEKEND_FLAT }

    static class ExitGate {
        long fee(Rule rule, ParkingSession s) {
            switch (rule) {
                case HOURLY: return s.billableHours() * 200;
                case WEEKEND_FLAT: return 500;
                default: return -1;
            }
            // "First hour free" means a new Rule constant AND a new case here: the gate is edited.
        }
    }
}

final class After {
    interface PricingStrategy { long priceCents(ParkingSession s); }

    /** Data, not a subclass: 200 and 300 cents/hour are the same rule with a different number. */
    record HourlyPricing(long centsPerHour) implements PricingStrategy {
        public long priceCents(ParkingSession s) { return s.billableHours() * centsPerHour; }
    }

    record FlatPricing(long cents) implements PricingStrategy {
        public long priceCents(ParkingSession s) { return cents; }
    }

    /** A strategy may be built from strategies; this is the single place that knows about weekends. */
    record DayBasedPricing(PricingStrategy weekday, PricingStrategy weekend) implements PricingStrategy {
        public long priceCents(ParkingSession s) {
            return (s.isWeekend() ? weekend : weekday).priceCents(s);
        }
    }

    /** The context. It depends on the interface only and is never edited for a new rule. */
    static class ExitGate {
        private final PricingStrategy pricing;

        ExitGate(PricingStrategy pricing) {
            this.pricing = Objects.requireNonNull(pricing, "pricing");   // fail at wiring time, not at the first exit
        }

        long charge(ParkingSession s) { return pricing.priceCents(s); }
    }

    // ---- v2: the new requirement. Nothing above this line changes. ----
    record FirstHourFreePricing(long centsPerHour) implements PricingStrategy {
        public long priceCents(ParkingSession s) { return Math.max(0, s.billableHours() - 1) * centsPerHour; }
    }

    // ---- a second strategy family: which slot to hand out ----
    record Slot(String id, int distanceFromEntrance, boolean free) { }

    @FunctionalInterface
    interface SlotAllocation { Optional<Slot> choose(List<Slot> slots); }

    static final SlotAllocation NEAREST = slots -> slots.stream().filter(Slot::free)
            .min(Comparator.comparingInt(Slot::distanceFromEntrance));
    static final SlotAllocation FARTHEST = slots -> slots.stream().filter(Slot::free)
            .max(Comparator.comparingInt(Slot::distanceFromEntrance));
}

public class Main {
    static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    static ParkingSession session(DayOfWeek day, int minutes) {
        return new ParkingSession(VehicleType.CAR, Duration.ofMinutes(minutes), day);
    }

    public static void main(String[] args) {
        // ---- before: works, but a new rule means editing the gate ----
        Before.ExitGate oldGate = new Before.ExitGate();
        check(oldGate.fee(Before.Rule.HOURLY, session(DayOfWeek.MONDAY, 90)) == 400, "before: hourly");
        check(oldGate.fee(Before.Rule.WEEKEND_FLAT, session(DayOfWeek.SUNDAY, 90)) == 500, "before: flat");

        // ---- after ----
        After.PricingStrategy weekdayHourly = new After.HourlyPricing(200);
        After.PricingStrategy standard = new After.DayBasedPricing(weekdayHourly, new After.FlatPricing(500));
        After.ExitGate gate = new After.ExitGate(standard);

        check(gate.charge(session(DayOfWeek.MONDAY, 60)) == 200, "60 min is exactly 1 hour");
        check(gate.charge(session(DayOfWeek.MONDAY, 61)) == 400, "61 min rounds up to 2 hours");
        check(gate.charge(session(DayOfWeek.SATURDAY, 600)) == 500, "weekend is flat however long");

        // v2: a new rule is a new class. The gate class is not edited; only the wiring line changes.
        After.ExitGate promoGate = new After.ExitGate(new After.FirstHourFreePricing(200));
        check(promoGate.charge(session(DayOfWeek.MONDAY, 30)) == 0, "first hour free: 30 min");
        check(promoGate.charge(session(DayOfWeek.MONDAY, 90)) == 200, "first hour free: 90 min = 1 paid hour");

        // two hourly rates are ONE class with different data, not two subclasses
        check(new After.HourlyPricing(300).priceCents(session(DayOfWeek.MONDAY, 60)) == 300, "same rule, other rate");

        // a lambda is a strategy (the interface has one abstract method)
        After.PricingStrategy evNight = s -> s.type() == VehicleType.EV ? 0 : 300;
        After.ExitGate lambdaGate = new After.ExitGate(evNight);
        check(lambdaGate.charge(new ParkingSession(VehicleType.EV, Duration.ofHours(3), DayOfWeek.MONDAY)) == 0, "lambda: EV free");
        check(lambdaGate.charge(session(DayOfWeek.MONDAY, 180)) == 300, "lambda: car pays");

        // wiring-time failure, not first-exit failure
        boolean threw = false;
        try { new After.ExitGate(null); } catch (NullPointerException e) { threw = true; }
        check(threw, "null strategy rejected at construction");

        // second family: allocation
        List<After.Slot> slots = List.of(new After.Slot("A1", 5, true), new After.Slot("A2", 1, false),
                new After.Slot("B1", 9, true), new After.Slot("B2", 3, true));
        check(After.NEAREST.choose(slots).orElseThrow().id().equals("B2"), "nearest free skips occupied A2");
        check(After.FARTHEST.choose(slots).orElseThrow().id().equals("B1"), "farthest free");
        check(After.NEAREST.choose(List.of()).isEmpty(), "no slots: empty, not null");

        System.out.println("01_strategy: all checks passed");
    }
}
