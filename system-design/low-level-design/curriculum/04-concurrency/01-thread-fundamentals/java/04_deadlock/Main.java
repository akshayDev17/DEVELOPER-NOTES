/*
 * Deadlock: two valets move cars between the same two floors in opposite directions.
 *
 *   valet 1: moveCar(floor1 -> floor2)  locks floor1, then floor2
 *   valet 2: moveCar(floor2 -> floor1)  locks floor2, then floor1      <- the argument order IS the lock order
 *
 * Each holds the lock the other needs, and neither will let go: they wait forever.
 *
 * How this demo stays safe:
 *   - every worker is a DAEMON thread, so a deadlocked one cannot keep the JVM alive
 *   - the main thread waits with a TIMEOUT, then asks the JVM which threads are deadlocked (ThreadMXBean)
 *   - a "deadlocked" thread can never be freed, so those daemons are simply abandoned when main exits
 *
 * Cases:
 *   A STAGED naive      a latch makes both valets hold their first floor before either asks for its second.
 *                       The deadlock is then certain, so detecting exactly 2 deadlocked threads is asserted.
 *   B NATURAL naive     no help: two valets in a loop. Reported (a deadlock usually appears within microseconds).
 *   C STAGED ordered    same staging, but locks are taken in floor-id order. Cannot deadlock. Asserted.
 *   D STRESS ordered    4 valets, random floor pairs, many moves. Must finish and conserve cars. Asserted.
 *
 * Run:  javac -Xlint:all -d out Main.java && java -cp out Main
 * Optional: java -cp out Main hold   keeps the JVM alive after case A so you can run  jcmd <pid> Thread.print
 */
import java.lang.management.ManagementFactory;
import java.lang.management.ThreadInfo;
import java.lang.management.ThreadMXBean;
import java.util.Random;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

public class Main {
    /** A parking floor. {@code cars} is guarded by the floor's own monitor (synchronized (floor)). */
    static final class Floor {
        final int id;
        int cars;
        Floor(int id, int cars) { this.id = id; this.cars = cars; }
    }

    /** BROKEN: locks {@code from} then {@code to}. The lock order depends on the caller's argument order. */
    static void moveCarNaive(Floor from, Floor to, Runnable betweenLocks) {
        synchronized (from) {
            betweenLocks.run();
            synchronized (to) {
                from.cars--;
                to.cars++;
            }
        }
    }

    /** FIXED: always lock the lower floor id first, whatever the direction of the move. */
    static void moveCarOrdered(Floor from, Floor to, Runnable betweenLocks) {
        Floor first = from.id <= to.id ? from : to;
        Floor second = first == from ? to : from;
        synchronized (first) {
            betweenLocks.run();
            synchronized (second) {
                from.cars--;
                to.cars++;
            }
        }
    }

    static final Runnable NO_GAP = () -> { };

