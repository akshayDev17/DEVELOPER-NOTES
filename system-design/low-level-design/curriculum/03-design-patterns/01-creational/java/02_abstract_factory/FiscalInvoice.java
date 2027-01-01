/*
 * The problem the family fix creates: one desk, every region, and rules that differ per region.
 *
 * Companion to Main.java. Main.java stops at the family -- After.ExitDesk takes ONE RegionFactory,
 * so a mixed set of products cannot be built. This file is about what that fix costs downstream.
 *
 * WHY THE PROBLEM IS NEW
 *   Before the family fix, "the region" was not something the code knew: a desk belonged to one
 *   deployment and carried that region's rules in its own code path. After the fix there is ONE
 *   desk serving every region through one code path, so anything region-specific now has to be
 *   expressed inside that path -- or not at all.
 *
 * THE REQUIREMENT: invoice identity
 *   India must print a GSTIN, the EU a VAT-ID, the US an EIN.
 *
 *   LadderDesk keeps the region code and branches: if IN ... else if EU ... else nothing.
 *     - the desk learns an identity the family already knew
 *     - one branch per region, inside the algorithm every region shares
 *     - a region added after the ladder was written is skipped in silence (the US below)
 *
 *   ColumnDesk gets the note from the family: FiscalProfile is a NEW COLUMN.
 *     - no region code in the desk, no branch in the algorithm
 *     - a region cannot omit it: fiscal() is abstract, so an incomplete factory does not compile
 *     - the cost is the column cost the README already prices: RegionFactory + every row, once
 *
 * Trimmed family: Main.java's three products minus PlateValidator, because the variety under test
 * here is the invoice note; Tariff and ReceiptFormatter carry the rest of the algorithm.
 *
 * Run:  javac -Xlint:all -d out FiscalInvoice.java && java -cp out FiscalInvoice
 */

// ---- product kinds. FiscalProfile is the new one -- Main.java has the other two. ------------
interface Tariff { long feeMinor(int hours); }
interface ReceiptFormatter { String format(String plate, long feeMinor); }

/** The column: what a region must print on a compliant invoice. */
interface FiscalProfile { String invoiceNote(long feeMinor); }

// ---- India ---------------------------------------------------------------------------------
final class IndiaTariff implements Tariff {
    public long feeMinor(int hours) { return 2000L * hours; }                  // 20.00 rupees/hour
}
final class IndiaReceipt implements ReceiptFormatter {
    public String format(String plate, long feeMinor) {
        return String.format("%s: Rs %d.%02d incl. GST @18%%", plate, feeMinor / 100, feeMinor % 100);
    }
}
final class IndiaGstin implements FiscalProfile {
    public String invoiceNote(long feeMinor) { return "GSTIN 29ABCDE1234F1Z5"; }
}

// ---- EU ------------------------------------------------------------------------------------
final class EuTariff implements Tariff {
    public long feeMinor(int hours) { return 250L * hours; }                   // 2.50 euro/hour
}
final class EuReceipt implements ReceiptFormatter {
    public String format(String plate, long feeMinor) {
        return String.format("%s: EUR %d.%02d incl. VAT @19%%", plate, feeMinor / 100, feeMinor % 100);
    }
}
final class EuVatId implements FiscalProfile {
    public String invoiceNote(long feeMinor) { return "VAT-ID DE123456789"; }
}

// ---- US: the region added after the ladder was written -------------------------------------
final class UsaTariff implements Tariff {
    public long feeMinor(int hours) { return 300L * hours; }                   // 3.00 dollars/hour
}
final class UsaReceipt implements ReceiptFormatter {
    public String format(String plate, long feeMinor) {
        return String.format("%s: USD %d.%02d incl. sales tax @8%%", plate, feeMinor / 100, feeMinor % 100);
    }
}
final class UsaEin implements FiscalProfile {
    public String invoiceNote(long feeMinor) { return "EIN 12-3456789"; }
}

// ---- the family ----------------------------------------------------------------------------
/** What Main.java's fix gives you: a consistent set of products from one decision. */
interface RegionFactory {
    Tariff tariff();
    ReceiptFormatter receipt();
}

/**
 * The column, as a second interface so both designs fit in one file.
 *
 * A real change would add fiscal() to RegionFactory and edit every factory -- that edit is
 * exactly the cost this file is about. The second interface just keeps the ladder design
 * compiling next to it.
 */
interface FiscalRegionFactory extends RegionFactory {
    FiscalProfile fiscal();
}

