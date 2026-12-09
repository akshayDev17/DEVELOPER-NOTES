/*
 * Worked example: all three patterns in one parking-lot exit flow.
 *
 *   exit gates (producers) --put--> [ bounded queue ] --take--> billing workers (consumers)
 *        |                                                          |
 *        | vacate(floor)  = WRITE lock                              | discount lookup = LoadingCache (LRU + one lock)
 *        v                                                          v
 *   OccupancyBoard  <-- snapshot() = READ lock -- display screens   revenue += fee
 *
 * ASSERTED: every ticket billed exactly once, revenue equals a single-threaded recomputation,
 * the discount loader ran exactly once per distinct plate, the board ends at zero, no screen ever
 * saw sum(floors) != total, every worker exited on its poison pill.
 *
 * Reuses Cache, LinkedHashLru and LoadingCache from ../03_cache through -sourcepath.
 * Run:  javac -Xlint:all -sourcepath ../03_cache -d out Main.java && java -cp out Main
 */
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicIntegerArray;
import java.util.concurrent.atomic.LongAdder;
import java.util.concurrent.locks.ReentrantReadWriteLock;

record Ticket(int id, String plate, int floor) {}

/** Readers-writers: many screens read, the gates write. snapshot() reads TWO things that must agree. */
final class OccupancyBoard {
    private final ReentrantReadWriteLock rw = new ReentrantReadWriteLock();
    private final int[] floors;
    private int total;

    OccupancyBoard(int[] occupied) {
        floors = occupied.clone();
        for (int n : occupied) total += n;
    }

    void vacate(int floor) {
        rw.writeLock().lock();
        try {
            if (floors[floor] == 0) throw new IllegalStateException("floor " + floor + " is already empty");
            floors[floor]--;
            total--;
        } finally {
            rw.writeLock().unlock();
        }
    }

    /** {sum of floors, total}: equal in every consistent state. */
    int[] snapshot() {
        rw.readLock().lock();
        try {
            int sum = 0;
            for (int n : floors) sum += n;
            return new int[] {sum, total};
        } finally {
            rw.readLock().unlock();
        }
    }
}

public class Main {
    static final Ticket POISON = new Ticket(-1, "", -1);       // compared with ==
    static final int GATES = 4, WORKERS = 3, SCREENS = 2, TICKETS_PER_GATE = 5_000, PLATES = 40, FLOORS = 3, QUEUE_CAPACITY = 32;
    static final int BASE_FEE = 100;

    static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    static Thread daemon(String name, Runnable body) {
        Thread t = new Thread(body, name);
        t.setDaemon(true);
        return t;
    }

    static int discountPercent(String plate) { return Math.floorMod(plate.hashCode(), 4) * 5; }   // 0, 5, 10 or 15
    static int fee(String plate) { return BASE_FEE - BASE_FEE * discountPercent(plate) / 100; }

    public static void main(String[] args) throws Exception {
        final int total = GATES * TICKETS_PER_GATE;
        Ticket[] tickets = new Ticket[total];
        int[] occupied = new int[FLOORS];
        long expectedRevenue = 0;
        for (int id = 0; id < total; id++) {
            String plate = String.format("KA-01-%04d", (id * 7) % PLATES);
            tickets[id] = new Ticket(id, plate, id % FLOORS);
            occupied[id % FLOORS]++;
            expectedRevenue += fee(plate);                      // single-threaded recomputation
        }

        OccupancyBoard board = new OccupancyBoard(occupied);   // everyone starts parked
        AtomicInteger loaderCalls = new AtomicInteger();
        LoadingCache<String, Integer> discounts = new LoadingCache<>(new LinkedHashLru<>(64), plate -> {
            loaderCalls.incrementAndGet();
            try {
                Thread.sleep(2);                                // a slow loyalty-service call
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return discountPercent(plate);
        });
        BlockingQueue<Ticket> exitQueue = new ArrayBlockingQueue<>(QUEUE_CAPACITY);
        AtomicIntegerArray billed = new AtomicIntegerArray(total);
        LongAdder revenue = new LongAdder();
        AtomicInteger tornSnapshots = new AtomicInteger();
        AtomicInteger snapshots = new AtomicInteger();
        AtomicBoolean gatesDone = new AtomicBoolean();

        List<Thread> workers = new ArrayList<>();
        for (int w = 0; w < WORKERS; w++) {
            workers.add(daemon("billing-" + w, () -> {
                try {
                    Ticket t;
                    while ((t = exitQueue.take()) != POISON) {
                        int discount = discounts.get(t.plate());
                        revenue.add(BASE_FEE - BASE_FEE * discount / 100);
                        billed.incrementAndGet(t.id());
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }));
        }
        List<Thread> gates = new ArrayList<>();
        for (int g = 0; g < GATES; g++) {
            final int first = g * TICKETS_PER_GATE;
            gates.add(daemon("gate-" + g, () -> {
                try {
                    for (int i = first; i < first + TICKETS_PER_GATE; i++) {
                        board.vacate(tickets[i].floor());       // write lock, released before we block on the queue
                        exitQueue.put(tickets[i]);              // blocks when billing falls behind: backpressure
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }));
        }
        List<Thread> screens = new ArrayList<>();
        for (int s = 0; s < SCREENS; s++) {
            screens.add(daemon("screen-" + s, () -> {
                while (!gatesDone.get()) {
                    int[] snap = board.snapshot();
                    snapshots.incrementAndGet();
                    if (snap[0] != snap[1]) tornSnapshots.incrementAndGet();
                }
            }));
        }

        long start = System.nanoTime();
        workers.forEach(Thread::start);
        screens.forEach(Thread::start);
        gates.forEach(Thread::start);

        for (Thread g : gates) g.join(30_000);
        check(gates.stream().noneMatch(Thread::isAlive), "a gate is stuck");
        gatesDone.set(true);
        for (int w = 0; w < WORKERS; w++) exitQueue.put(POISON);   // after ALL gates finished: one pill per worker
        for (Thread w : workers) w.join(30_000);
        for (Thread s : screens) s.join(5_000);
        check(workers.stream().noneMatch(Thread::isAlive), "a worker never saw its pill");
        check(screens.stream().noneMatch(Thread::isAlive), "a screen is stuck");
        long elapsedMs = (System.nanoTime() - start) / 1_000_000;

        for (int id = 0; id < total; id++) check(billed.get(id) == 1, "ticket " + id + " billed " + billed.get(id) + " times");
        check(revenue.sum() == expectedRevenue, "revenue " + revenue.sum() + " != expected " + expectedRevenue);
        check(loaderCalls.get() == PLATES, "discount loader ran " + loaderCalls.get() + " times for " + PLATES + " plates");
        check(tornSnapshots.get() == 0, "a screen saw a torn snapshot");
        int[] end = board.snapshot();
        check(end[0] == 0 && end[1] == 0, "board did not end empty");
        check(exitQueue.isEmpty(), "queue not drained");

        System.out.printf("%,d tickets through %d gates -> %d workers in %d ms%n", total, GATES, WORKERS, elapsedMs);
        System.out.printf("each billed exactly once; revenue %,d = expected; discount loader ran %d times for %d plates%n",
                revenue.sum(), loaderCalls.get(), PLATES);
        System.out.printf("%,d board snapshots, 0 torn; board ends at 0; all workers exited on their pill%n", snapshots.get());
        System.out.println("04_parking_lot_pipeline: all asserted checks passed");
    }
}
