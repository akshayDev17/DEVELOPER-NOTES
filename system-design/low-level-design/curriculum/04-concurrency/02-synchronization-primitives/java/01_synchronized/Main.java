/*
 * synchronized: one thread at a time inside the block, and a visibility fence for what it guards.
 *
 * Part A: check-then-act on a slot table with no lock hands one slot to two cars.
 * Part B: every method synchronized is still not enough when the CALLER composes two calls.
 * Part C: what it locks: `synchronized` on a method locks `this`, which any outsider can also lock.
 *
 * Races are nondeterministic: "before" sections PRINT what they observed and never assert that a
 * race happened. "after" sections assert properties that hold on every run.
 *
 * Run:  javac -Xlint:all -d out Main.java && java -cp out Main
 */
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;
import java.util.function.ToIntFunction;

interface Lot {
    /** @return the slot index, or -1 when the lot is full. */
    int tryPark(String plate);
    int occupied();
}

final class Before {
    /** No lock. Two threads can both see slot i as free, and both write their plate to it. */
    static class UnsafeLot implements Lot {
        private final String[] slots;
        UnsafeLot(int capacity) { slots = new String[capacity]; }

        public int tryPark(String plate) {
            for (int i = 0; i < slots.length; i++) {
                if (slots[i] == null) { slots[i] = plate; return i; }   // check, then act: not atomic
            }
            return -1;
        }

        public int occupied() {
            int n = 0;
            for (String s : slots) if (s != null) n++;
            return n;
        }
    }

    /** Every method is synchronized. The SEQUENCE isFull() then parkOrThrow() is still not atomic. */
    static class CheckThenActLot {
        private final String[] slots;
        CheckThenActLot(int capacity) { slots = new String[capacity]; }

        synchronized boolean isFull() {
            for (String s : slots) if (s == null) return false;
            return true;
        }

        synchronized int parkOrThrow(String plate) {
            for (int i = 0; i < slots.length; i++) {
                if (slots[i] == null) { slots[i] = plate; return i; }
            }
            throw new IllegalStateException("lot is full");
        }
    }
}

final class After {
    /** The whole check-then-act is ONE critical section, behind a lock nobody else can reach. */
    static class SafeLot implements Lot {
        private final Object lock = new Object();
        private final String[] slots;
        SafeLot(int capacity) { slots = new String[capacity]; }

        public int tryPark(String plate) {
            synchronized (lock) {
                for (int i = 0; i < slots.length; i++) {
                    if (slots[i] == null) { slots[i] = plate; return i; }
                }
                return -1;                       // "full" is a normal answer, not an exception
            }
        }

        public int occupied() {
            synchronized (lock) {                // reads take the SAME lock: visibility + a consistent count
                int n = 0;
                for (String s : slots) if (s != null) n++;
                return n;
            }
        }
    }

    // Part C: two ways to write the same method. Only the lock object differs.
    interface Gate { int park(String plate); }

    static class LocksOnThis implements Gate {
        private int next;
        public synchronized int park(String plate) { return next++; }       // lock = this
    }

    static class LocksPrivately implements Gate {
        private final Object lock = new Object();
        private int next;
        public int park(String plate) { synchronized (lock) { return next++; } }   // lock = private object
    }

    // Facts about which monitor is held, observed with Thread.holdsLock.
    static class Facts {
        synchronized boolean[] instanceMethod() {
            return new boolean[] { Thread.holdsLock(this), Thread.holdsLock(Facts.class) };
        }
        static synchronized boolean[] staticMethod() {
            return new boolean[] { Thread.holdsLock(Facts.class) };
        }
        synchronized boolean outerThenInner() { return inner(); }           // re-enters the lock it already holds
        synchronized boolean inner() { return Thread.holdsLock(this); }
    }

    static class A { final Object lock = "LOCK"; }   // a string literal as a lock: a classic mistake
    static class B { final Object lock = "LOCK"; }
}

