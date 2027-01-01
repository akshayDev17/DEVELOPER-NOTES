/*
 * ConcurrentHashMap: every single call is atomic; a SEQUENCE of calls is not.
 *
 * Before: if (!map.containsKey(spot)) map.put(spot, ticket)   -> two gates both pass the check.
 * After:  map.putIfAbsent(spot, ticket) == null               -> check and insert are one step.
 *
 * "Before" parts are races: they REPORT what this run observed (numbers vary; a run may show 0).
 * "After" parts are ASSERTED: they must hold on every run, because they do not depend on timing.
 *
 * Run:  javac -Xlint:all -d out Main.java && java -cp out Main
 */
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicIntegerArray;

public class Main {
    static final int GATES = 4;
    // The start line spins, so it needs spare cores; on a small machine run fewer rounds.
    static final int ROUNDS = Runtime.getRuntime().availableProcessors() > GATES ? 20_000 : 1_000;

    record Ticket(int id, String gate) {}

    interface RoundBody { void run(int round, int worker) throws Exception; }

    static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    static ExecutorService daemonPool(int threads) {
        return Executors.newFixedThreadPool(threads, r -> {
            Thread t = new Thread(r);
            t.setDaemon(true);   // a stuck worker can never keep the JVM alive
            return t;
        });
    }

    /** Every worker runs body(round, worker) in every round, released together at the start of each round. */
    static void raceRounds(int workers, int rounds, RoundBody body) throws Exception {
        AtomicInteger arrived = new AtomicInteger();
        ExecutorService pool = daemonPool(workers);
        try {
            List<Future<Void>> futures = new ArrayList<>();
            for (int w = 0; w < workers; w++) {
                final int worker = w;
                Callable<Void> task = () -> {
                    for (int r = 0; r < rounds; r++) {
                        arrived.incrementAndGet();
                        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
                        while (arrived.get() < (r + 1) * workers) {          // spin: the start line
                            if (System.nanoTime() > deadline) throw new IllegalStateException("start line timed out");
                            Thread.onSpinWait();
                        }
                        body.run(r, worker);
                    }
                    return null;
                };
                futures.add(pool.submit(task));
            }
            for (Future<Void> f : futures) f.get(60, TimeUnit.SECONDS);
        } finally {
            pool.shutdownNow();
        }
    }

    // ---------------------------------------------------------------- A: check-then-act on a spot

    /** BEFORE. Each call is thread-safe; the pair is not. */
    static boolean claimBroken(Map<String, Ticket> spotToTicket, String spot, Ticket ticket) {
        if (!spotToTicket.containsKey(spot)) {   // (1) check
            spotToTicket.put(spot, ticket);      // (2) act: another gate can run (1) and (2) in between
            return true;
        }
        return false;
    }

    /** AFTER. putIfAbsent returns the previous value, so null means "I inserted it". */
    static boolean claim(ConcurrentMap<String, Ticket> spotToTicket, String spot, Ticket ticket) {
        return spotToTicket.putIfAbsent(spot, ticket) == null;
    }

    /** Returns {spots that got more than one ticket, tickets issued}. */
    static int[] claimRace(boolean atomic, int rounds) throws Exception {
        ConcurrentMap<String, Ticket> spotToTicket = new ConcurrentHashMap<>();
        AtomicIntegerArray winners = new AtomicIntegerArray(rounds);
        AtomicInteger ticketIds = new AtomicInteger();
        raceRounds(GATES, rounds, (round, gate) -> {
            Ticket ticket = new Ticket(ticketIds.incrementAndGet(), "gate-" + gate);
            String spot = "S" + round;
            boolean won = atomic ? claim(spotToTicket, spot, ticket) : claimBroken(spotToTicket, spot, ticket);
            if (won) winners.incrementAndGet(round);
        });
        int doubleClaimed = 0, issued = 0;
        for (int r = 0; r < rounds; r++) {
            issued += winners.get(r);
            if (winners.get(r) > 1) doubleClaimed++;
            if (atomic) check(winners.get(r) == 1, "after: spot S" + r + " must have exactly one winner, had " + winners.get(r));
        }
        check(spotToTicket.size() == rounds, "every spot has exactly one entry in the map");
        return new int[] {doubleClaimed, issued};
    }

