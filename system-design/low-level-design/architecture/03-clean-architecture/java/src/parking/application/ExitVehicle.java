package parking.application;

import java.time.Clock;
import parking.application.port.SpotRepository;
import parking.application.port.TicketRepository;
import parking.application.port.UnitOfWork;
import parking.domain.Spot;
import parking.domain.Tariff;
import parking.domain.Ticket;
import parking.domain.TicketId;

/** Use case: a vehicle leaves and pays. The fee rule is Tariff's; the double-exit rule is Ticket's. */
public final class ExitVehicle {
    private final SpotRepository spots;
    private final TicketRepository tickets;
    private final UnitOfWork unitOfWork;
    private final Clock clock;
    private final Tariff tariff;

    public ExitVehicle(SpotRepository spots, TicketRepository tickets, UnitOfWork unitOfWork, Clock clock, Tariff tariff) {
        this.spots = spots;
        this.tickets = tickets;
        this.unitOfWork = unitOfWork;
        this.clock = clock;
        this.tariff = tariff;
    }

    public Ticket execute(TicketId ticketId) {
        return unitOfWork.run(() -> {
            Ticket ticket = tickets.findById(ticketId).orElseThrow(() -> UseCaseException.ticketNotFound(ticketId));
            Spot spot = spots.findById(ticket.spotId())
                    .orElseThrow(() -> new IllegalStateException("ticket " + ticketId.value() + " points at a missing spot"));

            ticket.close(clock.instant(), tariff);
            spot.vacate();

            tickets.save(ticket);
            spots.save(spot);
            return ticket;
        });
    }
}
