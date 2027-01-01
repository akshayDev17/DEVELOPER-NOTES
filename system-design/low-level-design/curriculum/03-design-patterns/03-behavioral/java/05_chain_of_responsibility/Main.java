/*
 * CHAIN OF RESPONSIBILITY: a request passes along a line of handlers. Each one either deals with
 * it, passes it on, or both. The sender knows only the first link.
 *
 * Two shapes, both common:
 *   A  "take your share, pass the rest"  ATM cash dispenser (100 -> 50 -> 20 notes)
 *   B  "wrap the rest"                   gate middleware (audit -> blacklist -> capacity -> ticket)
 *
 * Pitfalls reproduced below, each with a check:
 *   1. the request falls off the end and is silently treated as handled
 *   2. a greedy chain can fail on an amount that IS payable (60 with notes 100/50/20)
 *   3. order is behaviour: the same links in another order log different things
 *   4. a speculative search must not mutate shared state (stock), so the chain is pure and the
 *      ATM commits the plan afterwards
 *
 * Run:  javac -Xlint:all -d out Main.java && java -cp out Main
 */
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.IntSupplier;

// ======================= A. ATM cash dispenser =======================

/** note value -> count. A plan, not an effect: building one changes nothing. */
interface Dispenser {
    Optional<Map<Integer, Integer>> dispense(int amount);

    /** Explicit end of chain: only "nothing left to pay" counts as success. */
    Dispenser END = amount -> amount == 0 ? Optional.of(new LinkedHashMap<>()) : Optional.empty();
}

/** The classic first version. `next` may be null, and then leftovers vanish. */
final class NaiveNoteHandler implements Dispenser {
    private final int note, stock;
    private final Dispenser next;                                   // null at the end: the bug

    NaiveNoteHandler(int note, int stock, Dispenser next) { this.note = note; this.stock = stock; this.next = next; }

    public Optional<Map<Integer, Integer>> dispense(int amount) {
        int count = Math.min(stock, amount / note);
        Map<Integer, Integer> plan = next == null ? new LinkedHashMap<>() : next.dispense(amount - count * note).orElse(null);
        if (plan == null) return Optional.empty();
        if (count > 0) plan.put(note, count);
        return Optional.of(plan);                                   // at the end: leftover amount is ignored
    }
}

/** Take as many of my note as I can, pass the rest on. Fails if the rest cannot be paid. */
final class GreedyNoteHandler implements Dispenser {
    private final int note, stock;
    private final Dispenser next;

    GreedyNoteHandler(int note, int stock, Dispenser next) { this.note = note; this.stock = stock; this.next = next; }

    public Optional<Map<Integer, Integer>> dispense(int amount) {
        int count = Math.min(stock, amount / note);
        return next.dispense(amount - count * note).map(rest -> with(note, count, rest));
    }

    static Map<Integer, Integer> with(int note, int count, Map<Integer, Integer> rest) {
        Map<Integer, Integer> plan = new LinkedHashMap<>();
        if (count > 0) plan.put(note, count);
        plan.putAll(rest);
        return plan;
    }
}

/** Same chain shape, but a handler may take FEWER notes if the rest of the chain cannot finish. */
final class BacktrackingNoteHandler implements Dispenser {
    private final int note, stock;
    private final Dispenser next;

    BacktrackingNoteHandler(int note, int stock, Dispenser next) { this.note = note; this.stock = stock; this.next = next; }

    public Optional<Map<Integer, Integer>> dispense(int amount) {
        for (int count = Math.min(stock, amount / note); count >= 0; count--) {
            Optional<Map<Integer, Integer>> rest = next.dispense(amount - count * note);
            if (rest.isPresent()) return Optional.of(GreedyNoteHandler.with(note, count, rest.get()));
        }
        return Optional.empty();
    }
}

/** Owns the stock. Builds a fresh, pure chain per request, then commits the plan only on success. */
final class Atm {
    private final Map<Integer, Integer> stock = new LinkedHashMap<>();   // note -> how many left, in chain order
    private final boolean backtracking;

    Atm(boolean backtracking, Map<Integer, Integer> stock) { this.backtracking = backtracking; this.stock.putAll(stock); }

    Optional<Map<Integer, Integer>> withdraw(int amount) {
        Dispenser chain = Dispenser.END;
        List<Map.Entry<Integer, Integer>> entries = new ArrayList<>(stock.entrySet());
        for (int i = entries.size() - 1; i >= 0; i--) {                 // build from the tail so each link gets its `next`
            int note = entries.get(i).getKey(), left = entries.get(i).getValue();
            chain = backtracking ? new BacktrackingNoteHandler(note, left, chain) : new GreedyNoteHandler(note, left, chain);
        }
        Optional<Map<Integer, Integer>> plan = chain.dispense(amount);
        plan.ifPresent(p -> p.forEach((note, count) -> stock.merge(note, -count, Integer::sum)));
        return plan;
    }

    int left(int note) { return stock.get(note); }
}

// ======================= B. gate middleware =======================

record GateRequest(String plate) { }
record GateResponse(boolean allowed, String reason) { }

interface Gate { GateResponse handle(GateRequest request); }

/** A link that decides whether, and when, to call the rest. */
interface GateMiddleware { GateResponse handle(GateRequest request, Gate next); }

final class Pipeline {
    /** Folds the list into one Gate. The caller sees a single Gate and not the links. */
    static Gate of(List<GateMiddleware> links, Gate terminal) {
        Gate gate = terminal;
        for (int i = links.size() - 1; i >= 0; i--) {
            GateMiddleware link = links.get(i);
            Gate next = gate;
            gate = request -> link.handle(request, next);
        }
        return gate;
    }
}

