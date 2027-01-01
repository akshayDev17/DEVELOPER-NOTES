/*
 * STATE: the same object behaves differently depending on where it is in its lifecycle, and the
 * object itself moves between phases. Each phase becomes a class (one COLUMN of the
 * state x operation table); the context forwards every call to the current one.
 *
 * Full worked State implementation for a parking SPOT (reserve / park / expire / charge, with a
 * transition audit log): ../../../00-oop-foundations/java/examples/05_parking_spot_lifecycle/Main.java
 * This file uses the parking TICKET (ISSUED -> PAID -> EXITED, or LOST) to compare three
 * designs against the SAME scenario, and to show how State differs from Strategy.
 *
 *   A  enum + switch in every operation   (state x operation table smeared across methods)
 *   B  State pattern                       (one class per state)
 *   C  transition table                    (enum + map; fine while states differ only in
 *                                           which transitions are allowed)
 *
 * The rule that separates C from B: in LOST, pay() needs the penalty fee; in ISSUED any
 * positive amount will do. That is state-specific BEHAVIOUR, not just an allowed transition,
 * and C has to smuggle it back in as an `if (status == LOST)`.
 *
 * Run:  javac -Xlint:all -d out Main.java && java -cp out Main
 */
import java.util.EnumMap;
import java.util.Map;
import java.util.function.Supplier;

enum Status { ISSUED, PAID, EXITED, LOST }

class IllegalTransition extends RuntimeException {
    private static final long serialVersionUID = 1L;

    IllegalTransition(String op, Status status) { super(op + " not allowed in " + status); }
    IllegalTransition(String op, Status status, String why) { super(op + " not allowed in " + status + " (" + why + ")"); }
}

interface TicketLifecycle {
    long LOST_FEE_CENTS = 2000;

    void pay(long cents);
    void exit();
    void reportLost();
    Status status();
}

/** A: enum + switch. Four statuses x three operations, spread over three methods. */
final class TicketWithSwitch implements TicketLifecycle {
    private Status status = Status.ISSUED;

    public void pay(long cents) {
        switch (status) {
            case ISSUED:
                if (cents <= 0) throw new IllegalTransition("pay", status, "amount must be positive");
                status = Status.PAID;
                break;
            case LOST:
                if (cents < LOST_FEE_CENTS) throw new IllegalTransition("pay", status, "lost-ticket fee is " + LOST_FEE_CENTS);
                status = Status.PAID;
                break;
            default:
                throw new IllegalTransition("pay", status);   // a NEW status silently lands here
        }
    }

    public void exit() {
        if (status != Status.PAID) throw new IllegalTransition("exit", status);
        status = Status.EXITED;
    }

    public void reportLost() {
        if (status != Status.ISSUED) throw new IllegalTransition("reportLost", status);
        status = Status.LOST;
    }

    public Status status() { return status; }
}

/** B: State pattern. Every operation defaults to "not allowed"; a state overrides only what it allows. */
interface TicketState {
    Status status();

    default TicketState pay(long cents) { throw new IllegalTransition("pay", status()); }
    default TicketState exit() { throw new IllegalTransition("exit", status()); }
    default TicketState reportLost() { throw new IllegalTransition("reportLost", status()); }
}

final class IssuedState implements TicketState {
    static final IssuedState INSTANCE = new IssuedState();        // no per-ticket data: one shared instance
    public Status status() { return Status.ISSUED; }

    @Override public TicketState pay(long cents) {
        if (cents <= 0) throw new IllegalTransition("pay", status(), "amount must be positive");
        return PaidState.INSTANCE;                                // the state names its successor
    }
    @Override public TicketState reportLost() { return LostState.INSTANCE; }
}

final class PaidState implements TicketState {
    static final PaidState INSTANCE = new PaidState();
    public Status status() { return Status.PAID; }

    @Override public TicketState exit() { return ExitedState.INSTANCE; }
}

final class LostState implements TicketState {
    static final LostState INSTANCE = new LostState();
    public Status status() { return Status.LOST; }

    @Override public TicketState pay(long cents) {
        if (cents < TicketLifecycle.LOST_FEE_CENTS) {
            throw new IllegalTransition("pay", status(), "lost-ticket fee is " + TicketLifecycle.LOST_FEE_CENTS);
        }
        return PaidState.INSTANCE;
    }
}

final class ExitedState implements TicketState {
    static final ExitedState INSTANCE = new ExitedState();
    public Status status() { return Status.EXITED; }               // terminal: everything stays illegal
}

/** Context for B. Note: there is NO public way to set the state; only operations move it. */
final class TicketWithStates implements TicketLifecycle {
    interface FeeRule { long feeCents(long minutes); }             // a Strategy held next to the state, for the contrast

    private TicketState state = IssuedState.INSTANCE;
    private FeeRule feeRule;

    TicketWithStates(FeeRule feeRule) { this.feeRule = feeRule; }

    public void pay(long cents) { state = state.pay(cents); }
    public void exit() { state = state.exit(); }
    public void reportLost() { state = state.reportLost(); }
    public Status status() { return state.status(); }

