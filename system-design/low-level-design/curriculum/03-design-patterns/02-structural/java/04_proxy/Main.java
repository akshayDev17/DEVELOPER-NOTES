/*
 * PROXY: a stand-in with the SAME interface as the real object that controls ACCESS to it:
 * when it is created (virtual), who may call it (protection), where it lives (remote),
 * whether a call is needed at all (caching). Unlike a decorator, it may decline to forward.
 *
 * Four proxies over small parking-lot interfaces, composed where that is natural:
 *   Virtual     LazyFloorMap       builds the expensive RealFloorMap on first use, once, even under 8 threads
 *   Protection  ProtectedSpotAdmin only an ATTENDANT may force-release a spot
 *   Remote      RemoteRateCard     talks to a tariff service (a real HTTP server on 127.0.0.1, started inside this program)
 *   Caching     CachingRateCard    wraps the remote proxy; failures are not cached; staleness is shown
 * Also: a naive lazy proxy that builds twice when two threads arrive together (made deterministic with a latch).
 * Then a java.lang.reflect.Proxy and the one thing no wrapper can see: the real object calling itself.
 *
 * Run:  javac -Xlint:all -d out Main.java && java -cp out Main
 */
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

// ---------- Virtual proxy ----------
interface FloorMap { String render(); }

class RealFloorMap implements FloorMap {
    static final AtomicInteger constructed = new AtomicInteger();

    RealFloorMap() { constructed.incrementAndGet(); }   // imagine: load a 40 MB floor plan

    public String render() { return "floor plan"; }
}

class LazyFloorMap implements FloorMap {
    private final Supplier<FloorMap> factory;
    private FloorMap real;   // guarded by "this"

    LazyFloorMap(Supplier<FloorMap> factory) { this.factory = factory; }

    public synchronized String render() {
        if (real == null) real = factory.get();   // without the lock, two threads can both see null and both build
        return real.render();
    }
}

/** The tempting version: check-then-act with no lock. */
class NaiveLazyFloorMap implements FloorMap {
    private final Supplier<FloorMap> factory;
    private FloorMap real;

    NaiveLazyFloorMap(Supplier<FloorMap> factory) { this.factory = factory; }

    public String render() {
        if (real == null) real = factory.get();   // two threads can both pass this check
        return real.render();
    }
}

// ---------- Protection proxy ----------
enum Role { DRIVER, ATTENDANT }

interface SpotAdmin { void forceRelease(String spotId); }

class RealSpotAdmin implements SpotAdmin {
    final List<String> released = new ArrayList<>();

    public void forceRelease(String spotId) { released.add(spotId); }
}

class ProtectedSpotAdmin implements SpotAdmin {
    private final SpotAdmin real;
    private final Role caller;

    ProtectedSpotAdmin(SpotAdmin real, Role caller) { this.real = real; this.caller = caller; }

    public void forceRelease(String spotId) {
        if (caller != Role.ATTENDANT) throw new SecurityException(caller + " may not force-release " + spotId);   // does NOT forward
        real.forceRelease(spotId);
    }
}

// ---------- Remote proxy + caching proxy ----------
interface RateCard { long ratePerHour(String vehicleType); }

class RateUnavailableException extends RuntimeException {
    private static final long serialVersionUID = 1L;

    RateUnavailableException(String message, Throwable cause) { super(message, cause); }
}

/** The caller sees a RateCard. The network is hidden; its FAILURE and LATENCY are not, so there is a timeout and a named exception. */
class RemoteRateCard implements RateCard {
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();
    private final URI base;

    RemoteRateCard(URI base) { this.base = base; }

    public long ratePerHour(String vehicleType) {
        HttpRequest req = HttpRequest.newBuilder(base.resolve("/rate?type=" + vehicleType)).timeout(Duration.ofSeconds(2)).GET().build();
        try {
            HttpResponse<String> res = http.send(req, HttpResponse.BodyHandlers.ofString());
            if (res.statusCode() != 200) throw new RateUnavailableException("tariff service answered " + res.statusCode(), null);
            return Long.parseLong(res.body().trim());
        } catch (IOException e) {
            throw new RateUnavailableException("tariff service unreachable", e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new RateUnavailableException("interrupted", e);
        }
    }
}

class CachingRateCard implements RateCard {
    private final RateCard inner;
    private final Map<String, Long> cache = new ConcurrentHashMap<>();

    CachingRateCard(RateCard inner) { this.inner = inner; }

    public long ratePerHour(String vehicleType) {
        Long hit = cache.get(vehicleType);
        if (hit != null) return hit;                    // does NOT forward
        long rate = inner.ratePerHour(vehicleType);     // an exception propagates here, so a failure is never stored
        cache.put(vehicleType, rate);
        return rate;
    }
}

// ---------- the real object calling itself ----------
interface Tariff {
    long weekday();

    long weekdayWithTax();
}

class RealTariff implements Tariff {
    public long weekday() { return 400; }

