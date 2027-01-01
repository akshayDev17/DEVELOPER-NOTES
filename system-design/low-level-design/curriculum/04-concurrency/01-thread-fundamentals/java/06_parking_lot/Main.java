/*
 * Worked example: a thread-safe parking lot, designed from its invariants.
 *
 * Shared mutable state and what guards it:
 *
 *   state                       invariant                                   guarded by
 *   Floor.spots[]               a spot holds at most one plate              that Floor's monitor
 *   Floor.free                  free == number of null entries in spots[]   that Floor's monitor (same lock as spots[])
 *   the pair (from, to) on move the car is on exactly one floor, never 0/2  BOTH floors' monitors, taken in id order
 *
 * Design decisions (each one is a concurrency decision, not a style one):
 *   - one lock per floor, not one for the lot: gates on different floors do not wait for each other
 *   - park() visits floors one at a time and never holds two locks: no deadlock possible there
 *   - move() is the only code that needs two locks, so it is the only code with a lock-order rule
 *   - a Ticket is an immutable record: nothing to guard after it is handed out
 *
 * Checks (all deterministic: they hold for every interleaving of the fixed lot):
 *   - 8 gates run random park / unpark / move operations; at the end every invariant above is verified
 *   - the run has a watchdog, so a hang is reported as a failure and never blocks the shell
 *
 * Negative control: the SAME code with the locks made ineffective. Its violations are reported (not asserted) to show that
 * the checker is able to notice the bugs this module is about.
 *
 * Run:  javac -Xlint:all -d out Main.java && java -cp out Main
 */
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

public class Main {
    record Ticket(int floor, int spot, String plate) { }

    static final class Floor {
        final int id;
        private final String[] spots;        // guarded by the floor's lock; null = free
        private int free;                     // guarded by the floor's lock
        private final boolean effectiveLocks; // false only in the negative control

        Floor(int id, int capacity, boolean effectiveLocks) {
            this.id = id;
            this.spots = new String[capacity];
            this.free = capacity;
            this.effectiveLocks = effectiveLocks;
        }

        /** The monitor to lock. In the negative control every call gets a private object, so nothing is mutually excluded. */
        Object lock() { return effectiveLocks ? this : new Object(); }

        Optional<Ticket> tryPark(String plate) {
            synchronized (lock()) {
                if (free == 0) return Optional.empty();
                for (int i = 0; i < spots.length; i++) {
                    if (spots[i] == null) {
                        spots[i] = plate;
                        free--;
                        return Optional.of(new Ticket(id, i, plate));
                    }
                }
                throw new IllegalStateException("floor " + id + ": free=" + free + " but no empty spot");
            }
        }

        boolean release(Ticket ticket) {
            synchronized (lock()) {
                if (!ticket.plate().equals(spots[ticket.spot()])) return false;
                spots[ticket.spot()] = null;
                free++;
                return true;
            }
        }

        /** Verifies this floor's own invariant. Call when no other thread is running. */
        int occupiedOrThrow() {
            synchronized (lock()) {
                int occupied = 0;
                for (String plate : spots) if (plate != null) occupied++;
                if (spots.length - occupied != free) throw new IllegalStateException("floor " + id + ": free=" + free + " but " + (spots.length - occupied) + " empty spots");
                return occupied;
            }
        }

        String plateAt(int spot) {
            synchronized (lock()) { return spots[spot]; }
        }
    }

    static final class ParkingLot {
        private final List<Floor> floors = new ArrayList<>();

        ParkingLot(int floorCount, int spotsPerFloor, boolean effectiveLocks) {
            for (int i = 0; i < floorCount; i++) floors.add(new Floor(i, spotsPerFloor, effectiveLocks));
        }

        List<Floor> floors() { return floors; }

        /** Holds at most one floor lock at a time. */
        Optional<Ticket> park(String plate) {
            for (Floor floor : floors) {
                Optional<Ticket> ticket = floor.tryPark(plate);
                if (ticket.isPresent()) return ticket;
            }
            return Optional.empty();
        }

        boolean unpark(Ticket ticket) { return floors.get(ticket.floor()).release(ticket); }

