/*
 * Problem: ../../../problems/03_rate_limiter.md   (main idea: INTERFACE)
 *
 * WRONG FIRST DESIGN
 *   allow(clientId) calls System.nanoTime() / Instant.now() directly.
 *
 * WHY IT HURTS
 *   To test "the request at t=0 has left the window at t=10" you must sleep 10
 *   real seconds. Tests are slow and flaky, and you cannot replay a production
 *   log through the limiter at all.
 *
 * THE FIX
 *   Time is a dependency, not a fact. The limiter asks a Clock, and Clock is an
 *   interface: SystemClock in production, FakeClock in tests. Nothing in the
 *   limiter changed to make it testable; it only stopped reaching out to the world.
 *
 * FOLLOW-UP (token bucket): write TokenBucket with the same allow(clientId) and
 *   the same injected Clock. Callers then depend on "something with allow()",
 *   which is another interface; omitted here to keep the file short.
 *
 * Run:  javac Main.java && java Main
 */
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.Map;

interface Clock {
    /** Seconds from any fixed origin; only differences matter. */
    double now();
}

class SystemClock implements Clock {
    public double now() { return System.nanoTime() / 1e9; }
}

class FakeClock implements Clock {
    private double t;

    FakeClock(double start) { this.t = start; }

    public double now() { return t; }
    void set(double t) { this.t = t; }
    void advance(double seconds) { t += seconds; }
}

/** Sliding-window log: at most maxRequests accepted requests in any (t - window, t]. */
class RateLimiter {
    private final int maxRequests;
    private final double windowSeconds;
    private final Clock clock;
    private final Map<String, Deque<Double>> accepted = new HashMap<>();

    RateLimiter(int maxRequests, double windowSeconds, Clock clock) {
        this.maxRequests = maxRequests;
        this.windowSeconds = windowSeconds;
        this.clock = clock;
    }

    boolean allow(String clientId) {
        double now = clock.now();
        Deque<Double> log = accepted.computeIfAbsent(clientId, c -> new ArrayDeque<>());
        while (!log.isEmpty() && log.peekFirst() <= now - windowSeconds) log.pollFirst();
        if (log.size() >= maxRequests) return false;      // rejected requests do not count
        log.addLast(now);
        return true;
    }
}

public class Main {
    static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    public static void main(String[] args) {
        FakeClock clock = new FakeClock(0);
        RateLimiter limiter = new RateLimiter(3, 10, clock);

        long started = System.nanoTime();
        clock.set(0);  check(limiter.allow("a"), "t=0");
        clock.set(1);  check(limiter.allow("a"), "t=1");
        clock.set(2);  check(limiter.allow("a"), "t=2");
        clock.set(3);  check(!limiter.allow("a"), "t=3 rejected");
        clock.set(9);  check(!limiter.allow("a"), "t=9 rejected");
        clock.set(10); check(limiter.allow("a"), "t=10: the request at t=0 left the window");
        check(limiter.allow("b"), "clients are independent");

        clock.set(1000);
        for (int i = 0; i < 3; i++) check(limiter.allow("c"), "burst");
        check(!limiter.allow("c"), "burst over the limit");
        check((System.nanoTime() - started) / 1e9 < 0.1, "no sleeping anywhere");

        System.out.println("03_rate_limiter: all checks passed");
    }
}
