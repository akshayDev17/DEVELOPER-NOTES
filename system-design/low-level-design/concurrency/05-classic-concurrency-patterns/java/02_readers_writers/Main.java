/*
 * Readers-writers: many readers OR one writer. ReadWriteLock, its traps, and when it is NOT worth it.
 *
 * Spine: an occupancy board. Gates park/unpark (write); display screens read.
 * Invariant the readers check: sum(per-floor counts) == total. It needs TWO fields read together.
 *
 * Part 1  Board: no lock vs synchronized vs ReentrantReadWriteLock.
 *         ASSERTED: locked versions never show a torn snapshot. Unlocked version only REPORTED.
 * Part 2  Rules of ReentrantReadWriteLock, single-threaded so the outcome is deterministic. ASSERTED.
 *           - read -> write upgrade never succeeds while you hold the read lock
 *           - write -> read downgrade works
 *           - the read lock has no Condition
 * Part 3  Writer starvation: a hand-rolled reader-preference lock vs the JDK lock under the SAME
 *         overlapping readers. REPORTED only: starvation is a timing outcome.
 * Part 4  When the optimisation is NOT worth it: ops/ms grid, 8 threads. REPORTED only (no JMH,
 *         one machine, JIT noise: read the shape, not the digits). ASSERTED: no write was lost.
 *
 * Run:  javac -Xlint:all -d out Main.java && java -cp out Main
 */
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.LockSupport;
import java.util.concurrent.locks.ReentrantReadWriteLock;

// ------------------------------------------------------------------ Part 1: the board

interface Board {
    void park(int floor);
    void unpark(int floor);
    /** {sum of per-floor counts, total}. Equal in every consistent state. */
    int[] snapshot();
}

/** No lock at all: readers can land between the two writes. */
final class UnsafeBoard implements Board {
    private final int[] floors;
    private int total;
    UnsafeBoard(int floorCount) { floors = new int[floorCount]; }
    @Override public void park(int f)   { floors[f]++; total++; }
    @Override public void unpark(int f) { floors[f]--; total--; }
    @Override public int[] snapshot() {
        int sum = 0;
        for (int c : floors) sum += c;
        return new int[] {sum, total};
    }
}

final class SyncBoard implements Board {
    private final int[] floors;
    private int total;
    SyncBoard(int floorCount) { floors = new int[floorCount]; }
    @Override public synchronized void park(int f)   { floors[f]++; total++; }
    @Override public synchronized void unpark(int f) { floors[f]--; total--; }
    @Override public synchronized int[] snapshot() {
        int sum = 0;
        for (int c : floors) sum += c;
        return new int[] {sum, total};
    }
}

final class RwBoard implements Board {
    private final ReentrantReadWriteLock rw = new ReentrantReadWriteLock();
    private final int[] floors;
    private int total;
    RwBoard(int floorCount) { floors = new int[floorCount]; }

    @Override public void park(int f) {
        rw.writeLock().lock();
        try { floors[f]++; total++; } finally { rw.writeLock().unlock(); }
    }
    @Override public void unpark(int f) {
        rw.writeLock().lock();
        try { floors[f]--; total--; } finally { rw.writeLock().unlock(); }
    }
    @Override public int[] snapshot() {
        rw.readLock().lock();                 // many readers at once: snapshot() writes nothing
        try {
            int sum = 0;
            for (int c : floors) sum += c;
            return new int[] {sum, total};
        } finally {
            rw.readLock().unlock();
        }
    }
}

// ------------------------------------------------------------------ Part 3: a reader-preference lock

/** The textbook "first readers-writers" lock: a new reader may enter even if a writer is waiting. */
final class ReaderPreferenceLock {
    private int readers;
    private boolean writing;

    synchronized void lockRead() throws InterruptedException {
        while (writing) wait();
        readers++;
    }
    synchronized void unlockRead() {
        if (--readers == 0) notifyAll();
    }
    synchronized void lockWrite() throws InterruptedException {
        while (writing || readers > 0) wait();
        writing = true;
    }
    synchronized void unlockWrite() {
        writing = false;
        notifyAll();
    }
}

// ------------------------------------------------------------------ Part 4: stores for the grid

