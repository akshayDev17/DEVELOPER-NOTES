package parking.bootstrap;

import java.nio.file.Path;
import java.time.Clock;
import java.util.Map;
import java.util.function.Consumer;
import parking.api.ParkingController;
import parking.api.QueueConsumer;
import parking.application.ExitVehicle;
import parking.application.ParkVehicle;
import parking.application.port.SpotRepository;
import parking.application.port.TicketIdGenerator;
import parking.application.port.TicketRepository;
import parking.application.port.UnitOfWork;
import parking.domain.Money;
import parking.domain.Spot;
import parking.domain.SpotId;
import parking.domain.Tariff;
import parking.domain.VehicleType;
import parking.infrastructure.FilePersistence;
import parking.infrastructure.InMemoryPersistence;

/**
 * The composition root: the ONLY place that names concrete adapters. Choosing a storage
 * technology is choosing one of the first two methods; nothing else in the system changes.
 */
public final class Wiring {
    private Wiring() {}

    public record Persistence(SpotRepository spots, TicketRepository tickets, UnitOfWork unitOfWork) {}

    public record ParkingApp(ParkVehicle parkVehicle, ExitVehicle exitVehicle, ParkingController controller, QueueConsumer queue) {}

    public static Persistence inMemory() {
        InMemoryPersistence db = new InMemoryPersistence();
        return new Persistence(db.spots(), db.tickets(), db.unitOfWork());
    }

    public static Persistence fileBacked(Path file) {
        FilePersistence db = new FilePersistence(file);
        return new Persistence(db.spots(), db.tickets(), db.unitOfWork());
    }

    public static Tariff defaultTariff() {
        return new Tariff(Map.of(
                VehicleType.CAR, new Money(2000),
                VehicleType.BIKE, new Money(500),
                VehicleType.TRUCK, new Money(5000)));
    }

    /** Two car spots and one bike spot, created only if the store is empty (so a restart keeps its data). */
    public static void provisionSpots(SpotRepository spots) {
        if (spots.count() > 0) return;
        spots.save(Spot.free(new SpotId("S-1"), VehicleType.CAR));
        spots.save(Spot.free(new SpotId("S-2"), VehicleType.CAR));
        spots.save(Spot.free(new SpotId("S-3"), VehicleType.BIKE));
    }

    public static ParkingApp app(Persistence p, Clock clock, TicketIdGenerator ids, Consumer<RuntimeException> logUnexpected) {
        ParkVehicle park = new ParkVehicle(p.spots(), p.tickets(), ids, p.unitOfWork(), clock);
        ExitVehicle exit = new ExitVehicle(p.spots(), p.tickets(), p.unitOfWork(), clock, defaultTariff());
        return new ParkingApp(park, exit, new ParkingController(park, exit, logUnexpected), new QueueConsumer(park));
    }
}
