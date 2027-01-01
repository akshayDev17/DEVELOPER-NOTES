package parking.application.port;

import java.util.Optional;
import parking.domain.LicensePlate;
import parking.domain.Ticket;
import parking.domain.TicketId;

public interface TicketRepository {
    Optional<Ticket> findById(TicketId id);

    Optional<Ticket> findOpenByPlate(LicensePlate plate);

    void save(Ticket ticket);
}
