/*
 * THE LOOK-ALIKES: Adapter, Decorator, Proxy and Facade are all "an object that holds another object and
 * forwards to it". The shape is the same; the INTENT differs, and intent shows up as behaviour.
 *
 * One experiment: wrap the same RealGateway five ways, make the same two client calls through each wrapper,
 * and count how many times the real object was reached.
 *
 *   wrapper                 interface it exposes        calls that reached the real object (of 2)
 *   Adapter                 Gateway (converted)         2   always forwards, argument translated
 *   Decorator (logging)     Gateway (same)              2   always forwards, adds something around it
 *   Proxy (caching)         Gateway (same)              1   may skip the call
 *   Proxy (protection)      Gateway (same)              0   may refuse the call
 *   Facade                  a NEW, simpler interface    fan-out: several collaborators per call
 *
 * Run:  javac -Xlint:all -d out Main.java && java -cp out Main
 */
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** The interface callers want. */
interface Gateway { String charge(long cents); }

class RealGateway implements Gateway {
    int calls;

    public String charge(long cents) { calls++; return "ok:" + cents; }
}

/** A different interface that cannot be passed where a Gateway is expected. */
class LegacyBank {
    int calls;

    String payDollars(String dollars) { calls++; return "ok:" + dollars; }
}

/** ADAPTER: different interface in, Gateway out. Translates the argument, always forwards. */
class LegacyBankAdapter implements Gateway {
    private final LegacyBank bank;

    LegacyBankAdapter(LegacyBank bank) { this.bank = bank; }

    public String charge(long cents) { return bank.payDollars(String.format("%d.%02d", cents / 100, cents % 100)); }
}

/** DECORATOR: same interface in and out. Always forwards, adds a log line around the call. */
class LoggingGateway implements Gateway {
    private final Gateway inner;
    final List<String> log = new ArrayList<>();

    LoggingGateway(Gateway inner) { this.inner = inner; }

    public String charge(long cents) {
        log.add("charge " + cents);
        String result = inner.charge(cents);
        log.add("-> " + result);
        return result;
    }
}

/** PROXY (caching): same interface in and out. Controls access: an identical request is answered without reaching the real object. */
class CachingGateway implements Gateway {
    private final Gateway inner;
    private final Map<Long, String> seen = new HashMap<>();

    CachingGateway(Gateway inner) { this.inner = inner; }

    public String charge(long cents) { return seen.computeIfAbsent(cents, inner::charge); }
}

/** PROXY (protection): same interface in and out. Controls access: a disallowed call is refused before it reaches the real object. */
class ProtectedGateway implements Gateway {
    private final Gateway inner;
    private final boolean allowed;

    ProtectedGateway(Gateway inner, boolean allowed) { this.inner = inner; this.allowed = allowed; }

    public String charge(long cents) {
        if (!allowed) throw new SecurityException("not allowed");
        return inner.charge(cents);
    }
}

/** FACADE: a NEW interface (one method, two arguments) over several collaborators. The subsystem does not know it exists. */
class CheckoutDesk {
    private final Gateway gateway;
    final List<String> receipts = new ArrayList<>();

    CheckoutDesk(Gateway gateway) { this.gateway = gateway; }

    String checkout(long cents, String email) {
        String result = gateway.charge(cents);      // collaborator 1
        receipts.add(email + ":" + result);         // collaborator 2
        return result;
    }
}

public class Main {
    static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    /** Two identical client calls; a refused call is swallowed so the experiment can continue. */
    static void callTwice(Gateway g) {
        for (int i = 0; i < 2; i++) {
            try {
                g.charge(100);
            } catch (SecurityException refused) {
                // counted by the caller as "did not reach the real object"
            }
        }
    }

    public static void main(String[] args) {
        // Adapter
        LegacyBank bank = new LegacyBank();
        Gateway adapter = new LegacyBankAdapter(bank);
        callTwice(adapter);
        int adapterCalls = bank.calls;
        check(adapterCalls == 2, "adapter always forwards");
        check(adapter.charge(1205).equals("ok:12.05"), "adapter translated cents to a dollar string");

        // Decorator
        RealGateway forLogging = new RealGateway();
        LoggingGateway logging = new LoggingGateway(forLogging);
        callTwice(logging);
        check(forLogging.calls == 2, "decorator always forwards");
        check(logging.log.size() == 4, "and added behaviour around each call");

        // Proxy, caching
        RealGateway forCaching = new RealGateway();
        callTwice(new CachingGateway(forCaching));
        check(forCaching.calls == 1, "caching proxy skipped the second call");

        // Proxy, protection: the same wrapper forwards when allowed and never touches the real object when not
        RealGateway forDenying = new RealGateway();
        callTwice(new ProtectedGateway(forDenying, false));
        check(forDenying.calls == 0, "protection proxy refused both calls");
        RealGateway forAllowed = new RealGateway();
        callTwice(new ProtectedGateway(forAllowed, true));
        check(forAllowed.calls == 2, "and forwards when the caller is allowed");

        // Facade
        RealGateway forFacade = new RealGateway();
        CheckoutDesk desk = new CheckoutDesk(forFacade);
        desk.checkout(100, "a@example.com");
        desk.checkout(100, "a@example.com");
        check(forFacade.calls == 2 && desk.receipts.size() == 2, "facade fans out: one client call, two collaborators");

        // Interface test: which wrappers can be dropped in where a Gateway is expected?
        check(adapter instanceof Gateway && logging instanceof Gateway && new CachingGateway(forCaching) instanceof Gateway, "Adapter, Decorator and Proxy are all Gateways");
        check(!Gateway.class.isInstance(desk), "the Facade is not a Gateway: it offers a different, simpler API");
        check(!Gateway.class.isInstance(bank), "the adapted LegacyBank is not a Gateway either: that is why it needed an adapter");

        System.out.println("real-object calls out of 2 client calls: adapter=" + adapterCalls + ", decorator=" + forLogging.calls
                + ", caching proxy=" + forCaching.calls + ", protection proxy (denied)=" + forDenying.calls);
        System.out.println("06_lookalikes: all checks passed");
    }
}
