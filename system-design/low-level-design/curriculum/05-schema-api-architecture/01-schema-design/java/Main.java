import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.NavigableMap;
import java.util.Objects;
import java.util.Optional;
import java.util.Random;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentSkipListMap;
import java.util.stream.Collectors;

/**
 * In-memory indexes as the machine-coding counterpart of SQL indexes.
 * Every claim is a check(...). Indexed answers are compared with a plain linear scan, so
 * "fast" never means "different". Timings are printed as information only and are NOT asserted.
 */
public class Main {
    static int failures = 0;

    static void check(String claim, boolean ok) {
        System.out.println((ok ? "  PASS  " : "  FAIL  ") + claim);
        if (!ok) failures++;
    }

    // ---- linear-scan reference implementations (what you do with no index)
    static Optional<Ticket> scanByPlate(Collection<Ticket> rows, String plate) {
        for (Ticket t : rows) if (t.plate().equals(plate)) return Optional.of(t);
        return Optional.empty();
    }

    static List<Long> scanEntered(Collection<Ticket> rows, long from, long toExclusive) {
        return rows.stream().filter(t -> t.entryEpochSec() >= from && t.entryEpochSec() < toExclusive)
                .map(Ticket::id).sorted().collect(Collectors.toList());
    }

    static List<String> scanPrefix(Collection<Ticket> rows, String prefix) {
        return rows.stream().map(Ticket::plate).filter(p -> p.startsWith(prefix)).sorted().collect(Collectors.toList());
    }

    static long timeNs(Runnable work) {
        long start = System.nanoTime();
        work.run();
        return System.nanoTime() - start;
    }

    static String newPlate(Random rng, Set<String> taken) {
        while (true) {
            String p = String.format("KA%02d%c%c%04d", rng.nextInt(100), 'A' + rng.nextInt(26), 'A' + rng.nextInt(26),
                    rng.nextInt(10000));
            if (taken.add(p)) return p;
        }
    }

    /** A key whose hashCode depends on a field that can change: the classic way to lose a HashMap entry. */
    static final class MutablePlate {
        String value;

        MutablePlate(String value) { this.value = value; }

        @Override public boolean equals(Object o) { return o instanceof MutablePlate m && m.value.equals(value); }

        @Override public int hashCode() { return Objects.hash(value); }
    }

    public static void main(String[] args) {
        System.out.println("Java " + System.getProperty("java.version"));
        Random rng = new Random(7);
        final int n = 200_000;
        final long base = 1_700_000_000L;

        TicketStore store = new TicketStore();
        Set<String> taken = new HashSet<>();
        List<String> plates = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            String plate = newPlate(rng, taken);
            plates.add(plate);
            long entry = base + 3L * i - (i % 1000 == 999 ? 3 : 0);          // every 1000th ticket shares a second with the previous one
            store.add(new Ticket(i, plate, 1 + rng.nextInt(5000), entry));
        }
        Collection<Ticket> rows = store.allRows();
        System.out.println("  " + n + " tickets loaded");

        System.out.println("\n[1] HashMap = unique index (point lookup)");
        int lookups = 400;
        List<String> probes = new ArrayList<>();
        for (int i = 0; i < lookups / 2; i++) probes.add(plates.get(rng.nextInt(n)));          // present
        for (int i = 0; i < lookups / 2; i++) probes.add(newPlate(rng, new HashSet<>(taken)));   // absent
        boolean same = true;
        for (String p : probes) same &= store.findByPlate(p).equals(scanByPlate(rows, p));
        check("findByPlate == linear scan for " + lookups + " probes (half present, half absent)", same);
        long idxNs = timeNs(() -> { for (String p : probes) store.findByPlate(p); });
        long scanNs = timeNs(() -> { for (String p : probes) scanByPlate(rows, p); });
        System.out.printf("  info  per lookup: index %.2f us, scan %.0f us (machine-dependent, not asserted)%n",
                idxNs / 1e3 / lookups, scanNs / 1e3 / lookups);
        boolean threw = false;
        try { store.add(new Ticket(-1, plates.get(0), 1, base)); } catch (IllegalStateException e) { threw = true; }
        check("a second ticket for an existing plate is rejected (the in-memory UNIQUE)", threw);

        System.out.println("\n[2] TreeMap = ordered, non-unique index (range query)");
        boolean sameRange = true;
        int nonEmpty = 0;
        for (int i = 0; i < 100; i++) {
            long from = base + rng.nextInt(3 * n);
            long to = from + 1 + rng.nextInt(30_000);
            List<Long> viaIndex = store.enteredBetween(from, to).stream().map(Ticket::id).sorted().collect(Collectors.toList());
            List<Long> viaScan = scanEntered(rows, from, to);
            sameRange &= viaIndex.equals(viaScan);
            if (!viaIndex.isEmpty()) nonEmpty++;
        }
        check("enteredBetween == linear scan for 100 random half-open windows (" + nonEmpty + " non-empty)", sameRange && nonEmpty > 50);
        long dupTime = base + 3L * 998;                                        // tickets 998 and 999 share this second
        check("two tickets in the same second are both returned (index key maps to a LIST)",
                store.enteredBetween(dupTime, dupTime + 1).size() == 2);
        long rangeIdx = timeNs(() -> { for (int i = 0; i < 200; i++) store.enteredBetween(base + 3L * 1000 * i, base + 3L * 1000 * i + 3000); });
        long rangeScan = timeNs(() -> { for (int i = 0; i < 20; i++) scanEntered(rows, base + 3L * 1000 * i, base + 3L * 1000 * i + 3000); });
        System.out.printf("  info  per range query: index %.1f us, scan %.0f us (not asserted)%n", rangeIdx / 1e3 / 200, rangeScan / 1e3 / 20);

