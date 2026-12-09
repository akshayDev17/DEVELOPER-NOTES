/*
 * When dependency injection replaces Singleton and Factory.
 *
 * A Singleton bundles two jobs: (1) there is exactly one instance, (2) anyone can reach it from anywhere.
 * DI keeps job 1 by WIRING (main creates one and passes it around) and drops job 2.
 *
 * Part 1, Singleton -> injected single instance
 *   Before: ParkingLot.getInstance() is reached from inside the gates. State leaks between "tests".
 *   After:  the gates take a lot in their constructor. One lot in production, a fresh lot per test.
 *
 * Part 2, Factory -> injected collaborator, and where the factory stays
 *   Before: the exit flow calls ReceiptSenderFactory.create(kind) internally. A test cannot see what was sent.
 *   After:  the exit flow takes a ReceiptSender. Chosen once at startup, replaced by a recorder in tests.
 *   Stays:  when the object is made per call with runtime data (a Vehicle per arriving car), inject the factory itself.
 *
 * Run:  javac -Xlint:all -d out Main.java && java -cp out Main
 */
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Function;

// ---------------------------------------------------------------- Part 1

final class Before {
    /** Global, mutable, reachable from anywhere. */
    static final class ParkingLot {
        private static final ParkingLot INSTANCE = new ParkingLot();
        private final Set<String> occupied = new HashSet<>();
        private ParkingLot() {}
        static ParkingLot getInstance() { return INSTANCE; }
        boolean park(String spot) { return occupied.add(spot); }
    }

    static final class EntryGate {
        boolean admit(String spot) { return ParkingLot.getInstance().park(spot); }   // hidden dependency
    }
}

final class After {
    static final class ParkingLot {
        private final Set<String> occupied = new HashSet<>();
        boolean park(String spot) { return occupied.add(spot); }
    }

    static final class EntryGate {
        private final ParkingLot lot;
        EntryGate(ParkingLot lot) { this.lot = lot; }                // visible dependency
        boolean admit(String spot) { return lot.park(spot); }
    }
}

// ---------------------------------------------------------------- Part 2

interface ReceiptSender { void send(String to, String text); }

final class SmsSender implements ReceiptSender { public void send(String to, String text) { /* real gateway call */ } }

final class RecordingSender implements ReceiptSender {
    final List<String> sent = new ArrayList<>();
    public void send(String to, String text) { sent.add(to + ": " + text); }
}

final class ReceiptSenderFactory {
    static ReceiptSender create(String kind) {
        if (kind.equals("SMS")) return new SmsSender();
        throw new IllegalArgumentException("unknown sender " + kind);
    }
}

final class BeforeExit {
    String exit(String driver, String plate) {
        ReceiptSender sender = ReceiptSenderFactory.create("SMS");   // chosen inside; the test can only get a real SMS sender
        sender.send(driver, "receipt for " + plate);
        return plate;
    }
}

final class AfterExit {
    private final ReceiptSender sender;
    AfterExit(ReceiptSender sender) { this.sender = sender; }
    String exit(String driver, String plate) {
        sender.send(driver, "receipt for " + plate);
        return plate;
    }
}

record Vehicle(String plate) {}

/** The factory stays: a Vehicle is created per call, from runtime data. Inject the factory (a Function), not a Vehicle. */
final class SensorGate {
    private final Function<String, Vehicle> vehicleFactory;
    SensorGate(Function<String, Vehicle> vehicleFactory) { this.vehicleFactory = vehicleFactory; }
    Vehicle onSensorRead(String plate) { return vehicleFactory.apply(plate); }
}

public class Main {
    static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    public static void main(String[] args) {
        // Part 1, before: "test A" parks A1; "test B" expects a fresh lot and does not get one
        check(new Before.EntryGate().admit("A1"), "before: test A parks A1");
        boolean testBSeesFreshLot = new Before.EntryGate().admit("A1");
        System.out.println("before: test B can park A1 in a fresh lot? " + testBSeesFreshLot + " (state leaked from test A)");
        check(!testBSeesFreshLot, "before: the singleton leaked state across tests");

        // Part 1, after: each test builds its own lot
        check(new After.EntryGate(new After.ParkingLot()).admit("A1"), "after: test A");
        check(new After.EntryGate(new After.ParkingLot()).admit("A1"), "after: test B is isolated");

        // Production wiring: "one lot" is a decision made in ONE place (the composition root), not enforced by the class
        After.ParkingLot theLot = new After.ParkingLot();
        After.EntryGate north = new After.EntryGate(theLot);
        After.EntryGate south = new After.EntryGate(theLot);
        check(north.admit("B7") && !south.admit("B7"), "after: two gates share one lot by wiring, so B7 cannot be sold twice");

        // Part 2
        check(new BeforeExit().exit("+91-98", "KA01AB1234").equals("KA01AB1234"), "before: runs, but sent nothing we can inspect");
        RecordingSender recorder = new RecordingSender();
        new AfterExit(recorder).exit("+91-98", "KA01AB1234");
        check(recorder.sent.equals(List.of("+91-98: receipt for KA01AB1234")), "after: the test sees exactly what was sent");

        SensorGate gate = new SensorGate(Vehicle::new);
        check(gate.onSensorRead("X1") != gate.onSensorRead("X1"), "factory stays: a new Vehicle per reading");

        System.out.println("06_di_replaces_singleton: all checks passed");
    }
}
