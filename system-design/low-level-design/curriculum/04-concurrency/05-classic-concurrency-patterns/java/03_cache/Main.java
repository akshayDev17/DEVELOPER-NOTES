/*
 * Thread-safe in-memory cache: LRU with a lock.
 *
 * Part 1  LRU order and TTL, single-threaded, deterministic. ASSERTED, for both implementations.
 * Part 2  The "obvious" read-lock cache: REPORTED only (corruption is a timing outcome).
 * Part 3  The fixes under stress: single lock, hand-rolled list, 8 shards.
 *         ASSERTED: size never above capacity, every value matches its key, map and list agree.
 *         Throughput is REPORTED only.
 * Part 4  Stampede: get-then-load is a check-then-act race. Naive count REPORTED, fixed count ASSERTED.
 *
 * Run:  javac -Xlint:all -d out *.java && java -cp out Main
 */
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import java.util.function.IntConsumer;

public class Main {
    static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    static Thread daemon(String name, Runnable body) {
        Thread t = new Thread(body, name);
        t.setDaemon(true);
        return t;
    }

    /** The only legal value for a key, so any cross-key mix-up is detectable. */
    static int valueFor(int key) { return key * 31 + 7; }

    // ---------------------------------------------------------------- Part 1

    static void lruOrder(String name, Cache<String, Integer> c) {
        c.put("a", 1);
        c.put("b", 2);
        c.put("c", 3);
        check(c.keysOldestFirst().equals(List.of("a", "b", "c")), name + ": insertion order");
        check(c.get("a") == 1, name + ": hit");
        check(c.keysOldestFirst().equals(List.of("b", "c", "a")), name + ": a read makes a the most recent");
        c.put("d", 4);                                       // over capacity: b is the least recently used
        check(c.get("b") == null, name + ": b evicted");
        check(c.keysOldestFirst().equals(List.of("c", "a", "d")), name + ": order after eviction (a miss changes nothing)");
        c.put("c", 33);                                      // overwrite also refreshes
        check(c.keysOldestFirst().equals(List.of("a", "d", "c")), name + ": overwrite refreshes");
        check(c.get("c") == 33 && c.size() == 3, name + ": value updated, size at capacity");
    }

    static void ttl() {
        long[] now = {0};
        LinkedHashLru<String, String> c = new LinkedHashLru<>(2, 10, () -> now[0]);
        c.put("k", "v");
        now[0] = 9;
        check("v".equals(c.get("k")), "TTL: hit at t=9");
        now[0] = 10;
        check(c.get("k") == null, "TTL: expired at t=10 even though it was read at t=9 (TTL counts from the write)");
        check(c.size() == 0, "TTL: the expired entry was removed by the read");
        c.put("k", "v2");                                    // a fresh write restarts the clock
        now[0] = 19;
        check("v2".equals(c.get("k")), "TTL: fresh write is valid for another 10");
    }

    static void part1() {
        lruOrder("LinkedHashLru", new LinkedHashLru<>(3));
        lruOrder("ListLru", new ListLru<>(3));
        ttl();
        System.out.println("LRU order (LinkedHashLru and ListLru give identical order), overwrite refresh, TTL with a fake clock [asserted]");

        // Sharding trades global LRU for lock-splitting: a shard can evict while the whole cache is half empty.
        ShardedCache<Integer, Integer> sharded = new ShardedCache<>(2, 4, LinkedHashLru::new);
        sharded.put(0, 0);
        sharded.put(2, 2);
        sharded.put(4, 4);                                   // 0, 2, 4 all hash to shard 0, which holds 2
        check(sharded.get(0) == null && sharded.size() == 2, "sharded: shard 0 evicted key 0 with the cache half empty");
        System.out.println("ShardedCache(2 shards, capacity 4): put 0, 2, 4 -> key 0 evicted while size()=2 of 4 [asserted]");
    }

    // ---------------------------------------------------------------- Part 2

