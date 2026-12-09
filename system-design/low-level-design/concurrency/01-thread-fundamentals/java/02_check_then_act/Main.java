/*
 * Check-then-act: two gates race for the last parking spot.
 *
 *   if (spot is free)      <- CHECK
 *       assign the spot    <- ACT        (another gate can run between these two lines)
 *
 * Part A  array lot:  NaiveLot, HalfLockedLot (each step locked separately, still broken) vs SafeLot (one critical section).
 * Part B  map lot:    every call on ConcurrentHashMap is thread-safe, but containsKey + put is still two steps.
 *                     NaiveMapLot vs AtomicMapLot (putIfAbsent: one step, nothing to interleave).
 *
 * Two ways to look at each bug:
 *   STAGED   a latch forces both gates to finish the CHECK before either does the ACT. This is not luck:
 *            it proves the code ADMITS that interleaving, so the assertion is deterministic.
 *   NATURAL  no latch, no help: two gates race ROUNDS times for one spot. We only REPORT how often they both won.
 *
 * The fixed versions are asserted on both. Their guarantee holds for every interleaving.
 *
 * Run:  javac -Xlint:all -d out Main.java && java -cp out Main
 */
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.TimeUnit;
import java.util.function.IntFunction;

public class Main {
    // ---------- Part A: array of spots ----------

    /** BROKEN. Check and act are separate steps. {@code gap} is a test seam that runs between them. */
    static final class NaiveLot {
        private final String[] spots;                      // null = free
        NaiveLot(int n) { spots = new String[n]; }

        int tryPark(String plate, Runnable gap) {
            for (int i = 0; i < spots.length; i++) {
                if (spots[i] == null) {                    // CHECK
                    gap.run();
                    spots[i] = plate;                      // ACT
                    return i;
                }
            }
            return -1;
        }
    }

    /** BROKEN, and looks safe: each step is synchronized on its own, but the PAIR check + act is not one critical section. */
    static final class HalfLockedLot {
        private final String[] spots;                      // guarded by this
        HalfLockedLot(int n) { spots = new String[n]; }

        synchronized boolean isFree(int i) { return spots[i] == null; }
        synchronized void assign(int i, String plate) { spots[i] = plate; }

        int tryPark(String plate, Runnable gap) {
            for (int i = 0; i < spots.length; i++) {
                if (isFree(i)) {                           // CHECK (locked)
                    gap.run();                             // lock released here
                    assign(i, plate);                      // ACT (locked again, too late)
                    return i;
                }
            }
            return -1;
        }
    }

    /** FIXED. The whole check + act is one critical section on the lot's own lock. */
    static final class SafeLot {
        private final String[] spots;                      // guarded by this
        SafeLot(int n) { spots = new String[n]; }

        synchronized int tryPark(String plate, Runnable gap) {
            for (int i = 0; i < spots.length; i++) {
                if (spots[i] == null) {
                    gap.run();
                    spots[i] = plate;
                    return i;
                }
            }
            return -1;
        }
    }

    // ---------- Part B: a thread-safe map, used in two steps ----------

    /** BROKEN even though ConcurrentHashMap is thread-safe: containsKey and put are each atomic, the pair is not. */
    static final class NaiveMapLot {
        private final ConcurrentHashMap<String, String> occupied = new ConcurrentHashMap<>();

        boolean claim(String spot, String plate, Runnable gap) {
            if (!occupied.containsKey(spot)) {             // CHECK
                gap.run();
                occupied.put(spot, plate);                 // ACT: silently overwrites the winner
                return true;
            }
            return false;
        }
    }

    /** FIXED. One call does check and act together, so there is no gap to put a gate in. */
    static final class AtomicMapLot {
        private final ConcurrentHashMap<String, String> occupied = new ConcurrentHashMap<>();

        boolean claim(String spot, String plate) {
            return occupied.putIfAbsent(spot, plate) == null;   // null means we were first
        }
    }

    // ---------- harness ----------

    interface Gate { int enter(String plate, Runnable gap); }     // >= 0 means "got a spot"

    /** Runs gate "A" and gate "B" at once on the same lot and returns {resultA, resultB}. */
    static int[] twoGates(Gate gate, Runnable gapA, Runnable gapB) throws InterruptedException {
        int[] result = new int[2];
        Thread a = new Thread(() -> result[0] = gate.enter("CAR-A", gapA), "gate-A");
        Thread b = new Thread(() -> result[1] = gate.enter("CAR-B", gapB), "gate-B");
        a.start(); b.start();
        a.join(); b.join();
        return result;
    }

