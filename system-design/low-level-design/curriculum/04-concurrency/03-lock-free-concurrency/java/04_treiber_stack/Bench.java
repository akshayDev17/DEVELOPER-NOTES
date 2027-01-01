/*
 * Is a hand-rolled lock-free stack faster than a lock? A rough look, NOT a benchmark.
 *
 * Each thread does `pairs` iterations of push(x) then pop(). Compared:
 *   - Treiber stack (Main.TreiberStack from this folder's Main.java)
 *   - synchronized ArrayDeque
 *   - ConcurrentLinkedDeque (the JDK's lock-free deque, used as a stack with push/pop)
 * No JMH, one run per cell, JIT noise, shared laptop. Nothing is asserted about which is faster;
 * the only assertions are that each stack is empty at the end (every push was matched by a pop).
 *
 * Run:  javac -Xlint:all -d out Main.java Bench.java && java -cp out Bench
 */
import java.util.ArrayDeque;
import java.util.concurrent.ConcurrentLinkedDeque;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.IntConsumer;
import java.util.function.Supplier;

public class Bench {
    interface IntStack { void push(int v); boolean pop(); }

    static final class Treiber implements IntStack {
        private final Main.TreiberStack<Integer> s = new Main.TreiberStack<>();
        public void push(int v) { s.push(v); }
        public boolean pop() { return s.pop() != null; }
    }

    static final class Locked implements IntStack {
        private final ArrayDeque<Integer> d = new ArrayDeque<>();
        public synchronized void push(int v) { d.push(v); }
        public synchronized boolean pop() { return d.poll() != null; }
    }

    static final class Jdk implements IntStack {
        private final ConcurrentLinkedDeque<Integer> d = new ConcurrentLinkedDeque<>();
        public void push(int v) { d.push(v); }
        public boolean pop() { return d.poll() != null; }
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
            });
            all[t].setDaemon(true);
            all[t].start();
        }
        go.countDown();
        for (Thread th : all) {
            th.join(60_000);
            if (th.isAlive()) throw new IllegalStateException("timed out");
        }
        if (failure.get() != null) throw new IllegalStateException("worker failed", failure.get());
    }

    static double timeIt(Supplier<IntStack> factory, int threads, int pairs) throws InterruptedException {
        IntStack stack = factory.get();
        long start = System.nanoTime();
        runTogether(threads, id -> {
            for (int i = 0; i < pairs; i++) {
                stack.push(i);
                // each thread has pushed one more than it has popped when it pops, so a pop always finds an element
                stack.pop();
            }
        });
        double ms = (System.nanoTime() - start) / 1e6;
        if (stack.pop()) throw new AssertionError("stack not empty at the end");
        return ms;
    }

    public static void main(String[] args) throws Exception {
        int pairs = 500_000;
        for (int round = 0; round < 2; round++) {                 // round 0 = warm-up, not printed
            for (int threads : new int[] {1, 4, 8}) {
                timeIt(Treiber::new, threads, 100_000);
                timeIt(Locked::new, threads, 100_000);
                timeIt(Jdk::new, threads, 100_000);
            }
        }
        System.out.println(pairs + " push+pop pairs per thread, ms elapsed (lower is faster), 1 run each, "
                + Runtime.getRuntime().availableProcessors() + " cores");
        System.out.printf("%-8s %10s %14s %22s%n", "threads", "Treiber", "synchronized", "ConcurrentLinkedDeque");
        for (int threads : new int[] {1, 4, 8}) {
            double t = timeIt(Treiber::new, threads, pairs);
            double l = timeIt(Locked::new, threads, pairs);
            double j = timeIt(Jdk::new, threads, pairs);
            System.out.printf("%-8d %10.1f %14.1f %22.1f%n", threads, t, l, j);
        }
    }
}