interface Store {
    /** Reads every slot `reps` times and returns the total. A longer read = a longer critical section. */
    long read(int reps);
    void write(int slot);
    long sum();
}

final class SyncStore implements Store {
    private final int[] data;
    SyncStore(int n) { data = new int[n]; }
    @Override public synchronized long read(int reps) {
        long s = 0;
        for (int r = 0; r < reps; r++) for (int v : data) s += v;
        return s;
    }
    @Override public synchronized void write(int slot) { data[slot]++; }
    @Override public synchronized long sum() { long s = 0; for (int v : data) s += v; return s; }
}

final class RwStore implements Store {
    private final ReentrantReadWriteLock rw = new ReentrantReadWriteLock();
    private final int[] data;
    RwStore(int n) { data = new int[n]; }
    @Override public long read(int reps) {
        rw.readLock().lock();
        try {
            long s = 0;
            for (int r = 0; r < reps; r++) for (int v : data) s += v;
            return s;
        } finally {
            rw.readLock().unlock();
        }
    }
    @Override public void write(int slot) {
        rw.writeLock().lock();
        try { data[slot]++; } finally { rw.writeLock().unlock(); }
    }
    @Override public long sum() { return read(1); }
}

/** No lock on the read path: readers load one volatile reference to an array nobody mutates. */
final class SnapshotStore implements Store {
    private final AtomicReference<int[]> ref;
    SnapshotStore(int n) { ref = new AtomicReference<>(new int[n]); }
    @Override public long read(int reps) {
        int[] data = ref.get();
        long s = 0;
        for (int r = 0; r < reps; r++) for (int v : data) s += v;
        return s;
    }
    @Override public void write(int slot) {          // copy-on-write: cost grows with the array
        int[] old;
        int[] copy;
        do {
            old = ref.get();
            copy = old.clone();
            copy[slot]++;
        } while (!ref.compareAndSet(old, copy));
    }
    @Override public long sum() { return read(1); }
}

public class Main {
    static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    static Thread daemon(String name, Runnable body) {
        Thread t = new Thread(body, name);
        t.setDaemon(true);
        return t;
    }

    // ---------------------------------------------------------------- Part 1

    record BoardRun(long tornReads, long reads, int finalTotal) {}

    static BoardRun runBoard(Board board, int writers) throws InterruptedException {
        final int floors = 4, readers = 4, pairsPerWriter = 100_000;
        AtomicInteger writersLeft = new AtomicInteger(writers);
        AtomicInteger torn = new AtomicInteger();
        AtomicInteger reads = new AtomicInteger();
        List<Thread> threads = new ArrayList<>();
        for (int w = 0; w < writers; w++) {
            final int floor = w % floors;
            threads.add(daemon("writer-" + w, () -> {
                for (int i = 0; i < pairsPerWriter; i++) { board.park(floor); board.unpark(floor); }
                writersLeft.decrementAndGet();
            }));
        }
        for (int r = 0; r < readers; r++) {
            threads.add(daemon("reader-" + r, () -> {
                while (writersLeft.get() > 0) {
                    int[] s = board.snapshot();
                    reads.incrementAndGet();
                    if (s[0] != s[1]) torn.incrementAndGet();
                }
            }));
        }
        threads.forEach(Thread::start);
        for (Thread t : threads) t.join(30_000);
        check(threads.stream().noneMatch(Thread::isAlive), "board run did not finish");
        return new BoardRun(torn.get(), reads.get(), board.snapshot()[1]);
    }

    static void part1() throws InterruptedException {
        // One writer isolates the torn READ: no lost updates are possible with a single writer.
        BoardRun torn = runBoard(new UnsafeBoard(4), 1);
        System.out.printf("UnsafeBoard, 1 writer     : %,d torn snapshots in %,d reads [observed, not asserted]%n",
                torn.tornReads(), torn.reads());
        // Four writers add the lost-update race on `total++`.
        BoardRun lost = runBoard(new UnsafeBoard(4), 4);
        System.out.printf("UnsafeBoard, 4 writers    : final total %d after every park was matched by an unpark (0 expected) [observed, not asserted]%n",
                lost.finalTotal());
        for (Board b : new Board[] {new SyncBoard(4), new RwBoard(4)}) {
            BoardRun run = runBoard(b, 4);
            check(run.tornReads() == 0, b.getClass().getSimpleName() + ": torn snapshot seen");
            check(run.finalTotal() == 0, b.getClass().getSimpleName() + ": lost update");
            System.out.printf("%-26s: 0 torn snapshots in %,d reads; final total 0 [asserted]%n",
                    b.getClass().getSimpleName(), run.reads());
        }
    }

