import java.util.List;

/** The one contract every cache in this folder honours. get() returns null on a miss, so null is never stored. */
interface Cache<K, V> {
    V get(K key);
    void put(K key, V value);
    int size();
    /** Snapshot of the keys, least recently used first. For tests only. */
    List<K> keysOldestFirst();
}
