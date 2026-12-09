package parking.infrastructure;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;
import java.util.function.Supplier;
import parking.application.port.SpotRepository;
import parking.application.port.TicketRepository;
import parking.application.port.UnitOfWork;
import parking.domain.LicensePlate;
import parking.domain.Money;
import parking.domain.Spot;
import parking.domain.SpotId;
import parking.domain.Ticket;
import parking.domain.TicketId;
import parking.domain.VehicleType;

/**
 * Adapter 2: one text file, one row per entity, re-read on every call (so state survives a
 * restart and no stored object is ever shared). Demo-grade: it assumes a single writer and
 * has no isolation. It exists to prove that the use cases do not care what is behind the ports.
 *
 *   SPOT|id|type|occupantPlateOrEmpty
 *   TICKET|id|plate|type|spotId|enteredAtIso|exitedAtIsoOrEmpty|feeCentsOrEmpty
 */
public final class FilePersistence {
    private final Path file;

    public FilePersistence(Path file) { this.file = file; }

    public SpotRepository spots() { return new Spots(); }

    public TicketRepository tickets() { return new Tickets(); }

    public UnitOfWork unitOfWork() { return new FileRestore(); }

    private final class Spots implements SpotRepository {
        @Override public Optional<Spot> findFirstFreeFor(VehicleType type) {
            return rows("SPOT").stream().map(FilePersistence::toSpot).filter(s -> s.type() == type && s.isFree()).findFirst();
        }
        @Override public Optional<Spot> findById(SpotId id) {
            return rows("SPOT").stream().filter(f -> f[1].equals(id.value())).map(FilePersistence::toSpot).findFirst();
        }
        @Override public void save(Spot spot) { upsert("SPOT", spot.id().value(), row(spot)); }
        @Override public int count() { return rows("SPOT").size(); }
    }

    private final class Tickets implements TicketRepository {
        @Override public Optional<Ticket> findById(TicketId id) {
            return rows("TICKET").stream().filter(f -> f[1].equals(id.value())).map(FilePersistence::toTicket).findFirst();
        }
        @Override public Optional<Ticket> findOpenByPlate(LicensePlate plate) {
            return rows("TICKET").stream().map(FilePersistence::toTicket).filter(t -> t.isOpen() && t.plate().equals(plate)).findFirst();
        }
        @Override public void save(Ticket ticket) { upsert("TICKET", ticket.id().value(), row(ticket)); }
    }

    /** Rollback by restoring the file as it was before the use case started. */
    private final class FileRestore implements UnitOfWork {
        @Override public <T> T run(Supplier<T> work) {
            List<String> before = lines();
            try {
                return work.get();
            } catch (RuntimeException failure) {
                write(before);
                throw failure;
            }
        }
    }

    private List<String[]> rows(String kind) {
        return lines().stream().filter(l -> l.startsWith(kind + "|")).map(l -> l.split("\\|", -1)).toList();
    }

    private void upsert(String kind, String id, String newLine) {
        List<String> updated = new ArrayList<>(lines());
        String prefix = kind + "|" + id + "|";
        int at = -1;
        for (int i = 0; i < updated.size(); i++) if (updated.get(i).startsWith(prefix)) at = i;
        if (at >= 0) updated.set(at, newLine); else updated.add(newLine);
        write(updated);
    }

    private List<String> lines() {
        try {
            return Files.exists(file) ? Files.readAllLines(file, StandardCharsets.UTF_8) : List.of();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private void write(List<String> lines) {
        try {
            Path temp = file.resolveSibling(file.getFileName() + ".tmp");
            Files.write(temp, lines, StandardCharsets.UTF_8);
            Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    // Row <-> entity mapping: the persistence model is a text row, the domain model is an object.

    private static String row(Spot s) {
        return String.join("|", "SPOT", s.id().value(), s.type().name(), s.occupant().map(LicensePlate::value).orElse(""));
    }

    private static Spot toSpot(String[] f) {
        return Spot.restore(new SpotId(f[1]), VehicleType.valueOf(f[2]), f[3].isEmpty() ? null : new LicensePlate(f[3]));
    }

    private static String row(Ticket t) {
        return String.join("|", "TICKET", t.id().value(), t.plate().value(), t.vehicleType().name(), t.spotId().value(),
                t.enteredAt().toString(),
                t.exitedAt().map(Instant::toString).orElse(""),
                t.fee().map(m -> Long.toString(m.cents())).orElse(""));
    }

    private static Ticket toTicket(String[] f) {
        Function<String, Instant> instant = s -> s.isEmpty() ? null : Instant.parse(s);
        return Ticket.restore(new TicketId(f[1]), new LicensePlate(f[2]), VehicleType.valueOf(f[3]), new SpotId(f[4]),
                Instant.parse(f[5]), instant.apply(f[6]), f[7].isEmpty() ? null : new Money(Long.parseLong(f[7])));
    }
}
