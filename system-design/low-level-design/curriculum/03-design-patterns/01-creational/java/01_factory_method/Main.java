/*
 * Factory Method (GoF): a creator class owns a FIXED algorithm that needs a product;
 * each subclass decides WHICH product, by overriding one method.
 *
 * Before:  the gate and the CSV importer each carry a copy of the same switch over the vehicle type.
 *          EV is added to one copy and forgotten in the other, and the forgotten copy silently bills an EV as a car.
 * After A: a registry-backed simple factory (NOT a GoF pattern): one place, fails loudly. Right when DATA picks the class.
 * After B: Factory Method: EntryGate.admit() is fixed; BikeGate / CarGate / EvGate decide the Vehicle.
 *          Right when WHICH SUBCLASS YOU INSTANTIATED already says what to build.
 * Pitfall: calling the factory method from the creator's constructor runs it before the subclass is initialised.
 * Fixed two ways below: pass the product factory up through super() (ProductGate), or build the sample
 * after construction (SampledGate). Java cannot fix it by reordering, as Python can: super(...) must be
 * the constructor's first statement (JLS 8.8.7.1).
 *
 * Run:  javac -Xlint:all -d out Main.java && java -cp out Main
 */
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

enum VehicleType { BIKE, CAR, TRUCK, EV }

interface Vehicle { String plate(); VehicleType type(); }

record Bike(String plate)  implements Vehicle { public VehicleType type() { return VehicleType.BIKE; } }
record Car(String plate)   implements Vehicle { public VehicleType type() { return VehicleType.CAR; } }
record Truck(String plate) implements Vehicle { public VehicleType type() { return VehicleType.TRUCK; } }
record EvCar(String plate) implements Vehicle { public VehicleType type() { return VehicleType.EV; } }

record Ticket(int id, Vehicle vehicle) {}

final class Before {
    // copy 1: the entry gate (EV was added here)
    static Vehicle fromGate(String type, String plate) {
        return switch (type) {
            case "BIKE" -> new Bike(plate);
            case "CAR" -> new Car(plate);
            case "TRUCK" -> new Truck(plate);
            case "EV" -> new EvCar(plate);
            default -> throw new IllegalArgumentException("unknown type " + type);
        };
    }

    // copy 2: the CSV importer, written a year earlier; "default to car" hides the omission
    static Vehicle fromCsv(String type, String plate) {
        return switch (type) {
            case "BIKE" -> new Bike(plate);
            case "TRUCK" -> new Truck(plate);
            default -> new Car(plate);
        };
    }
}

/** After A: one registry; adding a type is one register() call at wiring time; a missing one fails loudly. */
final class VehicleFactory {
    private final Map<VehicleType, Function<String, Vehicle>> creators = new EnumMap<>(VehicleType.class);

    VehicleFactory register(VehicleType type, Function<String, Vehicle> creator) {
        creators.put(type, creator);
        return this;
    }

    Vehicle create(VehicleType type, String plate) {
        Function<String, Vehicle> creator = creators.get(type);
        if (creator == null) throw new IllegalArgumentException("no creator registered for " + type);
        return creator.apply(plate);
    }
}

/** After B: the Creator. admit() is the invariant algorithm; createVehicle() is the factory method. */
abstract class EntryGate {
    private int nextTicketId = 1;
    private final List<String> audit = new ArrayList<>();

    final Ticket admit(String plate) {
        if (plate == null || plate.isBlank()) throw new IllegalArgumentException("plate required");
        Vehicle vehicle = createVehicle(plate);                 // <- the factory method
        audit.add(getClass().getSimpleName() + " admitted " + vehicle.type() + " " + plate);
        return new Ticket(nextTicketId++, vehicle);
    }

    protected abstract Vehicle createVehicle(String plate);     // subclasses decide the product

    List<String> audit() { return List.copyOf(audit); }
}

final class BikeGate extends EntryGate { protected Vehicle createVehicle(String plate) { return new Bike(plate); } }
final class CarGate extends EntryGate  { protected Vehicle createVehicle(String plate) { return new Car(plate); } }
/** Added later: one new class. EntryGate, BikeGate and CarGate are not edited. */
final class EvGate extends EntryGate   { protected Vehicle createVehicle(String plate) { return new EvCar(plate); } }

/** Pitfall: the constructor calls the factory method before the subclass constructor has run. */
abstract class EagerGate {
    final Vehicle sample;
    EagerGate() { sample = createVehicle("SAMPLE"); }
    protected abstract Vehicle createVehicle(String plate);
}

final class PrefixedGate extends EagerGate {
    private final String prefix;                                // assigned AFTER super() returns
    PrefixedGate(String prefix) { this.prefix = prefix; }
    protected Vehicle createVehicle(String plate) { return new Car(prefix + plate); }
}

