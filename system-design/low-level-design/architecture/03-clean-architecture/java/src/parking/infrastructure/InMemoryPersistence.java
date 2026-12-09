package parking.infrastructure;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.function.Supplier;
import parking.application.port.SpotRepository;
import parking.application.port.TicketRepository;
import parking.application.port.UnitOfWork;
import parking.domain.LicensePlate;
import parking.domain.Spot;
import parking.domain.SpotId;
import parking.domain.Ticket;
import parking.domain.TicketId;
import parking.domain.VehicleType;

/**
 * Adapter 1: maps in memory. Stored entities are never handed out: every read and every
 * write copies. Without that, a caller could change stored state by mutating what it
 * loaded, which a real database would never allow.
 */
public final class InMemoryPersistence {
    private Map<SpotId, Spot> spots = new LinkedHashMap<>();
    private Map<TicketId, Ticket> tickets = new LinkedHashMap<>();

    public SpotRepository spots() { return new Spots(); }

    public TicketRepository tickets() { return new Tickets(); }

    public UnitOfWork unitOfWork() { return new Snapshots(); }

    private final class Spots implements SpotRepository {
        @Override public Optional<Spot> findFirstFreeFor(VehicleType type) {
            return spots.values().stream().filter(s -> s.type() == type && s.isFree()).findFirst().map(InMemoryPersistence::copy);
        }
        @Override public Optional<Spot> findById(SpotId id) { return Optional.ofNullable(spots.get(id)).map(InMemoryPersistence::copy); }
        @Override public void save(Spot spot) { spots.put(spot.id(), copy(spot)); }
        @Override public int count() { return spots.size(); }
    }

    private final class Tickets implements TicketRepository {
        @Override public Optional<Ticket> findById(TicketId id) { return Optional.ofNullable(tickets.get(id)).map(InMemoryPersistence::copy); }
        @Override public Optional<Ticket> findOpenByPlate(LicensePlate plate) {
            return tickets.values().stream().filter(t -> t.isOpen() && t.plate().equals(plate)).findFirst().map(InMemoryPersistence::copy);
        }
        @Override public void save(Ticket ticket) { tickets.put(ticket.id(), copy(ticket)); }
    }

    /** Rollback by snapshot: stored entities are never mutated, so a shallow copy of each map is enough. */
    private final class Snapshots implements UnitOfWork {
        @Override public <T> T run(Supplier<T> work) {
            Map<SpotId, Spot> spotsBefore = new LinkedHashMap<>(spots);
            Map<TicketId, Ticket> ticketsBefore = new LinkedHashMap<>(tickets);
            try {
                return work.get();
            } catch (RuntimeException failure) {
                spots = spotsBefore;
                tickets = ticketsBefore;
                throw failure;
            }
        }
    }

    private static Spot copy(Spot s) {
        return Spot.restore(s.id(), s.type(), s.occupant().orElse(null));
    }

    private static Ticket copy(Ticket t) {
        return Ticket.restore(t.id(), t.plate(), t.vehicleType(), t.spotId(), t.enteredAt(),
                t.exitedAt().orElse(null), t.fee().orElse(null));
    }
}
