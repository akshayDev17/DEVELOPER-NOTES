package parking.application;

import parking.domain.LicensePlate;
import parking.domain.TicketId;
import parking.domain.VehicleType;

/** An expected outcome of a use case that is not a broken domain rule. */
public final class UseCaseException extends RuntimeException {
    private static final long serialVersionUID = 1L;

    public enum Reason { LOT_FULL, ALREADY_PARKED, TICKET_NOT_FOUND }

    private final Reason reason;

    private UseCaseException(Reason reason, String message) {
        super(message);
        this.reason = reason;
    }

    static UseCaseException lotFull(VehicleType type) {
        return new UseCaseException(Reason.LOT_FULL, "no free spot for " + type);
    }

    static UseCaseException alreadyParked(LicensePlate plate) {
        return new UseCaseException(Reason.ALREADY_PARKED, plate.value() + " already has an open ticket");
    }

    static UseCaseException ticketNotFound(TicketId id) {
        return new UseCaseException(Reason.TICKET_NOT_FOUND, "no ticket " + id.value());
    }

    public Reason reason() { return reason; }
}