final class IndiaFactory implements FiscalRegionFactory {
    public Tariff tariff() { return new IndiaTariff(); }
    public ReceiptFormatter receipt() { return new IndiaReceipt(); }
    public FiscalProfile fiscal() { return new IndiaGstin(); }
}
final class EuFactory implements FiscalRegionFactory {
    public Tariff tariff() { return new EuTariff(); }
    public ReceiptFormatter receipt() { return new EuReceipt(); }
    public FiscalProfile fiscal() { return new EuVatId(); }
}
final class UsaFactory implements FiscalRegionFactory {
    public Tariff tariff() { return new UsaTariff(); }
    public ReceiptFormatter receipt() { return new UsaReceipt(); }
    public FiscalProfile fiscal() { return new UsaEin(); }
}

// ---- the two desks -------------------------------------------------------------------------
/** Naive: the region code comes back into the shared algorithm. */
final class LadderDesk {
    private final RegionFactory family;
    private final String code;                       // an identity the family already had

    LadderDesk(RegionFactory family, String code) { this.family = family; this.code = code; }

    private String invoiceNote() {
        // every new region is another branch here, in a method that every region shares
        if (code.equals("IN")) return "GSTIN 29ABCDE1234F1Z5";
        else if (code.equals("EU")) return "VAT-ID DE123456789";
        return "";                                   // the US was added after this ladder
    }

    String checkout(String plate, int hours) {
        long fee = family.tariff().feeMinor(hours);
        String text = family.receipt().format(plate, fee);
        String note = invoiceNote();
        return note.isEmpty() ? text : text + " [" + note + "]";
    }
}

/** The fix: the note is a product of the family, so the desk never learns the region. */
final class ColumnDesk {
    private final FiscalRegionFactory family;

    ColumnDesk(FiscalRegionFactory family) { this.family = family; }

    String checkout(String plate, int hours) {
        long fee = family.tariff().feeMinor(hours);
        String text = family.receipt().format(plate, fee);
        String note = family.fiscal().invoiceNote(fee);   // no code, no branch
        return note.isEmpty() ? text : text + " [" + note + "]";
    }
}

// ---- the run -------------------------------------------------------------------------------
public class FiscalInvoice {
    static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    public static void main(String[] args) {
        FiscalRegionFactory[] families = { new IndiaFactory(), new EuFactory(), new UsaFactory() };
        String[] codes = { "IN", "EU", "US" };
        String[] plates = { "KA01AB1234", "B-AB 1234", "ABC1234" };

        System.out.println("the same desk requirement, both designs:");
        for (int i = 0; i < families.length; i++) {
            String column = new ColumnDesk(families[i]).checkout(plates[i], 2);
            String ladder = new LadderDesk(families[i], codes[i]).checkout(plates[i], 2);
            System.out.println("  " + codes[i] + "  column -> " + column);
            System.out.println("  " + codes[i] + "  ladder -> " + ladder);
        }

        // the two designs agree wherever the ladder was actually updated
        check(new ColumnDesk(new IndiaFactory()).checkout("KA01AB1234", 2)
                .equals("KA01AB1234: Rs 40.00 incl. GST @18% [GSTIN 29ABCDE1234F1Z5]"), "IN column");
        check(new ColumnDesk(new EuFactory()).checkout("B-AB 1234", 2)
                .equals("B-AB 1234: EUR 5.00 incl. VAT @19% [VAT-ID DE123456789]"), "EU column");
        check(new LadderDesk(new IndiaFactory(), "IN").checkout("KA01AB1234", 2).contains("[GSTIN"),
                "IN: both designs agree");

        // and they disagree the moment a region arrives that the ladder predates: silent by design
        String ladderUs = new LadderDesk(new UsaFactory(), "US").checkout("ABC1234", 2);
        String columnUs = new ColumnDesk(new UsaFactory()).checkout("ABC1234", 2);
        System.out.println("  US  ladder raised nothing and printed no note: the region postdates the ladder");
        check(!ladderUs.contains("EIN"), "ladder: the new region is skipped in silence");
        check(columnUs.contains("EIN 12-3456789"), "column: the new region supplied its own note");

        // the fix in that design is a third branch inside shared code; in this one, nothing at all
        System.out.println("cost of US support: ladder = one more branch inside LadderDesk.invoiceNote (shared);");
        System.out.println("                    column = UsaEin + UsaFactory, and the desk is not touched");

        // forgetting the column in Java is a compile error, not a run-time one: see the note below
        System.out.println("a factory that forgot the column -> does not compile "
                + "(IndiaFactory is not abstract and does not override abstract method fiscal())");

        System.out.println("FiscalInvoice: all checks passed");
    }
}

/*
 * Deliberately NOT written, because it would break the build rather than demonstrate anything:
 *
 *   final class UnfinishedUsaFactory implements FiscalRegionFactory { ...no fiscal()... }
 *
 *   FiscalInvoice.java: error: UnfinishedUsaFactory is not abstract and does not override
 *   abstract method fiscal() in FiscalRegionFactory
 *
 * In Python the same omission is a TypeError at instantiation; see fiscal_invoice.py.
 */
