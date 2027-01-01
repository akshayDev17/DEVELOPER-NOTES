/*
 * The ABA problem, shown with a CONTROLLED interleaving (latches), never by hoping for a race.
 *
 * Free-spot pool as a stack, top -> bottom:  7, 3, 5.   Thread A starts pop(), then is "descheduled"
 * between reading the head (and head.next) and its CAS. While A sleeps, thread B (this thread):
 *      pops 7 (car X parks), pops 3 (car Y parks), pushes 7 back (car X leaves).
 * The head is 7 again. A wakes up, sees head == 7, and its CAS succeeds. But A's idea of "what comes
 * after 7" (spot 3) is stale: spot 3 is occupied by car Y.
 *
 *   Variant 1  RecycledStack  nodes ARE the spots and are reused  -> CAS succeeds, spot 3 handed out twice (BUG)
 *   Variant 2  StampedStack   AtomicStampedReference              -> CAS fails (stamp changed), A retries, correct
 *   Variant 3  FreshNodeStack a new node object per push          -> CAS fails (different object), correct
 *
 * The interleaving is forced, so every assertion below is deterministic.
 * The `pause` hook is the only thing that is not in a real pop(): it stands for "the OS deschedules A here".
 *
 * Run:  javac -Xlint:all -d out Main.java && java -cp out Main
 */
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.atomic.AtomicStampedReference;

public class Main {
    static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    /** A parking spot that doubles as a stack node (intrusive list): the spot object is reused for ever. */
    static final class Spot {
        final int id;
        Spot next;
        Spot(int id) { this.id = id; }
        @Override public String toString() { return "spot" + id; }
    }

    interface SpotStack {
        void push(Spot spot);
        /** @param pause run between "read head and head.next" and "CAS", i.e. the descheduling window */
        Spot pop(Runnable pause);
    }

    // ---- Variant 1: recycled nodes, plain AtomicReference (vulnerable) --------------------------------
    static final class RecycledStack implements SpotStack {
        private final AtomicReference<Spot> head = new AtomicReference<>();
        public void push(Spot spot) {
            Spot h;
            do { h = head.get(); spot.next = h; } while (!head.compareAndSet(h, spot));
        }
        public Spot pop(Runnable pause) {
            while (true) {
                Spot h = head.get();
                if (h == null) return null;
                Spot next = h.next;                 // A's private idea of "what comes after h"
                pause.run();
                if (head.compareAndSet(h, next)) return h;   // true if head is STILL h, even if h's history changed
            }
        }
    }

    // ---- Variant 2: same recycled nodes, but the head carries a version stamp ----------------------------
    static final class StampedStack implements SpotStack {
        private final AtomicStampedReference<Spot> head = new AtomicStampedReference<>(null, 0);
        public void push(Spot spot) {
            int[] stamp = new int[1];
            Spot h;
            do { h = head.get(stamp); spot.next = h; } while (!head.compareAndSet(h, spot, stamp[0], stamp[0] + 1));
        }
        public Spot pop(Runnable pause) {
            int[] stamp = new int[1];
            while (true) {
                Spot h = head.get(stamp);           // reference AND stamp read together
                if (h == null) return null;
                Spot next = h.next;
                pause.run();
                if (head.compareAndSet(h, next, stamp[0], stamp[0] + 1)) return h;   // needs same reference AND same stamp
            }
        }
    }

    // ---- Variant 3: a fresh wrapper node per push (what 04_treiber_stack does) ---------------------------
    static final class FreshNodeStack implements SpotStack {
        private static final class Node {
            final Spot spot; final Node next;
            Node(Spot spot, Node next) { this.spot = spot; this.next = next; }
        }
        private final AtomicReference<Node> head = new AtomicReference<>();
        public void push(Spot spot) {
            Node h, n;
            do { h = head.get(); n = new Node(spot, h); } while (!head.compareAndSet(h, n));
        }
        public Spot pop(Runnable pause) {
            while (true) {
                Node h = head.get();
                if (h == null) return null;
                Node next = h.next;
                pause.run();
                if (head.compareAndSet(h, next)) return h.spot;
            }
        }
    }

    // ---- the scripted interleaving --------------------------------------------------------------------
    record Outcome(Spot aGot, List<Spot> stillFree, int pauseCalls, boolean spot3HandedOutWhileOccupied) {}

