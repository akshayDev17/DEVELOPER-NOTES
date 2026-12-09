/*
 * Producer-consumer: the bounded buffer, hand-built, then in three lines.
 *
 * Spine: exit gates (producers) put Tickets, billing workers (consumers) take them.
 *
 * Part 1  Two classic mistakes in a wait/notify buffer. These two runs only REPORT what
 *         they observed. They are not asserted, because a race may or may not show up.
 *           - `if` instead of `while` around wait()
 *           - notify() (wakes ONE waiter) when one wait set holds producers AND consumers
 * Part 2  The fix: ReentrantLock + two Conditions (notFull / notEmpty), `while` loops.
 * Part 3  The same thing with ArrayBlockingQueue.
 * Part 4  Poison-pill shutdown, stress-tested. ASSERTED: every ticket consumed exactly once,
 *         size never above capacity, every consumer exits.
 * Part 4b Shutdown without a pill: poll(timeout) + a stop flag, "flag, THEN drain". ASSERTED like Part 4.
 * Part 5  Why bounded: backpressure vs an unbounded queue.
 *
 * Run:  javac -Xlint:all -d out Main.java && java -cp out Main
 */
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Queue;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.Executors;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicIntegerArray;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.LockSupport;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.BooleanSupplier;

record Ticket(int id) {}

interface Buffer<T> {
    void put(T item) throws InterruptedException;
    T take() throws InterruptedException;
    int size();
}

/** wait/notify version. The two flags are the two classic mistakes; (true, true) is correct. */
final class MonitorBuffer<T> implements Buffer<T> {
    private final Queue<T> items = new ArrayDeque<>();
    private final int capacity;
    private final boolean recheckInLoop;   // false = `if` instead of `while`
    private final boolean wakeAll;         // false = notify(): wakes one waiter of EITHER kind

    MonitorBuffer(int capacity, boolean recheckInLoop, boolean wakeAll) {
        this.capacity = capacity;
        this.recheckInLoop = recheckInLoop;
        this.wakeAll = wakeAll;
    }

    private void awaitWhile(BooleanSupplier mustWait) throws InterruptedException {
        if (recheckInLoop) {
            while (mustWait.getAsBoolean()) wait();
        } else if (mustWait.getAsBoolean()) {
            wait();
        }
    }

    private void wake() {
        if (wakeAll) notifyAll(); else notify();
    }

    @Override public synchronized void put(T item) throws InterruptedException {
        awaitWhile(() -> items.size() == capacity);
        items.add(item);
        wake();
    }

    @Override public synchronized T take() throws InterruptedException {
        awaitWhile(items::isEmpty);
        T item = items.remove();           // throws NoSuchElementException if the buffer is empty
        wake();
        return item;
    }

    @Override public synchronized int size() { return items.size(); }
}

/** The fix: one lock, two wait sets. A signal can only reach the kind of thread that can use it. */
final class LockBuffer<T> implements Buffer<T> {
    private final ReentrantLock lock = new ReentrantLock();
    private final Condition notFull = lock.newCondition();
    private final Condition notEmpty = lock.newCondition();
    private final ArrayDeque<T> items = new ArrayDeque<>();
    private final int capacity;

    LockBuffer(int capacity) { this.capacity = capacity; }

    @Override public void put(T item) throws InterruptedException {
        lock.lockInterruptibly();
        try {
            while (items.size() == capacity) notFull.await();     // `while`: re-check after every wake-up
            items.addLast(item);
            if (items.size() > capacity) throw new IllegalStateException("over capacity");
            notEmpty.signal();                                    // one item added: one consumer can proceed
        } finally {
            lock.unlock();
        }
    }

    @Override public T take() throws InterruptedException {
        lock.lockInterruptibly();
        try {
            while (items.isEmpty()) notEmpty.await();
            T item = items.removeFirst();
            notFull.signal();                                     // one slot freed: one producer can proceed
            return item;
        } finally {
            lock.unlock();
        }
    }

    @Override public int size() {
        lock.lock();
        try { return items.size(); } finally { lock.unlock(); }
    }
}

