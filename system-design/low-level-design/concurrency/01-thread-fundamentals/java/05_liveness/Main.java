/*
 * Liveness failures that are NOT a classic lock deadlock: livelock and starvation.
 *
 *   A  Livelock (forced)      Two valets use tryLock, and on failure release and retry immediately. A barrier forces
 *                             the unlucky timing, so for 1000 rounds both are busy and neither ever finishes. Asserted.
 *      Fix: one global lock order. Both finish. Asserted.
 *   B  Livelock (natural)     The same retry loop with no barrier. Reported: the scheduler's jitter usually breaks the tie.
 *   C  Starvation by policy   A strict "VIP first" queue never serves a regular car while VIPs keep arriving. Asserted.
 *      Fix: aging (a deadline key). The wait is bounded. Asserted.
 *   D  Starvation by lock     Unfair vs fair ReentrantLock: how acquisitions split between 4 threads. Reported only.
 *   E  Starvation deadlock    A pool task that waits for a task queued behind it in the SAME pool. No locks involved. Asserted.
 *                             (We give get() a timeout so the demo ends. With a plain get() the tasks would wait forever.
 *                             With 2 threads, the first outer task to time out frees its thread, which can then let
 *                             the other one finish, so only "at least one starved" is guaranteed.)
 *
 * Cases A, C, E are deterministic. B and D are measurements, so they report numbers and assert nothing about them.
 * ReentrantLock, tryLock and the fair flag belong to Concurrency 2; here they are only a means to show the failure.
 *
 * Run:  javac -Xlint:all -d out Main.java && java -cp out Main
 */
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.PriorityQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.ReentrantLock;

public class Main {
    static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    static Thread daemon(String name, Runnable body) {
        Thread t = new Thread(body, name);
        t.setDaemon(true);
        t.start();
        return t;
    }

    // ---------------- A: forced livelock, and its fix ----------------

    /**
     * Valet 1 wants floor A then floor B; valet 2 wants B then A. On failure each releases its first lock and retries.
     * The barriers make both valets hold their first lock at the same moment every round, which is the timing that
     * sustains a livelock. Returns how many valets completed their move within {@code rounds} rounds.
     */
    static int lockstepRetry(int rounds) throws InterruptedException {
        ReentrantLock floorA = new ReentrantLock(), floorB = new ReentrantLock();
        CyclicBarrier bothHoldFirst = new CyclicBarrier(2), bothTried = new CyclicBarrier(2);
        AtomicInteger completed = new AtomicInteger();
        AtomicInteger failedAttempts = new AtomicInteger();
        Thread[] valets = {
            daemon("valet-1", () -> retryLoop(floorA, floorB, rounds, bothHoldFirst, bothTried, completed, failedAttempts)),
            daemon("valet-2", () -> retryLoop(floorB, floorA, rounds, bothHoldFirst, bothTried, completed, failedAttempts)),
        };
        for (Thread v : valets) v.join(10_000);
        System.out.printf("A lockstep retry : %d valets x %d rounds, failed tryLock attempts = %d, completed moves = %d%n",
                valets.length, rounds, failedAttempts.get(), completed.get());
        return completed.get();
    }

