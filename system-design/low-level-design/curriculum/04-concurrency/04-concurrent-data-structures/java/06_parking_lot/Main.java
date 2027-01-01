/*
 * The parking-lot spine, with the three structures each doing the one job it is good at:
 *
 *   spotToTicket  ConcurrentHashMap       who holds which spot        (claim = putIfAbsent, release = remove(k, v))
 *   waitingLane   ArrayBlockingQueue      cars waiting for a spot     (bounded: a full lane says no)
 *   listeners     CopyOnWriteArrayList    display boards              (read on every park, changed rarely)
 *
 * Phases run one after another; inside each phase several threads race. The totals asserted at the end of a
 * phase do not depend on who wins any single race.
 *
 * Run:  javac -Xlint:all -d out Main.java && java -cp out Main
 */
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

public class Main {
    enum VehicleType { CAR, BIKE }

    record Vehicle(String plate, VehicleType type) {}

    record Ticket(long id, String plate, VehicleType type) {}

    enum Arrival { PARKED, QUEUED, TURNED_AWAY }

    interface LotListener {
        void onParked(String spot, Ticket ticket);
        void onFreed(String spot, Ticket ticket);
    }

    static final class Board implements LotListener {
        final AtomicInteger parked = new AtomicInteger();
        final AtomicInteger freed = new AtomicInteger();
        @Override public void onParked(String spot, Ticket ticket) { parked.incrementAndGet(); }
        @Override public void onFreed(String spot, Ticket ticket) { freed.incrementAndGet(); }
    }

    static final class ParkingLot {
        private final List<String> spotIds;                                   // fixed at construction
        private final BlockingQueue<Vehicle> waitingLane;                     // injected: any bounded BlockingQueue
        private final boolean atomicClaim;                                    // demo switch: false = the broken version
        private final ConcurrentMap<String, Ticket> spotToTicket = new ConcurrentHashMap<>();
        private final ConcurrentMap<VehicleType, Integer> parkedByType = new ConcurrentHashMap<>();
        private final List<LotListener> listeners = new CopyOnWriteArrayList<>();
        private final AtomicLong ticketIds = new AtomicLong();

        ParkingLot(List<String> spotIds, BlockingQueue<Vehicle> waitingLane, boolean atomicClaim) {
            this.spotIds = List.copyOf(spotIds);
            this.waitingLane = waitingLane;
            this.atomicClaim = atomicClaim;
        }

        void addListener(LotListener listener) { listeners.add(listener); }

        Optional<Ticket> park(Vehicle vehicle) {
            Ticket ticket = new Ticket(ticketIds.incrementAndGet(), vehicle.plate(), vehicle.type());
            for (String spot : spotIds) {
                if (claim(spot, ticket)) {
                    parkedByType.merge(ticket.type(), 1, Integer::sum);
                    for (LotListener listener : listeners) listener.onParked(spot, ticket);
                    return Optional.of(ticket);
                }
            }
            return Optional.empty();
        }

        private boolean claim(String spot, Ticket ticket) {
            if (atomicClaim) return spotToTicket.putIfAbsent(spot, ticket) == null;   // one atomic step
            if (spotToTicket.containsKey(spot)) return false;                         // BEFORE: check ...
            spotToTicket.put(spot, ticket);                                           // ... then act
            return true;
        }

        /** Only the holder of THIS ticket can free the spot; a stale or duplicate release changes nothing. */
        boolean release(String spot, Ticket ticket) {
            if (!spotToTicket.remove(spot, ticket)) return false;
            parkedByType.merge(ticket.type(), -1, Integer::sum);
            for (LotListener listener : listeners) listener.onFreed(spot, ticket);
            return true;
        }

        /** The gate: park now, else wait in the lane if there is room, else go away. */
        Arrival arrive(Vehicle vehicle) {
            if (park(vehicle).isPresent()) return Arrival.PARKED;
            return waitingLane.offer(vehicle) ? Arrival.QUEUED : Arrival.TURNED_AWAY;
        }

