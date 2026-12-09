/*
 * Worked example: which parts of a parking lot are lock-free, and which tool each one gets.
 *
 *   TicketIds   AtomicLong        the RETURNED value is used (a unique id)          -> AtomicLong.incrementAndGet
 *   SpotPool    Treiber stack     the allocation DECISION: "give me a free spot"    -> CAS on one head reference
 *   LotStats    LongAdder         advisory numbers (sign, dashboards), never a gate -> LongAdder
 *
 * Design decision: there is NO separate "free spots" counter next to the pool. Two lock-free objects
 * (counter + stack) cannot be updated together, so they would drift apart. The pool is the single source
 * of truth: an empty pool IS "lot full".
 *
 * Stress: 16 threads, 8 spots, every thread parks and unparks many times.
 * Deterministic checks: no spot is ever held by two cars; ticket ids are unique; the pool ends with
 * exactly the 8 spots, each once; the stats balance. Reported only (nondeterministic): how many arrivals found the lot full.
 *
 * Run:  javac -Xlint:all -d out Main.java && java -cp out Main
 */
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicIntegerArray;
import java.util.concurrent.atomic.AtomicLong;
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
            }, "car-" + t);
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

    // ---- the lot -----------------------------------------------------------------------------------
    record Ticket(long id, int spot) {}

    /** Treiber stack of free spot numbers. Fresh node per release, so no ABA (see ../05_aba). */
    static final class SpotPool {
        private record Node(int spot, Node next) {}
        private final AtomicReference<Node> head = new AtomicReference<>();

        SpotPool(int capacity) { for (int s = capacity - 1; s >= 0; s--) release(s); }

        void release(int spot) {
            while (true) {
                Node h = head.get();
                if (head.compareAndSet(h, new Node(spot, h))) return;
            }
        }

        /** @return a free spot, or -1 if none is free right now. */
        int acquire() {
            while (true) {
                Node h = head.get();
                if (h == null) return -1;
                if (head.compareAndSet(h, h.next())) return h.spot();
            }
        }
    }

    static final class TicketIds {
        private final AtomicLong last = new AtomicLong();
        long next() { return last.incrementAndGet(); }
    }

    static final class LotStats {
        final LongAdder entered = new LongAdder();
        final LongAdder rejected = new LongAdder();
        final LongAdder occupied = new LongAdder();     // for the display sign: approximate while cars are moving, exact at rest
    }

    static final class ParkingLot {
        private final SpotPool pool;
        private final TicketIds ids = new TicketIds();
        private final LotStats stats = new LotStats();

        ParkingLot(int capacity) { pool = new SpotPool(capacity); }

        Optional<Ticket> park() {
            int spot = pool.acquire();
            if (spot < 0) { stats.rejected.increment(); return Optional.empty(); }
            stats.entered.increment();
            stats.occupied.increment();
            return Optional.of(new Ticket(ids.next(), spot));
        }

        void unpark(Ticket ticket) {
            stats.occupied.decrement();
            pool.release(ticket.spot());
        }

        LotStats stats() { return stats; }
        int takeAnySpotForCheck() { return pool.acquire(); }
    }

    public static void main(String[] args) throws Exception {
        int capacity = 8, threads = 16, arrivalsPerThread = 50_000;
        ParkingLot lot = new ParkingLot(capacity);

        AtomicIntegerArray holder = new AtomicIntegerArray(capacity);                 // test harness: 1 = a car is in this spot
        AtomicIntegerArray ticketSeen = new AtomicIntegerArray(threads * arrivalsPerThread + 2);
        AtomicInteger doubleAllocations = new AtomicInteger();
        AtomicInteger duplicateTickets = new AtomicInteger();

        runTogether(threads, id -> {
            for (int i = 0; i < arrivalsPerThread; i++) {
                Optional<Ticket> ticket = lot.park();
                if (ticket.isEmpty()) continue;                                         // lot full: the car drives on
                Ticket t = ticket.get();
                if (!holder.compareAndSet(t.spot(), 0, 1)) doubleAllocations.incrementAndGet();
                if (ticketSeen.incrementAndGet((int) t.id()) != 1) duplicateTickets.incrementAndGet();
                for (int spin = 0; spin < 20; spin++) Thread.onSpinWait();               // the car stays a little while
                if (!holder.compareAndSet(t.spot(), 1, 0)) doubleAllocations.incrementAndGet();
                lot.unpark(t);
            }
        });

        long attempts = (long) threads * arrivalsPerThread;
        LotStats stats = lot.stats();
        check(doubleAllocations.get() == 0, "a spot was held by two cars: " + doubleAllocations.get());
        check(duplicateTickets.get() == 0, "duplicate ticket ids: " + duplicateTickets.get());
        check(stats.entered.sum() + stats.rejected.sum() == attempts, "every arrival is either admitted or rejected");
        check(stats.occupied.sum() == 0, "sign shows " + stats.occupied.sum() + " cars at rest, expected 0");

        boolean[] back = new boolean[capacity];
        int returned = 0;
        for (int s; (s = lot.takeAnySpotForCheck()) >= 0; returned++) {
            check(!back[s], "spot " + s + " is in the pool twice");
            back[s] = true;
        }
        check(returned == capacity, "pool holds " + returned + " spots, expected " + capacity);

        System.out.println("arrivals " + attempts + ": admitted " + stats.entered.sum() + ", found the lot full " + stats.rejected.sum()
                + "   <- the split is nondeterministic");
        System.out.println("no spot ever held by two cars, " + stats.entered.sum() + " ticket ids all unique, pool ends with exactly "
                + capacity + " spots, sign shows 0 at rest");
        System.out.println("all deterministic checks passed");
    }
}
