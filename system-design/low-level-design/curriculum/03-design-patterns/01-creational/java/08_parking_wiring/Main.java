/*
 * Worked example: the parking lot, with the five creational patterns put where they earn their place.
 *
 *   Builder           LotConfig        many parameters, rules across fields, validated once
 *   Prototype         Floor            the layout is expensive to load, so load once and copy per floor
 *   Abstract Factory  RegionFactory    plate rules, tariff and receipt must belong to the same region
 *   Simple factory    VehicleFactory   the vehicle type arrives as DATA (a sensor code), so no subclass can decide it
 *   Singleton         DECLINED         "one lot" is a decision made in assemble(), the composition root
 *
 * Run:  javac -Xlint:all -d out Main.java && java -cp out Main
 */
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;

enum VehicleType { BIKE, CAR, EV }

record Vehicle(String plate, VehicleType type) {}

/** Simple factory: data (a sensor code) picks the type. Unknown codes fail loudly. */
final class VehicleFactory {
    private static final Map<String, VehicleType> CODES = Map.of("B", VehicleType.BIKE, "C", VehicleType.CAR, "E", VehicleType.EV);

    static Vehicle fromSensor(String code, String plate) {
        VehicleType type = CODES.get(code);
        if (type == null) throw new IllegalArgumentException("unknown sensor code " + code);
        return new Vehicle(plate, type);
    }
}

// ---------------------------------------------------------------- Abstract Factory

interface PlateValidator { boolean isValid(String plate); }
interface Tariff { long feeMinor(int hours); }
interface ReceiptFormatter { String format(String plate, long feeMinor); }

interface RegionFactory {
    PlateValidator plateValidator();
    Tariff tariff();
    ReceiptFormatter receipt();

    static RegionFactory forRegion(String code) {
        if (!code.equals("IN")) throw new IllegalArgumentException("unknown region " + code);
        Pattern plate = Pattern.compile("[A-Z]{2}\\d{2}[A-Z]{1,2}\\d{4}");
        return new RegionFactory() {
            public PlateValidator plateValidator() { return p -> plate.matcher(p).matches(); }
            public Tariff tariff() { return hours -> 2000L * hours; }
            public ReceiptFormatter receipt() {
                return (p, fee) -> String.format("%s: Rs %d.%02d incl. GST @18%%", p, fee / 100, fee % 100);
            }
        };
    }
}

// ---------------------------------------------------------------- Builder

final class LotConfig {
    final String name, region;
    final int floors, spotsPerFloor, evSpotsPerFloor;

    private LotConfig(Builder b) { name = b.name; region = b.region; floors = b.floors; spotsPerFloor = b.spotsPerFloor; evSpotsPerFloor = b.evSpotsPerFloor; }

    static Builder builder(String name, String region, int floors, int spotsPerFloor) { return new Builder(name, region, floors, spotsPerFloor); }

    static final class Builder {
        private final String name, region;
        private final int floors, spotsPerFloor;
        private int evSpotsPerFloor = 0;

        private Builder(String name, String region, int floors, int spotsPerFloor) {
            this.name = name; this.region = region; this.floors = floors; this.spotsPerFloor = spotsPerFloor;
        }

        Builder evSpotsPerFloor(int n) { this.evSpotsPerFloor = n; return this; }

        LotConfig build() {
            if (floors < 1 || spotsPerFloor < 1) throw new IllegalStateException("need at least one floor and one spot");
            if (evSpotsPerFloor > spotsPerFloor) throw new IllegalStateException("evSpotsPerFloor exceeds spotsPerFloor");
            return new LotConfig(this);
        }
    }
}

// ---------------------------------------------------------------- Prototype

final class Spot {
    final boolean ev;
    Vehicle parked;
    Spot(boolean ev) { this.ev = ev; }
    Spot(Spot prototype) { this.ev = prototype.ev; }                // a copy starts empty
}

final class Floor {
    private final String name;
    private final List<Spot> spots = new ArrayList<>();

    Floor(String name, List<Spot> spots) { this.name = name; this.spots.addAll(spots); }
    Floor(Floor prototype, String newName) { this.name = newName; for (Spot s : prototype.spots) spots.add(new Spot(s)); }

    String name() { return name; }
    int spotCount() { return spots.size(); }
    long occupied() { return spots.stream().filter(s -> s.parked != null).count(); }

    Optional<Spot> firstFree(boolean needsEv) {
        return spots.stream().filter(s -> s.parked == null && (!needsEv || s.ev)).findFirst();
    }
}

/** Stand-in for the expensive layout load. */
final class LayoutLoader {
    static int loads = 0;