/*
 * FIX 1: pass the product FACTORY up. Whatever the product needs arrives as a super() argument,
 * because the base constructor runs first -- so the base calls a function it was handed and never
 * calls a subclass method. Eager, final, and no null window. The creator no longer needs to be
 * abstract: ProductGate is a whole concrete creator, and a subclass that still wants a hierarchy
 * carries no field and no override at all.
 *
 * javac enforces the discipline: `this` may not be referenced in a super() argument (JLS 8.8.7.1),
 * so the lambdas below can only close over the constructor PARAMETER. Python has no such rule --
 * the same line there is legal and dies at runtime.
 */
class ProductGate {
    final Vehicle sample;
    ProductGate(Function<String, Vehicle> product) { sample = product.apply("SAMPLE"); }
}

final class ProductPrefixedGate extends ProductGate {
    ProductPrefixedGate(String prefix) { super(p -> new Car(prefix + p)); }   // the prefix lives in the lambda
}

/*
 * FIX 2: build nothing in the constructor. This is EagerGate with the constructor deleted -- the
 * sample is built on first use, so it can only be built on a fully initialised object.
 *
 * Costs: `sample` cannot be final (so it loses safe publication -- make the field volatile if gates
 * are shared across threads), and the failure moves from construction time to first use.
 */
abstract class SampledGate {
    private Vehicle sample;
    final Vehicle sample() {
        if (sample == null) sample = createVehicle("SAMPLE");
        return sample;
    }
    protected abstract Vehicle createVehicle(String plate);
}

final class LazyPrefixedGate extends SampledGate {
    private final String prefix;
    LazyPrefixedGate(String prefix) { super(); this.prefix = prefix; }   // super() first, and empty
    protected Vehicle createVehicle(String plate) { return new Car(prefix + plate); }
}

public class Main {
    static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    public static void main(String[] args) {
        // Before: the two copies drift
        VehicleType fromGate = Before.fromGate("EV", "KA01EV0001").type();
        VehicleType fromCsv = Before.fromCsv("EV", "KA01EV0001").type();
        System.out.println("before: gate says " + fromGate + ", CSV importer says " + fromCsv);
        check(fromGate == VehicleType.EV && fromCsv == VehicleType.CAR, "before: the copies should drift");

        // After A: one registry, data-driven, fails loudly
        VehicleFactory factory = new VehicleFactory()
                .register(VehicleType.BIKE, Bike::new)
                .register(VehicleType.CAR, Car::new);
        check(factory.create(VehicleType.CAR, "A").type() == VehicleType.CAR, "A: car");
        try {
            factory.create(VehicleType.EV, "B");
            throw new AssertionError("A: an unregistered type must not be created");
        } catch (IllegalArgumentException expected) {
            System.out.println("after A: " + expected.getMessage());
        }
        factory.register(VehicleType.EV, EvCar::new);                // the whole change for EV
        check(factory.create(VehicleType.EV, "B").type() == VehicleType.EV, "A: ev after register");

        // After B: Factory Method
        EntryGate carGate = new CarGate();
        EntryGate evGate = new EvGate();
        check(carGate.admit("KA01AB1234").vehicle().type() == VehicleType.CAR, "B: car gate builds a car");
        check(evGate.admit("KA01EV0001").vehicle().type() == VehicleType.EV, "B: ev gate builds an ev");
        check(evGate.admit("KA01EV0002").id() == 2, "B: the shared algorithm numbers tickets");
        check(evGate.audit().size() == 2, "B: the shared algorithm audits every admission");
        try {
            carGate.admit(" ");
            throw new AssertionError("B: validation lives in the creator, once, for every gate");
        } catch (IllegalArgumentException expected) {
            System.out.println("after B: " + expected.getMessage());
        }

        // Pitfall
        String sampleName = new PrefixedGate("KA-").sample.plate();
        System.out.println("pitfall: factory method called from the constructor produced plate '" + sampleName + "'");
        check(sampleName.equals("nullSAMPLE"), "pitfall: prefix was still null");

        // Fix 1: the product factory travels up through super(), so nothing is read too early
        String fix1 = new ProductPrefixedGate("KA-").sample.plate();
        System.out.println("fix 1: product factory passed to super() -> plate '" + fix1 + "'");
        check(fix1.equals("KA-SAMPLE"), "fix 1: the base built the sample with the prefix in place");
        check(new ProductGate(p -> new Car("KA-" + p)).sample.plate().equals("KA-SAMPLE"),
                "fix 1: one concrete class and one lambda, no subclass");

        // Fix 2: nothing is built during construction; the first read happens on a finished object
        SampledGate lazyGate = new LazyPrefixedGate("KA-");
        System.out.println("fix 2: sample built on first use -> plate '" + lazyGate.sample().plate() + "'");
        check(lazyGate.sample().plate().equals("KA-SAMPLE"), "fix 2: the sample was built after construction");
        check(lazyGate.sample() == lazyGate.sample(), "fix 2: the sample is built once, then cached");

        System.out.println("01_factory_method: all checks passed");
    }
}
