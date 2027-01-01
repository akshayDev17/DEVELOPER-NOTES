/*
 * OBSERVER: a subject publishes events; any number of listeners react. The subject knows only
 * the listener INTERFACE, so adding a reaction never edits the subject.
 *
 * Before: ParkingLot.park() calls the display, the SMS service and analytics directly.
 *         A new reaction edits park(); a failing SMS call aborts park() AFTER the car is in.
 * After:  a Subject with subscribe/publish. Each reaction is its own listener.
 *
 * The hazards are the point of this file. Each is reproduced, not just described:
 *   1. naive list: a listener that unsubscribes during delivery either crashes the loop
 *      or SILENTLY skips the next listener
 *   2. one throwing listener stops the rest
 *   3. a listener nobody unsubscribed stays reachable (leak)
 *   4. a listener that publishes inside a callback reverses delivery order for later listeners
 *   5. threads: a plain ArrayList loses subscriptions (observed, not asserted: non-deterministic)
 *   6. the same listener subscribed twice is called twice; one close() removes only one
 *
 * Run:  javac -Xlint:all -d out Main.java && java -cp out Main
 */
import java.lang.ref.WeakReference;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Queue;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

sealed interface LotEvent {
    record Parked(String plate, String slot) implements LotEvent { }
    record Exited(String plate, String slot) implements LotEvent { }
    record LotFull() implements LotEvent { }
}

interface LotListener { void onEvent(LotEvent event); }

/** Closing it unsubscribes. No checked exception, so try-with-resources stays tidy. */
interface Subscription extends AutoCloseable {
    @Override void close();
}

final class Before {
    static class SmsService {
        boolean down;
        final List<String> sent = new ArrayList<>();
        void send(String text) {
            if (down) throw new IllegalStateException("sms vendor down");
            sent.add(text);
        }
    }

    static class ParkingLot {
        final Set<String> parked = new HashSet<>();
        final SmsService sms;
        int analyticsCount;

        ParkingLot(SmsService sms) { this.sms = sms; }

        String park(String plate) {
            parked.add(plate);                 // state already changed ...
            sms.send("parked " + plate);       // ... then this throws, so analytics below never runs
            analyticsCount++;
            return "T-" + plate;
        }
    }
}

final class Naive {
    /** The first version everyone writes. Hazards 1 and 2 live here. */
    static class Subject {
        private final List<LotListener> listeners = new ArrayList<>();
        void subscribe(LotListener l) { listeners.add(l); }
        void unsubscribe(LotListener l) { listeners.remove(l); }
        void publish(LotEvent e) { for (LotListener l : listeners) l.onEvent(e); }
    }
}

final class After {
    /** Snapshot iteration, per-listener failure isolation, closable subscriptions. */
    static class Subject {
        private final List<LotListener> listeners = new CopyOnWriteArrayList<>();
        private final Consumer<RuntimeException> onListenerError;

        Subject(Consumer<RuntimeException> onListenerError) { this.onListenerError = onListenerError; }

        Subscription subscribe(LotListener l) {
            listeners.add(l);
            return () -> listeners.remove(l);
        }

        void publish(LotEvent e) {
            for (LotListener l : listeners) {              // iterates a snapshot: safe against subscribe/unsubscribe
                try {
                    l.onEvent(e);
                } catch (RuntimeException ex) {            // one bad listener must not starve the rest
                    onListenerError.accept(ex);
                }
            }
        }

        int listenerCount() { return listeners.size(); }
    }

    /** Single-threaded fix for hazard 4: events published during delivery wait in line. */
    static class OrderedSubject {
        private final List<LotListener> listeners = new CopyOnWriteArrayList<>();
        private final Queue<LotEvent> pending = new ArrayDeque<>();
        private boolean delivering;

        void subscribe(LotListener l) { listeners.add(l); }

        void publish(LotEvent e) {
            pending.add(e);
            if (delivering) return;                        // the outer loop will pick it up
            delivering = true;
            try {
                LotEvent next;
                while ((next = pending.poll()) != null) {
                    for (LotListener l : listeners) l.onEvent(next);
                }
            } finally {
                delivering = false;
            }
        }
    }