    void setFeeRule(FeeRule rule) { this.feeRule = rule; }         // Strategy: the CLIENT replaces it, on purpose
    FeeRule feeRule() { return feeRule; }
    TicketState currentState() { return state; }
    long feeFor(long minutes) { return feeRule.feeCents(minutes); }
}

/** C: transition table. Which transitions exist is data; behaviour that varies per state is not. */
final class TicketWithTable implements TicketLifecycle {
    private enum Event { PAY, EXIT, REPORT_LOST }

    private static final Map<Status, Map<Event, Status>> NEXT = new EnumMap<>(Status.class);
    static {
        NEXT.put(Status.ISSUED, Map.of(Event.PAY, Status.PAID, Event.REPORT_LOST, Status.LOST));
        NEXT.put(Status.PAID, Map.of(Event.EXIT, Status.EXITED));
        NEXT.put(Status.LOST, Map.of(Event.PAY, Status.PAID));
        NEXT.put(Status.EXITED, Map.of());
    }

    private Status status = Status.ISSUED;

    private void fire(Event event, String op, long cents) {
        Status next = NEXT.get(status).get(event);
        if (next == null) throw new IllegalTransition(op, status);
        // The table cannot express this. It is the `if (status == ...)` coming back:
        if (event == Event.PAY && status == Status.ISSUED && cents <= 0) throw new IllegalTransition(op, status, "amount must be positive");
        if (event == Event.PAY && status == Status.LOST && cents < LOST_FEE_CENTS) throw new IllegalTransition(op, status, "lost-ticket fee is " + LOST_FEE_CENTS);
        status = next;
    }

    public void pay(long cents) { fire(Event.PAY, "pay", cents); }
    public void exit() { fire(Event.EXIT, "exit", 0); }
    public void reportLost() { fire(Event.REPORT_LOST, "reportLost", 0); }
    public Status status() { return status; }
}

public class Main {
    static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    static String errorOf(Runnable action) {
        try {
            action.run();
        } catch (IllegalTransition e) {
            return e.getMessage();
        }
        throw new AssertionError("expected IllegalTransition");
    }

    /** The same scenario against any implementation. */
    static void runScenario(String label, Supplier<TicketLifecycle> factory) {
        // happy path
        TicketLifecycle t = factory.get();
        check(t.status() == Status.ISSUED, label + ": starts ISSUED");
        check(errorOf(t::exit).equals("exit not allowed in ISSUED"), label + ": cannot exit before paying");
        t.pay(300);
        check(t.status() == Status.PAID, label + ": paid");
        check(errorOf(() -> t.pay(300)).equals("pay not allowed in PAID"), label + ": no double payment");
        t.exit();
        check(t.status() == Status.EXITED, label + ": exited");
        check(errorOf(t::exit).equals("exit not allowed in EXITED"), label + ": terminal");
        check(errorOf(t::reportLost).equals("reportLost not allowed in EXITED"), label + ": terminal");

        // lost path: pay() behaves differently in LOST than in ISSUED
        TicketLifecycle lost = factory.get();
        check(errorOf(() -> lost.pay(0)).contains("amount must be positive"), label + ": ISSUED rejects 0");
        lost.reportLost();
        check(lost.status() == Status.LOST, label + ": lost");
        check(errorOf(() -> lost.pay(300)).contains("lost-ticket fee is 2000"), label + ": LOST needs the penalty, 300 is not enough");
        lost.pay(2000);
        check(lost.status() == Status.PAID, label + ": penalty accepted");
        check(errorOf(lost::reportLost).equals("reportLost not allowed in PAID"), label + ": cannot lose a paid ticket");
        lost.exit();
        check(lost.status() == Status.EXITED, label + ": exited after penalty");
    }

    public static void main(String[] args) {
        TicketWithStates.FeeRule hourly = minutes -> (minutes + 59) / 60 * 200;

        runScenario("A switch", TicketWithSwitch::new);
        runScenario("B state ", () -> new TicketWithStates(hourly));
        runScenario("C table ", TicketWithTable::new);

        // ---- Strategy vs State: identical shape, different owner of the change ----
        TicketWithStates ticket = new TicketWithStates(hourly);
        TicketState stateBefore = ticket.currentState();
        TicketWithStates.FeeRule ruleBefore = ticket.feeRule();
        ticket.pay(300);
        ticket.exit();
        check(ticket.currentState() != stateBefore, "State: the held object changed as a SIDE EFFECT of operations");
        check(ticket.feeRule() == ruleBefore, "Strategy: the held object did not change; nothing the client did asked for it");
        check(ticket.feeFor(90) == 400, "strategy still computes");
        ticket.setFeeRule(minutes -> 0);                          // only a deliberate client call replaces a strategy
        check(ticket.feeRule() != ruleBefore && ticket.feeFor(90) == 0, "Strategy: replaced only by an explicit set");

        // States know each other (Issued names Paid); strategies never name their siblings.
        check(IssuedState.INSTANCE.pay(300) == PaidState.INSTANCE, "state objects name their successors");

        // stateless states are shared, so one instance serves every ticket
        check(new TicketWithStates(hourly).currentState() == new TicketWithStates(hourly).currentState(), "shared state instance");

        System.out.println("03_state: all checks passed");
    }
}