    /**
     * Both gates must finish their CHECK before either ACTs. The wait has a timeout so that the FIXED
     * versions (where the second gate is locked out and can never arrive) still finish.
     */
    static Runnable stagedGap(CountDownLatch bothChecked) {
        return () -> {
            bothChecked.countDown();
            try { bothChecked.await(300, TimeUnit.MILLISECONDS); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        };
    }

    static final Runnable NO_GAP = () -> { };

    /** NATURAL: ROUNDS fresh lots, two persistent gate threads lined up by a barrier. Returns rounds where both won. */
    static int bothWonRounds(int rounds, IntFunction<Gate> lotForRound) throws Exception {
        Gate[] lots = new Gate[rounds];
        for (int r = 0; r < rounds; r++) lots[r] = lotForRound.apply(r);
        boolean[][] won = new boolean[2][rounds];
        CyclicBarrier lineUp = new CyclicBarrier(2);
        Thread[] gates = new Thread[2];
        for (int g = 0; g < 2; g++) {
            final int me = g;
            gates[g] = new Thread(() -> {
                try {
                    for (int r = 0; r < rounds; r++) {
                        lineUp.await();
                        won[me][r] = lots[r].enter("CAR-" + me, NO_GAP) >= 0;
                    }
                } catch (Exception e) { throw new IllegalStateException(e); }
            });
            gates[g].start();
        }
        for (Thread gate : gates) gate.join();
        int both = 0, neither = 0;
        for (int r = 0; r < rounds; r++) {
            if (won[0][r] && won[1][r]) both++;
            if (!won[0][r] && !won[1][r]) neither++;
        }
        if (neither != 0) throw new AssertionError("a round where nobody got the spot: " + neither);
        return both;
    }

    static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    public static void main(String[] args) throws Exception {
        final int ROUNDS = 50_000;

        // ----- A, staged -----
        NaiveLot naive = new NaiveLot(1);
        CountDownLatch latch1 = new CountDownLatch(2);
        int[] r = twoGates((plate, gap) -> naive.tryPark(plate, gap), stagedGap(latch1), stagedGap(latch1));
        System.out.printf("A staged  NaiveLot: gate A got spot %d, gate B got spot %d (one spot exists)%n", r[0], r[1]);
        check(r[0] == 0 && r[1] == 0, "staged: the naive lot must admit a double allocation");

        HalfLockedLot half = new HalfLockedLot(1);
        CountDownLatch latchHalf = new CountDownLatch(2);
        r = twoGates((plate, gap) -> half.tryPark(plate, gap), stagedGap(latchHalf), stagedGap(latchHalf));
        System.out.printf("A staged  HalfLockedLot: gate A got spot %d, gate B got spot %d (every method synchronized, still double-booked)%n", r[0], r[1]);
        check(r[0] == 0 && r[1] == 0, "staged: locking each step separately still admits a double allocation");

        SafeLot safe = new SafeLot(1);
        CountDownLatch latch2 = new CountDownLatch(2);
        r = twoGates((plate, gap) -> safe.tryPark(plate, gap), stagedGap(latch2), stagedGap(latch2));
        System.out.printf("A staged  SafeLot : gate A got spot %d, gate B got spot %d%n", r[0], r[1]);
        check((r[0] >= 0) != (r[1] >= 0), "safe lot: exactly one gate must win");

        // ----- A, natural -----
        int bothNaive = bothWonRounds(ROUNDS, i -> { NaiveLot lot = new NaiveLot(1); return (plate, gap) -> lot.tryPark(plate, gap); });
        System.out.printf("A natural NaiveLot: both gates won the single spot in %d of %d rounds%n", bothNaive, ROUNDS);
        if (bothNaive == 0) System.out.println("          (did NOT reproduce on this machine; the staged run above still proves the interleaving is possible)");
        int bothSafe = bothWonRounds(ROUNDS, i -> { SafeLot lot = new SafeLot(1); return (plate, gap) -> lot.tryPark(plate, gap); });
        System.out.printf("A natural SafeLot : both gates won the single spot in %d of %d rounds (asserted 0)%n", bothSafe, ROUNDS);
        check(bothSafe == 0, "safe lot double-allocated");

        // ----- B, staged -----
        NaiveMapLot naiveMap = new NaiveMapLot();
        CountDownLatch latch3 = new CountDownLatch(2);
        r = twoGates((plate, gap) -> naiveMap.claim("S1", plate, gap) ? 0 : -1, stagedGap(latch3), stagedGap(latch3));
        System.out.printf("B staged  NaiveMapLot (ConcurrentHashMap): A %s, B %s%n", r[0] == 0 ? "won" : "lost", r[1] == 0 ? "won" : "lost");
        check(r[0] == 0 && r[1] == 0, "staged: containsKey + put admits a double claim");

        AtomicMapLot atomicMap = new AtomicMapLot();
        r = twoGates((plate, gap) -> atomicMap.claim("S1", plate) ? 0 : -1, NO_GAP, NO_GAP);
        System.out.printf("B         AtomicMapLot (putIfAbsent): A %s, B %s%n", r[0] == 0 ? "won" : "lost", r[1] == 0 ? "won" : "lost");
        check((r[0] >= 0) != (r[1] >= 0), "putIfAbsent: exactly one claim wins");

        // ----- B, natural -----
        int bothNaiveMap = bothWonRounds(ROUNDS, i -> { NaiveMapLot lot = new NaiveMapLot(); return (plate, gap) -> lot.claim("S1", plate, gap) ? 0 : -1; });
        System.out.printf("B natural NaiveMapLot: both gates won in %d of %d rounds%n", bothNaiveMap, ROUNDS);
        if (bothNaiveMap == 0) System.out.println("          (did NOT reproduce on this machine)");
        int bothAtomicMap = bothWonRounds(ROUNDS, i -> { AtomicMapLot lot = new AtomicMapLot(); return (plate, gap) -> lot.claim("S1", plate) ? 0 : -1; });
        System.out.printf("B natural AtomicMapLot: both gates won in %d of %d rounds (asserted 0)%n", bothAtomicMap, ROUNDS);
        check(bothAtomicMap == 0, "putIfAbsent double-claimed");

        System.out.println("02_check_then_act: checks on the fixed versions passed");
    }
}
