/*
 * Problem: ../../../problems/05_parking_spot_lifecycle.md   (main idea: POLYMORPHISM OVER STATE + COMPOSITION)
 *
 * WRONG FIRST DESIGN (two of them)
 *   A) enum State + `if (state == RESERVED) ... else if ...` inside reserve(), park(),
 *      leave(), cancel(), ... Five states x six operations = a 30-cell table
 *      smeared across six methods.
 *   B) `class ReservedSpot extends ParkingSpot`, `class OccupiedSpot extends ParkingSpot`.
 *      An object cannot change its class at runtime, so "becoming occupied" would
 *      mean replacing the spot object and fixing every reference to it.
 *
 * WHY IT HURTS
 *   The behaviour changes over time while the object (and its identity) stays the
 *   same. Neither an if-chain nor subclassing models "same object, different
 *   behaviour now".
 *
 * THE FIX
 *   The spot HOLDS a state object (composition) and forwards every operation to it
 *   (polymorphism). Each state class is one column of the table. A transition is
 *   "swap the held object", done through one method that also keeps the audit log.
 *   Unlisted operations inherit a default that throws, so a state only writes the
 *   operations it actually allows.
 *
 * FOLLOW-UP
 *   Charging (new state) + audit log (one place: to()). Existing states are not
 *   re-read. The one honest edit: Occupied gains startCharging(), because that is
 *   the only way into the new state.
 *
 * Run:  javac Main.java && java Main
 */
import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

interface Clock {
    double now();
}

class FakeClock implements Clock {
    private double t;

    public double now() { return t; }
    void advance(double seconds) { t += seconds; }
}

record Vehicle(String plate, String driver) { }

class IllegalTransition extends RuntimeException {
    IllegalTransition(String op, String state, String detail) {
        super(op + " not allowed in " + state + (detail.isEmpty() ? "" : " (" + detail + ")"));
    }

    IllegalTransition(String op, String state) { this(op, state, ""); }
}

/** Default for every operation is "not allowed". States override what they allow. */
abstract class SpotState {
    abstract String name();

    void reserve(ParkingSpot spot, String driver) { throw new IllegalTransition("reserve", name()); }
    void park(ParkingSpot spot, Vehicle vehicle) { throw new IllegalTransition("park", name()); }
    double leave(ParkingSpot spot) { throw new IllegalTransition("leave", name()); }
    void cancel(ParkingSpot spot) { throw new IllegalTransition("cancel", name()); }
    void markOutOfService(ParkingSpot spot) { throw new IllegalTransition("markOutOfService", name()); }
    void restore(ParkingSpot spot) { throw new IllegalTransition("restore", name()); }
    void startCharging(ParkingSpot spot) { throw new IllegalTransition("startCharging", name()); }  // follow-up
    void stopCharging(ParkingSpot spot) { throw new IllegalTransition("stopCharging", name()); }    // follow-up

    /** Time-driven transitions (only Reserved has one). */
    void onTick(ParkingSpot spot) { }
}

class Available extends SpotState {
    String name() { return "Available"; }

    @Override void reserve(ParkingSpot spot, String driver) { spot.to(new Reserved(driver, spot.clock.now())); }
    @Override void park(ParkingSpot spot, Vehicle vehicle) { spot.to(new Occupied(vehicle, spot.clock.now())); }
    @Override void markOutOfService(ParkingSpot spot) { spot.to(new OutOfService()); }
}

class Reserved extends SpotState {
    static final double HOLD_SECONDS = 5 * 60;
    private final String holder;
    private final double since;

    Reserved(String holder, double since) { this.holder = holder; this.since = since; }

    String name() { return "Reserved"; }

    @Override void park(ParkingSpot spot, Vehicle vehicle) {
        if (!vehicle.driver().equals(holder)) throw new IllegalTransition("park", name(), "held for " + holder);
        spot.to(new Occupied(vehicle, spot.clock.now()));
    }

    @Override void cancel(ParkingSpot spot) { spot.to(new Available()); }

    @Override void onTick(ParkingSpot spot) {
        if (spot.clock.now() - since >= HOLD_SECONDS) spot.to(new Available());
    }
}

class Occupied extends SpotState {
    private final Vehicle vehicle;
    private final double since;

