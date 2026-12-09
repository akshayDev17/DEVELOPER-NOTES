/*
 * BlockingQueue: the waiting lane at the entry gate.
 *
 *   Four ways to ask for the same thing, differing only in what happens when the lane is full / empty:
 *               throws        special value   blocks     times out
 *     insert    add(e)        offer(e)        put(e)     offer(e, t, unit)
 *     remove    remove()      poll()          take()     poll(t, unit)
 *
 * Bounded queue = back-pressure: when the lane is full the caller finds out, and memory stays flat.
 * new LinkedBlockingQueue<>() is NOT bounded (capacity Integer.MAX_VALUE).
 *
 * Every check below is deterministic. Parts that report numbers (depth reached) say "observed".
 * Every blocking call is either given a timeout or run on a daemon thread that main joins with a timeout.
 *
 * Run:  javac -Xlint:all -d out Main.java && java -cp out Main
 */
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

public class Main {
    record Vehicle(String plate) {}

    static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    static Thread daemon(Runnable body) {
        Thread t = new Thread(body);
        t.setDaemon(true);   // a stuck thread can never keep the JVM alive
        return t;
    }

    static long elapsedMillis(long startNanos) {
        return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNanos);
    }

    public static void main(String[] args) throws Exception {
        // ---- A: a full lane tells the caller, four different ways
        BlockingQueue<Vehicle> lane = new ArrayBlockingQueue<>(3);
        List<Boolean> offers = new ArrayList<>();
        for (int i = 1; i <= 5; i++) offers.add(lane.offer(new Vehicle("CAR-" + i)));
        check(offers.equals(List.of(true, true, true, false, false)), "offer returns false when full");
        check(lane.remainingCapacity() == 0, "lane is full");

        boolean addThrew = false;
        try { lane.add(new Vehicle("CAR-6")); } catch (IllegalStateException e) { addThrew = true; }
        check(addThrew, "add throws IllegalStateException when full");

        boolean nullRejected = false;
        try { new ArrayBlockingQueue<Vehicle>(1).offer(null); } catch (NullPointerException e) { nullRejected = true; }
        check(nullRejected, "null elements are rejected (use a sentinel object, not null)");

        long start = System.nanoTime();
        boolean acceptedAfterWaiting = lane.offer(new Vehicle("CAR-7"), 100, TimeUnit.MILLISECONDS);
        check(!acceptedAfterWaiting && elapsedMillis(start) >= 90, "offer(e, 100 ms) waits, then gives up");
        System.out.println("A: capacity 3, offers -> " + offers + ", add threw, timed offer waited " + elapsedMillis(start) + " ms then gave up (asserted)");

        // ---- B: put() blocks until a take() makes room, and the order is FIFO
        BlockingQueue<Vehicle> twoSlots = new ArrayBlockingQueue<>(2);
        twoSlots.put(new Vehicle("CAR-1"));
        twoSlots.put(new Vehicle("CAR-2"));
        Thread blockedProducer = daemon(() -> {
            try { twoSlots.put(new Vehicle("CAR-3")); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        });
        blockedProducer.start();
        blockedProducer.join(200);
        check(blockedProducer.isAlive(), "put() on a full queue must still be blocked: nobody has taken anything");
        check(twoSlots.take().plate().equals("CAR-1"), "FIFO: first in, first out");
        blockedProducer.join(2000);
        check(!blockedProducer.isAlive(), "put() completes once take() made room");
        check(twoSlots.take().plate().equals("CAR-2") && twoSlots.take().plate().equals("CAR-3"), "order kept");
        System.out.println("B: put() stayed blocked while full, finished after one take(), order FIFO (asserted)");

        // ---- C: take() blocks on an empty queue; poll() variants do not
        BlockingQueue<Vehicle> empty = new ArrayBlockingQueue<>(2);
        check(empty.poll() == null, "poll() returns null at once");
        start = System.nanoTime();
        check(empty.poll(100, TimeUnit.MILLISECONDS) == null && elapsedMillis(start) >= 90, "poll(100 ms) waits, then returns null");
        Vehicle[] received = new Vehicle[1];
        Thread blockedConsumer = daemon(() -> {
            try { received[0] = empty.take(); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        });
        blockedConsumer.start();
        blockedConsumer.join(200);
        check(blockedConsumer.isAlive(), "take() on an empty queue blocks");
        empty.put(new Vehicle("CAR-9"));
        blockedConsumer.join(2000);
        check(!blockedConsumer.isAlive() && received[0].plate().equals("CAR-9"), "take() wakes up with the handed-over vehicle");
        System.out.println("C: poll() returned null at once, poll(100 ms) timed out, take() blocked then received CAR-9 (asserted)");

        // ---- D: the unbounded trap
        BlockingQueue<Integer> defaultCtor = new LinkedBlockingQueue<>();
        check(defaultCtor.remainingCapacity() == Integer.MAX_VALUE, "default LinkedBlockingQueue has no real bound");
        int accepted = 0, total = 100_000;
        for (int i = 0; i < total; i++) if (defaultCtor.offer(i)) accepted++;
        check(accepted == total, "unbounded: offer never says no");

        BlockingQueue<Integer> bounded = new LinkedBlockingQueue<>(100);
        int boundedAccepted = 0;
        for (int i = 0; i < total; i++) if (bounded.offer(i)) boundedAccepted++;
        check(boundedAccepted == 100 && bounded.size() == 100, "bounded: the 101st offer is refused");
        System.out.println("D: new LinkedBlockingQueue<>(): remainingCapacity = " + Integer.MAX_VALUE
                + ", accepted " + accepted + "/" + total + "; LinkedBlockingQueue(100) accepted " + boundedAccepted + "/" + total + " (asserted)");

        // ---- E: interrupt handling while blocked in take()
        boolean[] flagInsideCatch = new boolean[] {true};
        boolean[] flagAfterRestore = new boolean[] {false};
        Thread gateWorker = daemon(() -> {
            try {
                new ArrayBlockingQueue<Vehicle>(1).take();
            } catch (InterruptedException e) {
                flagInsideCatch[0] = Thread.currentThread().isInterrupted();   // false: throwing cleared the flag
                Thread.currentThread().interrupt();                            // restore it for whoever is up the stack
                flagAfterRestore[0] = Thread.currentThread().isInterrupted();
            }
        });
        gateWorker.start();
        gateWorker.interrupt();   // works whether the worker is already blocked or not yet
        gateWorker.join(2000);
        check(!gateWorker.isAlive(), "interrupt unblocks take()");
        check(!flagInsideCatch[0] && flagAfterRestore[0], "InterruptedException clears the flag; restore it with interrupt()");
        System.out.println("E: interrupt unblocked take(); flag inside catch = " + flagInsideCatch[0] + ", after restore = " + flagAfterRestore[0] + " (asserted)");

        // ---- F: back-pressure with a slow consumer (gate takes ~1 ms per vehicle)
        int arrivals = 300, capacity = 5;
        int[] bounded2 = laneRun(new ArrayBlockingQueue<>(capacity), arrivals);
        check(bounded2[0] + bounded2[1] == arrivals, "every arrival was either queued or turned away");
        check(bounded2[2] == bounded2[0], "every queued vehicle was eventually processed");
        check(bounded2[3] <= capacity, "bounded: the lane never holds more than its capacity");
        int[] unbounded2 = laneRun(new LinkedBlockingQueue<>(), arrivals);
        check(unbounded2[1] == 0 && unbounded2[0] == arrivals, "unbounded: nobody is ever turned away");
        System.out.printf("F: %d arrivals at full speed, one slow gate.%n   bounded(%d):   queued %d, turned away %d, deepest lane %d (<= %d asserted)%n   unbounded:    queued %d, turned away %d, deepest lane %d (observed)%n",
                arrivals, capacity, bounded2[0], bounded2[1], bounded2[3], capacity, unbounded2[0], unbounded2[1], unbounded2[3]);

        System.out.println("03_blocking_queue: all checks passed");
        System.exit(0);
    }

    /** Returns {queued, turnedAway, processed, deepestLaneSeen}. Arrivals use the non-blocking offer(). */
    static int[] laneRun(BlockingQueue<Vehicle> lane, int arrivals) throws Exception {
        AtomicInteger processed = new AtomicInteger();
        boolean[] arrivalsDone = new boolean[1];
        Object doneLock = new Object();
        Thread gate = daemon(() -> {
            try {
                while (true) {
                    Vehicle v = lane.poll(20, TimeUnit.MILLISECONDS);
                    if (v != null) { processed.incrementAndGet(); Thread.sleep(1); continue; }   // 1 ms of work
                    synchronized (doneLock) { if (arrivalsDone[0] && lane.isEmpty()) return; }
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
        gate.start();
        int queued = 0, turnedAway = 0, deepest = 0;
        for (int i = 0; i < arrivals; i++) {
            if (lane.offer(new Vehicle("CAR-" + i))) queued++; else turnedAway++;
            deepest = Math.max(deepest, lane.size());
        }
        synchronized (doneLock) { arrivalsDone[0] = true; }
        gate.join(10_000);
        check(!gate.isAlive(), "gate must drain and stop");
        return new int[] {queued, turnedAway, processed.get(), deepest};
    }
}
