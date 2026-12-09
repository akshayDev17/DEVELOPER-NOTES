/*
 * COMMAND: turn a request ("block spot A1", "set rate to 300") into an object. Once a request is
 * an object it can be stored, queued, logged, retried and undone.
 *
 * Before: the console edits the lot directly. Nothing remembers what was done, so there is no undo.
 * After:  Command{execute, undo}; History keeps two stacks (undo, redo); CommandQueue defers
 *         execution; MacroCommand groups steps and rolls back on failure.
 *
 * Pitfalls reproduced below, each with a check:
 *   1. capture the "before" value at EXECUTE time, not when the command is created
 *   2. a new command after an undo must clear the redo stack
 *   3. a queue that retries needs idempotent commands (absolute value, not "+10")
 *   4. one failing command must not kill the queue
 *   5. a macro that fails half-way must undo what it already did
 *
 * Run:  javac -Xlint:all -d out Main.java && java -cp out Main
 */
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Queue;
import java.util.Set;
import java.util.TreeSet;

/** The receiver: the thing commands act on. */
final class Lot {
    final Set<String> blocked = new TreeSet<>();
    int rateCents = 100;
}

interface Command {
    void execute();
    void undo();
    String describe();

    /** Command from two lambdas. A bare Runnable is the same idea without undo. */
    static Command of(String description, Runnable doIt, Runnable undoIt) {
        return new Command() {
            public void execute() { doIt.run(); }
            public void undo() { undoIt.run(); }
            public String describe() { return description; }
        };
    }
}

final class Before {
    /** Edits the lot directly: fine until someone asks "undo that". */
    static void setRate(Lot lot, int cents) { lot.rateCents = cents; }
}

final class SetRate implements Command {
    private final Lot lot;
    private final int newRate;
    private int previous;                      // captured when executed, never earlier

    SetRate(Lot lot, int newRate) { this.lot = lot; this.newRate = newRate; }

    public void execute() { previous = lot.rateCents; lot.rateCents = newRate; }
    public void undo() { lot.rateCents = previous; }
    public String describe() { return "set rate " + newRate; }
}

/** The bug: remembers the old value when the command is BUILT. Queued commands then restore stale values. */
final class SetRateStale implements Command {
    private final Lot lot;
    private final int newRate;
    private final int previous;

    SetRateStale(Lot lot, int newRate) { this.lot = lot; this.newRate = newRate; this.previous = lot.rateCents; }

    public void execute() { lot.rateCents = newRate; }
    public void undo() { lot.rateCents = previous; }
    public String describe() { return "set rate " + newRate + " (stale capture)"; }
}

/** Relative on purpose: "+delta" is NOT idempotent, so a retry applies it twice. */
final class RaiseRate implements Command {
    private final Lot lot;
    private final int delta;

    RaiseRate(Lot lot, int delta) { this.lot = lot; this.delta = delta; }

    public void execute() { lot.rateCents += delta; }
    public void undo() { lot.rateCents -= delta; }
    public String describe() { return "raise rate by " + delta; }
}

final class BlockSpot implements Command {
    private final Lot lot;
    private final String spot;
    private boolean wasAlreadyBlocked;

    BlockSpot(Lot lot, String spot) { this.lot = lot; this.spot = spot; }

    public void execute() { wasAlreadyBlocked = !lot.blocked.add(spot); }
    public void undo() { if (!wasAlreadyBlocked) lot.blocked.remove(spot); }   // undo only what execute actually did
    public String describe() { return "block " + spot; }
}

/** Invoker with two stacks. It knows nothing about lots, spots or rates. */
final class History {
    private final Deque<Command> undoStack = new ArrayDeque<>();
    private final Deque<Command> redoStack = new ArrayDeque<>();

    void run(Command c) {
        c.execute();
        undoStack.push(c);
        redoStack.clear();                      // history branched: the old "future" is gone
    }

    boolean undo() {
        if (undoStack.isEmpty()) return false;
        Command c = undoStack.pop();
        c.undo();
        redoStack.push(c);
        return true;
    }

    boolean redo() {
        if (redoStack.isEmpty()) return false;
        Command c = redoStack.pop();
        c.execute();                            // re-executes: captures "before" again, so redo-after-undo is exact
        undoStack.push(c);
        return true;
    }

    int undoDepth() { return undoStack.size(); }
    int redoDepth() { return redoStack.size(); }
}

/** Several commands as one undo step. If step k throws, steps 1..k-1 are undone before rethrowing. */
final class MacroCommand implements Command {
    private final String name;
    private final List<Command> steps;
    private int executed;

    MacroCommand(String name, List<Command> steps) { this.name = name; this.steps = List.copyOf(steps); }

    public void execute() {
        executed = 0;
        try {
            for (Command step : steps) {
                step.execute();
                executed++;
            }
        } catch (RuntimeException e) {
            undo();                             // roll back only the steps that ran
            throw e;
        }
    }

    public void undo() {
        for (int i = executed - 1; i >= 0; i--) steps.get(i).undo();   // reverse order
        executed = 0;
    }

    public String describe() { return name; }
}

/** Deferred execution: producers enqueue, a worker drains. A failure is recorded and the queue continues. */
final class CommandQueue {
    private final Queue<Command> pending = new ArrayDeque<>();
    final List<String> failures = new ArrayList<>();

    void submit(Command c) { pending.add(c); }

