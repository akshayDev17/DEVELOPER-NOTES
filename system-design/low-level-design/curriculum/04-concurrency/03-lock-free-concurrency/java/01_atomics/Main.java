/*
 * Atomic primitives: what AtomicInteger / AtomicLong / AtomicReference guarantee, and what they do not.
 *
 *   A. volatile int ++            -> lost updates (visibility is not atomicity).   AtomicInteger -> exact.
 *   B. ticket-id generator        -> AtomicLong.incrementAndGet: every id unique.
 *   C. free-spots counter         -> check-then-act oversells; a CAS loop never does.
 *   D. two atomics, one invariant -> torn reads; one AtomicReference to an immutable snapshot -> none.
 *
 * RULE FOR THIS FILE: races are nondeterministic, so the BROKEN versions only REPORT what they
 * observed (no assertion depends on a race happening). The FIXED versions assert exactly.
 *
 * Run:  javac -Xlint:all -d out Main.java && java -cp out Main
 */
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicIntegerArray;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.IntConsumer;

public class Main {
    static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    /** Start `threads` threads, release them together, join with a timeout so a bug cannot hang the run. */
    static void runTogether(int threads, IntConsumer body) throws InterruptedException {
        CountDownLatch go = new CountDownLatch(1);
        AtomicReference<Throwable> failure = new AtomicReference<>();
        Thread[] all = new Thread[threads];
        for (int t = 0; t < threads; t++) {
            final int id = t;
            all[t] = new Thread(() -> {
                try { go.await(); body.accept(id); }
                catch (Throwable e) { failure.compareAndSet(null, e); }
            }, "worker-" + t);
            all[t].setDaemon(true);
            all[t].start();
        }
        go.countDown();
        for (Thread th : all) {
            th.join(30_000);
            if (th.isAlive()) throw new IllegalStateException("timed out: " + th.getName());
        }
        if (failure.get() != null) throw new IllegalStateException("worker failed", failure.get());
    }

    // ---- A. volatile is visibility, not atomicity ------------------------------------------------
    static volatile int volatileCount;

    static void sectionA() throws InterruptedException {
        int threads = 8, perThread = 500_000, expected = threads * perThread;

        volatileCount = 0;
        runTogether(threads, id -> { for (int i = 0; i < perThread; i++) volatileCount++; });
        System.out.println("A. volatile int ++   expected " + expected + ", observed " + volatileCount
                + "  (lost " + (expected - volatileCount) + ")   <- nondeterministic, not asserted");

        AtomicInteger atomic = new AtomicInteger();
        runTogether(threads, id -> { for (int i = 0; i < perThread; i++) atomic.incrementAndGet(); });
        System.out.println("A. AtomicInteger     expected " + expected + ", observed " + atomic.get());
        check(atomic.get() == expected, "AtomicInteger must not lose updates");
    }

    // ---- B. ticket-id generator: the returned value matters, so AtomicLong ------------------------
    static final class TicketIds {
        private final AtomicLong last = new AtomicLong();
        long next() { return last.incrementAndGet(); }
    }

    static void sectionB() throws InterruptedException {
        int threads = 8, perThread = 100_000, total = threads * perThread;
        TicketIds ids = new TicketIds();
        AtomicIntegerArray seen = new AtomicIntegerArray(total + 1);
        runTogether(threads, id -> { for (int i = 0; i < perThread; i++) seen.incrementAndGet((int) ids.next()); });
        for (int id = 1; id <= total; id++) check(seen.get(id) == 1, "ticket " + id + " issued " + seen.get(id) + " times");
        System.out.println("B. TicketIds         " + total + " ids issued by " + threads + " threads, each exactly once");
    }

    // ---- C. check-then-act: two individually-atomic steps are not one atomic step ----------------
    static final class NaiveFreeSpots {
        private final AtomicInteger free;
        NaiveFreeSpots(int capacity) { free = new AtomicInteger(capacity); }
        boolean tryAcquire() {
            if (free.get() > 0) {          // check ...
                free.decrementAndGet();    // ... then act: another thread can run in between
                return true;
            }
            return false;
        }
        int free() { return free.get(); }
    }

