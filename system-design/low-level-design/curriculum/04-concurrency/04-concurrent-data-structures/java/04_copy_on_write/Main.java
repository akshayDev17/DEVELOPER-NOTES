/*
 * CopyOnWriteArrayList: reads never lock, every write copies the whole array.
 *
 * The case where it wins: a listener list (display boards, loggers) that is notified on every park
 * and changes a few times a day.
 *
 * Before: ArrayList / synchronizedList: a listener that unsubscribes itself inside its callback breaks
 *         the loop that is notifying it, and iterating without the lock breaks under a writer.
 * After:  CopyOnWriteArrayList: the loop walks a snapshot, so registration changes cannot disturb it.
 *
 * Parts that depend on timing or on the JDK's best-effort fail-fast check REPORT what was observed.
 * Everything else is ASSERTED.
 *
 * Run:  javac -Xlint:all -d out Main.java && java -cp out Main
 */
import java.util.ArrayList;
import java.util.Collections;
import java.util.ConcurrentModificationException;
import java.util.Iterator;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

public class Main {
    interface OccupancyListener { void onParked(String spot); }

    static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    static Thread daemon(Runnable body) {
        Thread t = new Thread(body);
        t.setDaemon(true);   // a stuck thread can never keep the JVM alive
        return t;
    }

    /** The notification loop every listener list needs. */
    static void notifyParked(List<OccupancyListener> listeners, String spot) {
        for (OccupancyListener listener : listeners) listener.onParked(spot);
    }

    /** A listener that records what it saw and (optionally) unsubscribes itself on its first event. */
    static final class Board implements OccupancyListener {
        final String name;
        final List<String> seen = new ArrayList<>();
        final List<OccupancyListener> registry;
        final boolean oneShot;

        Board(String name, List<OccupancyListener> registry, boolean oneShot) {
            this.name = name;
            this.registry = registry;
            this.oneShot = oneShot;
        }

        @Override public void onParked(String spot) {
            seen.add(spot);
            if (oneShot) registry.remove(this);   // unsubscribing from inside the callback is legal use
        }
    }

    // ---------------------------------------------------------------- D: iterating while another thread writes

    /** Returns {passes, ConcurrentModificationExceptions, other failures}. A writer adds and removes listeners all the time. */
    static int[] iterateUnderWriter(List<OccupancyListener> listeners, long millis) throws Exception {
        for (int i = 0; i < 20; i++) listeners.add(spot -> { });
        AtomicBoolean stop = new AtomicBoolean();
        Thread writer = daemon(() -> {
            while (!stop.get()) {
                OccupancyListener extra = spot -> { };
                listeners.add(extra);
                listeners.remove(extra);
            }
        });
        int passes = 0, cme = 0, other = 0;
        writer.start();
        long end = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(millis);
        while (System.nanoTime() < end) {
            try {
                notifyParked(listeners, "S1");   // iterates WITHOUT holding any lock
                passes++;
            } catch (ConcurrentModificationException e) {
                cme++;
            } catch (RuntimeException e) {
                other++;   // e.g. NullPointerException: an unsynchronised ArrayList can hand out a half-removed slot
            }
        }
        stop.set(true);
        writer.join(5000);
        check(!writer.isAlive(), "writer must stop");
        return new int[] {passes, cme, other};
    }

    // ---------------------------------------------------------------- E: cost of an append

    static double appendMillis(List<Integer> list, int n) {
        long start = System.nanoTime();
        for (int i = 0; i < n; i++) list.add(i);
        return (System.nanoTime() - start) / 1e6;
    }

