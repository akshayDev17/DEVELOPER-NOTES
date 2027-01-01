/*
 * DIP: high-level policy must not depend on low-level detail; BOTH depend on an abstraction,
 * and the abstraction is shaped by what the high-level side needs.
 *
 * Before: ReportGenerator does `new Database()` itself. It cannot be tested without a database,
 *         and switching the source means editing it.
 * After:  ReportGenerator takes a DataSource through its constructor. DatabaseSource, FileSource
 *         and a test fake all plug in; ReportGenerator is never edited.
 *
 * Run:  javac -d out Main.java && java -cp out Main
 */
import java.util.List;

final class Before {
    static class Database {
        List<String> rows() { throw new IllegalStateException("no database available in this environment"); }
    }

    static class ReportGenerator {
        private final Database db = new Database();         // hard-wired to the concrete class

        String generate() { return "report: " + String.join(", ", db.rows()); }
    }
}

final class After {
    /** Owned by the report side: it says what ReportGenerator needs, nothing about databases. */
    interface DataSource { List<String> rows(); }

    static class ReportGenerator {
        private final DataSource source;

        ReportGenerator(DataSource source) { this.source = source; }   // dependency injected

        String generate() { return "report: " + String.join(", ", source.rows()); }
    }

    // Low-level details that implement the high-level side's interface.
    static class DatabaseSource implements DataSource {
        public List<String> rows() { return List.of("db-1", "db-2"); }   // stands in for a real query
    }

    static class FileSource implements DataSource {
        public List<String> rows() { return List.of("file-1"); }
    }

    static class FakeSource implements DataSource {
        public List<String> rows() { return List.of("fake-1", "fake-2", "fake-3"); }
    }
}

public class Main {
    static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    public static void main(String[] args) {
        try {
            new Before.ReportGenerator().generate();
            throw new AssertionError("expected the hard-wired database to fail");
        } catch (IllegalStateException expected) {
            System.out.println("before: cannot even test it: " + expected.getMessage());
        }

        check(new After.ReportGenerator(new After.FakeSource()).generate().equals("report: fake-1, fake-2, fake-3"), "after: test with a fake");
        check(new After.ReportGenerator(new After.DatabaseSource()).generate().equals("report: db-1, db-2"), "after: database");
        check(new After.ReportGenerator(new After.FileSource()).generate().equals("report: file-1"), "after: file, no edit to the generator");

        System.out.println("05_dip: all checks passed");
    }
}
