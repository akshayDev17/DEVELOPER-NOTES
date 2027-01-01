import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.locks.ReentrantLock;

/**
 * The interview version: HashMap for O(1) lookup + doubly linked list for O(1) reordering.
 * Same single exclusive lock as LinkedHashLru; same behaviour, more code.
 */
final class ListLru<K, V> implements Cache<K, V> {
    private static final class Node<K, V> {
        final K key;
        V value;
        Node<K, V> prev, next;
        Node(K key, V value) { this.key = key; this.value = value; }
    }

    private final ReentrantLock lock = new ReentrantLock();
    private final Map<K, Node<K, V>> index = new HashMap<>();
    private final Node<K, V> head = new Node<>(null, null);   // sentinel: head.next is the LEAST recently used
    private final Node<K, V> tail = new Node<>(null, null);   // sentinel: tail.prev is the MOST recently used
    private final int capacity;

    ListLru(int capacity) {
        if (capacity < 1) throw new IllegalArgumentException("capacity must be >= 1");
        this.capacity = capacity;
        head.next = tail;
        tail.prev = head;
    }

    private void unlink(Node<K, V> n) { n.prev.next = n.next; n.next.prev = n.prev; }

    private void linkAsMostRecent(Node<K, V> n) {
        n.prev = tail.prev;
        n.next = tail;
        tail.prev.next = n;
        tail.prev = n;
    }

    @Override public V get(K key) {
        lock.lock();
        try {
            Node<K, V> n = index.get(key);
            if (n == null) return null;
            unlink(n);                    // a read that writes two list links
            linkAsMostRecent(n);
            return n.value;
        } finally {
            lock.unlock();
        }
    }

    @Override public void put(K key, V value) {
        lock.lock();
        try {
            Node<K, V> n = index.get(key);
            if (n != null) {
                n.value = value;
                unlink(n);
                linkAsMostRecent(n);
                return;
            }
            if (index.size() == capacity) {
                Node<K, V> victim = head.next;
                unlink(victim);
                index.remove(victim.key);
            }
            n = new Node<>(key, value);
            index.put(key, n);
            linkAsMostRecent(n);
        } finally {
            lock.unlock();
        }
    }

    @Override public int size() {
        lock.lock();
        try { return index.size(); } finally { lock.unlock(); }
    }

    /** Walks the LIST, not the map, so a test can compare the two structures. */
    @Override public List<K> keysOldestFirst() {
        lock.lock();
        try {
            List<K> keys = new ArrayList<>();
            for (Node<K, V> n = head.next; n != tail; n = n.next) keys.add(n.key);
            return keys;
        } finally {
            lock.unlock();
        }
    }
}
