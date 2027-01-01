import java.util.Collection;
import java.util.Optional;
import java.util.TreeSet;

/**
 * "Nearest free spot at or after (floor, number)" without scanning every spot.
 * SQL equivalent: SELECT ... FROM free_spot WHERE (floor, number) >= (?, ?) ORDER BY floor, number LIMIT 1
 * served by a composite index. Here: TreeSet.ceiling, O(log n).
 */
final class SpotAllocator {
    private final TreeSet<SpotKey> free = new TreeSet<>();

    void release(SpotKey spot) {
        free.add(spot);
    }

    Optional<SpotKey> takeNearestAtOrAfter(SpotKey from) {
        SpotKey found = free.ceiling(from);
        if (found != null) free.remove(found);
        return Optional.ofNullable(found);
    }

    Optional<SpotKey> peekNearestAtOrAfter(SpotKey from) {
        return Optional.ofNullable(free.ceiling(from));
    }

    int freeCount() {
        return free.size();
    }

    /** The O(n) version, used only to prove the indexed one returns the same answer. */
    static Optional<SpotKey> scanNearestAtOrAfter(Collection<SpotKey> freeSpots, SpotKey from) {
        SpotKey best = null;
        for (SpotKey k : freeSpots) {
            if (k.compareTo(from) >= 0 && (best == null || k.compareTo(best) < 0)) best = k;
        }
        return Optional.ofNullable(best);
    }
}