    Occupied(Vehicle vehicle, double since) { this.vehicle = vehicle; this.since = since; }

    String name() { return "Occupied"; }

    @Override double leave(ParkingSpot spot) {
        double minutes = (spot.clock.now() - since) / 60;
        spot.to(new Available());
        return minutes;
    }

    @Override void startCharging(ParkingSpot spot) { spot.to(new Charging(vehicle, since)); }  // follow-up: the one edit
}

class OutOfService extends SpotState {
    String name() { return "OutOfService"; }

    @Override void restore(ParkingSpot spot) { spot.to(new Available()); }
}

class Charging extends SpotState {                       // follow-up: new state, new class
    private final Vehicle vehicle;
    private final double since;

    Charging(Vehicle vehicle, double since) { this.vehicle = vehicle; this.since = since; }

    String name() { return "Charging"; }

    @Override void stopCharging(ParkingSpot spot) { spot.to(new Occupied(vehicle, since)); }
}

class ParkingSpot {
    final Clock clock;
    private SpotState state = new Available();
    final List<String> audit = new ArrayList<>();        // follow-up: "from->to"

    ParkingSpot(Clock clock) { this.clock = clock; }

    void to(SpotState next) {
        audit.add(state.name() + "->" + next.name());
        state = next;
    }

    String stateName() { state.onTick(this); return state.name(); }

    void reserve(String driver) { state.onTick(this); state.reserve(this, driver); }
    void park(Vehicle vehicle) { state.onTick(this); state.park(this, vehicle); }
    double leave() { state.onTick(this); return state.leave(this); }
    void cancel() { state.onTick(this); state.cancel(this); }
    void markOutOfService() { state.onTick(this); state.markOutOfService(this); }
    void restore() { state.onTick(this); state.restore(this); }
    void startCharging() { state.onTick(this); state.startCharging(this); }
    void stopCharging() { state.onTick(this); state.stopCharging(this); }
}

public class Main {
    static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    static String errorOf(Runnable action) {
        try {
            action.run();
        } catch (IllegalTransition e) {
            return e.getMessage();
        }
        throw new AssertionError("expected IllegalTransition");
    }

    public static void main(String[] args) {
        FakeClock clock = new FakeClock();
        ParkingSpot spot = new ParkingSpot(clock);
        Vehicle aliceCar = new Vehicle("KA-01", "alice"), bobCar = new Vehicle("KA-02", "bob");

        check(spot.stateName().equals("Available"), "starts Available");
        spot.reserve("alice");
        check(spot.stateName().equals("Reserved"), "reserved");
        check(errorOf(() -> spot.park(bobCar)).equals("park not allowed in Reserved (held for alice)"), "wrong driver");
        check(errorOf(spot::markOutOfService).contains("markOutOfService"), "held spot cannot go out of service");
        spot.park(aliceCar);
        check(spot.stateName().equals("Occupied"), "occupied");
        clock.advance(600);
        check(spot.leave() == 10.0, "ten minutes parked");
        check(spot.stateName().equals("Available"), "available again");

        // reservation expires on its own
        spot.reserve("carol");
        clock.advance(Reserved.HOLD_SECONDS);
        check(spot.stateName().equals("Available"), "reservation expired");

        // a few illegal operations from the table
        check(errorOf(spot::leave).equals("leave not allowed in Available"), "leave when free");
        check(errorOf(spot::restore).equals("restore not allowed in Available"), "restore when free");
        spot.markOutOfService();
        check(errorOf(() -> spot.reserve("dave")).equals("reserve not allowed in OutOfService"), "reserve when broken");
        spot.restore();

        // follow-up: charging, and the audit log recorded every transition
        spot.park(bobCar);
        spot.startCharging();
        check(errorOf(spot::leave).equals("leave not allowed in Charging"), "must stop charging first");
        spot.stopCharging();
        spot.leave();
        List<String> last4 = spot.audit.subList(spot.audit.size() - 4, spot.audit.size());
        check(last4.equals(List.of("Available->Occupied", "Occupied->Charging", "Charging->Occupied", "Occupied->Available")), "audit log");

        System.out.println("05_parking_spot_lifecycle: all checks passed");
    }
}
