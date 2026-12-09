/*
 * The in-process contract: what a machine-coding round expects you to write FIRST.
 *
 * Same questions as the HTTP contract, different surface:
 *   method signatures = operations      records          = DTOs (valid by construction)
 *   exceptions        = error model     requestId param  = Idempotency-Key
 *   narrow interface  = ISP             exception->status mapping lives OUTSIDE the domain
 *
 * Run:  javac -Xlint:all,-serial -d out ParkingContract.java && java -cp out ParkingContract
 *       (-serial is off only because these exceptions are never serialised)
 */
import java.util.EnumMap;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;

enum VehicleType { BIKE, CAR, TRUCK }

// ---- Request DTO: a bad request cannot even be constructed, so the service never sees one
record ParkRequest(String requestId, VehicleType type, String plate) {
    ParkRequest {
        if (requestId == null || requestId.isBlank()) throw new InvalidRequestException("requestId is required");
        if (type == null) throw new InvalidRequestException("type is required");
        if (plate != null) {
            plate = plate.strip().toUpperCase();                      // normalise before checking
            if (!plate.matches("[A-Z0-9-]{1,16}")) throw new InvalidRequestException("plate: 1-16 of A-Z, 0-9, '-'");
        }
    }
}

// ---- Response DTOs: the public shape. The entity (Ticket, below) never leaves the service.
record TicketView(String id, VehicleType type, String status, long feeMinor, String currency) { }
record PaymentView(String id, String ticketId, long amountMinor, String currency) { }
record Availability(Map<VehicleType, Integer> free) { }

// ---- Error model: the exception CLASS is the stable code; the message is for humans
abstract class ParkingException extends RuntimeException {
    ParkingException(String message) { super(message); }
}
final class InvalidRequestException extends ParkingException { InvalidRequestException(String m) { super(m); } }
final class RequestIdReusedException extends ParkingException { RequestIdReusedException(String id) { super("requestId " + id + " was used with a different request"); } }
final class LotFullException extends ParkingException { LotFullException(VehicleType t) { super("no free " + t + " slot"); } }
final class TicketNotFoundException extends ParkingException { TicketNotFoundException(String id) { super("no ticket " + id); } }
final class TicketNotPaidException extends ParkingException { TicketNotPaidException(String id) { super("ticket " + id + " must be paid before exit"); } }
final class AlreadyPaidException extends ParkingException { AlreadyPaidException(String id) { super("ticket " + id + " is already settled"); } }

// ---- The contract. Unchecked exceptions are still DECLARED, so the call site shows what can go wrong.
interface ParkingService {
    /** Idempotent on request.requestId: a repeat returns the original ticket. */
    TicketView park(ParkRequest request) throws LotFullException, RequestIdReusedException;

    /** Idempotent on requestId. The amount is computed here, never supplied by the caller. */
    PaymentView pay(String ticketId, String requestId)
            throws TicketNotFoundException, AlreadyPaidException, InvalidRequestException;

    TicketView unpark(String ticketId) throws TicketNotFoundException, TicketNotPaidException;
}

/** ISP: the display board needs one read. It must not depend on park/pay/unpark. */
interface AvailabilityQuery {
    Availability availability();
}

// ---- One implementation; swap it for a SQL-backed one without touching callers (DIP)
final class InMemoryParkingService implements ParkingService, AvailabilityQuery {
    private static final class Ticket {                               // entity: private, owns its state machine
        final String id; final VehicleType type; String status = "ACTIVE";
        Ticket(String id, VehicleType type) { this.id = id; this.type = type; }
        long feeMinor() { return switch (type) { case BIKE -> 1500; case CAR -> 4000; case TRUCK -> 8000; }; }
        TicketView view() { return new TicketView(id, type, status, feeMinor(), "INR"); }
    }

    private record Saved<Q, R>(Q request, R response) { }

    private final Map<VehicleType, Integer> capacity;
    private final Map<String, Ticket> tickets = new LinkedHashMap<>();
    private final Map<String, Saved<ParkRequest, TicketView>> parked = new HashMap<>();
    private final Map<String, Saved<String, PaymentView>> paid = new HashMap<>();
    private int next = 1;

    InMemoryParkingService(Map<VehicleType, Integer> capacity) { this.capacity = new EnumMap<>(capacity); }

    @Override public synchronized TicketView park(ParkRequest request) {
        Saved<ParkRequest, TicketView> earlier = parked.get(request.requestId());
        if (earlier != null) {
            if (!earlier.request().equals(request)) throw new RequestIdReusedException(request.requestId());
            return earlier.response();                                // replay: record equality is the fingerprint
        }
        if (free(request.type()) <= 0) throw new LotFullException(request.type());
        Ticket t = new Ticket("T-" + next++, request.type());
        tickets.put(t.id, t);
        parked.put(request.requestId(), new Saved<>(request, t.view()));
        return t.view();
    }

    @Override public synchronized PaymentView pay(String ticketId, String requestId) {
        if (requestId == null || requestId.isBlank()) throw new InvalidRequestException("requestId is required");
        Saved<String, PaymentView> earlier = paid.get(requestId);
        if (earlier != null) {
            if (!earlier.request().equals(ticketId)) throw new RequestIdReusedException(requestId);
            return earlier.response();
        }
        Ticket t = find(ticketId);
        if (!t.status.equals("ACTIVE")) throw new AlreadyPaidException(ticketId);
        t.status = "PAID";
        PaymentView p = new PaymentView("P-" + next++, t.id, t.feeMinor(), "INR");
        paid.put(requestId, new Saved<>(ticketId, p));
        return p;
    }

