package parking.domain;

import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;

/**
 * Entity (identity: id). It refers to its spot by id, not by object: a ticket and a spot
 * have separate lifetimes (OOP lifetime test), so they are saved separately.
 */
public final class Ticket {
    private final TicketId id;
    private final LicensePlate plate;
    private final VehicleType vehicleType;
    private final SpotId spotId;
    private final Instant enteredAt;
    private Instant exitedAt;               // null while open
    private Money fee;                      // null while open

    private Ticket(TicketId id, LicensePlate plate, VehicleType vehicleType, SpotId spotId,
                   Instant enteredAt, Instant exitedAt, Money fee) {
        this.id = Objects.requireNonNull(id);
        this.plate = Objects.requireNonNull(plate);
        this.vehicleType = Objects.requireNonNull(vehicleType);
        this.spotId = Objects.requireNonNull(spotId);
        this.enteredAt = Objects.requireNonNull(enteredAt);
        this.exitedAt = exitedAt;
        this.fee = fee;
    }

    public static Ticket issue(TicketId id, LicensePlate plate, VehicleType type, SpotId spotId, Instant now) {
        return new Ticket(id, plate, type, spotId, now, null, null);
    }

    /** Rebuilds a stored ticket without running business rules. Repositories call this. */
    public static Ticket restore(TicketId id, LicensePlate plate, VehicleType type, SpotId spotId,
                                 Instant enteredAt, Instant exitedAtOrNull, Money feeOrNull) {
        return new Ticket(id, plate, type, spotId, enteredAt, exitedAtOrNull, feeOrNull);
    }

    /** The "cannot exit twice" and "cannot exit before entering" rules live here, once. */
    public Money close(Instant exitTime, Tariff tariff) {
        if (exitedAt != null) throw DomainException.ruleViolation("ticket " + id.value() + " is already closed");
        if (exitTime.isBefore(enteredAt)) throw DomainException.ruleViolation("exit time is before entry time");
        this.fee = tariff.feeFor(vehicleType, Duration.between(enteredAt, exitTime));
        this.exitedAt = exitTime;
        return fee;
    }

    public TicketId id() { return id; }
    public LicensePlate plate() { return plate; }
    public VehicleType vehicleType() { return vehicleType; }
    public SpotId spotId() { return spotId; }
    public Instant enteredAt() { return enteredAt; }
    public Optional<Instant> exitedAt() { return Optional.ofNullable(exitedAt); }
    public Optional<Money> fee() { return Optional.ofNullable(fee); }
    public boolean isOpen() { return exitedAt == null; }

    @Override public boolean equals(Object other) { return other instanceof Ticket t && t.id.equals(id); }
    @Override public int hashCode() { return id.hashCode(); }
    @Override public String toString() { return "Ticket[" + id.value() + ", " + plate.value() + ", " + (isOpen() ? "open" : "closed") + "]"; }
}
