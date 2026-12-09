package parking;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.function.Supplier;
import parking.api.ApiResponse;
import parking.api.Dtos;
import parking.api.ParkingController;
import parking.application.ParkVehicle;
import parking.application.port.SpotRepository;
import parking.application.port.TicketIdGenerator;
import parking.application.port.TicketRepository;
import parking.application.port.UnitOfWork;
import parking.bootstrap.Demo;
import parking.bootstrap.Wiring;
import parking.domain.DomainException;
import parking.domain.LicensePlate;
import parking.domain.Money;
import parking.domain.Spot;
import parking.domain.SpotId;
import parking.domain.Ticket;
import parking.domain.TicketId;
import parking.domain.VehicleType;
import parking.infrastructure.InMemoryPersistence;
import parking.infrastructure.ManualClock;

/** Run: java -cp ... parking.AllTests   (exit code 1 if anything fails) */
public final class AllTests {
    private static int passed;
    private static int failed;
    private static final List<Path> TEMP_DIRS = new ArrayList<>();
    private static final Instant T0 = Instant.parse("2026-01-01T09:00:00Z");

    public static void main(String[] args) throws IOException {
        System.out.println("domain");
        domainTests();
        System.out.println("repository contract (same checks, every adapter)");
        test("in-memory adapter honours the contract", () -> repositoryContract(Wiring.inMemory()));
        test("file adapter honours the contract", () -> repositoryContract(freshFile()));
        test("a fake that returns its stored instances FAILS the contract (aliasing)", AllTests::naiveFakeIsCaught);
        System.out.println("use cases: same code, two adapters");
        useCaseTests();
        System.out.println("api layer");
        apiTests();

        for (Path dir : TEMP_DIRS) deleteTree(dir);
        System.out.println(passed + " passed, " + failed + " failed");
        System.exit(failed == 0 ? 0 : 1);
    }

    // ---------------------------------------------------------------- domain

    private static void domainTests() {
        test("plate is normalised and validated", () -> {
            Check.equal(new LicensePlate("KA01AB1234"), new LicensePlate("  ka01ab1234 "), "normalised equality");
            Check.equal(DomainException.Kind.INVALID_VALUE, Check.throwsA(DomainException.class, () -> new LicensePlate("!!"), "bad plate").kind(), "kind");
            Check.throwsA(DomainException.class, () -> new LicensePlate(null), "null plate");
        });
        test("money is never negative and prints as decimal", () -> {
            Check.throwsA(DomainException.class, () -> new Money(-1), "negative money");
            Check.equal("60.00", new Money(6000).toString(), "format");
        });
        test("tariff rounds part hours up, minimum one hour", () -> {
            var tariff = Wiring.defaultTariff();
            Check.equal(new Money(2000), tariff.feeFor(VehicleType.CAR, Duration.ofSeconds(1)), "1 second");
            Check.equal(new Money(2000), tariff.feeFor(VehicleType.CAR, Duration.ofMinutes(60)), "60 min");
            Check.equal(new Money(4000), tariff.feeFor(VehicleType.CAR, Duration.ofMinutes(61)), "61 min");
            Check.equal(new Money(6000), tariff.feeFor(VehicleType.CAR, Duration.ofMinutes(125)), "125 min");
        });
        test("spot guards its own occupancy", () -> {
            Spot spot = Spot.free(new SpotId("S-1"), VehicleType.CAR);
            spot.occupy(new LicensePlate("KA01AB1234"), VehicleType.CAR);
            Check.throwsA(DomainException.class, () -> spot.occupy(new LicensePlate("MH12XY9999"), VehicleType.CAR), "occupy twice");
            spot.vacate();
            Check.throwsA(DomainException.class, () -> spot.vacate(), "vacate twice");
            Check.throwsA(DomainException.class, () -> spot.occupy(new LicensePlate("KA01AB1234"), VehicleType.BIKE), "wrong type");
        });
        test("ticket cannot be closed twice or before it opened; equality is by id", () -> {
            var tariff = Wiring.defaultTariff();
            Ticket ticket = Ticket.issue(new TicketId("T-1"), new LicensePlate("KA01AB1234"), VehicleType.CAR, new SpotId("S-1"), T0);
            Check.throwsA(DomainException.class, () -> ticket.close(T0.minusSeconds(1), tariff), "exit before entry");
            Check.equal(new Money(2000), ticket.close(T0.plusSeconds(60), tariff), "fee");
            Check.throwsA(DomainException.class, () -> ticket.close(T0.plusSeconds(120), tariff), "close twice");
            Check.equal(ticket, Ticket.issue(new TicketId("T-1"), new LicensePlate("MH12XY9999"), VehicleType.BIKE, new SpotId("S-9"), T0), "same id, equal");
        });
    }

