/*
 * Compare-And-Swap and the retry loop.
 *
 *   A. Hand-written CAS loop == incrementAndGet. Failed CAS attempts are counted and REPORTED (nondeterministic).
 *   B. The update function can run more than once: a side effect inside it repeats.
 *      (Deterministic: the function itself plays "the other thread" on its first call.)
 *   C. compareAndSet on a reference compares IDENTITY (==), not equals().
 *   D. AtomicReference + immutable value: the loop that updates a whole object in one step.
 *
 * Run:  javac -Xlint:all -d out Main.java && java -cp out Main
 */
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.atomic.LongAdder;
import java.util.function.IntConsumer;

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
            th.join(30_000);
            if (th.isAlive()) throw new IllegalStateException("timed out: " + th.getName());
        }
        if (failure.get() != null) throw new IllegalStateException("worker failed", failure.get());
    }

    // ---- A. the loop itself: read, compute, CAS, retry --------------------------------------------
    static int casIncrement(AtomicInteger value, LongAdder failedAttempts) {
        while (true) {
            int seen = value.get();                       // 1. read
            int next = seen + 1;                          // 2. compute (pure: no side effects)
            if (value.compareAndSet(seen, next)) {        // 3. publish only if nobody changed it since step 1
                return next;
            }
            failedAttempts.increment();                   // 4. somebody else won: go round again
        }
    }

    static void sectionA() throws InterruptedException {
        for (int threads : new int[] {1, 8}) {
            int perThread = 200_000;
            AtomicInteger value = new AtomicInteger();
            LongAdder failed = new LongAdder();
            runTogether(threads, id -> { for (int i = 0; i < perThread; i++) casIncrement(value, failed); });
            check(value.get() == threads * perThread, "CAS loop lost an update");
            System.out.println("A. " + threads + " thread(s): " + value.get() + " increments, all applied; failed CAS attempts "
                    + failed.sum() + "   <- failures are nondeterministic, only the total is asserted");
        }
    }

    // ---- B. the function may run more than once ------------------------------------------------------
    static void sectionB() {
        AtomicInteger issued = new AtomicInteger(10);       // "tickets issued so far"
        int[] printed = {0};                                // a side effect: how many receipts were printed

        int result = issued.updateAndGet(v -> {
            printed[0]++;                                   // BAD: side effect inside the update function
            if (printed[0] == 1) issued.addAndGet(5);       // stands in for "another thread wins the race right now"
            return v + 1;
        });

        check(result == 16, "update was applied once on top of the winner's value: " + result);
        check(printed[0] == 2, "the function ran twice, so the side effect ran twice: " + printed[0]);
        System.out.println("B. updateAndGet applied the update once (result " + result + ") but ran the function "
                + printed[0] + " times -> a receipt print in there would print twice");
    }

    // ---- C. compareAndSet on references is ==, not equals() -------------------------------------------
    static void sectionC() {
        AtomicReference<String> lot = new AtomicReference<>("LOT-A");
        String current = lot.get();
        String equalButDifferentObject = new String(current);
        check(equalButDifferentObject.equals(current), "equal by value");
        check(equalButDifferentObject != current, "different object");
        check(!lot.compareAndSet(equalButDifferentObject, "LOT-B"), "CAS must fail: same value, different identity");
        check(lot.get().equals("LOT-A"), "value untouched after failed CAS");
        check(lot.compareAndSet(current, "LOT-B"), "CAS with the exact reference we read succeeds");
        System.out.println("C. String: CAS with an equal copy failed, CAS with the reference we read succeeded");

        // Boxed integers: the JLS only guarantees identity for -128..127, so tests with small numbers can pass and production fail.
        AtomicReference<Integer> small = new AtomicReference<>(100);
        boolean smallOk = small.compareAndSet(100, 101);
        AtomicReference<Integer> big = new AtomicReference<>(1000);
        boolean bigOk = big.compareAndSet(1000, 1001);
        System.out.println("C. AtomicReference<Integer>: CAS(100,101)=" + smallOk + ", CAS(1000,1001)=" + bigOk
                + "   <- observed on this JDK; the JLS only promises the cache for -128..127");
    }

    // ---- D. whole-object update in one CAS: AtomicReference + immutable value --------------------------
    record Gate(String name, int carsPassed) {
        Gate passOne() { return new Gate(name, carsPassed + 1); }   // never mutates: builds the next version
    }

    static void sectionD() throws InterruptedException {
        AtomicReference<Gate> gate = new AtomicReference<>(new Gate("north", 0));
        int threads = 8, perThread = 100_000;
        runTogether(threads, id -> { for (int i = 0; i < perThread; i++) gate.updateAndGet(Gate::passOne); });
        check(gate.get().carsPassed() == threads * perThread, "lost update on immutable snapshot");
        check(gate.get().name().equals("north"), "other fields preserved");
        System.out.println("D. AtomicReference<Gate>: " + gate.get() + " (every update applied, each one a whole new immutable value)");
    }

    public static void main(String[] args) throws Exception {
        sectionA();
        sectionB();
        sectionC();
        sectionD();
        System.out.println("all deterministic checks passed");
    }
}
