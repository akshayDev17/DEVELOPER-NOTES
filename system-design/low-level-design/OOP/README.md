# Phase 0 · OOP Foundations & Class Relationships

> **Module question:** How do you decide what an object hides, what it inherits, what it promises, and what it merely uses?
> **Cross-cutting threads:** Failure modes · Tradeoff ledger
> **Domain spine:** A parking lot (`Vehicle`, `ParkingSpot`, `ParkingLot`), the same running example used in the [LLD master README](../README.md) and the [SOLID module](../SOLID/README.md).
> **Language:** Java for the concept sections. The practice problems are also solved in C++, Python and Go.

This is the extended module behind **Phase 0** of the [LLD coursework](../README.md#phase-0-oop-foundations--class-relationships). It teaches the four pillars and the class relationships as *design decisions*, not syntax.

**Runnable code** lives in [java/](java/). Each section below points to the file that demonstrates it. The six concept files (`Animals`, `Cat`, `Crashable`, `Drivable`, `Vehicle`, `Composition`) are also ported to [cpp/](cpp/), [python/](python/) and [golang/](golang/), with comments on where each language differs.

| Section | Demonstrated in |
| :--- | :--- |
| Inheritance, polymorphism, casting, `clone` | [Animals.java](java/Animals.java), [Cat.java](java/Cat.java), [Test14.java](java/Test14.java) |
| Composition vs inheritance (fragile base class) | [Composition.java](java/Composition.java) |
| Interface + abstract class together | [Drivable.java](java/Drivable.java), [Crashable.java](java/Crashable.java), [Vehicle.java](java/Vehicle.java), [Tut15.java](java/Tut15.java) |

**Practice problems.** Five interview-style prompts in increasing difficulty, each solved in Java, C++, Python and Go: [problems/](problems/README.md). They are the cases where the pillars are *not* obvious from the problem statement but still make the design simpler.

---

## Contents

1. [Opening scene](#opening-scene--the-weight-that-went-negative)
2. [Abstraction and encapsulation](#1-abstraction-and-encapsulation)
3. [Inheritance](#2-inheritance)
4. [Composition](#3-composition)
5. [Polymorphism](#4-polymorphism)
6. [Interfaces](#5-interfaces)
7. [Abstract classes](#6-abstract-classes)
8. [Interface vs abstract class](#7-interface-vs-abstract-class)
9. [Class relationships](#8-class-relationships)
10. [`equals`, `hashCode` and `clone`](#9-equals-hashcode-and-clone)
11. [Worked example: parking lot](#worked-example-the-parking-lot-spine)
12. [Design exercise](#design-exercise)
13. [Sources](#sources)

---

## Opening scene — the weight that went negative

A pet-clinic app has a `Dog` class with a public `weight` field. Three teams write code against it. One team's import script reads a malformed CSV and writes `dog.weight = -4`. The dosage calculator multiplies by that weight and recommends a negative dose. Nobody can find the bug quickly, because *every line of code in the system is allowed to write that field*.

Fixing it means auditing every caller. The class never promised "weight is positive". It only stored a number.

> **Failure mode (the module in one line):** treating a class as a bag of fields, not as a guardian of its own invariants.

---

## 1. Abstraction and encapsulation

**Abstraction** decides *what a caller gets to see*: a small surface (`park(vehicle)`) over a complicated inside (spot search, locking, pricing).

**Encapsulation** *enforces* it. State and the methods that operate on it live in one class. Access modifiers stop outsiders from touching state directly, so the class can keep its invariants true.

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

If `weight` were public, any caller could set it negative. With the setter, there is **one place** where the rule lives.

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
  * A static method is **not polymorphic**
    * the compiler picks it from the declared class, not the object's runtime type
    * so it cannot be overridden; a same-signature method in a subclass only *hides* it
    * the opposite of dynamic dispatch ([section 4](#4-polymorphism))
* A **`private` method can be called from anywhere inside its own class.** It cannot be called from outside. The common pattern is a `public` method that does the validation and then calls a `private` helper.
* Exposing the private helper through a pass-through public method defeats the purpose of making it private. Only expose what the contract needs.

> **Tradeoff (the ledger entry):** Getters and setters cost boilerplate and an indirection; accepted because they are the single choke point for validation, and for later changing how the value is stored. A setter that does no validation buys nothing over a public field.

---

## 2. Inheritance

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

Inheritance removes duplication and propagates a superclass fix to every subclass. The same property is the risk: a change in the superclass silently changes every subclass (the *fragile base class* problem). The superclass's internals become part of the subclasses' contract.

> **Tradeoff (the ledger entry):** Inheritance costs coupling between parent and child; accepted only when the relationship is genuinely IS-A and the parent is designed for extension. Otherwise prefer composition (→ [section 3](#3-composition), and [SOLID](../SOLID/README.md)).

---

## 3. Composition

**Definition.** A class reuses another by **holding an instance in a field and delegating to it** (HAS-A), instead of extending it (IS-A).

The word has two senses. This section is the second one.

| Sense | Question it answers | Where |
| :--- | :--- | :--- |
| **Ownership relationship** (UML `*--`) | Does the part die with the whole? | [section 8](#8-class-relationships) |
| **Reuse technique** (this section) | How do I reuse behaviour without inheriting it? | here |

```mermaid
classDiagram
    direction LR
    class Bag {
        <<interface>>
        +add(e) boolean
        +addAll(c) boolean
        +size() int
    }
    Bag <|.. HashBag
    Bag <|.. CountingBag
    CountingBag --> Bag : holds and delegates to
```

### Why it beats inheritance: the fragile base class, shown

Goal: count how many elements were added to a bag. Full code: [Composition.java](java/Composition.java).

`HashBag.addAll()` is implemented by calling `this.add()` for each element. That is a private detail of the parent.

```java
// INHERITANCE: override both methods to count
class InheritedCountingBag<E> extends HashBag<E> {
    public boolean add(E e)                          { addCount++;          return super.add(e); }
    public boolean addAll(Collection<? extends E> c) { addCount += c.size(); return super.addAll(c); }
}
```

`super.addAll(c)` calls `this.add()`, which is now the override, so every element is counted **twice**.

```java
// COMPOSITION: hold a Bag and delegate
class CountingBag<E> implements Bag<E> {
    private final Bag<E> inner;
    public boolean add(E e)                          { addCount++;          return inner.add(e); }
    public boolean addAll(Collection<? extends E> c) { addCount += c.size(); return inner.addAll(c); }
}
```

`inner.addAll(c)` calls `inner.add()`, not the wrapper's `add()`, so the count is right.

```
inheritance: addCount = 6  (expected 3)
composition: addCount = 3  (expected 3)
```

* The inheritance version is correct only while the parent keeps calling `add()` from `addAll()`
  * if the parent later stops doing so, the count silently becomes 3 and the fix is now wrong
  * this is why "the superclass's internals become part of the subclasses' contract" ([section 2](#why-inheritance-is-a-tradeoff-not-a-default))
* A delegate never calls back into the wrapper, so the parent's internals stop mattering

### Rules people get wrong

* Hold the part by its **interface**, not its concrete class
  * `Bag<E> inner`, not `HashBag<E> inner`
  * otherwise you cannot swap the part, and half the benefit is gone
* Do not leak the part
  * a getter that returns `inner` lets callers bypass your counting
  * encapsulation ([section 1](#1-abstraction-and-encapsulation)) still applies to the field you hold
* The flip side of "no call-backs": a wrapper cannot intercept the part's internal calls
  * if you need that, you actually want a hook (template method, [section 6](#6-abstract-classes)), not either of these
* Implement the interface if callers must treat the wrapper as the part
  * `CountingBag implements Bag`, so it can be passed anywhere a `Bag` is expected
* Inheritance leaks the whole parent API
  * the JDK's own `Stack extends Vector` exposes `insertElementAt` and friends, so a "stack" can be broken from outside
  * a `Stack` that holds a list exposes only `push`, `pop`, `peek`

### Where it shows up in this repo

* [Problem 5](problems/05_parking_spot_lifecycle.md): the spot holds a state object and swaps it at runtime
  * inheritance cannot do this, because an object cannot change its class
* [Worked example](#worked-example-the-parking-lot-spine): `ParkingLot` holds a `ParkingStrategy`
* [Problem 4](problems/04_board_game_engine.md), Go: `Game` holds a `Rules` interface
  * Go has no inheritance, so composition is the **only** way to reuse
  * Go struct embedding is composition with method promotion, not inheritance (see [golang problem 2](golang/examples/02_disk_usage/solution.go))

> **Tradeoff (the ledger entry):** Composition costs forwarding methods (a real `Set` needs about 15 of them) and cannot intercept the part's internal calls; accepted because the wrapper no longer depends on the part's internals, and the part can be swapped at runtime.

Inheritance is still right for a true IS-A relationship with a parent designed for extension (see the tradeoff in [section 2](#why-inheritance-is-a-tradeoff-not-a-default)).

---

## 4. Polymorphism

**Definition.** Code written against a supertype works with any subtype, and each object responds with *its own* behaviour.

```java
Animals tobby = new Cat("Tobby", "Salmon", "Ball");
tobby.walkAround();   // prints the Cat version: "Tobby purrs around"
```

Two types are involved:

* **Static (declared) type**, `Animals`. The compiler checks calls against this.
* **Runtime type**, `Cat`. The JVM picks the overriding method from this (*dynamic dispatch*).

That is why `tobby.walkAround()` runs `Cat`'s code, while this does not compile:

```java
tobby.getToy();   // compile error: Animals has no getToy()
```

The error appears at **compile time**, because the compiler only knows `Animals`. To reach `Cat`-only members, cast down, and guard the cast:

```java
if (tobby instanceof Cat) {
    Cat cat = (Cat) tobby;
    System.out.println(cat.getToy());
}
```

> A cast that fails throws `ClassCastException` at runtime. Needing many `instanceof` checks is a design smell: it usually means the behaviour should have been a method on the supertype.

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

Two details worth remembering:

* **Methods** are dispatched dynamically. **Fields** are not: a field is resolved from the static type.
* **Overloading** (same name, different parameters) is chosen at compile time. **Overriding** is chosen at runtime. Only overriding is "polymorphism" in the sense above.

> **Tradeoff (the ledger entry):** Dynamic dispatch costs a little speed and makes control flow harder to trace statically; accepted because it replaces `if (type == ...)` chains and lets new subtypes plug in without editing callers. This is the mechanism behind the Open/Closed Principle.

---

## 5. Interfaces

**Definition.** An interface is a contract: *what* a type can do, without saying *how*.

* A class can `extend` only one class but can `implement` any number of interfaces. That is Java's answer to multiple inheritance.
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

An interface says: **"A, B and C all satisfy contract X."** Unrelated classes from different inheritance trees can share one.

### Analogy: `Democracy` as an interface

* **Purpose:** state what a system must provide to qualify.
* **Contract examples:** `election()`, `voterList()`, `voterQualifications()`, `representation()`.
* Different countries implement these **completely differently**. The interface does not care how.
* **Mental model:** *"If you claim to be a `Democracy`, you must provide these capabilities."*

### Marker interface: `Cloneable`

`Cloneable` has **no methods**. It is a flag that tells `Object.clone()` that copying is permitted. See [section 9](#9-equals-hashcode-and-clone).

---

## 6. Abstract classes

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

---

## 7. Interface vs abstract class

| | Interface | Abstract class |
| :--- | :--- | :--- |
| Says | *"You must satisfy this contract."* | *"You inherit this process; customise the varying parts."* |
| Instance state | No (constants only) | Yes |
| Constructors | No | Yes |
| How many per class | Many (`implements A, B, C`) | One (`extends`) |
| Relationship | CAN-DO, across unrelated types | IS-A, within one family |
| Typical use | Capability, plug-in point, dependency type | Shared skeleton, shared state |

[Vehicle.java](java/Vehicle.java) uses both at once:

```java
public class Vehicle extends Crashable implements Drivable, Cloneable { ... }
```

`Crashable` supplies shared crash behaviour; `Drivable` states the driving contract; `Cloneable` marks it copyable.

**Rule of thumb.** Start with an interface. Reach for an abstract class only when several implementations genuinely share state or a fixed algorithm skeleton.

> **Tradeoff (the ledger entry):** An abstract base class gives free code reuse but spends your single `extends` slot; an interface keeps that slot free but each implementer writes its own code (or uses `default` methods). Accepted: interface by default, abstract class for a shared skeleton.

---

## 8. Class relationships

Inheritance is only one of the relationships between classes. Choosing the right one is most of LLD modelling. Strongest to weakest:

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

**How to choose.** Ask in order:

1. *"Is X truly a kind of Y, and substitutable for it everywhere?"* If not, it is **not** inheritance.
2. *"Does X's life end when Y's does?"* Yes means composition; no means aggregation (see [the lifetime test](#the-lifetime-test) below).
3. *"Does X only need Y for one call?"* Dependency, not a field.

**Composition over inheritance.** If you only want to reuse code, hold the other object and delegate to it. Full treatment, with a runnable before and after: [section 3](#3-composition).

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
  * the *reuse* sense (hold and delegate instead of inherit) is [section 3](#3-composition)

---

## 9. `equals`, `hashCode` and `clone`

All three come from `Object`.

### `equals` and `hashCode`

* Default `equals` is **reference equality**: true only for the same object.
* Contract: **if `a.equals(b)` then `a.hashCode() == b.hashCode()`.**
* The reverse is not required: unequal objects may share a hash code (a *collision*).
* A hash code is only guaranteed stable within **one run** of the program. Never persist it.
* **Override both together or neither.** Overriding `equals` alone breaks `HashMap`/`HashSet`, which look objects up by hash first.

### Aliasing vs cloning

From [Test14.java](java/Test14.java):

```java
Animals alias = animal;                  // same object, two names
animal.changeName("Brute");
alias.getName();                         // "Brute": there is only one object
```

```java
Animals copy = (Animals) animal.clone(); // a new object
```

* `clone()` returns `Object`, so you cast.
* It only works if the class implements `Cloneable`; otherwise `Object.clone()` throws `CloneNotSupportedException`, a *checked* exception. That is why [Animals.java](java/Animals.java) wraps `super.clone()` in a `try/catch`.
* `Cat` inherits `Animals.clone()` without implementing `Cloneable` itself. Because `Animals` does, `super.clone()` produces a copy of the **runtime** class, so a cloned `Cat` is still a `Cat`.
* The clone is a **distinct object** (different default `hashCode`, and `equals` is false unless you override it).
* `Object.clone()` is a **shallow** copy: fields that reference other objects are shared between original and copy.

> **Tradeoff (the ledger entry):** `Cloneable` is widely considered a flawed design: it is a marker with no method, relies on a protected `Object.clone()`, and is shallow by default. Prefer a copy constructor or a static factory unless you must support `clone()`.

---

## Worked example: the parking lot spine

Everything above, in one small design. The full diagram is in the [parent README](../README.md#phase-2-uml-modeling--visual-architecture).

```java
// Abstract class: shared state + shared behaviour
abstract class Vehicle {
    private final String licenseNumber;
    protected Vehicle(String licenseNumber) { this.licenseNumber = licenseNumber; }
    public String licenseNumber() { return licenseNumber; }
    public abstract VehicleType type();               // each subtype supplies this
}
class Car  extends Vehicle { Car(String n)  { super(n); } public VehicleType type() { return VehicleType.CAR; } }
class Bike extends Vehicle { Bike(String n) { super(n); } public VehicleType type() { return VehicleType.BIKE; } }

// Interface: a capability, so allocation rules can be swapped
interface ParkingStrategy {
    Optional<ParkingSpot> findSpot(List<ParkingFloor> floors, VehicleType type);
}

// Encapsulation: only the spot can change its own occupancy
class ParkingSpot {
    private Vehicle parked;                            // aggregation: the vehicle outlives the spot
    boolean assign(Vehicle v) {
        if (parked != null) return false;
        parked = v;
        return true;
    }
    void vacate() { parked = null; }
    boolean isFree() { return parked == null; }
}

// Composition: floors cannot exist without their lot
class ParkingLot {
    private final List<ParkingFloor> floors = new ArrayList<>();
    private final ParkingStrategy strategy;            // injected dependency (→ SOLID, DIP)
    ParkingLot(ParkingStrategy strategy) { this.strategy = strategy; }
}
```

| Design decision | Pillar / relationship used |
| :--- | :--- |
| `parked` is private; only `assign`/`vacate` change it | Encapsulation |
| `Vehicle` is abstract with a shared `licenseNumber` | Abstract class + inheritance |
| `ParkingStrategy` is an interface | Interface, polymorphism |
| `ParkingLot` owns `ParkingFloor`s | Composition |
| `ParkingSpot` holds a `Vehicle` it does not own | Aggregation |

> **`ParkingStrategy` as an interface, not an abstract class:** the strategies share no state, only a contract. That also keeps the `extends` slot free (see section 7).

---

## Design exercise

> *Paper-based. Think, then write.*

**Task.** A food-delivery app needs `Restaurant`, `MenuItem`, `Order`, `DeliveryPartner`, `Payment`. Payments can be card, UPI or wallet, and new methods will keep arriving.

1. For each pair below, name the relationship and justify it with the lifetime question: `Restaurant`–`MenuItem`, `Order`–`MenuItem`, `Order`–`DeliveryPartner`, `Order`–`Payment`.
2. Decide: should `Payment` be an interface or an abstract class? Write down what state, if any, the three methods share, and what that implies.
3. Pick one field that must never be negative or empty, make it `private`, and write the single method that guards it.
4. Write a one-paragraph ADR: where would you be tempted to use inheritance, and why do you choose composition instead?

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

**Verification note:** Status **🟡 written**. This is a module-only rewrite: the Step 7 literature survey (fetch every source, per-entry accessed dates) and the Step 8 memory-less verifier rounds were **not run**. Technical claims were checked by hand against the Java source files in `java/`, and against the author's knowledge of the language, not against fetched docs. Corrected from the previous notes: the `Dog` snippet (missing type, wrong inheritance claim), "a private method cannot be called inside its own class" (false), "interfaces allow only abstract methods" (outdated since Java 8), "public interface makes methods public" (they are implicitly public regardless), and the `final` description.

**Next module:** [Phase 1 — SOLID Principles & Clean Code](../SOLID/README.md) — the rules for using these tools without making a mess.