    static void part2() throws InterruptedException {
        final int trials = 5, threads = 8, getsPerThread = 200_000, capacity = 100;
        int damaged = 0, stuck = 0, wrongValues = 0, threadExceptions = 0;
        String example = "none";
        for (int trial = 0; trial < trials; trial++) {
            BrokenReadLockCache<Integer, Integer> cache = new BrokenReadLockCache<>(capacity);
            for (int k = 0; k < capacity; k++) cache.put(k, valueFor(k));
            AtomicInteger wrong = new AtomicInteger();
            AtomicInteger thrown = new AtomicInteger();
            List<Thread> ts = new ArrayList<>();
            for (int t = 0; t < threads; t++) {
                ts.add(daemon("getter-" + t, () -> {
                    ThreadLocalRandom rnd = ThreadLocalRandom.current();
                    try {
                        for (int i = 0; i < getsPerThread; i++) {
                            int k = rnd.nextInt(capacity);
                            Integer v = cache.get(k);
                            if (v != null && v != valueFor(k)) wrong.incrementAndGet();
                        }
                    } catch (RuntimeException e) {
                        thrown.incrementAndGet();
                    }
                }));
            }
            ts.forEach(Thread::start);
            for (Thread t : ts) t.join(5_000);
            stuck += (int) ts.stream().filter(Thread::isAlive).count();
            wrongValues += wrong.get();
            threadExceptions += thrown.get();
            String damage = cache.describeDamage(10 * capacity);
            if (!damage.equals("list intact")) {
                damaged++;
                example = damage;
            }
        }
        System.out.printf("read-lock LRU, %d trials x %d threads x %,d get() calls on a FULL cache (no puts, so no eviction):%n", trials, threads, getsPerThread);
        System.out.printf("  [observed, not asserted] trials with a damaged list: %d of %d; threads that threw: %d; stuck threads: %d; wrong values: %d%n",
                damaged, trials, threadExceptions, stuck, wrongValues);
        System.out.println("  [observed, not asserted] example damage: " + example);
    }

    // ---------------------------------------------------------------- Part 3

    static void stress(String name, Cache<Integer, Integer> cache, int capacity) throws InterruptedException {
        final int threads = 8, opsPerThread = 100_000, keySpace = 1_000;
        AtomicInteger badValues = new AtomicInteger();
        AtomicInteger overCapacity = new AtomicInteger();
        AtomicInteger crashes = new AtomicInteger();
        long[] gets = new long[threads];
        long[] hits = new long[threads];
        long[] misses = new long[threads];
        List<Thread> ts = new ArrayList<>();
        for (int t = 0; t < threads; t++) {
            final int id = t;
            ts.add(daemon("worker-" + t, () -> {
                ThreadLocalRandom rnd = ThreadLocalRandom.current();
                try {
                    for (int i = 0; i < opsPerThread; i++) {
                        int k = rnd.nextInt(keySpace);
                        if (rnd.nextInt(100) < 20) {
                            cache.put(k, valueFor(k));
                        } else {
                            gets[id]++;
                            Integer v = cache.get(k);
                            if (v == null) misses[id]++;
                            else {
                                hits[id]++;
                                if (v != valueFor(k)) badValues.incrementAndGet();
                            }
                        }
                        if ((i & 255) == 0 && cache.size() > capacity) overCapacity.incrementAndGet();
                    }
                } catch (RuntimeException e) {
                    crashes.incrementAndGet();
                }
            }));
        }
        ts.forEach(Thread::start);
        for (Thread t : ts) t.join(30_000);
        check(ts.stream().noneMatch(Thread::isAlive), name + ": a worker is stuck");
        check(crashes.get() == 0, name + ": a worker threw");
        check(badValues.get() == 0, name + ": a get() returned another key's value");
        check(overCapacity.get() == 0, name + ": size exceeded capacity");
        check(cache.size() <= capacity, name + ": final size above capacity");
        List<Integer> keys = cache.keysOldestFirst();
        check(keys.size() == cache.size(), name + ": list and map disagree on size");
        check(new HashSet<>(keys).size() == keys.size(), name + ": duplicate key in the order list");
        long totalGets = 0, totalHits = 0, totalMisses = 0;
        for (int t = 0; t < threads; t++) { totalGets += gets[t]; totalHits += hits[t]; totalMisses += misses[t]; }
        check(totalHits + totalMisses == totalGets, name + ": hits + misses != gets");
        System.out.printf("%-22s size %3d <= %d, no wrong values, no crash, hits+misses=gets (%,d gets) [asserted]%n",
                name, cache.size(), capacity, totalGets);
    }