    static Floor load(LotConfig cfg) {
        loads++;
        List<Spot> spots = new ArrayList<>();
        for (int i = 0; i < cfg.spotsPerFloor; i++) spots.add(new Spot(i < cfg.evSpotsPerFloor));
        return new Floor("template", spots);
    }
}

// ---------------------------------------------------------------- the lot itself: a plain class

record Ticket(int id, Spot spot, Vehicle vehicle) {}

final class ParkingLot {
    private final List<Floor> floors;
    private final PlateValidator plates;
    private final Tariff tariff;
    private final ReceiptFormatter receipt;
    private int nextTicketId = 1;

    ParkingLot(List<Floor> floors, RegionFactory region) {          // everything it needs comes in; it creates nothing
        this.floors = floors;
        this.plates = region.plateValidator();
        this.tariff = region.tariff();
        this.receipt = region.receipt();
    }

    List<Floor> floors() { return floors; }

    Optional<Ticket> park(Vehicle v) {
        if (!plates.isValid(v.plate())) throw new IllegalArgumentException("invalid plate " + v.plate());
        for (Floor f : floors) {
            Optional<Spot> free = f.firstFree(v.type() == VehicleType.EV);
            if (free.isPresent()) {
                free.get().parked = v;
                return Optional.of(new Ticket(nextTicketId++, free.get(), v));
            }
        }
        return Optional.empty();
    }

    String exit(Ticket t, int hours) {
        t.spot().parked = null;
        return receipt.format(t.vehicle().plate(), tariff.feeMinor(hours));
    }
}

public class Main {
    static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    /** The composition root: the one place that decides what exists and how it is connected. */
    static ParkingLot assemble(LotConfig cfg) {
        Floor template = LayoutLoader.load(cfg);                    // expensive: once
        List<Floor> floors = new ArrayList<>();
        for (int i = 1; i <= cfg.floors; i++) floors.add(new Floor(template, "F" + i));
        return new ParkingLot(floors, RegionFactory.forRegion(cfg.region));
    }

    public static void main(String[] args) {
        LotConfig cfg = LotConfig.builder("Mall", "IN", 3, 4).evSpotsPerFloor(1).build();
        ParkingLot lot = assemble(cfg);

        check(LayoutLoader.loads == 1 && lot.floors().size() == 3 && lot.floors().get(2).spotCount() == 4, "built from config, one load");

        // 3 floors x 1 EV spot: the first three EVs fill one EV spot per floor; a fourth has nowhere to go
        Ticket e1 = lot.park(VehicleFactory.fromSensor("E", "KA01EV0001")).orElseThrow();
        Ticket e2 = lot.park(VehicleFactory.fromSensor("E", "KA01EV0002")).orElseThrow();
        Ticket e3 = lot.park(VehicleFactory.fromSensor("E", "KA01EV0003")).orElseThrow();
        check(lot.park(VehicleFactory.fromSensor("E", "KA01EV0004")).isEmpty(), "a fourth EV finds no EV spot");
        check(lot.floors().get(0).occupied() == 1 && lot.floors().get(1).occupied() == 1, "copied floors are independent");
        check(e1.id() == 1 && e3.id() == 3 && e2.spot() != e1.spot(), "tickets and spots");

        // a car still fits in an ordinary spot, then leaves; the region's tariff and receipt format apply
        Ticket car = lot.park(VehicleFactory.fromSensor("C", "KA01AB1234")).orElseThrow();
        String receipt = lot.exit(car, 2);
        System.out.println(receipt);
        check(receipt.equals("KA01AB1234: Rs 40.00 incl. GST @18%"), "region receipt");

        // failures are loud
        try { lot.park(new Vehicle("bad plate", VehicleType.CAR)); throw new AssertionError("invalid plate must be rejected"); }
        catch (IllegalArgumentException expected) { System.out.println(expected.getMessage()); }
        try { VehicleFactory.fromSensor("Z", "X"); throw new AssertionError("unknown code must be rejected"); }
        catch (IllegalArgumentException expected) { System.out.println(expected.getMessage()); }
        try { LotConfig.builder("Mall", "IN", 3, 4).evSpotsPerFloor(9).build(); throw new AssertionError("impossible config must not build"); }
        catch (IllegalStateException expected) { System.out.println(expected.getMessage()); }

        // no Singleton: assembling twice gives two independent lots, which is what a test needs
        ParkingLot another = assemble(cfg);
        check(another != lot && another.floors().get(0).occupied() == 0, "assemble() twice -> independent lots");

        System.out.println("08_parking_wiring: all checks passed");
    }
}
