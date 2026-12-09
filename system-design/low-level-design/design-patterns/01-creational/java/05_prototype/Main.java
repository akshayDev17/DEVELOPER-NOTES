/*
 * Prototype: make a new object by COPYING a configured one, instead of building it from scratch.
 *
 * Scenario: a parking floor template (spots and EV flags) that is expensive to load. A lot needs 10 floors.
 *
 * Step 0: build every floor from scratch                 -> the expensive load runs 10 times
 * Step 1: Cloneable + Object.clone()                      -> shallow: floors share one spot list, editing one edits all
 * Step 2: clone() that also copies the spots             -> correct, but the spots field can no longer be final
 * Step 3: copy constructor (preferred) + a prototype registry
 *
 * Mutable spots are deliberate. If the objects were immutable you would share them and need no Prototype at all.
 *
 * Run:  javac -Xlint:all -d out Main.java && java -cp out Main
 */
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Stand-in for reading a floor layout from disk or a database. */
final class LayoutLoader {
    static int loads = 0;

    static List<Spot> load(int spotCount, int evCount) {
        loads++;
        List<Spot> spots = new ArrayList<>();
        for (int i = 1; i <= spotCount; i++) spots.add(new Spot("S" + i, i <= evCount));
        return spots;
    }
}

final class Spot {
    final String id;
    boolean ev;                                                     // mutable on purpose
    Spot(String id, boolean ev) { this.id = id; this.ev = ev; }
    Spot(Spot other) { this(other.id, other.ev); }                  // copy constructor
}

/** Step 1: Object.clone() copies fields, not what they point at. */
class ShallowFloor implements Cloneable {
    String name;
    List<Spot> spots;
    ShallowFloor(String name, List<Spot> spots) { this.name = name; this.spots = spots; }

    @Override
    public ShallowFloor clone() {
        try { return (ShallowFloor) super.clone(); }
        catch (CloneNotSupportedException e) { throw new AssertionError(e); }   // cannot happen: we implement Cloneable
    }
}

/** Step 2: clone() that finishes the job. Needs a non-final field because clone() runs after construction. */
class DeepFloor implements Cloneable {
    String name;
    List<Spot> spots;                                               // cannot be final: see README for the compiler error
    DeepFloor(String name, List<Spot> spots) { this.name = name; this.spots = spots; }

    @Override
    public DeepFloor clone() {
        try {
            DeepFloor copy = (DeepFloor) super.clone();
            copy.spots = new ArrayList<>(spots.size());
            for (Spot s : spots) copy.spots.add(new Spot(s));
            return copy;
        } catch (CloneNotSupportedException e) {
            throw new AssertionError(e);
        }
    }
}

/** Step 3: a copy constructor. Fields stay final, no marker interface, no checked exception, no cast. */
final class Floor {
    private final String name;
    private final List<Spot> spots;

    Floor(String name, List<Spot> spots) { this.name = name; this.spots = spots; }

    Floor(Floor prototype, String newName) {                        // the "clone" operation
        this.name = newName;
        this.spots = new ArrayList<>(prototype.spots.size());
        for (Spot s : prototype.spots) this.spots.add(new Spot(s));
    }

    String name() { return name; }
    Spot spot(int index) { return spots.get(index); }
    int spotCount() { return spots.size(); }
}

/** GoF "prototype manager": named, pre-configured examples; create() hands out copies. */
final class FloorTemplates {
    private final Map<String, Floor> prototypes = new HashMap<>();

    void register(String key, Floor prototype) { prototypes.put(key, new Floor(prototype, prototype.name())); }  // keep a private copy

    Floor create(String key, String newName) {
        Floor prototype = prototypes.get(key);
        if (prototype == null) throw new IllegalArgumentException("no template " + key);
        return new Floor(prototype, newName);
    }
}

public class Main {
    static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    public static void main(String[] args) {
        // Step 0: from scratch
        for (int i = 1; i <= 10; i++) new Floor("F" + i, LayoutLoader.load(50, 5));
        System.out.println("step 0: 10 floors from scratch -> " + LayoutLoader.loads + " expensive loads");
        check(LayoutLoader.loads == 10, "step 0: one load per floor");

        // Step 1: shallow clone
        ShallowFloor f1 = new ShallowFloor("F1", LayoutLoader.load(3, 0));
        ShallowFloor f2 = f1.clone();
        f2.name = "F2";
        f2.spots.get(0).ev = true;                                  // intended: only floor 2
        System.out.println("step 1: F1's first spot is EV? " + f1.spots.get(0).ev + " (it should be false)");
        check(f1.spots == f2.spots && f1.spots.get(0).ev, "step 1: shallow clone shares the list and the spots");
        check(!f1.name.equals(f2.name), "step 1: the String field was independent, which is why the bug is easy to miss");

        // Step 2: deep clone
        DeepFloor d1 = new DeepFloor("F1", LayoutLoader.load(3, 0));
        DeepFloor d2 = d1.clone();
        d2.spots.get(0).ev = true;
        check(!d1.spots.get(0).ev && d1.spots != d2.spots, "step 2: deep clone is independent");

        // Step 3: copy constructor + registry; the expensive load happens once
        LayoutLoader.loads = 0;
        FloorTemplates templates = new FloorTemplates();
        templates.register("standard", new Floor("template", LayoutLoader.load(50, 5)));
        List<Floor> floors = new ArrayList<>();
        for (int i = 1; i <= 10; i++) floors.add(templates.create("standard", "F" + i));
        System.out.println("step 3: 10 floors from a prototype -> " + LayoutLoader.loads + " expensive load");
        check(LayoutLoader.loads == 1, "step 3: one load");
        check(floors.get(0).spotCount() == 50 && floors.get(0).spot(0).ev && !floors.get(0).spot(5).ev, "step 3: copies carry the configuration");

        floors.get(0).spot(10).ev = true;                           // tweak one floor
        check(!floors.get(1).spot(10).ev, "step 3: other floors unaffected");
        check(!templates.create("standard", "F11").spot(10).ev, "step 3: the registered prototype is unaffected");

        System.out.println("05_prototype: all checks passed");
    }
}
