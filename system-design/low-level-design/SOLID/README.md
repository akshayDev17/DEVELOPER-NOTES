# Phase 1 · SOLID Principles & Clean Code

> **Module question:** How do you write classes that survive the next requirement without being edited and re-tested everywhere?
> **Cross-cutting threads:** Failure modes · Tradeoff ledger
> **Domain spine:** The parking lot (`ParkingLot`, `Ticket`, `SlotAllocationStrategy`). The payment, invoice, bird, printer and report examples from the original notes are kept as the small one-principle demos.
> **Language:** Java is the primary language for the principle sections ([java/](java/)). The same five examples are also in [c/](c/), [cpp/](cpp/), [python/](python/) and [golang/](golang/); each file header says where that language differs. The worked example is the existing Python in [parking_lot/](parking_lot/).

This is the extended module behind **Phase 1** of the [LLD coursework](../README.md#phase-1-solid-principles--clean-code). It builds on [Phase 0 · OOP](../OOP/README.md): the mechanisms (polymorphism, interfaces, composition) are explained there and linked here, not repeated.

**Runnable code** lives in [java/](java/) (one folder per principle, each with a `Before` and an `After`) plus [parking_lot/](parking_lot/). The same five folders (`01_srp` to `05_dip`) are repeated as ports in [c/](c/), [cpp/](cpp/), [python/](python/) and [golang/](golang/).

| Section | Demonstrated in |
| :--- | :--- |
| SRP | [java/01_srp](java/01_srp/Main.java) |
| OCP | [java/02_ocp](java/02_ocp/Main.java), [parking_lot/new_strategy_demo.py](parking_lot/new_strategy_demo.py); the original stubs are kept in [OCP Violation/](<OCP Violation>) |
| LSP | [java/03_lsp](java/03_lsp/Main.java) |
| ISP | [java/04_isp](java/04_isp/Main.java) |
| DIP | [java/05_dip](java/05_dip/Main.java) |

Run any Java example from its folder: `javac -d out Main.java && java -cp out Main`

The ports run the same way, from inside an example folder (for example `c/01_srp/`):

| Language | Folder | Entry file | Run |
| :--- | :--- | :--- | :--- |
| C | [c/](c/) | `main.c` | `clang -std=c11 -Wall -Wextra -Wpedantic -Werror -o sol main.c && ./sol` |
| C++ | [cpp/](cpp/) | `main.cpp` | `g++ -std=c++17 -Wall -Wextra -Wpedantic -Werror -o sol main.cpp && ./sol` |
| Python | [python/](python/) | `main.py` | `python3 -I main.py` (needs Python 3.12 or newer) |
| Go | [golang/](golang/) | `main.go` | `go run main.go` (no `go.mod` needed) |

Every example, in every language, ends by printing a line such as `01_srp: all checks passed`.

---

## Contents

1. [Opening scene](#opening-scene--the-friday-payment-release)
2. [The five at a glance](#the-five-at-a-glance)
3. [S · Single Responsibility](#1-s--single-responsibility-principle-srp)
4. [O · Open/Closed](#2-o--openclosed-principle-ocp)
5. [L · Liskov Substitution](#3-l--liskov-substitution-principle-lsp)
6. [I · Interface Segregation](#4-i--interface-segregation-principle-isp)
7. [D · Dependency Inversion](#5-d--dependency-inversion-principle-dip)
8. [Worked example: the parking lot](#worked-example-the-parking-lot-spine)
9. [Design exercise](#design-exercise)
10. [Sources](#sources)

---

## Opening scene — the Friday payment release

The checkout service has one method, `processPayment(String type, double amount)`: an `if/else` chain over card and UPI. Product asks for Bitcoin. A developer adds a third branch.

The diff touches the one method every payment passes through, so QA has to re-test card and UPI as well. The same week, a client sends `"Upi"` instead of `"UPI"`. The chain falls through to the last line and returns "unsupported". Nothing crashed, and payments quietly stopped.

> **Failure mode (the module in one line):** treating every new requirement as an edit to working code, not as an addition next to it.

---

## The five at a glance

| | Principle | One line | Smell | OOP tool from Phase 0 |
| :-: | :--- | :--- | :--- | :--- |
| **S** | Single Responsibility | One reason to change | A class edited for unrelated requests | Encapsulation ([§1](../OOP/README.md#1-abstraction-and-encapsulation)) |
| **O** | Open/Closed | Add by adding, not by editing | `if/else` on a type tag | Polymorphism ([§4](../OOP/README.md#4-polymorphism)) |
| **L** | Liskov Substitution | Any subtype works where the base type does | An override that throws or breaks an assumption | Polymorphism ([§4](../OOP/README.md#4-polymorphism)) and overriding rules ([§2](../OOP/README.md#2-inheritance)) |
| **I** | Interface Segregation | Small role interfaces | Stub methods that throw | Interfaces ([§5](../OOP/README.md#5-interfaces)) |
| **D** | Dependency Inversion | Depend on abstractions you own | `new Concrete()` inside business logic | Composition ([§3](../OOP/README.md#3-composition)) |

**None of these is a rule to apply everywhere.** Each one trades more types and indirection for easier change. The ledger entries below say when that is worth it.

---

## 1. S · Single Responsibility Principle (SRP)

**Definition.** A class should have **one reason to change**, meaning one stakeholder whose requests change it.

* `Invoice` that also prints itself has **two** reasons
  * accounting changes how the total is computed
  * a designer changes the print layout (hyphens, pipes, columns)
* Split: `Invoice` (data and total) and `InvoicePrinter` (layout)
  * a layout request edits `InvoicePrinter` only, and `Invoice` is not re-tested
  * a new layout is a new class: `CompactInvoicePrinter` in [the example](java/01_srp/Main.java)
* Same shape as the original `User` / `EmailService` split: switching email providers must not touch user data code

```java
class Invoice        { double total() {...} }                 // accounting changes this
class InvoicePrinter { String render(Invoice invoice) {...} } // the designer changes this
```

### Rules people get wrong

* **"Does one thing" is not the test; "one reason to change" is**
  * a class with ten methods is fine if one stakeholder drives every change
  * ask "who would request this change?" for each method; two answers means two classes
* Splitting early is also a failure
  * with one stakeholder there is nothing to separate yet; split when a second reason actually appears
* In this repo: `Ticket` in [parking_lot/models/ticket.py](parking_lot/models/ticket.py) bills (`bill_ticket`, hard-coded `50`) **and** prints (`print_ticket`)
  * same smell as the invoice; see the [worked example](#worked-example-the-parking-lot-spine)

> **Tradeoff (the ledger entry):** SRP costs more classes and one more hop to follow a flow; accepted because each class changes for one reason and can be tested alone.

---

## 2. O · Open/Closed Principle (OCP)

**Definition.** Software should be **open for extension, closed for modification**: add behaviour by **adding code**, not by editing code that already works.

```java
// BEFORE: a new type edits this method; a typo falls through silently
String processPayment(String type, double amount) {
    if (type.equals("CREDIT_CARD")) ... else if (type.equals("UPI")) ... else return "unsupported";
}

// AFTER: a new method is a new class; the processor is never edited
interface PaymentMethod { String pay(double amount); }
class BitcoinPayment implements PaymentMethod { ... }
```

From [the run](java/02_ocp/Main.java):

* before: `"BITCOIN"` and the typo `"Upi"` both return `unsupported payment type`
* after: `processPayment(new BitcoinPayment(), 100)` works with `PaymentProcessor` untouched
* the mechanism is polymorphism ([OOP §4](../OOP/README.md#4-polymorphism)) behind an interface ([OOP §5](../OOP/README.md#5-interfaces)); the usual packaging is the Strategy pattern (Phase 3)

### Rules people get wrong

* **"Closed" is relative to the logic, not to every file**
  * something must still pick the implementation: a registry, factory, or wiring code
  * that place gains one line per new variant (see the `registry` map in the example); keep it to **one** place
  * in this repo, `VehicleFactory`'s `if/elif` chain is exactly that tolerated place
* Do not open what has one case
  * the first payment method needs no interface; create the abstraction when the **second** variant arrives
* A `switch` over a fixed set that never grows (days of the week) is not a violation
* Replacing strings with types also turns the silent typo into a compile error

> **Tradeoff (the ledger entry):** OCP costs an interface and indirection up front, and guesses where change will come; accepted at the points that have already changed once, because the next change then adds a class and edits nothing tested.

---

## 3. L · Liskov Substitution Principle (LSP)

**Definition.** Code written against a type must keep working when given **any subtype**. A subtype must honour the base type's **contract**, not just its method signatures.

* The compiler already checks signatures: an override keeps the parent's signature ([OOP §2](../OOP/README.md#2-inheritance))
* **LSP is the part the compiler cannot check: behaviour**

**Example 1: Bird and Penguin** ([run](java/03_lsp/Main.java))

* before: `Penguin.fly()` throws, so `migrate(List<Bird>)` crashes on the first penguin
* after: split by capability, `Bird` → `FlyingBird` → `Sparrow`; `Penguin` extends `Bird` only
  * `migrate(List<FlyingBird>)` no longer accepts a `Penguin`: **a compile error instead of a crash** (checked by compiling it)

**Example 2: Rectangle and Square**

* before: `Square extends Rectangle` and both setters change both sides
  * the client sets 5 × 4 and expects area 20; `Square` returns **16**
* after: immutable `Rectangle` and `Square` records that implement a `Shape` with `area()`; no shared mutable state to break

### Checking LSP: four steps

**Compiles and overrides correctly is not enough.** The compiler checks signatures, not contracts. Use these four steps to decide whether a subtype satisfies LSP.

1. **Write the base's contract down.** For each public method:
   * what it **requires** (preconditions)
   * what it **guarantees** (postconditions)
   * what it **leaves unchanged**
   * which **exceptions** it throws
   * and the type's **invariants**
2. **Check the subtype, method by method.**
   * **Inputs:** does it accept everything the base accepts? (preconditions not stronger)
   * **Outputs:** does it deliver everything the base promises? (postconditions not weaker)
   * **Invariants:** does it keep the base's invariants?
   * **Failures:** does it throw anything new?
3. **Run the base's tests on every subtype.**
   * write one contract suite against the **base** type and run it unchanged on each subtype
   * a failing clause is a violation, found mechanically ([ContractTest.java](java/03_lsp/ContractTest.java); the same idea as the repository contract tests in [Clean Architecture](../architecture/03-clean-architecture/README.md))
4. **Watch for the smells.** A quick screen, **not** the test:
   * an override that throws, does nothing, or "undoes" parent behaviour
   * an override that writes **more** state than the parent does
   * a new input restriction, or a comment like "not supported for X"
   * clients doing `instanceof` to special-case a subtype ([OOP §4](../OOP/README.md#4-polymorphism))

**Steps 2 and 3 decide; step 4 can miss a violation** (the Rectangle case below has no throw and no `instanceof`).

**"IS-A" in English is not "IS-A" in behaviour.** A square is a rectangle in maths, but not as a mutable type.

Run the suite: `javac -d out Main.java ContractTest.java && java -cp out ContractTest` from [java/03_lsp](java/03_lsp/).

<details>
<summary><b>Bird and Penguin:</b> the four steps, where each breaks, and the fix</summary>

**The design under test**

```java
class Bird    { String fly() { return "flies"; } }
class Sparrow extends Bird { }
class Penguin extends Bird {
    @Override String fly() { throw new UnsupportedOperationException("penguins cannot fly"); }
}
static int migrate(List<Bird> flock) { for (Bird b : flock) b.fly(); ... }   // client written against Bird
```

**Step 1. The contract**

| Method | Requires | Guarantees | Leaves unchanged | Throws |
| :--- | :--- | :--- | :--- | :--- |
| `fly()` | nothing | returns normally (`"flies"`) | n/a | nothing |

* No invariants are stated.
* **This step is the design decision.** If `Bird.fly()` were documented as "may throw `UnsupportedOperationException`", `Penguin` would pass, and every client would have to catch it.

**Step 2. Check `Penguin.fly()`**

| Check | Result |
| :--- | :--- |
| Inputs: accepts all the base accepts | ✅ it takes none |
| Outputs: delivers all the base promises | ❌ it never returns normally |
| Invariants kept | n/a, none stated |
| Failures: nothing new thrown | ❌ it throws `UnsupportedOperationException` |

**Step 3. Run the base's suite on each subtype**

| Clause | Sparrow | Penguin |
| :--- | :-: | :-: |
| `fly()` returns normally | ✅ | ❌ threw `UnsupportedOperationException` |
| `fly()` returns `"flies"` | ✅ | ❌ threw (same) |
| `migrate(List<Bird>)` works with it in the flock (client view) | ✅ | ❌ threw (same) |

**Step 4. Smells**

* ✅ present: an override that throws (`Penguin.fly`)
* not present in the code, but a client "fixing" it would add `if (b instanceof Penguin) continue;`, which is the second smell and a sign the hierarchy is wrong

**Why it breaks**

* `Bird` promises every bird can fly, and a penguin cannot honour that guarantee
* **No rewrite of `Penguin.fly()` can fix it:** it can only throw, do nothing, or lie
* so the fault is in the **contract**, which promises more than every subtype can deliver

**The fix: shrink the base contract to what every subtype can honour**

* `Bird` keeps only what all birds do (`eat()`); `fly()` moves into `FlyingBird`
* `Sparrow extends FlyingBird`; `Penguin extends Bird`
* `migrate(List<FlyingBird>)` no longer accepts a `Penguin`: **a compile error instead of a crash** (checked by compiling it)
* the "after" classes were not run through the suite: `Penguin` is only held to the `Bird` contract now, which no longer contains `fly()`

</details>

<details>
<summary><b>Rectangle and Square:</b> the four steps, where each breaks, and the fix</summary>

**The design under test**

```java
class Rectangle {
    protected int width, height;
    void setWidth(int w)  { width = w; }
    void setHeight(int h) { height = h; }
    int area()            { return width * height; }
}
class Square extends Rectangle {
    @Override void setWidth(int w)  { width = w; height = w; }
    @Override void setHeight(int h) { width = h; height = h; }
}
static int stretch(Rectangle r) { r.setWidth(5); r.setHeight(4); return r.area(); }   // the client
```

**Step 1. The contract**

| Method | Requires | Guarantees | Leaves unchanged | Throws |
| :--- | :--- | :--- | :--- | :--- |
| `setWidth(w)` | any int | `width == w` | **`height`** | nothing |
| `setHeight(h)` | any int | `height == h` | **`width`** | nothing |
| `area()` | nothing | `width * height` | both | nothing |

* **Invariant:** width and height are independent, so any pair (such as 5 × 4) is a reachable state
* "Leaves unchanged" comes from the code: each setter writes only one field, and `stretch()` relies on that

**Step 2. Check `Square`, method by method**

| Method | Inputs: accepts all base inputs | Outputs: delivers all base guarantees | Invariants kept | Failures: nothing new |
| :--- | :-: | :--- | :-: | :-: |
| `setWidth(w)` | ✅ | ❌ also changes `height`, so "height unchanged" is broken | ❌ | ✅ |
| `setHeight(h)` | ✅ | ❌ also changes `width` | ❌ | ✅ |
| `area()` | ✅ | ✅ still `width * height` | ❌ 5 × 4 is no longer a reachable state | ✅ |

* the violation is in the **two setters**; `area()` itself is fine

**Step 3. Run the base's suite on each subtype**

| Clause | Rectangle | Square |
| :--- | :-: | :-: |
| `setWidth(w)` leaves height unchanged | ✅ | ❌ height went 4 → 5 |
| `setHeight(h)` leaves width unchanged | ✅ | ❌ width went 5 → 4 |
| after `setWidth(5)`, `setHeight(4)`: `area() == 20` (client view) | ✅ | ❌ area was **16** |
| width and height can differ | ✅ | ❌ width == height == 4 |

* the area check is only the **symptom** the client sees; the first two and the last clause are the cause

**Step 4. Smells**

| Smell | Present? |
| :--- | :-: |
| Override that throws or does nothing | ❌ |
| `instanceof` in client code | ❌ |
| New input restriction, or "not supported" comment | ❌ |
| Override that writes **more** state than the parent | ✅ each setter also writes the other field |

* **The smell screen alone nearly misses this:** only the "more state" row hits, so the verdict comes from steps 2 and 3

**Why it breaks**

* `Square` adds a **stronger invariant**: `width == height`
* inside `setWidth(w)` it can keep only one of two promises
  * its own invariant, which needs `height == w`
  * `Rectangle`'s postcondition, which needs `height` unchanged
* whenever `height != w` the two contradict each other
* **No override can fix it:** while the setters are in the base contract and the type is mutable, no `Square` can satisfy both

**The fix: remove what only some subtypes can honour**

* make both types **immutable** and share only what both can do: `Shape { int area(); }`, with `Rectangle(width, height)` and `Square(side)` as records
* with no setters there is no "leaves unchanged" promise to break, so nothing can contradict it
* `After.Rectangle(5, 4).area() == 20` and `After.Square(4).area() == 16` pass in [the run](java/03_lsp/Main.java)
* if mutation is really needed, do not make `Square` a `Rectangle`: use composition ([OOP §3](../OOP/README.md#3-composition)) or two unrelated types

</details>

> **Tradeoff (the ledger entry):** LSP costs more, narrower types instead of one broad hierarchy; accepted because clients can rely on the base type without checking what they were handed.

---

## 4. I · Interface Segregation Principle (ISP)

**Definition.** **No client should depend on methods it does not use.** Prefer several small role interfaces over one fat one.

* before: `Machine { print; scan; fax }`
  * `SimplePrinter` must implement `scan()` and `fax()`, so it throws (which is also an LSP violation)
  * a print-only client still depends on all of `Machine`
* after: `Printable`, `Scannable`, `Faxable`
  * `SimplePrinter implements Printable`; `AllInOne implements Printable, Scannable, Faxable`
  * `printReport(Printable p)` accepts both ([run](java/04_isp/Main.java))

### Rules people get wrong

* **ISP is stated from the client's side**
  * a print-only client should not be affected when `fax()` changes
  * "forced to implement unused methods" is the visible symptom on the implementer's side, not the definition
* Throwing stubs are an LSP violation too
* Name by capability (`Printable`), not `IPrinter` ([OOP §5](../OOP/README.md#5-interfaces))
* Do not shred everything into one-method interfaces
  * keep together the methods that the same clients use together
* A Java `default` method can hide the stub, but the client still depends on the fat interface
* In this repo: `SlotAllocationStrategy` has a single method, a role interface ([parking_lot/services/parking_strategy.py](parking_lot/services/parking_strategy.py), Python)

<details>
<summary><b>Go and Python:</b> where this is the default style</summary>

* **Go:** interfaces are satisfied implicitly and are declared by the **consumer**, so small interfaces are idiomatic
  * see the header comment in [the Go rate limiter](../OOP/golang/examples/03_rate_limiter/solution.go)
* **Python:** `typing.Protocol` gives the same structural typing
  * see `Clock` in [the Python rate limiter](../OOP/python/examples/03_rate_limiter/solution.py)

</details>

> **Tradeoff (the ledger entry):** ISP costs more interface names and sometimes several `implements`; accepted because a change to one capability stops rippling into clients that never used it.

---

## 5. D · Dependency Inversion Principle (DIP)

**Definition.** High-level policy should not depend on low-level detail. **Both depend on an abstraction, and the abstraction is shaped by what the high-level side needs.**

```mermaid
flowchart LR
    subgraph Before
        RG1["ReportGenerator"] --> DB1["Database (concrete)"]
    end
    subgraph After
        RG2["ReportGenerator"] --> DS["DataSource (interface)"]
        DBS["DatabaseSource"] -.implements.-> DS
        FS["FileSource"] -.implements.-> DS
    end
```

* before: `ReportGenerator` does `new Database()` itself
  * it cannot be tested without a database, and switching the source (`Database` code) means editing it (`ReportGenerator` also has to be edited)
* after: it takes a `DataSource` in its constructor ([run](java/05_dip/Main.java))
  * a fake in tests, `FileSource` in another deployment, and `ReportGenerator` is never edited
* This is "hold by interface" from [OOP §3](../OOP/README.md#3-composition), applied to a volatile dependency

### Three terms that get mixed up

| Term | What it is |
| :--- | :--- |
| **DIP** | A **principle** about the *direction* of dependencies |
| **Dependency injection** | A **technique**: pass dependencies in from outside |
| **IoC container** | A **framework** that does the passing for you |

### Rules people get wrong

* **Injecting a concrete class is DI but not DIP**
  * `new ReportGenerator(new Database())` through a constructor still depends on the concrete type
* The interface belongs to the **consumer's module**
  * if it sits next to the implementation, the dependency still points down
* Invert only at volatile boundaries: database, clock, network, payment gateway
  * stable values (`String`, `List`) need no interface
* In this repo
  * `ParkingLot(floors, strategy)` receives its strategy through the constructor
  * the `Clock` in [OOP problem 3](../OOP/problems/03_rate_limiter.md) is the same idea
  * the layered form of this rule is the Dependency Rule in [Phase 5](../README.md#phase-5-schema-design-api-contracts--clean-architecture)

> **Tradeoff (the ledger entry):** DIP costs an interface plus wiring code somewhere; accepted at volatile boundaries because logic becomes testable with fakes and the detail can be swapped without editing it.

---

## Worked example: the parking lot spine

The existing [parking_lot/](parking_lot/) (Python) mapped to the five principles. Run it with `python3 main.py` from that folder.

| Principle | Where it shows up | Where it falls short |
| :--- | :--- | :--- |
| **S** | `ParkingSlot`, `ParkingFloor`, `ParkingLot`, a strategy and a factory each have one job | `Ticket` bills **and** prints |
| **O** | `SlotAllocationStrategy`: [new_strategy_demo.py](parking_lot/new_strategy_demo.py) adds `FarthestSlotStrategy` with no edits to `ParkingLot`, `ParkingFloor` or `NearestSlotStrategy` | `VehicleFactory.create_vehicle` is an `if/elif` per vehicle type (a tolerated, single place) |
| **L** | Not exercised: `Bike`, `Car`, `Truck` differ only by a type tag | n/a |
| **I** | The strategy interface has one method | n/a |
| **D** | `ParkingLot(floors, strategy)` is wired from `main.py` | n/a |

---

## Design exercise

> *Paper-based. Think, then write.*

**Task.** The parking lot gets three new requirements:
* **(a)** EV spots with a per-kWh surcharge
* **(b)** an exit receipt by SMS, email, or nothing, chosen by the driver
* **(c)** pricing that is hourly on weekdays and flat on weekends

1. For each requirement, name the principle it tests and **one existing class that must not be edited**.
2. For (a): is `EvSpot extends ParkingSlot` substitutable everywhere a `ParkingSlot` is used? Write the contract of `park()` that `EvSpot` has to keep.
3. For (b): write the narrowest interface the exit flow needs, and say what you would **not** put in it.
4. For (c): who **owns** the pricing interface, and who creates the concrete pricer? Write a one-paragraph ADR.

**Why this exercise matters.** In an interview the first design usually works; the follow-up requirement is where the marks are. Being able to say "this goes in a new class, and `ParkingLot` is not edited" is the whole skill.

---

## Sources

Recorded for orientation. **These were not fetched during this rewrite** (see Verification note).

* freeCodeCamp, [SOLID Principles Explained in Plain English](https://www.freecodecamp.org/news/solid-principles-explained-in-plain-english/) (the original notes' reference)
* Martin, *Clean Code* and *Clean Architecture* (as listed in the [Phase 1 resources](../README.md#phase-1-solid-principles--clean-code))
* Liskov and Wing, "A Behavioral Notion of Subtyping" (ACM TOPLAS, 1994): the contract rules in section 3
* Meyer, *Object-Oriented Software Construction* (1988): origin of the open/closed idea
* Videos: see the Primary Study Resources under Phase 1 in the [parent README](../README.md#phase-1-solid-principles--clean-code)

---

**Verification note:** Status **🟡 written**. This is a module-only rewrite: no sources were fetched and no memory-less verifier rounds were run. Claims about behaviour were checked by running code: all five Java examples compile with `-Xlint:all` and pass their own checks, the Penguin misuse in section 3 was confirmed to fail to compile, and `parking_lot/main.py` and `new_strategy_demo.py` were run. The three bugs listed in the worked example were fixed afterwards in `parking_lot/` and re-checked by running it (the other modules that read this folder were re-run too: `concurrency/01-thread-fundamentals/python/parking_lot_race.py`). The original five examples had no outright factual errors; refinements made: SRP now defines "reason to change" by stakeholder; OCP says wiring code still changes; LSP covers behavioural contracts and not only the throwing case; ISP is stated from the client's side (the original said "forced to implement"); DIP is separated from dependency injection and IoC; `IPrinter`/`IScanner`/`IFax` became capability names. The original [OCP Violation/](<OCP Violation>) stubs are unchanged (they have no `main`; [java/02_ocp](java/02_ocp/Main.java) is the runnable version). The C, C++, Python and Go ports of the five examples ([c/](c/), [cpp/](cpp/), [python/](python/), [golang/](golang/)) were each compiled or run by their authors with the commands above. Caveats: AddressSanitizer could not be run in the authoring environment (the instrumented binary hung at startup), so there is no sanitizer result for the C and C++ ports; the Python ports need Python 3.12 or newer; and where the Python ports say a type checker should flag a call, that is not verified (no mypy or pyright was installed).

**Next module:** [Phase 2 — UML Modeling & Visual Architecture](../README.md#phase-2-uml-modeling--visual-architecture): drawing the relationships and flows these principles produce.
