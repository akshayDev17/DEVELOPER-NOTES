/*
 * wait/notify and Condition: block until a PREDICATE about shared state becomes true.
 * The lock protects the state; the wait-set is only where sleeping threads queue up.
 *
 * Part A: you must hold the lock to wait or signal.
 * Part B: `if (!ready) wait()` vs `while (!ready) wait()`: two waiters, one slot freed.
 * Part C: one monitor has ONE wait-set, so notify() can wake the wrong waiter; Condition gives each predicate its own.
 * Part D: a timed wait loop that does not restart the full timeout after every wake-up.
 *
 * "Before" sections PRINT what they observed and never assert that a bad outcome happened.
 *
 * Run:  javac -Xlint:all -d out Main.java && java -cp out Main
 */
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.ReentrantLock;

final class Before {
    /** A driver waits for a free slot. `if` checks the predicate once, before sleeping, and never again. */
    static class IfSlots {
        private int free;
        synchronized void take() throws InterruptedException {
            if (free == 0) wait();                       // wakes up, and trusts that a slot is there
            free--;
        }
        synchronized void give() { free++; notifyAll(); }
        synchronized int free() { return free; }
    }

    /** Two kinds of waiter share ONE monitor, so they share one wait-set. */
    static class OneMonitor {
        private boolean slotAvailable;
        private boolean gateOpen;

        synchronized void awaitSlot() throws InterruptedException { while (!slotAvailable) wait(); slotAvailable = false; }
        synchronized void awaitGate() throws InterruptedException { while (!gateOpen) wait(); }
        synchronized void freeSlotNotify()    { slotAvailable = true; notify(); }       // wakes ONE waiter: which one is unspecified
        synchronized void freeSlotNotifyAll() { slotAvailable = true; notifyAll(); }    // wakes all; each rechecks its own predicate
        synchronized void openGate()          { gateOpen = true; notifyAll(); }
    }
}

final class After {
    /** The textbook form: loop on the predicate. A wake-up only means "look again". */
    static class Slots {
        private int free;
        private int lowestFree;
        synchronized void take() throws InterruptedException {
            while (free == 0) wait();
            free--;
            lowestFree = Math.min(lowestFree, free);
        }
        synchronized void give() { free++; notifyAll(); }
        synchronized int free() { return free; }
        synchronized int lowestFree() { return lowestFree; }
    }

    /** One lock, one Condition per predicate: signal() reaches only the threads that care. */
    static class TwoConditions {
        private final ReentrantLock lock = new ReentrantLock();
        private final Condition slotFreed = lock.newCondition();
        private final Condition gateOpened = lock.newCondition();
        private boolean slotAvailable;
        private boolean gateOpen;

        void awaitSlot() throws InterruptedException {
            lock.lock();
            try {
                while (!slotAvailable) slotFreed.await();
                slotAvailable = false;
            } finally {
                lock.unlock();
            }
        }

        void awaitGate() throws InterruptedException {
            lock.lock();
            try { while (!gateOpen) gateOpened.await(); } finally { lock.unlock(); }
        }

        /** Waits up to `ms` in total, however many times it is woken: awaitNanos returns what is LEFT. */
        boolean awaitSlotWithin(long ms) throws InterruptedException {
            long nanos = TimeUnit.MILLISECONDS.toNanos(ms);
            lock.lock();
            try {
                while (!slotAvailable) {
                    if (nanos <= 0) return false;
                    nanos = slotFreed.awaitNanos(nanos);
                }
                slotAvailable = false;
                return true;
            } finally {
                lock.unlock();
            }
        }

        void freeSlot() {
            lock.lock();
            try { slotAvailable = true; slotFreed.signal(); } finally { lock.unlock(); }
        }

        void openGate() {
            lock.lock();
            try { gateOpen = true; gateOpened.signal(); } finally { lock.unlock(); }
        }
    }
}

public class Main {
    interface Interruptible { void run() throws InterruptedException; }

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

