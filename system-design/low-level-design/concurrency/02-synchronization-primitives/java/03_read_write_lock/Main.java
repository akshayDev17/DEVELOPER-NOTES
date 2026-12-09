/*
 * ReentrantReadWriteLock: many readers OR one writer. It pays off only when reads dominate and a read
 * takes real time; its rules (no upgrade, a "read" that mutates is not a read) are where people get hurt.
 *
 * Part A: readers really do share the lock (a plain lock cannot do this).
 * Part B: the compatibility rules, checked one by one: no upgrade, downgrade OK, no Condition on the read lock.
 * Part C: readers need the lock too, or they see half-finished updates (torn snapshots).
 * Part D: a "get" that mutates (hit counter, LRU order) is a write.
 *
 * Races are nondeterministic: "before" sections PRINT what they observed and never assert that a race
 * happened. Every assert below holds on every run.
 *
 * Run:  javac -Xlint:all -d out Main.java && java -cp out Main
 */
import java.util.concurrent.BrokenBarrierException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.Lock;
import java.util.concurrent.locks.ReentrantLock;
import java.util.concurrent.locks.ReentrantReadWriteLock;
import java.util.function.BooleanSupplier;
import java.util.function.IntConsumer;

final class Before {
    /** Writers lock; readers "only look", so they do not. Count and table can be seen out of step. */
    static class HalfSafeBoard {
        private final String[] table = new String[20];
        private int count;

        synchronized void park(int slot, String plate) { table[slot] = plate; count++; }
        synchronized void leave(int slot) { table[slot] = null; count--; }

        /** @return true when the snapshot is internally consistent. */
        boolean snapshotIsConsistent() {
            int listed = 0;
            for (String s : table) if (s != null) listed++;
            return listed == count;                      // count may already include (or not yet include) a slot
        }
    }

    /** A "read" lock around a method that writes. */
    static class MutatingGet {
        private final ReentrantReadWriteLock rw = new ReentrantReadWriteLock();
        int hits;

        void get() {
            rw.readLock().lock();
            try { hits++; } finally { rw.readLock().unlock(); }   // many threads can be here at once
        }
    }
}

final class After {
    static class Board {
        private final ReentrantReadWriteLock rw = new ReentrantReadWriteLock();
        private final String[] table = new String[20];
        private int count;

        void park(int slot, String plate) {
            rw.writeLock().lock();
            try { table[slot] = plate; count++; } finally { rw.writeLock().unlock(); }
        }

        void leave(int slot) {
            rw.writeLock().lock();
            try { table[slot] = null; count--; } finally { rw.writeLock().unlock(); }
        }

        boolean snapshotIsConsistent() {
            rw.readLock().lock();                        // readers share; writers wait until they are all out
            try {
                int listed = 0;
                for (String s : table) if (s != null) listed++;
                return listed == count;
            } finally {
                rw.readLock().unlock();
            }
        }
    }

    static class CountingGet {
        private final ReentrantReadWriteLock rw = new ReentrantReadWriteLock();
        private int hits;

        void get() {
            rw.writeLock().lock();                       // it mutates, so it is a write
            try { hits++; } finally { rw.writeLock().unlock(); }
        }

