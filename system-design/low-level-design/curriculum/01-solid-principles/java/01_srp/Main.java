/*
 * SRP: a class should have ONE reason to change (one stakeholder whose requests change it).
 *
 * Before: Invoice holds the data AND the print layout. Accounting changes the total rules;
 *         the designer changes the layout. Two different reasons, one class.
 * After:  Invoice (data + total) and InvoicePrinter (layout). A new layout is a new class.
 *
 * Run:  javac -d out Main.java && java -cp out Main
 */
import java.util.List;

record Line(String description, int quantity, double unitPrice) {
    double amount() { return quantity * unitPrice; }
}

final class Before {
    /** Reason to change #1: how totals are computed. Reason to change #2: how it is printed. */
    static class Invoice {
        private final List<Line> lines;

        Invoice(List<Line> lines) { this.lines = lines; }

        double total() { return lines.stream().mapToDouble(Line::amount).sum(); }

        String print() {
            StringBuilder out = new StringBuilder("-".repeat(32)).append("\n");
            for (Line l : lines) {
                out.append(String.format("| %-8s | %2d | %6.2f |\n", l.description(), l.quantity(), l.amount()));
            }
            return out.append("-".repeat(32)).append("\n").append(String.format("total %.2f", total())).toString();
        }
    }
}

final class After {
    /** Changes only when the accounting rules change. */
    static class Invoice {
        private final List<Line> lines;

        Invoice(List<Line> lines) { this.lines = lines; }

        List<Line> lines() { return lines; }
        double total() { return lines.stream().mapToDouble(Line::amount).sum(); }
    }

    /** Changes only when the print layout changes. */
    static class InvoicePrinter {
        String render(Invoice invoice) {
            StringBuilder out = new StringBuilder("-".repeat(32)).append("\n");
            for (Line l : invoice.lines()) {
                out.append(String.format("| %-8s | %2d | %6.2f |\n", l.description(), l.quantity(), l.amount()));
            }
            return out.append("-".repeat(32)).append("\n").append(String.format("total %.2f", invoice.total())).toString();
        }
    }

    /** Feature request: a one-line layout. New class; Invoice and InvoicePrinter are not edited. */
    static class CompactInvoicePrinter {
        String render(Invoice invoice) {
            return invoice.lines().size() + " lines, total " + String.format("%.2f", invoice.total());
        }
    }
}

public class Main {
    static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    public static void main(String[] args) {
        List<Line> lines = List.of(new Line("Widget", 2, 5.00), new Line("Gadget", 1, 12.50));

        Before.Invoice before = new Before.Invoice(lines);
        After.Invoice after = new After.Invoice(lines);
        String printed = new After.InvoicePrinter().render(after);

        System.out.println(printed);
        check(after.total() == 22.5, "total");
        check(before.print().equals(printed), "same output before and after the split");

        String compact = new After.CompactInvoicePrinter().render(after);
        System.out.println(compact);
        check(compact.equals("2 lines, total 22.50"), "compact layout added without editing Invoice");

        System.out.println("01_srp: all checks passed");
    }
}