    /** Mixed get/put on random keys for `millis`, then `outsideWork` units of work that needs no lock.
     *  Returns operations per millisecond across all threads. */
    static double throughput(Cache<Integer, Integer> cache, int threads, long millis, int outsideWork) throws InterruptedException {
        AtomicBoolean stop = new AtomicBoolean();
        long[] ops = new long[threads];
        long[] sink = new long[threads];             // per-thread, so the "work" itself shares nothing
        List<Thread> ts = new ArrayList<>();
        for (int t = 0; t < threads; t++) {
            final int id = t;
            ts.add(daemon("bench-" + t, () -> {
                ThreadLocalRandom rnd = ThreadLocalRandom.current();
                long n = 0, local = 0;
                while (!stop.get()) {
                    int k = rnd.nextInt(1_000);
                    if (rnd.nextInt(100) < 20) cache.put(k, valueFor(k)); else cache.get(k);
                    n++;
                    for (int i = 0; i < outsideWork; i++) local += i ^ n;
                }
                ops[id] = n;
                sink[id] = local;
            }));
        }
        ts.forEach(Thread::start);
        Thread.sleep(millis);
        stop.set(true);
        for (Thread t : ts) t.join(5_000);
        long total = 0;
        for (long n : ops) total += n;
        return total / (double) millis;
    }

    static void part3() throws InterruptedException {
        final int capacity = 96;           // divisible by 8 shards
        stress("LinkedHashLru (1 lock)", new LinkedHashLru<>(capacity), capacity);
        stress("ListLru (1 lock)", new ListLru<>(capacity), capacity);
        stress("ShardedCache (8 locks)", new ShardedCache<>(8, capacity, LinkedHashLru::new), capacity);

        // Throughput: separate, time-based runs (the stress runs above are too short to measure contention).
        System.out.println("throughput in ops/ms, 300 ms per cell [observed, not asserted]");
        System.out.printf("%-34s | %12s %12s %12s%n", "work outside the cache per op", "1 lock x 1", "1 lock x 8", "8 shards x 8");
        for (int outside : new int[] {0, 100, 1_000}) {
            for (int pass = 0; pass < 2; pass++) {          // pass 0 is warm-up
                double one = throughput(new LinkedHashLru<>(capacity), 1, 300, outside);
                double eight = throughput(new LinkedHashLru<>(capacity), 8, 300, outside);
                double sharded = throughput(new ShardedCache<>(8, capacity, LinkedHashLru::new), 8, 300, outside);
                if (pass == 1) {
                    System.out.printf("%-34s | %,12.0f %,12.0f %,12.0f%n",
                            outside == 0 ? "none (cache is the only work)" : outside + " loop iterations", one, eight, sharded);
                }
            }
        }
    }

    // ---------------------------------------------------------------- Part 4