    // ---------------------------------------------------------------- Part 2

    static void part2() throws InterruptedException {
        ReentrantReadWriteLock rw = new ReentrantReadWriteLock();

        // Upgrade: hold READ, ask for WRITE. lock() would wait forever for ourselves; tryLock shows it.
        rw.readLock().lock();
        boolean gotWriteWhileReading = rw.writeLock().tryLock(200, TimeUnit.MILLISECONDS);
        check(!gotWriteWhileReading, "upgrade unexpectedly succeeded");
        rw.readLock().unlock();
        System.out.println("upgrade  read -> write : writeLock().tryLock(200 ms) while holding the read lock = false (lock() would hang) [asserted]");

        // Downgrade: hold WRITE, take READ, release WRITE. We keep a consistent view throughout.
        rw.writeLock().lock();
        rw.readLock().lock();
        rw.writeLock().unlock();
        check(!rw.isWriteLocked() && rw.getReadHoldCount() == 1, "downgrade failed");
        rw.readLock().unlock();
        System.out.println("downgrade write -> read: succeeded, read lock held after the write lock was released [asserted]");

        // The read lock has no Condition.
        boolean unsupported = false;
        try {
            rw.readLock().newCondition();
        } catch (UnsupportedOperationException e) {
            unsupported = true;
        }
        check(unsupported, "readLock().newCondition() should be unsupported");
        System.out.println("readLock().newCondition() throws UnsupportedOperationException [asserted]");
    }

    // ---------------------------------------------------------------- Part 3

    interface RwLockLike {
        void lockRead() throws InterruptedException;
        void unlockRead();
        void lockWrite() throws InterruptedException;
        void unlockWrite();
    }

    static RwLockLike readerPreference() {
        ReaderPreferenceLock l = new ReaderPreferenceLock();
        return new RwLockLike() {
            @Override public void lockRead() throws InterruptedException { l.lockRead(); }
            @Override public void unlockRead() { l.unlockRead(); }
            @Override public void lockWrite() throws InterruptedException { l.lockWrite(); }
            @Override public void unlockWrite() { l.unlockWrite(); }
        };
    }

    static RwLockLike jdk(boolean fair) {
        ReentrantReadWriteLock l = new ReentrantReadWriteLock(fair);
        return new RwLockLike() {
            @Override public void lockRead() { l.readLock().lock(); }
            @Override public void unlockRead() { l.readLock().unlock(); }
            @Override public void lockWrite() { l.writeLock().lock(); }
            @Override public void unlockWrite() { l.writeLock().unlock(); }
        };
    }