        /** Moves a parked car to another floor. Both floors are locked, always the lower id first. Empty if the target is full. */
        Optional<Ticket> move(Ticket ticket, int toFloor) {
            Floor from = floors.get(ticket.floor()), to = floors.get(toFloor);
            if (from == to) return Optional.of(ticket);                       // already there
            Floor first = from.id <= to.id ? from : to;
            Floor second = first == from ? to : from;
            synchronized (first.lock()) {
                synchronized (second.lock()) {
                    Optional<Ticket> moved = to.tryPark(ticket.plate());      // reentrant: we already hold this floor's lock
                    if (moved.isEmpty()) return Optional.empty();             // target full: the car stays where it was
                    if (!from.release(ticket)) throw new IllegalStateException("moved a car that was not at its ticket");
                    return moved;
                }
            }
        }
    }

    /** What one gate did, plus how many times it noticed something wrong. */
    static final class GateStats {
        final List<Ticket> held = new ArrayList<>();   // confined to its gate thread until the gate finishes
        int parked, unparked, moved, rejected, violations;
    }

    static void gate(ParkingLot lot, int gateId, int ops, GateStats stats) {
        Random rnd = new Random(gateId);
        int plateSeq = 0;
        for (int i = 0; i < ops; i++) {
            try {
                int action = rnd.nextInt(10);
                if (action < 4 || stats.held.isEmpty()) {
                    Optional<Ticket> t = lot.park("G" + gateId + "-" + plateSeq++);
                    if (t.isPresent()) { stats.held.add(t.get()); stats.parked++; } else stats.rejected++;
                } else if (action < 7) {
                    Ticket t = stats.held.remove(rnd.nextInt(stats.held.size()));
                    if (lot.unpark(t)) stats.unparked++; else stats.violations++;
                } else {
                    int k = rnd.nextInt(stats.held.size());
                    Optional<Ticket> t = lot.move(stats.held.get(k), rnd.nextInt(lot.floors().size()));
                    if (t.isPresent()) { stats.held.set(k, t.get()); stats.moved++; } else stats.rejected++;
                }
            } catch (IllegalStateException e) {
                stats.violations++;
            }
        }
    }

    /** Runs all gates, then verifies the invariants. Returns the total number of violations seen. */
    static int run(String label, boolean effectiveLocks, boolean assertClean) throws InterruptedException {
        int gates = 8, opsPerGate = 100_000, floors = 4, spotsPerFloor = 8;
        ParkingLot lot = new ParkingLot(floors, spotsPerFloor, effectiveLocks);
        GateStats[] stats = new GateStats[gates];
        CountDownLatch done = new CountDownLatch(gates);
        for (int g = 0; g < gates; g++) {
            final int id = g;
            stats[g] = new GateStats();
            Thread t = new Thread(() -> { gate(lot, id, opsPerGate, stats[id]); done.countDown(); }, "gate-" + g);
            t.setDaemon(true);                                    // a hung gate must not keep the JVM alive
            t.start();
        }
        if (!done.await(30, TimeUnit.SECONDS)) throw new AssertionError(label + ": gates did not finish in 30 s (hang)");

        int violations = 0, parked = 0, unparked = 0, moved = 0, rejected = 0, held = 0;
        Set<String> plates = new HashSet<>();
        for (GateStats s : stats) {                               // await() happens-after every countDown(): safe to read
            violations += s.violations; parked += s.parked; unparked += s.unparked; moved += s.moved; rejected += s.rejected; held += s.held.size();
            for (Ticket t : s.held) {
                if (!t.plate().equals(lot.floors().get(t.floor()).plateAt(t.spot()))) violations++;   // ticket points at its car
                if (!plates.add(t.plate())) violations++;                                              // no plate held twice
            }
        }
        int occupied = 0;
        for (Floor f : lot.floors()) {
            try { occupied += f.occupiedOrThrow(); } catch (IllegalStateException e) { violations++; }
        }
        if (occupied != held) violations++;                       // every occupied spot has exactly one ticket

        System.out.printf("%-26s: %d gates x %d ops: parked %d, unparked %d, moved %d, rejected (full) %d; occupied spots %d, tickets held %d; violations %d%n",
                label, gates, opsPerGate, parked, unparked, moved, rejected, occupied, held, violations);
        if (assertClean && violations != 0) throw new AssertionError(label + ": invariants violated: " + violations);
        return violations;
    }

    public static void main(String[] args) throws InterruptedException {
        run("fixed (asserted clean)", true, true);
        int control = run("negative control (reported)", false, false);
        if (control == 0) System.out.println("note: the negative control did NOT violate an invariant on this machine this run");
        System.out.println("06_parking_lot: fixed lot passed all invariant checks");
    }
}
