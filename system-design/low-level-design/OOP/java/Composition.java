import java.util.Collection;
import java.util.HashSet;
import java.util.Set;

/*
 * Reuse by inheritance vs reuse by composition: count how many elements were added.
 * Run:  javac Composition.java && java Composition
 */

interface Bag<E> {
    boolean add(E e);
    boolean addAll(Collection<? extends E> c);
    int size();
}

/** The class being reused. Note: addAll() is implemented by calling this.add() (a private detail). */
class HashBag<E> implements Bag<E> {
    private final Set<E> items = new HashSet<>();

    public boolean add(E e) { return items.add(e); }

    public boolean addAll(Collection<? extends E> c) {
        boolean changed = false;
        for (E e : c) changed |= add(e);          // self-use: calls this.add()
        return changed;
    }

    public int size() { return items.size(); }
}

/** INHERITANCE: counts additions by overriding add() and addAll(). */
class InheritedCountingBag<E> extends HashBag<E> {
    private int addCount = 0;

    @Override public boolean add(E e) { addCount++; return super.add(e); }

    @Override public boolean addAll(Collection<? extends E> c) {
        addCount += c.size();
        return super.addAll(c);                   // super.addAll() calls this.add() (the line 24 mein add(e) is 
                                                  // this.add(e), and this is the inherited counting bag instance) -> counts AGAIN
    }

    int addCount() { return addCount; }
}

/** COMPOSITION: holds a Bag and delegates. The held object never calls back into this wrapper. */
class CountingBag<E> implements Bag<E> {
    private final Bag<E> inner;                   // held by the interface type, so it can be swapped
    private int addCount = 0;

    CountingBag(Bag<E> inner) { this.inner = inner; }

    // Bare `inner` is the field: inner.add(e) means this.inner.add(e). Java fills in the `this.` for you.
    // (Only the constructor above needs `this.inner`, because its parameter `inner` shadows the field.)
    public boolean add(E e) { addCount++; return inner.add(e); }

    public boolean addAll(Collection<? extends E> c) {
        addCount += c.size();
        return inner.addAll(c);                   // inner.addAll() calls inner.add(), NOT this.add()
    }

    public int size() { return inner.size(); }
    int addCount() { return addCount; }
}

public class Composition {
    public static void main(String[] args) {
        InheritedCountingBag<String> byInheritance = new InheritedCountingBag<>();
        byInheritance.addAll(java.util.List.of("a", "b", "c"));
        System.out.println("inheritance: addCount = " + byInheritance.addCount() + "  (expected 3)");

        CountingBag<String> byComposition = new CountingBag<>(new HashBag<>());
        byComposition.addAll(java.util.List.of("a", "b", "c"));
        System.out.println("composition: addCount = " + byComposition.addCount() + "  (expected 3)");
    }
}