        /** A gate worker: serve the lane until it has been empty for 100 ms. Returns {parked, turnedAway}. */
        int[] serveLane() throws InterruptedException {
            int parked = 0, turnedAway = 0;
            Vehicle next;
            while ((next = waitingLane.poll(100, TimeUnit.MILLISECONDS)) != null) {
                if (park(next).isPresent()) parked++; else turnedAway++;
            }
            return new int[] {parked, turnedAway};
        }

        /** A copy, not the live map: callers cannot bypass putIfAbsent / remove(k, v) (the composition-over-inheritance module, "do not leak the part"). */
        Map<String, Ticket> occupied() { return Map.copyOf(spotToTicket); }

        int occupiedByType(VehicleType type) { return parkedByType.getOrDefault(type, 0); }
        int laneLength() { return waitingLane.size(); }
    }

    static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    static ExecutorService daemonPool(int threads) {
        return Executors.newFixedThreadPool(threads, r -> {
            Thread t = new Thread(r);
            t.setDaemon(true);
            return t;
        });
    }

    /** Runs the tasks together on `threads` threads; returns each task's result. A hang becomes a TimeoutException. */
    static <T> List<T> runTogether(int threads, List<Callable<T>> tasks) throws Exception {
        ExecutorService pool = daemonPool(threads);
        CountDownLatch startLine = new CountDownLatch(1);
        try {
            List<Future<T>> futures = new ArrayList<>();
            for (Callable<T> task : tasks) {
                futures.add(pool.submit(() -> {
                    startLine.await(10, TimeUnit.SECONDS);
                    return task.call();
                }));
            }
            startLine.countDown();
            List<T> results = new ArrayList<>();
            for (Future<T> f : futures) results.add(f.get(30, TimeUnit.SECONDS));
            return results;
        } finally {
            pool.shutdownNow();
        }
    }

    static List<String> spots(int n) {
        List<String> ids = new ArrayList<>();
        for (int i = 0; i < n; i++) ids.add("S" + i);
        return ids;
    }

    static List<Vehicle> vehicles(int n) {
        List<Vehicle> list = new ArrayList<>();
        for (int i = 0; i < n; i++) list.add(new Vehicle("PLATE-" + i, i % 2 == 0 ? VehicleType.CAR : VehicleType.BIKE));
        return list;
    }

    /** Eight gates share the arrivals (gate g handles vehicles g, g+8, ...). Returns {parked, queued, turnedAway}. */
    static int[] arrivals(ParkingLot lot, List<Vehicle> cars, int gates, Runnable duringRush) throws Exception {
        List<Callable<int[]>> tasks = new ArrayList<>();
        for (int g = 0; g < gates; g++) {
            final int gate = g;
            tasks.add(() -> {
                int[] counts = new int[3];
                for (int i = gate; i < cars.size(); i += gates) counts[lot.arrive(cars.get(i)).ordinal()]++;
                return counts;
            });
        }
        if (duringRush != null) tasks.add(() -> { duringRush.run(); return new int[3]; });
        int[] total = new int[3];
        for (int[] part : runTogether(gates + 1, tasks)) for (int k = 0; k < 3; k++) total[k] += part[k];
        return total;
    }