    /** Runs `task(threadIndex)` on `threads` threads released together by one latch. */
    static void raceTogether(int threads, IntConsumer task) throws InterruptedException {
        CountDownLatch gate = new CountDownLatch(1);
        List<Thread> ts = new ArrayList<>();
        for (int t = 0; t < threads; t++) {
            final int id = t;
            ts.add(daemon("racer-" + t, () -> {
                try {
                    gate.await();
                } catch (InterruptedException e) {
                    return;
                }
                task.accept(id);
            }));
        }
        ts.forEach(Thread::start);
        gate.countDown();
        for (Thread t : ts) t.join(10_000);
        check(ts.stream().noneMatch(Thread::isAlive), "racing threads did not finish");
    }

    static Function<Integer, Integer> slowLoader(AtomicInteger loads) {
        return key -> {
            loads.incrementAndGet();
            try {
                Thread.sleep(50);                              // a slow database / remote call
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return valueFor(key);
        };
    }

    static void part4() throws InterruptedException {
        final int threads = 16;

        // Naive: the cache is thread-safe, the sequence get-then-load-then-put is not.
        AtomicInteger naiveLoads = new AtomicInteger();
        Function<Integer, Integer> naiveLoader = slowLoader(naiveLoads);
        Cache<Integer, Integer> naive = new LinkedHashLru<>(10);
        raceTogether(threads, id -> {
            Integer v = naive.get(7);
            if (v == null) {
                v = naiveLoader.apply(7);
                naive.put(7, v);
            }
        });
        System.out.printf("naive get-then-load : %d threads asked for key 7 at once -> loader ran %d times [observed, not asserted]%n", threads, naiveLoads.get());

        // Fixed: one load per key, however many threads miss together.
        AtomicInteger loads = new AtomicInteger();
        LoadingCache<Integer, Integer> loading = new LoadingCache<>(new LinkedHashLru<>(10), slowLoader(loads));
        AtomicInteger wrong = new AtomicInteger();
        raceTogether(threads, id -> { if (loading.get(7) != valueFor(7)) wrong.incrementAndGet(); });
        check(loads.get() == 1, "LoadingCache loaded key 7 " + loads.get() + " times");
        check(wrong.get() == 0, "LoadingCache returned a wrong value");
        System.out.printf("LoadingCache        : %d threads asked for key 7 at once -> loader ran %d time [asserted]%n", threads, loads.get());

        AtomicInteger loads4 = new AtomicInteger();
        LoadingCache<Integer, Integer> loading4 = new LoadingCache<>(new LinkedHashLru<>(10), slowLoader(loads4));
        raceTogether(threads, id -> loading4.get(id % 4));
        check(loads4.get() == 4, "4 distinct keys must load exactly 4 times, got " + loads4.get());
        System.out.println("LoadingCache        : 16 threads over 4 distinct keys -> loader ran 4 times [asserted]");

        // A failing load must not poison the key: waiters see the failure, the next call retries.
        AtomicBoolean failing = new AtomicBoolean(true);
        AtomicInteger sawFailure = new AtomicInteger();
        LoadingCache<Integer, Integer> flaky = new LoadingCache<>(new LinkedHashLru<>(10), key -> {
            try {
                Thread.sleep(30);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            if (failing.get()) throw new IllegalStateException("backend down");
            return valueFor(key);
        });
        raceTogether(8, id -> {
            try {
                flaky.get(7);
            } catch (RuntimeException e) {
                sawFailure.incrementAndGet();
            }
        });
        failing.set(false);
        check(sawFailure.get() == 8, "every caller should have seen the failure, saw " + sawFailure.get());
        check(flaky.get(7) == valueFor(7), "the key must not stay poisoned after a failed load");
        System.out.println("LoadingCache        : failed load reached all 8 callers and was not cached; next call retried and succeeded [asserted]");
    }

    public static void main(String[] args) throws Exception {
        System.out.println("== Part 1: LRU order and TTL ==");
        part1();
        System.out.println("== Part 2: get() under a read lock (reported) ==");
        part2();
        System.out.println("== Part 3: the fixes under stress ==");
        part3();
        System.out.println("== Part 4: stampede ==");
        part4();
        System.out.println("03_cache: all asserted checks passed");
    }
}
