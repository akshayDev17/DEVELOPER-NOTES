/*
 * Visibility: one thread's write is not guaranteed to be seen by another thread.
 *
 * A "gate monitor" thread spins until the lot is told to close. The main thread closes it after 200 ms.
 *
 *   1. volatile flag               Guaranteed to stop. Asserted.
 *   2. volatile flag publishes data   Everything written BEFORE the volatile write is visible AFTER the volatile read
 *                                     (a happens-before edge). Asserted over many rounds.
 *   3. plain flag + Thread.sleep   Usually stops on HotSpot, but the Java Memory Model does not promise it. Reported.
 *   4. plain flag, tight loop      May never stop: the JIT is allowed to read the flag once and reuse it. Reported only.
 *                                  Run LAST because the spinning worker cannot be stopped (it is a daemon thread).
 *
 * Whether case 4 hangs depends on the JIT, so it is NOT asserted. Compare:
 *     java -cp out Main            (JIT on, the default)
 *     java -Xint -cp out Main      (interpreter only: the same code re-reads the field every time)
 *
 * Run:  javac -Xlint:all -d out Main.java && java -cp out Main
 */
public class Main {
    static final long CLOSE_AFTER_MS = 200;
    static final long GIVE_UP_AFTER_MS = 2_000;

    static volatile boolean volatileClosed;
    static boolean plainClosed;                       // NOT volatile: that is the point

    static volatile boolean ready;                    // publishes `data`
    static int data;                                  // plain field, made visible by the volatile write to `ready`

    /** Starts a daemon spinner, closes the lot after CLOSE_AFTER_MS, waits up to GIVE_UP_AFTER_MS. True if the spinner exited. */
    static boolean closeAndWait(Runnable spinner, Runnable close) throws InterruptedException {
        Thread worker = new Thread(spinner, "gate-monitor");
        worker.setDaemon(true);                       // so a stuck spinner cannot keep the JVM alive
        worker.start();
        Thread.sleep(CLOSE_AFTER_MS);
        close.run();
        worker.join(GIVE_UP_AFTER_MS);
        return !worker.isAlive();
    }

    static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    public static void main(String[] args) throws InterruptedException {
        // 1. volatile flag: guaranteed visible.
        long[] spins = new long[1];
        boolean stopped = closeAndWait(
                () -> { long n = 0; while (!volatileClosed) n++; spins[0] = n; },
                () -> volatileClosed = true);
        System.out.printf("1 volatile flag          : spinner stopped = %b (asserted true)%n", stopped);
        check(stopped, "volatile flag must become visible");

        // 2. volatile as a publication edge: the reader must see data == 42 every time.
        int rounds = 200;
        for (int i = 0; i < rounds; i++) {
            ready = false;
            data = 0;
            int[] seen = new int[1];
            Thread reader = new Thread(() -> {
                while (!ready) Thread.onSpinWait();   // volatile read
                seen[0] = data;                       // plain read, ordered after the volatile read
            });
            reader.start();
            data = 42;                                // plain write ...
            ready = true;                             // ... published by this volatile write
            reader.join();
            check(seen[0] == 42, "reader saw stale data in round " + i);
        }
        System.out.printf("2 volatile publishes data: reader saw 42 in all %d rounds (asserted)%n", rounds);

        // 3. plain flag with a sleep in the loop: reported, not asserted.
        boolean stoppedWithSleep = closeAndWait(
                () -> { while (!plainClosed) { try { Thread.sleep(1); } catch (InterruptedException e) { return; } } },
                () -> plainClosed = true);
        System.out.printf("3 plain flag + sleep(1)  : spinner stopped = %b (observed; the JMM does not promise it)%n", stoppedWithSleep);

        // 4. plain flag, tight loop: reported, not asserted. Use a second flag so case 3 cannot influence it.
        boolean stoppedTight = closeAndWait(
                () -> { long n = 0; while (!Tight.closed) n++; spins[0] = n; },
                () -> Tight.closed = true);
        System.out.printf("4 plain flag, tight loop : spinner stopped = %b (observed)%n", stoppedTight);
        if (stoppedTight) {
            System.out.println("  the visibility bug did NOT reproduce this time; whether it does depends on the JIT (try again without -Xint)");
        } else {
            System.out.printf("  REPRODUCED: the spinner never saw the write, still running after %d ms%n", GIVE_UP_AFTER_MS);
        }
        System.out.println("03_visibility: asserted cases (1, 2) passed");
    }

    /** Holder so case 4 has its own plain flag. */
    static final class Tight { static boolean closed; }
}