    // ------------------------------------------------------------ repositories

    /** Every adapter must pass exactly this. It is the executable definition of the port. */
    private static void repositoryContract(Wiring.Persistence p) {
        SpotRepository spots = p.spots();
        TicketRepository tickets = p.tickets();
        Wiring.provisionSpots(spots);
        Check.equal(3, spots.count(), "provisioned spots");
        LicensePlate plate = new LicensePlate("KA01AB1234");

        // 1. A loaded entity is a copy: changing it without save() must not change what is stored.
        Spot loaded = spots.findById(new SpotId("S-1")).orElseThrow();
        loaded.occupy(plate, VehicleType.CAR);
        Check.that(spots.findById(new SpotId("S-1")).orElseThrow().isFree(), "aliasing: mutating a loaded spot without save() changed the stored spot");
        Check.notSame(spots.findById(new SpotId("S-1")).orElseThrow(), spots.findById(new SpotId("S-1")).orElseThrow(), "two reads");

        // 2. Queries understand type and occupancy, in insertion order.
        spots.save(loaded);
        Check.equal(new SpotId("S-2"), spots.findFirstFreeFor(VehicleType.CAR).orElseThrow().id(), "first free car spot after S-1 is taken");
        Check.equal(new SpotId("S-3"), spots.findFirstFreeFor(VehicleType.BIKE).orElseThrow().id(), "bike spot");
        Check.that(spots.findFirstFreeFor(VehicleType.TRUCK).isEmpty(), "no truck spot");

        // 3. Open tickets by plate; closed ones are ignored.
        Ticket ticket = Ticket.issue(new TicketId("T-1"), plate, VehicleType.CAR, new SpotId("S-1"), T0);
        tickets.save(ticket);
        Check.equal(ticket, tickets.findOpenByPlate(plate).orElseThrow(), "open ticket found");
        ticket.close(T0.plusSeconds(60), Wiring.defaultTariff());
        tickets.save(ticket);
        Check.that(tickets.findOpenByPlate(plate).isEmpty(), "closed ticket is not open");
        Check.equal(new Money(2000), tickets.findById(new TicketId("T-1")).orElseThrow().fee().orElseThrow(), "fee round-trips");

        // 4. Unit of work: value passes through; a throwing body leaves no trace.
        Check.equal("ok", p.unitOfWork().run(() -> "ok"), "value passthrough");
        Check.throwsA(IllegalStateException.class, () -> p.unitOfWork().run(() -> {
            Spot s = spots.findById(new SpotId("S-2")).orElseThrow();
            s.occupy(new LicensePlate("MH12XY9999"), VehicleType.CAR);
            spots.save(s);
            throw new IllegalStateException("boom");
        }), "body failure is rethrown");
        Check.that(spots.findById(new SpotId("S-2")).orElseThrow().isFree(), "rollback: S-2 must be free again");
    }

    private static void naiveFakeIsCaught() {
        Wiring.Persistence real = Wiring.inMemory();
        Wiring.Persistence naive = new Wiring.Persistence(new AliasingSpots(), real.tickets(), new NoTransaction());
        AssertionError caught = Check.throwsA(AssertionError.class, () -> repositoryContract(naive), "contract run on the naive fake");
        Check.that(caught.getMessage().contains("aliasing"), "failed for the right reason: " + caught.getMessage());
    }

