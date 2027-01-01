/*
 * Collections.synchronizedMap vs ConcurrentHashMap.
 *
 *   synchronizedMap : ONE lock (the wrapper itself) around every call. Iterating needs the same lock, taken by you.
 *   ConcurrentHashMap: no map-wide lock. Reads do not lock; writes lock only a small part of the table.
 *                      Iterators never throw ConcurrentModificationException.
 *
 * "Before" parts are races: they REPORT what this run observed. Numbers vary, and a run may show 0.
 * "After" parts and the lock-identity checks are ASSERTED: they hold on every run.
 * Part D is a crude throughput comparison (no JMH, no assertion): read it for its shape, not its magnitude.
 *
 * Run:  javac -Xlint:all -d out Main.java && java -cp out Main
 */
import java.util.ArrayList;
import java.util.Collections;
import java.util.ConcurrentModificationException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.SplittableRandom;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicIntegerArray;
import java.util.concurrent.atomic.LongAdder;

public class Main {
    static final int SPOTS = 1_000;

    static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    static Thread daemon(Runnable body) {
        Thread t = new Thread(body);
        t.setDaemon(true);   // a stuck thread can never keep the JVM alive
        return t;
    }

    static Map<Integer, String> prefilled(Map<Integer, String> map) {
        for (int spot = 0; spot < SPOTS; spot++) map.put(spot, "ticket-" + spot);
        return map;
    }

    // ---------------------------------------------------------------- A: iterating while another thread writes

    enum Iterate { NO_LOCK, LOCK_THE_LOOP, COPY_UNDER_LOCK }

    /** One writer churns keys (all writes go through the map's own methods); one reader iterates. */
    static int[] iterateWhileWriting(Map<Integer, String> map, Iterate how, long millis) throws Exception {
        AtomicBoolean stop = new AtomicBoolean();
        Thread writer = daemon(() -> {
            for (int i = 0; !stop.get(); i++) {
                map.put(SPOTS + (i % 500), "x");
                map.remove(SPOTS + ((i + 250) % 500));
            }
        });
        int cme = 0, otherFailures = 0, passes = 0;
        writer.start();
        long end = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(millis);
        while (System.nanoTime() < end) {
            try {
                switch (how) {
                    case NO_LOCK -> { for (Map.Entry<Integer, String> e : map.entrySet()) e.getKey(); }
                    case LOCK_THE_LOOP -> { synchronized (map) { for (Map.Entry<Integer, String> e : map.entrySet()) e.getKey(); } }
                    case COPY_UNDER_LOCK -> {
                        Map<Integer, String> copy;
                        synchronized (map) { copy = new HashMap<>(map); }        // the lock is held only for the copy
                        for (Map.Entry<Integer, String> e : copy.entrySet()) e.getKey();
                    }
                }
                passes++;
            } catch (ConcurrentModificationException e) {
                cme++;
            } catch (RuntimeException e) {
                otherFailures++;
            }
        }
        stop.set(true);
        writer.join(5000);
        check(!writer.isAlive(), "writer must stop");
        return new int[] {passes, cme, otherFailures};
    }

    // ---------------------------------------------------------------- B: whose lock is it?

