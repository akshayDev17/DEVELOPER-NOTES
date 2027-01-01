/*
 * Abstract Factory: one object that creates a FAMILY of products that must be used together.
 *
 * Before: ExitDesk takes the plate validator, tariff and receipt formatter as three independent arguments,
 *         each chosen from its own config flag. A mixed set compiles, runs, and prints euros labelled as rupees.
 * After:  ExitDesk takes ONE RegionFactory. A mixed set cannot be built, and a new region is one new factory
 *         (plus its products) with ExitDesk untouched.
 * Cost:   adding a new KIND of product (say a holiday calendar) edits RegionFactory and every implementation.
 *
 * All amounts are in minor units (paise, cents) as long, so there is no floating point in the money path.
 * Rates and plate formats are illustrative, not real tariffs.
 *
 * Run:  javac -Xlint:all -d out Main.java && java -cp out Main
 */
import java.util.regex.Pattern;

// three product kinds
interface PlateValidator { boolean isValid(String plate); }
interface Tariff { long feeMinor(int hours); }
interface ReceiptFormatter { String format(String plate, long feeMinor); }

/** The abstract factory: owned by the client side, says "give me a consistent set". */
interface RegionFactory {
    PlateValidator plateValidator();
    Tariff tariff();
    ReceiptFormatter receipt();

    /** The single place that picks a family, called once at startup. */
    static RegionFactory forRegion(String code) {
        return switch (code) {
            case "IN" -> new IndiaFactory();
            case "EU" -> new EuFactory();
            default -> throw new IllegalArgumentException("unknown region " + code);
        };
    }
}

// family 1: India
final class IndiaPlates implements PlateValidator {
    private static final Pattern FORMAT = Pattern.compile("[A-Z]{2}\\d{2}[A-Z]{1,2}\\d{4}");
    public boolean isValid(String plate) { return FORMAT.matcher(plate).matches(); }
}
final class IndiaTariff implements Tariff {
    public long feeMinor(int hours) { return 2000L * hours; }                  // 20.00 rupees per hour
}
final class IndiaReceipt implements ReceiptFormatter {
    public String format(String plate, long feeMinor) {
        return String.format("%s: Rs %d.%02d incl. GST @18%%", plate, feeMinor / 100, feeMinor % 100);
    }
}
final class IndiaFactory implements RegionFactory {
    public PlateValidator plateValidator() { return new IndiaPlates(); }
    public Tariff tariff() { return new IndiaTariff(); }
    public ReceiptFormatter receipt() { return new IndiaReceipt(); }
}

// family 2: a made-up EU region
final class EuPlates implements PlateValidator {
    private static final Pattern FORMAT = Pattern.compile("[A-Z]{1,3}-[A-Z]{1,2} \\d{1,4}");
    public boolean isValid(String plate) { return FORMAT.matcher(plate).matches(); }
}
final class EuTariff implements Tariff {
    public long feeMinor(int hours) { return 250L * hours; }                   // 2.50 euro per hour
}
final class EuReceipt implements ReceiptFormatter {
    public String format(String plate, long feeMinor) {
        return String.format("%s: EUR %d.%02d incl. VAT @19%%", plate, feeMinor / 100, feeMinor % 100);
    }
}
final class EuFactory implements RegionFactory {
    public PlateValidator plateValidator() { return new EuPlates(); }
    public Tariff tariff() { return new EuTariff(); }
    public ReceiptFormatter receipt() { return new EuReceipt(); }
}

final class Before {
    /** Three independent choices: nothing says they belong together. */
    static final class ExitDesk {
        private final PlateValidator plates;
        private final Tariff tariff;
        private final ReceiptFormatter receipt;

        ExitDesk(PlateValidator plates, Tariff tariff, ReceiptFormatter receipt) {
            this.plates = plates; this.tariff = tariff; this.receipt = receipt;
        }

        String checkout(String plate, int hours) {
            if (!plates.isValid(plate)) throw new IllegalArgumentException("invalid plate " + plate);
            return receipt.format(plate, tariff.feeMinor(hours));
        }
    }
}

final class After {
    static final class ExitDesk {
        private final PlateValidator plates;
        private final Tariff tariff;
        private final ReceiptFormatter receipt;

        ExitDesk(RegionFactory region) {                       // one decision, consistent by construction
            this.plates = region.plateValidator();
            this.tariff = region.tariff();
            this.receipt = region.receipt();
        }

        String checkout(String plate, int hours) {
            if (!plates.isValid(plate)) throw new IllegalArgumentException("invalid plate " + plate);
            return receipt.format(plate, tariff.feeMinor(hours));
        }
    }
}

public class Main {
    static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    public static void main(String[] args) {
        // Before: a mixed family compiles and runs; 2 hours at the EU tariff, labelled in rupees
        Before.ExitDesk mixed = new Before.ExitDesk(new IndiaPlates(), new EuTariff(), new IndiaReceipt());
        String wrong = mixed.checkout("KA01AB1234", 2);
        System.out.println("before: " + wrong);
        check(wrong.equals("KA01AB1234: Rs 5.00 incl. GST @18%"), "before: euros printed as rupees");

        // After: one factory, one family
        String india = new After.ExitDesk(RegionFactory.forRegion("IN")).checkout("KA01AB1234", 2);
        String eu = new After.ExitDesk(RegionFactory.forRegion("EU")).checkout("B-AB 1234", 2);
        System.out.println("after:  " + india);
        System.out.println("after:  " + eu);
        check(india.equals("KA01AB1234: Rs 40.00 incl. GST @18%"), "after: india");
        check(eu.equals("B-AB 1234: EUR 5.00 incl. VAT @19%"), "after: eu");

        // The family also rejects plates from the other family
        try {
            new After.ExitDesk(RegionFactory.forRegion("EU")).checkout("KA01AB1234", 1);
            throw new AssertionError("an EU desk must reject an Indian plate");
        } catch (IllegalArgumentException expected) {
            System.out.println("after:  " + expected.getMessage());
        }

        System.out.println("02_abstract_factory: all checks passed");
    }
}