public class Main {
    static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    /** Safety net: if anything ever hangs, stop the JVM after `seconds` instead of waiting forever. */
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
        t.setDaemon(true);                       // a stuck thread can never keep the JVM alive
        return t;
    }

    static void join(Thread t) throws InterruptedException {
        t.join(10_000);
        check(!t.isAlive(), "thread did not finish within 10 s");
    }

    /** Runs `threads` threads released together by a latch, each parking `perThread` cars. */
    static List<Integer> hammer(Lot lot, int threads, int perThread) throws InterruptedException {
        CountDownLatch start = new CountDownLatch(1);
        List<List<Integer>> perThreadResults = new ArrayList<>();
        List<Thread> pool = new ArrayList<>();
        for (int t = 0; t < threads; t++) {
            List<Integer> mine = new ArrayList<>();              // one list per thread: nothing shared
            perThreadResults.add(mine);
            int id = t;
            Thread thread = daemon(() -> {
                try { start.await(); } catch (InterruptedException e) { return; }
                for (int i = 0; i < perThread; i++) mine.add(lot.tryPark("t" + id + "-" + i));
            });
            pool.add(thread);
            thread.start();
        }
        start.countDown();
        for (Thread thread : pool) join(thread);                 // join makes the lists visible here
        List<Integer> all = new ArrayList<>();
        for (List<Integer> r : perThreadResults) for (int slot : r) if (slot >= 0) all.add(slot);
        return all;
    }

    /**
     * Two threads race for a one-slot lot, `trials` times. attempt returns 1 = parked, 0 = declined, -1 = threw.
     * @return {parked, threw}
     */
    static <L> int[] duel(int trials, Supplier<L> newLot, ToIntFunction<L> attempt) throws InterruptedException {
        AtomicReference<L> current = new AtomicReference<>();
        CyclicBarrier begin = new CyclicBarrier(2, () -> current.set(newLot.get()));   // fresh lot per trial
        CyclicBarrier end = new CyclicBarrier(2);
        AtomicInteger parked = new AtomicInteger();
        AtomicInteger threw = new AtomicInteger();
        Runnable racer = () -> {
            try {
                for (int i = 0; i < trials; i++) {
                    begin.await(10, TimeUnit.SECONDS);
                    int outcome = attempt.applyAsInt(current.get());
                    if (outcome == 1) parked.incrementAndGet();
                    if (outcome == -1) threw.incrementAndGet();
                    end.await(10, TimeUnit.SECONDS);
                }
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        };
        Thread a = daemon(racer);
        Thread b = daemon(racer);
        a.start();
        b.start();
        join(a);
        join(b);
        return new int[] { parked.get(), threw.get() };
    }

    /** Holds the monitor of `lot` from outside, then asks `lot.park` from another thread. Returns that thread's state. */
    static Thread.State stateOfCallerWhileOutsiderHoldsMonitor(After.Gate lot) throws InterruptedException {
        CountDownLatch outsiderHolds = new CountDownLatch(1);
        CountDownLatch outsiderMayLeave = new CountDownLatch(1);
        Thread outsider = daemon(() -> {
            synchronized (lot) {                                 // anyone with a reference can do this
                outsiderHolds.countDown();
                try { outsiderMayLeave.await(); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
            }
        });
        outsider.start();
        check(outsiderHolds.await(5, TimeUnit.SECONDS), "outsider never took the monitor");

        Thread caller = daemon(() -> lot.park("KA-01"));
        caller.start();
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (caller.getState() != Thread.State.BLOCKED && caller.getState() != Thread.State.TERMINATED
                && System.nanoTime() < deadline) {
            Thread.sleep(1);
        }
        Thread.State observed = caller.getState();
        outsiderMayLeave.countDown();
        join(caller);
        join(outsider);
        return observed;
    }

    public static void main(String[] args) throws Exception {
        watchdog(60);
        // ---- Part A: no lock vs one critical section --------------------------------------------
        int threads = 8, perThread = 500, capacity = threads * perThread;
        List<Integer> unsafe = hammer(new Before.UnsafeLot(capacity), threads, perThread);
        int unsafeDistinct = new HashSet<>(unsafe).size();
        System.out.println("A before: " + unsafe.size() + " tickets issued for a lot of " + capacity
                + "; distinct slots = " + unsafeDistinct + "; double-booked = " + (unsafe.size() - unsafeDistinct)
                + "   (observed this run, not asserted)");

        After.SafeLot safe = new After.SafeLot(capacity);
        List<Integer> tickets = hammer(safe, threads, perThread);
        check(tickets.size() == capacity, "every car got a ticket");
        check(new HashSet<>(tickets).size() == capacity, "no two cars share a slot");
        check(safe.occupied() == capacity, "occupied count matches");
        check(safe.tryPark("overflow") == -1, "a full lot says -1, not an exception");
        System.out.println("A after:  " + tickets.size() + " tickets, " + new HashSet<>(tickets).size() + " distinct slots");

        // ---- Part B: the caller composes two safe calls ------------------------------------------
        int trials = 20_000;
        int[] compound = duel(trials, () -> new Before.CheckThenActLot(1), lot -> {
            if (lot.isFull()) return 0;
            Thread.yield();         // real callers do work between the check and the act (log, price, validate);
                                    // without this the window is nanoseconds and 0 of 20000 duels showed it here
            try { lot.parkOrThrow("x"); return 1; } catch (IllegalStateException e) { return -1; }
        });
        System.out.println("B before: " + trials + " duels over the last slot; isFull() said no but parkOrThrow threw in "
                + compound[1] + " of them   (observed this run, not asserted)");

        int[] atomic = duel(trials, () -> new After.SafeLot(1), lot -> lot.tryPark("x") >= 0 ? 1 : 0);
        check(atomic[0] == trials, "exactly one of the two threads parks in every duel");
        check(atomic[1] == 0, "the atomic version never throws");
        System.out.println("B after:  " + atomic[0] + " of " + trials + " duels had exactly one winner, 0 exceptions");

        // ---- Part C: what does `synchronized` lock? ----------------------------------------------
        Thread.State onThis = stateOfCallerWhileOutsiderHoldsMonitor(new After.LocksOnThis());
        Thread.State onPrivate = stateOfCallerWhileOutsiderHoldsMonitor(new After.LocksPrivately());
        check(onThis == Thread.State.BLOCKED, "a synchronized method waits for an outsider who holds `this`");
        check(onPrivate == Thread.State.TERMINATED, "a private lock is unaffected by an outsider locking the object");
        System.out.println("C: outsider holds synchronized(lot) -> park() on LocksOnThis is " + onThis
                + ", on LocksPrivately is " + onPrivate);

        After.Facts facts = new After.Facts();
        boolean[] instance = facts.instanceMethod();
        check(instance[0] && !instance[1], "instance synchronized holds this, not the Class");
        check(After.Facts.staticMethod()[0], "static synchronized holds the Class object");
        check(facts.outerThenInner(), "synchronized is reentrant: inner() re-entered the lock outer() held");
        check(new After.A().lock == new After.B().lock, "two unrelated classes share ONE interned string-literal lock");
        Object boxedA = 5, boxedB = 5;                               // autoboxed: small Integers come from a shared cache
        check(boxedA == boxedB, "two unrelated owners of a boxed 5 share ONE monitor");
        System.out.println("C: instance->this, static->Class, reentrant; \"LOCK\" literals and small boxed Integers are shared monitors");

        System.out.println("01_synchronized: all checks passed");
    }
}
