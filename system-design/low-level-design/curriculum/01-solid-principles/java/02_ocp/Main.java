/*
 * OCP: add behaviour by ADDING code, not by editing code that already works.
 *
 * Before: processPayment(String type, ...) is an if/else chain. A new type edits it, and a
 *         typo ("Upi") falls through silently.
 * After:  PaymentMethod interface + one class per method. Bitcoin is a new class; the
 *         processor is not touched. (Same code as the notes in ../../OCP Violation/, made runnable.)
 *
 * Run:  javac -d out Main.java && java -cp out Main
 */
import java.util.Map;

final class Before {
    static class PaymentProcessor {
        String processPayment(String type, double amount) {
            if (type.equals("CREDIT_CARD")) return "card:" + amount;
            else if (type.equals("UPI")) return "upi:" + amount;
            // New requirement (bitcoin) means editing this method and re-testing card and UPI.
            else return "unsupported payment type: " + type;       // silent failure
        }
    }
}

final class After {
    interface PaymentMethod { String pay(double amount); }

    static class CreditCardPayment implements PaymentMethod {
        public String pay(double amount) { return "card:" + amount; }
    }

    static class UpiPayment implements PaymentMethod {
        public String pay(double amount) { return "upi:" + amount; }
    }

    /** Never edited when a payment method is added. */
    static class PaymentProcessor {
        String processPayment(PaymentMethod method, double amount) { return method.pay(amount); }
    }

    // ---- v2: the new requirement. Nothing above this line changes. ----
    static class BitcoinPayment implements PaymentMethod {
        public String pay(double amount) { return "btc:" + amount; }
    }
}

public class Main {
    static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    public static void main(String[] args) {
        Before.PaymentProcessor before = new Before.PaymentProcessor();
        check(before.processPayment("UPI", 100).equals("upi:100.0"), "before: works");
        check(before.processPayment("BITCOIN", 100).startsWith("unsupported"), "before: new type needs an edit");
        check(before.processPayment("Upi", 100).startsWith("unsupported"), "before: a typo fails silently");

        After.PaymentProcessor processor = new After.PaymentProcessor();
        check(processor.processPayment(new After.UpiPayment(), 100).equals("upi:100.0"), "after: UPI");
        check(processor.processPayment(new After.BitcoinPayment(), 100).equals("btc:100.0"), "after: bitcoin, processor untouched");

        // Something must still choose the implementation. That wiring is the one place that grows.
        Map<String, After.PaymentMethod> registry = Map.of(
                "CREDIT_CARD", new After.CreditCardPayment(),
                "UPI", new After.UpiPayment(),
                "BITCOIN", new After.BitcoinPayment());           // <- the only line added for bitcoin
        check(processor.processPayment(registry.get("BITCOIN"), 1).equals("btc:1.0"), "registry lookup");

        System.out.println("02_ocp: all checks passed");
    }
}
