/*
 * WORKED EXAMPLE: the parking-lot exit flow, with all five structural patterns, each where it earns its place.
 *
 *   ExitDesk            FACADE     one exit(ticketId) that owns the order: price, charge, then release
 *   Zone / Spot         COMPOSITE  lot -> floor -> (wing) -> spot; the same free()/capacity() at every level
 *   PricingPolicy       DECORATOR  Hourly, then Tax; later EvSurcharge and WeekendDiscount wrapped around it
 *   CachingRateCard     PROXY      in front of a slow rate service (a stand-in here; the HTTP version is 04_proxy)
 *   StripeAdapter, ...  ADAPTER    vendor SDKs with different shapes behind one PaymentProcessor (full version: 01_adapter)
 *
 * v1 is the baseline. "v2" adds an EV wing, EV and weekend pricing and a third payment vendor
 * WITHOUT editing any v1 class (everything above the v2 marker is untouched).
 *
 * Run:  javac -Xlint:all -d out Main.java && java -cp out Main
 */
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

// ================= COMPOSITE: the space tree =================
interface Space {
    int capacity();

    int free();
}

class Spot implements Space {
    final String id;
    private boolean occupied;

    Spot(String id) { this.id = id; }

    void park() { occupied = true; }

    void leave() { occupied = false; }

    public int capacity() { return 1; }

    public int free() { return occupied ? 0 : 1; }
}

class Zone implements Space {
    private final List<Space> children = new ArrayList<>();

    Zone add(Space child) { children.add(child); return this; }

    public int capacity() { return children.stream().mapToInt(Space::capacity).sum(); }

    public int free() { return children.stream().mapToInt(Space::free).sum(); }
}

// ================= PROXY: caching in front of a slow rate service =================
interface RateCard { long ratePerHour(String vehicleType); }

class SlowRateService implements RateCard {
    int lookups;

    public long ratePerHour(String vehicleType) {
        lookups++;
        return switch (vehicleType) {
            case "CAR" -> 400;
            case "EV" -> 500;
            case "BIKE" -> 150;
            default -> throw new IllegalArgumentException("no rate for " + vehicleType);
        };
    }
}

class CachingRateCard implements RateCard {
    private final RateCard inner;
    private final Map<String, Long> cache = new HashMap<>();

    CachingRateCard(RateCard inner) { this.inner = inner; }

    public long ratePerHour(String vehicleType) {
        Long hit = cache.get(vehicleType);
        if (hit != null) return hit;
        long rate = inner.ratePerHour(vehicleType);
        cache.put(vehicleType, rate);
        return rate;
    }
}

// ================= DECORATOR: pricing rules =================
record Stay(String vehicleType, long minutes, boolean weekend) {}

interface PricingPolicy { long fee(Stay stay); }

class HourlyPricing implements PricingPolicy {
    private final RateCard rates;

    HourlyPricing(RateCard rates) { this.rates = rates; }

    public long fee(Stay s) { return (s.minutes() + 59) / 60 * rates.ratePerHour(s.vehicleType()); }
}

class Tax implements PricingPolicy {
    private final PricingPolicy inner;
    private final int percent;

    Tax(PricingPolicy inner, int percent) { this.inner = inner; this.percent = percent; }

    public long fee(Stay s) { return inner.fee(s) * (100 + percent) / 100; }
}

// ================= ADAPTER: two vendor shapes behind one interface (fakes, not real SDKs) =================
interface PaymentProcessor { boolean charge(long cents); }

class StripeLikeClient {
    final List<Long> charged = new ArrayList<>();
    boolean decline;

    String createCharge(long minorUnits) {
        if (decline) throw new IllegalStateException("declined");
        charged.add(minorUnits);
        return "ch_" + charged.size();
    }
}

class PayPalLikeSdk {
    final List<String> charged = new ArrayList<>();

    int makePayment(String dollars) { charged.add(dollars); return 0; }   // 0 = ok
}

class StripeAdapter implements PaymentProcessor {
    private final StripeLikeClient client;

    StripeAdapter(StripeLikeClient client) { this.client = client; }

    public boolean charge(long cents) {
        try {
            client.createCharge(cents);
            return true;
        } catch (IllegalStateException declined) {
            return false;
        }
    }
}

class PayPalAdapter implements PaymentProcessor {
    private final PayPalLikeSdk sdk;

    PayPalAdapter(PayPalLikeSdk sdk) { this.sdk = sdk; }

    public boolean charge(long cents) { return sdk.makePayment(String.format("%d.%02d", cents / 100, cents % 100)) == 0; }
}

// ================= FACADE: the exit flow =================
record Ticket(String id, Spot spot, String vehicleType, long minutes, boolean weekend) {}

enum ExitStatus { PAID, PAYMENT_FAILED, UNKNOWN_TICKET }

class ExitDesk {
    private final Map<String, Ticket> open = new HashMap<>();
    private final PricingPolicy pricing;
    private final PaymentProcessor payments;

    ExitDesk(PricingPolicy pricing, PaymentProcessor payments) { this.pricing = pricing; this.payments = payments; }

    void issue(Ticket t) { open.put(t.id(), t); t.spot().park(); }