        int hits() {
            rw.readLock().lock();
            try { return hits; } finally { rw.readLock().unlock(); }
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

    /** Run `body` on another thread and return what it returned. */
    static boolean onOtherThread(BooleanSupplier body) throws InterruptedException {
        AtomicBoolean result = new AtomicBoolean();
        Thread t = daemon(() -> result.set(body.getAsBoolean()));
        t.start();
        join(t);
        return result.get();
    }

    static boolean tryFor(Lock lock, long ms) {
        try {
            if (!lock.tryLock(ms, TimeUnit.MILLISECONDS)) return false;
            lock.unlock();
            return true;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    /** Three threads take `lock`, then each waits at a barrier for the other two WHILE holding it. */
    static boolean threeInsideTogether(Lock lock) throws InterruptedException {
        CyclicBarrier together = new CyclicBarrier(3);
        AtomicInteger passed = new AtomicInteger();
        Thread[] pool = new Thread[3];
        for (int i = 0; i < 3; i++) {
            pool[i] = daemon(() -> {
                lock.lock();
                try {
                    together.await(300, TimeUnit.MILLISECONDS);
                    passed.incrementAndGet();
                } catch (TimeoutException | BrokenBarrierException e) {
                    // someone else could not get in, so the barrier never filled
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                } finally {
                    lock.unlock();
                }
            });
            pool[i].start();
        }
        for (Thread t : pool) join(t);
        return passed.get() == 3;
    }

    /** One writer flips slots while `readers` threads take snapshots. Returns the number of inconsistent snapshots. */
    static long tornSnapshots(IntConsumer park, IntConsumer leave,
                              BooleanSupplier snapshotOk) throws InterruptedException {
        AtomicBoolean writerDone = new AtomicBoolean();
        AtomicLong torn = new AtomicLong();
        CountDownLatch start = new CountDownLatch(1);
        Thread writer = daemon(() -> {
            try { start.await(); } catch (InterruptedException e) { return; }
            for (int i = 0; i < 200_000; i++) { park.accept(i % 20); leave.accept(i % 20); }
            writerDone.set(true);
        });
        Thread[] readers = new Thread[3];
        for (int r = 0; r < readers.length; r++) {
            readers[r] = daemon(() -> {
                try { start.await(); } catch (InterruptedException e) { return; }
                while (!writerDone.get()) if (!snapshotOk.getAsBoolean()) torn.incrementAndGet();
            });
            readers[r].start();
        }
        writer.start();
        start.countDown();
        join(writer);
        for (Thread t : readers) join(t);
        return torn.get();
    }

    static void hammerGet(Runnable get, int threads, int perThread) throws InterruptedException {
        CountDownLatch start = new CountDownLatch(1);
        Thread[] pool = new Thread[threads];
        for (int t = 0; t < threads; t++) {
            pool[t] = daemon(() -> {
                try { start.await(); } catch (InterruptedException e) { return; }
                for (int i = 0; i < perThread; i++) get.run();
            });
            pool[t].start();
        }
        start.countDown();
        for (Thread t : pool) join(t);
    }

    public static void main(String[] args) throws Exception {
        watchdog(60);

        // ---- Part A: readers share ----------------------------------------------------------------
        ReentrantReadWriteLock rw = new ReentrantReadWriteLock();
        check(threeInsideTogether(rw.readLock()), "three readers can all be inside at once");
        check(!threeInsideTogether(new ReentrantLock()), "a plain lock lets only one of them in, so the barrier never fills");
        check(!threeInsideTogether(rw.writeLock()), "the write lock is exclusive too");
        System.out.println("A: 3 readers inside together on the read lock = yes; on a plain lock / the write lock = no");

        // ---- Part B: the compatibility rules ------------------------------------------------------
        ReentrantReadWriteLock r = new ReentrantReadWriteLock();

        r.readLock().lock();                                     // main is a reader
        check(onOtherThread(() -> tryFor(r.readLock(), 200)), "reader + reader: allowed");
        check(!onOtherThread(() -> tryFor(r.writeLock(), 100)), "reader blocks a writer");
        check(!tryFor(r.writeLock(), 200), "NO UPGRADE: the thread that holds the read lock cannot get the write lock");
        r.readLock().unlock();

        r.writeLock().lock();                                    // main is the writer
        check(!onOtherThread(() -> tryFor(r.readLock(), 100)), "writer blocks a reader");
        r.readLock().lock();                                     // DOWNGRADE: take read while holding write ...
        r.writeLock().unlock();                                  // ... then drop write; main now holds only read
        check(!r.isWriteLocked() && r.getReadHoldCount() == 1, "downgraded: holding read only");
        check(onOtherThread(() -> tryFor(r.readLock(), 200)), "after downgrade other readers may enter");
        check(!onOtherThread(() -> tryFor(r.writeLock(), 100)), "after downgrade no other writer may enter");
        r.readLock().unlock();

        r.writeLock().lock();                                    // the write lock is reentrant too
        r.writeLock().lock();
        check(r.getWriteHoldCount() == 2, "write lock re-entered: hold count 2");
        r.writeLock().unlock();
        r.writeLock().unlock();
        check(!r.isWriteLocked(), "two unlocks release it");

        try { r.readLock().newCondition(); throw new AssertionError("expected UnsupportedOperationException"); }
        catch (UnsupportedOperationException expected) { /* only the write lock has Conditions */ }
        check(r.writeLock().newCondition() != null, "the write lock does support Condition");

        // Re-entrant read while a writer is queued must still work, or readers would deadlock themselves.
        r.readLock().lock();
        Thread queuedWriter = daemon(() -> { r.writeLock().lock(); r.writeLock().unlock(); });
        queuedWriter.start();
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (!r.hasQueuedThreads()) {
            check(System.nanoTime() < deadline, "the writer never queued");
            Thread.sleep(1);
        }
        check(r.readLock().tryLock(), "a thread already holding the read lock may re-enter it even with a writer queued");
        r.readLock().unlock();
        r.readLock().unlock();
        join(queuedWriter);
        System.out.println("B: reader+reader ok; reader blocks writer; no upgrade; downgrade ok; write lock reentrant; no Condition on read lock; re-entrant read ok");

        // ---- Part C: readers need the lock too ----------------------------------------------------
        Before.HalfSafeBoard half = new Before.HalfSafeBoard();
        long tornBefore = tornSnapshots(slot -> half.park(slot, "KA-01"), half::leave, half::snapshotIsConsistent);
        System.out.println("C before: writers locked, readers did not -> " + tornBefore
                + " inconsistent snapshots seen   (observed this run, not asserted)");

        After.Board board = new After.Board();
        long tornAfter = tornSnapshots(s -> board.park(s, "KA-01"), board::leave, board::snapshotIsConsistent);
        check(tornAfter == 0, "with the read lock every snapshot is consistent");
        System.out.println("C after:  readers take the read lock -> " + tornAfter + " inconsistent snapshots");

        // ---- Part D: a get that mutates is a write ------------------------------------------------
        int threads = 4, perThread = 100_000;
        Before.MutatingGet bad = new Before.MutatingGet();
        hammerGet(bad::get, threads, perThread);
        System.out.println("D before: hits counted under the READ lock = " + bad.hits + " of " + (threads * perThread)
                + "   (observed this run, not asserted)");

        After.CountingGet good = new After.CountingGet();
        hammerGet(good::get, threads, perThread);
        check(good.hits() == threads * perThread, "under the write lock no hit is lost");
        System.out.println("D after:  hits counted under the WRITE lock = " + good.hits() + " of " + (threads * perThread));

        System.out.println("03_read_write_lock: all checks passed");
    }
}