    static Thread start(Interruptible body, AtomicInteger doneCounter) {
        Thread t = new Thread(() -> {
            try {
                body.run();
                if (doneCounter != null) doneCounter.incrementAndGet();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
        t.setDaemon(true);
        t.start();
        return t;
    }

    static void join(Thread t) throws InterruptedException {
        t.join(10_000);
        check(!t.isAlive(), "thread did not finish within 10 s");
    }

    static void awaitState(Thread t, Thread.State wanted) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (t.getState() != wanted) {
            check(System.nanoTime() < deadline, "thread never reached " + wanted + ", stuck in " + t.getState());
            Thread.sleep(1);
        }
    }

    public static void main(String[] args) throws Exception {
        watchdog(60);

        // ---- Part A: hold the lock to wait or signal ----------------------------------------------
        Object monitor = new Object();
        try { monitor.wait(); throw new AssertionError("expected IllegalMonitorStateException"); }
        catch (IllegalMonitorStateException expected) { /* wait() outside synchronized */ }
        try { monitor.notify(); throw new AssertionError("expected IllegalMonitorStateException"); }
        catch (IllegalMonitorStateException expected) { /* notify() outside synchronized */ }
        ReentrantLock lock = new ReentrantLock();
        Condition cond = lock.newCondition();
        try { cond.await(); throw new AssertionError("expected IllegalMonitorStateException"); }
        catch (IllegalMonitorStateException expected) { /* await() without lock() */ }
        try { cond.signal(); throw new AssertionError("expected IllegalMonitorStateException"); }
        catch (IllegalMonitorStateException expected) { /* signal() without lock() */ }
        System.out.println("A: wait/notify outside synchronized and await/signal without lock() all throw IllegalMonitorStateException");

        // ---- Part B: if vs while ------------------------------------------------------------------
        Before.IfSlots ifSlots = new Before.IfSlots();
        Thread i1 = start(ifSlots::take, null);
        Thread i2 = start(ifSlots::take, null);
        awaitState(i1, Thread.State.WAITING);
        awaitState(i2, Thread.State.WAITING);               // both are asleep in wait(); the lot is full
        ifSlots.give();                                     // ONE slot freed, notifyAll() wakes BOTH
        i1.join(2000);
        i2.join(2000);
        System.out.println("B before: one slot freed, two drivers woke, `if` rechecked nothing -> free slots = " + ifSlots.free()
                + " (a negative count of slots)   (observed this run, not asserted)");

        After.Slots slots = new After.Slots();
        AtomicInteger parked = new AtomicInteger();
        Thread w1 = start(slots::take, parked);
        Thread w2 = start(slots::take, parked);
        awaitState(w1, Thread.State.WAITING);
        awaitState(w2, Thread.State.WAITING);
        slots.give();                                       // one slot freed, both woken, only one may proceed
        long patience = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (w1.getState() != Thread.State.TERMINATED && w2.getState() != Thread.State.TERMINATED) {
            check(System.nanoTime() < patience, "neither driver parked");
            Thread.sleep(1);
        }
        Thread loser = w1.getState() == Thread.State.TERMINATED ? w2 : w1;
        awaitState(loser, Thread.State.WAITING);            // the other one rechecked, saw 0 free, and went back to sleep
        check(parked.get() == 1, "exactly one driver parked after one slot was freed");
        check(slots.free() == 0, "the slot is used up");
        slots.give();                                       // second slot
        join(w1);
        join(w2);
        check(parked.get() == 2, "both parked once two slots had been freed");
        check(slots.lowestFree() >= 0 && slots.free() == 0, "the free count never went negative");
        System.out.println("B after:  while-loop -> one slot freed, one driver parked, the other waited again; lowest free count ever = "
                + slots.lowestFree());

        // ---- Part C: one wait-set vs one Condition per predicate ----------------------------------
        Before.OneMonitor one = new Before.OneMonitor();
        AtomicInteger slotDone = new AtomicInteger();
        AtomicInteger gateDone = new AtomicInteger();
        Thread gateWaiter = start(one::awaitGate, gateDone);   // enters the wait-set FIRST
        awaitState(gateWaiter, Thread.State.WAITING);
        Thread slotWaiter = start(one::awaitSlot, slotDone);
        awaitState(slotWaiter, Thread.State.WAITING);
        one.freeSlotNotify();                               // a slot is free; notify() picks ONE of the two sleepers
        slotWaiter.join(500);
        System.out.println("C before: slot freed with notify(); the slot waiter " + (slotWaiter.isAlive() ? "was NOT woken (lost signal)" : "was woken")
                + " on this JVM   (observed this run, not asserted; the spec leaves the choice open)");
        one.freeSlotNotifyAll();                            // cleanup that is always safe
        one.openGate();
        join(slotWaiter);
        join(gateWaiter);

        Before.OneMonitor all = new Before.OneMonitor();
        AtomicInteger slotDone2 = new AtomicInteger();
        AtomicInteger gateDone2 = new AtomicInteger();
        Thread g2 = start(all::awaitGate, gateDone2);
        awaitState(g2, Thread.State.WAITING);
        Thread s2 = start(all::awaitSlot, slotDone2);
        awaitState(s2, Thread.State.WAITING);
        all.freeSlotNotifyAll();                            // wake everyone; each rechecks ITS predicate
        join(s2);
        check(slotDone2.get() == 1 && gateDone2.get() == 0, "notifyAll: the slot waiter proceeds, the gate waiter goes back to sleep");
        all.openGate();
        join(g2);

        After.TwoConditions two = new After.TwoConditions();
        AtomicInteger slotDone3 = new AtomicInteger();
        AtomicInteger gateDone3 = new AtomicInteger();
        Thread g3 = start(two::awaitGate, gateDone3);
        awaitState(g3, Thread.State.WAITING);
        Thread s3 = start(two::awaitSlot, slotDone3);
        awaitState(s3, Thread.State.WAITING);
        two.freeSlot();                                     // signal() on slotFreed reaches only slot waiters
        join(s3);
        check(slotDone3.get() == 1 && gateDone3.get() == 0, "signal reached the slot waiter; the gate waiter was never involved");
        two.openGate();
        join(g3);
        check(gateDone3.get() == 1, "and the gate waiter proceeds when ITS condition is signalled");
        System.out.println("C after:  notifyAll() fixes the lost signal; two Conditions fix it without waking the wrong thread at all");

        // ---- Part D: a timed wait that keeps its deadline -----------------------------------------
        After.TwoConditions timed = new After.TwoConditions();
        long t0 = System.nanoTime();
        check(!timed.awaitSlotWithin(100), "nobody freed a slot: the wait gives up and says so");
        long elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - t0);
        check(elapsedMs >= 90, "it waited about the full 100 ms first (elapsed " + elapsedMs + " ms)");
        timed.freeSlot();
        check(timed.awaitSlotWithin(100), "with a slot available the wait returns true at once");
        System.out.println("D: awaitSlotWithin(100) returned false after ~" + elapsedMs + " ms, then true once a slot was free");

        System.out.println("06_wait_notify_condition: all checks passed");
    }
}
