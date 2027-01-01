/*
 * Read-modify-write: the lost update.
 *
 * "count++" looks like one step. It is three: read count, add 1, write count.
 * Two threads can both read 5 and both write 6: one increment is lost.
 *
 * Three counters, same harness (THREADS threads x PER_THREAD increments each):
 *   UnsafeCounter       plain int.             Expected to lose updates.
 *   VolatileCounter     volatile int.          volatile fixes visibility, NOT atomicity: still loses updates.
 *   SynchronizedCounter synchronized methods.  Correct. Asserted.
 *
 * Races are nondeterministic. This program never asserts that a race HAPPENS; it reports what it observed.
 * It only asserts the fixed version, because that holds for every interleaving.
 *
 * Run:  javac -Xlint:all -d out Main.java && java -cp out Main
 * See the three-step bytecode:  javap -c -p -cp out UnsafeCounter
 */
import java.util.concurrent.CountDownLatch;
import java.util.function.Supplier;

interface Counter {
    void increment();
    int get();
}

final class UnsafeCounter implements Counter {
    private int count;
    public void increment() { count++; }      // getfield, iconst_1, iadd, putfield
    public int get() { return count; }
}

final class VolatileCounter implements Counter {
    private volatile int count;
    public void increment() { count++; }      // still read, add, write: volatile does not make it one step
    public int get() { return count; }
}

final class SynchronizedCounter implements Counter {
    private int count;                         // guarded by this
    public synchronized void increment() { count++; }
    public synchronized int get() { return count; }
}

public class Main {
    static final int THREADS = 4;
    static final int PER_THREAD = 250_000;
    static final int EXPECTED = THREADS * PER_THREAD;
    static final int RUNS = 10;

    /** Starts THREADS threads together, waits for all of them, returns the final count. */
    static int hammer(Counter counter) throws InterruptedException {
        CountDownLatch go = new CountDownLatch(1);
        Thread[] threads = new Thread[THREADS];
        for (int t = 0; t < THREADS; t++) {
            threads[t] = new Thread(() -> {
                try { go.await(); } catch (InterruptedException e) { return; }
                for (int i = 0; i < PER_THREAD; i++) counter.increment();
            });
            threads[t].start();
        }
        go.countDown();
        for (Thread thread : threads) thread.join();   // join() makes the workers' writes visible to us
        return counter.get();
    }

    /** Runs RUNS times and prints what was observed. Returns how many runs lost at least one update. */
    static int observe(String name, Supplier<Counter> factory) throws InterruptedException {
        int runsWithLoss = 0;
        int worst = EXPECTED;
        StringBuilder results = new StringBuilder();
        for (int run = 0; run < RUNS; run++) {
            int observed = hammer(factory.get());
            if (observed != EXPECTED) runsWithLoss++;
            worst = Math.min(worst, observed);
            results.append(observed).append(' ');
        }
        System.out.printf("%-12s expected %d, observed over %d runs: %s%n", name, EXPECTED, RUNS, results.toString().trim());
        System.out.printf("%-12s -> lost updates in %d/%d runs, worst run lost %d%n", "", runsWithLoss, RUNS, EXPECTED - worst);
        return runsWithLoss;
    }

    public static void main(String[] args) throws InterruptedException {
        int unsafeLossRuns = observe("unsafe", UnsafeCounter::new);
        int volatileLossRuns = observe("volatile", VolatileCounter::new);

        // The fixed version is checked for every run: this holds for every possible interleaving.
        for (int run = 0; run < RUNS; run++) {
            int observed = hammer(new SynchronizedCounter());
            if (observed != EXPECTED) throw new AssertionError("synchronized lost updates: " + observed);
        }
        System.out.printf("%-12s expected %d, observed %d in all %d runs (asserted)%n", "synchronized", EXPECTED, EXPECTED, RUNS);

        if (unsafeLossRuns == 0) System.out.println("note: the unsafe counter did NOT lose updates on this machine in this run; that is luck, not safety");
        if (volatileLossRuns == 0) System.out.println("note: the volatile counter did NOT lose updates on this machine in this run; that is luck, not safety");
        System.out.println("01_lost_update: synchronized counter checks passed");
    }
}