/** Part 3: the same Buffer contract, delegated to the JDK. */
final class QueueBuffer<T> implements Buffer<T> {
    private final BlockingQueue<T> queue;
    QueueBuffer(int capacity) { this.queue = new ArrayBlockingQueue<>(capacity); }
    @Override public void put(T item) throws InterruptedException { queue.put(item); }
    @Override public T take() throws InterruptedException { return queue.take(); }
    @Override public int size() { return queue.size(); }
}

public class Main {
    static final Ticket POISON = new Ticket(-1);      // compared with ==, never equals()

    static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    static Thread daemon(String name, Runnable body) {
        Thread t = new Thread(body, name);
        t.setDaemon(true);                            // a bug can never keep the JVM alive
        return t;
    }

    static void awaitState(Thread t, Thread.State state) throws InterruptedException {
        long deadline = System.nanoTime() + 2_000_000_000L;
        while (t.getState() != state && System.nanoTime() < deadline) Thread.sleep(1);
    }

    // ---------------------------------------------------------------- Part 1: reported, not asserted

    record Outcome(int consumed, int crashed, boolean allWaiting) {}

    /** Two consumers wait first (in order), then one producer puts `items` tickets. */
    static Outcome twoConsumersOneProducer(Buffer<Ticket> buf, int items, long waitMillis) throws InterruptedException {
        AtomicInteger consumed = new AtomicInteger();
        AtomicInteger crashed = new AtomicInteger();
        List<Thread> threads = new ArrayList<>();
        for (int i = 0; i < 2; i++) {
            Thread c = daemon("consumer-" + i, () -> {
                try {
                    while (true) { buf.take(); consumed.incrementAndGet(); }
                } catch (InterruptedException e) {
                    // asked to stop
                } catch (RuntimeException e) {
                    crashed.incrementAndGet();         // the `if` bug: took from an empty buffer
                }
            });
            c.start();
            awaitState(c, Thread.State.WAITING);       // fix the order they enter the wait set
            threads.add(c);
        }
        Thread p = daemon("producer", () -> {
            try {
                for (int i = 0; i < items; i++) buf.put(new Ticket(i));
            } catch (InterruptedException e) {
                // asked to stop
            }
        });
        p.start();
        threads.add(p);

        long deadline = System.nanoTime() + waitMillis * 1_000_000L;
        while (consumed.get() + crashed.get() < items && System.nanoTime() < deadline) Thread.sleep(1);
        Thread.sleep(20);                              // let the dust settle
        boolean allWaiting = threads.stream().allMatch(t -> t.getState() == Thread.State.WAITING);
        Outcome outcome = new Outcome(consumed.get(), crashed.get(), allWaiting);
        for (Thread t : threads) t.interrupt();
        for (Thread t : threads) t.join(200);
        return outcome;
    }

    static void reportBrokenMonitorBuffers() throws InterruptedException {
        final int runs = 10;
        int ifBugCrashes = 0;
        int deadlocks = 0;
        int consumedWhenDeadlocked = 0;
        for (int i = 0; i < runs; i++) {
            // `if` + notifyAll: both consumers wake for ONE ticket, so one of them takes from an empty buffer
            Outcome a = twoConsumersOneProducer(new MonitorBuffer<>(1, false, true), 1, 400);
            if (a.crashed() > 0) ifBugCrashes++;
            // `while` + notify(): the producer's wake-up can be spent on the wrong consumer
            Outcome b = twoConsumersOneProducer(new MonitorBuffer<>(1, true, false), 2, 400);
            if (b.consumed() < 2 && b.allWaiting()) {
                deadlocks++;
                consumedWhenDeadlocked += b.consumed();
            }
        }
        System.out.printf("[observed, not asserted] `if` instead of `while`: a consumer hit an empty buffer in %d of %d runs%n",
                ifBugCrashes, runs);
        System.out.printf("[observed, not asserted] notify() with one wait set: deadlock (all 3 threads WAITING, %d tickets consumed in total over those runs) in %d of %d runs%n",
                consumedWhenDeadlocked, deadlocks, runs);

        Outcome ok = twoConsumersOneProducer(new MonitorBuffer<>(1, true, true), 2, 5_000);
        check(ok.consumed() == 2 && ok.crashed() == 0, "while + notifyAll must consume both tickets");
        Outcome ok2 = twoConsumersOneProducer(new LockBuffer<>(1), 2, 5_000);
        check(ok2.consumed() == 2 && ok2.crashed() == 0, "two Conditions must consume both tickets");
        System.out.println("fixed: `while` + notifyAll, and two Conditions + signal, both consumed 2 of 2 in the same scenario");
    }

