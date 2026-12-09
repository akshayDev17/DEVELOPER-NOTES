/*
 * COMPOSITE: treat one thing and a group of things through the SAME interface, so a recursive
 * question ("how many are free?") is answered the same way at every level of the tree.
 * Same mechanism as OOP problem 02 (disk usage: File / Folder); this file adds the decisions the pattern forces.
 *
 * Before: Lot -> Floor -> Spot, each level with its own hand-written loop. A new level (a "wing" of EV spots
 *         inside a floor) has to be wired into Floor AND Lot.
 * After:  Space (Spot is a leaf, Zone is a composite). A wing is just a Zone inside a Zone; no class is edited.
 * Then the three things the pattern does not give you for free:
 *   1. where add() lives (a leaf with add() that throws is an LSP violation)
 *   2. it must stay a TREE (a zone inside itself recurses forever; a spot in two zones counts twice)
 *   3. aggregates are recomputed on every call
 *
 * Run:  javac -Xlint:all -d out Main.java && java -cp out Main
 */
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

final class Before {
    static class Spot {
        final String type;
        boolean occupied;

        Spot(String type) { this.type = type; }
    }

    static class Floor {
        final List<Spot> spots = new ArrayList<>();

        int free() {
            int n = 0;
            for (Spot s : spots) if (!s.occupied) n++;   // loop #1
            return n;
        }
    }

    static class Lot {
        final List<Floor> floors = new ArrayList<>();

        int free() {
            int n = 0;
            for (Floor f : floors) n += f.free();   // loop #2: a wing inside a floor means editing Floor.free(), this loop, findFree(), capacity()...
            return n;
        }
    }

    /** The textbook "transparent" variant: add() on the common type. A leaf must inherit it, so it can only throw. */
    static abstract class TransparentSpace {
        void add(TransparentSpace child) { throw new UnsupportedOperationException("a leaf has no children"); }
    }

    static class TransparentSpot extends TransparentSpace {}
}

final class After {
    /** Shared state (the parent) is why this is an abstract class and not an interface (OOP section 7). */
    static abstract class Space {
        final String name;
        Zone parent;
        static int leafVisits;   // counts how often a leaf is asked, to show the recomputation

        Space(String name) { this.name = name; }

        abstract int capacity();

        abstract int free();

        abstract Optional<Spot> findFree(String vehicleType);
    }

    /** Leaf. Note: no add() here, so asking a Spot to hold children does not compile. */
    static class Spot extends Space {
        final String type;
        private boolean occupied;

        Spot(String name, String type) { super(name); this.type = type; }

        void park() { if (occupied) throw new IllegalStateException(name + " is taken"); occupied = true; }

        void leave() { occupied = false; }

        int capacity() { return 1; }

        int free() { leafVisits++; return occupied ? 0 : 1; }

        Optional<Spot> findFree(String vehicleType) { return !occupied && type.equals(vehicleType) ? Optional.of(this) : Optional.empty(); }
    }

    /** Composite. Holds Spaces, which may themselves be Zones. */
    static class Zone extends Space {
        private final List<Space> children = new ArrayList<>();

        Zone(String name) { super(name); }

        /** The tree invariant lives here, because this is the only place a child can be attached. */
        Zone add(Space child) {
            if (child.parent != null) throw new IllegalArgumentException(child.name + " already belongs to " + child.parent.name + " (a shared child would be counted twice)");
            for (Zone up = this; up != null; up = up.parent) {
                if (up == child) throw new IllegalArgumentException("a zone cannot contain itself or its own ancestor: " + child.name);
            }
            child.parent = this;
            children.add(child);
            return this;
        }

        int capacity() { return children.stream().mapToInt(Space::capacity).sum(); }

        int free() { return children.stream().mapToInt(Space::free).sum(); }

        Optional<Spot> findFree(String vehicleType) {
            for (Space c : children) {
                Optional<Spot> found = c.findFree(vehicleType);
                if (found.isPresent()) return found;
            }
            return Optional.empty();
        }
    }
}

public class Main {
    static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    static void expectIllegalArgument(Runnable action, String message) {
        try {
            action.run();
            throw new AssertionError(message);
        } catch (IllegalArgumentException expected) {
            System.out.println("rejected: " + expected.getMessage());
        }
    }

    public static void main(String[] args) {
        // ---- Before: works for exactly two levels ----
        Before.Lot oldLot = new Before.Lot();
        Before.Floor oldFloor = new Before.Floor();
        oldFloor.spots.add(new Before.Spot("CAR"));
        oldFloor.spots.add(new Before.Spot("CAR"));
        oldLot.floors.add(oldFloor);
        check(oldLot.free() == 2, "before: two levels, two loops");

        Before.TransparentSpace leaf = new Before.TransparentSpot();
        try {
            leaf.add(new Before.TransparentSpot());   // compiles; fails only when run
            throw new AssertionError("expected UnsupportedOperationException");
        } catch (UnsupportedOperationException expected) {
            System.out.println("before: transparent add() on a leaf compiles and then throws: " + expected.getMessage());
        }

        // ---- After ----
        After.Spot g1 = new After.Spot("G1", "CAR");
        After.Spot g2 = new After.Spot("G2", "CAR");
        After.Spot e1 = new After.Spot("E1", "EV");
        After.Spot e2 = new After.Spot("E2", "EV");
        After.Spot u1 = new After.Spot("U1", "CAR");
        After.Spot u2 = new After.Spot("U2", "BIKE");

        After.Zone ground = new After.Zone("ground").add(g1).add(g2);
        After.Zone upper = new After.Zone("upper").add(u1).add(u2);
        After.Zone lot = new After.Zone("lot").add(ground).add(upper);
        check(lot.capacity() == 4 && lot.free() == 4, "after: a lot is a zone of zones of spots");

        // The new requirement: an EV wing INSIDE the ground floor. No class is edited; the tree just gets deeper.
        After.Zone evWing = new After.Zone("ground EV wing").add(e1).add(e2);
        ground.add(evWing);
        check(lot.capacity() == 6, "after: a wing nested in a floor, counted by the existing code");
        check(lot.findFree("EV").orElseThrow() == e1, "after: findFree descends through the wing");

        e1.park();
        check(lot.free() == 5 && evWing.free() == 1 && ground.free() == 3, "after: every level answers for itself");
        check(lot.findFree("EV").orElseThrow() == e2, "after: next free EV spot");
        e2.park();
        check(lot.findFree("EV").isEmpty(), "after: no EV spot left");

        // ---- Rule 2: it must stay a tree ----
        expectIllegalArgument(() -> lot.add(lot), "a zone inside itself must be rejected");
        expectIllegalArgument(() -> evWing.add(lot), "an ancestor inside its descendant must be rejected");
        expectIllegalArgument(() -> upper.add(g1), "a spot in two zones must be rejected");

        // ---- Rule 3: aggregates are recomputed ----
        After.Space.leafVisits = 0;
        lot.free();
        check(After.Space.leafVisits == 6, "each free() call visits every leaf: " + After.Space.leafVisits);

        System.out.println("05_composite: all checks passed");
    }
}
