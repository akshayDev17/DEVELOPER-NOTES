/*
 * FACADE: one simple entry point over several collaborators that must be called in a fixed order.
 * The facade ORCHESTRATES; it does not decide (fee rules stay in pricing, charging stays in payments).
 *
 * Before: every client (kiosk, gate, mobile app) repeats the five-step exit sequence. One copy has the
 *         steps in the wrong order: it frees the spot BEFORE the payment is confirmed.
 * After:  ExitDesk.exit(ticketId) owns the order, the failure path and the double-exit case.
 *         The subsystems are still reachable for the rare caller that needs them (a facade simplifies, it does not forbid).
 *
 * Run:  javac -Xlint:all -d out Main.java && java -cp out Main
 */
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/** The subsystem: five collaborators, each with its own small interface. They write to a shared journal so the call order is observable. */
final class Subsystem {
    record Ticket(String id, String spotId, long minutes) {}

    static class Journal {
        final List<String> entries = new ArrayList<>();
        void add(String entry) { entries.add(entry); }
    }

    static class TicketRepository {
        private final Map<String, Ticket> open = new HashMap<>();
        private final Journal journal;

        TicketRepository(Journal journal) { this.journal = journal; }

        void issue(Ticket t) { open.put(t.id(), t); }

        Optional<Ticket> find(String id) { journal.add("find"); return Optional.ofNullable(open.get(id)); }

        void close(String id) { journal.add("close"); open.remove(id); }
    }

    interface Pricing { long fee(Ticket ticket); }

    interface Payments { boolean charge(long cents); }

    static class SpotRegistry {
        final Set<String> occupied = new HashSet<>();
        private final Journal journal;

        SpotRegistry(Journal journal) { this.journal = journal; }

        void release(String spotId) { journal.add("release"); occupied.remove(spotId); }
    }

    static class Notifier {
        private final Journal journal;

        Notifier(Journal journal) { this.journal = journal; }

        void sendReceipt(String ticketId, long fee) { journal.add("receipt"); }
    }
}

final class Before {
    /** Correct order: price, charge, and only then release. */
    static class Kiosk {
        static boolean exit(String ticketId, Subsystem.TicketRepository tickets, Subsystem.Pricing pricing, Subsystem.Payments payments,
                            Subsystem.SpotRegistry spots, Subsystem.Notifier notifier) {
            Subsystem.Ticket t = tickets.find(ticketId).orElseThrow();
            long fee = pricing.fee(t);
            if (!payments.charge(fee)) return false;
            spots.release(t.spotId());
            tickets.close(t.id());
            notifier.sendReceipt(t.id(), fee);
            return true;
        }
    }

    /** A second client, written later by someone else: "free the spot fast so the next car can enter". */
    static class MobileApp {
        static boolean exit(String ticketId, Subsystem.TicketRepository tickets, Subsystem.Pricing pricing, Subsystem.Payments payments,
                            Subsystem.SpotRegistry spots, Subsystem.Notifier notifier) {
            Subsystem.Ticket t = tickets.find(ticketId).orElseThrow();
            spots.release(t.spotId());                 // BUG: released before the payment is known
            long fee = pricing.fee(t);
            if (!payments.charge(fee)) return false;   // spot is already free, ticket still open
            tickets.close(t.id());
            notifier.sendReceipt(t.id(), fee);
            return true;
        }
    }
}

final class After {
    enum Status { PAID, PAYMENT_FAILED, UNKNOWN_TICKET }

    record ExitResult(Status status, long fee) {}

    static class ExitDesk {
        private final Subsystem.TicketRepository tickets;
        private final Subsystem.Pricing pricing;
        private final Subsystem.Payments payments;
        private final Subsystem.SpotRegistry spots;
        private final Subsystem.Notifier notifier;

        ExitDesk(Subsystem.TicketRepository tickets, Subsystem.Pricing pricing, Subsystem.Payments payments,
                 Subsystem.SpotRegistry spots, Subsystem.Notifier notifier) {
            this.tickets = tickets;
            this.pricing = pricing;
            this.payments = payments;
            this.spots = spots;
            this.notifier = notifier;
        }