    static final class FreeSpots {
        private final AtomicInteger free;
        FreeSpots(int capacity) { free = new AtomicInteger(capacity); }
        boolean tryAcquire() {
            while (true) {
                int current = free.get();
                if (current == 0) return false;                      // the bound is checked on the value we CAS from
                if (free.compareAndSet(current, current - 1)) return true;
            }
        }
        int free() { return free.get(); }
    }

    static void sectionC() throws InterruptedException {
        int rounds = 300, capacity = 4, threads = 12;

        int oversoldRounds = 0, worstNegative = 0;
        for (int r = 0; r < rounds; r++) {
            NaiveFreeSpots lot = new NaiveFreeSpots(capacity);
            AtomicInteger granted = new AtomicInteger();
            runTogether(threads, id -> { if (lot.tryAcquire()) granted.incrementAndGet(); });
            if (granted.get() > capacity) oversoldRounds++;
            worstNegative = Math.min(worstNegative, lot.free());
        }
        System.out.println("C. naive check-then-act: oversold in " + oversoldRounds + " of " + rounds
                + " rounds (capacity " + capacity + ", " + threads + " threads), lowest free() seen " + worstNegative
                + "   <- nondeterministic, not asserted");

        for (int r = 0; r < rounds; r++) {
            FreeSpots lot = new FreeSpots(capacity);
            AtomicInteger granted = new AtomicInteger();
            runTogether(threads, id -> { if (lot.tryAcquire()) granted.incrementAndGet(); });
            check(granted.get() == capacity, "CAS loop granted " + granted.get() + " spots, capacity " + capacity);
            check(lot.free() == 0, "free must end at exactly 0, was " + lot.free());
        }
        System.out.println("C. CAS-loop tryAcquire: exactly " + capacity + " granted in all " + rounds + " rounds, free() never below 0");
    }

    // ---- D. one invariant spread over two atomics --------------------------------------------------
    record Counts(int free, int occupied) {}

    static void sectionD() throws InterruptedException {
        int capacity = 100, reads = 2_000_000;

        // Two atomics: each update is atomic, the PAIR is not. A reader between the two writes sees free + occupied != capacity.
        AtomicInteger free = new AtomicInteger(capacity), occupied = new AtomicInteger(0);
        AtomicBoolean readerDone1 = new AtomicBoolean();
        long[] torn = {0};
        runTogether(2, id -> {
            if (id == 0) {                                   // writer: park and unpark a car until the reader is finished
                while (!readerDone1.get()) {
                    free.decrementAndGet(); occupied.incrementAndGet();
                    occupied.decrementAndGet(); free.incrementAndGet();
                }
            } else {
                for (int i = 0; i < reads; i++) if (free.get() + occupied.get() != capacity) torn[0]++;
                readerDone1.set(true);
            }
        });
        System.out.println("D. two AtomicIntegers: reader saw free + occupied != " + capacity + " on " + torn[0]
                + " of " + reads + " reads   <- nondeterministic, not asserted");

        // One AtomicReference to an immutable snapshot: the pair changes in ONE CAS, so no reader can see half of it.
        AtomicReference<Counts> state = new AtomicReference<>(new Counts(capacity, 0));
        AtomicBoolean readerDone2 = new AtomicBoolean();
        long[] writes = {0};
        runTogether(2, id -> {
            if (id == 0) {
                while (!readerDone2.get()) {
                    state.updateAndGet(c -> new Counts(c.free() - 1, c.occupied() + 1));
                    state.updateAndGet(c -> new Counts(c.free() + 1, c.occupied() - 1));
                    writes[0] += 2;
                }
            } else {
                try {
                    for (int i = 0; i < reads; i++) {
                        Counts c = state.get();
                        check(c.free() + c.occupied() == capacity, "torn snapshot: " + c);
                    }
                } finally { readerDone2.set(true); }
            }
        });
        check(state.get().equals(new Counts(capacity, 0)), "final snapshot " + state.get());
        System.out.println("D. AtomicReference<Counts>: " + reads + " reads during " + writes[0] + " writes, every read consistent");
    }

    public static void main(String[] args) throws Exception {
        sectionA();
        sectionB();
        sectionC();
        sectionD();
        System.out.println("all deterministic checks passed");
    }
}
