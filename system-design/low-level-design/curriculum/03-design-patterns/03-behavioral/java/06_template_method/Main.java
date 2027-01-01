/*
 * TEMPLATE METHOD: a base class owns the ORDER of an algorithm (one final method); subclasses
 * supply only the steps that differ. "Don't call us, we'll call you": the base calls the subclass.
 *
 * Full worked example, a board-game turn loop shared by Tic-Tac-Toe / Connect Four / Gomoku:
 *   ../../../00-oop-foundations/java/examples/04_board_game_engine/Main.java
 * This file uses the parking EXIT GATE:  validate -> computeFee -> collect -> afterPayment -> open gate.
 *
 * Shown with checks:
 *   1. the template is final, and ONE place owns the failure policy (a failing hook must not
 *      keep a paid car at the gate; a failing collect must keep it shut)
 *   2. hook (optional, default no-op) vs abstract step (mandatory)
 *   3. two independent axes of variation (fee rule x payment method) explode into subclasses;
 *      the same skeleton with injected parts (Strategy) needs 2 + 2 classes, not 2 x 2
 *   4. pitfall: an overridable method called from the base constructor sees an unfinished subclass
 *
 * Run:  javac -Xlint:all -d out Main.java && java -cp out Main
 */
import java.util.ArrayList;
import java.util.List;
import java.util.function.LongConsumer;
import java.util.function.ToLongFunction;

record Ticket(String plate, long minutes) { }
record Receipt(String plate, long feeCents) { }

abstract class ExitFlow {
    final List<String> trace = new ArrayList<>();

    /** The template method. `final`: no subclass can reorder the steps or skip the policy below. */
    final Receipt process(Ticket ticket) {
        validate(ticket);                                   // invariant step: not overridable
        long fee = computeFee(ticket);                      // mandatory step
        collect(fee);                                       // mandatory step; if it throws, the gate stays shut
        try {
            afterPayment(ticket, fee);                      // optional hook
        } catch (RuntimeException e) {
            trace.add("hook failed: " + e.getMessage());    // policy lives here, once: a paid car is not held up by an SMS
        }
        trace.add("gate opens");
        return new Receipt(ticket.plate(), fee);
    }

    private void validate(Ticket t) {
        if (t.minutes() < 0) throw new IllegalArgumentException("negative stay");
        trace.add("validated");
    }

    protected abstract long computeFee(Ticket ticket);
    protected abstract void collect(long feeCents);
    protected void afterPayment(Ticket ticket, long feeCents) { }           // hook: default does nothing
}

/** Variation as inheritance: each (fee rule, payment method) pair is a class. */
final class HourlyCash extends ExitFlow {
    protected long computeFee(Ticket t) { return (t.minutes() + 59) / 60 * 200; }
    protected void collect(long fee) { trace.add("cash " + fee); }
}

final class HourlyCard extends ExitFlow {
    final boolean smsDown;
    HourlyCard(boolean smsDown) { this.smsDown = smsDown; }

    protected long computeFee(Ticket t) { return (t.minutes() + 59) / 60 * 200; }          // duplicated from HourlyCash
    protected void collect(long fee) { trace.add("card " + fee); }
    @Override protected void afterPayment(Ticket t, long fee) {
        if (smsDown) throw new IllegalStateException("sms vendor down");
        trace.add("sms receipt");
    }
}

final class FlatCash extends ExitFlow {
    protected long computeFee(Ticket t) { return 500; }
    protected void collect(long fee) { trace.add("cash " + fee); }                          // duplicated from HourlyCash
}

final class FlatCard extends ExitFlow {
    protected long computeFee(Ticket t) { return 500; }                                      // duplicated from FlatCash
    protected void collect(long fee) { trace.add("card " + fee); }                           // duplicated from HourlyCard
}

final class RefusingCollector extends ExitFlow {
    protected long computeFee(Ticket t) { return 100; }
    protected void collect(long fee) { throw new IllegalStateException("card declined"); }
    @Override protected void afterPayment(Ticket t, long fee) { trace.add("should never run"); }
}

/** The same skeleton with the varying parts passed in. Two axes -> 2 + 2 small parts, 1 class, no subclassing. */
final class ConfigurableExit {
    final List<String> trace = new ArrayList<>();
    private final ToLongFunction<Ticket> feeRule;
    private final LongConsumer collector;