    /** The tempting fake: a HashMap that hands out the very objects it stores. */
    private static final class AliasingSpots implements SpotRepository {
        private final Map<SpotId, Spot> map = new LinkedHashMap<>();
        @Override public Optional<Spot> findFirstFreeFor(VehicleType type) { return map.values().stream().filter(s -> s.type() == type && s.isFree()).findFirst(); }
        @Override public Optional<Spot> findById(SpotId id) { return Optional.ofNullable(map.get(id)); }
        @Override public void save(Spot spot) { map.put(spot.id(), spot); }
        @Override public int count() { return map.size(); }
    }

    private static final class NoTransaction implements UnitOfWork {
        @Override public <T> T run(Supplier<T> work) { return work.get(); }
    }

    // --------------------------------------------------------------- use cases

    private static void useCaseTests() {
        test("one scripted day gives the identical transcript on both adapters", () -> {
            List<String> memory = transcriptOn(Wiring.inMemory());
            List<String> file = transcriptOn(freshFile());
            Check.equal(memory, file, "transcripts");
            Check.that(memory.stream().anyMatch(l -> l.contains("feeCents=6000")), "125 minutes in a car spot costs 3 hours");
            Check.that(memory.stream().anyMatch(l -> l.contains("lot_full")), "third car is refused");
        });
        test("with a unit of work, a failure after the first save leaves no ghost-occupied spot (both adapters)", () -> {
            for (Wiring.Persistence p : List.of(Wiring.inMemory(), freshFile())) {
                Wiring.provisionSpots(p.spots());
                ParkVehicle park = new ParkVehicle(p.spots(), new FailingTickets(p.tickets()), sequentialIds(), p.unitOfWork(), Clock.fixed(T0, ZoneOffset.UTC));
                Check.throwsA(IllegalStateException.class, () -> park.execute(new LicensePlate("KA01AB1234"), VehicleType.CAR), "use case fails");
                Check.that(p.spots().findById(new SpotId("S-1")).orElseThrow().isFree(), "S-1 must be free after rollback");
            }
        });
        test("WITHOUT a unit of work the same failure leaves a ghost-occupied spot (why the boundary exists)", () -> {
            Wiring.Persistence p = Wiring.inMemory();
            Wiring.provisionSpots(p.spots());
            ParkVehicle park = new ParkVehicle(p.spots(), new FailingTickets(p.tickets()), sequentialIds(), new NoTransaction(), Clock.fixed(T0, ZoneOffset.UTC));
            Check.throwsA(IllegalStateException.class, () -> park.execute(new LicensePlate("KA01AB1234"), VehicleType.CAR), "use case fails");
            Check.that(!p.spots().findById(new SpotId("S-1")).orElseThrow().isFree(), "S-1 stayed occupied");
            Check.that(p.tickets().findOpenByPlate(new LicensePlate("KA01AB1234")).isEmpty(), "and no ticket exists for it");
        });
    }

    private static List<String> transcriptOn(Wiring.Persistence p) {
        Wiring.provisionSpots(p.spots());
        ManualClock clock = new ManualClock(T0);
        return Demo.transcript(Wiring.app(p, clock, sequentialIds(), e -> { throw new AssertionError("unexpected error", e); }), clock);
    }

    private static TicketIdGenerator sequentialIds() {
        AtomicInteger n = new AtomicInteger();
        return () -> new TicketId("T-" + n.incrementAndGet());
    }

    /** A repository whose save() fails, to simulate the database dying mid use case. */
    private static class FailingTickets implements TicketRepository {
        private final TicketRepository inner;
        FailingTickets(TicketRepository inner) { this.inner = inner; }
        @Override public Optional<Ticket> findById(TicketId id) { return inner.findById(id); }
        @Override public Optional<Ticket> findOpenByPlate(LicensePlate plate) { return inner.findOpenByPlate(plate); }
        @Override public void save(Ticket ticket) { throw new IllegalStateException("disk full"); }
    }

    // --------------------------------------------------------------------- api