    public long weekdayWithTax() { return weekday() * 110 / 100; }   // calls THIS.weekday(), not the proxy
}

public class Main {
    static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    /** Two threads render() at once; the factory holds each caller until both are inside it (or 300 ms pass). Returns how many objects were built. */
    static int buildsUnderTwoThreads(java.util.function.Function<Supplier<FloorMap>, FloorMap> proxyFor) throws Exception {
        AtomicInteger built = new AtomicInteger();
        CountDownLatch bothInside = new CountDownLatch(2);
        FloorMap proxy = proxyFor.apply(() -> {
            built.incrementAndGet();
            bothInside.countDown();
            try {
                bothInside.await(300, TimeUnit.MILLISECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return () -> "floor plan";
        });
        ExecutorService two = Executors.newFixedThreadPool(2);
        two.invokeAll(List.<Callable<String>>of(proxy::render, proxy::render));
        two.shutdown();
        return built.get();
    }

    public static void main(String[] args) throws Exception {
        // ---- Virtual ----
        FloorMap lazy = new LazyFloorMap(RealFloorMap::new);
        check(RealFloorMap.constructed.get() == 0, "virtual: nothing built yet");
        ExecutorService pool = Executors.newFixedThreadPool(8);
        List<Callable<String>> calls = new ArrayList<>();
        for (int i = 0; i < 8; i++) calls.add(lazy::render);
        pool.invokeAll(calls);
        pool.shutdown();
        check(RealFloorMap.constructed.get() == 1, "virtual: built exactly once under 8 threads");

        // Make the race deterministic: each factory call waits (briefly) for a second caller to be inside the factory too.
        check(buildsUnderTwoThreads(NaiveLazyFloorMap::new) == 2, "naive lazy proxy: both threads built the object");
        check(buildsUnderTwoThreads(LazyFloorMap::new) == 1, "synchronized lazy proxy: built once");

        // ---- Protection ----
        RealSpotAdmin real = new RealSpotAdmin();
        new ProtectedSpotAdmin(real, Role.ATTENDANT).forceRelease("S7");
        check(real.released.equals(List.of("S7")), "protection: attendant allowed");
        try {
            new ProtectedSpotAdmin(real, Role.DRIVER).forceRelease("S8");
            throw new AssertionError("driver must be denied");
        } catch (SecurityException expected) {
            check(real.released.equals(List.of("S7")), "protection: the real object was never reached");
        }
        real.forceRelease("S9");   // whoever holds the raw reference bypasses the proxy
        check(real.released.contains("S9"), "protection is only as strong as who can reach the real object");

        // ---- Remote + caching, against a real HTTP server on loopback ----
        AtomicInteger requests = new AtomicInteger();
        AtomicInteger carRate = new AtomicInteger(400);
        HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/rate", exchange -> {
            requests.incrementAndGet();
            String type = exchange.getRequestURI().getQuery();
            byte[] body;
            int status = 200;
            if ("type=CAR".equals(type)) body = String.valueOf(carRate.get()).getBytes(StandardCharsets.UTF_8);
            else if ("type=BIKE".equals(type)) body = "150".getBytes(StandardCharsets.UTF_8);
            else { status = 404; body = new byte[0]; }
            exchange.sendResponseHeaders(status, status == 200 ? body.length : -1);
            if (status == 200) try (OutputStream os = exchange.getResponseBody()) { os.write(body); }
            exchange.close();
        });
        server.start();
        URI base = URI.create("http://127.0.0.1:" + server.getAddress().getPort());

        RateCard remote = new RemoteRateCard(base);
        check(remote.ratePerHour("CAR") == 400, "remote: the caller used a RateCard and got a number over HTTP");
        check(requests.get() == 1, "remote: one request");

        RateCard cached = new CachingRateCard(remote);
        check(cached.ratePerHour("CAR") == 400 && cached.ratePerHour("CAR") == 400 && cached.ratePerHour("CAR") == 400, "caching: same answer");
        check(requests.get() == 2, "caching: three lookups cost one request (2 in total with the one above)");

        try {
            cached.ratePerHour("TRUCK");
            throw new AssertionError("unknown type must fail");
        } catch (RateUnavailableException expected) {
            check(expected.getMessage().contains("404"), "remote: a 404 became a named exception");
        }
        int before = requests.get();
        try {
            cached.ratePerHour("TRUCK");
        } catch (RateUnavailableException expected) {
            check(requests.get() == before + 1, "caching: the failure was not cached, so the call went out again");
        }

        carRate.set(500);   // the tariff changed upstream
        check(cached.ratePerHour("CAR") == 400, "caching: STALE by design, there is no expiry");
        check(remote.ratePerHour("CAR") == 500, "remote: the source already says 500");

        server.stop(0);
        check(cached.ratePerHour("CAR") == 400, "caching: served from memory while the service is down");
        try {
            cached.ratePerHour("BIKE");
            throw new AssertionError("uncached type needs the network");
        } catch (RateUnavailableException expected) {
            check(expected.getCause() instanceof IOException, "remote: unreachable service surfaces as an exception the caller must handle");
        }

        // ---- A generic proxy, and what it cannot see ----
        List<String> seen = new ArrayList<>();
        Tariff proxied = (Tariff) Proxy.newProxyInstance(Tariff.class.getClassLoader(), new Class<?>[] {Tariff.class}, (p, method, a) -> {
            seen.add(method.getName());
            try {
                return method.invoke(new RealTariff(), a);
            } catch (InvocationTargetException e) {
                throw e.getCause();
            }
        });
        check(proxied.weekdayWithTax() == 440, "dynamic proxy forwards");
        check(seen.equals(List.of("weekdayWithTax")), "the real object's call to its own weekday() never passed through the proxy: " + seen);

        System.out.println("04_proxy: all checks passed");
    }
}
