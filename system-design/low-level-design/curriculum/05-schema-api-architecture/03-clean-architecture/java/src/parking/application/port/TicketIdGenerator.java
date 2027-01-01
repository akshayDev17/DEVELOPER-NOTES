package parking.application.port;

import parking.domain.TicketId;

@FunctionalInterface
public interface TicketIdGenerator {
    TicketId next();
}