    private static void apiTests() {
        test("controller reports every shape problem at once", () -> {
            ApiResponse<?> r = controller(Wiring.inMemory(), e -> { }).park(new Dtos.ParkRequest("", null));
            Check.equal(400, r.status(), "status");
            Check.equal(List.of("plate is required", "vehicleType is required"), ((Dtos.ErrorResponse) r.body()).details(), "details");
            Check.equal(400, controller(Wiring.inMemory(), e -> { }).park(null).status(), "null body");
        });
        test("meaning is validated by the domain, not duplicated in the controller", () -> {
            ApiResponse<?> r = controller(Wiring.inMemory(), e -> { }).park(new Dtos.ParkRequest("!!", "CAR"));
            Check.equal(400, r.status(), "status");
            Check.equal("invalid_value", ((Dtos.ErrorResponse) r.body()).code(), "code");
        });
        test("an unexpected failure becomes a generic 500 and the cause goes to the log", () -> {
            Wiring.Persistence p = Wiring.inMemory();
            Wiring.provisionSpots(p.spots());
            TicketRepository broken = new FailingTickets(p.tickets()) {
                @Override public Optional<Ticket> findOpenByPlate(LicensePlate plate) { throw new UncheckedIOException(new IOException("/var/secret/path unreadable")); }
            };
            List<RuntimeException> logged = new ArrayList<>();
            Wiring.Persistence wired = new Wiring.Persistence(p.spots(), broken, p.unitOfWork());
            ApiResponse<?> r = controller(wired, logged::add).park(new Dtos.ParkRequest("KA01AB1234", "CAR"));
            Check.equal(500, r.status(), "status");
            Check.that(!r.body().toString().contains("secret"), "internal detail must not reach the client: " + r.body());
            Check.equal(1, logged.size(), "logged once");
        });
        test("the wire contract is exactly the DTO fields, whatever the entity has", () -> {
            List<String> names = new ArrayList<>();
            for (var c : Dtos.ExitResponse.class.getRecordComponents()) names.add(c.getName());
            Check.equal(List.of("ticketId", "plate", "spotId", "enteredAt", "exitedAt", "feeCents"), names, "ExitResponse fields");
        });
        test("queue adapter: ack, duplicate ack, dead letter", () -> {
            Wiring.Persistence p = Wiring.inMemory();
            Wiring.provisionSpots(p.spots());
            var app = Wiring.app(p, Clock.fixed(T0, ZoneOffset.UTC), sequentialIds(), e -> { });
            Check.equal("ACK T-1", app.queue().handle("ENTER|KA01AB1234|CAR"), "first delivery");
            Check.equal("ACK duplicate", app.queue().handle("ENTER|KA01AB1234|CAR"), "redelivery");
            Check.that(app.queue().handle("ENTER|KA01AB1234|SEGWAY").startsWith("DEAD_LETTER"), "bad type");
            Check.that(app.queue().handle(null).startsWith("DEAD_LETTER"), "null message");
        });
    }

    private static ParkingController controller(Wiring.Persistence p, Consumer<RuntimeException> log) {
        Wiring.provisionSpots(p.spots());
        return Wiring.app(p, Clock.fixed(T0, ZoneOffset.UTC), sequentialIds(), log).controller();
    }

    // ----------------------------------------------------------------- helpers

    private static Wiring.Persistence freshFile() {
        try {
            Path dir = Files.createTempDirectory("parking-test");
            TEMP_DIRS.add(dir);
            return Wiring.fileBacked(dir.resolve("parking.db"));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static void deleteTree(Path dir) throws IOException {
        try (var paths = Files.walk(dir)) {
            for (Path p : paths.sorted(Comparator.reverseOrder()).toList()) Files.deleteIfExists(p);
        }
    }

    private static void test(String name, Runnable body) {
        try {
            body.run();
            passed++;
            System.out.println("  PASS " + name);
        } catch (AssertionError | RuntimeException e) {
            failed++;
            System.out.println("  FAIL " + name + ": " + e);
        }
    }
}