    // ---------------------------------------------------------------- Part 4: asserted stress + poison pill

    static void stress(String name, Buffer<Ticket> buf, int capacity) throws InterruptedException {
        final int producers = 4, perProducer = 20_000, consumers = 3;
        final int total = producers * perProducer;
        AtomicIntegerArray seen = new AtomicIntegerArray(total);
        AtomicInteger maxSize = new AtomicInteger();
        AtomicBoolean stopSampling = new AtomicBoolean();
        long start = System.nanoTime();

        List<Thread> consumerThreads = new ArrayList<>();
        for (int c = 0; c < consumers; c++) {
            Thread t = daemon("consumer-" + c, () -> {
                try {
                    Ticket ticket;
                    while ((ticket = buf.take()) != POISON) seen.incrementAndGet(ticket.id());
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            });
            consumerThreads.add(t);
        }
        List<Thread> producerThreads = new ArrayList<>();
        for (int p = 0; p < producers; p++) {
            final int base = p * perProducer;
            Thread t = daemon("producer-" + p, () -> {
                try {
                    for (int i = 0; i < perProducer; i++) buf.put(new Ticket(base + i));
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            });
            producerThreads.add(t);
        }
        Thread sampler = daemon("sampler", () -> {
            while (!stopSampling.get()) maxSize.accumulateAndGet(buf.size(), Math::max);
        });

        sampler.start();
        consumerThreads.forEach(Thread::start);
        producerThreads.forEach(Thread::start);

        for (Thread p : producerThreads) p.join(20_000);
        check(producerThreads.stream().noneMatch(Thread::isAlive), name + ": a producer is stuck");
        // Shutdown: all producers are finished, so every real ticket is already queued ahead of the pills.
        for (int c = 0; c < consumers; c++) buf.put(POISON);          // one pill per consumer
        for (Thread c : consumerThreads) c.join(20_000);
        stopSampling.set(true);
        sampler.join(1_000);
        check(consumerThreads.stream().noneMatch(Thread::isAlive), name + ": a consumer never saw its pill");

        for (int id = 0; id < total; id++) {
            check(seen.get(id) == 1, name + ": ticket " + id + " consumed " + seen.get(id) + " times");
        }
        check(maxSize.get() <= capacity, name + ": size " + maxSize.get() + " exceeded capacity " + capacity);
        check(buf.size() == 0, name + ": buffer not empty after shutdown");
        System.out.printf("%-26s %,d tickets, each consumed exactly once; max sampled size %d (capacity %d); %d ms%n",
                name, total, maxSize.get(), capacity, (System.nanoTime() - start) / 1_000_000);
    }

    // ---------------------------------------------------------------- Part 4b: stop flag instead of a pill

    static void stressWithStopFlag() throws InterruptedException {
        final int producers = 4, perProducer = 20_000, consumers = 3;
        final int total = producers * perProducer;
        BlockingQueue<Ticket> queue = new ArrayBlockingQueue<>(8);
        AtomicIntegerArray seen = new AtomicIntegerArray(total);
        AtomicBoolean stop = new AtomicBoolean();

        List<Thread> consumerThreads = new ArrayList<>();
        for (int c = 0; c < consumers; c++) {
            consumerThreads.add(daemon("consumer-" + c, () -> {
                try {
                    while (true) {
                        Ticket t = queue.poll(20, TimeUnit.MILLISECONDS);
                        if (t != null) {
                            seen.incrementAndGet(t.id());
                            continue;
                        }
                        if (stop.get()) {
                            // Check the flag FIRST, then drain: an item may have arrived after this poll timed out.
                            while ((t = queue.poll()) != null) seen.incrementAndGet(t.id());
                            return;
                        }
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }));
        }
        List<Thread> producerThreads = new ArrayList<>();
        for (int p = 0; p < producers; p++) {
            final int base = p * perProducer;
            producerThreads.add(daemon("producer-" + p, () -> {
                try {
                    for (int i = 0; i < perProducer; i++) queue.put(new Ticket(base + i));
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }));
        }
        consumerThreads.forEach(Thread::start);
        producerThreads.forEach(Thread::start);
        for (Thread p : producerThreads) p.join(20_000);
        check(producerThreads.stream().noneMatch(Thread::isAlive), "stop flag: a producer is stuck");
        stop.set(true);                                               // set only after every producer finished
        for (Thread c : consumerThreads) c.join(20_000);
        check(consumerThreads.stream().noneMatch(Thread::isAlive), "stop flag: a consumer never exited");
        for (int id = 0; id < total; id++) check(seen.get(id) == 1, "stop flag: ticket " + id + " consumed " + seen.get(id) + " times");
        check(queue.isEmpty(), "stop flag: queue not drained");
        System.out.printf("%-26s %,d tickets, each consumed exactly once; consumers exit on poll(20 ms) + flag + drain%n",
                "ArrayBlockingQueue + flag", total);
    }

    // ---------------------------------------------------------------- Part 5: why bounded

    /** Producer is fast, consumer is slow. Returns the deepest the queue got. */
    static int deepestQueue(BlockingQueue<Ticket> queue, int items) throws InterruptedException {
        Thread consumer = daemon("slow-consumer", () -> {
            try {
                while (queue.take() != POISON) LockSupport.parkNanos(100_000);   // ~0.1 ms of "work"
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
        consumer.start();
        int deepest = 0;
        for (int i = 0; i < items; i++) {
            queue.put(new Ticket(i));              // bounded: blocks here. unbounded: never blocks.
            deepest = Math.max(deepest, queue.size());
        }
        queue.put(POISON);
        consumer.join(20_000);
        check(!consumer.isAlive(), "slow consumer did not finish");
        return deepest;
    }

    static void backpressure() throws InterruptedException {
        // Not obvious: the "convenient" fixed pool hides an UNBOUNDED queue.
        ThreadPoolExecutor pool = (ThreadPoolExecutor) Executors.newFixedThreadPool(2);
        check(pool.getQueue().remainingCapacity() == Integer.MAX_VALUE, "newFixedThreadPool queue is unbounded");
        pool.shutdown();
        System.out.println("Executors.newFixedThreadPool(2) work queue remaining capacity = Integer.MAX_VALUE (asserted)");

        final int items = 3_000, capacity = 16;
        int unbounded = deepestQueue(new LinkedBlockingQueue<>(), items);
        int bounded = deepestQueue(new ArrayBlockingQueue<>(capacity), items);
        check(bounded <= capacity, "bounded queue exceeded its capacity");
        System.out.printf("fast producer, slow consumer, %,d tickets: unbounded queue got %,d deep [observed]; bounded(%d) never above %d [asserted]%n",
                items, unbounded, capacity, bounded);
    }

    public static void main(String[] args) throws Exception {
        System.out.println("== Part 1: broken wait/notify buffers (reported, not asserted) ==");
        reportBrokenMonitorBuffers();

        System.out.println("== Parts 2-4: stress + poison-pill shutdown (asserted) ==");
        stress("LockBuffer (Conditions)", new LockBuffer<>(8), 8);
        stress("ArrayBlockingQueue", new QueueBuffer<>(8), 8);
        stress("MonitorBuffer (while+all)", new MonitorBuffer<>(8, true, true), 8);
        stressWithStopFlag();

        System.out.println("== Part 5: backpressure ==");
        backpressure();

        System.out.println("01_producer_consumer: all asserted checks passed");
    }
}
