import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.NavigableMap;
import java.util.Optional;
import java.util.TreeMap;

/**
 * One class owns the rows AND every index over them, so no caller can update one without the other
 * (encapsulation, OOP section 1). Same shape as a table with three indexes:
 *
 *   byId         primary key                        HashMap        O(1)
 *   idByPlate    UNIQUE index on plate              HashMap        O(1)
 *   idsByEntry   non-unique ordered index on time   TreeMap        O(log n) + size of the answer
 *   plates       prefix index on plate              Trie           O(prefix) + size of the answer
 */
final class TicketStore {
    private final Map<Long, Ticket> byId = new HashMap<>();
    private final Map<String, Long> idByPlate = new HashMap<>();
    private final NavigableMap<Long, List<Long>> idsByEntry = new TreeMap<>();   // key -> LIST: the index is non-unique
    private final PlateTrie plates = new PlateTrie();

    void add(Ticket t) {
        if (idByPlate.containsKey(t.plate())) {                                  // what UNIQUE(plate) does in SQL
            throw new IllegalStateException("plate already has a ticket: " + t.plate());
        }
        byId.put(t.id(), t);
        idByPlate.put(t.plate(), t.id());
        idsByEntry.computeIfAbsent(t.entryEpochSec(), k -> new ArrayList<>()).add(t.id());
        plates.insert(t.plate());
    }

    Optional<Ticket> findByPlate(String plate) {
        Long id = idByPlate.get(plate);
        return id == null ? Optional.empty() : Optional.of(byId.get(id));
    }

    /** [from, toExclusive): half-open, like entry_ts >= ? AND entry_ts < ?. */
    List<Ticket> enteredBetween(long fromInclusive, long toExclusive) {
        List<Ticket> out = new ArrayList<>();
        for (List<Long> ids : idsByEntry.subMap(fromInclusive, true, toExclusive, false).values()) {
            for (long id : ids) out.add(byId.get(id));
        }
        return out;
    }

    List<String> platesWithPrefix(String prefix) {
        return plates.withPrefix(prefix);
    }

    /** The write path: row and ALL indexes change together. */
    void updatePlate(long id, String newPlate) {
        Ticket old = byId.get(id);
        if (idByPlate.containsKey(newPlate)) throw new IllegalStateException("plate already has a ticket: " + newPlate);
        idByPlate.remove(old.plate());
        plates.remove(old.plate());
        byId.put(id, old.withPlate(newPlate));
        idByPlate.put(newPlate, id);
        plates.insert(newPlate);
    }

    /** DELIBERATELY WRONG: changes the row and forgets the indexes. Exists only so Main can show the drift. */
    void updatePlateForgettingIndexes(long id, String newPlate) {
        byId.put(id, byId.get(id).withPlate(newPlate));
    }

    Collection<Ticket> allRows() {
        return byId.values();
    }

    int prefixIndexNodes() {
        return plates.nodeCount();
    }
}