final class AuditLog implements GateMiddleware {
    final List<String> lines = new ArrayList<>();

    public GateResponse handle(GateRequest r, Gate next) {
        GateResponse response = next.handle(r);                      // wraps: it sees the outcome too
        lines.add(r.plate() + " -> " + (response.allowed() ? "OK" : response.reason()));
        return response;
    }
}

record Blacklist(Set<String> banned) implements GateMiddleware {
    public GateResponse handle(GateRequest r, Gate next) {
        if (banned.contains(r.plate())) return new GateResponse(false, "banned");   // short-circuit: next is NOT called
        return next.handle(r);
    }
}

record CapacityCheck(IntSupplier freeSpots) implements GateMiddleware {
    public GateResponse handle(GateRequest r, Gate next) {
        if (freeSpots.getAsInt() <= 0) return new GateResponse(false, "lot full");
        return next.handle(r);
    }
}

public class Main {
    static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    public static void main(String[] args) {
        // ---- A. pitfall 1: falling off the end ----
        Dispenser naive = new NaiveNoteHandler(100, 10, new NaiveNoteHandler(50, 10, new NaiveNoteHandler(20, 10, null)));
        Optional<Map<Integer, Integer>> wrong = naive.dispense(65);   // 65 is not payable with 100/50/20 at all
        check(wrong.isPresent() && wrong.get().equals(Map.of(50, 1)),
                "naive chain 'succeeds' for 65 by handing out only 50: 15 vanished (bug reproduced)");

        Dispenser explicitEnd = new GreedyNoteHandler(100, 10, new GreedyNoteHandler(50, 10, new GreedyNoteHandler(20, 10, Dispenser.END)));
        check(explicitEnd.dispense(65).isEmpty(), "explicit END: 65 is refused, not under-paid");

        // ---- A. happy path ----
        Map<Integer, Integer> full = new LinkedHashMap<>();
        full.put(100, 10);
        full.put(50, 10);
        full.put(20, 10);

        Atm greedy = new Atm(false, full);
        check(greedy.withdraw(270).orElseThrow().equals(Map.of(100, 2, 50, 1, 20, 1)), "270 = 2x100 + 50 + 20");
        check(greedy.left(100) == 8, "stock committed after success");

        // ---- A. pitfall 2: greedy refuses an amount that is payable ----
        check(greedy.withdraw(60).isEmpty(), "greedy: 100 skipped, 50 taken, 10 left over -> refused");
        check(greedy.left(50) == 9 && greedy.left(20) == 9, "a refused request leaves the stock untouched");

        Atm search = new Atm(true, full);
        check(search.withdraw(60).orElseThrow().equals(Map.of(20, 3)), "backtracking: 60 = 3 x 20");
        check(search.left(20) == 7 && search.left(50) == 10, "backtracking commits only the winning plan");
        check(search.withdraw(65).isEmpty(), "backtracking still refuses what truly cannot be paid");

        // stock limits matter too: only two 20s left, so 60 cannot be 3 x 20
        Map<Integer, Integer> lowStock = new LinkedHashMap<>();
        lowStock.put(100, 0);
        lowStock.put(50, 0);
        lowStock.put(20, 2);
        check(new Atm(true, lowStock).withdraw(60).isEmpty(), "2 x 20 cannot make 60");

        // ---- B. middleware ----
        int[] free = {1};
        int[] issued = {0};
        Gate issue = r -> { issued[0]++; free[0]--; return new GateResponse(true, "ticket"); };

        AuditLog auditFirst = new AuditLog();
        Gate gate1 = Pipeline.of(List.of(auditFirst, new Blacklist(Set.of("BAD-1")), new CapacityCheck(() -> free[0])), issue);
        check(gate1.handle(new GateRequest("KA-01")).allowed(), "first car gets a ticket");
        check(gate1.handle(new GateRequest("KA-02")).reason().equals("lot full"), "capacity link short-circuits");
        check(gate1.handle(new GateRequest("BAD-1")).reason().equals("banned"), "blacklist link short-circuits");
        check(issued[0] == 1, "the terminal ran once: short-circuited requests never reach it");
        check(auditFirst.lines.equals(List.of("KA-01 -> OK", "KA-02 -> lot full", "BAD-1 -> banned")),
                "audit FIRST sees every request, including rejected ones");

        // ---- B. pitfall 3: same links, different order ----
        AuditLog auditSecond = new AuditLog();
        Gate gate2 = Pipeline.of(List.of(new Blacklist(Set.of("BAD-1")), auditSecond, new CapacityCheck(() -> free[0])), issue);
        gate2.handle(new GateRequest("BAD-1"));
        check(auditSecond.lines.isEmpty(), "audit AFTER blacklist never sees banned plates: order is behaviour");

        // a link can act around the rest: this is what a plain `for (check : checks)` loop cannot do
        List<String> trace = new ArrayList<>();
        GateMiddleware timing = (r, next) -> {
            trace.add("before " + r.plate());
            try {
                return next.handle(r);
            } finally {
                trace.add("after " + r.plate());
            }
        };
        Gate boom = r -> { throw new IllegalStateException("printer jam"); };
        boolean threw = false;
        try { Pipeline.of(List.of(timing), boom).handle(new GateRequest("KA-09")); } catch (IllegalStateException e) { threw = true; }
        check(threw && trace.equals(List.of("before KA-09", "after KA-09")), "a wrapping link still runs its 'after' when a later link throws");

        System.out.println("05_chain_of_responsibility: all checks passed");
    }
}