        System.out.println("\n[3] Trie vs sorted set = prefix index");
        TreeSet<String> sortedPlates = new TreeSet<>(plates);
        boolean samePrefix = true;
        int prefixHits = 0;
        for (int i = 0; i < 100; i++) {
            String prefix = plates.get(rng.nextInt(n)).substring(0, 4 + rng.nextInt(5));       // length 4..8
            List<String> viaTrie = store.platesWithPrefix(prefix);
            List<String> viaTree = new ArrayList<>(sortedPlates.subSet(prefix, true, prefix + Character.MAX_VALUE, true));
            samePrefix &= viaTrie.equals(viaTree) && viaTrie.equals(scanPrefix(rows, prefix));
            prefixHits += viaTrie.size();
        }
        check("Trie == TreeSet.subSet == linear scan for 100 prefixes of length 4..8 (" + prefixHits + " plates returned in total)", samePrefix);
        check("a prefix nobody has returns an empty list, not an error", store.platesWithPrefix("ZZ").isEmpty());
        System.out.println("  info  trie nodes for " + n + " plates: " + store.prefixIndexNodes()
                + " (memory is the price; TreeSet needs no extra structure for the same query)");

        System.out.println("\n[4] TreeSet<SpotKey> = composite index (floor, number) for 'nearest free spot'");
        SpotAllocator allocator = new SpotAllocator();
        List<SpotKey> freeList = new ArrayList<>();
        for (int floor = 0; floor < 5; floor++) {
            for (int number = 1; number <= 1000; number++) {
                if (rng.nextInt(10) < 3) {                                    // 30% free
                    SpotKey k = new SpotKey(floor, number);
                    allocator.release(k);
                    freeList.add(k);
                }
            }
        }
        boolean sameSpot = true;
        for (int i = 0; i < 500; i++) {
            SpotKey from = new SpotKey(rng.nextInt(5), 1 + rng.nextInt(1000));
            sameSpot &= allocator.peekNearestAtOrAfter(from).equals(SpotAllocator.scanNearestAtOrAfter(freeList, from));
        }
        check("nearest free spot at or after (floor, number) == linear scan for 500 starting points", sameSpot);
        SpotKey entrance = new SpotKey(2, 1);
        Optional<SpotKey> first = allocator.takeNearestAtOrAfter(entrance);
        Optional<SpotKey> second = allocator.takeNearestAtOrAfter(entrance);
        check("taking removes it from the index: the next call returns a different spot",
                first.isPresent() && second.isPresent() && first.get().compareTo(second.get()) < 0);
        allocator.release(first.get());
        check("releasing puts it back at the right position in the order", allocator.peekNearestAtOrAfter(entrance).equals(first));

        System.out.println("\n[5] Pitfalls");
        Map<MutablePlate, String> bad = new HashMap<>();
        MutablePlate key = new MutablePlate("KA01AB1234");
        bad.put(key, "ticket-1");
        key.value = "KA01AB9999";                                               // the key mutates after insertion
        check("mutable HashMap key: after mutating the key, neither the old nor the new value finds the entry, yet size is 1",
                bad.get(key) == null && bad.get(new MutablePlate("KA01AB1234")) == null && bad.size() == 1);

        NavigableMap<Long, Ticket> naive = new TreeMap<>();
        naive.put(100L, new Ticket(1, "AAA1", 1, 100));
        naive.put(100L, new Ticket(2, "BBB2", 1, 100));
        check("TreeMap<time, Ticket>: the second ticket in the same second silently replaces the first",
                naive.size() == 1 && naive.get(100L).id() == 2);

        TicketStore small = new TicketStore();
        small.add(new Ticket(1, "OLD00001", 1, 10));
        small.add(new Ticket(2, "OLD00002", 1, 20));
        small.updatePlateForgettingIndexes(1, "NEW00001");
        check("row updated but indexes forgotten: lookup by the OLD plate still answers, with a ticket that no longer has it",
                small.findByPlate("OLD00001").map(t -> !t.plate().equals("OLD00001")).orElse(false));
        check("...lookup by the NEW plate finds nothing, and the prefix index still lists the old one",
                small.findByPlate("NEW00001").isEmpty() && small.platesWithPrefix("OLD0").contains("OLD00001"));
        small.updatePlate(2, "NEW00002");
        check("updatePlate (one method that moves row and every index together): lookups and prefix agree afterwards",
                small.findByPlate("OLD00002").isEmpty() && small.findByPlate("NEW00002").isPresent()
                        && small.platesWithPrefix("OLD0").contains("OLD00002") == false);

        PlateTrie t = new PlateTrie();
        t.insert("KA01");
        int before = t.nodeCount();
        t.insert("KA01AB1234");
        t.remove("KA01AB1234");
        check("trie remove prunes dead branches: node count returns to what it was, and the shorter plate survives",
                t.nodeCount() == before && t.withPrefix("KA").equals(List.of("KA01")));

        NavigableMap<Long, String> tree = new TreeMap<>();
        NavigableMap<Long, String> concurrent = new ConcurrentSkipListMap<>();
        for (long k = 0; k < 100; k++) { tree.put(k, "v" + k); concurrent.put(k, "v" + k); }
        check("ConcurrentSkipListMap gives the same range view as TreeMap (the thread-safe swap-in; see 04-concurrency/04)",
                tree.subMap(10L, true, 20L, false).equals(concurrent.subMap(10L, true, 20L, false)));

        System.out.println(failures == 0 ? "\nALL CHECKS PASSED" : "\n" + failures + " CHECK(S) FAILED");
        System.exit(failures == 0 ? 0 : 1);
    }
}
