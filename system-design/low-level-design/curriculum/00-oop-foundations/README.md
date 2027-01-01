# Phase 0 · OOP Foundations & Class Relationships

> **Module question:** How do you decide what an object hides, what it inherits, what it promises, and what it merely uses?
> **Cross-cutting threads:** Failure modes · Tradeoff ledger
> **Domain spine:** A parking lot (`Vehicle`, `ParkingSpot`, `ParkingLot`), the same running example used in the [LLD master README](../../README.md) and the [SOLID module](../01-solid-principles/README.md).
> **Language:** Java for the concept sections. The practice problems are also solved in C++, Python and Go.

This is the extended module behind **Phase 0** of the [LLD coursework](../../README.md#phase-0-oop-foundations--class-relationships). It teaches the four pillars and the class relationships as *design decisions*, not syntax.

**Runnable code** lives in [java/](java/). Each section below points to the file that demonstrates it. The five concept files (`Animals`, `Cat`, `Crashable`, `Drivable`, `Vehicle`) are also ported to [cpp/](cpp/), [python/](python/) and [golang/](golang/), with comments on where each language differs.

| Section | Demonstrated in |
| :--- | :--- |
| Inheritance, polymorphism, casting, `clone` | [Animals.java](java/Animals.java), [Cat.java](java/Cat.java), [Test14.java](java/Test14.java) |
| Interface + abstract class together | [Drivable.java](java/Drivable.java), [Crashable.java](java/Crashable.java), [Vehicle.java](java/Vehicle.java), [Tut15.java](java/Tut15.java) |

**Practice problems.** Five interview-style prompts in increasing difficulty, each solved in Java, C++, Python and Go: [problems/](problems/README.md). They are the cases where the pillars are *not* obvious from the problem statement but still make the design simpler.

---

## Table of contents

- [0. From nothing: why a class at all](#0-from-nothing-why-a-class-at-all)
- [1. Abstraction and encapsulation](#1-abstraction-and-encapsulation)
- [2. Objects holding objects](#2-objects-holding-objects)
- [3. Interfaces](#3-interfaces)
- [4. Polymorphism](#4-polymorphism)
- [5. Inheritance](#5-inheritance)
- [6. Abstract classes](#6-abstract-classes)
- [7. Interface vs abstract class](#7-interface-vs-abstract-class)
- [8. `equals`, `hashCode` and `clone`](#8-equals-hashcode-and-clone)
- [Conclusion — what the questions built](#conclusion--what-the-questions-built)
- [Worked example: the parking lot spine](#worked-example-the-parking-lot-spine)
- [Design exercise](#design-exercise)
- [Sources](#sources)

---

We have one job: write the software for a parking lot. Cars arrive, get a spot and a ticket, pay, and leave.
A programming language starts us off with only values and functions.
The first question in building it:

> *"A lot has spots, and a spot may hold a car. Where does 'a spot' live in the code?"*

## 0. From nothing: why a class at all

- **the instinct:** loose variables, and one array per fact

```java
String[] spotIds = {"A1", "A2"};
String[] plates  = {null,   "KA-01"};      // plates[i] belongs to spotIds[i], by convention only
```

- <a id="problem-scattered-values"></a>**why that breaks:**
  - sort `spotIds` and forget `plates` → `KA-01` is now recorded in the wrong spot
  - the functions that read these arrays live elsewhere; add a third array and you hunt for every one
- **the solution — put the values of one thing together, with the functions that use them:**

```java
class ParkingSpot {
    String id;
    String plate;                          // null = free
    boolean isFree() { return plate == null; }
}
```

  - this is a **class**: the blueprint of a spot
  - each `new ParkingSpot()` is an **object**: one actual spot

A spot is now one thing, and its functions travel with it. But `plate` is still a field that every line of the program can write.

> *"If any code can write `spot.plate`, what stops two cars from being given the same spot?"*

---

## 1. Abstraction and encapsulation

- **the instinct:** every caller checks before it writes

```java
if (spot.plate == null) spot.plate = car.plate();
```

- <a id="problem-open-fields"></a>**why that breaks:**
  - the entry gate checks; the admin screen checks; the nightly import script forgets
  - car B overwrites car A, and no line looks wrong on its own
  - the rule "one car per spot" lives in every caller, so it lives nowhere
- **the solution — give the rule one owner, and shut every other way in:**

```java
class ParkingSpot {
    private String plate;
    boolean assign(String p) { if (plate != null) return false; plate = p; return true; }
    void vacate()            { plate = null; }
    boolean isFree()         { return plate == null; }
}
```

  - state and the rule that guards it in one place: **encapsulation**
- **the next instinct:** callers still need the field, so add `getPlate()` and `setPlate()`
  - `setPlate()` reopens the hole: anyone can overwrite again
  - so offer what callers want **done** (`assign`, `vacate`, `isFree`), not what the class **stores**
  - choosing that small surface is **abstraction**

- **Abstraction** decides *what a caller gets to see*
  - a small surface (`park(vehicle)`) over a complicated inside (spot search, locking, pricing)
- **Encapsulation** *enforces* it
  - state and the methods on it live in one class
  - access modifiers stop outsiders touching state, so invariants stay true

| Modifier | Same class | Same package | Subclass (other package) | Anyone |
| :--- | :---: | :---: | :---: | :---: |
| `private` | ✅ | ❌ | ❌ | ❌ |
| *(none, package-private)* | ✅ | ✅ | ❌ | ❌ |
| `protected` | ✅ | ✅ | ✅ | ❌ |
| `public` | ✅ | ✅ | ✅ | ✅ |

```java
class Dog {
    String name;
    double height;
    private double weight;

    public void setWeight(double newWeight) {
        if (newWeight <= 0) {
            throw new IllegalArgumentException("weight must be positive: " + newWeight);
        }
        this.weight = newWeight;
    }

    public double getWeight() { return weight; }
}
```

- Public `weight`: any caller can set it negative
- With the setter: **one place** holds the rule

### Variables and where they live

| Kind | Declared | Lifetime |
| :--- | :--- | :--- |
| Instance variable | In the class body, outside any method | As long as the object |
| Static variable | Same, with `static` | As long as the class is loaded |
| Local variable | Inside a method | One method call |

### Rules people get wrong

* A **non-static** field or method cannot be used from a `static` method without an instance, because a static method has no `this`.
  * A `static` method belongs to the **class, not to an object**
    * called as `ClassName.method()`, no instance needed
    * `instance.method()` also compiles, but the object is ignored (works even on `null`); avoid it
    * use for logic that needs no object state: pure helpers (`Math.max`), factories (`List.of(...)`), `main`
* A **`private` method can be called from anywhere inside its own class.** It cannot be called from outside. The common pattern is a `public` method that does the validation and then calls a `private` helper.
* Exposing the private helper through a pass-through public method defeats the purpose of making it private. Only expose what the contract needs.

> **Tradeoff (the ledger entry):** Getters and setters cost boilerplate and an indirection; accepted because they are the single choke point for validation, and for later changing how the value is stored. A setter that does no validation buys nothing over a public field.

A spot now guards itself. A caller just says `lot.park(car)`, and behind that one line are floors, spots, tickets and pricing.

> *"`park(car)` is one line from outside. Does one class hold everything behind it?"*

---

## 2. Objects holding objects

- **the instinct:** yes, `ParkingLot` holds all the arrays and all the logic
- <a id="problem-god-class"></a>**why that breaks:**
  - a pricing change, a new floor and a new ticket format all edit the same class
  - a second floor means a second set of arrays, kept in step by hand: [the scattered values again](#problem-scattered-values)
- **the solution — one object per job, held in fields:**
  - the lot **has** floors, a floor **has** spots, the lot **has** an object that picks a spot
- **but a field alone does not say how strong the bond is:**
  - demolish the lot and its floors go with it; a car that was parked there does not

- Four ways one class can rely on another, strongest bond first:

| Relationship | Meaning | Lifetime | Example | UML |
| :--- | :--- | :--- | :--- | :--- |
| **Composition** | strong HAS-A, part cannot outlive whole | bound | `ParkingFloor` has `ParkingSpot`s | `*--` |
| **Aggregation** | weak HAS-A, part exists independently | independent | `ParkingSpot` hosts a `Vehicle` | `o--` |
| **Association** | one object holds a reference to / calls another | independent | `Ticket` knows its `Vehicle` | `-->` |
| **Dependency** | uses another type temporarily (parameter, local) | one call | `PaymentService.pay(Ticket)` | `..>` |

```mermaid
classDiagram
    direction LR
    ParkingFloor *-- ParkingSpot : composition
    ParkingSpot o-- Vehicle : aggregation
    Ticket --> Vehicle : association
    PaymentService ..> Ticket : dependency
```

**How to choose.** Ask in order:

1. *"Does X only need Y for one call?"* Dependency, not a field.
2. *"Does X's life end when Y's does?"* Yes means composition; no means aggregation (see [the lifetime test](#the-lifetime-test) below).
3. *"Does X only refer to Y?"* Association.

### The lifetime test

The most dependable way to tell composition from aggregation. Ask about the **whole**:

> **If the whole is deleted, does the part go with it?**

* Yes, the part has no life of its own: **composition** (`*--`)
* No, the part keeps existing: **aggregation** (`o--`), or plain association if the link is only a reference

Applied to the parking lot:

| Whole → Part | If the whole is deleted... | Verdict |
| :--- | :--- | :--- |
| `ParkingLot` → `ParkingFloor` | the floors are meaningless without the lot | **Composition** |
| `ParkingFloor` → `ParkingSpot` | the spots go with their floor | **Composition** |
| `ParkingSpot` → `Vehicle` | the vehicle still exists; it just leaves | **Aggregation** (or association) |
| `Ticket` → `Vehicle` | the vehicle is unaffected; the ticket only refers to it | **Association** |
| `PaymentService` → `Ticket` | nothing is held at all; it is a method parameter | **Dependency** |

How to read and apply it:

* The diamond sits on the **whole's** end
  * `ParkingFloor *-- ParkingSpot` reads "a floor is composed of spots"
  * the reverse ("a spot is composed of a floor") is a common slip
* In code, ownership shows up as **who creates the part and who else can reach it**
  * composition: the whole creates the part and nobody else holds it
  * aggregation: the part is handed in from outside and may be shared
* Both shapes, side by side

```java
class ParkingFloor {                                   // COMPOSITION
    private final List<ParkingSpot> spots = new ArrayList<>();
    ParkingFloor(int spotCount) {
        for (int i = 0; i < spotCount; i++) spots.add(new ParkingSpot());   // created here, owned here
    }
}

class ParkingSpot {                                    // AGGREGATION
    private Vehicle parked;
    boolean assign(Vehicle v) { parked = v; return true; }                  // handed in, not created here
    void vacate() { parked = null; }                                        // the vehicle lives on
}
```

* In Java, "deleted" means "no longer referenced"; in C++ it is literal (a member held by value or `unique_ptr` is destroyed with its owner)

Limits of the test:

* It decides the *requirements*, not the world
  * if your spots must move between floors, the answer becomes aggregation, even though spots "physically belong" to a floor
* Aggregation vs association is genuinely blurry (UML defines aggregation loosely)
  * when unsure, draw the plain association `-->`; it claims less
* It answers the **ownership** sense of composition only
  * the *reuse* sense (hold and delegate instead of inherit) is [Phase 2](../02-composition-over-inheritance/README.md)

The work is split. To pick a spot, the lot holds a `NearestSpot` object. The owner now wants `CheapestSpot` at weekends.

> *"The field is typed `NearestSpot`. How can the same field hold `CheapestSpot` tomorrow?"*

---

## 3. Interfaces

- **the instinct:** hold both, and choose with a flag

```java
ParkingSpot spot = weekend ? cheapest.findSpot(floors, type) : nearest.findSpot(floors, type);
```

- <a id="problem-fixed-type"></a>**why that breaks:**
  - a third rule means another field, another flag, and an edit to `ParkingLot`
  - the lot must know every rule that will ever exist
- **what the lot actually needs:** not a particular class, only one call, "find me a spot"
- **the solution — write down the call, with no insides, and type the field as that:**

```java
interface ParkingStrategy {
    Optional<ParkingSpot> findSpot(List<ParkingFloor> floors, VehicleType type);
}
class NearestSpot  implements ParkingStrategy { /* ... */ }
class CheapestSpot implements ParkingStrategy { /* ... */ }

class ParkingLot { private final ParkingStrategy strategy; /* either one fits */ }
```

  - this is an **interface**

**Definition.** An interface is a contract: *what* a type can do, without saying *how*.

* A class can `implement` any number of interfaces
* Names are conventionally **adjectives or capabilities** (`Drivable`, `Comparable`, `Cloneable`).
* Fields in an interface are implicitly `public static final`: constants. See `PI` in [Drivable.java](java/Drivable.java).
* Methods are implicitly `public`. An implementing class must declare them `public` too.
* Since Java 8 an interface may also contain `default` and `static` methods, and since Java 9 `private` ones. Abstract methods remain the core.

```java
public interface Drivable {
    double PI = 3.14;            // public static final
    int getWheel();              // public abstract
    void setWheels(int numWheels);
    double getSpeed();
    void setSpeed(double speed);
}
```

An interface says: **"A, B and C all satisfy contract X."** Classes that have nothing else in common can share one.

### Analogy: `Democracy` as an interface

* **Purpose:** state what a system must provide to qualify.
* **Contract examples:** `election()`, `voterList()`, `voterQualifications()`, `representation()`.
* Different countries implement these **completely differently**. The interface does not care how.
* **Mental model:** *"If you claim to be a `Democracy`, you must provide these capabilities."*

### Marker interface: `Cloneable`

`Cloneable` has **no methods**. It is a flag that tells `Object.clone()` that copying is permitted. See [section 8](#8-equals-hashcode-and-clone).

One field now accepts any rule, and `ParkingLot` does not know which one it holds.

> *"When the lot calls `strategy.findSpot(...)`, which code runs — and who decides?"*

---

## 4. Polymorphism

- **the instinct:** the caller finds out what it is holding

```java
if (strategy instanceof NearestSpot n)       spot = n.findSpot(floors, type);
else if (strategy instanceof CheapestSpot c) spot = c.findSpot(floors, type);
```

- <a id="problem-type-chain"></a>**why that breaks:**
  - every new rule edits every such chain: [the flag problem](#problem-fixed-type) has come back
  - forget one chain and that rule silently never runs
- **the solution — the object already knows what it is, so let it pick:**

```java
spot = strategy.findSpot(floors, type);      // runs the code of whichever object is there
```

  - one call, many behaviours: **polymorphism**

**Definition.** Code written against one type works with any object that satisfies it, and each object responds with *its own* behaviour.

Two types are involved:

* **Static (declared) type**, `ParkingStrategy`. The compiler checks calls against this.
* **Runtime type**, `NearestSpot` or `CheapestSpot`. The JVM picks the method from this (*dynamic dispatch*).

The compiler only knows `ParkingStrategy`, so a method that only `CheapestSpot` has cannot be called through it. Cast down, and guard the cast:

```java
if (strategy instanceof CheapestSpot cheapest) cheapest.maxPrice();   // Java 16+
```

> A wrong unguarded cast throws `ClassCastException` at runtime. Needing many `instanceof` checks is a design smell: the behaviour should have been a method on the interface.

> **Tradeoff (the ledger entry):** Dynamic dispatch costs a little speed and makes control flow harder to trace statically; accepted because it replaces `if (type == ...)` chains and lets new subtypes plug in without editing callers. This is the mechanism behind the Open/Closed Principle.

Rules now swap freely. The lot also handles `Car` and `Bike`, both behind a `Vehicle` interface. Both keep a plate and validate it the same way, typed out twice.

> *"An interface shares the calls, not the code. Where can the plate logic be written once?"*

---

## 5. Inheritance

- **where we are:** `Vehicle` is an [interface](#3-interfaces), so it can only say *what* each vehicle must offer

```java
interface Vehicle { String licenseNumber(); }
```

- **the instinct:** each vehicle type implements it

```java
class Car implements Vehicle {
    private final String licenseNumber;
    Car(String n) { licenseNumber = n; }                          // plus the plate check
    public String licenseNumber() { return licenseNumber; }
}
class Bike implements Vehicle {
    private final String licenseNumber;
    Bike(String n) { licenseNumber = n; }                         // the same check again
    public String licenseNumber() { return licenseNumber; }       // the same method again
}
```

- <a id="problem-retyped-code"></a>**why that breaks:**
  - the interface forces every type to have `licenseNumber()`, and gives none of them the code for it
  - the field, the check and the method are typed once per vehicle type
  - fix the plate check in `Car`, forget `Bike`, and the two now disagree
- **second instinct, with [what we already have](#2-objects-holding-objects):** move the code into a `Plate` object, and let each vehicle hold one

```java
class Car implements Vehicle {
    private final Plate plate;                                    // the check now lives in Plate
    Car(String n) { plate = new Plate(n); }
    public String licenseNumber() { return plate.number(); }      // forwarding
}
```

- <a id="problem-forwarding"></a>**why that still hurts:**
  - the check is written once, but `Bike`, `Truck` and `Bus` must each repeat the field, the constructor and the forwarding method
  - 5 shared calls × 4 vehicle types = 20 methods that only pass the call on
- **what is missing:** a `Vehicle` that holds the field **and** the code, so `Vehicle` must become a **class**
  - an interface has no instance fields; even a `default` method there has no `licenseNumber` to read
- **the solution — let each vehicle *be* the common thing, plus its own extras:**

```java
class Vehicle {
    private final String licenseNumber;
    Vehicle(String n)       { licenseNumber = n; }
    String licenseNumber()  { return licenseNumber; }
    int spotsNeeded()       { return 1; }
}
class Car   extends Vehicle { Car(String n)   { super(n); } }
class Truck extends Vehicle { Truck(String n) { super(n); } @Override int spotsNeeded() { return 2; } }
```

  - writing the common part once and taking it: **inheritance**
  - doing an inherited action differently (`Truck.spotsNeeded`): **overriding**

**Definition.** A subclass acquires the fields and methods of a superclass, forming an **IS-A** relationship (`Cat` is an `Animals`).

```mermaid
classDiagram
    class Animals {
        -String name
        +String favFood
        #changeName(String) void
        #getName() String
        +walkAround() void
    }
    class Cat {
        +String favToy
        +walkAround() void
        +getToy() String
    }
    Animals <|-- Cat
```

### Overriding still dispatches on the real object

```java
Animals tobby = new Cat("Tobby", "Salmon", "Ball");
tobby.walkAround();   // prints the Cat version: "Tobby purrs around"
```

* Same dynamic dispatch as [section 4](#4-polymorphism), now through a parent class instead of an interface

<details>
<summary><b>Does the same happen in C++?</b> Yes, with two catches</summary>

* Dispatch is dynamic **only for `virtual` methods**, through a pointer or reference
  * `p->walkAround()` runs `Cat`'s version; `p->plain()` (not `virtual`) runs `Animals`' version
  * opposite default to Java, where every instance method is dynamic
* Copying by value **slices** the object
  * `Animals sliced = cat;` keeps only the `Animals` part, so `sliced.walkAround()` runs `Animals`' version
* Derived-only members through a base pointer are a **compile error**, same as Java
  * `p->getToy()` fails with `no member named 'getToy' in 'Animals'`
  * reach it with `dynamic_cast<Cat*>(p)`, which returns `nullptr` on failure instead of throwing

</details>

<details>
<summary><b>Does the same happen in Python?</b> Dispatch yes, compile-time rejection no</summary>

* Dispatch is **always** by the object's real class, so an override always wins and nothing needs marking
* There is no compile step, so no compile error
  * `animals.get_toy()` on an `Animals` object raises `AttributeError` at **runtime**
  * on a `Cat` it just works, even if the variable is annotated `Animals`
  * a type checker (mypy, pyright) can flag it from the annotation; the interpreter never does
* Nothing to cast: Python has no separate declared type to cast away from

</details>

<details>
<summary><b>Does the same happen in C?</b> No, there is nothing to dispatch</summary>

* C has no classes, inheritance or overriding, so there is no polymorphism problem to hit
* The effect is built by hand with a function pointer in a struct (`tobby.walk_around()` calls whatever the pointer holds)
  * a C++ virtual table automates exactly this

</details>

Three details worth remembering:

* **Methods** are dispatched dynamically. **Fields** are not: a field is resolved from the static type.
* **`static` methods** are not polymorphic either
  * they belong to the class, so there is no object to dispatch on
  * the compiler picks one from the declared class, not the object's runtime type
  * so they cannot be overridden; a same-signature method in a subclass only *hides* the parent's
* **Overloading** (same name, different parameters) is chosen at compile time. **Overriding** is chosen at runtime. Only overriding is "polymorphism" in the sense above.

### The example in this repo

From [Animals.java](java/Animals.java) and [Cat.java](java/Cat.java):

* `name` is `private`. `Cat` cannot touch it, so it goes through `getName()`.
* `getName()` and `changeName()` are `protected final`. Subclasses may *call* them but may not *override* them.
* `Cat.walkAround()` replaces `Animals.walkAround()`. That is overriding.

### `@Override`

Put `@Override` on every overriding method. It makes the compiler check that you really are overriding something.

* Without it, a typo (`walkarround`) silently creates a **new** method and the parent's version still runs.
* If someone later changes the parent's signature, every subclass with `@Override` fails to compile, which is exactly the list of places to fix.
* **An override replaces the body, never the signature; change the parameters and it is a new method (overload), not an override.**

> `Cat.walkAround()` in this repo has `@Override` commented out. It works, but this is the safety net being left off.

A **method signature** is the name plus the number, types and order of the parameters. The return type and `throws` clause are not part of it.

### What `final` means (three different things)

| On a... | Meaning |
| :--- | :--- |
| variable | cannot be reassigned after initialisation |
| method | cannot be overridden |
| class | cannot be extended |

- c/cpp: `const` for variables
  - C has nothing for methods or classes (it has none)
  - C++ also has `final` on virtual methods and classes (C++11)
- python: `typing.Final` (variable), `@typing.final` (method, class)
  - checked only by type checkers like mypy; the interpreter does not enforce it
- golang: `const` for compile-time constants only
  - no way to freeze a variable
  - method and class rows do not apply: no overriding, no inheritance

### Why inheritance is a tradeoff, not a default

- Gain: no duplication, a superclass fix reaches every subclass
- Risk, from the same property: a superclass change silently changes every subclass (*fragile base class*)
- The superclass's internals become part of the subclasses' contract

> **Tradeoff (the ledger entry):** Inheritance costs coupling between parent and child; accepted only when the relationship is genuinely IS-A and the parent is designed for extension. Otherwise prefer composition (→ [Phase 2](../02-composition-over-inheritance/README.md), after [SOLID](../01-solid-principles/README.md)).

The plate logic now lives in one parent. That parent also had to answer `spotsNeeded()`, and it answered `1`.

> *"Every real vehicle is a specific type: a car, a bike, a truck - and naturally these will need their own kind of spots. So what should `Vehicle.spotsNeeded()` itself return?"*

---

## 6. Abstract classes

- **the instinct:** return a sensible default, `1`
- <a id="problem-fake-default"></a>**why that breaks:**
  - parking needs differ by type: slot size, number of spots, zone or floor
    - a bike needs a far smaller slot than a car, and a truck a far bigger one
  - so no single default is right for more than one of them
  - a new `Bike` or `Truck` that forgets to override silently gets the parent's car-sized answer
    - the bike wastes most of a car slot; the truck does not fit in one
  - nothing fails at compile time, and nothing fails at run time
  - `new Vehicle("KA-01")` compiles, though no such thing exists
- **the solution — declare the method, give it no body, and forbid creating the parent:**

```java
abstract class Vehicle {                                          // was: class Vehicle
    private final String licenseNumber;
    Vehicle(String n)       { licenseNumber = n; }
    String licenseNumber()  { return licenseNumber; }             // shared code stays
    abstract int spotsNeeded();                                   // was: { return 1; }
}
class Car extends Vehicle {
    Car(String n) { super(n); }
    @Override int spotsNeeded() { return 1; }                     // Car must now say it too
}
class Truck extends Vehicle {
    Truck(String n) { super(n); }
    @Override int spotsNeeded() { return 2; }                     // leave this out: compile error
}
```

  - this is an **abstract class**

**Definition.** An abstract class is a partially built class: some methods have bodies, some are only declared.

[Crashable.java](java/Crashable.java):

```java
public abstract class Crashable {
    boolean carDrivable = true;

    public void youCrashed() { this.carDrivable = false; }   // implemented, shared

    public abstract void setCarStrength(int strength);        // subclasses must supply
    public abstract int getCarStrength();
}
```

* An abstract class **cannot be instantiated** (`new Crashable()` does not compile).
* A concrete subclass must implement every remaining abstract method, or be abstract itself.
* It can hold **state** (fields, constructors). An interface cannot hold instance state.
* Modifier order (`abstract public` vs `public abstract`) makes no difference.

**The abstract class provides the skeleton; subclasses fill in the missing pieces.**

### Analogy: `Election` as an abstract class

* **Shared and implemented:** open the election, collect ballots, common validation, close and finalise.
* **Left abstract:** how to count votes, how to determine the winner, system-specific ballot rules.
* **Concrete subclasses:** first-past-the-post; ranked-choice (voters rank candidates, and if a voter's first choice is eliminated, the vote transfers to their next preference); proportional representation.
* **Mental model:** *"I know the general process of an election. You, the particular system, tell me how the variable parts work."*

This is the **Template Method** pattern in miniature (→ Phase 3).

The compiler now catches a missing answer. But [an interface](#3-interfaces) also forces a class to supply its methods.

> *"An interface and an abstract class can each force every vehicle type to write `spotsNeeded()`. So when should you pick which?"*

---

## 7. Interface vs abstract class

- **the instinct:** always the abstract class, since it demands methods *and* shares code
- **why that breaks:**
  - a parent says "you are one of my family"; a promise only says "you can do this"
  - an electric car and a phone can both be charged, but share no family and no charging code
  - `NearestSpot` and `CheapestSpot` share one call, `findSpot(floors, type)`, which is all the lot needs from either
    - they share no state and no code for answering it, so an interface fits and a parent would give them nothing
- **the solution — ask what the implementers share:**
  - only a promise (`ParkingStrategy`) → interface
  - state or code as well (`Vehicle` and its plate) → abstract class

| | Interface | Abstract class |
| :--- | :--- | :--- |
| Says | *"You must satisfy this contract."* | *"You inherit this process; customise the varying parts."* |
| Instance state | No (constants only) | Yes |
| Constructors | No | Yes |
| How many per class (Java only; Python and C++ allow several) | Many (`implements A, B, C`) | One (`extends`) |
| Relationship | CAN-DO, across unrelated types | IS-A, within one family |
| Typical use | Capability, plug-in point, dependency type | Shared skeleton, shared state |

[Vehicle.java](java/Vehicle.java) uses both at once:

```java
public class Vehicle extends Crashable implements Drivable, Cloneable { ... }
```

`Crashable` supplies shared crash behaviour; `Drivable` states the driving contract; `Cloneable` marks it copyable.

**"Only one abstract class" is a Java rule, not an OOP rule.** The same `Vehicle`, `Chargeable` and `ElectricCar`:

<details>
<summary><b>Python</b></summary>

```python
from abc import ABC, abstractmethod

class Vehicle(ABC):                                   # abstract class 1
    def __init__(self, license_number):
        self.license_number = license_number          # shared state and code
    @abstractmethod
    def spots_needed(self): ...

class Chargeable(ABC):                                # abstract class 2
    def charge(self):                                 # shared code
        print(f"charging {self.plug_type()}")
    @abstractmethod
    def plug_type(self): ...

class ElectricCar(Vehicle, Chargeable):               # both extended: fine in Python
    def spots_needed(self): return 1
    def plug_type(self):    return "CCS2"

car = ElectricCar("KA-01")
car.charge()                                          # charging CCS2
print(car.license_number, car.spots_needed())         # KA-01 1
```

* If both parents define the same name, Python takes the first in its lookup order (`ElectricCar.__mro__`), here `Vehicle`'s

</details>

<details>
<summary><b>C++</b></summary>

```cpp
#include <iostream>
#include <string>

class Vehicle {                                       // abstract class 1
public:
    explicit Vehicle(std::string plate) : licenseNumber(plate) {}   // shared state and code
    virtual int spotsNeeded() = 0;
    std::string licenseNumber;
};

class Chargeable {                                    // abstract class 2
public:
    void charge() { std::cout << "charging " << plugType() << "\n"; }   // shared code
    virtual std::string plugType() = 0;
};

class ElectricCar : public Vehicle, public Chargeable {   // both extended: fine in C++
public:
    explicit ElectricCar(std::string plate) : Vehicle(plate) {}
    int spotsNeeded() override      { return 1; }
    std::string plugType() override { return "CCS2"; }
};

int main() {
    ElectricCar car("KA-01");
    car.charge();                                                     // charging CCS2
    std::cout << car.licenseNumber << " " << car.spotsNeeded() << "\n";   // KA-01 1
}
```

* If both parents define the same name, C++ rejects the unqualified call as ambiguous; you name the parent, e.g. `Chargeable::charge()`

</details>

**Rule of thumb.** Start with an interface. Reach for an abstract class only when several implementations genuinely share state or a fixed algorithm skeleton.

> **Tradeoff (the ledger entry):** An abstract base class gives free code reuse but ties every implementer to one family (in Java it also spends your single `extends` slot); an interface leaves them unrelated, but each writes its own code (or uses `default` methods). Accepted: interface by default, abstract class for a shared skeleton.

### All the relationships, now that every kind exists

| Relationship | Meaning | Lifetime | Example | UML |
| :--- | :--- | :--- | :--- | :--- |
| **Inheritance** | IS-A | n/a | `Car` is a `Vehicle` | `<\|--` |
| **Realization** | implements a contract | n/a | `Vehicle` implements `Drivable` | `<\|..` |
| **Composition** | strong HAS-A, part cannot outlive whole | bound | `ParkingFloor` has `ParkingSpot`s | `*--` |
| **Aggregation** | weak HAS-A, part exists independently | independent | `ParkingSpot` hosts a `Vehicle` | `o--` |
| **Association** | one object holds a reference to / calls another | independent | `Ticket` knows its `Vehicle` | `-->` |
| **Dependency** | uses another type temporarily (parameter, local) | one call | `PaymentService.pay(Ticket)` | `..>` |

```mermaid
classDiagram
    direction LR
    Vehicle <|-- Car : inheritance
    Drivable <|.. Vehicle : realization
    ParkingFloor *-- ParkingSpot : composition
    ParkingSpot o-- Vehicle : aggregation
    Ticket --> Vehicle : association
    PaymentService ..> Ticket : dependency
```

* Before drawing IS-A, ask: *"Is X truly a kind of Y, and substitutable for it everywhere?"* If not, it is **not** inheritance

Objects are now held and passed around. A spot refers to a car, and so does its ticket, and tickets are also reloaded from disk.

> *"Two references both show plate `KA-01`. Are they the same car?"*

---

## 8. `equals`, `hashCode` and `clone`

- **the instinct:** compare them with `==`
- <a id="problem-two-objects-one-car"></a>**why that breaks:**
  - `==` asks "same object?", not "same car?"
  - a ticket reloaded from disk builds a new `Vehicle` object → `==` says no
  - a `HashMap` of parked cars cannot find it, so the driver "was never here"
- **the solution — say what equality means for this class:**
  - override `equals` (every class inherits it from `Object`), and `hashCode` to agree with it
  - when you want a second, independent object, copy it

All three come from `Object`.

### `equals` and `hashCode`

* Default `equals` is **reference equality**: true only if both references point to the same object. Identical fields in two objects do not count.
* Contract: **if `a.equals(b)` then `a.hashCode() == b.hashCode()`.**
* The reverse is not required: unequal objects may share a hash code (a *collision*).
* A hash code is only guaranteed stable within **one run** of the program. Never persist it.
* **Override both together or neither.** Overriding `equals` alone breaks `HashMap`/`HashSet`, which look objects up by hash first.

```python
class PlainVehicle:                       # no __eq__, no __hash__
    def __init__(self, plate):
        self.plate = plate

a, b = PlainVehicle("KA-01"), PlainVehicle("KA-01")
alias = a
print(a == alias)                         # True:  same object
print(a == b)                             # False: same plate, two objects
print(b in {a})                           # False: the "driver was never here" bug

class Vehicle:
    def __init__(self, plate):
        self.plate = plate

    def __eq__(self, other):                            # Java: equals
        return isinstance(other, Vehicle) and self.plate == other.plate

    def __hash__(self):                                 # Java: hashCode
        # hash() is built in: it calls the argument's __hash__, here str's, over the characters
        return hash(self.plate)                         # same field as __eq__

a, b = Vehicle("KA-01"), Vehicle("KA-01")
print(a is b)                                           # False: two objects
print(a == b)                                           # True:  same plate
# the same built-in on a Vehicle: it calls Vehicle.__hash__ above
print(hash(a) == hash(b))                               # True:  the contract
print(b in {a})                                         # True:  found by hash, then ==
```

### Aliasing vs cloning

```python
import copy

class Vehicle:
    def __init__(self, plate):
        self.plate = plate

class Car(Vehicle):
    pass

car = Car("KA-01")

alias = car                               # same object, two names
car.plate = "KA-02"
print(alias.plate)                        # KA-02: there is only one object

clone = copy.copy(car)                    # a new object (shallow copy)
car.plate = "KA-03"
print(clone.plate)                        # KA-02: the copy did not change
print(clone is car)                       # False
print(type(clone).__name__)               # Car: the runtime class is kept
```

* Every object can be copied with `copy.copy()`: nothing to implement, nothing to cast
* The copy keeps the **runtime** class, so a copied `Car` is still a `Car`
* It is a **distinct object**: `is` is false, and so is `==` unless the class defines `__eq__`
* `copy.copy()` is **shallow**: objects referenced by fields are shared between original and copy
* `copy.deepcopy()` copies those referenced objects too
* `__copy__` and `__deepcopy__` let a class change how it is copied

> **Tradeoff (the ledger entry):** `copy.copy` costs nothing to write but shares nested objects, and `copy.deepcopy` copies everything reachable, including things meant to be shared. Accepted: shallow by default, deep only when the copy must own its parts.

---

## Conclusion — what the questions built

- **class and object** — solves [values scattered across arrays](#problem-scattered-values)
- **encapsulation and abstraction** — solves [every caller having to remember the rule](#problem-open-fields)
- **has-a relationships** — solves [one class doing every job](#problem-god-class)
- **interface** — solves [a field locked to one class](#problem-fixed-type)
- **polymorphism** — solves [type-checking chains](#problem-type-chain)
- **inheritance and overriding** — solves [the same code typed into every vehicle](#problem-retyped-code) and [forwarding boilerplate](#problem-forwarding)
- **abstract class** — solves [a default that lies](#problem-fake-default)
- **`equals`, `hashCode`, copying** — solves [one car seen as two](#problem-two-objects-one-car)

---

## Worked example: the parking lot spine

Every idea in this module, in one small design. The comments in capitals name them.

```python
import copy
from abc import ABC, abstractmethod
from enum import Enum

class SpotSize(Enum):                           # ENUM: a fixed set of named values
    SMALL = 1
    MEDIUM = 2
    LARGE = 3

# ABSTRACT CLASS: shared state and code, plus one question it cannot answer
class Vehicle(ABC):
    def __init__(self, plate):
        self.plate = plate

    @abstractmethod
    def spot_size(self): ...

    # EQUALITY: same plate means same car
    def __eq__(self, other):
        return isinstance(other, Vehicle) and self.plate == other.plate

    def __hash__(self):                         # must agree with __eq__
        return hash(self.plate)

# INHERITANCE: each is a Vehicle and gets plate, __eq__ and __hash__ for free
class Car(Vehicle):
    def spot_size(self):                        # OVERRIDING
        return SpotSize.MEDIUM

class Bike(Vehicle):
    def spot_size(self):
        return SpotSize.SMALL

class Truck(Vehicle):
    def spot_size(self):
        return SpotSize.LARGE

# CLASS: the blueprint. Each ParkingSpot(...) call makes one OBJECT
class ParkingSpot:
    def __init__(self, spot_id, size):
        self.spot_id = spot_id
        self.size = size
        # ENCAPSULATION: `_` says only assign() and vacate() should change this
        # AGGREGATION: holds a Vehicle made elsewhere, which outlives the spot
        self._vehicle = None

    def is_free(self):
        return self._vehicle is None

    def assign(self, vehicle):
        if not self.is_free():
            raise ValueError("spot is taken")
        self._vehicle = vehicle

    def vacate(self):
        self._vehicle = None

class ParkingFloor:
    def __init__(self, number, sizes):
        # COMPOSITION: the floor creates its spots, and they go when it goes
        self.spots = [ParkingSpot(f"{number}-{i}", size) for i, size in enumerate(sizes)]

# INTERFACE: only a promise, no state and no code
class ParkingStrategy(ABC):
    @abstractmethod
    def find_spot(self, floors, size): ...

class LowestFloor(ParkingStrategy):
    def find_spot(self, floors, size):
        return next((s for f in floors for s in f.spots if s.is_free() and s.size == size), None)

class HighestFloor(ParkingStrategy):
    def find_spot(self, floors, size):
        return LowestFloor().find_spot(floors[::-1], size)

class Ticket:
    def __init__(self, vehicle, spot):
        self.vehicle = vehicle                  # ASSOCIATION: the ticket only refers to these
        self.spot = spot

    def print_on(self, printer):                # DEPENDENCY: printer is used for this call only
        printer.write(f"{self.vehicle.plate} at {self.spot.spot_id}")

class ConsolePrinter:
    def write(self, text):
        print(text)

# ABSTRACTION: a gate needs only park() and leave()
class ParkingLot:
    def __init__(self, layout, strategy):
        self._floors = [ParkingFloor(n, sizes) for n, sizes in enumerate(layout)]   # COMPOSITION
        self._strategy = strategy               # HAS-A, known only by its interface
        self._tickets = {}                      # keyed by Vehicle, so __hash__ and __eq__ are used

    def park(self, vehicle):
        # POLYMORPHISM: which spot_size() and which find_spot() run depends on the actual objects
        spot = self._strategy.find_spot(self._floors, vehicle.spot_size())
        if spot is None:
            return None
        spot.assign(vehicle)
        self._tickets[vehicle] = Ticket(vehicle, spot)
        return self._tickets[vehicle]

    def leave(self, vehicle):
        ticket = self._tickets.pop(vehicle)
        ticket.spot.vacate()
        return ticket

# usage
S, M, L = SpotSize.SMALL, SpotSize.MEDIUM, SpotSize.LARGE
layout = [[S, M], [M, L]]                                    # two floors
lot = ParkingLot(layout, LowestFloor())
car = Car("KA-01")
lot.park(car).print_on(ConsolePrinter())                     # KA-01 at 0-1

top_first = ParkingLot(layout, HighestFloor())               # same lot code, different rule
top_first.park(Car("KA-02")).print_on(ConsolePrinter())      # KA-02 at 1-0

reloaded = Car("KA-01")                                      # the same car, read back from disk
print(reloaded is car, reloaded == car)                      # False True
print(lot.leave(reloaded).spot.spot_id)                      # 0-1: found by plate

alias = car                                                  # ALIASING: one object, two names
clone = copy.copy(car)                                       # COPY: a second, equal object
print(alias is car, clone is car, clone == car)              # True False True
```

| Idea | Where in the code | Section |
| :--- | :--- | :--- |
| Class and object | `ParkingSpot` and each `ParkingSpot(...)` | [0](#0-from-nothing-why-a-class-at-all) |
| Encapsulation | `_vehicle`, changed only by `assign` and `vacate` | [1](#1-abstraction-and-encapsulation) |
| Abstraction | a gate uses only `park` and `leave` | [1](#1-abstraction-and-encapsulation) |
| Composition | `ParkingLot` makes floors, `ParkingFloor` makes spots | [2](#2-objects-holding-objects) |
| Aggregation | `ParkingSpot` holds a `Vehicle` | [2](#2-objects-holding-objects) |
| Association | `Ticket` refers to a vehicle and a spot | [2](#2-objects-holding-objects) |
| Dependency | `print_on(printer)` | [2](#2-objects-holding-objects) |
| Interface | `ParkingStrategy` | [3](#3-interfaces) |
| Polymorphism | `find_spot` and `spot_size` in `park` | [4](#4-polymorphism) |
| Inheritance and overriding | `Car`, `Bike`, `Truck` | [5](#5-inheritance) |
| Abstract class | `Vehicle` | [6](#6-abstract-classes) |
| Interface vs abstract class | `ParkingStrategy` shares nothing, `Vehicle` shares a plate | [7](#7-interface-vs-abstract-class) |
| Equality, hashing, copying | `__eq__`, `__hash__`, `reloaded`, `clone` | [8](#8-equals-hashcode-and-clone) |

---

## Design exercise

> *Paper-based. Think, then write.*

**Task.** A food-delivery app needs `Restaurant`, `MenuItem`, `Order`, `DeliveryPartner`, `Payment`. Payments can be card, UPI or wallet, and new methods will keep arriving.

1. For each pair below, name the relationship and justify it with the lifetime question: `Restaurant`–`MenuItem`, `Order`–`MenuItem`, `Order`–`DeliveryPartner`, `Order`–`Payment`.
2. Decide: should `Payment` be an interface or an abstract class? Write down what state, if any, the three methods share, and what that implies.
3. Pick one field that must never be negative or empty, make it `private`, and write the single method that guards it.
4. Write a one-paragraph ADR: where would you be tempted to use inheritance, and why do you choose composition instead?

**Solution:** [design-exercise/](design-exercise/README.md). Write your own answer first.

**Why this exercise matters.** In an LLD interview, the class diagram *is* the answer. Each box and arrow is a relationship you have to defend. If you can say "composition, because the part dies with the whole" instead of "I just drew a diamond", you are already ahead.

---

## Sources

Recorded for orientation. **These links were not fetched during this rewrite** (see Verification note).

* Oracle, *The Java Tutorials*: Classes and Objects, Interfaces and Inheritance, access control: <https://docs.oracle.com/javase/tutorial/java/>
* Gosling et al., *The Java Language Specification* (modifiers, `final`, method overriding, interfaces): <https://docs.oracle.com/javase/specs/>
* `java.lang.Object` API (`equals`, `hashCode`, `clone` contracts): <https://docs.oracle.com/en/java/javase/21/docs/api/java.base/java/lang/Object.html>
* Bloch, *Effective Java* (3rd ed.): equals/hashCode contract, "Favor composition over inheritance", "Override `clone` judiciously".
* Gamma, Helm, Johnson, Vlissides, *Design Patterns* (1994): "favor object composition over class inheritance".
* Original notes in this repo (previous README) and the [Java examples](java/).

---

**Verification note:** Status **🟡 written**. Sections were later reordered along the chain of needs (composition after interfaces) and each rewritten in the shape of the AMQP modules (instinct, why it breaks, solution, then the question the next section answers) on the parking lot; the new Java snippets were not compiled. This is a module-only rewrite: the Step 7 literature survey (fetch every source, per-entry accessed dates) and the Step 8 memory-less verifier rounds were **not run**. Technical claims were checked by hand against the Java source files in `java/`, and against the author's knowledge of the language, not against fetched docs. Corrected from the previous notes: the `Dog` snippet (missing type, wrong inheritance claim), "a private method cannot be called inside its own class" (false), "interfaces allow only abstract methods" (outdated since Java 8), "public interface makes methods public" (they are implicitly public regardless), and the `final` description.

**Next module:** [Phase 1 — SOLID Principles & Clean Code](../01-solid-principles/README.md) — the rules for using these tools without making a mess.
