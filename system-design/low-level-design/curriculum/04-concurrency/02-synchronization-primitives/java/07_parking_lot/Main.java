/*
 * Worked example: the parking lot, with each primitive doing the one job it is shaped for.
 *
 *   Semaphore(capacity)        admission: "at most N cars inside"; tryAcquire = "lot full" without blocking
 *   ReentrantReadWriteLock     the slot table: gates write it, dashboards read it
 *   CountDownLatch             the test harness: one start gun, one "all gates finished"
 *
 * Not used on purpose: wait/notify. The Semaphore already blocks a car until a slot frees up (compare 06).
 *
 * Races are nondeterministic: "before" sections PRINT what they observed and never assert that a race
 * happened. The asserts on the real lot hold on every run.
 *
 * Run:  javac -Xlint:all -d out Main.java && java -cp out Main
 */
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.ReentrantReadWriteLock;

record Ticket(int slot, String plate) { }

final class ParkingLot {
    private final Semaphore freeSlots;                              // how many cars may be inside
    private final ReentrantReadWriteLock tableLock = new ReentrantReadWriteLock();
    private final String[] table;                                   // slot -> plate; guarded by tableLock

    ParkingLot(int capacity) {
        freeSlots = new Semaphore(capacity);
        table = new String[capacity];
    }

    /** "Lot full" is a normal answer, so it is an empty Optional, not an exception and not a wait. */
    Optional<Ticket> tryPark(String plate) {
        if (!freeSlots.tryAcquire()) return Optional.empty();
        return Optional.of(assignSlot(plate));
    }

    /** Waits up to `ms` for a slot to free up. The Semaphore does the waiting; no wait/notify here. */
    Optional<Ticket> parkWithin(String plate, long ms) throws InterruptedException {
        if (!freeSlots.tryAcquire(ms, TimeUnit.MILLISECONDS)) return Optional.empty();
        return Optional.of(assignSlot(plate));
    }

    /** Holding a permit guarantees a free slot exists. The write lock makes picking it atomic. */
    private Ticket assignSlot(String plate) {
        tableLock.writeLock().lock();
        try {
            for (int i = 0; i < table.length; i++) {
                if (table[i] == null) { table[i] = plate; return new Ticket(i, plate); }
            }
            throw new IllegalStateException("permit held but no free slot: the permit/slot invariant is broken");
        } finally {
            tableLock.writeLock().unlock();
        }
    }

    void leave(Ticket ticket) {
        tableLock.writeLock().lock();
        try {
            if (!ticket.plate().equals(table[ticket.slot()])) throw new IllegalArgumentException("not parked there: " + ticket);
            table[ticket.slot()] = null;                             // 1. free the slot ...
        } finally {
            tableLock.writeLock().unlock();
        }
        freeSlots.release();                                         // 2. ... THEN give the permit back, never before
    }

    /** A consistent copy for dashboards: many of these can run at once. */
    List<String> snapshot() {
        tableLock.readLock().lock();
        try { return new ArrayList<>(Arrays.asList(table)); } finally { tableLock.readLock().unlock(); }
    }

    int occupied() {
        int n = 0;
        for (String s : snapshot()) if (s != null) n++;
        return n;
    }

    int freePermits() { return freeSlots.availablePermits(); }
}

final class Before {
    /** Same lot, but leave() hands the permit back BEFORE it clears the slot. */
    static class EagerReleaseLot {
        private final Semaphore freeSlots;
        private final ReentrantReadWriteLock tableLock = new ReentrantReadWriteLock();
        private final String[] table;

        EagerReleaseLot(int capacity) { freeSlots = new Semaphore(capacity); table = new String[capacity]; }

        /** @return the slot, -1 for "lot full", -2 for "permit held but no free slot" (the invariant is broken). */
        int tryPark(String plate) {
            if (!freeSlots.tryAcquire()) return -1;
            tableLock.writeLock().lock();
            try {
                for (int i = 0; i < table.length; i++) if (table[i] == null) { table[i] = plate; return i; }
                freeSlots.release();                                 // undo, so the demo can keep running
                return -2;                                           // a permit was held but no slot was free
            } finally {
                tableLock.writeLock().unlock();
            }
        }