    ConfigurableExit(ToLongFunction<Ticket> feeRule, LongConsumer collector) {
        this.feeRule = feeRule;
        this.collector = collector;
    }

    Receipt process(Ticket ticket) {
        long fee = feeRule.applyAsLong(ticket);
        collector.accept(fee);
        trace.add("gate opens");
        return new Receipt(ticket.plate(), fee);
    }
}

/** Pitfall 4: the base constructor calls an overridable method. */
abstract class Base {
    final List<String> log = new ArrayList<>();                 // initialised before Base's constructor body runs

    protected Base() { init(); }                                // dispatches to the SUBCLASS, which is not built yet
    protected abstract void init();
}

final class Sub extends Base {
    private String label = "ready";                             // assigned only AFTER Base() returns

    @Override protected void init() { log.add("label=" + label); }
    String label() { return label; }
}

public class Main {
    static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    public static void main(String[] args) {
        Ticket ninetyMinutes = new Ticket("KA-01", 90);

        // ---- the template fixes the order; subclasses fill the steps ----
        HourlyCash cash = new HourlyCash();
        Receipt r = cash.process(ninetyMinutes);
        check(r.feeCents() == 400, "hourly: 90 min = 2 hours = 400");
        check(cash.trace.equals(List.of("validated", "cash 400", "gate opens")), "step order is fixed by the base class");

        // ---- failure policy lives once, in the template ----
        HourlyCard smsDown = new HourlyCard(true);
        smsDown.process(ninetyMinutes);
        check(smsDown.trace.equals(List.of("validated", "card 400", "hook failed: sms vendor down", "gate opens")),
                "a failing hook is recorded and the gate still opens");

        HourlyCard smsUp = new HourlyCard(false);
        smsUp.process(ninetyMinutes);
        check(smsUp.trace.equals(List.of("validated", "card 400", "sms receipt", "gate opens")), "hook ran");

        RefusingCollector declined = new RefusingCollector();
        boolean threw = false;
        try { declined.process(ninetyMinutes); } catch (IllegalStateException e) { threw = true; }
        check(threw, "a failing mandatory step aborts the flow");
        check(declined.trace.equals(List.of("validated")), "the gate did not open and the hook did not run");

        boolean rejected = false;
        try { new FlatCash().process(new Ticket("KA-02", -5)); } catch (IllegalArgumentException e) { rejected = true; }
        check(rejected, "the invariant step cannot be skipped by a subclass");

        // ---- two axes: four subclasses with duplicated bodies, versus 2 + 2 parts ----
        check(new FlatCash().process(ninetyMinutes).feeCents() == 500, "FlatCash");
        check(new FlatCard().process(ninetyMinutes).feeCents() == 500, "FlatCard");
        // (HourlyCash, HourlyCard, FlatCash, FlatCard above: 4 classes, and `collect` is written twice per method.)

        ToLongFunction<Ticket> hourly = t -> (t.minutes() + 59) / 60 * 200;
        ToLongFunction<Ticket> flat = t -> 500;
        List<String> paid = new ArrayList<>();
        LongConsumer cashPart = fee -> paid.add("cash " + fee);
        LongConsumer cardPart = fee -> paid.add("card " + fee);
        check(new ConfigurableExit(hourly, cashPart).process(ninetyMinutes).feeCents() == 400, "hourly + cash");
        check(new ConfigurableExit(hourly, cardPart).process(ninetyMinutes).feeCents() == 400, "hourly + card");
        check(new ConfigurableExit(flat, cashPart).process(ninetyMinutes).feeCents() == 500, "flat + cash");
        check(new ConfigurableExit(flat, cardPart).process(ninetyMinutes).feeCents() == 500, "flat + card");
        check(paid.equals(List.of("cash 400", "card 400", "cash 500", "card 500")), "4 combinations from 4 parts, 0 subclasses");

        // ---- pitfall 4: constructor calls an overridable method ----
        Sub sub = new Sub();
        check(sub.log.equals(List.of("label=null")), "init() ran inside Base() and saw label == null");
        check(sub.label().equals("ready"), "the field is set only after the base constructor returned");

        System.out.println("06_template_method: all checks passed");
    }
}