    public static void main(String[] args) throws Exception {
        final int SPOTS = 50, LANE = 20, CARS = 200, GATES = 8;

        // ---- Before: the same lot with check-then-act. Reported, not asserted.
        ParkingLot naive = new ParkingLot(spots(SPOTS), new ArrayBlockingQueue<>(LANE), false);
        int[] naiveCounts = arrivals(naive, vehicles(CARS), GATES, null);
        System.out.printf("BEFORE (containsKey then put): %d tickets issued for %d spots (map holds %d)  [observed]%n",
                naiveCounts[0], SPOTS, naive.occupied().size());

        // ---- After
        ParkingLot lot = new ParkingLot(spots(SPOTS), new ArrayBlockingQueue<>(LANE), true);
        Board boardA = new Board(), boardB = new Board(), lateBoard = new Board();
        lot.addListener(boardA);
        lot.addListener(boardB);

        // Phase 1: 200 cars, 8 gates, 50 spots, lane of 20. A third board registers once ~10 cars are in.
        int[] p1 = arrivals(lot, vehicles(CARS), GATES, () -> {
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
            while (lot.occupied().size() < 10 && System.nanoTime() < deadline) Thread.onSpinWait();
            lot.addListener(lateBoard);   // registers once ~10 cars are in, while the gates are still parking
        });
        Map<String, Ticket> held = lot.occupied();
        Set<Long> distinctTickets = new HashSet<>();
        for (Ticket t : held.values()) distinctTickets.add(t.id());
        check(p1[0] == SPOTS && held.size() == SPOTS, "phase 1: exactly one ticket per spot");
        check(distinctTickets.size() == SPOTS, "phase 1: no ticket holds two spots");
        check(p1[1] == LANE && lot.laneLength() == LANE, "phase 1: the lane took exactly its capacity");
        check(p1[2] == CARS - SPOTS - LANE, "phase 1: everyone else was turned away");
        check(boardA.parked.get() == SPOTS && boardB.parked.get() == SPOTS, "phase 1: every board heard every park");
        check(lateBoard.parked.get() <= SPOTS, "phase 1: the late board registered without breaking the notification loop");
        check(lot.occupiedByType(VehicleType.CAR) + lot.occupiedByType(VehicleType.BIKE) == SPOTS, "phase 1: merge() lost no count");
        System.out.printf("PHASE 1: %d cars, %d gates -> parked %d, queued %d, turned away %d; boards A/B heard %d/%d parks; late board heard %d (observed)%n",
                CARS, GATES, p1[0], p1[1], p1[2], boardA.parked.get(), boardB.parked.get(), lateBoard.parked.get());

        // Phase 2: free 10 spots, but every release is attempted by 4 threads at once.
        List<Map.Entry<String, Ticket>> toFree = new ArrayList<>(held.entrySet()).subList(0, 10);
        List<Callable<Integer>> releasers = new ArrayList<>();
        for (int t = 0; t < 4; t++) {
            releasers.add(() -> {
                int freedHere = 0;
                for (Map.Entry<String, Ticket> e : toFree) if (lot.release(e.getKey(), e.getValue())) freedHere++;
                return freedHere;
            });
        }
        int freedTotal = 0;
        for (int n : runTogether(4, releasers)) freedTotal += n;
        check(freedTotal == 10, "phase 2: 40 release attempts, exactly 10 effective");
        check(lot.occupied().size() == SPOTS - 10, "phase 2: 40 spots held");
        check(boardA.freed.get() == 10 && boardB.freed.get() == 10, "phase 2: one onFreed per real release");
        check(lot.occupiedByType(VehicleType.CAR) + lot.occupiedByType(VehicleType.BIKE) == SPOTS - 10, "phase 2: counters follow");
        System.out.printf("PHASE 2: 4 threads x 10 releases = 40 attempts -> %d effective (asserted); spots held %d%n", freedTotal, lot.occupied().size());

        // Phase 3: four gate workers drain the lane into the 10 free spots.
        List<Callable<int[]>> workers = new ArrayList<>();
        for (int w = 0; w < 4; w++) workers.add(lot::serveLane);
        int parkedFromLane = 0, turnedAwayFromLane = 0;
        for (int[] r : runTogether(4, workers)) { parkedFromLane += r[0]; turnedAwayFromLane += r[1]; }
        check(parkedFromLane == 10 && turnedAwayFromLane == LANE - 10, "phase 3: 10 free spots took 10 of the 20 waiting");
        check(lot.laneLength() == 0 && lot.occupied().size() == SPOTS, "phase 3: lane empty, lot full again");
        check(boardA.parked.get() == SPOTS + 10, "phase 3: board A heard the 10 new parks");
        check(lot.occupiedByType(VehicleType.CAR) + lot.occupiedByType(VehicleType.BIKE) == SPOTS, "phase 3: counters add up");
        System.out.printf("PHASE 3: 4 workers drained the lane -> parked %d, turned away %d; lot holds %d; board A heard %d parks, %d frees (asserted)%n",
                parkedFromLane, turnedAwayFromLane, lot.occupied().size(), boardA.parked.get(), boardA.freed.get());

        System.out.println("06_parking_lot: all checks passed");
        System.exit(0);
    }
}
