/*
 * ISP: no CLIENT should depend on methods it does not use. Prefer small role interfaces.
 *
 * Before: one fat Machine interface. A print-only client depends on scan() and fax(), and the
 *         simple printer is forced to implement them (here by throwing, which is also an LSP violation).
 * After:  Printable / Scannable / Faxable. Each class and each client names only what it needs.
 *         Interface names are capabilities (see OOP section 5), not IPrinter-style prefixes.
 *
 * Run:  javac -d out Main.java && java -cp out Main
 */
final class Before {
    interface Machine {
        String print(String doc);
        String scan();
        String fax(String doc);
    }

    static class SimplePrinter implements Machine {
        public String print(String doc) { return "printed " + doc; }
        public String scan() { throw new UnsupportedOperationException("not a scanner"); }
        public String fax(String doc) { throw new UnsupportedOperationException("not a fax"); }
    }

    /** Only prints, yet depends on the whole Machine contract: change fax() and this client is affected. */
    static String printReport(Machine m) { return m.print("report"); }
}

final class After {
    interface Printable { String print(String doc); }
    interface Scannable { String scan(); }
    interface Faxable { String fax(String doc); }

    static class SimplePrinter implements Printable {
        public String print(String doc) { return "printed " + doc; }
    }

    static class AllInOne implements Printable, Scannable, Faxable {
        public String print(String doc) { return "printed " + doc; }
        public String scan() { return "scanned"; }
        public String fax(String doc) { return "faxed " + doc; }
    }

    /** Depends on exactly one capability. Both classes above can be passed in. */
    static String printReport(Printable p) { return p.print("report"); }
}

public class Main {
    static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    public static void main(String[] args) {
        Before.SimplePrinter oldPrinter = new Before.SimplePrinter();
        check(Before.printReport(oldPrinter).equals("printed report"), "before: printing works");
        try {
            oldPrinter.scan();
            throw new AssertionError("expected scan() to throw");
        } catch (UnsupportedOperationException expected) {
            System.out.println("before: SimplePrinter.scan() -> " + expected.getMessage());
        }

        check(After.printReport(new After.SimplePrinter()).equals("printed report"), "after: simple printer");
        check(After.printReport(new After.AllInOne()).equals("printed report"), "after: all-in-one");
        check(new After.AllInOne().scan().equals("scanned"), "after: scanning needs a Scannable");

        System.out.println("04_isp: all checks passed");
    }
}