        void leave(int slot) {
            freeSlots.release();                                     // permit is back while the slot is still occupied
            tableLock.writeLock().lock();
            try { table[slot] = null; } finally { tableLock.writeLock().unlock(); }
        }
    }
}

public class Main {
    static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    static void watchdog(int seconds) {
        Thread dog = new Thread(() -> {
            try { Thread.sleep(seconds * 1000L); } catch (InterruptedException e) { return; }
            System.err.println("WATCHDOG: example hung for " + seconds + " s, halting");
            Runtime.getRuntime().halt(2);
        });
        dog.setDaemon(true);
        dog.start();
    }

    static Thread daemon(Runnable body) {
        Thread t = new Thread(body);
        t.setDaemon(true);
        return t;
    }

    static void join(Thread t) throws InterruptedException {
        t.join(10_000);
        check(!t.isAlive(), "thread did not finish within 10 s");
    }

    static void awaitState(Thread t, Thread.State wanted) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (t.getState() != wanted) {
            check(System.nanoTime() < deadline, "thread never reached " + wanted + ", stuck in " + t.getState());
            Thread.sleep(1);
        }
    }

    static void holdBriefly() {
        for (int spin = 0; spin < 100; spin++) Thread.onSpinWait();
    }

    public static void main(String[] args) throws Exception {
        watchdog(60);

        // ---- Scene 1 (deterministic): fill the lot, refuse, free one, wait for it --------------------
        int capacity = 3;
        ParkingLot lot = new ParkingLot(capacity);
        List<Ticket> tickets = new ArrayList<>();
        for (int i = 0; i < capacity; i++) tickets.add(lot.tryPark("CAR-" + i).orElseThrow());
        check(tickets.stream().map(Ticket::slot).distinct().count() == capacity, "three cars, three different slots");
        check(lot.tryPark("CAR-X").isEmpty(), "full lot: tryPark answers 'no' immediately");
        check(lot.parkWithin("CAR-X", 50).isEmpty(), "full lot: parkWithin gives up after its timeout");

        AtomicReference<Optional<Ticket>> waiterResult = new AtomicReference<>();
        Thread waiter = daemon(() -> {
            try { waiterResult.set(lot.parkWithin("CAR-W", 5000)); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        });
        waiter.start();
        awaitState(waiter, Thread.State.TIMED_WAITING);              // parked inside the semaphore, holding no lock
        Ticket leaving = tickets.get(1);
        lot.leave(leaving);                                          // frees slot 1, then releases the permit
        join(waiter);
        check(waiterResult.get().isPresent(), "the waiting car was admitted when a slot freed up");
        check(waiterResult.get().get().slot() == leaving.slot(), "and it got exactly the slot that was freed");
        System.out.println("1: full lot refused CAR-X twice; a waiting car got slot " + leaving.slot() + " the moment it was freed");

        // ---- Scene 2 (observed): release the permit before clearing the slot -------------------------
        Before.EagerReleaseLot eager = new Before.EagerReleaseLot(capacity);
        AtomicInteger brokenInvariant = new AtomicInteger();
        AtomicBoolean stopEager = new AtomicBoolean();
        CountDownLatch startEager = new CountDownLatch(1);
        Thread[] eagerPool = new Thread[4];
        for (int g = 0; g < eagerPool.length; g++) {
            eagerPool[g] = daemon(() -> {
                try { startEager.await(); } catch (InterruptedException e) { return; }
                while (!stopEager.get()) {
                    int slot = eager.tryPark("E");
                    if (slot == -2) brokenInvariant.incrementAndGet();
                    if (slot >= 0) eager.leave(slot);
                }
            });
            eagerPool[g].start();
        }
        startEager.countDown();
        Thread.sleep(300);
        stopEager.set(true);
        for (Thread t : eagerPool) join(t);
        System.out.println("2 before: permit released before the slot was cleared -> a car held a permit but found no free slot "
                + brokenInvariant.get() + " times in 300 ms   (observed this run, not asserted)");

        // ---- Scene 3: gates + dashboards under load, with start gun and finish latch -----------------
        ParkingLot busy = new ParkingLot(capacity);
        int gates = 4, carsPerGate = 5_000;
        CountDownLatch startGun = new CountDownLatch(1);
        CountDownLatch gatesDone = new CountDownLatch(gates);
        AtomicBoolean gatesFinished = new AtomicBoolean();
        Set<Integer> inLot = ConcurrentHashMap.newKeySet();         // independent record of which slots are in use
        AtomicInteger insideNow = new AtomicInteger();              // exact count of cars between tryPark and leave
        AtomicInteger doubleBooked = new AtomicInteger();
        AtomicInteger highestInside = new AtomicInteger();
        AtomicInteger parked = new AtomicInteger();
        AtomicInteger refused = new AtomicInteger();
        AtomicInteger crashes = new AtomicInteger();

        List<Thread> threads = new ArrayList<>();
        for (int g = 0; g < gates; g++) {
            int gate = g;
            Thread t = daemon(() -> {
                try {
                    startGun.await();
                    for (int i = 0; i < carsPerGate; i++) {
                        Optional<Ticket> ticket = busy.tryPark("G" + gate + "-" + i);
                        if (ticket.isEmpty()) { refused.incrementAndGet(); continue; }
                        if (!inLot.add(ticket.get().slot())) doubleBooked.incrementAndGet();   // someone else is in that slot
                        highestInside.accumulateAndGet(insideNow.incrementAndGet(), Math::max);
                        holdBriefly();
                        insideNow.decrementAndGet();                  // leave the records BEFORE leaving the lot
                        inLot.remove(ticket.get().slot());
                        busy.leave(ticket.get());
                        parked.incrementAndGet();
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                } catch (RuntimeException e) {
                    crashes.incrementAndGet();
                } finally {
                    gatesDone.countDown();                            // always, or the finish latch never opens
                }
            });
            threads.add(t);
        }
        AtomicInteger highestSeenByDashboards = new AtomicInteger();
        AtomicInteger dashboardSnapshots = new AtomicInteger();
        for (int d = 0; d < 2; d++) {
            threads.add(daemon(() -> {
                try { startGun.await(); } catch (InterruptedException e) { return; }
                while (!gatesFinished.get()) {
                    long inside = busy.snapshot().stream().filter(s -> s != null).count();
                    highestSeenByDashboards.accumulateAndGet((int) inside, Math::max);
                    dashboardSnapshots.incrementAndGet();
                }
            }));
        }
        for (Thread t : threads) t.start();
        startGun.countDown();
        check(gatesDone.await(30, TimeUnit.SECONDS), "all gates finished");
        gatesFinished.set(true);
        for (Thread t : threads) join(t);

        check(crashes.get() == 0, "no gate hit an exception");
        check(doubleBooked.get() == 0, "no slot was ever handed to two cars at once");
        check(highestInside.get() <= capacity, "never more than " + capacity + " cars inside, saw " + highestInside.get());
        check(highestSeenByDashboards.get() <= capacity, "no dashboard ever saw more than " + capacity + " cars");
        check(parked.get() + refused.get() == gates * carsPerGate, "every arrival was parked or refused");
        check(busy.occupied() == 0 && inLot.isEmpty(), "everyone left");
        check(busy.freePermits() == capacity, "all permits are back");
        System.out.println("3: " + gates + " gates x " + carsPerGate + " cars on " + capacity + " slots: parked " + parked.get()
                + ", refused " + refused.get() + ", highest inside " + highestInside.get() + ", double-booked " + doubleBooked.get()
                + ", dashboard snapshots " + dashboardSnapshots.get() + " (highest seen " + highestSeenByDashboards.get() + ")");

        System.out.println("07_parking_lot: all checks passed");
    }
}