    ExitStatus exit(String ticketId) {
        Ticket t = open.get(ticketId);
        if (t == null) return ExitStatus.UNKNOWN_TICKET;
        long fee = pricing.fee(new Stay(t.vehicleType(), t.minutes(), t.weekend()));
        if (!payments.charge(fee)) return ExitStatus.PAYMENT_FAILED;   // spot stays held, ticket stays open
        t.spot().leave();
        open.remove(ticketId);
        return ExitStatus.PAID;
    }
}

// ================= v2 starts here: nothing above this line is edited =================

/** DECORATOR #2 */
class EvSurcharge implements PricingPolicy {
    private final PricingPolicy inner;
    private final long surcharge;

    EvSurcharge(PricingPolicy inner, long surcharge) { this.inner = inner; this.surcharge = surcharge; }

    public long fee(Stay s) { return inner.fee(s) + (s.vehicleType().equals("EV") ? surcharge : 0); }
}

/** DECORATOR #3 */
class WeekendDiscount implements PricingPolicy {
    private final PricingPolicy inner;
    private final int percentOff;

    WeekendDiscount(PricingPolicy inner, int percentOff) { this.inner = inner; this.percentOff = percentOff; }

    public long fee(Stay s) { return s.weekend() ? inner.fee(s) * (100 - percentOff) / 100 : inner.fee(s); }
}

/** ADAPTER #3: a vendor that takes paise as a long and answers null on failure. */
class RazorpayLikeClient {
    final List<Long> orders = new ArrayList<>();

    String createOrder(long paise) { orders.add(paise); return "order_" + orders.size(); }
}

class RazorpayAdapter implements PaymentProcessor {
    private final RazorpayLikeClient client;

    RazorpayAdapter(RazorpayLikeClient client) { this.client = client; }

    public boolean charge(long cents) { return client.createOrder(cents) != null; }
}

public class Main {
    static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    public static void main(String[] args) {
        // ---------- v1 wiring: this is the only place that knows the concrete classes ----------
        Spot g1 = new Spot("G1");
        Spot g2 = new Spot("G2");
        Zone ground = new Zone().add(g1).add(g2);
        Zone lot = new Zone().add(ground).add(new Zone().add(new Spot("U1")));

        SlowRateService service = new SlowRateService();
        PricingPolicy pricing = new Tax(new HourlyPricing(new CachingRateCard(service)), 10);
        StripeLikeClient stripe = new StripeLikeClient();
        ExitDesk desk = new ExitDesk(pricing, new StripeAdapter(stripe));

        check(lot.capacity() == 3 && lot.free() == 3, "v1: lot of 3 spots");
        desk.issue(new Ticket("T1", g1, "CAR", 90, false));
        desk.issue(new Ticket("T2", g2, "CAR", 30, false));
        check(lot.free() == 1, "v1: two cars parked");

        check(desk.exit("T1") == ExitStatus.PAID, "v1: T1 paid");
        check(stripe.charged.equals(List.of(880L)), "v1: 2 hours * 400 = 800, +10% tax = 880 reached the vendor unchanged");
        check(desk.exit("T2") == ExitStatus.PAID, "v1: T2 paid");
        check(service.lookups == 1, "v1: the rate service was asked once for two exits");
        check(lot.free() == 3, "v1: both spots released");
        check(desk.exit("T1") == ExitStatus.UNKNOWN_TICKET, "v1: a second exit does not charge again");

        // A declined payment cannot free the spot, whichever vendor is behind the adapter.
        stripe.decline = true;
        desk.issue(new Ticket("T3", g1, "CAR", 60, false));
        check(desk.exit("T3") == ExitStatus.PAYMENT_FAILED && lot.free() == 2, "v1: declined, spot stays held");

        // Swapping the vendor is wiring, not editing ExitDesk.
        PayPalLikeSdk paypal = new PayPalLikeSdk();
        ExitDesk viaPayPal = new ExitDesk(pricing, new PayPalAdapter(paypal));
        viaPayPal.issue(new Ticket("T4", g2, "CAR", 90, false));
        check(viaPayPal.exit("T4") == ExitStatus.PAID && paypal.charged.equals(List.of("8.80")), "v1: same facade, PayPal-shaped vendor: " + paypal.charged);

        // ---------- v2: EV wing, EV and weekend pricing, third vendor. Existing classes untouched. ----------
        Spot e1 = new Spot("E1");
        ground.add(new Zone().add(e1).add(new Spot("E2")));           // a wing inside a floor
        check(lot.capacity() == 5, "v2: wing counted by the existing Zone code");

        PricingPolicy pricingV2 = new Tax(new WeekendDiscount(new EvSurcharge(new HourlyPricing(new CachingRateCard(service)), 300), 20), 10);
        RazorpayLikeClient razorpay = new RazorpayLikeClient();
        ExitDesk deskV2 = new ExitDesk(pricingV2, new RazorpayAdapter(razorpay));
        deskV2.issue(new Ticket("T5", e1, "EV", 60, true));
        check(deskV2.exit("T5") == ExitStatus.PAID, "v2: paid");
        check(razorpay.orders.equals(List.of(704L)), "v2: (500 + 300 EV) * 80% weekend = 640, +10% tax = 704: " + razorpay.orders);

        // v1 prices are unchanged by the v2 decorators because v1 never wrapped them.
        check(pricing.fee(new Stay("CAR", 90, false)) == 880, "v1 pricing untouched");

        System.out.println("07_parking_exit: all checks passed");
    }
}
