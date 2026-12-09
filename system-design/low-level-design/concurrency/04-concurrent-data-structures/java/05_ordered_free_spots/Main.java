/*
 * Ordered AND concurrent: "give the next car the NEAREST free spot" (spot 0 is closest to the exit).
 *
 * Before: free.first() then free.remove(x)   -> two gates read the same first(), both are handed it.
 * After:  free.pollFirst()                   -> look at the lowest and remove it in one step.
 *         or: loop { x = first(); if (remove(x)) return x; }   -> the remove() result decides who won.
 *
 * The "Before" part is a race: it REPORTS what this run observed (the number varies; a run may show 0).
 * Everything else is ASSERTED.
 *
 * Run:  javac -Xlint:all -d out Main.java && java -cp out Main
 */
import java.util.ArrayList;
import java.util.List;
import java.util.NavigableSet;
import java.util.NoSuchElementException;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentSkipListSet;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicIntegerArray;

public class Main {
    static final int SPOTS = 20_000, GATES = 4;

    interface NearestClaim { Integer claim(NavigableSet<Integer> free); }

    static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    static NavigableSet<Integer> allFree(int n) {
        NavigableSet<Integer> free = new ConcurrentSkipListSet<>();
        for (int spot = 0; spot < n; spot++) free.add(spot);
        return free;
    }

    /** BEFORE. Each call is thread-safe; look-then-remove is not. */
    static Integer claimNearestBroken(NavigableSet<Integer> free) {
        Integer nearest;
        try { nearest = free.first(); } catch (NoSuchElementException e) { return null; }   // lot is full
        free.remove(nearest);   // result ignored: another gate may have removed it first
        return nearest;
    }

    /** AFTER (1). Remove-and-return the lowest element as one operation; null means the lot is full. */
    static Integer claimNearest(NavigableSet<Integer> free) {
        return free.pollFirst();
    }

    /** AFTER (2). Optimistic loop: the boolean from remove() says whether THIS gate won the spot. */
    static Integer claimNearestWithRetry(NavigableSet<Integer> free) {
        while (true) {
            Integer nearest;
            try { nearest = free.first(); } catch (NoSuchElementException e) { return null; }
            if (free.remove(nearest)) return nearest;   // lost the race for this one: look again
        }
    }

    /** All gates claim until the lot is full. Returns how many times each spot was handed out. */
    static AtomicIntegerArray handOut(NearestClaim how) throws Exception {
        NavigableSet<Integer> free = allFree(SPOTS);
        AtomicIntegerArray handedOut = new AtomicIntegerArray(SPOTS);
        ExecutorService pool = Executors.newFixedThreadPool(GATES, r -> {
            Thread t = new Thread(r);
            t.setDaemon(true);   // a stuck worker can never keep the JVM alive
            return t;
        });
        try {
            List<Future<Void>> futures = new ArrayList<>();
            for (int g = 0; g < GATES; g++) {
                Callable<Void> gate = () -> {
                    Integer spot;
                    while ((spot = how.claim(free)) != null) handedOut.incrementAndGet(spot);
                    return null;
                };
                futures.add(pool.submit(gate));
            }
            for (Future<Void> f : futures) f.get(60, TimeUnit.SECONDS);
        } finally {
            pool.shutdownNow();
        }
        return handedOut;
    }

    static void assertEachSpotOnce(AtomicIntegerArray handedOut, String label) {
        for (int spot = 0; spot < SPOTS; spot++) {
            check(handedOut.get(spot) == 1, label + ": spot " + spot + " was handed out " + handedOut.get(spot) + " times");
        }
    }

    public static void main(String[] args) throws Exception {
        // ---- the order: nearest first, and a freed spot becomes the nearest again
        NavigableSet<Integer> free = allFree(5);
        check(free.pollFirst() == 0 && free.pollFirst() == 1 && free.pollFirst() == 2, "lowest spot comes out first");
        free.add(1);   // the car in spot 1 leaves
        check(free.pollFirst() == 1, "a freed spot that is nearer than the rest is handed out next");
        check(free.pollFirst() == 3 && free.pollFirst() == 4 && free.pollFirst() == null, "then 3, 4, then null when full");
        System.out.println("order: pollFirst gave 0, 1, 2; after spot 1 was freed it gave 1, then 3, 4, then null (asserted)");

        // ---- Before: look, then remove
        AtomicIntegerArray broken = handOut(Main::claimNearestBroken);
        int twice = 0, handOuts = 0;
        for (int spot = 0; spot < SPOTS; spot++) { handOuts += broken.get(spot); if (broken.get(spot) > 1) twice++; }
        System.out.printf("BEFORE (first() then remove()): %d gates, %d spots: %d spots handed out more than once, %d hand-outs for %d spots  [observed]%n",
                GATES, SPOTS, twice, handOuts, SPOTS);

        // ---- After
        assertEachSpotOnce(handOut(Main::claimNearest), "pollFirst");
        assertEachSpotOnce(handOut(Main::claimNearestWithRetry), "first + remove-result loop");
        System.out.printf("AFTER: pollFirst, and the first()+remove(result) retry loop: each of %d spots handed out exactly once by %d gates (asserted)%n", SPOTS, GATES);

        System.out.println("05_ordered_free_spots: all checks passed");
        System.exit(0);
    }
}
