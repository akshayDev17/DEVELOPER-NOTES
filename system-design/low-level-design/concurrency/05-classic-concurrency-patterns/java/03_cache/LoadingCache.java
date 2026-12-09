import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;

/**
 * "get, and load on a miss" without a stampede: the first thread to miss a key loads it,
 * every other thread that misses the SAME key waits for that one load.
 * Holds a Cache and delegates to it (composition), so any Cache above can sit underneath.
 */
final class LoadingCache<K, V> {
    private final Cache<K, V> cache;
    private final Function<K, V> loader;
    private final ConcurrentHashMap<K, CompletableFuture<V>> inFlight = new ConcurrentHashMap<>();

    LoadingCache(Cache<K, V> cache, Function<K, V> loader) {
        this.cache = cache;
        this.loader = loader;
    }

    V get(K key) {
        V hit = cache.get(key);
        if (hit != null) return hit;

        CompletableFuture<V> mine = new CompletableFuture<>();
        CompletableFuture<V> theirs = inFlight.putIfAbsent(key, mine);
        if (theirs != null) return theirs.join();            // someone else is loading this key: wait for them

        try {
            hit = cache.get(key);                             // re-check: a load may have finished between our miss and our putIfAbsent
            if (hit != null) {
                mine.complete(hit);
                return hit;
            }
            V loaded = Objects.requireNonNull(loader.apply(key), "loader returned null");   // null would read as a miss forever
            cache.put(key, loaded);
            mine.complete(loaded);
            return loaded;
        } catch (RuntimeException e) {
            mine.completeExceptionally(e);                    // waiters fail too; nothing is cached, so the next call retries
            throw e;
        } finally {
            inFlight.remove(key);
        }
    }
}
