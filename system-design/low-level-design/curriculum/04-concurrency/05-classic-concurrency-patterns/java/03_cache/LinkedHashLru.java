import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.LongSupplier;

/**
 * LRU = LinkedHashMap in access order + ONE exclusive lock around every operation.
 * get() takes the same lock as put(), because get() reorders the map: it is a write.
 * Optional TTL, measured from the last put, checked lazily on read.
 */
final class LinkedHashLru<K, V> implements Cache<K, V> {
    private record Entry<V>(V value, long writtenAtNanos) {}

    /** accessOrder = true: every get() moves the entry to the "most recent" end. */
    private static final class LruMap<K, V> extends LinkedHashMap<K, V> {
        private static final long serialVersionUID = 1L;
        private final int capacity;
        LruMap(int capacity) { super(16, 0.75f, true); this.capacity = capacity; }
        @Override protected boolean removeEldestEntry(Map.Entry<K, V> eldest) { return size() > capacity; }
    }

    private final ReentrantLock lock = new ReentrantLock();
    private final LruMap<K, Entry<V>> map;
    private final long ttlNanos;          // <= 0: entries never expire
    private final LongSupplier clock;     // injected, so tests control time (see OOP problem 3)

    LinkedHashLru(int capacity) { this(capacity, 0, System::nanoTime); }

    LinkedHashLru(int capacity, long ttlNanos, LongSupplier clock) {
        if (capacity < 1) throw new IllegalArgumentException("capacity must be >= 1");
        this.map = new LruMap<>(capacity);
        this.ttlNanos = ttlNanos;
        this.clock = clock;
    }

    @Override public V get(K key) {
        lock.lock();                      // NOT a read lock: map.get() relinks the entry
        try {
            Entry<V> e = map.get(key);
            if (e == null) return null;
            if (ttlNanos > 0 && clock.getAsLong() - e.writtenAtNanos() >= ttlNanos) {
                map.remove(key);          // expired: check and remove under the SAME lock hold
                return null;
            }
            return e.value();
        } finally {
            lock.unlock();
        }
    }

    @Override public void put(K key, V value) {
        lock.lock();
        try {
            map.put(key, new Entry<>(value, clock.getAsLong()));
        } finally {
            lock.unlock();
        }
    }

    @Override public int size() {
        lock.lock();
        try { return map.size(); } finally { lock.unlock(); }
    }

    @Override public List<K> keysOldestFirst() {
        lock.lock();
        try { return new ArrayList<>(map.keySet()); } finally { lock.unlock(); }
    }
}
