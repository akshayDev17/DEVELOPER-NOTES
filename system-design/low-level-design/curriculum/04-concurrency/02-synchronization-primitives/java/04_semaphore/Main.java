/*
 * Semaphore: a counted set of permits. "At most N at once" is the whole idea.
 * A permit has NO owner: any thread may release it. That is the strength and the sharp edge.
 *
 * Part A: a hand-rolled "if (inside < N) inside++" is not a limit; Semaphore(N) is.
 * Part B: with N permits, N threads really are inside together, and the N+1th is refused.
 * Part C: the permit-leak bug: releasing a permit you never acquired raises the limit.
 * Part D: a Semaphore(1) is NOT a mutex: no owner, not reentrant.
 *
 * Races are nondeterministic: "before" sections PRINT what they observed and never assert that a race
 * happened. Every assert below holds on every run.
 *
 * Run:  javac -Xlint:all -d out Main.java && java -cp out Main
 */
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.ReentrantLock;

interface Gate {
    boolean tryEnter();
    void exit();
}

final class Before {
    /** A hand-rolled limit. Two threads can both see inside < capacity and both enter. */
    static class CounterGate implements Gate {
        private final int capacity;
        private int inside;
        CounterGate(int capacity) { this.capacity = capacity; }

        public boolean tryEnter() {
            if (inside < capacity) { inside++; return true; }       // check, then act: not atomic
            return false;
        }

        public void exit() { inside--; }
    }

    /** Releases in finally even when tryAcquire failed: a refused visitor ADDS a permit that was never its own. */
    static boolean buggyVisit(Semaphore permits) {
        try {
            return permits.tryAcquire();                             // (work would happen here when admitted)
        } finally {
            permits.release();                                       // runs for refused visitors too
        }
    }
}

final class After {
    static class SemaphoreGate implements Gate {
        private final Semaphore permits;
        SemaphoreGate(int capacity) { permits = new Semaphore(capacity); }

        public boolean tryEnter() { return permits.tryAcquire(); }  // atomic: take a permit or say no

        boolean tryEnterWithin(long ms) throws InterruptedException {   // wait up to ms for a permit
            return permits.tryAcquire(ms, TimeUnit.MILLISECONDS);
        }

        public void exit() { permits.release(); }
        int free() { return permits.availablePermits(); }
    }

    /** Release only what you acquired, and always release it. */
    static boolean goodVisit(Semaphore permits) {
        if (!permits.tryAcquire()) return false;                     // refused: nothing to release
        try {
            return true;                                             // (work would happen here)
        } finally {
            permits.release();
        }
    }
}

public class Main {
    static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    static void watchdog(int seconds) {
        Thread dog = new Thread(() -> {
            try { Thread.sleep(seconds * 1000L); } catch (InterruptedException e) { return; }
            System.err.println("WATCHDOG: example hung for " + seconds + " s, halting");
            Runtime.getRuntime().halt(2);
        });
        dog.setDaemon(true);
        dog.start();
    }

    static Thread daemon(Runnable body) {
        Thread t = new Thread(body);
        t.setDaemon(true);
        return t;
    }

    static void join(Thread t) throws InterruptedException {
        t.join(10_000);
        check(!t.isAlive(), "thread did not finish within 10 s");
    }

    /** Hammer a gate. `current` is measured independently of the gate, so it is the real number of threads inside. */
    static int[] hammer(Gate gate, int threads, int rounds) throws InterruptedException {
        AtomicInteger current = new AtomicInteger();
        AtomicInteger max = new AtomicInteger();
        AtomicInteger entered = new AtomicInteger();
        AtomicInteger refused = new AtomicInteger();
        CountDownLatch start = new CountDownLatch(1);
        Thread[] pool = new Thread[threads];
        for (int t = 0; t < threads; t++) {
            pool[t] = daemon(() -> {
                try { start.await(); } catch (InterruptedException e) { return; }
                for (int i = 0; i < rounds; i++) {
                    if (!gate.tryEnter()) { refused.incrementAndGet(); continue; }
                    max.accumulateAndGet(current.incrementAndGet(), Math::max);
                    entered.incrementAndGet();
                    for (int spin = 0; spin < 50; spin++) Thread.onSpinWait();   // a little "work" inside
                    current.decrementAndGet();                                   // leave BEFORE telling the gate
                    gate.exit();
                }
            });
            pool[t].start();
        }
        start.countDown();
        for (Thread t : pool) join(t);
        return new int[] { max.get(), entered.get(), refused.get() };
    }

