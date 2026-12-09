import java.util.ArrayList;
import java.util.List;
import java.util.function.IntFunction;

/**
 * N independent caches, each with its own lock; a key always goes to the same shard.
 * Cost: LRU order is per shard, so a shard evicts while the cache as a whole is not full.
 */
final class ShardedCache<K, V> implements Cache<K, V> {
    private final List<Cache<K, V>> shards = new ArrayList<>();

    /** capacity must divide evenly, so the total can never exceed it. */
    ShardedCache(int shardCount, int capacity, IntFunction<Cache<K, V>> shardWithCapacity) {
        if (capacity % shardCount != 0) throw new IllegalArgumentException("capacity must be a multiple of shardCount");
        for (int i = 0; i < shardCount; i++) shards.add(shardWithCapacity.apply(capacity / shardCount));
    }

    private Cache<K, V> shardFor(K key) {
        int h = key.hashCode();
        h ^= (h >>> 16);                  // spread the high bits, as HashMap does
        return shards.get(Math.floorMod(h, shards.size()));
    }

    @Override public V get(K key) { return shardFor(key).get(key); }
    @Override public void put(K key, V value) { shardFor(key).put(key, value); }

    /** Not one atomic snapshot across shards, but never above the total capacity. */
    @Override public int size() {
        int n = 0;
        for (Cache<K, V> s : shards) n += s.size();
        return n;
    }

    /** Concatenation of each shard's own order: NOT a global LRU order. */
    @Override public List<K> keysOldestFirst() {
        List<K> keys = new ArrayList<>();
        for (Cache<K, V> s : shards) keys.addAll(s.keysOldestFirst());
        return keys;
    }
}
