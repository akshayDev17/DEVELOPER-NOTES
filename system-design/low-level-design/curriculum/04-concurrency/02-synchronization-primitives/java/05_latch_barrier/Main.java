/*
 * CountDownLatch: "wait until N things have happened", once. CyclicBarrier: "N threads wait for EACH OTHER", repeatedly.
 * Neither excludes anyone from anything; they only make threads wait for an event.
 *
 * Part A: sleeping and hoping is not waiting.
 * Part B: start gun + done latch, and what the latch guarantees about visibility of the workers' results.
 * Part C: a worker that dies before countDown() hangs the waiter; countDown() in finally plus a timeout fixes it.
 * Part D: a latch is one-shot.
 * Part E: CyclicBarrier: reusable rounds, and a broken barrier.
 *
 * "Before" sections PRINT what they observed and never assert that a race happened.
 *
 * Run:  javac -Xlint:all -d out Main.java && java -cp out Main
 */
import java.util.Arrays;
import java.util.concurrent.BrokenBarrierException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

final class Before {
    /** Starts the gates, sleeps "long enough", then reads how many finished. */
    static int finishedAfterSleeping(int gates, long gateMs, long sleepMs) throws InterruptedException {
        AtomicInteger finished = new AtomicInteger();
        for (int g = 0; g < gates; g++) {
            Thread t = new Thread(() -> {
                try { Thread.sleep(gateMs); } catch (InterruptedException e) { return; }
                finished.incrementAndGet();
            });
            t.setDaemon(true);
            t.start();
        }
        Thread.sleep(sleepMs);                       // "that should be enough"
        return finished.get();
    }
}

final class After {
    /**
     * Gate threads wait for the start gun, do their work, and ALWAYS count down.
     * Returns tickets issued per gate. `crashOnGate` (or -1) makes that gate throw before finishing.
     */
    static class Gates {
        final int gates;
        final long[] issued;                          // plain array: no volatile, no lock; the latch is the guarantee
        final CountDownLatch startGun = new CountDownLatch(1);
        final CountDownLatch allDone;
        final AtomicBoolean gunFired = new AtomicBoolean();
        final AtomicInteger startedEarly = new AtomicInteger();
        final AtomicInteger crashed = new AtomicInteger();

        Gates(int gates) {
            this.gates = gates;
            this.issued = new long[gates];
            this.allDone = new CountDownLatch(gates);
        }

        void start(int crashOnGate, boolean countDownInFinally) {
            for (int g = 0; g < gates; g++) {
                int id = g;
                Thread t = new Thread(() -> {
                    try {
                        startGun.await();
                        if (!gunFired.get()) startedEarly.incrementAndGet();
                        if (id == crashOnGate) throw new IllegalStateException("gate " + id + " lost power");
                        issued[id] = 100L * (id + 1);
                        if (!countDownInFinally) allDone.countDown();      // skipped when the line above throws
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    } catch (IllegalStateException e) {
                        crashed.incrementAndGet();
                    } finally {
                        if (countDownInFinally) allDone.countDown();
                    }
                });
                t.setDaemon(true);
                t.start();
            }
        }

        void fire() {
            gunFired.set(true);                       // set BEFORE counting down
            startGun.countDown();
        }

        long total() {
            long sum = 0;
            for (long v : issued) sum += v;
            return sum;
        }
    }
}

public class Main {
    static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    static void watchdog(int seconds) {
        Thread dog = new Thread(() -> {
            try { Thread.sleep(seconds * 1000L); } catch (InterruptedException e) { return; }
            System.err.println("WATCHDOG: example hung for " + seconds + " s, halting");
            Runtime.getRuntime().halt(2);
        });
        dog.setDaemon(true);
        dog.start();
    }

    static Thread daemon(Runnable body) {
        Thread t = new Thread(body);
        t.setDaemon(true);
        return t;
    }

    static void join(Thread t) throws InterruptedException {
        t.join(10_000);
        check(!t.isAlive(), "thread did not finish within 10 s");
    }

