/*
 * ReentrantLock: the same mutual exclusion as synchronized, but explicit. You get what synchronized
 * cannot offer (tryLock, timeouts, interruptible waits, fairness) and you take on one duty: unlock in finally.
 *
 * Part A: lock() without try/finally leaks the lock the first time the body throws.
 * Part B: tryLock with a timeout: give up instead of queueing forever.
 * Part C: waiting for the lock can be interrupted with a Lock; not with synchronized. Thread states differ too.
 * Part D: reentrancy and the hold count.
 * Part E: fair vs non-fair, OBSERVED only (numbers vary run to run and machine to machine).
 *
 * Run:  javac -Xlint:all -d out Main.java && java -cp out Main
 */
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.ReentrantLock;

final class Before {
    /** lock() ... unlock() with nothing guaranteeing the unlock. */
    static class Kiosk {
        final ReentrantLock lock = new ReentrantLock();
        int charged;

        void charge(boolean cardDeclined) {
            lock.lock();
            if (cardDeclined) throw new IllegalStateException("card declined");   // unlock() below never runs
            charged++;
            lock.unlock();
        }
    }
}

final class After {
    static class Kiosk {
        final ReentrantLock lock = new ReentrantLock();
        private int charged;

        void charge(boolean cardDeclined) {
            lock.lock();                          // outside the try: if lock() itself fails there is nothing to unlock
            try {
                if (cardDeclined) throw new IllegalStateException("card declined");
                charged++;
            } finally {
                lock.unlock();                    // runs on return AND on exception
            }
        }

        /** Gives up after timeoutMs instead of queueing forever. */
        boolean tryCharge(long timeoutMs) throws InterruptedException {
            if (!lock.tryLock(timeoutMs, TimeUnit.MILLISECONDS)) return false;
            try { charged++; return true; } finally { lock.unlock(); }
        }

        /** Reentrancy: outer() holds the lock and calls inner(), which locks it again. No self-deadlock. */
        int outer() {
            lock.lock();
            try { return inner(); } finally { lock.unlock(); }
        }

        private int inner() {
            lock.lock();
            try { return lock.getHoldCount(); } finally { lock.unlock(); }
        }

        int charged() {
            lock.lock();
            try { return charged; } finally { lock.unlock(); }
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

    static void awaitState(Thread t, Thread.State wanted) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (t.getState() != wanted) {
            check(System.nanoTime() < deadline, "thread never reached " + wanted + ", stuck in " + t.getState());
            Thread.sleep(1);
        }
    }

    /** Can ANOTHER thread get this lock within timeoutMs? (A thread that already holds it would succeed by reentrancy.) */
    static boolean otherThreadCanLock(ReentrantLock lock, long timeoutMs) throws InterruptedException {
        AtomicBoolean got = new AtomicBoolean();
        Thread other = daemon(() -> {
            try {
                if (lock.tryLock(timeoutMs, TimeUnit.MILLISECONDS)) { got.set(true); lock.unlock(); }
            } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        });
        other.start();
        join(other);
        return got.get();
    }

    /** Holds `lock` in a helper thread until the returned latch is counted down. */
    static CountDownLatch holdInBackground(ReentrantLock lock) throws InterruptedException {
        CountDownLatch held = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        Thread holder = daemon(() -> {
            lock.lock();
            try {
                held.countDown();
                release.await();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } finally {
                lock.unlock();
            }
        });
        holder.start();
        check(held.await(5, TimeUnit.SECONDS), "holder never got the lock");
        return release;
    }

    /** `threads` threads hammer one lock for `millis`; returns acquisitions per thread. */
    static long[] contend(boolean fair, int threads, long millis) throws InterruptedException {
        ReentrantLock lock = new ReentrantLock(fair);
        CountDownLatch start = new CountDownLatch(1);
        AtomicBoolean stop = new AtomicBoolean();
        long[] counts = new long[threads];
        Thread[] pool = new Thread[threads];
        for (int t = 0; t < threads; t++) {
            int id = t;
            pool[t] = daemon(() -> {
                try { start.await(); } catch (InterruptedException e) { return; }
                long mine = 0;
                while (!stop.get()) {
                    lock.lock();
                    try { mine++; } finally { lock.unlock(); }
                }
                counts[id] = mine;
            });
            pool[t].start();
        }
        start.countDown();
        Thread.sleep(millis);
        stop.set(true);
        for (Thread t : pool) join(t);
        return counts;
    }

    static String describe(long[] counts) {
        long total = 0, min = Long.MAX_VALUE, max = 0;
        for (long c : counts) { total += c; min = Math.min(min, c); max = Math.max(max, c); }
        return "total=" + total + " per-thread min=" + min + " max=" + max;
    }