    /** True if another thread's put() finished while this thread held synchronized(map). */
    static boolean putCompletesWhileLockHeld(Map<String, String> map) throws Exception {
        CountDownLatch holding = new CountDownLatch(1), release = new CountDownLatch(1);
        Thread holder = daemon(() -> {
            synchronized (map) {
                holding.countDown();
                try { release.await(10, TimeUnit.SECONDS); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
            }
        });
        holder.start();
        check(holding.await(5, TimeUnit.SECONDS), "holder must get the lock");
        Thread putter = daemon(() -> map.put("S1", "ticket"));
        putter.start();
        putter.join(300);
        boolean completedWhileHeld = !putter.isAlive();
        release.countDown();
        putter.join(5000);
        holder.join(5000);
        check(!putter.isAlive() && !holder.isAlive(), "both threads must finish once the lock is released");
        return completedWhileHeld;
    }

    // ---------------------------------------------------------------- C: compound operations on a synchronizedMap

    interface Claim { boolean tryClaim(Map<String, Integer> spotToTicket, String spot, int ticket); }

    /** Four gates race for each spot. Returns how many spots got more than one winner. */
    static int doubleClaims(Claim claim, int rounds) throws Exception {
        int gates = 4;
        Map<String, Integer> spotToTicket = Collections.synchronizedMap(new HashMap<>());
        AtomicIntegerArray winners = new AtomicIntegerArray(rounds);
        AtomicInteger arrived = new AtomicInteger();
        ExecutorService pool = Executors.newFixedThreadPool(gates, r -> daemon(r));
        try {
            List<Future<Void>> futures = new ArrayList<>();
            for (int g = 0; g < gates; g++) {
                final int gate = g;
                Callable<Void> task = () -> {
                    for (int r = 0; r < rounds; r++) {
                        arrived.incrementAndGet();
                        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
                        while (arrived.get() < (r + 1) * gates) {
                            if (System.nanoTime() > deadline) throw new IllegalStateException("start line timed out");
                            Thread.onSpinWait();
                        }
                        if (claim.tryClaim(spotToTicket, "S" + r, gate)) winners.incrementAndGet(r);
                    }
                    return null;
                };
                futures.add(pool.submit(task));
            }
            for (Future<Void> f : futures) f.get(60, TimeUnit.SECONDS);
        } finally {
            pool.shutdownNow();
        }
        int doubled = 0;
        for (int r = 0; r < rounds; r++) if (winners.get(r) > 1) doubled++;
        return doubled;
    }

    // ---------------------------------------------------------------- D: crude read-heavy throughput

    static double millionOpsPerSecond(Map<Integer, String> map, int threads, long millis) throws Exception {
        prefilled(map);
        AtomicBoolean stop = new AtomicBoolean();
        LongAdder ops = new LongAdder();
        List<Thread> workers = new ArrayList<>();
        for (int t = 0; t < threads; t++) {
            final int seed = t;
            Thread worker = daemon(() -> {
                SplittableRandom random = new SplittableRandom(seed);
                long mine = 0, misses = 0;
                while (!stop.get()) {
                    int spot = random.nextInt(SPOTS);
                    if (random.nextInt(100) < 5) map.put(spot, "ticket");          // 5% writes
                    else if (map.get(spot) == null) misses++;                       // 95% reads; use the result
                    mine++;
                }
                ops.add(mine);
                if (misses < 0) throw new IllegalStateException();                 // keeps 'misses' observable
            });
            workers.add(worker);
            worker.start();
        }
        Thread.sleep(millis);
        stop.set(true);
        for (Thread w : workers) w.join(5000);
        return ops.sum() / (millis / 1000.0) / 1e6;
    }

    public static void main(String[] args) throws Exception {
        // ---- A: iteration
        int[] unlocked = iterateWhileWriting(prefilled(Collections.synchronizedMap(new HashMap<>())), Iterate.NO_LOCK, 300);
        System.out.printf("A before: synchronizedMap, iterate WITHOUT the lock: %d full passes, %d ConcurrentModificationException, %d other failures%n",
                unlocked[0], unlocked[1], unlocked[2]);

        int[] locked = iterateWhileWriting(prefilled(Collections.synchronizedMap(new HashMap<>())), Iterate.LOCK_THE_LOOP, 300);
        check(locked[1] == 0 && locked[2] == 0 && locked[0] > 0, "after: iterating inside synchronized(map) never fails");
        System.out.printf("A after:  synchronizedMap, iterate inside synchronized(map): %d passes, 0 failures (asserted)%n", locked[0]);

        int[] copied = iterateWhileWriting(prefilled(Collections.synchronizedMap(new HashMap<>())), Iterate.COPY_UNDER_LOCK, 300);
        check(copied[1] == 0 && copied[2] == 0 && copied[0] > 0, "after: copying under the lock, then iterating the copy, never fails");
        System.out.printf("A after:  synchronizedMap, copy under the lock then iterate the copy: %d passes, 0 failures (asserted)%n", copied[0]);

        int[] concurrent = iterateWhileWriting(prefilled(new ConcurrentHashMap<>()), Iterate.NO_LOCK, 300);
        check(concurrent[1] == 0 && concurrent[2] == 0 && concurrent[0] > 0, "ConcurrentHashMap iterators never throw ConcurrentModificationException");
        System.out.printf("A after:  ConcurrentHashMap, no lock at all: %d passes, 0 failures (asserted)%n", concurrent[0]);

        // ---- B: lock identity
        boolean syncPutFinished = putCompletesWhileLockHeld(Collections.synchronizedMap(new HashMap<>()));
        boolean chmPutFinished = putCompletesWhileLockHeld(new ConcurrentHashMap<>());
        check(!syncPutFinished, "synchronizedMap: the wrapper IS the lock, so put() waits for synchronized(map)");
        check(chmPutFinished, "ConcurrentHashMap: no map-wide lock, so synchronized(map) excludes nobody");
        System.out.printf("B: while one thread holds synchronized(map): synchronizedMap put finished=%b, ConcurrentHashMap put finished=%b (asserted)%n",
                syncPutFinished, chmPutFinished);

        // ---- C: compound operations on a synchronizedMap
        int rounds = Runtime.getRuntime().availableProcessors() > 4 ? 10_000 : 1_000;
        int brokenDoubles = doubleClaims((map, spot, ticket) -> {
            if (!map.containsKey(spot)) { map.put(spot, ticket); return true; }   // check, then act
            return false;
        }, rounds);
        System.out.printf("C before: synchronizedMap, containsKey then put: %d of %d spots double-claimed%n", brokenDoubles, rounds);
        check(doubleClaims((map, spot, ticket) -> map.putIfAbsent(spot, ticket) == null, rounds) == 0,
                "synchronizedMap.putIfAbsent runs under the wrapper's lock");
        check(doubleClaims((map, spot, ticket) -> {
            synchronized (map) {                                                    // client-side locking
                if (!map.containsKey(spot)) { map.put(spot, ticket); return true; }
                return false;
            }
        }, rounds) == 0, "synchronized(map) around the pair works because every writer uses the same lock");
        System.out.println("C after:  putIfAbsent and synchronized(map){check; put} both give 0 double claims (asserted)");

        // ---- null handling differs
        Map<Integer, String> synced = Collections.synchronizedMap(new HashMap<>());
        synced.put(1, null);   // allowed: get(1) == null is now ambiguous (absent, or present with null?)
        boolean npe = false;
        try { new ConcurrentHashMap<Integer, String>().put(1, null); } catch (NullPointerException e) { npe = true; }
        check(npe, "ConcurrentHashMap rejects null values, so get() == null always means absent");
        System.out.println("N: ConcurrentHashMap.put(k, null) throws NullPointerException; synchronizedMap(HashMap) accepts it (asserted)");

        // ---- D: crude throughput, observed only
        int threads = Math.min(8, Runtime.getRuntime().availableProcessors());
        millionOpsPerSecond(Collections.synchronizedMap(new HashMap<>()), threads, 200);   // warm-up, discarded
        millionOpsPerSecond(new ConcurrentHashMap<>(), threads, 200);
        double syncRate = millionOpsPerSecond(Collections.synchronizedMap(new HashMap<>()), threads, 400);
        double chmRate = millionOpsPerSecond(new ConcurrentHashMap<>(), threads, 400);
        System.out.printf("D: %d threads, 95%% get / 5%% put, %d keys: synchronizedMap %.1f M ops/s, ConcurrentHashMap %.1f M ops/s (observed, not asserted)%n",
                threads, SPOTS, syncRate, chmRate);

        System.out.println("02_synchronized_vs_concurrent: all checks passed");
        System.exit(0);
    }
}