    static void retryLoop(ReentrantLock first, ReentrantLock second, int rounds, CyclicBarrier bothHoldFirst,
                          CyclicBarrier bothTried, AtomicInteger completed, AtomicInteger failedAttempts) {
        try {
            for (int round = 0; round < rounds; round++) {
                first.lock();
                bothHoldFirst.await(2, TimeUnit.SECONDS);       // both now hold their first floor
                boolean gotSecond = second.tryLock();            // false for both: the other valet holds it
                bothTried.await(2, TimeUnit.SECONDS);            // nobody releases until both have tried
                if (gotSecond) {
                    completed.incrementAndGet();
                    second.unlock();
                    first.unlock();
                    return;
                }
                first.unlock();                                  // polite: give way ... and try again at once
                failedAttempts.incrementAndGet();
            }
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    /** The fix: both valets take floor A first, then floor B. Blocking lock(), no retry loop. */
    static int orderedLocks() throws InterruptedException {
        ReentrantLock floorA = new ReentrantLock(), floorB = new ReentrantLock();
        AtomicInteger completed = new AtomicInteger();
        Runnable move = () -> {
            floorA.lock();
            try {
                floorB.lock();
                try { completed.incrementAndGet(); } finally { floorB.unlock(); }
            } finally { floorA.unlock(); }
        };
        Thread[] valets = { daemon("valet-3", move), daemon("valet-4", move) };
        for (Thread v : valets) v.join(10_000);
        return completed.get();
    }

    // ---------------- B: the same retry loop, no barrier ----------------

    /** Returns the retries each of 2 valets needed in one unforced trial. */
    static int[] naturalTrial() throws InterruptedException {
        ReentrantLock floorA = new ReentrantLock(), floorB = new ReentrantLock();
        CountDownLatch go = new CountDownLatch(1);
        int[] retries = new int[2];
        Thread[] valets = new Thread[2];
        for (int v = 0; v < 2; v++) {
            final int me = v;
            final ReentrantLock first = v == 0 ? floorA : floorB, second = v == 0 ? floorB : floorA;
            valets[v] = daemon("natural-" + v, () -> {
                try { go.await(); } catch (InterruptedException e) { return; }
                while (true) {
                    first.lock();
                    if (second.tryLock()) { second.unlock(); first.unlock(); return; }
                    first.unlock();
                    retries[me]++;
                }
            });
        }
        go.countDown();
        for (Thread v : valets) v.join(10_000);
        return retries;
    }

    // ---------------- C: starvation by scheduling policy ----------------

    record Request(boolean vip, long tick, long key) { }

    /**
     * One request is served per tick; one new VIP request arrives per tick; one regular request arrived at tick 0.
     * {@code regularAllowance} < 0 means strict priority (VIPs always first). Otherwise a regular request is treated as
     * if it had arrived {@code regularAllowance} ticks later (a deadline key), so it can only be overtaken that long.
     * Returns the tick when the regular request was served, or -1 if it was still waiting after maxTicks.
     */
    static long regularServedAt(long maxTicks, long regularAllowance) {
        PriorityQueue<Request> queue = new PriorityQueue<>(
                Comparator.comparingLong(Request::key).thenComparingLong(Request::tick));
        for (long tick = 0; tick < maxTicks; tick++) {
            if (tick == 0) {
                long key = regularAllowance < 0 ? 1 : regularAllowance;
                queue.add(new Request(false, 0, key));
            }
            long vipKey = regularAllowance < 0 ? 0 : tick;
            queue.add(new Request(true, tick, vipKey));
            Request served = queue.poll();
            if (!served.vip()) return tick;
        }
        return -1;
    }

    // ---------------- D: unfair vs fair lock ----------------

    /** Each thread locks, does a tiny bit of work, unlocks, repeat, for {@code millis}. Returns acquisitions per thread. */
    static long[] acquisitions(boolean fair, int threads, long millis) throws InterruptedException {
        ReentrantLock lock = new ReentrantLock(fair);
        long[] counts = new long[threads];
        long[] sink = new long[1];                                // guarded by lock; keeps the work from being optimised away
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(millis);
        CountDownLatch go = new CountDownLatch(1);
        Thread[] workers = new Thread[threads];
        for (int t = 0; t < threads; t++) {
            final int me = t;
            workers[t] = daemon("lock-user-" + t, () -> {
                try { go.await(); } catch (InterruptedException e) { return; }
                long mine = 0;
                while (System.nanoTime() < deadline) {
                    lock.lock();
                    try { sink[0] += mine; } finally { lock.unlock(); }
                    mine++;
                }
                counts[me] = mine;
            });
        }
        go.countDown();
        for (Thread w : workers) w.join();
        return counts;
    }

    static String summarise(long[] counts) {
        long min = Arrays.stream(counts).min().orElse(0), max = Arrays.stream(counts).max().orElse(0);
        long total = Arrays.stream(counts).sum();
        return String.format("per-thread %s, total %d, slowest thread got %.1f%% of the fastest's share", Arrays.toString(counts), total, 100.0 * min / Math.max(1, max));
    }

    // ---------------- E: pool starvation deadlock ----------------

    /** N outer tasks fill an N-thread pool; each waits for an inner task queued in the same pool. Returns how many timed out. */
    static int samePoolWaiters(int poolSize, boolean separateInnerPool) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(poolSize);
        ExecutorService innerPool = separateInnerPool ? Executors.newFixedThreadPool(poolSize) : pool;
        try {
            List<Future<String>> outers = new ArrayList<>();
            for (int i = 0; i < poolSize; i++) {
                outers.add(pool.submit(() -> {
                    Future<String> inner = innerPool.submit(() -> "inner done");   // queued behind the outers if same pool
                    return inner.get(500, TimeUnit.MILLISECONDS);                 // outer holds a pool thread while it waits
                }));
            }
            int timedOut = 0;
            for (Future<String> outer : outers) {
                try { outer.get(5, TimeUnit.SECONDS); }
                catch (ExecutionException e) { if (e.getCause() instanceof TimeoutException) timedOut++; else throw e; }
            }
            return timedOut;
        } finally {
            pool.shutdownNow();
            innerPool.shutdownNow();
        }
    }

    public static void main(String[] args) throws Exception {
        // A
        int completedLockstep = lockstepRetry(1000);
        check(completedLockstep == 0, "lockstep retry: nobody should have finished");
        System.out.println("                   livelock: busy for 1000 rounds, 0 moves completed (asserted)");
        int completedOrdered = orderedLocks();
        System.out.printf("A fix: lock order : completed moves = %d of 2 (asserted 2)%n", completedOrdered);
        check(completedOrdered == 2, "ordered locks must complete both moves");

        // B
        int trials = 200, worst = 0;
        long totalRetries = 0;
        for (int i = 0; i < trials; i++) {
            int[] retries = naturalTrial();
            worst = Math.max(worst, Math.max(retries[0], retries[1]));
            totalRetries += retries[0] + retries[1];
        }
        System.out.printf("B natural retry   : %d unforced trials, all finished; retries per valet: mean %.2f, worst %d%n",
                trials, totalRetries / (2.0 * trials), worst);

        // C
        long strict = regularServedAt(10_000, -1);
        System.out.printf("C strict VIP-first: regular car served at tick %d (-1 = still waiting after 10000 ticks) (asserted -1)%n", strict);
        check(strict == -1, "strict priority should starve the regular request");
        long aged = regularServedAt(10_000, 50);
        System.out.printf("C with aging      : regular car served at tick %d (allowance 50) (asserted <= 50)%n", aged);
        check(aged >= 0 && aged <= 50, "aging must bound the wait");

        // D
        long[] unfair = acquisitions(false, 4, 500);
        long[] fair = acquisitions(true, 4, 500);
        System.out.println("D unfair lock     : " + summarise(unfair));
        System.out.println("D fair lock       : " + summarise(fair));

        // E
        int stuck1 = samePoolWaiters(1, false);
        int stuck2 = samePoolWaiters(2, false);
        int stuckFixed = samePoolWaiters(2, true);
        System.out.printf("E same pool, 1 thread  : %d of 1 outer tasks timed out waiting for their inner task (asserted 1)%n", stuck1);
        System.out.printf("E same pool, 2 threads : %d of 2 outer tasks timed out (asserted >= 1)%n", stuck2);
        System.out.printf("E separate inner pool  : %d of 2 outer tasks timed out (asserted 0)%n", stuckFixed);
        System.out.println("                   with a plain get() and no timeout, the stuck outer tasks would wait forever");
        check(stuck1 == 1 && stuck2 >= 1 && stuckFixed == 0, "pool starvation results");

        System.out.println("05_liveness: asserted cases (A, C, E) passed");
    }
}
