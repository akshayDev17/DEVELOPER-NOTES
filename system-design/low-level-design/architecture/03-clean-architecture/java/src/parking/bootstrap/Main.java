package parking.bootstrap;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import parking.api.Dtos;
import parking.domain.TicketId;
import parking.infrastructure.ManualClock;

/**
 * Usage:
 *   Main memory demo                    scripted day on the in-memory store
 *   Main file:/path/to/parking.db demo  the same day on the file store
 *   Main file:/path/to/parking.db park KA01AB1234 CAR
 *   Main file:/path/to/parking.db exit T-1a2b3c4d     (a new JVM sees the data written by the last one)
 */
public final class Main {
    private Main() {}

    public static void main(String[] args) {
        if (args.length < 2) {
            System.err.println("usage: Main <memory|file:PATH> <demo | park PLATE TYPE | exit TICKET>");
            System.exit(2);
        }
        Wiring.Persistence persistence = args[0].startsWith("file:")
                ? Wiring.fileBacked(Path.of(args[0].substring("file:".length())))
                : Wiring.inMemory();
        Wiring.provisionSpots(persistence.spots());

        if (args[1].equals("demo")) {
            ManualClock clock = new ManualClock(Instant.parse("2026-01-01T09:00:00Z"));
            AtomicInteger sequence = new AtomicInteger();
            var app = Wiring.app(persistence, clock, () -> new TicketId("T-" + sequence.incrementAndGet()), Throwable::printStackTrace);
            Demo.transcript(app, clock).forEach(System.out::println);
            return;
        }

        var app = Wiring.app(persistence, Clock.systemUTC(), () -> new TicketId("T-" + UUID.randomUUID().toString().substring(0, 8)), Throwable::printStackTrace);
        switch (args[1]) {
            case "park" -> System.out.println(app.controller().park(new Dtos.ParkRequest(args[2], args[3])));
            case "exit" -> System.out.println(app.controller().exit(new Dtos.ExitRequest(args[2])));
            default -> { System.err.println("unknown command " + args[1]); System.exit(2); }
        }
    }
}