    @Override public synchronized TicketView unpark(String ticketId) {
        Ticket t = find(ticketId);
        if (!t.status.equals("PAID")) throw new TicketNotPaidException(ticketId);
        t.status = "EXITED";
        return t.view();
    }

    @Override public synchronized Availability availability() {
        Map<VehicleType, Integer> free = new EnumMap<>(VehicleType.class);
        for (VehicleType v : capacity.keySet()) free.put(v, free(v));
        return new Availability(free);
    }

    private Ticket find(String id) {
        Ticket t = tickets.get(id);
        if (t == null) throw new TicketNotFoundException(id);
        return t;
    }

    private int free(VehicleType type) {
        long used = tickets.values().stream().filter(t -> t.type == type && !t.status.equals("EXITED")).count();
        return capacity.getOrDefault(type, 0) - (int) used;
    }
}

/** Controller layer: the ONLY place that knows both the domain exceptions and HTTP. Mirrors DOMAIN_ERRORS in http_api.py. */
final class HttpMapping {
    static int status(ParkingException e) {
        if (e instanceof TicketNotFoundException) return 404;
        if (e instanceof LotFullException || e instanceof TicketNotPaidException || e instanceof AlreadyPaidException) return 409;
        if (e instanceof InvalidRequestException || e instanceof RequestIdReusedException) return 422;
        return 500;
    }
}

public final class ParkingContract {
    private static int failures = 0;

    private static void check(String label, boolean ok) {
        System.out.println((ok ? "  ok   " : "  FAIL ") + label);
        if (!ok) failures++;
    }

    private static <E extends ParkingException> E expect(Class<E> type, Runnable action) {
        try { action.run(); } catch (ParkingException e) { if (type.isInstance(e)) return type.cast(e); throw e; }
        return null;
    }

    public static void main(String[] args) {
        InMemoryParkingService svc = new InMemoryParkingService(Map.of(VehicleType.CAR, 3, VehicleType.TRUCK, 1));
        ParkingService parking = svc;                                 // callers hold the interface, not the class
        AvailabilityQuery board = svc;                                // the display board holds only the read

        System.out.println("park: idempotent on requestId");
        TicketView a = parking.park(new ParkRequest("r-1", VehicleType.CAR, " ka01ab1234 "));
        TicketView again = parking.park(new ParkRequest("r-1", VehicleType.CAR, "KA01AB1234"));
        check("same requestId -> same ticket (" + a.id() + ")", a.equals(again));
        check("...and one slot used: free CAR = " + board.availability().free().get(VehicleType.CAR),
              board.availability().free().get(VehicleType.CAR) == 2);
        check("same requestId, different request -> RequestIdReusedException",
              expect(RequestIdReusedException.class, () -> parking.park(new ParkRequest("r-1", VehicleType.TRUCK, null))) != null);
        TicketView b = parking.park(new ParkRequest("r-2", VehicleType.CAR, null));
        check("new requestId -> new ticket (" + b.id() + ")", !a.id().equals(b.id()));

        System.out.println("validation: invalid requests cannot be constructed");
        check("bad plate -> InvalidRequestException at construction",
              expect(InvalidRequestException.class, () -> new ParkRequest("r-3", VehicleType.CAR, "!!")) != null);
        check("blank requestId -> InvalidRequestException",
              expect(InvalidRequestException.class, () -> new ParkRequest(" ", VehicleType.CAR, null)) != null);

        System.out.println("errors: one exception class per failure");
        parking.park(new ParkRequest("t-1", VehicleType.TRUCK, null));
        LotFullException full = expect(LotFullException.class, () -> parking.park(new ParkRequest("t-2", VehicleType.TRUCK, null)));
        check("second truck -> LotFullException (\"" + (full == null ? "" : full.getMessage()) + "\")", full != null);
        check("unknown ticket -> TicketNotFoundException", expect(TicketNotFoundException.class, () -> parking.unpark("T-999")) != null);
        check("unpark before pay -> TicketNotPaidException", expect(TicketNotPaidException.class, () -> parking.unpark(a.id())) != null);

        System.out.println("pay: idempotent on requestId, guarded by state");
        PaymentView p1 = parking.pay(a.id(), "pay-1");
        PaymentView p2 = parking.pay(a.id(), "pay-1");
        check("same requestId -> same payment (" + p1.id() + "), amount " + p1.amountMinor() + " " + p1.currency(), p1.equals(p2));
        check("new requestId on a paid ticket -> AlreadyPaidException", expect(AlreadyPaidException.class, () -> parking.pay(a.id(), "pay-2")) != null);
        check("unpark after pay -> EXITED", parking.unpark(a.id()).status().equals("EXITED"));

        System.out.println("ISP + mapping");
        AvailabilityQuery fake = () -> new Availability(Map.of(VehicleType.CAR, 0));   // a test double is one lambda
        check("a one-method interface is trivially fakeable", fake.availability().free().get(VehicleType.CAR) == 0);
        check("exception -> status lives outside the domain: 404/409/422",
              HttpMapping.status(new TicketNotFoundException("x")) == 404
              && HttpMapping.status(new LotFullException(VehicleType.CAR)) == 409
              && HttpMapping.status(new InvalidRequestException("x")) == 422);

        System.out.println(failures == 0 ? "\nALL CHECKS PASSED" : "\nFAILED: " + failures);
        if (failures != 0) System.exit(1);
    }
}