    // ---------------------------------------------------------------- B: read-modify-write counter

    /** Counts vehicles of one type. Returns the final count; the right answer is threads * perThread. */
    static int countRace(boolean atomic, int threads, int perThread) throws Exception {
        ConcurrentMap<String, Integer> parkedByType = new ConcurrentHashMap<>();
        raceRounds(threads, 1, (round, worker) -> {
            for (int i = 0; i < perThread; i++) {
                if (atomic) {
                    parkedByType.merge("CAR", 1, Integer::sum);                       // AFTER
                } else {
                    Integer current = parkedByType.get("CAR");                        // BEFORE: read ...
                    parkedByType.put("CAR", current == null ? 1 : current + 1);       // ... modify, write
                }
            }
        });
        return parkedByType.get("CAR");
    }

    // ---------------------------------------------------------------- C: putIfAbsent vs computeIfAbsent

    static Ticket build(AtomicInteger constructions, int worker) {
        constructions.incrementAndGet();   // stands for "expensive to create"
        return new Ticket(worker, "gate-" + worker);
    }

    // ---------------------------------------------------------------- E: two maps, one invariant

    /** Returns how many times the checker saw a ticket in one map but not yet in the other. */
    static int twoMapRace(boolean locked, int rounds) throws Exception {
        ConcurrentMap<String, Ticket> spotToTicket = new ConcurrentHashMap<>();
        ConcurrentMap<Integer, String> ticketToSpot = new ConcurrentHashMap<>();
        Object lock = new Object();
        AtomicInteger violations = new AtomicInteger();
        raceRounds(2, rounds, (round, worker) -> {
            String spot = "S" + round;
            if (worker == 0) {                                   // the gate: parks the car
                Ticket ticket = new Ticket(round, "gate-0");
                if (locked) {
                    synchronized (lock) {
                        spotToTicket.putIfAbsent(spot, ticket);
                        ticketToSpot.put(ticket.id(), spot);
                    }
                } else {
                    spotToTicket.putIfAbsent(spot, ticket);      // each call is atomic ...
                    ticketToSpot.put(ticket.id(), spot);         // ... but a reader can look between them
                }
            } else {                                             // the display board: checks the invariant
                long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
                while (spotToTicket.get(spot) == null) {
                    if (System.nanoTime() > deadline) throw new IllegalStateException("gate never parked " + spot);
                    Thread.onSpinWait();
                }
                if (locked) {
                    synchronized (lock) { if (!consistent(spotToTicket, ticketToSpot, spot)) violations.incrementAndGet(); }
                } else if (!consistent(spotToTicket, ticketToSpot, spot)) {
                    violations.incrementAndGet();
                }
            }
        });
        return violations.get();
    }

    static boolean consistent(Map<String, Ticket> spotToTicket, Map<Integer, String> ticketToSpot, String spot) {
        Ticket ticket = spotToTicket.get(spot);
        return ticket == null || spot.equals(ticketToSpot.get(ticket.id()));
    }

    // ---------------------------------------------------------------- F: mutating the map inside compute

    static ConcurrentHashMap<Integer, Long> memo = new ConcurrentHashMap<>();

    static long fib(int n) {
        if (n < 2) return n;
        return memo.computeIfAbsent(n, k -> fib(k - 1) + fib(k - 2));   // the function updates the same map
    }

    /** Runs fib(n) on a daemon thread with a timeout, so a hang is reported and never blocks the run. */
    static String fibOutcome(int n) throws InterruptedException {
        memo = new ConcurrentHashMap<>();
        String[] outcome = new String[1];
        Thread t = new Thread(() -> {
            try { outcome[0] = "ok, fib = " + fib(n); } catch (RuntimeException e) { outcome[0] = e.toString(); }
        });
        t.setDaemon(true);
        t.start();
        t.join(2000);
        return t.isAlive() ? "still running after 2 s (treated as a hang)" : outcome[0];
    }

