# Phase 3 · GoF Structural Patterns (module 2 of 3)

> **Module question:** How do you connect, wrap and group objects so callers depend on one stable shape, while what sits behind it (a vendor SDK, an extra rule, a remote service, a tree of parts) keeps changing?
> **Cross-cutting threads:** Failure modes · Tradeoff ledger
> **Domain spine:** The parking lot's **exit flow** (`Ticket`, pricing, payment, spots). Payments are the Adapter's home; the lot's floor and spot tree is the Composite's.
> **Language:** Java ([java/](java/)). Two short Go and Python notes were run-checked; there are no other ports.

This is the second of three modules behind **Phase 3** of the [LLD coursework](../../../README.md#phase-3-gang-of-four-gof-design-patterns). It builds on [OOP](../../00-oop-foundations/README.md) (composition, polymorphism) and [SOLID](../../01-solid-principles/README.md) (OCP, LSP, DIP). Those are linked, not repeated.

**Runnable code** lives in [java/](java/): one folder per pattern, each with a `Before` and an `After`, plus a worked example.

| Section | Demonstrated in |
| :--- | :--- |
| 1. Adapter | [java/01_adapter](java/01_adapter/Main.java) |
| 2. Decorator | [java/02_decorator](java/02_decorator/Main.java) (pricing rules and `java.io`) |
| 3. Facade | [java/03_facade](java/03_facade/Main.java) |
| 4. Proxy | [java/04_proxy](java/04_proxy/Main.java) (includes a real HTTP call to a loopback server) |
| 5. Composite | [java/05_composite](java/05_composite/Main.java); same mechanism as [OOP problem 2](../../00-oop-foundations/problems/02_disk_usage.md) |
| 6. Look-alikes | [java/06_lookalikes](java/06_lookalikes/Main.java) |
| Worked example | [java/07_parking_exit](java/07_parking_exit/Main.java) |

Run any example from its folder: `javac -Xlint:all -d out Main.java && java -cp out Main` (Java 17; every `Main` ends with `all checks passed` or throws).

---

## Contents

1. [Opening scene](#opening-scene--the-exit-gate-that-asked-for-2500)
2. [The five at a glance](#the-five-at-a-glance)
3. [1. Adapter](#1-adapter)
4. [2. Decorator](#2-decorator)
5. [3. Facade](#3-facade)
6. [4. Proxy](#4-proxy)
7. [5. Composite](#5-composite)
8. [6. The look-alikes](#6-the-look-alikes)
9. [7. Which structural pattern do I need?](#7-which-structural-pattern-do-i-need)
10. [8. Not covered here: Bridge and Flyweight](#8-not-covered-here-bridge-and-flyweight)
11. [Worked example: the parking-lot exit flow](#worked-example-the-parking-lot-exit-flow)
12. [Design exercise](#design-exercise)
13. [Sources](#sources)

---

## Opening scene — the exit gate that asked for 2500

The exit flow is written three times: kiosk, gate controller, mobile app. Each one does: find the ticket, price it, charge, release the spot, send a receipt.

* Product asks for PayPal. A developer adds `if (gateway == "paypal")` to all three copies.
  * In this story one SDK takes **cents** and the other takes **dollars as a string** (the example uses fakes with those shapes).
  * One copy passes `2500` straight through. A 25.00 stay becomes a 2500.00 charge.
* The same week, someone "speeds up the queue" in the mobile app by releasing the spot **before** the payment is confirmed.
  * A declined card now leaves a free spot and an open ticket.
* The proposed fix is a `StripeCheckout extends Checkout` and a `PayPalCheckout extends Checkout`, which copies the flow a fourth and fifth time.

*(Illustrative story; both bugs are reproduced in [01_adapter](java/01_adapter/Main.java) and [03_facade](java/03_facade/Main.java).)*

> **Failure mode (the module in one line):** letting the shape of what you call (its units, its error style, its call order, its location, its tree-ness) leak into every caller, then "fixing" each leak by editing the callers.

---

## The five at a glance

| Pattern | One line | Wraps | Interface compared with the wrapped object | Smell that says "you need it" | Tool from earlier phases |
| :--- | :--- | :-: | :--- | :--- | :--- |
| **Adapter** | Make a foreign interface fit the one you expect | 1 | **Different** (converted) | Vendor units or errors visible in business code | DIP ([SOLID §5](../../01-solid-principles/README.md#5-d--dependency-inversion-principle-dip)), composition ([composition over inheritance](../../02-composition-over-inheritance/README.md)) |
| **Decorator** | Add a responsibility by wrapping; stackable | 1 | **Same** | Class names that are sums: `EvWeekendTaxPricing` | Composition over inheritance ([OOP §5](../../00-oop-foundations/README.md#5-inheritance), [over inheritance](../../02-composition-over-inheritance/README.md)), OCP |
| **Facade** | One simple call over several collaborators | many | **New**, simpler | The same N-step recipe copy-pasted in several callers | SRP, encapsulation ([OOP §1](../../00-oop-foundations/README.md#1-abstraction-and-encapsulation)) |
| **Proxy** | Same interface, controlled access | 1 | **Same** | When, whether or where a call runs must be controlled, and callers must not change | Polymorphism ([OOP §4](../../00-oop-foundations/README.md#4-polymorphism)), DIP |
| **Composite** | A group looks like one thing | many, same type | **Same** | A recursive question with the same answer shape at every level | Polymorphism, LSP ([SOLID §3](../../01-solid-principles/README.md#3-l--liskov-substitution-principle-lsp)) |

**None of these is a default.** Each trades an extra class and an indirection for a stable seam. The ledger entries say when that is worth it.

---

## 1. Adapter

**Definition.** Convert the interface of a class you cannot (or should not) change into the interface your code expects.

**Vocabulary.** The **target** is the interface your code expects (`PaymentProcessor`); the **adaptee** is the foreign class you cannot change (`StripeLikeClient`, `PayPalLikeSdk`); the **adapter** is the wrapper that translates one into the other (`StripeAdapter`, `PayPalAdapter`); the **client** depends only on the target (`CheckoutService`). *"Payment", "charge" and "currency" are domain vocabulary, not GoF terms.*

```mermaid
classDiagram
    direction LR
    class PaymentProcessor {
        <<interface>>
        +charge(amountMinorUnits, currency) PaymentResult
    }
    PaymentProcessor <|.. StripeAdapter
    PaymentProcessor <|.. PayPalAdapter
    StripeAdapter --> StripeLikeClient : holds
    PayPalAdapter --> PayPalLikeSdk : holds
    CheckoutService --> PaymentProcessor
```

### Recognise it by

* **The mismatch is in the meaning, not the method names**
  * units (cents vs `"25.00"`), failure style (exception vs status code vs `null`), blocking vs async
* Business code mentions a vendor: `if (gateway == "paypal")`, an SDK type, or a unit-conversion line inside a service
* **You do not own the other side.** If you own it, change it instead.

### Naive design and why it hurts

* `CheckoutService` switches on the gateway name and calls each SDK ([Before](java/01_adapter/Main.java))
  * every new vendor edits the method ([OCP](../../01-solid-principles/README.md#2-o--openclosed-principle-ocp))
  * business code depends on vendor detail, the opposite of [DIP](../../01-solid-principles/README.md#5-d--dependency-inversion-principle-dip)
  * **a unit mistake fails silently**: in the run, the PayPal-like SDK was asked for `2500 USD` on a 25.00 payment

### The fix

```java
interface PaymentProcessor { PaymentResult charge(long amountMinorUnits, String currency); }   // owned by checkout

class PayPalAdapter implements PaymentProcessor {
    private final PayPalLikeSdk sdk;                                    // held by composition
    public PaymentResult charge(long minor, String currency) {
        int digits = Currency.getInstance(currency).getDefaultFractionDigits();
        String major = BigDecimal.valueOf(minor, digits).toPlainString();   // 2500 -> "25.00"
        try {
            PayPalResult r = sdk.makePayment(major, currency);
            return r.statusCode() == 0 ? success(r.transactionId()) : failed(DECLINED);
        } catch (IOException e) { return failed(UNAVAILABLE); }         // three failure styles, one vocabulary
    }
}
```

From [the run](java/01_adapter/Main.java):

* `2500 USD` reaches PayPal as `"25.00"`; `500 JPY` as `"500"` (JPY has 0 fraction digits)
* a thrown exception, a status code `51` and a `null` all become `DECLINED`; an `IOException` becomes `UNAVAILABLE`
* a **third vendor** is one new class (`RazorpayAdapter`); `CheckoutService` is not edited
* tests need no vendor: a lambda is a valid `PaymentProcessor`

| Form | How it gets the vendor | What a caller can reach |
| :--- | :--- | :--- |
| **Object adapter** (above) | Holds it as a field | Only `PaymentProcessor` |
| **Class adapter** | `extends` the vendor class | The vendor's **whole API** too (checked: `classAdapter instanceof StripeLikeClient` is true) |

Prefer the object adapter: it is [composition](../../02-composition-over-inheritance/README.md), and the class adapter is the `Stack extends Vector` leak.

### Rules people get wrong

* **The interface belongs to the consumer** ([DIP](../../01-solid-principles/README.md#5-d--dependency-inversion-principle-dip))
  * test: if a new vendor forces a new method onto the interface, it was shaped like the first vendor
* **Keep it thin**: unit conversion and error translation only
  * retry policy and fee rules do not belong inside (SRP); retry is a decorator over the processor (§2)
* **One adapter per vendor.** A `UniversalAdapter` with a `switch` is the Before again.
* `long` minor units is a simplification: it needs the currency to mean anything. Production code usually has a `Money` type.
* Do not adapt what you own, and do not adapt "just in case" (one vendor does not need the interface yet)

> **Tradeoff (the ledger entry):** Adapter costs one class per vendor and a translation layer that must track the SDK; accepted because vendor churn stays inside one file and the business code is testable without any vendor.

*In the JDK:* `InputStreamReader` turns an `InputStream` (bytes) into a `Reader` (chars): a different interface, so it is an adapter, not a decorator (checked by reflection; it appears in the `java.io` chain in §2). *Interview framing:* the parent's problem 24 (Payment Gateway Aggregator, `BankAdapter`) in the [problem taxonomy](../../../README.md#4-master-problem-taxonomy-30-tiered-interview-problems).

---

## 2. Decorator

**Definition.** Add a responsibility to **one object** by wrapping it in another object of the **same interface** that always forwards the call and adds something around it. The client picks and stacks wrappers at runtime.

**Vocabulary.** The **component** is the shared interface (`PricingPolicy`); the **concrete component** is the object you wrap (`HourlyPricing`); the **decorator** is a same-interface wrapper that holds the inner policy and adds one rule (`EvSurcharge`, `WeekendDiscount`, `DailyCap`). "Decorator" is a *role* a class plays, not a fixed name — the client stacks them at runtime. *"Stay", "pricing" and "surcharge" are domain vocabulary, not GoF terms.*

```mermaid
classDiagram
    direction LR
    class PricingPolicy {
        <<interface>>
        +fee(stay) long
    }
    PricingPolicy <|.. HourlyPricing
    PricingPolicy <|.. EvSurcharge
    PricingPolicy <|.. DailyCap
    PricingPolicy <|.. Tax
    EvSurcharge --> PricingPolicy : wraps
    DailyCap --> PricingPolicy : wraps
    Tax --> PricingPolicy : wraps
```

### Recognise it by

* Add-ons are **independent and combine freely**, so the number of combinations is `2^n`
  * class names that are sums (`EvWeekendHourlyPricing`), or a constructor with one boolean per feature
  * the same rule copy-pasted into two subclasses (single inheritance forces it)
* You want to add behaviour to **someone else's implementation** without touching it
* The set of add-ons is chosen **per deployment or per request** (12 cities, each with a different subset)

### Naive design and why it hurts

* One subclass per combination ([Before](java/02_decorator/Main.java))
  * `EvWeekendHourlyPricing extends EvHourlyPricing` must **copy** the weekend rule
  * 3 rules need 8 classes, 4 rules need 16, and each new rule doubles the count
  * the combination is fixed at compile time

### The fix

```java
PricingPolicy price = new Tax(new DailyCap(new EvSurcharge(new HourlyPricing(400), 300), 1500), 10);
```

* Each decorator is the interface **and** holds the interface ([composition over inheritance](../../02-composition-over-inheritance/README.md))
* From [the run](java/02_decorator/Main.java): **5 classes build all 16 combinations of 4 rules** (checked: 16 distinct behaviours)
* [OCP](../../01-solid-principles/README.md#2-o--openclosed-principle-ocp) in practice: a fifth rule is a sixth class, and nothing existing changes

**The same idea in the JDK** (`java.io`):

```java
new BufferedReader(new InputStreamReader(new GZIPInputStream(new ByteArrayInputStream(bytes)), UTF_8))
```

| Layer | Role |
| :--- | :--- |
| `GZIPInputStream`, `BufferedReader` | **Decorators** (same type in and out, add decompression / buffering) |
| `InputStreamReader` | **Adapter** (`InputStream` in, `Reader` out) |

### Rules people get wrong

* **Order is part of the requirement**
  * same rules, same 5-hour stay: cap-then-tax = **1650**, tax-then-cap = **1500**
  * decide it with the product owner and record it; the code cannot tell you
* **A decorator cannot see the inner object's own calls** (the [fragile base class](../../00-oop-foundations/README.md#why-inheritance-is-a-tradeoff-not-a-default) again)
  * `FilterOutputStream` is the JDK's base decorator; its bulk `write` calls `this.write(int)` per byte
  * a counter that overrides both and calls `super.write(b, off, len)` counted **10 bytes for 5** (JDK 17)
  * fix: delegate the bulk write to the **inner** stream (`out.write(b, off, len)`), not to `super`
* **Buffering wrappers hold bytes until closed**
  * reading the sink before closing the gzip stream showed **10 of 59 bytes** (JDK 17), and decompressing them threw `EOFException`
  * close the **outermost** wrapper; it closes the chain
* The client holds only the interface, so it cannot reach `EvSurcharge`-specific methods
  * `instanceof DailyCap` on the outer reference is false (checked); if callers need the extras, it is not a decorator problem
* **Keep the interface small** ([ISP](../../01-solid-principles/README.md#4-i--interface-segregation-principle-isp)): every method must be forwarded by every decorator
* Decorators **add**; they do not switch behaviour by state. That is Strategy or State (module 3).

<details>
<summary><b>Go and Python:</b> the forwarding boilerplate, and a naming trap (both run)</summary>

* **Go** removes the boilerplate by embedding the interface in the wrapper struct
  * `type Tax struct { PricingPolicy; percent int }` and only `Fee` is written; `Name()` and `Currency()` are promoted
  * run output: `2200 hourly INR`
* **Python** can forward named methods with `__getattr__`
  * it does **not** forward special methods: `len(wrapper)` raised `TypeError` even though the inner object defined `__len__`
  * Python's `@decorator` syntax wraps a **function**; it shares the name and the idea, but it is a language feature, not this pattern

</details>

> **Tradeoff (the ledger entry):** Decorator costs many small classes, order sensitivity, deeper stack traces, and wrappers that cannot see the inner object's self-calls; accepted when add-ons combine independently and are chosen at runtime.

---

## 3. Facade

**Definition.** One simple entry point over several collaborators that must be used together in a fixed way.

**Vocabulary.** The **facade** is the single entry point (`ExitDesk`); the **subsystem** is the set of collaborators it shields (`TicketRepository`, `Pricing`, `PaymentProcessor`, `SpotRegistry`); the **client** depends on the facade alone (`Kiosk`, the gate controller, the mobile app). *"Exit desk", "ticket" and "spot" are domain vocabulary, not GoF terms.*

```mermaid
flowchart LR
    K["Kiosk"] --> F["ExitDesk (facade)"]
    G["Gate controller"] --> F
    M["Mobile app"] --> F
    F --> T["TicketRepository"]
    F --> P["Pricing"]
    F --> Pay["PaymentProcessor"]
    F --> S["SpotRegistry"]
    F --> N["Notifier"]
```

### Recognise it by

* The same **N-step recipe with an ordering rule** is copy-pasted into several callers, or lives in a wiki ("charge first, release after")
* A new caller keeps getting the sequence wrong
* Callers import five collaborators to do one job

### Naive design and why it hurts

* Each client orchestrates the subsystem ([Before](java/03_facade/Main.java))
  * a second client, written later, **released the spot before charging**; journal on a declined payment: `[find, release, charge]`
  * every client depends on every collaborator, so changing one collaborator touches all clients

### The fix

```java
class ExitDesk {
    ExitResult exit(String ticketId) {
        Optional<Ticket> found = tickets.find(ticketId);
        if (found.isEmpty()) return new ExitResult(UNKNOWN_TICKET, 0);    // also a second exit of the same ticket
        long fee = pricing.fee(found.get());
        if (!payments.charge(fee)) return new ExitResult(PAYMENT_FAILED, fee);   // nothing released, nothing closed
        spots.release(...); tickets.close(...); notifier.sendReceipt(...);
        return new ExitResult(PAID, fee);
    }
}
```

From [the run](java/03_facade/Main.java):

* journal on success is always `[find, charge, release, close, receipt]`; on a decline it stops at `[find, charge]`
* a second `exit` of the same ticket is rejected, and `chargeAttempts` stays `1` (nobody is charged twice)
* the facade is also where **partial failure** is decided, once

### Rules people get wrong

* **A facade simplifies; it does not forbid**
  * the subsystem stays reachable (checked: `spots.release` still works directly)
  * to forbid it, use visibility (package-private, modules), which is [encapsulation](../../00-oop-foundations/README.md#1-abstraction-and-encapsulation)
* **It orchestrates; it does not decide**
  * fee rules stay in pricing, charging in payments; if rules creep in, it is a god class ([SRP](../../01-solid-principles/README.md#1-s--single-responsibility-principle-srp))
* **One facade per use case or audience**, not one `ParkingSystem` for everything
* The subsystem does not know the facade exists. If the collaborators call back into it, you have a mediator, not a facade.
* A facade is not a reason to skip the subsystem's own interfaces: `ExitDesk` takes `Pricing` and `Payments` as interfaces so tests can use fakes ([DIP](../../01-solid-principles/README.md#5-d--dependency-inversion-principle-dip))

> **Tradeoff (the ledger entry):** Facade costs one more layer and a risk of turning into a god object; accepted when two or more callers share a multi-step protocol whose order must not be re-learned.

---

## 4. Proxy

**Definition.** A stand-in with the **same interface** as the real object that **controls access** to it. Unlike a decorator, it may decline to forward.

**Vocabulary.** The **subject** is the shared interface (`FloorMap`, `SpotAdmin`, `RateCard`); the **real subject** is the object that does the work (`RealFloorMap`, `RealSpotAdmin`, `RealTariff`); the **proxy** is the same-interface stand-in that controls access (`LazyFloorMap`, `ProtectedSpotAdmin`, `RemoteRateCard`, `CachingRateCard`). Each kind controls one thing — *when*, *who*, *where*, *whether* — so virtual/protection/remote/caching are GoF names, not domain words.

Same box diagram as the decorator; the difference is in the body of the method, not in the shape.

| Kind | Controls | Class in [the run](java/04_proxy/Main.java) | What it does with the call | Checked |
| :--- | :--- | :--- | :--- | :--- |
| **Virtual** | *When* the object is built | `LazyFloorMap` | Builds the real one on first use | 0 built before use; **1** built after 8 threads |
| **Protection** | *Who* may call | `ProtectedSpotAdmin` | Refuses | `DRIVER` denied, the real object never reached |
| **Remote** | *Where* it lives | `RemoteRateCard` | Sends the call over HTTP | Real request to a loopback server; a `404` became a named exception |
| **Caching** (smart reference) | *Whether* a call is needed | `CachingRateCard` | Answers from memory | 3 lookups cost **1** request |

Proxies compose: `new CachingRateCard(new RemoteRateCard(url))`.

### Recognise it by

* **The thing to control is not part of the contract**: authorization, laziness, location, call cost
* Callers loop over something that looks cheap (`ratePerHour(type)`) but costs 200 ms
* You want the policy **outside** the real class, and callers unchanged

### Naive design and why it hurts

* An `if (role != ATTENDANT)` at the top of every method, or in every caller
* Each caller keeps its own `HashMap` of rates, with its own idea of when it is stale
* HTTP code inside the pricing logic; the floor plan loaded at startup whether anyone asks or not
* Result: access policy is scattered, and the "real" class can no longer be tested without it

### The fix

* The proxy implements the subject's interface and holds (or builds) the subject
* The caller holds `RateCard`, `FloorMap` or `SpotAdmin` and cannot tell which one it got

### Rules people get wrong

* **A proxy may decide not to call the real object; a decorator never does.** That is the tell (§6).
* **The interface hides the network, not its failure**
  * `RemoteRateCard` has a timeout and throws `RateUnavailableException` (cause `IOException`) when the service is down
  * pretending a remote call is local gives callers no way to cope; put failure in the contract (exception or result type)
* **Caching is a correctness decision**
  * **stale by design**: after the tariff changed to 500, the cached answer stayed 400 (checked); expiry is a requirement
  * failures must not be cached (the `404` was retried on the next call, checked)
  * cache only idempotent reads, keyed by every input
* **Lazy initialisation needs a lock**
  * the unsynchronised `if (real == null) real = factory.get()` built **2** objects when two threads arrived together; the synchronised one built **1** (made deterministic with a latch inside the factory)
  * more in [Phase 4](../../../README.md#phase-4-concurrency-thread-safety--state-synchronization)
* **Protection is only as strong as reachability**
  * anyone holding the raw `RealSpotAdmin` bypasses the proxy (checked); create the real object only where the proxy is built
* **A proxy cannot see the real object calling itself**
  * with `java.lang.reflect.Proxy`, `weekdayWithTax()` called `weekday()`, and the proxy recorded only the first call (checked)
  * so audit, cache or security done by proxy silently skips internal calls; the same blind spot as the decorator (§2)
* `java.lang.reflect.Proxy` builds proxies for **interfaces only** (checked: passing `ArrayList.class` throws `IllegalArgumentException`)

> **Tradeoff (the ledger entry):** Proxy costs an indirection and **false transparency**: callers cannot tell that a call was deferred, cached, refused or remote, and timing and failures change; accepted when the access concern is separate from the contract, and when remote, make the failure part of the interface.

---

## 5. Composite

**Definition.** Compose objects into a **tree** and let clients treat one object and a group of objects through the **same interface**.

**Vocabulary.** The **component** is the shared interface (`Space`); the **leaf** is an individual element with no children (`Spot`); the **composite** is a group that holds children through the same interface (`Zone`); the **client** treats leaf and composite identically. *"Floor", "spot", "zone" and "capacity" are domain vocabulary, not GoF terms.*

```mermaid
classDiagram
    direction TB
    class Space {
        <<abstract>>
        +capacity() int
        +free() int
        +findFree(type) Optional~Spot~
    }
    Space <|-- Spot
    Space <|-- Zone
    Zone *-- Space : children
```

**Same mechanism as [OOP problem 2](../../00-oop-foundations/problems/02_disk_usage.md)**: `Entry` with `FileEntry` and `Folder` ([solution](../../00-oop-foundations/java/examples/02_disk_usage/Main.java)), where polymorphism removed the `type == FILE` switch. The pattern name adds the decisions below.

### Recognise it by

* The requirement says "a group can contain groups", and you ask the same question of both: size, count, free spots, price, render
* Client code has `instanceof Folder`, a type tag, or a **hand-written recursive walker**
* **A new level means editing loops in several classes** ("add an EV wing inside a floor")

### Naive design and why it hurts

* `Lot` loops over `Floor`s, `Floor` loops over `Spot`s ([Before](java/05_composite/Main.java))
  * each level has its own loop; a wing touches `Floor`, `Lot`, `free()`, `capacity()` and `findFree()`
  * depth is baked into the class structure

### The fix

* `Space` is the shared type; `Spot` is a leaf; `Zone` holds `Space`s, which may be `Zone`s
* From [the run](java/05_composite/Main.java): an **EV wing nested inside the ground floor** is just `ground.add(new Zone("ground EV wing").add(e1).add(e2))`
  * capacity went 4 to 6 through code that was not edited
  * `findFree("EV")` descended through the wing; every level answers `free()` for itself

### Rules people get wrong

* **Where `add()` lives is a real decision**
  * the textbook "transparent" form puts `add()` on the common type, so a leaf must throw: it compiled and threw `UnsupportedOperationException` at runtime (checked)
  * that is an [LSP](../../01-solid-principles/README.md#3-l--liskov-substitution-principle-lsp) smell; the example's `Spot` has no `add()`, so asking a spot for children **does not compile**
  * the cost of the "safe" form: code that builds the tree must know which node is a `Zone`
* **It must stay a tree.** `Zone.add` rejects three things (checked): a zone inside itself, an ancestor inside its descendant, and a child that already has a parent
  * a spot in two zones would be counted twice; a cycle recurses until `StackOverflowError`
  * the OOP solution sidesteps it: its `Symlink` is size 0 and has no children, so nothing ever follows a link
* **The composite decides its own aggregate; it is not always a sum**
  * the OOP solution's `Zip` reports 40% of its contents
* **Aggregates are recomputed on every call**: one `free()` visited all 6 leaves (checked)
  * caching a total means invalidating it up the parent chain, which this example does not build
* The interface is **abstract class** here because the parent pointer is shared state ([OOP §7](../../00-oop-foundations/README.md#7-interface-vs-abstract-class)); [07_parking_exit](java/07_parking_exit/Main.java) drops the guard and uses an interface
* **Do not force it.** If leaves and groups share few operations, the "uniform" interface is a fiction.
* **Composite vs Decorator:** both nest the same interface; a decorator has **one** child and adds behaviour, a composite has **many** and combines their answers.

*In the JDK:* `java.awt.Container` extends `Component` and holds `Component`s (checked by reflection; not run as a GUI). *Interview framing:* problem 22 (In-Memory File System) in the [problem taxonomy](../../../README.md#4-master-problem-taxonomy-30-tiered-interview-problems).

> **Tradeoff (the ledger entry):** Composite costs an interface that is too general for leaves, and weaker compile-time safety about which node can hold children; accepted when clients genuinely ask the same question at every level and the depth is not fixed.

---

## 6. The look-alikes

The classic interview trap. **Adapter, Decorator, Proxy and Facade are all "an object holds another object and forwards to it."** The shape is the same; the intent differs, and intent shows up as behaviour.

| | **Adapter** | **Decorator** | **Proxy** | **Facade** | *Composite* |
| :--- | :--- | :--- | :--- | :--- | :--- |
| **Intent** | Make an incompatible interface fit | Add a responsibility | Control access | Simplify a subsystem | Part-whole, uniform |
| Wraps | 1 | 1 | 1 (may create it) | Several | Many of the same type |
| Interface out vs in | **Different** | **Same** | **Same** | **New, simpler** | **Same** |
| Always calls the wrapped object? | Yes, translated | **Yes** | **No: may skip, refuse, defer** | Yes, to several, in order | Yes, to all children |
| Who builds the stack | Wiring, once | **The client**, stacked freely | Often the proxy owns the subject's creation | The facade owns its collaborators | The client builds the tree |
| Does the client know? | It targets the adapted interface | Chooses it | Usually unaware | It *is* the API | Unaware of depth |
| JDK example | `InputStreamReader` | `BufferedInputStream` | `java.lang.reflect.Proxy` (the mechanism) | none checked here | `java.awt.Container` |

### Four questions, in order

```mermaid
flowchart TD
    Q1{"Is the wrapped object's interface<br/>DIFFERENT from the one callers use?"}
    Q1 -- yes --> AD["Adapter"]
    Q1 -- no --> Q2{"Does it hold SEVERAL objects?"}
    Q2 -- yes --> Q2b{"Same interface as its children,<br/>combining their answers?"}
    Q2b -- yes --> CO["Composite"]
    Q2b -- no --> FA["Facade"]
    Q2 -- no --> Q3{"Can the wrapper DECLINE to call it?<br/>(skip, refuse, defer, or build it itself)"}
    Q3 -- yes --> PR["Proxy"]
    Q3 -- no --> DE["Decorator"]
```

**The experiment** ([06_lookalikes](java/06_lookalikes/Main.java)): wrap the same real object five ways, make the same 2 client calls, count how many reached the real object.

| Wrapper | Reached the real object (of 2) | Why |
| :--- | :-: | :--- |
| Adapter (`LegacyBankAdapter`) | 2 | forwards, argument translated (`1205` becomes `"12.05"`) |
| Decorator (`LoggingGateway`) | 2 | forwards and logs around each call |
| Proxy, caching | **1** | the second identical call was answered from memory |
| Proxy, protection (denied) | **0** | refused (and 2 of 2 when allowed) |
| Facade (`CheckoutDesk`) | 2 gateway calls **and** 2 receipts | fans out to several collaborators |

Also checked: the adapter, decorator and proxies are all `Gateway`s; the facade is **not**, and neither is the adapted `LegacyBank`.

### Rules people get wrong

* **A "same interface" wrapper is not automatically a decorator**: ask whether it can skip the call
* Boundary cases, by this test (a judgment call; textbooks differ):
  * logging, metrics, retry, compression: **Decorator** (always forwards)
  * caching, rate limiting, authorization, lazy loading, circuit breaker: **Proxy** (may not forward)
  * the parent's "Proxy: ... caching, logging" lumps both; logging is the decorator half
* A second, softer tell: decorators are **stacked by the client** as a feature; a proxy is usually **invisible** and manages the subject's lifecycle
* In an interview, **say the intent first, then the test**: "it adds behaviour and always forwards, so it is a decorator."

---

## 7. Which structural pattern do I need?

| If you are looking at... | Reach for | First thing to check | Probably not this |
| :--- | :--- | :--- | :--- |
| A vendor or legacy API whose **units, errors or names** differ from what your code wants | **Adapter** | Do you own the other side? If yes, change it | Facade (one object, not a subsystem) |
| Features that combine freely; class names like `A+B+C` | **Decorator** | Does order matter? Is the interface small? | Subclasses (`2^n`), Strategy (that swaps, not stacks) |
| The same multi-step recipe in 2+ callers | **Facade** | Is there a real ordering or failure rule to own? | Adapter (no foreign interface), a util class with no rule |
| Same interface, but you must control **when / whether / who / where** | **Proxy** | Can the wrapper decline? Is failure part of the contract? | Decorator (it never declines) |
| A container that holds items **and containers**, same question at each level | **Composite** | Is it truly a tree? Where does `add()` live? | Plain polymorphism if the depth is fixed at 2 |
| Two independent dimensions varying (M x N classes) | Bridge (§8) | Can you name both axes? | Decorator (one axis, many stacked rules) |
| Millions of small objects, mostly identical data | Flyweight (§8) | Is the shared part immutable? | Caching proxy (shares results, not object state) |
| One class you own, one behaviour, no second variant | **None** | Is there a second variant yet? | Any of the above |
| You must **swap an algorithm** at runtime | *Not structural:* Strategy, module [3](../03-behavioral/README.md) | | Decorator |

---

## 8. Not covered here: Bridge and Flyweight

The parent lists five structural patterns; the GoF book has **seven**. The other two, in one line each. Study them with the parent's [Phase 3 resources](../../../README.md#phase-3-gang-of-four-gof-design-patterns) (for example the Refactoring.Guru portal).

| Pattern | One-line intent | Recognise it by | Looks like |
| :--- | :--- | :--- | :--- |
| **Bridge** | Split an abstraction from its implementation so each varies independently | M x N classes: `PdfEmailReceipt`, `PdfSmsReceipt`, `TextEmailReceipt`... (two axes) | **Adapter** (same wrapper shape), but designed up front, not retrofitted |
| **Flyweight** | Share the immutable, repeated part of many tiny objects to save memory | Very many objects whose data is mostly identical | A cache or factory; in the JDK, `Integer.valueOf` (checked: `==` is true at 127, false at 128 on JDK 17) |

---

## Worked example: the parking-lot exit flow

All five patterns in one small design, each where it earns its place. Code: [07_parking_exit](java/07_parking_exit/Main.java).

```mermaid
flowchart LR
    C["Kiosk / Gate / App"] --> D["ExitDesk<br/>FACADE"]
    D --> PR["Tax / Weekend / EV / Hourly<br/>DECORATOR chain"]
    PR --> RC["CachingRateCard<br/>PROXY"]
    RC --> RS["SlowRateService"]
    D --> PA["PaymentProcessor<br/>ADAPTER per vendor"]
    PA --> V["Stripe-like / PayPal-like / Razorpay-like SDKs (fakes)"]
    D --> L["Zone / Spot tree<br/>COMPOSITE"]
```

| Pattern | Class | The follow-up that did **not** edit it |
| :--- | :--- | :--- |
| Facade | `ExitDesk` | Three vendors and two pricing chains, all wired from `main` |
| Composite | `Zone`, `Spot` | An EV wing inside a floor: capacity 3 to 5 |
| Decorator | `HourlyPricing` + `Tax` | `EvSurcharge` and `WeekendDiscount` wrapped around it |
| Proxy | `CachingRateCard` | n/a (two exits caused **1** rate-service lookup) |
| Adapter | `StripeAdapter`, `PayPalAdapter` | `RazorpayAdapter` |

From [the run](java/07_parking_exit/Main.java):

* v1: a 90-minute car stay is 2 hours x 400 = 800, +10% tax = **880**, and `880` reaches the Stripe-like client unchanged; the PayPal-like one receives `"8.80"`
* a declined payment leaves the spot held, whichever vendor is behind the adapter; a second exit of the same ticket is rejected
* v2: a weekend EV stay of 60 minutes is (500 + 300) x 80% = 640, +10% tax = **704**
* everything above the `v2` marker in the file is untouched, which is the extensibility walk-through the interview blueprint asks for ([Phase 6, step 7](../../../README.md#phase-6-the-7-step-lld-interview-execution-blueprint))
* the vendor SDKs are **fakes** with invented shapes, not the real APIs
* the SOLID [design exercise](../../01-solid-principles/README.md#design-exercise) asked for (a) an EV surcharge and (c) weekday and weekend pricing: here (a) is a decorator; whether (c) is a decorator or a Strategy is a question module 3 sharpens

---

## Design exercise

> *Paper-based. Think, then write.*

**Task.** The airport lot goes multi-vendor and multi-city:

* **(a)** The new plate-recognition camera ships a vendor SDK: `byte[] capture()` and `String readPlate(byte[]) throws LowLightException`. The entry gate wants `Optional<String> PlateReader.read()`.
* **(b)** The attendant console can force-release a stuck spot. The driver kiosks hold the same `SpotAdmin` type and must never be able to.
* **(c)** Tariffs come from a head-office service (about 200 ms per call, changes at most daily). The exit flow asks for a rate on every exit.
* **(d)** Twelve cities, each with a different subset of {GST, EV surcharge, weekend discount, daily cap}.
* **(e)** Kiosk, mobile app and gate all run: find ticket, price, charge, release spot, SMS receipt.
* **(f)** Floors can contain wings (EV, motorbike, VIP), and wings can contain sub-wings.
* **(g)** Ops wants every `PaymentProcessor` call logged, retried twice on `UNAVAILABLE`, and rejected outright for blocked customers.

1. For each of (a) to (g), name **one** pattern (or "none") and the wrapper's **tell**: does it translate, always forward and add, possibly refuse, fan out, or aggregate? Name one existing class that must not be edited.
2. For (d): how many classes does subclass-per-combination need, and how many does the decorator approach need? Then explain why "GST before cap" vs "cap before GST" is a question for the product owner, and what goes into the ADR.
3. For (g): classify logging, retry and blocked-customer rejection with the "can it decline?" test. Decide the wrapping order, and say what the log shows for a call that needs 3 attempts under each order.
4. For (c): what is cached, for how long, and what does the caller of `RateCard` see when head office is down? Write the method signature.
5. One-paragraph ADR for (e): the product owner says "just add a method to `ParkingLot`." Argue for or against, using **who else calls it** and the SRP question.

**Why this exercise matters.** Every wrapper looks like every other wrapper. The marks are in naming the intent and the test, and in seeing that (g) contains **two** different patterns.

<details>
<summary>Check yourself (try first)</summary>

* **(a)** Adapter. Tell: translates; absorbs `LowLightException` into `Optional.empty()`. Do not edit the gate code.
* **(b)** Protection proxy. Tell: may refuse. Build the real `SpotAdmin` only inside the console module so the raw reference is unreachable.
* **(c)** Caching proxy over a remote proxy. Tell: may skip, and may fail. The signature needs failure in the contract (unchecked named exception or a result type); cache with an expiry; do not cache failures.
* **(d)** Decorator. Four rules give 16 combinations by subclassing, and 5 classes by decoration (checked in 02); the 12 cities are 12 wiring lines. Order changes the total (1650 vs 1500 in 02), so it is a requirement.
* **(e)** Facade. The ADR should say: three callers, an ordering rule, and a failure rule; putting it on `ParkingLot` adds payment and notification collaborators to a class about spaces (SRP), and the facade keeps `ParkingLot` unaware.
* **(f)** Composite. Nested `Zone`s; none of `Lot`, `Floor` or `Spot` is edited.
* **(g)** Logging and retry: Decorators (they always forward). Blocked customer: Protection proxy (it refuses). Put the protection proxy **outermost**, or retry will retry a refusal. Logging outside retry logs 1 logical call; logging inside retry logs every attempt (3 call/result pairs).

</details>

---

## Sources

Recorded for orientation. **These were not fetched during this writing** (see Verification note). The links are the ones already used in the parent README's Phase 3 section; none was added.

* Gamma, Helm, Johnson, Vlissides, *Design Patterns* (1994): Adapter, Bridge, Composite, Decorator, Facade, Flyweight, Proxy. The intent wording above is paraphrased from memory.
* Bloch, *Effective Java* (3rd ed.): "Favor composition over inheritance" (the `FilterOutputStream` counting bug in §2 is the same failure as the book's wrapper-versus-subclass example).
* *Head First Design Patterns* (2nd edition), as listed in the [parent resources](../../../README.md#phase-3-gang-of-four-gof-design-patterns).
* 📺 [Christopher Okhravi - Design Patterns in OOP](https://www.youtube.com/playlist?list=PLrhzvIcii6GNjpARdnO4ueTUAVR9eMBpc) (parent's "best conceptual intuition" pick)
* 📺 [Derek Banas - Java Design Patterns Video Series](https://www.youtube.com/playlist?list=PLF206E906175C7E07)
* 📺 [Coder Army - Ultimate Design Patterns in LLD](https://youtube.com/playlist?list=PLQEaRBV9gAFvzp6XhcNFpk1WdOcyVo9qT)
* 📺 [codeWithAryan - Low Level Design & Design Patterns](https://www.youtube.com/playlist?list=PLpxM6m39X_t-Rk9lZVVD4U6JycAAIIEDW)
* 📺 [Coder Army - Composite Design Pattern | Build File System](https://www.youtube.com/watch?v=xaaiMGmyDJk) (listed under problem 22 in the parent)
* 🌐 [Refactoring.Guru - Design Patterns](https://refactoring.guru/design-patterns)
* JDK behaviour (`java.io.FilterOutputStream`, `java.util.zip.GZIPOutputStream`, `java.lang.reflect.Proxy`, `java.util.Currency`): checked by running JDK 17; the Javadoc pages themselves were not opened.

---

**Verification note:** Status **🟡 written**. This is a module-only write-up: no sources were fetched, and no memory-less verifier rounds were run. Behavioural claims were checked by running code: all seven Java programs compile with `-Xlint:all` (no warnings) and pass their own checks on JDK 17, including a real HTTP round trip to a loopback server in `04_proxy`; the Go and Python snippets in §2 were run, and the JDK facts quoted in §1, §4, §5 and §8 (`InputStreamReader`, `Proxy` with a class, `Container`, `Integer.valueOf`) were checked with a small throwaway program. The six Mermaid diagrams were parsed with `mermaid.parse` (Mermaid 11 under jsdom), which checks syntax only; they were **not visually rendered**. All relative links and in-page anchors were checked with a script (73 of 73 resolve). The pattern definitions and the "can it decline to forward?" test are the author's synthesis from memory of the GoF book, not quotes, and the test is a heuristic, not a rule. Behaviour pinned to JDK 17 is flagged where it matters (the `FilterOutputStream` bulk write). The vendor SDKs are invented fakes. Not done: C++, Go and Python ports of the Java examples.

**Previous module:** [Phase 3 · GoF Creational Patterns](../01-creational/README.md) · **Next module:** [Phase 3 · GoF Behavioral Patterns](../03-behavioral/README.md)
