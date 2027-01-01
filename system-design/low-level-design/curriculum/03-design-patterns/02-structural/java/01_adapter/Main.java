/*
 * ADAPTER: make something whose interface does NOT match what your code expects usable through
 * the interface your code DOES expect. It translates; it does not add business rules.
 *
 * Before: CheckoutService switches on the gateway name and calls each vendor SDK directly.
 *         Vendor units and failure styles leak into business code: Stripe-like wants cents, PayPal-like
 *         wants a decimal string in major units, so passing cents to PayPal charges 100x. A new
 *         vendor edits the method.
 * After:  PaymentProcessor (owned by the checkout side) + one object adapter per vendor. Adapters own
 *         unit conversion and error translation. A third vendor is a new class; nothing else is edited.
 *
 * The three "SDKs" below are FAKES with deliberately different shapes. They are not the real vendors' APIs.
 *
 * Run:  javac -Xlint:all -d out Main.java && java -cp out Main
 */
import java.io.IOException;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Currency;
import java.util.List;

/** Fake third-party SDKs: three different shapes for "take a payment". We do not own these. */
final class Vendors {
    /** Style 1: minor units (cents), returns an id, signals a decline with an unchecked exception. */
    static class StripeLikeClient {
        final List<String> calls = new ArrayList<>();

        String createCharge(long amountMinorUnits, String currency) {
            calls.add(amountMinorUnits + " " + currency);
            if (amountMinorUnits > 500_000) throw new CardDeclinedException("over limit");
            return "ch_" + calls.size();
        }
    }

    static class CardDeclinedException extends RuntimeException {
        private static final long serialVersionUID = 1L;

        CardDeclinedException(String message) { super(message); }
    }

    /** Style 2: major units as a decimal STRING, status-code object, checked exception on network trouble. */
    static class PayPalLikeSdk {
        final List<String> calls = new ArrayList<>();
        boolean networkDown = false;

        PayPalResult makePayment(String amountMajorUnits, String currencyCode) throws IOException {
            calls.add(amountMajorUnits + " " + currencyCode);
            if (networkDown) throw new IOException("connection reset");
            if (new BigDecimal(amountMajorUnits).compareTo(new BigDecimal("1000")) > 0) return new PayPalResult(51, null);
            return new PayPalResult(0, "pp_" + calls.size());
        }
    }

    record PayPalResult(int statusCode, String transactionId) {}   // 0 = ok, 51 = insufficient funds

    /** Style 3: null signals failure. */
    static class RazorpayLikeClient {
        String createOrder(long subunits) { return subunits > 100_000 ? null : "order_" + subunits; }
    }
}

final class Before {
    /** Business code that knows every vendor. */
    static class CheckoutService {
        private final Vendors.StripeLikeClient stripe;
        private final Vendors.PayPalLikeSdk paypal;

        CheckoutService(Vendors.StripeLikeClient stripe, Vendors.PayPalLikeSdk paypal) { this.stripe = stripe; this.paypal = paypal; }

        String pay(String gateway, long cents, String currency) {
            if (gateway.equals("stripe")) {
                try {
                    return "ok:" + stripe.createCharge(cents, currency);
                } catch (Vendors.CardDeclinedException e) {
                    return "failed:" + e.getMessage();
                }
            } else if (gateway.equals("paypal")) {
                try {
                    Vendors.PayPalResult r = paypal.makePayment(String.valueOf(cents), currency);   // BUG: cents passed as major units
                    return r.statusCode() == 0 ? "ok:" + r.transactionId() : "failed:" + r.statusCode();
                } catch (IOException e) {
                    return "failed:unreachable";
                }
            }
            return "unsupported gateway: " + gateway;   // a third vendor means editing this method
        }
    }
}

final class After {
    /** Shaped by what CHECKOUT needs, not by any vendor (this is DIP: the interface belongs to the consumer). */
    interface PaymentProcessor {
        PaymentResult charge(long amountMinorUnits, String currency);
    }

    enum Failure { DECLINED, UNAVAILABLE }

    record PaymentResult(boolean ok, String reference, Failure failure) {
        static PaymentResult success(String reference) { return new PaymentResult(true, reference, null); }
        static PaymentResult failed(Failure failure) { return new PaymentResult(false, null, failure); }
    }

    /** Object adapter: HOLDS the vendor client (composition, the composition-over-inheritance module) and translates. */
    static class StripeAdapter implements PaymentProcessor {
        private final Vendors.StripeLikeClient client;

        StripeAdapter(Vendors.StripeLikeClient client) { this.client = client; }

        public PaymentResult charge(long amountMinorUnits, String currency) {
            try {
                return PaymentResult.success(client.createCharge(amountMinorUnits, currency));
            } catch (Vendors.CardDeclinedException e) {
                return PaymentResult.failed(Failure.DECLINED);
            }
        }
    }

    static class PayPalAdapter implements PaymentProcessor {
        private final Vendors.PayPalLikeSdk sdk;

        PayPalAdapter(Vendors.PayPalLikeSdk sdk) { this.sdk = sdk; }

        public PaymentResult charge(long amountMinorUnits, String currency) {
            int fractionDigits = Currency.getInstance(currency).getDefaultFractionDigits();      // USD 2, JPY 0
            String major = BigDecimal.valueOf(amountMinorUnits, fractionDigits).toPlainString();  // no double arithmetic
            try {
                Vendors.PayPalResult r = sdk.makePayment(major, currency);
                return r.statusCode() == 0 ? PaymentResult.success(r.transactionId()) : PaymentResult.failed(Failure.DECLINED);
            } catch (IOException e) {
                return PaymentResult.failed(Failure.UNAVAILABLE);
            }
        }
    }

