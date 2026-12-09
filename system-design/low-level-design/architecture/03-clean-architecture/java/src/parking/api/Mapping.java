package parking.api;

import java.util.Locale;
import java.util.Optional;
import parking.domain.Ticket;
import parking.domain.VehicleType;

/** DTO <-> domain, as plain functions: input in, output out, no state. Entities never learn about DTOs. */
public final class Mapping {
    private Mapping() {}

    public static Optional<VehicleType> vehicleType(String raw) {
        try {
            return Optional.of(VehicleType.valueOf(raw.strip().toUpperCase(Locale.ROOT)));
        } catch (IllegalArgumentException unknown) {
            return Optional.empty();
        }
    }

    public static Dtos.ParkResponse parkResponse(Ticket ticket) {
        return new Dtos.ParkResponse(ticket.id().value(), ticket.spotId().value(), ticket.plate().value(),
                ticket.vehicleType().name(), ticket.enteredAt().toString());
    }

    /** The ticket must be closed: fee and exit time are then present. */
    public static Dtos.ExitResponse exitResponse(Ticket ticket) {
        return new Dtos.ExitResponse(ticket.id().value(), ticket.plate().value(), ticket.spotId().value(),
                ticket.enteredAt().toString(), ticket.exitedAt().orElseThrow().toString(), ticket.fee().orElseThrow().cents());
    }
}