    /** 4 readers hold the lock for ~2 ms each, back to back, so there is nearly always a reader inside.
     *  Returns how long ONE writer waited for the lock, capped at capMillis. */
    static long writerWaitMillis(RwLockLike lock, long capMillis) throws InterruptedException {
        AtomicBoolean stop = new AtomicBoolean();
        List<Thread> readers = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            Thread r = daemon("reader-" + i, () -> {
                try {
                    while (!stop.get()) {
                        lock.lockRead();
                        try { LockSupport.parkNanos(2_000_000); } finally { lock.unlockRead(); }
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            });
            readers.add(r);
            r.start();
            Thread.sleep(1);                              // stagger so their holds overlap
        }
        Thread.sleep(20);
        AtomicBoolean writerGotIn = new AtomicBoolean();
        long start = System.nanoTime();
        Thread writer = daemon("writer", () -> {
            try {
                lock.lockWrite();
                writerGotIn.set(true);
                lock.unlockWrite();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
        writer.start();
        writer.join(capMillis);
        long waited = writerGotIn.get() ? (System.nanoTime() - start) / 1_000_000 : -1;
        stop.set(true);
        writer.interrupt();
        readers.forEach(Thread::interrupt);
        for (Thread r : readers) r.join(500);
        writer.join(500);
        return waited;
    }

    static String describe(long waited, long cap) {
        return waited < 0 ? "never got in within " + cap + " ms" : "got in after " + waited + " ms";
    }

    static void part3() throws InterruptedException {
        final long cap = 1_500;
        System.out.printf("reader-preference lock : writer %s [observed]%n", describe(writerWaitMillis(readerPreference(), cap), cap));
        System.out.printf("ReentrantReadWriteLock : writer %s [observed]%n", describe(writerWaitMillis(jdk(false), cap), cap));
        System.out.printf("ReentrantRWLock (fair) : writer %s [observed]%n", describe(writerWaitMillis(jdk(true), cap), cap));
    }

    // ---------------------------------------------------------------- Part 4

    record Cell(double opsPerMs, long writes) {}

    static Cell runCell(Store store, int threads, int writePercent, int reps, long millis) throws InterruptedException {
        final int slots = 64;
        long before = store.sum();
        AtomicBoolean stop = new AtomicBoolean();
        long[] ops = new long[threads];
        long[] writes = new long[threads];
        long[] sink = new long[threads];
        List<Thread> ts = new ArrayList<>();
        for (int t = 0; t < threads; t++) {
            final int id = t;
            ts.add(daemon("bench-" + t, () -> {
                ThreadLocalRandom rnd = ThreadLocalRandom.current();
                long n = 0, w = 0, s = 0;
                while (!stop.get()) {
                    if (rnd.nextInt(100) < writePercent) { store.write(rnd.nextInt(slots)); w++; }
                    else s += store.read(reps);
                    n++;
                }
                ops[id] = n; writes[id] = w; sink[id] = s;
            }));
        }
        ts.forEach(Thread::start);
        Thread.sleep(millis);
        stop.set(true);
        for (Thread t : ts) t.join(5_000);
        check(ts.stream().noneMatch(Thread::isAlive), "bench threads did not stop");
        long totalOps = 0, totalWrites = 0;
        for (int t = 0; t < threads; t++) { totalOps += ops[t]; totalWrites += writes[t]; }
        check(store.sum() == before + totalWrites, store.getClass().getSimpleName() + ": a write was lost");
        return new Cell(totalOps / (double) millis, totalWrites);
    }

    static void part4() throws InterruptedException {
        final int threads = 8;
        final int[] writePercents = {0, 1, 10, 50};
        final int[] repsList = {1, 400};
        // Warm-up pass so the JIT has seen every shape once.
        for (int reps : repsList) {
            for (int wp : writePercents) {
                runCell(new SyncStore(64), threads, wp, reps, 60);
                runCell(new RwStore(64), threads, wp, reps, 60);
                runCell(new SnapshotStore(64), threads, wp, reps, 60);
            }
        }
        System.out.println("ops/ms over 8 threads, 250 ms per cell (higher is better) [observed, not asserted]");
        System.out.printf("%-22s %7s | %12s %12s %12s%n", "read critical section", "write%", "synchronized", "RW lock", "snapshot");
        for (int reps : repsList) {
            for (int wp : writePercents) {
                Cell a = runCell(new SyncStore(64), threads, wp, reps, 250);
                Cell b = runCell(new RwStore(64), threads, wp, reps, 250);
                Cell c = runCell(new SnapshotStore(64), threads, wp, reps, 250);
                System.out.printf("%-22s %6d%% | %,12.0f %,12.0f %,12.0f%n",
                        reps == 1 ? "short (64 adds)" : "long (25,600 adds)", wp, a.opsPerMs(), b.opsPerMs(), c.opsPerMs());
            }
        }
    }

    public static void main(String[] args) throws Exception {
        System.out.println("== Part 1: occupancy board ==");
        part1();
        System.out.println("== Part 2: ReentrantReadWriteLock rules ==");
        part2();
        System.out.println("== Part 3: writer starvation (reported) ==");
        part3();
        System.out.println("== Part 4: when it is not worth it (reported) ==");
        part4();
        System.out.println("02_readers_writers: all asserted checks passed");
    }
}