    /** Checkout depends only on the interface. */
    static class CheckoutService {
        private final PaymentProcessor processor;

        CheckoutService(PaymentProcessor processor) { this.processor = processor; }

        String pay(long cents, String currency) {
            PaymentResult r = processor.charge(cents, currency);
            return r.ok() ? "ok:" + r.reference() : "failed:" + r.failure();
        }
    }

    // ---- v2: a third vendor with a third failure style. Nothing above this line changes. ----
    static class RazorpayAdapter implements PaymentProcessor {
        private final Vendors.RazorpayLikeClient client;

        RazorpayAdapter(Vendors.RazorpayLikeClient client) { this.client = client; }

        public PaymentResult charge(long amountMinorUnits, String currency) {
            String id = client.createOrder(amountMinorUnits);
            return id == null ? PaymentResult.failed(Failure.DECLINED) : PaymentResult.success(id);
        }
    }

    // ---- the other form: CLASS adapter (inherits the vendor). Shown only to see what it costs. ----
    static class StripeClassAdapter extends Vendors.StripeLikeClient implements PaymentProcessor {
        public PaymentResult charge(long amountMinorUnits, String currency) {
            try {
                return PaymentResult.success(createCharge(amountMinorUnits, currency));
            } catch (Vendors.CardDeclinedException e) {
                return PaymentResult.failed(Failure.DECLINED);
            }
        }
    }
}

public class Main {
    static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    public static void main(String[] args) {
        // ---- Before ----
        Vendors.StripeLikeClient stripe0 = new Vendors.StripeLikeClient();
        Vendors.PayPalLikeSdk paypal0 = new Vendors.PayPalLikeSdk();
        Before.CheckoutService before = new Before.CheckoutService(stripe0, paypal0);
        check(before.pay("stripe", 2500, "USD").equals("ok:ch_1"), "before: stripe works");
        before.pay("paypal", 2500, "USD");
        check(paypal0.calls.get(0).equals("2500 USD"), "before: PayPal received 2500 MAJOR units, i.e. 2500.00 USD for a 25.00 USD charge");
        check(before.pay("razorpay", 2500, "INR").startsWith("unsupported"), "before: a new vendor needs an edit");
        System.out.println("before: PayPal was asked to charge " + paypal0.calls.get(0) + " for a 25.00 payment");

        // ---- After ----
        Vendors.StripeLikeClient stripe = new Vendors.StripeLikeClient();
        Vendors.PayPalLikeSdk paypal = new Vendors.PayPalLikeSdk();
        After.CheckoutService viaStripe = new After.CheckoutService(new After.StripeAdapter(stripe));
        After.CheckoutService viaPayPal = new After.CheckoutService(new After.PayPalAdapter(paypal));

        check(viaStripe.pay(2500, "USD").equals("ok:ch_1"), "after: stripe");
        check(stripe.calls.get(0).equals("2500 USD"), "after: stripe takes minor units unchanged");
        check(viaPayPal.pay(2500, "USD").equals("ok:pp_1"), "after: paypal");
        check(paypal.calls.get(0).equals("25.00 USD"), "after: adapter converts 2500 cents to \"25.00\"");

        // unit conversion is per currency: JPY has no minor unit
        viaPayPal.pay(500, "JPY");
        check(paypal.calls.get(1).equals("500 JPY"), "after: JPY has 0 fraction digits, so 500 stays \"500\"");

        // error translation: three different failure styles, one vocabulary
        check(viaStripe.pay(600_000, "USD").equals("failed:DECLINED"), "after: exception -> DECLINED");
        check(viaPayPal.pay(200_000, "USD").equals("failed:DECLINED"), "after: status code 51 -> DECLINED");
        paypal.networkDown = true;
        check(viaPayPal.pay(2500, "USD").equals("failed:UNAVAILABLE"), "after: IOException -> UNAVAILABLE");

        // v2: third vendor, CheckoutService untouched
        After.CheckoutService viaRazorpay = new After.CheckoutService(new After.RazorpayAdapter(new Vendors.RazorpayLikeClient()));
        check(viaRazorpay.pay(2500, "INR").equals("ok:order_2500"), "after: third vendor");
        check(viaRazorpay.pay(200_000, "INR").equals("failed:DECLINED"), "after: null -> DECLINED");

        // tests need no vendor at all
        After.CheckoutService withFake = new After.CheckoutService((cents, currency) -> After.PaymentResult.success("fake"));
        check(withFake.pay(1, "USD").equals("ok:fake"), "after: a lambda is a valid PaymentProcessor");

        // object adapter vs class adapter: what the caller can reach
        After.PaymentProcessor objectAdapter = new After.StripeAdapter(new Vendors.StripeLikeClient());
        After.PaymentProcessor classAdapter = new After.StripeClassAdapter();
        check(!(objectAdapter instanceof Vendors.StripeLikeClient), "object adapter does not expose the vendor type");
        check(classAdapter instanceof Vendors.StripeLikeClient, "class adapter IS the vendor type: its whole API is inherited");

        System.out.println("01_adapter: all checks passed");
    }
}
