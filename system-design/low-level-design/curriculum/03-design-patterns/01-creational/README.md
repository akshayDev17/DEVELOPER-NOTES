# Phase 3.1 · GoF Creational Patterns

> **Module question:** Who decides which class gets built, how it is configured, and how many exist, and how do you keep that decision out of the code that only uses the object?
> **Cross-cutting threads:** Failure modes · Tradeoff ledger
> **Domain spine:** The parking lot (`Vehicle`, `Floor`, `ParkingLot`, `Ticket`), as in [OOP](../../00-oop-foundations/README.md) and [SOLID](../../01-solid-principles/README.md). Other domains only where noted.
> **Language:** Java ([java/](java/)), needs Java 16+ (records), and Python ([python/](python/)), needs Python 3.12+. Go and C++ appear only as short notes, each run once in a scratch folder.

This is the first of three modules behind **Phase 3** of the [LLD coursework](../../../README.md#phase-3-gang-of-four-gof-design-patterns). It leans on [SOLID](../../01-solid-principles/README.md) (OCP, DIP) and [composition over inheritance](../../02-composition-over-inheritance/README.md) and does not re-explain them.

**Runnable code** lives in [java/](java/) and [python/](python/): one folder per topic in each, with a `Before` and an `After` and self-checks.

| Section | Demonstrated in |
| :--- | :--- |
| Factory Method | [java/01_factory_method](java/01_factory_method/Main.java), [python/01_factory_method](python/01_factory_method/main.py) |
| Abstract Factory | [java/02_abstract_factory](java/02_abstract_factory/Main.java), [python/02_abstract_factory](python/02_abstract_factory/main.py) |
| Builder | [java/03_builder](java/03_builder/Main.java), [python/03_builder](python/03_builder/main.py) |
| Singleton | [java/04_singleton](java/04_singleton/Main.java), [python/04_singleton](python/04_singleton/main.py) |
| Prototype | [java/05_prototype](java/05_prototype/Main.java), [python/05_prototype](python/05_prototype/main.py) |
| DI replaces Singleton and Factory | [java/06_di_replaces_singleton](java/06_di_replaces_singleton/Main.java), [python/06_di_replaces_singleton](python/06_di_replaces_singleton/main.py) |
| Spotting them in the JDK | [java/07_jdk_tour](java/07_jdk_tour/Main.java), [python/07_jdk_tour](python/07_jdk_tour/main.py) (stdlib analogues) |
| Worked example | [java/08_parking_wiring](java/08_parking_wiring/Main.java), [python/08_parking_wiring](python/08_parking_wiring/main.py) |

Run any Java example from its folder: `javac -Xlint:all -d out Main.java && java -cp out Main`

Run any Python example from its folder: `python3 main.py` (Python 3.12+)

---

## Contents

1. [Opening scene](#opening-scene--the-ev-release)
2. [The five at a glance](#the-five-at-a-glance)
3. [Factory Method](#1-factory-method)
4. [Abstract Factory](#2-abstract-factory)
5. [Builder](#3-builder)
6. [Singleton](#4-singleton)
7. [Prototype](#5-prototype)
8. [When DI replaces Singleton and Factory](#6-when-di-replaces-singleton-and-factory)
9. [Which creational pattern do I need?](#7-which-creational-pattern-do-i-need)
10. [Worked example: the parking lot](#worked-example-the-parking-lot-spine)
11. [Design exercise](#design-exercise)
12. [Sources](#sources)

---

## Opening scene — the EV release

The entry gate and the nightly CSV importer both turn a code (`"C"`, `"E"`) into a vehicle, each with its own `switch`. Product asks for EV support, with a surcharge. A developer adds the `"E"` branch to the gate. The importer's `default` branch still says `new Car(plate)`.

For three weeks, imported EVs are billed as cars. Nothing throws.

The same quarter, the north and south gates each get their own `new ParkingLot(...)`. They hold separate occupancy maps, so **both sell spot B7**.

> **Failure mode (the module in one line):** letting every caller decide, with its own `new`, which class to build, how to configure it, and how many to make.

---

## The five at a glance

**Creational patterns are about `new`.** Each isolates one decision that `new` otherwise makes in place.

| | Pattern | Decision it isolates | Smell it answers |
| :-: | :--- | :--- | :--- |
| 1 | **Factory Method** | which class a creator builds, chosen by its subclass | the same type `switch` copied around |
| 2 | **Abstract Factory** | which *family* of products, chosen together | a mixed pair: right plate rules, wrong currency |
| 3 | **Builder** | how a complex object is assembled | swappable same-typed constructor arguments |
| 4 | **Singleton** | how many instances exist (one) | two copies of state that must be single |
| 5 | **Prototype** | which configured example gets copied | expensive setup repeated for every object |

**All five GoF creational patterns are covered.** These are often filed under "creational" but are not GoF:

| Name | What it is | Where |
| :--- | :--- | :--- |
| Simple factory, static factory method | one method with a `switch` or a map; `List.of(...)` | [§1](#1-factory-method): most code called "Factory" is this |
| Dependency injection | pass collaborators in from outside | [§6](#6-when-di-replaces-singleton-and-factory) |
| Lazy initialization | delay construction to first use | [§4](#4-singleton) (holder idiom) |
| Object pool | reuse expensive instances | out of scope: a resource-lifecycle pattern |
| Multiton | one instance per key (a map of singletons) | out of scope: same costs as Singleton |

---

## 1. Factory Method

**Intent.** A **creator** class has an overridable method that returns a product. The creator's other code uses the product through an interface. **Subclasses decide which concrete class.**

**Vocabulary.** The **products** are `Bike`, `Car`, `Truck`, `EvCar`; the **creators** are `EntryGate` (Factory Method) and `VehicleFactory` / `AdmittingFactory` (registry). A **lane** is one physical entry point, i.e. one creator instance: domain vocabulary, not a GoF term.

Three things get called "factory". Only the last is the GoF pattern:

| Name | Shape | GoF? |
| :--- | :--- | :-: |
| Simple factory | one method or class with a `switch` or map | no |
| Static factory method | a named constructor: `List.of(...)`, `Integer.valueOf(...)` | no |
| **Factory Method** | a creator subclass overrides a creation step | **yes** |

```mermaid
classDiagram
    direction LR
    class EntryGate {
        <<abstract>>
        +admit(plate) Ticket
        #createVehicle(plate) Vehicle
    }
    class Vehicle {
        <<interface>>
    }
    EntryGate <|-- BikeGate
    EntryGate <|-- CarGate
    EntryGate <|-- EvGate
    Vehicle <|.. Bike
    Vehicle <|.. Car
    Vehicle <|.. EvCar
    EntryGate ..> Vehicle : uses
    EvGate ..> EvCar : creates
```

**The non-obvious trigger.**

* A **fixed algorithm** (validate, audit, number the ticket) wraps **one step that makes the thing**, and you are about to pass a type flag down into it
* or a subclass per variant **already exists** (a gate per lane) and the subclasses differ only in what they construct
* if a **runtime value** picks the class (a CSV column, a sensor code), no subclass exists to decide: that is a simple factory

**Naive design.** The `switch` lives in every caller ([run](java/01_factory_method/Main.java)):

* the gate says `EV`, the importer says `CAR` for the same input
* every new type is an edit in every copy, and a `default` branch hides the one you forgot

<details>
<summary>The derivation of this pattern, step by step</summary>

- **Where this started**
  - one big if-else checklist in the code decided which kind of vehicle to make
    - every new kind meant going back and editing that checklist
    - and the checklist had a fallback line that quietly treated anything unlisted as a car
      - so a kind nobody had handled yet could slip through as the wrong thing, with no complaint
- **First repair: turn the checklist into a lookup table**
  - instead of deciding in code, each kind is registered once, at setup time
    - a new kind is one more registration line at the creator, and nothing else is touched
  - but the table is only trustworthy if it refuses anything that isn't a genuine kind
    - a plain text `"EV"` is not the same thing as the kind EV
      - let it in, and everything looks fine right up until someone asks for a real EV and is told there isn't one registered
- **The table only solved the picking, not the doing**
  - some work in the same place still needs to know which kind it's dealing with
    - the ticket counter
    - the audit line
    - the extra checks each kind needs (a certificate, a weight, a helmet)
  - so the kind has to come back in
    - either as an input the caller keeps repeating, even though the object could have known (`admit` method, [admitting_factory.py](python/01_factory_method/admitting_factory.py))
    - or, worse, as a fresh checklist inside the method itself (`arrival` based admit validation, [per_kind_rules.py](python/01_factory_method/per_kind_rules.py))
      - the same checklist you just deleted, back in a different spot
      - and because it was written before the newest kind existed, it knows nothing about it
        - a scooter turns up without a helmet and gets admitted anyway, without a word
- **Why that reappearance is the real trouble**
  - once a method takes the kind as an input, that method is "kind-aware"
    - and a **kind-aware method** is the **most natural place** to put **each kind's special rule**
      - which means every new kind edits the single method that everything else already depends on
      - although the `admit` in [admitting_factory.py](python/01_factory_method/admitting_factory.py) didnt show this, but the `admit` in [per_kind_rules.py](python/01_factory_method/per_kind_rules.py) **clearly did**.
  - so the kind leaking in was not a rule being broken on its own
    - it was the open door that made the bad edit the easy edit
- **How Factory Method closes that door**
  - the shared steps stay in one base class and are written once
    - check the plate is sane
    - ask for whatever this kind requires
    - build the vehicle
  - the parts that differ are left blank and mandatory to fill, and each kind gets its own small class to fill them
    - what to build
    - what extra checks apply
  - adding a kind now means adding one class
    - nothing shared is reopened, which is what "open for extension, closed for modification" actually means in practice
    - and forgetting a kind's check isn't possible, because a class with a blank mandatory part cannot be created at all
  - changing a kind's own rule means editing that one class
    - which is legitimate: you are changing that kind's home, not everyone else's code
- **The one cost that survives both designs**
  - something still has to list every field that can arrive — certificate, weight, helmet — in one shared bag
    - because the shared method cannot have a different list of inputs for each kind
  - so the pattern settles who decides and where the rules live
    - it does not settle the shape of the incoming data
</details>

**The fix**

```java

// the subclass decides: Factory Method
abstract class EntryGate {
    final Ticket admit(String plate) {                       // fixed: validate, audit, number
        Vehicle v = createVehicle(plate);                    // the factory method
        ...
    }
    protected abstract Vehicle createVehicle(String plate);
}
final class EvGate extends EntryGate { protected Vehicle createVehicle(String p) { return new EvCar(p); } }
```

* adding `EvGate` is **one new class**; `EntryGate`, `CarGate` and `BikeGate` are not edited
* the `final` on `admit` keeps the shared algorithm from being overridden along with the hook

### Rules people get wrong

* **"Has `Factory` in the name" is not the test; "a subclass overrides the creation step" is**
  * the repo's [VehicleFactory](../../01-solid-principles/parking_lot/services/vehicle_factory.py) is a simple factory: an `if/elif` with a static method
  * that is fine, and it is the single tolerated place from [SOLID §2](../../01-solid-principles/README.md#2-o--openclosed-principle-ocp)
* **Never call the factory method from the creator's constructor**
  * the subclass constructor has not run yet, so its fields are still `null`
  * in the run, `PrefixedGate("KA-")` built the plate `nullSAMPLE`
* It is inheritance, so it carries the fragile-base-class cost ([OOP §5](../../00-oop-foundations/README.md#5-inheritance))
  * if the subclasses exist only to override one method, **pass a `Function<String, Vehicle>`** instead (`SensorGate` in [06](java/06_di_replaces_singleton/Main.java)): that is composition ([composition over inheritance](../../02-composition-over-inheritance/README.md))
* Return the interface (`Vehicle`), never the concrete class, or callers are coupled again ([DIP](../../01-solid-principles/README.md#5-d--dependency-inversion-principle-dip))

<details>
<summary><b>Python and Go:</b> the subclass half of the pattern mostly disappears</summary>

* **Python:** classes and functions are values, so "the creator" is a parameter or a `dict` of callables, i.e. the registry above ([runnable](python/01_factory_method/main.py))
* **Go:** no inheritance, so the GoF shape **cannot be written literally**; pass the creating function (run, prints `EV`):

```go
type Gate struct{ create func(plate string) Vehicle }
func (g Gate) Admit(plate string) Vehicle { return g.create(plate) } // shared algorithm lives here
evGate := Gate{create: func(p string) Vehicle { return Vehicle{p, "EV"} }}
```

</details>

<details>
<summary><b>Java, C++, Python and Go:</b> what happens when a subclass changes the hook's signature</summary>

The hook is `createVehicle(plate)` and `admit()` calls it with **one** argument. A subclass declares `createVehicle(plate, color)` instead. All four rows were run.

| Language | Result | When you find out |
| :--- | :--- | :--- |
| **Java** | different parameters make an **overload**, not an override, so the abstract method is still unimplemented: `Extra is not abstract and does not override abstract method createVehicle(String)` (with `@Override`: `method does not override or implement a method from a supertype`) | compile time |
| **C++** | with `override`: `non-virtual member function marked 'override' hides virtual member function`; without it the base stays pure virtual and `Extra e;` fails with `variable type 'Extra' is an abstract class` | compile time |
| **Go** | a method with a different signature does not satisfy the interface: `Extra does not implement Creator (wrong type for method CreateVehicle)` | compile time |
| **Python** | **allowed**: `@abstractmethod` only checks that the *name* exists. `admit()` then raises `TypeError: ... missing 1 required positional argument: 'color'` | **run time**, when the hook is first called; `mypy` reports `Signature of "create_vehicle" incompatible with supertype` ([runnable](python/01_factory_method/main.py) shows the pattern; the signature cases were run separately) |

* **Python's rules, checked with `mypy`**
  * an extra parameter **with a default** is fine: it accepts everything the base accepts
  * an extra **required** parameter is a stronger precondition, so it breaks LSP ([SOLID §3](../../01-solid-principles/README.md#3-l--liskov-substitution-principle-lsp), step 2 "Inputs")
  * fewer parameters fail at run time too, and a renamed parameter breaks keyword calls
* **The takeaway:** Java, C++ and Go refuse the class before it runs. Python defers to a type checker, so run `mypy` in CI
* Same rule as [OOP §5](../../00-oop-foundations/README.md#5-inheritance): an override replaces the body, never the signature

</details>

<details>
<summary><b>Conclusion:</b> the shift is one move: make the creation step abstract</summary>

* **Simple factory (`VehicleFactory`):** one object holds a table, and *which class* is resolved per call, from a value the caller passes. The choice is **data**
* **Factory Method (`EntryGate` + `CarGate` / `EvGate`):** the creation step is an abstract method, so *which class* is resolved by which subclass you instantiated. The choice is a **class**
* **What the abstract step buys:** `admit()` (validate, create, audit, number) is written once and inherited, and a product's own handling lands in that product's override instead of an `if` inside the shared method ([per_kind_rules.py](python/01_factory_method/per_kind_rules.py))
* **What it costs:** a class per variant, plus inheritance coupling
* **When it is not worth it:** no shared algorithm and no per-kind behaviour: then the registry is correct and cheaper ([admitting_factory.py](python/01_factory_method/admitting_factory.py))

</details>

> **Tradeoff (the ledger entry):** Factory Method costs a creator-subclass per variant and inheritance coupling; accepted when the creator has a real shared algorithm and the subclass is already chosen by wiring. Otherwise a registry or an injected function is cheaper.

---

## 2. Abstract Factory

**Intent.** An interface with **one creation method per product kind**; each implementation makes a **consistent family**. The client holds only the factory.

**Vocabulary.** 
- The **product kinds** are `PlateValidator`, `Tariff`, `ReceiptFormatter` (the matrix's columns); 
- a **family** is one region's implementation of all three. 
- The §1 *creator* is here a **factory**: 
  - the **abstract factory** is `RegionFactory`, 
  - the **concrete factories** are `IndiaFactory` / `EuFactory`, and 
  - the **products** are `IndiaPlates` / `IndiaTariff` / `IndiaReceipt` and their EU counterparts. 
- The **client** is `ExitDesk`, the one object that holds a factory. 
- *"Region" and "desk" are domain vocabulary, not GoF terms.*

| | `PlateValidator` | `Tariff` | `ReceiptFormatter` |
| :--- | :--- | :--- | :--- |
| **`IndiaFactory`** | `IndiaPlates` | `IndiaTariff` | `IndiaReceipt` |
| **`EuFactory`** | `EuPlates` | `EuTariff` | `EuReceipt` |

* **Add a row** (a region): new classes, nothing existing is edited
* **Add a column** (a product kind, say a holiday calendar): edit `RegionFactory` **and every row**. This is the pattern's built-in cost

<details>
<summary><b>Two more columns, worked out:</b> a tax calculator and a concession</summary>

| column | interface | India | EU | the mixed-family bug |
| :--- | :--- | :--- | :--- | :--- |
| **`TaxCalculator`** | `taxMinor(base) long` | GST 18% | VAT 19% | the EU fee taxed at 18% and stamped `GST`: `EUR 5.90` where `EUR 5.95` was due. The rate already varies with the region today, but hardcoded in the receipt (`Main.java:48`, `Main.java:67`) it is not reachable as an object |
| **`Concession`** | `apply(feeMinor, hours) long` | ₹20 minimum charge | free under one hour | a ₹20 minimum waived on a stay the EU rule calls free: `Rs 0.00` receipted |

*Illustrative, not in the runnable files: the runs cover the three products in the matrix above.*

</details>

**What this models.** 
- A toll exit needs three things that must agree: 
  - which plates are legal, 
  - what an hour costs, and 
  - how the receipt is worded. 
- Each of the three is its own product kind, and a region supplies one implementation of each. 
  - The desk is the client, and it needs all three *at the same time* — that simultaneity is the whole pattern: the client holds **one** factory, so it can never assemble a set from two regions.

```mermaid
classDiagram
    direction LR
    class RegionFactory {
        <<interface>>
        +plateValidator() PlateValidator
        +tariff() Tariff
        +receipt() ReceiptFormatter
    }
    class IndiaFactory
    class EuFactory
    class PlateValidator {
        <<interface>>
        +isValid(plate) boolean
    }
    class Tariff {
        <<interface>>
        +feeMinor(hours) long
    }
    class ReceiptFormatter {
        <<interface>>
        +format(plate, feeMinor) String
    }
    class IndiaPlates
    class IndiaTariff
    class IndiaReceipt
    class EuPlates
    class EuTariff
    class EuReceipt
    class ExitDesk {
        +checkout(plate, hours) String
    }
    RegionFactory <|.. IndiaFactory
    RegionFactory <|.. EuFactory
    PlateValidator <|.. IndiaPlates
    PlateValidator <|.. EuPlates
    Tariff <|.. IndiaTariff
    Tariff <|.. EuTariff
    ReceiptFormatter <|.. IndiaReceipt
    ReceiptFormatter <|.. EuReceipt
    ExitDesk --> RegionFactory : holds ONE
    IndiaFactory ..> IndiaPlates : creates
    IndiaFactory ..> IndiaTariff : creates
    IndiaFactory ..> IndiaReceipt : creates
    EuFactory ..> EuPlates : creates
    EuFactory ..> EuTariff : creates
    EuFactory ..> EuReceipt : creates
```

**The non-obvious trigger.** Two or more things vary together, and **a mismatched pair is a bug, not just untidy**. The smell is several config flags (`plateRegion`, `currency`, `taxMode`) where only some combinations are legal.

**Naive design** ([run](java/02_abstract_factory/Main.java)). `ExitDesk` takes the three products as independent arguments:

```java
new ExitDesk(new IndiaPlates(), new EuTariff(), new IndiaReceipt()).checkout("KA01AB1234", 2)
// "KA01AB1234: Rs 5.00 incl. GST @18%"   <- euros printed as rupees; it compiled and ran
```

* three products, three config flags (`plateRegion`, `currency`, `taxMode`), each resolved on its own
* nothing in the *types* says the three belong together, and every argument has the right type: no compile error, and a type checker has nothing to object to
* the wrong mix is not a crash. The run prints `Rs 5.00` — the EU tariff (250 x 2) rendered by the rupee formatter. Well-formed output, wrong money
* the mismatch is symmetric, so there are six ways to be wrong per desk: an Indian validator with an EU receipt accepts `KA01AB1234` and then bills it in euros
* it surfaces per **input**, not per deploy: only the combinations live traffic reaches, so a test suite with "sensible" config never sees it
* and it reads as a formatting bug, so the first fix lands in the receipt class — the one place that is not at fault

**The fix.**

```java
ExitDesk(RegionFactory region) {            // one decision, consistent by construction
    this.plates = region.plateValidator();
    this.tariff = region.tariff();
    this.receipt = region.receipt();
}
```

* `RegionFactory.forRegion("IN")` is the **one place** that picks a family, called once at startup
* the EU desk then rejects the Indian plate `KA01AB1234`, because the validator came from the same family

**The problem that fix creates** ([run](java/02_abstract_factory/FiscalInvoice.java), [Python](python/02_abstract_factory/fiscal_invoice.py)).

* before the family fix, "the region" was not something the code knew (`checkout` function)
  * a desk belonged to one deployment and carried that region's rules in its own path
* afterwards there is **one desk serving every region**
  * so a rule that differs per region now has to live *inside* that shared path
  * the first such rule is **invoice identity**: India prints a GSTIN, the EU a VAT-ID, the US an EIN
* the naive answer puts the region code back into the desk:

```java
String invoiceNote() {
    if (code.equals("IN")) return "GSTIN 29ABCDE1234F1Z5";
    else if (code.equals("EU")) return "VAT-ID DE123456789";
    return "";                                   // the US was added after this ladder
}
```

* the desk learns an identity the family **already knew** — the same leak §1 had with `admit(kind, plate)`
* one branch per region, in a method every region shares: adding a region edits shared code
* and a region added later is skipped **in silence**: the run prints the US receipt with no note and raises nothing
* nothing checks that every region has a branch, so the omission reaches production as a compliance bug, not a crash

**The fix for that: another column.** The note is family-specific, so it becomes a product like the other three rather than a branch. `FiscalProfile.invoiceNote()` joins `RegionFactory`, and the desk asks the family:

```java
String checkout(String plate, int hours) {
    long fee = family.tariff().feeMinor(hours);
    String text = family.receipt().format(plate, fee);
    return text + " [" + family.fiscal().invoiceNote(fee) + "]";   // no code, no branch
}
```

* the desk holds no region code, so it cannot disagree with the family it was given
* adding the US is `UsaEin` + three factory methods: the desk is not touched, and the run's US receipt gets its EIN
* forgetting it is refused rather than silent: an incomplete factory does not compile in Java (`UnfinishedUsaFactory is not abstract and does not override abstract method fiscal()`), and in Python it raises `TypeError` at instantiation
* the cost is the column cost from the ledger entry, paid once: `RegionFactory` plus **every row** grew a method

### Rules people get wrong

* **Group products only if they must match.** Independent products behind one factory make clients depend on methods they never call ([ISP](../../01-solid-principles/README.md#4-i--interface-segregation-principle-isp))
* Picking the family is itself a simple factory (a `switch` on a region code). That is fine, as long as it is **one** place
* Do not confuse it with Factory Method: Abstract Factory is **composition** (the client holds a factory object); Factory Method is **inheritance**

<details>
<summary><b>Python and Go:</b> a family is often just a record of functions</summary>

If every product is one function, the whole "factory" is a frozen record. Both run and print `KA01AB1234: Rs 40.00` (Python: [runnable](python/02_abstract_factory/main.py)):

```python
@dataclass(frozen=True)
class Region:
    is_valid_plate: Callable[[str], bool]
    fee_minor: Callable[[int], int]
    receipt: Callable[[str, int], str]
```

```go
type Region struct {
	IsValidPlate func(string) bool
	FeeMinor     func(hours int) int
	Receipt      func(plate string, fee int) string
}
```

Java can do the same with lambdas ([08](java/08_parking_wiring/Main.java) does). Keep the interface when products have several methods or state.

</details>

<details>
<summary><b>When there is no family:</b> the pattern turns multiplicative</summary>

* if every combination is legal, Abstract Factory does not merely stop helping: it forbids the mixing you want, and charges classes for the privilege
  * its unit is "one factory hands you a whole consistent set", so every **legal set** becomes a class
  * three axes with three options each: **9 product classes** either way, but **3** factories when a family exists and **27** (`3 x 3 x 3`) when it does not, all built from the same nine products
  * the products stay additive; only the selection layer multiplies
* the code to keep is `Before`'s three-argument desk
  * `Before` and `After` have identical bodies: the whole difference is the constructor (`Main.java:83` takes three products, `Main.java:100` takes one factory)
  * the class was never wrong; the assumption that a mixed triple is a bug was doing all the work
* the three selections move to the wiring rather than disappearing: `validatorFor(code)`, `tariffFor(code)`, `receiptFor(code)` are three lookups and zero classes, or just pass the instances in, which is the record-of-functions form above
* group only the parts that really must match: a rupee tariff with a euro receipt is still a bug, so `MoneyFactory` (tariff + receipt) stays a family and the plate validator stays free

</details>

> **Tradeoff (the ledger entry):** Abstract Factory costs an interface plus one implementation per family, and makes a new product kind an edit to all of them; accepted when a mismatched family is a real bug and new families arrive more often than new product kinds.

---

## 3. Builder

Two designs share this name. **Know which one is meant.**

| | Fluent builder | GoF Builder |
| :--- | :--- | :--- |
| Source | Bloch, *Effective Java* Item 2 | the GoF catalogue |
| Purpose | construct **one** object readably, validate once | **one process**, several representations |
| Parts | a nested `Builder` in the product | `Director` + `Builder` interface + concrete builders |
| Result | one product type | **differs per builder**, so it is *not* on the interface |
| Example | `LotConfig.builder(...).build()` | a receipt as text, or as a field map |

> The parent README's Phase 3 describes Builder as "fluent method chaining" with HTTP and SQL builders. That is the **first column**, not the GoF pattern.
>
> **These are not competing designs.** A makes *one* object's construction readable and validated once; B makes *one process* produce several different results. The table identifies which of the two is meant, never a preference between them.

**Vocabulary.** 
- The two columns use different words, so name them separately. 
- *Fluent:* 
  - the **product** (`LotConfig`), its nested `Builder`, the chained setters, and `build()` as the single validation point.
- *GoF:* 
  - the **director** (`ReceiptDirector`, one construction process), the **builder** interface (`ReceiptBuilder`, one method per construction step), 
  - the **concrete builders** (`TextReceiptBuilder`, `FieldsReceiptBuilder`), and 
  - the **product** — a `String` from one builder and a `Map` from the other, which is exactly why the result method is deliberately *not* on the interface.
- "Product", "director" and "builder" are GoF's words; `LotConfig`, `Ticket` and the receipt are domain vocabulary.

```mermaid
classDiagram
    direction LR
    class ReceiptDirector {
        +construct(builder, lotName, ticket)
    }
    class ReceiptBuilder {
        <<interface>>
        +header(lotName)
        +line(label, value)
        +footer(text)
    }
    class TextReceiptBuilder {
        +result() String
    }
    class FieldsReceiptBuilder {
        +result() Map
    }
    class LotConfig {
        +name() String
        +floors() int
        +zones() List
    }
    class Builder {
        +evSpotsPerFloor(n) Builder
        +graceMinutes(n) Builder
        +build() LotConfig
    }
    ReceiptDirector ..> ReceiptBuilder : drives the same steps
    ReceiptBuilder <|.. TextReceiptBuilder
    ReceiptBuilder <|.. FieldsReceiptBuilder
    LotConfig *-- Builder : fluent shape
    Builder ..> LotConfig : build() validates once
```

**The non-obvious trigger.**

* several parameters of the **same type** side by side, so a swap compiles
* a rule that spans fields (`evSpots <= spots`) which must hold for **every** object ever made
* (GoF) the same assembly steps must produce different outputs

**Naive design** ([run](java/03_builder/Main.java)):

```java
new LotConfig("Mall", 3, 50, 15, 2000, 5);   // meant: 5 EV spots, 15 min grace. Compiles, runs, wrong.
new LotConfig("Mall", 3, 50, 60, 2000, 15);  // 60 EV spots on a 50-spot floor: accepted
```

**The fix, fluent.**

```java
LotConfig cfg = LotConfig.builder("Mall", 3, 50)      // required fields go here: you cannot forget them
        .evSpotsPerFloor(5).graceMinutes(15)          // optional, and named at the call site
        .build();                                     // every cross-field rule is checked here, once
```

**Naive design, GoF.** One method per representation, each re-typing the whole sequence:

```java
static String textReceipt(String lot, Ticket t) {
    return "== " + lot + " ==\n" + "plate: " + t.plate() + "\n"
         + "hours: " + t.hours() + "\n" + "fee: " + fee(t) + "\n" + "thank you";
}

static Map<String, String> fieldsReceipt(String lot, Ticket t) {
    Map<String, String> m = new LinkedHashMap<>();
    m.put("lot", lot);  m.put("plate", t.plate());  m.put("hours", String.valueOf(t.hours()));
    m.put("fee", fee(t));  m.put("note", "thank you");     // the same steps, by hand, a second time
    return m;
}
```

* the duplicated knowledge is the **process**, not a type switch: the five steps are maintained in two places
* let the receipt grow a line and the text version gets it while the field map does not, and nothing complains
* reorder `fee` before `hours` in one of them and a consumer that reads the fields in order gets a different document
* change the money formatting once and exactly one of the two outputs goes wrong

**The fix, GoF.** The `ReceiptDirector` runs `header, line, line, line, footer` against any `ReceiptBuilder`.

* `TextReceiptBuilder.result()` returns a `String`; `FieldsReceiptBuilder.result()` returns a `Map`
* a new representation is a new builder class; the director is not edited

### Rules people get wrong

* **Validate in `build()`, not in each setter.** A setter cannot see the fields set after it
* **Copy mutable inputs in `build()`** (`List.copyOf(zones)`)
  * the `LeakyConfig` in the run printed `zones [A, B]` after the builder's list changed: an "immutable" config that was not
* **A builder is not a fix for a small constructor.** With 3 or fewer parameters of distinct types, a constructor or static factory is clearer
* A builder holds state, so it is for one thread and one object at a time; reusing it is safe only because `build()` copies (checked in the run)
* The ledger cost is real: the builder repeats the product's field list, so adding a field is two edits

<details>
<summary><b>Python and Go:</b> language features replace the class</summary>

* **Python:** keyword-only frozen dataclass plus `__post_init__` ([runnable](python/03_builder/main.py)). Run (3.13; `kw_only` needs 3.10+):

  ```python
  @dataclass(frozen=True, kw_only=True)
  class LotConfig:
      name: str
      floors: int
      spots_per_floor: int
      ev_spots_per_floor: int = 0
      def __post_init__(self):
          if self.ev_spots_per_floor > self.spots_per_floor:
              raise ValueError("ev_spots_per_floor exceeds spots_per_floor")
  ```

  * positional `LotConfig("Mall", 3, 50, 15, 5)` raises `TypeError`; the impossible combination raises `ValueError`; assignment raises `FrozenInstanceError`
  * `frozen` is **shallow**: a `list` field stayed mutable in the run, so use a `tuple`
* **Go:** no keyword or default arguments and no overloading, so the idiom is **functional options** (run, prints `5 15`, then the validation error):

  ```go
  type Option func(*Config)
  func WithEvSpots(n int) Option { return func(c *Config) { c.EvSpots = n } }
  func NewConfig(name string, floors, spots int, opts ...Option) (Config, error) { ... }
  cfg, _ := NewConfig("Mall", 3, 50, WithEvSpots(5), WithGraceMinutes(15))
  ```

</details>

> **Tradeoff (the ledger entry):** Builder costs a second class that mirrors the product and a short window where the object is half-built; accepted when constructor arity or cross-field rules make direct construction error-prone.

---

## 4. Singleton

**Intent.** Exactly one instance **and** a global access point. These are **two jobs**; most of the pain comes from the second.

**Vocabulary.**

* **instance** — a fact: exactly one per **loader**, and *loader* means "whatever loads the code" in each language:
  * **Java** — the `ClassLoader`: class identity is name + defining loader, so two loaders give two `static final INSTANCE`s (Tomcat's per-webapp loaders, OSGi bundles)
  * **Python** — `sys.modules`: the module body runs once per cached module object, so the same file imported under two names is two copies, and `importlib.reload` re-runs the body while old references keep the old instance
  * **Go** — the binary: `init()` runs once per program, but an object brought in by `plugin.Open` carries its own copy of the package state
  * **C++** — the shared object: a function-local `static` is one per program **by the standard**, yet each `.so` / DLL can end up with its own copy unless the linker unifies the symbol (GCC's `STB_GNU_UNIQUE`) — hence "define it in one translation unit"
  * none of these two-copy cases is reproduced in this module's run
* **access point** — the design choice (`getInstance()`), and the part that spreads
* variants, named for how the instance is obtained:
  * **eager** — `EagerSingleton`, `static final`, built at class init
  * **lazy** — `NaiveLazy`, `SyncLazy`
  * **double-checked locking** — `DclLazy`, correct only with `volatile`
  * **holder** — Bill Pugh: a nested class whose static field initializes on first use
  * **enum** — `EnumSingleton`, also safe against serialization and reflection
* **not** GoF's Singleton: "the one parking lot" or "the one rate card" is domain vocabulary; [§6](#6-when-di-replaces-singleton-and-factory) is about that gap

**The non-obvious trigger.** A real **outside-the-program** reason for "exactly one": a hardware handle, an OS resource, a process-wide registry (the JDK's `Runtime.getRuntime()`, [checked](java/07_jdk_tour/Main.java)). **"Everyone needs it" is not a trigger**; that is convenience, and [§6](#6-when-di-replaces-singleton-and-factory) covers it.

**Naive design** ([run](java/04_singleton/Main.java)): check, then act, with no lock.

```java
static NaiveLazy getInstance() {
    if (instance == null) instance = new NaiveLazy();   // two threads can both see null
    return instance;
}
```

Eight threads released together, constructor sleeps 50 ms to widen the window:

| Variant | Lazy | Thread-safe | In the run | Notes |
| :--- | :-: | :-: | :--- | :--- |
| `NaiveLazy` | yes | **no** (check-then-act on a plain field: nothing stops two threads from both seeing `null`) | constructed **8**, saw 8 objects | the bug: it is not that an object is built twice — it is that each thread **keeps the one it built**, so callers in one process hold different instances |
| `SyncLazy` | yes | yes (one thread acquires lock and ends up instantiating the class variable, upon release and acquisition by the other thread, it sees class variable not None, hence returns it as is) | constructed 1 | pays for the lock on **every** call |
| `DclLazy` | yes | yes, **only with `volatile`** ( it is fast in steady state since no lock acquisition required because `cls._instance` is non-None, not during the first burst of competing threads when `cls._instance` is still `None`) | constructed 1 | double-checked locking: lock only while empty (the re-read is because some other thread could've made `cls._instance` non-None, hence we need to ensure) |
| `HolderSingleton` | yes | yes | constructed 1 | Bill Pugh holder: no lock in your code |
| `EagerSingleton` | at class init | yes | constructed 1 | `static final`: simplest when construction is cheap |
| `EnumSingleton` | at class init | yes | constructed 1 | also safe against serialization and reflection |

* **Why holder, eager and enum are safe:** the JVM runs a class's static initializer **once, under a lock** (JLS §12.4.2). The holder class only initializes on first call, which makes it lazy
* **Why DCL needs `volatile`:** without it, the memory model lets another thread see a non-null reference to an object whose fields are not yet visible. **I could not reproduce this**, which is what makes it dangerous. Visibility is [concurrency/01](../../04-concurrency/01-thread-fundamentals/README.md); `synchronized` is [concurrency/02](../../04-concurrency/02-synchronization-primitives/README.md)
* **"Just use a module-level instance" is not a free solution.** 
  - The Python run's `module-level constructed 1, distinct seen 1` is not evidence that a module-scope variable is inherently a singleton; 
  - it is the CPython import machinery doing the work. 
    - The import system holds a per-module lock while a body executes and `sys.modules` caches the result, 
    - so eight simultaneous importers get one object. 
    - Remove that lock and each thread runs the body and builds its own. 
    - That makes it an **implementation guarantee, not a language one** — do not carry it to a free-threaded build (3.13t+) or to PyPy/Jython without checking — and it covers *import* only, never the object's state afterwards
  - `EagerSingleton` is an example
- using `SingletonMeta` as the *metaclass* of any other class, you can make singletons out of such a class without actually having to add any singleton/lock-management code within them.

**Threads are not the only way to get a second instance** (same run):

| Attack | Plain singleton | Fix | Enum |
| :--- | :--- | :--- | :--- |
| Serialize and deserialize | **second instance** | add `readResolve()` returning the instance | same instance, no code |
| Reflection (`setAccessible(true)`) | **second instance** | constructor throws if the instance already exists (`GuardedSingleton`) | refused: `Cannot reflectively create enum objects` |

### Rules people get wrong

* **A singleton is one instance per class loader**, not per JVM or per "application". Containers with several class loaders can hold several. *(Not run here.)*
* **Getting the instance safely is not using it safely.** A shared mutable singleton needs its own locking ([concurrency/02](../../04-concurrency/02-synchronization-primitives/README.md))
* **Lazy is not automatically better.** Eager fails at startup, lazy fails on the first request at 2 a.m.
* **Prefer the enum or the holder.** DCL is correct but easy to break by deleting the `volatile` in a refactor
* **The real cost is global mutable state**: hidden dependencies and tests that leak into each other, which is [§6](#6-when-di-replaces-singleton-and-factory)
* The parent README's sequence diagram labels `ParkingLot` a Singleton. The repo's code does not do that ([worked example](#worked-example-the-parking-lot-spine))

<details>
<summary><b>Python, Go and C++:</b> each language has its own idiom, and each was run</summary>

* **Python:** a module-level instance ([runnable](python/04_singleton/main.py)). A module body runs **once** and is cached in `sys.modules`; two importers got the same object, and the constructor printed once:

  ```python
  # registry.py
  lot = ParkingLot()          # gate_a: `from registry import lot`; gate_b: `import registry`  ->  gate_a.lot is gate_b.lot
  ```

  Not enforced: anyone can still call `ParkingLot()` again.
  * **pickle makes a second instance too**, and the fix is the exact analogue of Java's `readResolve()`: return the module global's *name* from `__reduce__`, and unpickling resolves that name instead of rebuilding the object
    ```python
    class ResolvedSingleton:
        def __reduce__(self): return "RESOLVED"        # "this object IS the global named RESOLVED"
    RESOLVED = ResolvedSingleton()
    pickle.loads(pickle.dumps(RESOLVED)) is RESOLVED   # True
    ```
  * **an enum member survives pickle for free** — `pickle` looks members up, so no `__reduce__` is needed: `pickle.loads(pickle.dumps(EnumSingleton.INSTANCE)) is EnumSingleton.INSTANCE`
* **Go:** `sync.Once`. Run with 8 goroutines under `go run -race`: constructed 1, all pointers equal:

  ```go
  var once sync.Once
  func GetLot() *Lot { once.Do(func() { instance = &Lot{} }); return instance }
  ```

* **C++:** a function-local `static` is initialized **thread-safely since C++11**. Run with 8 threads: constructed 1, distinct 1:

  ```cpp
  static Lot& instance() { static Lot lot; return lot; }   // delete the copy constructor too
  ```

</details>

> **Tradeoff (the ledger entry):** Singleton costs global mutable state, which means hidden coupling, shared test state and a class that cannot be substituted; accepted only for a true one-per-process resource, and even then prefer **one instance made by wiring** ([§6](#6-when-di-replaces-singleton-and-factory)).

---

## 5. Prototype

**Intent.** Make a new object by **copying a configured one**, instead of building it from scratch.

**Vocabulary.** The **prototype** is the configured instance you copy (`Floor`), and the **client** asks it for a copy instead of constructing. GoF calls the store a **prototype manager** — here `FloorTemplates`, with `register` and `create`. A **shallow copy** copies the reference (both floors end up sharing one `List<Spot>`), a **deep copy** copies the contents, and doing it without `Cloneable` is a **copy constructor** (`Floor(Floor prototype, String newName)`), the form the file prefers. `ShallowFloor` and `DeepFloor` are the two attempts, kept as evidence.

```mermaid
classDiagram
    direction LR
    class Floor {
        -name String
        -spots List~Spot~
        +name() String
        +spotCount() int
    }
    class Spot {
        +id String
        +ev boolean
    }
    class LayoutLoader {
        +load(spotCount, evCount) List
    }
    class FloorTemplates {
        -prototypes Map
        +register(key, prototype)
        +create(key, newName) Floor
    }
    Floor *-- Spot : copied, never shared
    FloorTemplates o-- Floor : keeps one private copy
    FloorTemplates ..> Floor : copy constructor
    LayoutLoader ..> Floor : once, at register()
```

**The non-obvious trigger.**

* construction is **expensive** (parse, load, query) and the variants are **configurations of one class** ("standard floor", "EV-heavy floor")
* or the "types" are **data at runtime** (templates a user saved), not classes in your code
* **Counter-test:** if the objects are immutable, **share one** and skip the pattern

**Naive design** ([run](java/05_prototype/Main.java)): rebuild every time. Ten floors cost **10** expensive loads.

**The fix, in three steps.** The first attempt is the trap:

| Step | Code | Result in the run |
| :-: | :--- | :--- |
| 1 | `Cloneable` + `super.clone()` | **shallow:** the copy shares the spot list. Making a spot EV through floor 2 made floor 1's spot EV (`true`) |
| 2 | override `clone()` to copy the list | correct, but the field **cannot be `final`**: `cannot assign a value to final variable spots` |
| 3 | **copy constructor** + a registry of prototypes | ten floors, **1** load; editing one floor changes no other and not the template |

```java
Floor(Floor prototype, String newName) {                  // the "clone" operation
    this.name = newName;
    this.spots = new ArrayList<>();
    for (Spot s : prototype.spots) this.spots.add(new Spot(s));   // copy what is mutable
}
```

The registry (GoF's "prototype manager") stores a **private copy** at `register` time, so callers cannot edit the template.

### Rules people get wrong

* **The value is "skip the expensive construction", not "`clone()` is neat".** If construction is cheap, a plain constructor is simpler
* **Shallow versus deep decides correctness.** In the run `name` (a `String`) was independent after a shallow clone, which is why the bug is easy to miss
* **In Java prefer a copy constructor or factory over `Cloneable`** ([OOP §8](../../00-oop-foundations/README.md#8-equals-hashcode-and-clone): marker interface, protected `clone()`, shallow by default; Bloch Item 13)
* A copy constructor copies the **declared** type. `super.clone()` keeps the runtime type ([OOP §8](../../00-oop-foundations/README.md#8-equals-hashcode-and-clone)); if copies must keep their subclass, add an overridable `copy()` method
* Every new mutable field is a new line in the copy code. **Forget it and you get shared state again**
* Seen in the JDK: `ArrayList.clone()` is shallow, a new list with the same elements ([checked](java/07_jdk_tour/Main.java))

<details>
<summary><b>Python and Go:</b> the shallow trap is the same, with different syntax</summary>

* **Python:** `copy.copy` is shallow, `copy.deepcopy` is deep ([runnable](python/05_prototype/main.py)). Run: after editing the shallow copy, the original showed `True`, the deep copy `False`
* **Go:** `b := a` copies the struct, but a slice field still points at the **same backing array**. Run: after `b.Spots[0] = true`, `a.Spots[0]` printed `true`

</details>

> **Tradeoff (the ledger entry):** Prototype costs a copy discipline (shallow versus deep) that must be revisited whenever a field is added; accepted only when construction is the expensive part and the objects are mutable.

---

## 6. When DI replaces Singleton and Factory

A Singleton bundles two jobs: **exactly one** and **reachable from anywhere**. Dependency injection keeps the first by **wiring** and drops the second.

| Job | Singleton / Factory way | DI way |
| :--- | :--- | :--- |
| Exactly one | the class enforces it | `assemble()` creates one and passes it to everyone |
| Reach it | `ParkingLot.getInstance()` from anywhere | a constructor parameter |
| Pick the implementation | `ReceiptSenderFactory.create("SMS")` inside the logic | chosen at wiring; the logic receives a `ReceiptSender` |
| Test it | state leaks between tests; the real sender runs | a fresh instance per test; a recording fake |

**From the run** ([06](java/06_di_replaces_singleton/Main.java)):

* **before:** "test A" parks `A1`; "test B" expects a fresh lot and **cannot** park `A1`: the singleton leaked state
* **after:** each test builds its own lot, and both pass
* **the opening scene, fixed:** north and south gates receive the **same** lot by wiring, so the second sale of `B7` is refused. "One lot" is decided in one place, not enforced by the class
* the recording sender lets the test assert exactly what was sent

### Rules people get wrong

* **Singleton is a lifetime decision.** DI moves it from the class into the wiring code (the *composition root*)
* **DI does not remove factories.** If an object is made **per call from runtime data** (a `Vehicle` per sensor reading), **inject the factory** (`Function<String, Vehicle>`), not the product
* **What stays a real Singleton:** a true one-per-process resource, and enum constants (see [§4](#4-singleton))
* Frameworks follow the same split: a container's "singleton" bean scope means one per container, enforced by the container, not by the class. *(Spring's default; not run here.)*
* **Costs of DI:** wiring code, and long constructor chains
  * a dependency passed through five layers means the layers are wrong, or related dependencies should be grouped
* The vocabulary (DIP, DI, IoC container) is in [SOLID §5](../../01-solid-principles/README.md#5-d--dependency-inversion-principle-dip)

> **Tradeoff (the ledger entry):** DI costs wiring code and explicit constructor parameters; accepted because one-ness becomes a visible, testable decision in one place instead of a hidden property of a class.

---

## 7. Which creational pattern do I need?

```mermaid
flowchart TD
    S["Where is new hurting?"] --> A{"Which class to build?"}
    S --> B{"One object is hard to construct correctly?"}
    S --> C{"Construction is expensive and a configured example exists?"}
    S --> D{"There must be exactly one?"}
    A -->|"a runtime value picks it"| SF["Simple factory with a registry (not GoF)"]
    A -->|"the subclass I am in picks it"| FM["Factory Method"]
    A -->|"several products must match"| AF["Abstract Factory"]
    B -->|"many or optional parameters, cross-field rules"| BF["Builder, fluent"]
    B -->|"same steps, different outputs"| BG["Builder, GoF with a Director"]
    C -->|"yes, and the objects are mutable"| PR["Prototype"]
    D -->|"a real one-per-process resource"| SG["Enum or holder Singleton"]
    D -->|"just convenient to reach"| DI["Create one in assemble() and inject it"]
```

| Signal in the code | Reach for | Not this, because |
| :--- | :--- | :--- |
| the same `switch (type)` in two places | simple factory with a registry | Factory Method: no subclass chooses |
| a fixed algorithm around one "make the thing" step, subclass per variant | Factory Method | a flag passed into the algorithm |
| two or more products that must match | Abstract Factory | independent config flags |
| adjacent same-typed constructor arguments, cross-field rules | fluent Builder | telescoping constructors |
| same steps, several output types | GoF Builder | a `switch` on output format |
| expensive setup, mutable, a configured example exists | Prototype | rebuilding; or `Cloneable` |
| a real one-per-process resource | enum or holder Singleton | DCL, unless you must |
| "everyone needs it" | inject one instance | any Singleton |

---

## Worked example: the parking lot spine

The existing [parking_lot/](../../01-solid-principles/parking_lot/) (Python) read for creational patterns, next to the wiring example ([Java](java/08_parking_wiring/Main.java), [Python](python/08_parking_wiring/main.py)):

| Pattern | In the existing `parking_lot/` | In `08_parking_wiring` | Verdict |
| :--- | :--- | :--- | :--- |
| Simple factory | `VehicleFactory.create_vehicle`, an `if/elif` | `VehicleFactory.fromSensor` | **keep**: the type arrives as data |
| Factory Method | none | none | **decline**: no subclass picks the type |
| Abstract Factory | none; the fee is a hard-coded `50` in `Ticket.bill_ticket` | `RegionFactory` | **adopt** when a second region appears |
| Builder | `main.py` builds slots with a list comprehension | `LotConfig.builder` | **adopt** once configuration has rules |
| Prototype | one floor is built by hand | `Floor(template, name)` | **adopt** only if loading a layout is expensive |
| Singleton | none: `ParkingLot(floors, strategy)` takes everything in; `main.py` makes one | declined: `assemble()` | **decline**: one lot by wiring |

From the run:

* one layout load builds 3 floors of 4 spots with 1 EV spot each; floors are independent copies
* three EVs fill one EV spot per floor and a fourth gets no ticket; a car then exits and gets `KA01AB1234: Rs 40.00 incl. GST @18%`
* an invalid plate, an unknown sensor code and an impossible config each fail **loudly**
* `assemble(cfg)` called twice returns two independent lots: this is what "no Singleton" buys a test

**Of five patterns, three earn a place, one is a simple factory, and one is declined.** That ratio is typical; applying all five is the failure.

---

## Design exercise

> *Paper-based. Think, then write.*

**Task.** The lot becomes a platform for many cities. Five requirements arrive in one meeting:

* **(a)** each city has its own plate format, tariff and receipt layout; a Pune desk must never print a Berlin receipt
* **(b)** a city's lot has 12 settings (3 required), edited by ops in a file; some combinations are impossible and must fail at load, **not at 2 a.m.**
* **(c)** every city starts from one of three floor layouts; computing one takes 400 ms of CAD parsing and a city has 30 floors
* **(d)** a metrics client wraps one TCP connection to the collector; the team lead says "just make it a Singleton"
* **(e)** truck, bike and EV lanes at an entry differ only in what they construct from a sensor reading; validating, auditing and ticketing are shared

1. For each of (a) to (e), name **one pattern (or "none")** and **one alternative you rejected, with the reason**. Only then look at the [decision flowchart](#7-which-creational-pattern-do-i-need)
2. For (a): list the products. A holiday calendar must now match the region too. **What does that cost, and where?**
3. For (d): write a one-paragraph ADR. Name what breaks in tests with a classic Singleton, and who owns "exactly one" if the class does not
4. For (e): is it Factory Method or a registry? State the **condition** under which you would switch
5. For (c): what must `register` copy, and what goes wrong if a layout later gains a mutable list field?

<details>
<summary>Check your answers after writing them</summary>

* (a) Abstract Factory; rejected: independent flags. A new product kind edits the interface and every region factory
* (b) fluent Builder with the rules in `build()`; rejected: a 12-argument constructor
* (c) Prototype with a registry that copies on `register` and on `create`; rejected: rebuilding 30 times. A new mutable field must be added to the copy code, or floors share it
* (d) one instance made in the composition root and injected behind an interface; rejected: a classic Singleton. Tests get a fake, "exactly one" lives in wiring
* (e) Factory Method **if** each lane is already its own subclass; a registry if lanes are chosen by a value read at runtime

</details>

**Why this exercise matters.** In an interview, naming the pattern is the easy half. The marks are in saying **why not the neighbour**: "Singleton is tempting, but it is global state, so I inject one instance instead."

---

## Sources

Recorded for orientation. **These were not fetched during this rewrite** (see Verification note).

* Gamma, Helm, Johnson, Vlissides, *Design Patterns* (1994): the five creational patterns; listed in the [parent README's textbooks](../../../README.md#authoritative-textbooks)
* Freeman and Robson, *Head First Design Patterns* (2nd ed.): listed in the [Phase 3 resources](../../../README.md#phase-3-gang-of-four-gof-design-patterns)
* Bloch, *Effective Java* (3rd ed.), as cited in the [OOP module](../../00-oop-foundations/README.md#sources): Item 1 static factories, Item 2 builders, Item 3 singleton or enum, Item 5 prefer dependency injection, Item 13 `clone`, Item 83 lazy initialization, Item 89 `readResolve` versus enum. **Item numbers are from memory, not checked against the book**
* Goetz, *Java Concurrency in Practice*, chapter 16 (Java memory model, safe initialization, double-checked locking): listed in the parent README's textbooks
* *The Java Language Specification*, §12.4 class initialization: <https://docs.oracle.com/javase/specs/> (link as given in the OOP module)
* Videos and portals: see the Primary Study Resources under [Phase 3](../../../README.md#phase-3-gang-of-four-gof-design-patterns)
  * Christopher Okhravi, Derek Banas, Coder Army, codeWithAryan, and the [Refactoring.Guru](https://refactoring.guru/design-patterns) portal

---

**Verification note:** Status **🟡 written**. This is a module-only write: no sources were fetched and no memory-less verifier rounds were run. Claims about behaviour were checked by running code: all eight Java examples compile with `-Xlint:all` (OpenJDK 17.0.21) and pass their own checks, and the singleton race ran 25 times in a row with the same result. Verified in scratch folders and not stored in the repo: the Go (including `-race`) and C++ notes, and the `final`-field `clone()` compiler error quoted in section 5. The Python notes are now stored as eight runnable examples in [python/](python/) (CPython 3.13.3). **Not run:** double-checked locking *without* `volatile` (cannot be reproduced on demand), one singleton per class loader, Spring bean scopes, and a JDBC `Connection` as an Abstract Factory (needs a driver). Mermaid diagrams were written by hand and **not rendered**. Notes on the parent README's Phase 3 text: Builder is described as fluent chaining (the *Effective Java* shape, not GoF); "Vehicle Factory" is a simple factory, not Factory Method; double-checked locking is listed without the `volatile` requirement; "Prototype" is described only by expense, though shallow versus deep copying is where it goes wrong; the sequence diagram labels `ParkingLot` a Singleton, which this module recommends against.

**Previous module:** [Phase 1 — SOLID Principles & Clean Code](../../01-solid-principles/README.md)
**Next module:** [GoF Structural Patterns](../02-structural/README.md)
