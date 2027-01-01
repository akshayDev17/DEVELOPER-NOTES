package parking.domain;

import java.util.Objects;
import java.util.Optional;

/** Entity (identity: id). It guards its own occupancy; nobody sets a flag from outside. */
public final class Spot {
    private final SpotId id;
    private final VehicleType type;
    private LicensePlate occupant;          // null when free

    private Spot(SpotId id, VehicleType type, LicensePlate occupant) {
        this.id = Objects.requireNonNull(id);
        this.type = Objects.requireNonNull(type);
        this.occupant = occupant;
    }

    public static Spot free(SpotId id, VehicleType type) { return new Spot(id, type, null); }

    /** Rebuilds a stored spot without running business rules. Repositories call this. */
    public static Spot restore(SpotId id, VehicleType type, LicensePlate occupantOrNull) {
        return new Spot(id, type, occupantOrNull);
    }

    public void occupy(LicensePlate plate, VehicleType vehicle) {
        Objects.requireNonNull(plate);
        if (occupant != null) throw DomainException.ruleViolation("spot " + id.value() + " is already occupied");
        if (vehicle != type) throw DomainException.ruleViolation(vehicle + " does not fit spot " + id.value() + " (" + type + ")");
        occupant = plate;
    }

    public void vacate() {
        if (occupant == null) throw DomainException.ruleViolation("spot " + id.value() + " is already free");
        occupant = null;
    }

    public SpotId id() { return id; }
    public VehicleType type() { return type; }
    public Optional<LicensePlate> occupant() { return Optional.ofNullable(occupant); }
    public boolean isFree() { return occupant == null; }

    @Override public boolean equals(Object other) { return other instanceof Spot s && s.id.equals(id); }
    @Override public int hashCode() { return id.hashCode(); }
    @Override public String toString() { return "Spot[" + id.value() + ", " + type + ", " + (occupant == null ? "free" : occupant.value()) + "]"; }
}