    public static void main(String[] args) throws Exception {
        // ---- A: the double allocation
        int rounds = ROUNDS;
        int[] broken = claimRace(false, rounds);
        System.out.printf("A before: %d spots, %d gates: %d spots got MORE THAN ONE ticket, %d tickets issued for %d spots%n",
                rounds, GATES, broken[0], broken[1], rounds);
        int[] fixed = claimRace(true, rounds);          // asserts exactly one winner per spot inside
        check(fixed[0] == 0 && fixed[1] == rounds, "after: one ticket per spot");
        System.out.printf("A after:  %d spots, %d gates: 0 double allocations, %d tickets issued (asserted)%n", rounds, GATES, fixed[1]);

        // ---- B: lost updates
        int threads = 8, perThread = 50_000;
        int lost = countRace(false, threads, perThread);
        System.out.printf("B before: get-then-put counter = %d, expected %d (lost %d)%n", lost, threads * perThread, threads * perThread - lost);
        check(countRace(true, threads, perThread) == threads * perThread, "after: merge never loses an update");
        System.out.printf("B after:  merge counter = %d (asserted)%n", threads * perThread);

        // ---- C: when is the value built?
        AtomicInteger builtEagerly = new AtomicInteger();
        ConcurrentMap<String, Ticket> eager = new ConcurrentHashMap<>();
        raceRounds(GATES, 1, (round, gate) -> eager.putIfAbsent("L2-17", build(builtEagerly, gate)));
        check(builtEagerly.get() == GATES, "putIfAbsent: the argument is built by every caller before the call");

        AtomicInteger builtLazily = new AtomicInteger();
        ConcurrentMap<String, Ticket> lazy = new ConcurrentHashMap<>();
        raceRounds(GATES, 1, (round, gate) -> lazy.computeIfAbsent("L2-17", spot -> build(builtLazily, gate)));
        check(builtLazily.get() == 1, "computeIfAbsent: the function runs once, for the winner only");
        System.out.printf("C: %d gates, one spot: putIfAbsent built %d tickets (%d thrown away), computeIfAbsent built %d (asserted)%n",
                GATES, builtEagerly.get(), builtEagerly.get() - 1, builtLazily.get());

        // ---- D: conditional remove protects against a stale holder
        ConcurrentMap<String, Ticket> lot = new ConcurrentHashMap<>();
        Ticket first = new Ticket(1, "gate-0"), second = new Ticket(2, "gate-1");
        check(claim(lot, "L2-17", first), "first claims L2-17");
        check(lot.remove("L2-17", first), "first leaves");
        check(claim(lot, "L2-17", second), "second claims the freed spot");
        check(!lot.remove("L2-17", first), "stale ticket: remove(spot, ticket) refuses");
        check(lot.get("L2-17") == second, "the spot still belongs to the second car");
        lot.remove("L2-17");   // the one-argument remove would have evicted the second car
        check(lot.isEmpty(), "unconditional remove evicts whoever is there");
        System.out.println("D: remove(spot, ticket) refused a stale release; remove(spot) would have evicted the new car (asserted)");

        // ---- E: per-key atomic is not per-map atomic
        int twoMapRounds = ROUNDS;
        int torn = twoMapRace(false, twoMapRounds);
        System.out.printf("E before: two ConcurrentHashMaps, %d parks: board saw a half-updated state %d times%n", twoMapRounds, torn);
        check(twoMapRace(true, twoMapRounds) == 0, "after: one lock around both maps (writer and reader)");
        System.out.printf("E after:  one lock owns the invariant: 0 half-updated states (asserted)%n");

        // ---- F: the mapping function must not touch the map
        for (int n : new int[] {10, 16, 30}) {
            System.out.printf("F: memoised fib(%d) via computeIfAbsent: %s%n", n, fibOutcome(n));
        }

        System.out.println("01_concurrent_hash_map: all checks passed");
        System.exit(0);   // F may leave a daemon thread behind; do not wait for it
    }
}