        /** The ONLY place that knows: find, price, charge, and only on success release, close, receipt. */
        ExitResult exit(String ticketId) {
            Optional<Subsystem.Ticket> found = tickets.find(ticketId);
            if (found.isEmpty()) return new ExitResult(Status.UNKNOWN_TICKET, 0);     // also covers a second exit of the same ticket
            Subsystem.Ticket t = found.get();
            long fee = pricing.fee(t);
            if (!payments.charge(fee)) return new ExitResult(Status.PAYMENT_FAILED, fee);   // nothing was released or closed
            spots.release(t.spotId());
            tickets.close(t.id());
            notifier.sendReceipt(t.id(), fee);
            return new ExitResult(Status.PAID, fee);
        }
    }
}

public class Main {
    static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    /** A fresh world: one open ticket T1 for spot S1, price 500, and a payment processor that approves or declines. */
    static class World {
        final Subsystem.Journal journal = new Subsystem.Journal();
        final Subsystem.TicketRepository tickets = new Subsystem.TicketRepository(journal);
        final Subsystem.SpotRegistry spots = new Subsystem.SpotRegistry(journal);
        final Subsystem.Notifier notifier = new Subsystem.Notifier(journal);
        final Subsystem.Pricing pricing = t -> 500;
        int chargeAttempts = 0;
        final boolean approve;
        final Subsystem.Payments payments;

        World(boolean approve) {
            this.approve = approve;
            this.payments = cents -> { chargeAttempts++; journal.add("charge"); return this.approve; };
            tickets.issue(new Subsystem.Ticket("T1", "S1", 90));
            spots.occupied.add("S1");
        }
    }

    public static void main(String[] args) {
        // ---- Before: two copies of the sequence, one of them wrong ----
        World w1 = new World(false);
        check(!Before.Kiosk.exit("T1", w1.tickets, w1.pricing, w1.payments, w1.spots, w1.notifier), "kiosk: payment declined");
        check(w1.spots.occupied.contains("S1"), "kiosk: spot still held after a failed payment (correct)");

        World w2 = new World(false);
        check(!Before.MobileApp.exit("T1", w2.tickets, w2.pricing, w2.payments, w2.spots, w2.notifier), "app: payment declined");
        check(w2.spots.occupied.isEmpty(), "app: the spot was freed although the payment failed");
        System.out.println("before: app journal on a declined payment = " + w2.journal.entries);

        // ---- After ----
        World ok = new World(true);
        After.ExitDesk desk = new After.ExitDesk(ok.tickets, ok.pricing, ok.payments, ok.spots, ok.notifier);
        After.ExitResult r = desk.exit("T1");
        check(r.status() == After.Status.PAID && r.fee() == 500, "after: paid");
        check(ok.journal.entries.equals(List.of("find", "charge", "release", "close", "receipt")), "after: the order lives in one place: " + ok.journal.entries);
        check(ok.spots.occupied.isEmpty(), "after: spot released after payment");

        check(desk.exit("T1").status() == After.Status.UNKNOWN_TICKET, "after: a second exit of the same ticket is rejected");
        check(ok.chargeAttempts == 1, "after: and nobody is charged twice");

        World bad = new World(false);
        After.ExitDesk strict = new After.ExitDesk(bad.tickets, bad.pricing, bad.payments, bad.spots, bad.notifier);
        check(strict.exit("T1").status() == After.Status.PAYMENT_FAILED, "after: declined");
        check(bad.spots.occupied.contains("S1"), "after: a declined payment cannot free the spot, whoever calls");
        check(bad.journal.entries.equals(List.of("find", "charge")), "after: failure path stops after charge");

        // A facade simplifies; it does not forbid. A power client can still use the subsystem directly.
        bad.spots.release("S1");
        check(bad.spots.occupied.isEmpty(), "the subsystem is still reachable (use package/module visibility if you must forbid it)");

        System.out.println("03_facade: all checks passed");
    }
}
