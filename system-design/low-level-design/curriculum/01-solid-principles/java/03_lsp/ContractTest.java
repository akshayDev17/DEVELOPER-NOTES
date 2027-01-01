/*
 * LSP check, step 3: ONE contract suite written against the BASE type, run unchanged on every subtype.
 * A failing clause is an LSP violation, found mechanically.
 *
 * Uses the "Before" types from Main.java (same folder, default package; their fields are protected,
 * which is readable from the same package).
 *
 * Run:  javac -d out Main.java ContractTest.java && java -cp out ContractTest
 */
import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

public class ContractTest {
    record Result(String subtype, String clause, boolean ok, String detail) { }

    static final List<Result> results = new ArrayList<>();

    /** The body returns null when the clause holds, or a message describing how it failed. */
    static void clause(String subtype, String name, Supplier<String> body) {
        try {
            String detail = body.get();
            results.add(new Result(subtype, name, detail == null, detail == null ? "" : detail));
        } catch (Throwable t) {
            results.add(new Result(subtype, name, false, "threw " + t.getClass().getSimpleName() + ": " + t.getMessage()));
        }
    }

    // ---- CONTRACT 1: Bird.fly()  (requires nothing; returns normally with "flies"; throws nothing) ----
    static void birdContract(String name, Supplier<Before.Bird> make) {
        clause(name, "fly() returns normally", () -> { make.get().fly(); return null; });
        clause(name, "fly() returns \"flies\"", () -> {
            String r = make.get().fly();
            return "flies".equals(r) ? null : "returned " + r;
        });
        clause(name, "migrate(List<Bird>) works for a flock containing it (client view)", () -> {
            int n = Before.migrate(List.of(make.get()));
            return n == 1 ? null : "flew " + n;
        });
    }

    // ---- CONTRACT 2: Rectangle  (setters change only their own side; width and height are independent) ----
    static void rectangleContract(String name, Supplier<Before.Rectangle> make) {
        clause(name, "setWidth(w) leaves height unchanged", () -> {
            Before.Rectangle r = make.get();
            r.setHeight(4);
            int before = r.height;
            r.setWidth(5);
            return r.height == before ? null : "height went " + before + " -> " + r.height;
        });
        clause(name, "setHeight(h) leaves width unchanged", () -> {
            Before.Rectangle r = make.get();
            r.setWidth(5);
            int before = r.width;
            r.setHeight(4);
            return r.width == before ? null : "width went " + before + " -> " + r.width;
        });
        clause(name, "after setWidth(5), setHeight(4): area() == 20 (client view)", () -> {
            int a = Before.stretch(make.get());
            return a == 20 ? null : "area was " + a;
        });
        clause(name, "invariant: width and height can differ", () -> {
            Before.Rectangle r = make.get();
            r.setWidth(5);
            r.setHeight(4);
            return r.width != r.height ? null : "width == height == " + r.width;
        });
    }

    public static void main(String[] args) {
        birdContract("Sparrow", Before.Sparrow::new);
        birdContract("Penguin", Before.Penguin::new);
        rectangleContract("Rectangle", Before.Rectangle::new);
        rectangleContract("Square", Before.Square::new);

        String last = "";
        boolean sparrowAndRectanglePass = true;
        for (Result r : results) {
            if (!r.subtype().equals(last)) {
                System.out.println("\n== " + r.subtype());
                last = r.subtype();
            }
            System.out.printf("  %-4s %s%s%n", r.ok() ? "PASS" : "FAIL", r.clause(), r.ok() ? "" : "  <-- " + r.detail());
            if (!r.ok() && (r.subtype().equals("Sparrow") || r.subtype().equals("Rectangle"))) sparrowAndRectanglePass = false;
        }

        // The suite must pass on the BASE-like types and fail on the violators; otherwise the suite is wrong.
        long penguinFails = results.stream().filter(r -> r.subtype().equals("Penguin") && !r.ok()).count();
        long squareFails = results.stream().filter(r -> r.subtype().equals("Square") && !r.ok()).count();
        if (!sparrowAndRectanglePass || penguinFails != 3 || squareFails != 4) {
            throw new AssertionError("unexpected contract results");
        }
        System.out.println("\n03_lsp contract suite: Sparrow and Rectangle pass; Penguin fails 3/3 and Square fails 4/4");
    }
}
