package parking.api;

import java.util.Optional;
import parking.application.ParkVehicle;
import parking.application.UseCaseException;
import parking.domain.DomainException;
import parking.domain.LicensePlate;
import parking.domain.Ticket;
import parking.domain.VehicleType;

/**
 * A second driving adapter over the same use case: a gate sends "ENTER|plate|type" on a queue.
 * The adapter, not the use case, decides what ack / dead-letter means for a message.
 */
public final class QueueConsumer {
    private final ParkVehicle parkVehicle;

    public QueueConsumer(ParkVehicle parkVehicle) { this.parkVehicle = parkVehicle; }

    public String handle(String message) {
        String[] parts = message == null ? new String[0] : message.split("\\|", -1);
        if (parts.length != 3 || !parts[0].equals("ENTER")) return "DEAD_LETTER malformed message";
        Optional<VehicleType> type = Mapping.vehicleType(parts[2]);
        if (type.isEmpty()) return "DEAD_LETTER unknown vehicle type";
        try {
            Ticket ticket = parkVehicle.execute(new LicensePlate(parts[1]), type.get());
            return "ACK " + ticket.id().value();
        } catch (UseCaseException e) {
            // at-least-once delivery: a redelivered ENTER for a plate that already has a ticket is acknowledged, not retried
            return e.reason() == UseCaseException.Reason.ALREADY_PARKED ? "ACK duplicate" : "DEAD_LETTER " + e.getMessage();
        } catch (DomainException e) {
            return "DEAD_LETTER " + e.getMessage();
        }
    }
}
