import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.locks.ReentrantReadWriteLock;

/**
 * DO NOT COPY. The "obvious" optimisation: reads are common, so get() takes the READ lock.
 * But an access-order LinkedHashMap relinks the entry inside get(), so many "readers" mutate the
 * same linked list at once.
 */
final class BrokenReadLockCache<K, V> implements Cache<K, V> {
    private final ReentrantReadWriteLock rw = new ReentrantReadWriteLock();
    private final LinkedHashMap<K, V> map;

    BrokenReadLockCache(int capacity) {
        this.map = new LinkedHashMap<>(16, 0.75f, true) {
            private static final long serialVersionUID = 1L;
            @Override protected boolean removeEldestEntry(Map.Entry<K, V> eldest) { return size() > capacity; }
        };
    }

    @Override public V get(K key) {
        rw.readLock().lock();             // WRONG: get() writes the access order
        try { return map.get(key); } finally { rw.readLock().unlock(); }
    }

    @Override public void put(K key, V value) {
        rw.writeLock().lock();
        try { map.put(key, value); } finally { rw.writeLock().unlock(); }
    }

    @Override public int size() {
        rw.readLock().lock();
        try { return map.size(); } finally { rw.readLock().unlock(); }
    }

    @Override public List<K> keysOldestFirst() {
        rw.readLock().lock();
        try { return new ArrayList<>(map.keySet()); } finally { rw.readLock().unlock(); }
    }

    /** Walks the entry list with a step limit, so a cycle cannot hang the caller. */
    String describeDamage(int stepLimit) {
        rw.writeLock().lock();
        try {
            int steps = 0;
            try {
                for (K ignored : map.keySet()) {
                    if (++steps > stepLimit) return "iteration did not terminate within " + stepLimit + " steps (size() = " + map.size() + "): linked list has a cycle";
                }
            } catch (RuntimeException e) {
                return "iteration threw " + e.getClass().getSimpleName();
            }
            return steps == map.size() ? "list intact" : "list has " + steps + " entries but size() = " + map.size();
        } finally {
            rw.writeLock().unlock();
        }
    }
}
