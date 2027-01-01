package parking.application;

import java.time.Clock;
import parking.application.port.SpotRepository;
import parking.application.port.TicketIdGenerator;
import parking.application.port.TicketRepository;
import parking.application.port.UnitOfWork;
import parking.domain.LicensePlate;
import parking.domain.Spot;
import parking.domain.Ticket;
import parking.domain.VehicleType;

/** Use case: a vehicle enters. Orchestrates; the rules themselves live on Spot and Ticket. */
public final class ParkVehicle {
    private final SpotRepository spots;
    private final TicketRepository tickets;
    private final TicketIdGenerator ids;
    private final UnitOfWork unitOfWork;
    private final Clock clock;

    public ParkVehicle(SpotRepository spots, TicketRepository tickets, TicketIdGenerator ids,
                       UnitOfWork unitOfWork, Clock clock) {
        this.spots = spots;
        this.tickets = tickets;
        this.ids = ids;
        this.unitOfWork = unitOfWork;
        this.clock = clock;
    }

    public Ticket execute(LicensePlate plate, VehicleType type) {
        return unitOfWork.run(() -> {
            if (tickets.findOpenByPlate(plate).isPresent()) throw UseCaseException.alreadyParked(plate);
            Spot spot = spots.findFirstFreeFor(type).orElseThrow(() -> UseCaseException.lotFull(type));

            spot.occupy(plate, type);
            Ticket ticket = Ticket.issue(ids.next(), plate, type, spot.id(), clock.instant());

            spots.save(spot);
            tickets.save(ticket);
            return ticket;
        });
    }
}
