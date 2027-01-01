/*
 * Treiber stack: the smallest useful lock-free data structure, verified under multi-threaded stress.
 *
 *   push: read head, point the new node at it, CAS(head, old, new)   -> retry on failure
 *   pop:  read head, read head.next, CAS(head, old, next)            -> retry on failure
 *
 * Every push allocates a FRESH node. With a garbage collector that is what makes the textbook ABA bug
 * unreachable here (see ../05_aba for what happens when nodes are recycled).
 *
 * Section A shows the naive stack (read head, then write head: no CAS) losing pushes; the number lost is
 * REPORTED, never asserted. Sections B-D are asserted: nothing lost, nothing duplicated, pops from an empty
 * stack return null, and the run cannot hang (bounded joins, deadline on every spin loop).
 *
 * Run:  javac -Xlint:all -d out Main.java && java -cp out Main
 */
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicIntegerArray;
import java.util.concurrent.atomic.AtomicReference;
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

    // ---- the structure -----------------------------------------------------------------------------
    static final class TreiberStack<T> {
        private static final class Node<T> {
            final T value;
            final Node<T> next;                          // immutable: a published node never changes
            Node(T value, Node<T> next) { this.value = value; this.next = next; }
        }

        private final AtomicReference<Node<T>> head = new AtomicReference<>();

        void push(T value) {
            while (true) {
                Node<T> oldHead = head.get();
                Node<T> node = new Node<>(value, oldHead);       // a new node each time
                if (head.compareAndSet(oldHead, node)) return;   // lost the race? re-read and rebuild
            }
        }

        /** @return the top value, or null if the stack is empty at the moment of the read. */
        T pop() {
            while (true) {
                Node<T> oldHead = head.get();
                if (oldHead == null) return null;
                if (head.compareAndSet(oldHead, oldHead.next)) return oldHead.value;
            }
        }
    }

    /** The naive version: two separate steps (read head, write head) with nothing making them one. */
    static final class NaiveStack<T> {
        private static final class Node<T> {
            final T value;
            final Node<T> next;
            Node(T value, Node<T> next) { this.value = value; this.next = next; }
        }
        private final AtomicReference<Node<T>> head = new AtomicReference<>();

        void push(T value) {
            Node<T> node = new Node<>(value, head.get());   // two pushers can both read the same head ...
            head.set(node);                                 // ... and the second set() silently drops the first node
        }

        int drainCount() {
            int n = 0;
            for (Node<T> h = head.get(); h != null; h = h.next) n++;
            return n;
        }
    }

    // ---- single-threaded sanity ----------------------------------------------------------------------
    static void sectionNaive() throws InterruptedException {
        int threads = 8, perThread = 100_000, total = threads * perThread;
        NaiveStack<Integer> s = new NaiveStack<>();
        runTogether(threads, id -> { for (int i = 0; i < perThread; i++) s.push(id * perThread + i); });
        System.out.println("A. naive read-then-set push: " + s.drainCount() + " of " + total + " values reachable (lost "
                + (total - s.drainCount()) + ")   <- nondeterministic, not asserted");
    }

    static void sectionA() {
        TreiberStack<Integer> s = new TreiberStack<>();
        check(s.pop() == null, "empty pop returns null");
        s.push(1); s.push(2); s.push(3);
        check(s.pop() == 3 && s.pop() == 2 && s.pop() == 1, "LIFO order");
        check(s.pop() == null, "empty again");
        System.out.println("B. Treiber, single thread: LIFO order, empty pop returns null");
    }

    // ---- stress 1: concurrent pushes only, then drain ------------------------------------------------
    static void sectionPushes() throws InterruptedException {
        int threads = 8, perThread = 100_000, total = threads * perThread;
        TreiberStack<Integer> s = new TreiberStack<>();
        runTogether(threads, id -> { for (int i = 0; i < perThread; i++) s.push(id * perThread + i); });

        AtomicIntegerArray seen = new AtomicIntegerArray(total);
        int popped = 0;
        for (Integer v; (v = s.pop()) != null; popped++) seen.incrementAndGet(v);
        check(popped == total, "popped " + popped + " of " + total + " (lost nodes)");
        for (int v = 0; v < total; v++) check(seen.get(v) == 1, "value " + v + " popped " + seen.get(v) + " times");
        System.out.println("C. Treiber, " + threads + " concurrent pushers x " + perThread + ": all " + total + " values present exactly once");
    }

    // ---- stress 2: pushers and poppers at the same time ----------------------------------------------
    static void sectionMixed() throws InterruptedException {
        int pushers = 4, poppers = 4, perPusher = 100_000, total = pushers * perPusher;
        TreiberStack<Integer> s = new TreiberStack<>();
        AtomicIntegerArray seen = new AtomicIntegerArray(total);
        AtomicInteger poppedCount = new AtomicInteger();
        AtomicInteger emptyPops = new AtomicInteger();
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(30);

        runTogether(pushers + poppers, id -> {
            if (id < pushers) {
                for (int i = 0; i < perPusher; i++) s.push(id * perPusher + i);
            } else {
                while (poppedCount.get() < total) {
                    Integer v = s.pop();
                    if (v == null) {                                    // momentarily empty: spin, but never forever
                        emptyPops.incrementAndGet();
                        if (System.nanoTime() > deadline) throw new IllegalStateException("deadline: poppedCount=" + poppedCount.get());
                        Thread.onSpinWait();
                    } else {
                        seen.incrementAndGet(v);
                        poppedCount.incrementAndGet();
                    }
                }
            }
        });

        check(poppedCount.get() == total, "popped " + poppedCount.get() + " of " + total);
        for (int v = 0; v < total; v++) check(seen.get(v) == 1, "value " + v + " popped " + seen.get(v) + " times");
        check(s.pop() == null, "stack must be empty at the end");
        System.out.println("D. Treiber, " + pushers + " pushers + " + poppers + " poppers running together: " + total
                + " values, each popped exactly once, stack empty (pops that hit an empty stack while waiting: "
                + emptyPops.get() + ", nondeterministic)");
    }

    public static void main(String[] args) throws Exception {
        sectionNaive();
        sectionA();
        sectionPushes();
        sectionMixed();
        System.out.println("all deterministic checks passed");
    }
}
