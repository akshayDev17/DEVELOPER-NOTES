/*
 * LongAdder: the contention-friendly counter.
 *
 *   A. Correctness: LongAdder.sum() after all threads finished is exact.
 *   B. A rough throughput comparison: synchronized vs AtomicLong vs LongAdder at 1 / 2 / 4 / 8 threads.
 *      THE NUMBERS ARE OBSERVATIONS, NOT A BENCHMARK (no JMH, one run, shared laptop, JIT noise).
 *      Nothing below asserts which one is faster; it only asserts that every counter ended exact.
 *
 * Why LongAdder cannot replace the free-spots counter: there is no compareAndSet on it, and sum() is not
 * an atomic snapshot, so you cannot write "if free > 0 then take one" with it. Use it for statistics.
 *
 * Run:  javac -Xlint:all -d out Main.java && java -cp out Main
 */
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.atomic.LongAdder;
import java.util.function.IntConsumer;
import java.util.function.Supplier;

public class Main {
    static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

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
            th.join(60_000);
            if (th.isAlive()) throw new IllegalStateException("timed out: " + th.getName());
        }
        if (failure.get() != null) throw new IllegalStateException("worker failed", failure.get());
    }

    /** A counter under test: increment() from many threads, total() after they are done. */
    interface Counter { void increment(); long total(); }

    static final class SynchronizedCounter implements Counter {
        private long value;
        public synchronized void increment() { value++; }
        public synchronized long total() { return value; }
    }

    static final class AtomicCounter implements Counter {
        private final AtomicLong value = new AtomicLong();
        public void increment() { value.incrementAndGet(); }
        public long total() { return value.get(); }
    }

    static final class AdderCounter implements Counter {
        private final LongAdder value = new LongAdder();
        public void increment() { value.increment(); }
        public long total() { return value.sum(); }
    }

    /** @return elapsed milliseconds; asserts the final total is exact. */
    static double timeIt(Supplier<Counter> factory, int threads, int perThread) throws InterruptedException {
        Counter counter = factory.get();
        long start = System.nanoTime();
        runTogether(threads, id -> { for (int i = 0; i < perThread; i++) counter.increment(); });
        double ms = (System.nanoTime() - start) / 1e6;
        check(counter.total() == (long) threads * perThread, "counter lost updates");
        return ms;
    }

    static void sectionA() throws InterruptedException {
        LongAdder tickets = new LongAdder();
        int threads = 8, perThread = 1_000_000;
        runTogether(threads, id -> { for (int i = 0; i < perThread; i++) tickets.increment(); });
        check(tickets.sum() == (long) threads * perThread, "LongAdder lost updates");
        System.out.println("A. LongAdder after join: sum() = " + tickets.sum() + " (exact, as expected)");
    }

    static void sectionB() throws InterruptedException {
        int perThread = 1_000_000;
        // warm up the JIT so the first row is not penalised
        timeIt(SynchronizedCounter::new, 4, 200_000);
        timeIt(AtomicCounter::new, 4, 200_000);
        timeIt(AdderCounter::new, 4, 200_000);

        System.out.println("B. million increments per thread, ms elapsed (lower is faster), 1 run each, " + Runtime.getRuntime().availableProcessors() + " cores");
        System.out.printf("   %-8s %14s %12s %11s%n", "threads", "synchronized", "AtomicLong", "LongAdder");
        for (int threads : new int[] {1, 2, 4, 8}) {
            double s = timeIt(SynchronizedCounter::new, threads, perThread);
            double a = timeIt(AtomicCounter::new, threads, perThread);
            double d = timeIt(AdderCounter::new, threads, perThread);
            System.out.printf("   %-8d %14.1f %12.1f %11.1f%n", threads, s, a, d);
        }
    }

    public static void main(String[] args) throws Exception {
        sectionA();
        sectionB();
        System.out.println("all deterministic checks passed (timings are observations only)");
    }
}
