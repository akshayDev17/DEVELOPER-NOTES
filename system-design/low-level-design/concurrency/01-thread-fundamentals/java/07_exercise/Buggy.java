/*
 * Design exercise (paper): this class passes every single-threaded test. Find the concurrency hazards.
 * The README asks you to name each one, say whether it is a safety or a liveness failure, and propose a fix.
 *
 * main() only runs the single-threaded smoke test, to show that nothing here fails without a second thread.
 * Do NOT run displayLoop(): it never returns.
 *
 * Run:  javac -Xlint:all -d out Buggy.java && java -cp out Buggy
 */
import java.util.HashMap;
import java.util.Map;

public class Buggy {
    private int free = 3;
    private boolean dirty;                                        // set when `free` changes; the display thread polls it
    private final Map<String, Integer> spotOfPlate = new HashMap<>();
    private final Object floor1 = new Object(), floor2 = new Object();

    boolean park(String plate) {                                  // called by every gate thread
        if (free > 0) {
            free--;
            dirty = true;
            spotOfPlate.put(plate, free);
            return true;
        }
        return false;
    }

    void displayLoop() {                                          // runs on the display thread
        while (true) {
            if (dirty) {
                dirty = false;
                System.out.println("free: " + free);
            }
        }
    }

    void rebalance(boolean up) {                                  // valets call rebalance(true) and rebalance(false)
        Object first = up ? floor1 : floor2;
        Object second = up ? floor2 : floor1;
        synchronized (first) {
            synchronized (second) {
                // move one car between the floors
            }
        }
    }

    public static void main(String[] args) {
        Buggy lot = new Buggy();
        boolean a = lot.park("A"), b = lot.park("B"), c = lot.park("C"), d = lot.park("D");
        lot.rebalance(true);
        lot.rebalance(false);
        if (!(a && b && c && !d)) throw new AssertionError("single-threaded smoke test failed");
        System.out.println("single-threaded smoke test: OK (3 cars parked, 4th rejected, rebalance both ways)");
    }
}