    public static void main(String[] args) throws Exception {
        // ---- A: a listener unsubscribes itself while being notified
        List<OccupancyListener> plain = new ArrayList<>();
        Board plainOneShot = new Board("one-shot", plain, true);
        Board plainSecond = new Board("second", plain, false);
        plain.add(plainOneShot);
        plain.add(plainSecond);
        plain.add(new Board("third", plain, false));
        String plainOutcome;
        try {
            notifyParked(plain, "S1");
            plainOutcome = "no exception";
        } catch (ConcurrentModificationException e) {
            plainOutcome = "ConcurrentModificationException";
        }
        System.out.println("A before: ArrayList, listener removes itself during the loop: " + plainOutcome
                + "; the second listener saw " + plainSecond.seen.size() + " event(s) (observed: fail-fast is best-effort)");

        List<OccupancyListener> cow = new CopyOnWriteArrayList<>();
        Board oneShot = new Board("one-shot", cow, true);
        Board second = new Board("second", cow, false);
        Board third = new Board("third", cow, false);
        cow.add(oneShot);
        cow.add(second);
        cow.add(third);
        notifyParked(cow, "S1");
        check(oneShot.seen.size() == 1 && second.seen.size() == 1 && third.seen.size() == 1, "after: every listener in the snapshot was called");
        check(cow.size() == 2 && !cow.contains(oneShot), "after: the one-shot listener is gone");
        notifyParked(cow, "S2");
        check(oneShot.seen.size() == 1 && second.seen.size() == 2, "after: the next round no longer calls the removed listener");
        System.out.println("A after:  CopyOnWriteArrayList: all 3 called in round 1, one-shot gone in round 2 (asserted)");

        // ---- B: snapshot semantics
        List<OccupancyListener> registry = new CopyOnWriteArrayList<>();
        Board late = new Board("late", registry, false);
        registry.add(spot -> registry.add(late));   // registers another listener from inside a callback
        Iterator<OccupancyListener> snapshot = registry.iterator();
        registry.add(spot -> { });                  // added after the iterator was created
        int visited = 0;
        while (snapshot.hasNext()) { snapshot.next(); visited++; }
        check(visited == 1, "an iterator sees the list as it was when the iterator was created");
        notifyParked(registry, "S1");
        check(late.seen.isEmpty(), "a listener added during round 1 is not called in round 1");
        notifyParked(registry, "S2");
        check(late.seen.equals(List.of("S2")), "... it is called in round 2");
        List<OccupancyListener> twoBoards = new CopyOnWriteArrayList<>(List.of(late, late));
        Iterator<OccupancyListener> beforeRemoval = twoBoards.iterator();
        twoBoards.clear();
        int stillVisited = 0;
        while (beforeRemoval.hasNext()) { beforeRemoval.next(); stillVisited++; }
        check(stillVisited == 2 && twoBoards.isEmpty(), "a listener removed mid-loop is still called by loops already running");
        System.out.println("B: iterator created before a write visited " + visited + " element (the old snapshot); late listener first called in round 2;"
                + " after clear() a running iterator still visited " + stillVisited + " (asserted)");

        // ---- C: the iterator is read-only
        boolean unsupported = false;
        Iterator<OccupancyListener> it = registry.iterator();
        it.next();
        try { it.remove(); } catch (UnsupportedOperationException e) { unsupported = true; }
        check(unsupported, "COW iterators do not support remove()");
        System.out.println("C: Iterator.remove() on a CopyOnWriteArrayList throws UnsupportedOperationException (asserted)");

        // ---- D: a writer running while another thread iterates without any lock
        int[] sync = iterateUnderWriter(Collections.synchronizedList(new ArrayList<>()), 300);
        System.out.printf("D before: synchronizedList, iterate without the lock: %d passes, %d ConcurrentModificationException, %d other failures (observed)%n", sync[0], sync[1], sync[2]);
        int[] cowRun = iterateUnderWriter(new CopyOnWriteArrayList<>(), 300);
        check(cowRun[1] == 0 && cowRun[2] == 0 && cowRun[0] > 0, "after: COW iteration never throws");
        System.out.printf("D after:  CopyOnWriteArrayList: %d passes, 0 exceptions (asserted)%n", cowRun[0]);

        // ---- E: the price: every append copies the array
        appendMillis(new CopyOnWriteArrayList<>(), 5_000);   // warm-up, discarded
        appendMillis(new ArrayList<>(), 5_000);
        System.out.println("E: appending n elements one at a time (observed ms, no assertion)");
        System.out.printf("   %8s %12s %18s%n", "n", "ArrayList", "CopyOnWriteArrayList");
        for (int n : new int[] {5_000, 10_000, 20_000, 40_000}) {
            System.out.printf("   %8d %9.2f ms %15.2f ms%n", n, appendMillis(new ArrayList<>(), n), appendMillis(new CopyOnWriteArrayList<>(), n));
        }

        System.out.println("04_copy_on_write: all checks passed");
        System.exit(0);
    }
}