    public static void main(String[] args) throws Exception {
        watchdog(60);

        // ---- Part A: unlock in finally ------------------------------------------------------------
        Before.Kiosk bad = new Before.Kiosk();
        try { bad.charge(true); throw new AssertionError("expected a declined card"); }
        catch (IllegalStateException expected) { /* the body threw, as designed */ }
        check(bad.lock.isLocked(), "before: the lock is still held after the exception");
        check(!otherThreadCanLock(bad.lock, 100), "before: every other thread is now locked out");
        System.out.println("A before: after ONE declined card the kiosk lock is held forever (isLocked=" + bad.lock.isLocked() + ")");

        After.Kiosk good = new After.Kiosk();
        try { good.charge(true); throw new AssertionError("expected a declined card"); }
        catch (IllegalStateException expected) { /* same failure */ }
        check(!good.lock.isLocked(), "after: finally released the lock");
        check(otherThreadCanLock(good.lock, 1000), "after: other threads can still charge");
        try { new ReentrantLock().unlock(); throw new AssertionError("expected IMSE"); }
        catch (IllegalMonitorStateException expected) { /* unlocking a lock you do not hold is an error */ }
        System.out.println("A after:  lock released by finally; unlock() without holding throws IllegalMonitorStateException");

        // ---- Part B: tryLock with a timeout -------------------------------------------------------
        After.Kiosk busy = new After.Kiosk();
        CountDownLatch release = holdInBackground(busy.lock);
        long t0 = System.nanoTime();
        check(!busy.tryCharge(50), "kiosk is busy: tryCharge gives up");
        long waitedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - t0);
        check(waitedMs >= 40, "it did wait about the timeout before giving up");
        release.countDown();
        check(busy.tryCharge(5000), "once the holder leaves, tryCharge succeeds");
        check(busy.charged() == 1, "exactly the one successful charge");
        System.out.println("B: tryCharge(50 ms) on a busy kiosk returned false after ~" + waitedMs + " ms, then succeeded when free");

        // ---- Part C: interruptible waits and thread states ----------------------------------------
        ReentrantLock held = new ReentrantLock();
        held.lock();                                             // main holds it
        AtomicBoolean gotInterrupted = new AtomicBoolean();
        Thread viaLock = daemon(() -> {
            try { held.lockInterruptibly(); held.unlock(); }
            catch (InterruptedException e) { gotInterrupted.set(true); }
        });
        viaLock.start();
        awaitState(viaLock, Thread.State.WAITING);               // a thread parked on a Lock shows as WAITING
        viaLock.interrupt();
        join(viaLock);
        check(gotInterrupted.get(), "lockInterruptibly gave up when interrupted");
        held.unlock();

        Object monitor = new Object();
        AtomicBoolean interruptFlagSurvived = new AtomicBoolean();
        CountDownLatch mainHoldsMonitor = new CountDownLatch(1);
        Thread viaMonitor = daemon(() -> {
            mainHoldsMonitor.countDown();
            synchronized (monitor) { interruptFlagSurvived.set(Thread.currentThread().isInterrupted()); }
        });
        Thread.State monitorWaiterState;
        synchronized (monitor) {                                 // main holds the monitor
            viaMonitor.start();
            check(mainHoldsMonitor.await(5, TimeUnit.SECONDS), "monitor waiter started");
            awaitState(viaMonitor, Thread.State.BLOCKED);        // a thread waiting to enter synchronized shows as BLOCKED
            viaMonitor.interrupt();
            Thread.sleep(100);
            monitorWaiterState = viaMonitor.getState();          // still BLOCKED: interrupt did not wake it
        }
        join(viaMonitor);
        check(monitorWaiterState == Thread.State.BLOCKED, "interrupt cannot pull a thread out of synchronized entry");
        check(interruptFlagSurvived.get(), "the interrupt was only recorded as a flag; it got in later");
        System.out.println("C: blocked on Lock -> WAITING, interruptible; blocked on synchronized -> BLOCKED, interrupt ignored until it gets in");

        // ---- Part D: reentrancy -------------------------------------------------------------------
        After.Kiosk re = new After.Kiosk();
        check(re.outer() == 2, "inner() saw a hold count of 2 inside outer()");
        ReentrantLock twice = new ReentrantLock();
        twice.lock();
        twice.lock();
        check(twice.getHoldCount() == 2, "two lock() calls = hold count 2");
        twice.unlock();
        check(twice.isLocked() && !otherThreadCanLock(twice, 100), "one unlock() is not enough: still held");
        twice.unlock();
        check(!twice.isLocked() && otherThreadCanLock(twice, 1000), "the second unlock() frees it");
        System.out.println("D: each lock() needs its own unlock(); outer->inner sees hold count 2 and does not deadlock");

        // ---- Part E: fairness, observed only ------------------------------------------------------
        check(new ReentrantLock(true).isFair() && !new ReentrantLock().isFair(), "default is non-fair");
        long[] unfair = contend(false, 4, 300);
        long[] fair = contend(true, 4, 300);
        System.out.println("E non-fair: " + describe(unfair) + "   (observed this run, not asserted)");
        System.out.println("E fair:     " + describe(fair) + "   (observed this run, not asserted)");

        System.out.println("02_reentrant_lock: all checks passed");
    }
}