    static Outcome runScenario(SpotStack stack) throws Exception {
        Spot s5 = new Spot(5), s3 = new Spot(3), s7 = new Spot(7);
        stack.push(s5); stack.push(s3); stack.push(s7);            // top -> 7, 3, 5

        CountDownLatch aIsPaused = new CountDownLatch(1);
        CountDownLatch resumeA = new CountDownLatch(1);
        AtomicBoolean firstCall = new AtomicBoolean(true);
        AtomicInteger pauseCalls = new AtomicInteger();
        Runnable pauseOnce = () -> {
            pauseCalls.incrementAndGet();
            if (firstCall.compareAndSet(true, false)) {            // only A's FIRST attempt is frozen; a retry runs straight through
                aIsPaused.countDown();
                try {
                    if (!resumeA.await(10, TimeUnit.SECONDS)) throw new IllegalStateException("never resumed");
                } catch (InterruptedException e) { throw new IllegalStateException(e); }
            }
        };

        AtomicReference<Spot> aGot = new AtomicReference<>();
        AtomicReference<Throwable> aFailure = new AtomicReference<>();
        Thread a = new Thread(() -> {
            try { aGot.set(stack.pop(pauseOnce)); } catch (Throwable t) { aFailure.set(t); }
        }, "thread-A");
        a.setDaemon(true);
        a.start();
        check(aIsPaused.await(10, TimeUnit.SECONDS), "A never reached the pause point");

        // Thread B (this thread) acts while A is frozen between its read and its CAS.
        Spot b1 = stack.pop(() -> {});      // 7: car X parks
        Spot b2 = stack.pop(() -> {});      // 3: car Y parks
        check(b1 == s7 && b2 == s3, "setup: B took 7 then 3");
        stack.push(b1);                     // 7 comes back: car X leaves

        resumeA.countDown();
        a.join(10_000);
        check(!a.isAlive(), "A did not finish");
        check(aFailure.get() == null, "A failed: " + aFailure.get());

        // Spot 3 is occupied by car Y. Drain the pool: who is still handed out as "free"?
        List<Spot> stillFree = new ArrayList<>();
        for (Spot s; (s = stack.pop(() -> {})) != null; ) stillFree.add(s);
        return new Outcome(aGot.get(), stillFree, pauseCalls.get(), stillFree.contains(s3) || aGot.get() == s3);
    }

    static void sectionRecycled() throws Exception {
        Outcome o = runScenario(new RecycledStack());
        System.out.println("1. recycled nodes + plain CAS : A got " + o.aGot() + ", pool still offers " + o.stillFree()
                + ", pop attempts by A: " + o.pauseCalls());
        check(o.aGot().id == 7, "A's CAS succeeded and returned spot 7");
        check(o.pauseCalls() == 1, "A's CAS succeeded on the first try (that is the bug)");
        check(o.spot3HandedOutWhileOccupied(), "spot 3 is offered again although car Y is parked in it");
        check(o.stillFree().size() == 2 && o.stillFree().get(0).id == 3 && o.stillFree().get(1).id == 5,
                "the pool now offers 3 (occupied by car Y) and 5: " + o.stillFree());
    }

    static void sectionStamped() throws Exception {
        Outcome o = runScenario(new StampedStack());
        System.out.println("2. recycled nodes + stamped   : A got " + o.aGot() + ", pool still offers " + o.stillFree()
                + ", pop attempts by A: " + o.pauseCalls());
        check(o.aGot().id == 7, "A ends up with spot 7 (it is free again)");
        check(o.pauseCalls() == 2, "A's first CAS failed on the stamp and it retried");
        check(!o.spot3HandedOutWhileOccupied(), "spot 3 stays with car Y");
        check(o.stillFree().size() == 1 && o.stillFree().get(0).id == 5, "only spot 5 remains free: " + o.stillFree());
    }

    static void sectionFresh() throws Exception {
        Outcome o = runScenario(new FreshNodeStack());
        System.out.println("3. fresh node per push        : A got " + o.aGot() + ", pool still offers " + o.stillFree()
                + ", pop attempts by A: " + o.pauseCalls());
        check(o.aGot().id == 7, "A ends up with spot 7");
        check(o.pauseCalls() == 2, "A's first CAS failed (the head is a different node object) and it retried");
        check(!o.spot3HandedOutWhileOccupied(), "spot 3 stays with car Y");
        check(o.stillFree().size() == 1 && o.stillFree().get(0).id == 5, "only spot 5 remains free: " + o.stillFree());
    }

    /** Counters are immune: the new value is computed from the value we compare against, nothing else. */
    static void sectionBenign() {
        AtomicInteger free = new AtomicInteger(5);
        int seen = free.get();                 // A reads 5, then is "descheduled"
        free.decrementAndGet();                // B: 5 -> 4
        free.incrementAndGet();                // B: 4 -> 5   (an A-B-A on the value)
        check(free.compareAndSet(seen, seen - 1), "CAS succeeds despite the A-B-A");
        check(free.get() == 4, "and the result is still correct: 5 minus A's one");
        System.out.println("4. counter 5 -> 4 -> 5 under A's feet: CAS succeeds and the answer (4) is still right: ABA is harmless here");
    }

    public static void main(String[] args) throws Exception {
        sectionRecycled();
        sectionStamped();
        sectionFresh();
        sectionBenign();
        System.out.println("all deterministic checks passed");
    }
}
