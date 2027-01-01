import java.util.List;

/*
 * Reuse by inheritance vs reuse by composition: count the vehicles that come through an entry gate.
 * Run:  javac Composition.java && java Composition
 */
public class Composition {
    interface Parkable { void assign(String vehicle); }

    static class RegularSpot implements Parkable {
        private String vehicle;
        public void assign(String v) { vehicle = v; }
    }
    static class EvSpot extends RegularSpot {
        @Override public void assign(String v) {
            super.assign(v);
            System.out.println("charging");
        }
    }

    record Arrival(Parkable spot, String vehicle) {}

    interface Admitting {
        void admit(Parkable spot, String vehicle);
        void admitAll(List<Arrival> arrivals);
    }

    /** The class being reused. Note: admitAll() is implemented by calling this.admit() (a private detail). */
    static class EntryGate implements Admitting {
        public void admit(Parkable spot, String vehicle) { spot.assign(vehicle); }
        public void admitAll(List<Arrival> arrivals) {
            for (Arrival a : arrivals) admit(a.spot(), a.vehicle());   // self-use: calls this.admit()
        }
    }

    /** INHERITANCE: counts entries by overriding admit() and admitAll(). */
    static class InheritedCountingGate extends EntryGate {
        private int entries = 0;
        int entries() { return entries; }
        @Override public void admit(Parkable spot, String vehicle) { entries++; super.admit(spot, vehicle); }
        @Override public void admitAll(List<Arrival> arrivals) {
            entries += arrivals.size();
            super.admitAll(arrivals);                      // calls this.admit(), the override: counts AGAIN
        }
    }

    /** COMPOSITION: holds a gate and delegates. The held gate never calls back into this wrapper. */
    static class CountingGate implements Admitting {
        private final Admitting inner;                     // held by the interface, so any gate fits
        private int entries = 0;
        int entries() { return entries; }
        CountingGate(Admitting inner) { this.inner = inner; }
        public void admit(Parkable spot, String vehicle) { entries++; inner.admit(spot, vehicle); }
        public void admitAll(List<Arrival> arrivals) {
            entries += arrivals.size();
            inner.admitAll(arrivals);                      // calls inner.admit(), NOT this.admit()
        }
    }

    public static void main(String[] args) {
        List<Arrival> arriving = List.of(new Arrival(new RegularSpot(), "KA-01"),
                                         new Arrival(new EvSpot(), "KA-02"),
                                         new Arrival(new RegularSpot(), "KA-03"));

        InheritedCountingGate byInheritance = new InheritedCountingGate();
        byInheritance.admitAll(arriving);
        System.out.println("inheritance: entries = " + byInheritance.entries() + "  (expected 3)");

        CountingGate byComposition = new CountingGate(new EntryGate());
        byComposition.admitAll(arriving);
        System.out.println("composition: entries = " + byComposition.entries() + "  (expected 3)");
    }
}