    public static void main(String[] args) throws Exception {
        watchdog(60);

        // ---- Part A: sleep and hope ---------------------------------------------------------------
        int early = Before.finishedAfterSleeping(4, 150, 20);
        System.out.println("A before: report printed after sleep(20) while gates take 150 ms -> " + early
                + " of 4 had finished   (timing-dependent, observed this run, not asserted)");

        // ---- Part B: start gun and done latch -----------------------------------------------------
        After.Gates ok = new After.Gates(4);
        ok.start(-1, true);
        ok.fire();
        check(ok.allDone.await(5, TimeUnit.SECONDS), "all four gates finished in time");   // always check the boolean
        check(ok.total() == 100 + 200 + 300 + 400, "the plain array holds every worker's write: countDown happens-before await");
        check(ok.startedEarly.get() == 0, "nobody left before the gun");
        System.out.println("B: start gun released all gates together; after await the report sees all four results (total "
                + ok.total() + ")");

        // ---- Part C: the worker that never counts down --------------------------------------------
        After.Gates leaky = new After.Gates(4);
        leaky.start(2, false);                         // gate 2 throws before its countDown()
        leaky.fire();
        check(!leaky.allDone.await(300, TimeUnit.MILLISECONDS), "countDown skipped on one path: the latch never opens");
        long patience = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (leaky.allDone.getCount() > 1 && System.nanoTime() < patience) Thread.sleep(1);   // let the 3 healthy gates finish
        check(leaky.allDone.getCount() == 1, "exactly the crashed gate's count is missing");
        System.out.println("C before: one gate crashed before countDown -> await(300 ms) returned false, count stuck at "
                + leaky.allDone.getCount() + " (a bare await() would hang forever)");

        After.Gates sound = new After.Gates(4);
        sound.start(2, true);                          // same crash, countDown in finally
        sound.fire();
        check(sound.allDone.await(5, TimeUnit.SECONDS), "countDown in finally: the latch opens even though a gate crashed");
        check(sound.crashed.get() == 1, "and the crash is still visible to the caller");
        System.out.println("C after:  countDown in finally -> the latch opened, crash recorded separately (crashed=" + sound.crashed.get() + ")");

        // ---- Part D: one-shot ---------------------------------------------------------------------
        CountDownLatch once = new CountDownLatch(2);
        once.countDown();
        once.countDown();
        once.countDown();                              // extra: silently ignored
        check(once.getCount() == 0, "the count never goes below zero");
        check(once.await(1, TimeUnit.MILLISECONDS), "an open latch lets every future await() straight through");
        check(Arrays.stream(CountDownLatch.class.getMethods()).noneMatch(m -> m.getName().equals("reset")),
                "there is no reset(): a latch cannot be re-armed");
        System.out.println("D: extra countDown() is a no-op, an open latch stays open, and the API has no reset()");

        // ---- Part E: CyclicBarrier ----------------------------------------------------------------
        int parties = 3, rounds = 3;
        AtomicInteger barrierActions = new AtomicInteger();
        AtomicInteger[] arrived = new AtomicInteger[rounds];
        for (int r = 0; r < rounds; r++) arrived[r] = new AtomicInteger();
        AtomicInteger violations = new AtomicInteger();
        CyclicBarrier barrier = new CyclicBarrier(parties, barrierActions::incrementAndGet);   // runs once per round
        Thread[] pool = new Thread[parties];
        for (int p = 0; p < parties; p++) {
            pool[p] = daemon(() -> {
                try {
                    for (int r = 0; r < rounds; r++) {
                        arrived[r].incrementAndGet();
                        barrier.await(5, TimeUnit.SECONDS);
                        if (arrived[r].get() != parties) violations.incrementAndGet();   // passed before everyone arrived?
                    }
                } catch (InterruptedException | BrokenBarrierException | TimeoutException e) {
                    violations.incrementAndGet();
                }
            });
            pool[p].start();
        }
        for (Thread t : pool) join(t);
        check(violations.get() == 0, "no thread passed a round before all " + parties + " arrived");
        check(barrierActions.get() == rounds, "the barrier action ran once per round");
        check(!barrier.isBroken(), "healthy barrier");
        System.out.println("E: " + parties + " threads x " + rounds + " rounds on ONE barrier; nobody ran ahead; barrier action ran "
                + barrierActions.get() + " times");

        CyclicBarrier fragile = new CyclicBarrier(3);                 // three parties expected, only two show up
        AtomicBoolean timedOut = new AtomicBoolean();
        AtomicBoolean sawBroken = new AtomicBoolean();
        Thread impatient = daemon(() -> {
            try { fragile.await(100, TimeUnit.MILLISECONDS); }
            catch (TimeoutException e) { timedOut.set(true); }
            catch (InterruptedException | BrokenBarrierException e) { /* not expected */ }
        });
        Thread patient = daemon(() -> {
            try { fragile.await(5, TimeUnit.SECONDS); }
            catch (BrokenBarrierException e) { sawBroken.set(true); }
            catch (InterruptedException | TimeoutException e) { /* not expected */ }
        });
        impatient.start();
        patient.start();
        join(impatient);
        join(patient);
        check(timedOut.get(), "the impatient party timed out");
        check(sawBroken.get(), "its timeout broke the barrier for the patient party too");
        check(fragile.isBroken(), "the barrier is broken until reset()");
        System.out.println("E: one party timing out broke the barrier for every other party (BrokenBarrierException)");

        System.out.println("05_latch_barrier: all checks passed");
    }
}