    /** A reaction that holds a lot of memory, to make a leak visible. */
    static class SettingsScreen implements LotListener {
        @SuppressWarnings("unused") private final byte[] pixels = new byte[1 << 20];
        public void onEvent(LotEvent e) { }
    }
}

public class Main {
    static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    static String nameOf(LotEvent e) { return e.getClass().getSimpleName(); }

    /** Run gc a few times; true once the referent is gone. A hint, so only the "still reachable" side is asserted. */
    static boolean collectedAfterGc(WeakReference<?> ref) throws InterruptedException {
        for (int i = 0; i < 30 && ref.get() != null; i++) {
            System.gc();
            Thread.sleep(20);
        }
        return ref.get() == null;
    }

    public static void main(String[] args) throws Exception {
        // ---- before: the SMS vendor is down ----
        Before.SmsService sms = new Before.SmsService();
        sms.down = true;
        Before.ParkingLot oldLot = new Before.ParkingLot(sms);
        boolean parkFailed = false;
        try { oldLot.park("KA-01"); } catch (IllegalStateException e) { parkFailed = true; }
        check(parkFailed, "before: park() fails because of SMS");
        check(oldLot.parked.contains("KA-01"), "before: ...but the car IS parked (caller thinks it failed)");
        check(oldLot.analyticsCount == 0, "before: analytics never ran");

        // ---- hazard 1: unsubscribe during delivery on a plain ArrayList ----
        LotEvent full = new LotEvent.LotFull();
        List<String> calls = new ArrayList<>();

        Naive.Subject three = new Naive.Subject();
        LotListener[] oneShot = new LotListener[1];
        oneShot[0] = e -> { calls.add("oneShot"); three.unsubscribe(oneShot[0]); };
        three.subscribe(oneShot[0]);
        three.subscribe(e -> calls.add("b"));
        three.subscribe(e -> calls.add("c"));
        boolean cme = false;
        try { three.publish(full); } catch (java.util.ConcurrentModificationException e) { cme = true; }
        check(cme, "3 listeners: ConcurrentModificationException");

        calls.clear();
        Naive.Subject two = new Naive.Subject();
        LotListener[] oneShot2 = new LotListener[1];
        oneShot2[0] = e -> { calls.add("oneShot"); two.unsubscribe(oneShot2[0]); };
        two.subscribe(oneShot2[0]);
        two.subscribe(e -> calls.add("b"));
        two.publish(full);                                  // no exception ...
        check(calls.equals(List.of("oneShot")), "2 listeners: b is SILENTLY skipped, no exception");

        // ---- hazard 2 on the naive list: a throwing listener starves the rest ----
        Naive.Subject starving = new Naive.Subject();
        List<String> starved = new ArrayList<>();
        starving.subscribe(e -> { throw new IllegalStateException("listener a broke"); });
        starving.subscribe(e -> starved.add("b"));
        boolean publisherSawIt = false;
        try { starving.publish(full); } catch (IllegalStateException e) { publisherSawIt = true; }
        check(publisherSawIt && starved.isEmpty(), "naive: a throwing listener aborts delivery; b never runs; the publisher sees the exception");

        // ---- the fix for 1 and 2 ----
        List<String> errors = new ArrayList<>();
        After.Subject subject = new After.Subject(ex -> errors.add(ex.getMessage()));
        calls.clear();
        LotListener[] once = new LotListener[1];
        Subscription[] onceSub = new Subscription[1];
        once[0] = e -> { calls.add("oneShot"); onceSub[0].close(); };
        onceSub[0] = subject.subscribe(once[0]);
        subject.subscribe(e -> { throw new IllegalStateException("listener b broke"); });
        subject.subscribe(e -> calls.add("c"));
        subject.publish(full);
        check(calls.equals(List.of("oneShot", "c")), "snapshot: self-unsubscribe is safe, c still runs after b threw");
        check(errors.equals(List.of("listener b broke")), "the failure was reported, not swallowed");
        calls.clear();
        subject.publish(full);
        check(calls.equals(List.of("c")), "oneShot is gone on the next event");

        // a listener added during delivery misses the current event, sees the next
        After.Subject late = new After.Subject(ex -> { });
        List<String> lateCalls = new ArrayList<>();
        late.subscribe(e -> late.subscribe(x -> lateCalls.add("late")));
        late.publish(full);
        check(lateCalls.isEmpty(), "added during delivery: not called for the current event");
        late.publish(full);
        check(lateCalls.size() == 1, "added during delivery: called for the next event");

        // the same listener subscribed twice is called twice; one close() removes only one
        After.Subject twice = new After.Subject(ex -> { });
        AtomicInteger hits = new AtomicInteger();
        LotListener counter = e -> hits.incrementAndGet();
        Subscription s1 = twice.subscribe(counter);
        twice.subscribe(counter);
        twice.publish(full);
        check(hits.get() == 2, "double subscription: double delivery");
        s1.close();
        twice.publish(full);
        check(hits.get() == 3, "double subscription: one close() leaves one");

        // ---- hazard 3: the leak ----
        After.Subject bus = new After.Subject(ex -> { });
        After.SettingsScreen screen = new After.SettingsScreen();
        WeakReference<After.SettingsScreen> screenRef = new WeakReference<>(screen);
        Subscription screenSub = bus.subscribe(screen);
        screen = null;                                      // the "screen" is closed; nobody unsubscribed
        check(!collectedAfterGc(screenRef), "leak: the subject's list keeps a closed screen alive");
        check(bus.listenerCount() == 1, "leak: still subscribed");
        screenSub.close();
        screenSub = null;                                   // the handle's closure also holds the listener: drop it too
        boolean collected = collectedAfterGc(screenRef);
        check(bus.listenerCount() == 0, "after close(): unsubscribed");
        System.out.println("observation: screen collectable after close() = " + collected + " (gc is a hint, not asserted)");

        // try-with-resources ties the subscription to a scope
        try (Subscription scoped = bus.subscribe(e -> { })) {
            check(scoped != null && bus.listenerCount() == 1, "subscribed inside the scope");
        }
        check(bus.listenerCount() == 0, "unsubscribed on scope exit");

        // ---- hazard 4: a listener that publishes from inside a callback ----
        List<String> seenByB = new ArrayList<>();
        After.Subject reentrant = new After.Subject(ex -> { });
        reentrant.subscribe(e -> { if (e instanceof LotEvent.Parked) reentrant.publish(new LotEvent.LotFull()); });
        reentrant.subscribe(e -> seenByB.add(nameOf(e)));
        reentrant.publish(new LotEvent.Parked("KA-01", "A1"));
        check(seenByB.equals(List.of("LotFull", "Parked")), "B sees LotFull BEFORE the Parked that caused it");

        List<String> seenByB2 = new ArrayList<>();
        After.OrderedSubject ordered = new After.OrderedSubject();
        ordered.subscribe(e -> { if (e instanceof LotEvent.Parked) ordered.publish(new LotEvent.LotFull()); });
        ordered.subscribe(e -> seenByB2.add(nameOf(e)));
        ordered.publish(new LotEvent.Parked("KA-01", "A1"));
        check(seenByB2.equals(List.of("Parked", "LotFull")), "queued delivery keeps causal order");

        // ---- hazard 5: threads ----
        int threads = 4, perThread = 2000;
        List<LotListener> plain = new ArrayList<>();
        AtomicInteger plainErrors = new AtomicInteger();
        runConcurrently(threads, () -> {
            for (int i = 0; i < perThread; i++) {
                try { plain.add(e -> { }); } catch (RuntimeException ex) { plainErrors.incrementAndGet(); }
            }
        });
        System.out.println("observation: plain ArrayList, " + threads * perThread + " concurrent subscribes -> size "
                + plain.size() + ", thread errors " + plainErrors.get() + " (non-deterministic, not asserted)");

        After.Subject shared = new After.Subject(ex -> { });
        runConcurrently(threads, () -> { for (int i = 0; i < perThread; i++) shared.subscribe(e -> { }); });
        check(shared.listenerCount() == threads * perThread, "CopyOnWriteArrayList: no subscription lost");

        System.out.println("02_observer: all checks passed");
    }

    static void runConcurrently(int threads, Runnable task) throws InterruptedException {
        List<Thread> started = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
            Thread t = new Thread(task);
            started.add(t);
            t.start();
        }
        for (Thread t : started) t.join();
    }
}