    /** Both valets must hold their first lock before either goes on. Times out so the ORDERED version (where valet 2 is locked out) still finishes. */
    static Runnable stagedGap(CountDownLatch bothHoldFirst) {
        return () -> {
            bothHoldFirst.countDown();
            try { bothHoldFirst.await(500, TimeUnit.MILLISECONDS); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        };
    }

    static Thread daemon(String name, Runnable body) {
        Thread t = new Thread(body, name);
        t.setDaemon(true);
        t.start();
        return t;
    }

    /**
     * Asks the JVM which of {@code suspects} are in a deadlock cycle and prints who waits for what.
     * (Threads abandoned by earlier cases stay deadlocked, so we only look at the ones we ask about.)
     */
    static int reportDeadlock(ThreadMXBean mx, Thread... suspects) {
        long[] ids = mx.findDeadlockedThreads();
        if (ids == null) return 0;
        int count = 0;
        for (ThreadInfo info : mx.getThreadInfo(ids)) {
            for (Thread suspect : suspects) {
                if (suspect.getId() != info.getThreadId()) continue;
                count++;
                System.out.printf("    %-9s is %s, waiting for %s, which is held by %s%n",
                        info.getThreadName(), info.getThreadState(), info.getLockName(), info.getLockOwnerName());
            }
        }
        return count;
    }

    static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    public static void main(String[] args) throws Exception {
        ThreadMXBean mx = ManagementFactory.getThreadMXBean();

        // ---- A: staged, naive. Certain deadlock; detection asserted. ----
        Floor f1 = new Floor(1, 10), f2 = new Floor(2, 10);
        CountDownLatch bothHoldFirst = new CountDownLatch(2);
        CountDownLatch doneA = new CountDownLatch(2);
        Thread v1 = daemon("valet-1", () -> { moveCarNaive(f1, f2, stagedGap(bothHoldFirst)); doneA.countDown(); });
        Thread v2 = daemon("valet-2", () -> { moveCarNaive(f2, f1, stagedGap(bothHoldFirst)); doneA.countDown(); });
        boolean finished = doneA.await(2, TimeUnit.SECONDS);
        System.out.printf("A staged naive   : both valets finished within 2 s = %b%n", finished);
        int stuck = reportDeadlock(mx, v1, v2);
        check(!finished && stuck == 2, "staged naive run must deadlock both valets");
        System.out.println("                   JVM detected 2 deadlocked threads (asserted); they are abandoned as daemons");
        if (args.length > 0 && args[0].equals("hold")) {
            System.out.println("                   holding for 60 s: run  jcmd <pid> Thread.print  (pid " + ProcessHandle.current().pid() + ")");
            Thread.sleep(60_000);
        }

        // ---- B: natural, naive. Reported only. ----
        Floor g1 = new Floor(1, 1_000_000), g2 = new Floor(2, 1_000_000);
        AtomicLong movesDone = new AtomicLong();            // atomics are Concurrency 3; here it is only a progress meter
        int movesPerValet = 1_000_000;
        CountDownLatch doneB = new CountDownLatch(2);
        Thread v3 = daemon("valet-3", () -> { for (int i = 0; i < movesPerValet; i++) { moveCarNaive(g1, g2, NO_GAP); movesDone.incrementAndGet(); } doneB.countDown(); });
        Thread v4 = daemon("valet-4", () -> { for (int i = 0; i < movesPerValet; i++) { moveCarNaive(g2, g1, NO_GAP); movesDone.incrementAndGet(); } doneB.countDown(); });
        boolean finishedB = doneB.await(3, TimeUnit.SECONDS);
        System.out.printf("B natural naive  : 2 valets x %d opposite moves, finished within 3 s = %b, moves completed = %d%n",
                movesPerValet, finishedB, movesDone.get());
        if (!finishedB) {
            System.out.printf("                   deadlocked threads found among valet-3/4: %d%n", reportDeadlock(mx, v3, v4));
        } else {
            System.out.println("                   (no deadlock this time: it needs the two valets to collide, which is not guaranteed)");
        }

        // ---- C: staged, ordered. Same staging; must complete. ----
        Floor h1 = new Floor(1, 10), h2 = new Floor(2, 10);
        CountDownLatch bothHoldFirstC = new CountDownLatch(2);
        CountDownLatch doneC = new CountDownLatch(2);
        Thread v5 = daemon("valet-5", () -> { moveCarOrdered(h1, h2, stagedGap(bothHoldFirstC)); doneC.countDown(); });
        Thread v6 = daemon("valet-6", () -> { moveCarOrdered(h2, h1, stagedGap(bothHoldFirstC)); doneC.countDown(); });
        boolean finishedC = doneC.await(5, TimeUnit.SECONDS);
        int stuckC = reportDeadlock(mx, v5, v6);
        System.out.printf("C staged ordered : both valets finished = %b, deadlocked among valet-5/6 = %d (asserted true, 0)%n", finishedC, stuckC);
        check(finishedC && stuckC == 0, "ordered moves must finish");
        check(h1.cars == 10 && h2.cars == 10, "one car each way must leave counts unchanged");

        // ---- D: stress, ordered. ----
        int floors = 6, valets = 4, movesEach = 200_000, startCars = 1_000;
        Floor[] building = new Floor[floors];
        for (int i = 0; i < floors; i++) building[i] = new Floor(i, startCars);
        CountDownLatch doneD = new CountDownLatch(valets);
        for (int v = 0; v < valets; v++) {
            final Random rnd = new Random(v);
            daemon("valet-D" + v, () -> {
                for (int i = 0; i < movesEach; i++) {
                    Floor from = building[rnd.nextInt(floors)], to = building[rnd.nextInt(floors)];
                    moveCarOrdered(from, to, NO_GAP);        // from == to is fine: synchronized is reentrant
                }
                doneD.countDown();
            });
        }
        boolean finishedD = doneD.await(20, TimeUnit.SECONDS);
        check(finishedD, "stress: ordered locking must not hang");
        int total = 0;
        for (Floor f : building) total += f.cars;                // safe to read: await() happens-after each countDown()
        System.out.printf("D stress ordered : %d valets x %d random moves finished, total cars %d (expected %d) (asserted)%n",
                valets, movesEach, total, floors * startCars);
        check(total == floors * startCars, "cars were created or destroyed");

        System.out.println("04_deadlock: asserted cases (A, C, D) passed");
    }
}
