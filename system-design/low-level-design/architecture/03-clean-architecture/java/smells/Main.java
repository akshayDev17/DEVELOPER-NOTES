/*
 * Two layering smells, each shown failing and then fixed. Self-contained on purpose: the fixed
 * shapes are the real thing in ../src/parking (domain/Ticket.java and api/Dtos.java).
 *
 *  1. Anemic domain model: the rule lives in one service, so the second caller skips it.
 *  2. Entity on the wire: a field added for internal reasons leaks out, and a client can set a
 *     field it must never control (mass assignment).
 *
 * Run:  javac -Xlint:all -d out Main.java && java -cp out Main
 */
import java.lang.reflect.Field;
import java.lang.reflect.RecordComponent;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

final class AnemicModel {
    /** Only getters and setters: any code can put it in any state. */
    static class Ticket {
        private Instant exitedAt;
        private long feeCents;
        Instant getExitedAt() { return exitedAt; }
        void setExitedAt(Instant t) { exitedAt = t; }
        long getFeeCents() { return feeCents; }
        void setFeeCents(long c) { feeCents = c; }
    }

    /** The "cannot exit twice" rule lives here... */
    static class TicketService {
        void exit(Ticket t, Instant now, long fee) {
            if (t.getExitedAt() != null) throw new IllegalStateException("already closed");
            t.setExitedAt(now);
            t.setFeeCents(fee);
        }
    }

    /** ...so a second entry point, written later by someone else, does not know about it. */
    static class QueueExitHandler {
        void onMessage(Ticket t, Instant now, long fee) {
            t.setExitedAt(now);
            t.setFeeCents(fee);
        }
    }
}

final class RichModel {
    /** The rule sits on the object, so every caller goes through it. */
    static class Ticket {
        private Instant exitedAt;
        private long feeCents;

        void close(Instant now, long fee) {
            if (exitedAt != null) throw new IllegalStateException("already closed");
            exitedAt = now;
            feeCents = fee;
        }

        long feeCents() { return feeCents; }
    }
}

final class EntityOnTheWire {
    /** What the persistence layer stores. Note the field added for internal use. */
    static class TicketEntity {
        public String plate = "KA01AB1234";
        public long feeCents = 2000;
        public String internalNote = "waived by manager";
    }

    record ParkResponse(String plate) {}                 // the wire shape: chosen, not inherited
    static class ParkRequest { public String plate; }    // the client controls only this

    /** A toy serializer: every field it can see goes out. Real frameworks behave the same by default. */
    static Map<String, Object> toJson(Object o) throws ReflectiveOperationException {
        Map<String, Object> json = new LinkedHashMap<>();
        if (o instanceof Record) {
            for (RecordComponent c : o.getClass().getRecordComponents()) json.put(c.getName(), c.getAccessor().invoke(o));
        } else {
            for (Field f : o.getClass().getDeclaredFields()) json.put(f.getName(), f.get(o));
        }
        return json;
    }

    /** A toy binder: copies every key of the body onto a field with that name, if there is one. */
    static void bind(Map<String, String> body, Object target) throws ReflectiveOperationException {
        for (Field f : target.getClass().getDeclaredFields()) {
            String raw = body.get(f.getName());
            if (raw == null) continue;
            f.setAccessible(true);
            f.set(target, f.getType() == long.class ? (Object) Long.parseLong(raw) : raw);
        }
    }
}

public class Main {
    static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    public static void main(String[] args) throws Exception {
        Instant t = Instant.parse("2026-01-01T09:00:00Z");

        // 1. Anemic model
        var anemic = new AnemicModel.Ticket();
        new AnemicModel.TicketService().exit(anemic, t, 2000);
        new AnemicModel.QueueExitHandler().onMessage(anemic, t.plusSeconds(3600), 4000);   // redelivered message
        check(anemic.getFeeCents() == 4000, "queue handler silently re-closed the ticket");
        System.out.println("anemic:  queue handler re-closed an already closed ticket, fee is now " + anemic.getFeeCents());

        var rich = new RichModel.Ticket();
        rich.close(t, 2000);
        try {
            rich.close(t.plusSeconds(3600), 4000);
            throw new AssertionError("expected the second close to be refused");
        } catch (IllegalStateException refused) {
            check(rich.feeCents() == 2000, "fee must be unchanged");
            System.out.println("rich:    second close refused (" + refused.getMessage() + "), fee still " + rich.feeCents());
        }

        // 2. Entity on the wire
        var entity = new EntityOnTheWire.TicketEntity();
        Map<String, Object> leaked = EntityOnTheWire.toJson(entity);
        check(leaked.containsKey("internalNote"), "entity serialised as-is leaks internalNote");
        System.out.println("leak:    response of the entity = " + leaked);

        EntityOnTheWire.bind(Map.of("plate", "MH12XY9999", "feeCents", "0"), entity);
        check(entity.feeCents == 0, "client set its own fee");
        System.out.println("mass-assign: client body {plate, feeCents=0} bound onto the entity, fee is now " + entity.feeCents);

        Map<String, Object> safe = EntityOnTheWire.toJson(new EntityOnTheWire.ParkResponse(entity.plate));
        check(safe.keySet().equals(Set.of("plate")), "response DTO exposes only plate");
        var request = new EntityOnTheWire.ParkRequest();
        EntityOnTheWire.bind(Map.of("plate", "MH12XY9999", "feeCents", "0"), request);
        check(request.plate.equals("MH12XY9999"), "plate was bound");
        check(request.getClass().getDeclaredFields().length == 1, "request DTO has one field, so the posted feeCents has nowhere to land");
        System.out.println("dto:     response = " + safe + "; the same body bound onto the request DTO sets only plate=" + request.plate);

        System.out.println("smells: all checks passed");
    }
}