    int drain(History history) {
        int ok = 0;
        Command c;
        while ((c = pending.poll()) != null) {
            try {
                history.run(c);
                ok++;
            } catch (RuntimeException e) {
                failures.add(c.describe() + ": " + e.getMessage());
            }
        }
        return ok;
    }
}

public class Main {
    static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    public static void main(String[] args) {
        // ---- before: no way back ----
        Lot plain = new Lot();
        Before.setRate(plain, 300);
        check(plain.rateCents == 300, "before: edit works");         // ...and the old value is gone

        // ---- undo / redo ----
        Lot lot = new Lot();
        History history = new History();
        history.run(new SetRate(lot, 200));
        history.run(new BlockSpot(lot, "A1"));
        history.run(new SetRate(lot, 300));
        check(lot.rateCents == 300 && lot.blocked.equals(Set.of("A1")), "three commands applied");

        history.undo();
        check(lot.rateCents == 200, "undo restores the value from execute time");
        history.undo();
        check(lot.blocked.isEmpty(), "undo of block");
        history.redo();
        check(lot.blocked.equals(Set.of("A1")), "redo of block");

        history.run(new SetRate(lot, 999));                           // a new command after undo
        check(history.redoDepth() == 0, "new command clears redo: the old future is gone");
        check(!history.redo(), "nothing to redo");

        while (history.undo()) { /* drain */ }
        check(lot.rateCents == 100 && lot.blocked.isEmpty(), "undoing everything restores the starting state");
        check(!history.undo(), "undo on empty history is a no-op, not an exception");

        // undo only what execute did: blocking an already-blocked spot must not unblock it on undo
        Lot lot2 = new Lot();
        lot2.blocked.add("B1");
        Command block = new BlockSpot(lot2, "B1");
        block.execute();
        block.undo();
        check(lot2.blocked.contains("B1"), "undo did not remove a block it never made");

        // ---- pitfall 1: capture at execute time ----
        Lot l1 = new Lot();                                           // rate starts at 100
        List<Command> built = List.of(new SetRateStale(l1, 200), new SetRateStale(l1, 300));  // both built while rate == 100
        built.forEach(Command::execute);
        built.get(1).undo();
        check(l1.rateCents == 100, "stale capture: undo of the 2nd command jumps to 100, not to 200 (bug reproduced)");

        Lot l2 = new Lot();
        List<Command> right = List.of(new SetRate(l2, 200), new SetRate(l2, 300));
        right.forEach(Command::execute);
        right.get(1).undo();
        check(l2.rateCents == 200, "execute-time capture: undo of the 2nd command gives 200");

        // ---- queue: deferred execution, failure isolation, retry ----
        Lot l3 = new Lot();
        History h3 = new History();
        CommandQueue queue = new CommandQueue();
        queue.submit(new SetRate(l3, 150));
        queue.submit(Command.of("boom", () -> { throw new IllegalStateException("device offline"); }, () -> { }));
        queue.submit(new BlockSpot(l3, "C1"));
        check(l3.rateCents == 100, "submitted but not run yet: execution is deferred");
        check(queue.drain(h3) == 2, "two commands succeeded");
        check(queue.failures.equals(List.of("boom: device offline")), "failure recorded; the queue kept going");
        check(l3.rateCents == 150 && l3.blocked.contains("C1"), "later commands still ran");

        // retry: absolute commands are safe to repeat, relative ones are not
        Lot l4 = new Lot();
        Command absolute = new SetRate(l4, 150);
        absolute.execute();
        absolute.execute();                                           // "retry" after a lost acknowledgement
        check(l4.rateCents == 150, "retry of an absolute command is harmless");
        Lot l5 = new Lot();
        Command relative = new RaiseRate(l5, 50);
        relative.execute();
        relative.execute();
        check(l5.rateCents == 200, "retry of a relative command applies twice (100 + 50 + 50)");

        // ---- macro: all-or-nothing ----
        Lot l6 = new Lot();
        MacroCommand opening = new MacroCommand("open for the weekend", List.of(
                new SetRate(l6, 500), new BlockSpot(l6, "D1"), new BlockSpot(l6, "D2")));
        History h6 = new History();
        h6.run(opening);
        check(l6.rateCents == 500 && l6.blocked.size() == 2, "macro applied");
        h6.undo();
        check(l6.rateCents == 100 && l6.blocked.isEmpty(), "one undo reverts the whole macro, in reverse order");

        Lot l7 = new Lot();
        MacroCommand broken = new MacroCommand("half-failing", List.of(
                new SetRate(l7, 700), new BlockSpot(l7, "E1"),
                Command.of("fail", () -> { throw new IllegalStateException("gate stuck"); }, () -> { })));
        boolean threw = false;
        try { broken.execute(); } catch (IllegalStateException e) { threw = true; }
        check(threw, "the failure still propagates");
        check(l7.rateCents == 100 && l7.blocked.isEmpty(), "steps that ran were rolled back");

        // ---- Command.of: a lambda pair is a command, but the execute-time capture is now YOUR job ----
        Lot l8 = new Lot();
        History h8 = new History();
        int[] before = new int[1];                                    // holder: lambdas cannot assign a captured local
        h8.run(Command.of("rate 250",
                () -> { before[0] = l8.rateCents; l8.rateCents = 250; },
                () -> l8.rateCents = before[0]));
        check(l8.rateCents == 250, "lambda command executed");
        h8.undo();
        check(l8.rateCents == 100, "lambda command undone from the value captured at execute time");

        System.out.println("04_command: all checks passed");
    }
}