    public static void main(String[] args) throws Exception {
        watchdog(60);
        int capacity = 3, threads = 8, rounds = 20_000;

        // ---- Part A: a counter is not a limit -----------------------------------------------------
        int[] before = hammer(new Before.CounterGate(capacity), threads, rounds);
        System.out.println("A before: limit " + capacity + ", highest number actually inside = " + before[0]
                + " (entered " + before[1] + ", refused " + before[2] + ")   (observed this run, not asserted)");

        int[] after = hammer(new After.SemaphoreGate(capacity), threads, rounds);
        check(after[0] <= capacity, "never more than " + capacity + " inside, observed " + after[0]);
        check(after[1] + after[2] == threads * rounds, "every attempt was either admitted or refused");
        System.out.println("A after:  limit " + capacity + ", highest number actually inside = " + after[0]
                + " (entered " + after[1] + ", refused " + after[2] + ")");

        // ---- Part B: N threads really are inside together; the N+1th is refused -------------------
        After.SemaphoreGate gate = new After.SemaphoreGate(capacity);
        CountDownLatch allInside = new CountDownLatch(capacity);
        CountDownLatch mayLeave = new CountDownLatch(1);
        AtomicInteger inside = new AtomicInteger();
        Thread[] residents = new Thread[capacity];
        for (int i = 0; i < capacity; i++) {
            residents[i] = daemon(() -> {
                if (!gate.tryEnter()) return;
                inside.incrementAndGet();
                allInside.countDown();
                try { mayLeave.await(); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
                inside.decrementAndGet();
                gate.exit();
            });
            residents[i].start();
        }
        check(allInside.await(5, TimeUnit.SECONDS), "all " + capacity + " residents got in");
        check(inside.get() == capacity, "exactly N inside at once");
        check(gate.free() == 0, "no permits left");
        check(!gate.tryEnter(), "the N+1th is refused without blocking");
        check(!gate.tryEnterWithin(100), "a timed tryEnter waits ~100 ms, then gives up too");
        mayLeave.countDown();
        for (Thread t : residents) join(t);
        check(gate.free() == capacity, "all permits are back");
        check(gate.tryEnter(), "and a newcomer gets in");
        System.out.println("B: " + capacity + " inside at once, the next one refused, all permits returned afterwards");

        // ---- Part C: the permit leak --------------------------------------------------------------
        Semaphore leaky = new Semaphore(1);
        check(leaky.tryAcquire(), "one car is inside, the lot (capacity 1) is full");
        check(!Before.buggyVisit(leaky), "a second car is refused ...");
        check(leaky.availablePermits() == 1, "... yet a permit appeared from nowhere");
        check(leaky.tryAcquire(), "so a THIRD car gets in: two cars inside a lot of capacity 1");
        System.out.println("C before: Semaphore(1), one car inside, one refused car 'released' -> another car got in (2 inside, limit 1)");

        Semaphore sound = new Semaphore(1);
        check(sound.tryAcquire(), "one visitor is inside");
        check(!After.goodVisit(sound) && !After.goodVisit(sound), "refused twice");
        check(sound.availablePermits() == 0, "refusals released nothing");
        sound.release();
        check(After.goodVisit(sound) && sound.availablePermits() == 1, "an admitted visit returns its own permit");
        System.out.println("C after:  release only what you acquired -> permits never exceed the capacity");

        // ---- Part D: Semaphore(1) is not a mutex --------------------------------------------------
        Semaphore binary = new Semaphore(1);
        binary.acquire();
        Thread otherThread = daemon(binary::release);                  // a different thread releases it
        otherThread.start();
        join(otherThread);
        check(binary.availablePermits() == 1, "any thread may release a permit");

        ReentrantLock mutex = new ReentrantLock();
        mutex.lock();
        AtomicBoolean refused = new AtomicBoolean();
        Thread intruder = daemon(() -> {
            try { mutex.unlock(); } catch (IllegalMonitorStateException expected) { refused.set(true); }
        });
        intruder.start();
        join(intruder);
        check(refused.get(), "a mutex can only be unlocked by its owner");
        mutex.unlock();

        check(binary.tryAcquire() && !binary.tryAcquire(), "a binary semaphore is not reentrant: the same thread cannot take it twice");
        System.out.println("D: Semaphore(1) lets any thread release and does not re-enter; ReentrantLock rejects a non-owner unlock");

        System.out.println("04_semaphore: all checks passed");
    }
}
