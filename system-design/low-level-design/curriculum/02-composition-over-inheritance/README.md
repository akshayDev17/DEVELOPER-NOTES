# Phase 2 · Composition over Inheritance

> **Module question:** A class already does most of what you need. How do you add to it without editing it or depending on its insides?
> **Cross-cutting threads:** Failure modes · Tradeoff ledger
> **Domain spine:** The parking lot, as in [OOP](../00-oop-foundations/README.md) and [SOLID](../01-solid-principles/README.md).
> **Language:** Python in the notes. The same demo is also in [java/](java/), [cpp/](cpp/) and [golang/](golang/).

This is the module behind **Phase 2** of the [LLD coursework](../../README.md#phase-2-composition-over-inheritance). It comes after SOLID because its first step needs those principles.

## Table of contents

- [1. Why not just edit `EntryGate`?](#1-why-not-just-edit-entrygate)
- [2. Subclass it](#2-subclass-it)
- [3. Composition over inheritance](#3-composition-over-inheritance)
- [Conclusion](#conclusion)
- [Worked example: the parking lot spine](#worked-example-the-parking-lot-spine)
- [Sources](#sources)

---

Vehicles enter through the `EntryGate` that Phase 1 built, and it works. Sites now also get fleets, so the gate has learned to admit several at once:

```python
class EntryGate:
    def admit(self, spot: Parkable, vehicle):    # as Phase 1 left it
        spot.assign(vehicle)

    def admit_all(self, arrivals):               # new: a fleet arrives together
        for spot, vehicle in arrivals:
            self.admit(spot, vehicle)
```

`Parkable`, `RegularSpot` and `EvSpot` are also as Phase 1 left them.

> *"The owner of one site wants to know how many vehicles have entered. Where does that counting go?"*

## 1. Why not just edit `EntryGate`?

- **the instinct:** add a counter inside the class that already admits

```python
class EntryGate:
    def __init__(self):
        self.entries = 0                         # new

    def admit(self, spot: Parkable, vehicle):
        self.entries += 1                        # new
        spot.assign(vehicle)

    def admit_all(self, arrivals):               # unchanged, and each vehicle is counted once
        for spot, vehicle in arrivals:
            self.admit(spot, vehicle)
```

- <a id="problem-edit-the-gate"></a>**why that breaks:**
  - [Open/Closed](../01-solid-principles/README.md#2-o--openclosed-principle-ocp): working, tested code is reopened for one site's request, and every site gets the change
    - the way out inside the class is an `if counting:` flag, then one more flag for the next request
  - [Single Responsibility](../01-solid-principles/README.md#1-s--single-responsibility-principle-srp): admitting and counting are asked for by different people and change for different reasons
  - and if the gate is a library's or another team's, you cannot edit it at all
- **when editing is right:** the class is yours, every gate must count, and counting is part of what a gate does
- **the solution:** leave `EntryGate` alone and add the counting **from outside**

> *"How do you add behaviour to a class without editing it?"*

---

## 2. Subclass it

- **the instinct:** make a gate that also counts: extend `EntryGate`

The gate being reused. Look at what `admit_all()` does inside:

```python
class EntryGate:
    def admit(self, spot: Parkable, vehicle):
        spot.assign(vehicle)

    def admit_all(self, arrivals):
        for spot, vehicle in arrivals:
            self.admit(spot, vehicle)            # looked up on the actual object
```

Override both ways in, and count:

```python
# INHERITANCE: override both methods to count
class InheritedCountingGate(EntryGate):
    def __init__(self):
        self._entries = 0

    @property
    def entries(self):                           # read-only: no setter
        return self._entries

    def admit(self, spot, vehicle):
        self._entries += 1
        super().admit(spot, vehicle)

    def admit_all(self, arrivals):
        self._entries += len(arrivals)
        super().admit_all(arrivals)

# usage
arriving = [(RegularSpot(), "KA-01"), (EvSpot(), "KA-02"), (RegularSpot(), "KA-03")]
gate = InheritedCountingGate()
gate.admit_all(arriving)                         # prints: charging (the EV)
print(gate.entries)                              # 6, but only 3 vehicles arrived
```

- <a id="problem-double-count"></a>**why that breaks:** 3 vehicles, 6 entries
  - `admit_all()` adds 3, then the parent's loop calls `self.admit()`
  - `self` is the actual object, so that runs the **child's** `admit()`, which adds 1 more per vehicle
  - that `admit_all()` calls `admit()` is a private detail of the parent: no caller can see it from the outside
- **"just count only in `admit()`"** gives 3 today
  - and silently stops counting fleets the day the parent stops calling `admit()`
  - if `EntryGate` is not yours to change, you cannot stop that day from coming
  - this is the **fragile base class**: the superclass's internals became part of the subclass's contract ([OOP section 5](../00-oop-foundations/README.md#why-inheritance-is-a-tradeoff-not-a-default))

Nothing in `EntryGate` was edited, and the count is still wrong.

> *"How do you reuse a class without depending on how it is written inside?"*

---

## 3. Composition over inheritance

- **the solution — do not *be* a gate, *hold* one:**
  - return to [has-a](../00-oop-foundations/README.md#2-objects-holding-objects), this time to reuse code
  - share the [interface](../00-oop-foundations/README.md#3-interfaces), so callers cannot tell the difference
  - preferring this is **composition over inheritance**

```python
from typing import Protocol

class Admitting(Protocol):                       # EntryGate already fits: no edit to it
    def admit(self, spot: Parkable, vehicle): ...
    def admit_all(self, arrivals): ...

# COMPOSITION: hold a gate and delegate
class CountingGate:
    def __init__(self, inner: Admitting):
        self._inner = inner
        self._entries = 0                        # the wrapper's own state

    @property
    def entries(self):
        return self._entries

    def admit(self, spot, vehicle):
        self._entries += 1
        self._inner.admit(spot, vehicle)

    def admit_all(self, arrivals):
        self._entries += len(arrivals)
        self._inner.admit_all(arrivals)

# usage: wrap a plain gate
gate = CountingGate(EntryGate())
gate.admit_all(arriving)                         # the same 3 vehicles
print(gate.entries)                              # 3
```

* `self._inner.admit_all(arrivals)` calls the inner gate's `admit()`, not the wrapper's, so the count is 3
* A held gate never calls back into the wrapper, so how it is written inside stops mattering
* Full code: [composition.py](python/composition.py)

**Definition.** A class reuses another by **holding an instance in a field and delegating to it** (HAS-A), instead of extending it (IS-A).

The word has two senses. This section is the second one.

| Sense | Question it answers | Where |
| :--- | :--- | :--- |
| **Ownership relationship** (UML `*--`) | Does the part die with the whole? | [OOP section 2](../00-oop-foundations/README.md#2-objects-holding-objects) |
| **Reuse technique** (this section) | How do I reuse behaviour without inheriting it? | here |

### When to hold instead of extend

The thought behind the definition: extending a class takes **everything** it has (its methods, its promises, its private habits), for as long as the object lives. Holding it takes **only what you call**.

So before writing `class B(A)`, ask:

| Ask | If the answer is yes | In the lot |
| :--- | :--- | :--- |
| Do I only want `A`'s code, without `B` being a kind of `A`? | hold: you need a helper, not a parent | a floor keeps a list of spots; it is not a list |
| Would I have to block or disable something `A` offers? | hold: expose only what you mean to | `ParkingFloor(list)` would offer `remove()` on an occupied spot |
| Does `A` call its own methods, and can that change without me? | hold: the part never calls back into you | the gate that counted 6 for 3 vehicles |
| Do two things vary independently? | hold: one class per thing, combined by wrapping | charging on a regular, covered or valet spot: one `EvSpot`, not three subclasses |
| Must the behaviour be added or swapped while the program runs? | hold: an object cannot change its class | count at this site only; swap a spot's state |

- **All answers no:** inheritance is fine
  - `B` really is an `A`, keeps all its promises, and `A` was written to be extended
- **Implementing a pure interface is not the problem**
  - `Hourly(PricingRule)` takes a promise and no code, so there are no insides to depend on

### Rules people get wrong

* Hold the part by its **interface**, not its concrete class
  * accept any `Admitting` as `inner`, not specifically an `EntryGate`
  * otherwise a valet gate cannot be counted by the same wrapper, and half the benefit is gone
* Do not leak the part
  * a property that returns `_inner` lets a caller admit a car without it being counted
  * encapsulation ([OOP section 1](../00-oop-foundations/README.md#1-abstraction-and-encapsulation)) still applies to the field you hold
* The flip side of "no call-backs": a wrapper cannot intercept the part's internal calls
  * if you need that, you actually want a hook (template method, [OOP section 6](../00-oop-foundations/README.md#6-abstract-classes)), not either of these
* Match the interface if callers must treat the wrapper as the part
  * `Admitting` is a `Protocol`, so having both methods is enough; code that expects an `Admitting` accepts a `CountingGate`
* Inheritance leaks the whole parent API
  * `class ParkingFloor(list)` lets any caller `remove()` a spot with a car in it
  * a `ParkingFloor` that holds a list exposes only `park` and `vacate`

### Where it shows up in this repo

* [Problem 5](../00-oop-foundations/problems/05_parking_spot_lifecycle.md): the spot holds a state object and swaps it at runtime
  * inheritance cannot do this, because an object cannot change its class
* [Worked example](../00-oop-foundations/README.md#worked-example-the-parking-lot-spine): `ParkingLot` holds a `ParkingStrategy`
* [Problem 4](../00-oop-foundations/problems/04_board_game_engine.md), Go: `Game` holds a `Rules` interface
  * Go has no inheritance, so composition is the **only** way to reuse
  * Go struct embedding is composition with method promotion, not inheritance (see [golang problem 2](../00-oop-foundations/golang/examples/02_disk_usage/solution.go))

> **Tradeoff (the ledger entry):** Composition costs forwarding methods (one for every method of `Admitting`) and cannot intercept the part's internal calls; accepted because the wrapper no longer depends on the part's internals, and the part can be swapped at runtime.

Inheritance is still right for a true IS-A relationship with a parent designed for extension (see the tradeoff in [OOP section 5](../00-oop-foundations/README.md#why-inheritance-is-a-tradeoff-not-a-default)).

---

## Conclusion

- **add from outside** — solves [one site's request changing every gate](#problem-edit-the-gate)
- **hold and delegate** — solves [a subclass broken by its parent's private details](#problem-double-count)
- **the order matters:** edit it → no (SOLID); subclass it → no (double count); hold it

---

## Worked example: the parking lot spine

Phase 1's final design, with this module's questions asked of every class in it.

| Class | Phase 1 | Now | Why |
| :--- | :--- | :--- | :--- |
| `EvSpot` | **extends** `RegularSpot` for its `assign` | **holds** any `Parkable` | it wanted the code, and charging varies independently of the kind of spot |
| Entry counting | not there | `CountingGate` **holds** a gate | one site only, and no edit to `EntryGate` |
| `ExitGate` | holds a rule, a formatter, a notifier | unchanged | already composition |
| `Hourly`, `Flat`, `Charging`, `RegularSpot` | implement an interface | unchanged | promises only, no inherited code |

The comments in capitals name what is at work.

```python
from abc import ABC, abstractmethod
from typing import Protocol

# OPEN/CLOSED: a new rate is a new class
class PricingRule(ABC):
    @abstractmethod
    def fee(self, hours): ...

class Hourly(PricingRule):
    def __init__(self, rate): self.rate = rate
    def fee(self, hours): return hours * self.rate

# LISKOV: keeps the promise (returns a number, never negative, never raises)
class Flat(PricingRule):
    def __init__(self, price): self.price = price
    def fee(self, hours): return self.price

# INTERFACE SEGREGATION: parking and charging are separate promises
class Parkable(ABC):
    @abstractmethod
    def assign(self, vehicle): ...

class Chargeable(ABC):
    @abstractmethod
    def charge(self): ...

class RegularSpot(Parkable):
    def __init__(self): self.vehicle = None
    def assign(self, vehicle): self.vehicle = vehicle

# >>> COMPOSITION OVER INHERITANCE, the lesson applied to Phase 1:
# >>> EvSpot used to extend RegularSpot; now it holds any spot and adds charging
class EvSpot(Parkable, Chargeable):
    def __init__(self, inner: Parkable):
        self._inner = inner

    def assign(self, vehicle):
        self._inner.assign(vehicle)
        self.charge()                            # parking here starts charging

    def charge(self): print("charging")

class Admitting(Protocol):
    def admit(self, spot: Parkable, vehicle): ...
    def admit_all(self, arrivals): ...

class EntryGate:
    def admit(self, spot: Parkable, vehicle):    # knows parking, nothing about charging
        spot.assign(vehicle)

    def admit_all(self, arrivals):               # a fleet arrives together
        for spot, vehicle in arrivals:
            self.admit(spot, vehicle)

# >>> COMPOSITION OVER INHERITANCE, this module's own problem:
# >>> a subclass of EntryGate counted 6 for 3; holding a gate counts 3, with no edit to it
class CountingGate:
    def __init__(self, inner: Admitting):
        self._inner = inner
        self._entries = 0

    @property
    def entries(self):
        return self._entries

    def admit(self, spot, vehicle):
        self._entries += 1
        self._inner.admit(spot, vehicle)

    def admit_all(self, arrivals):
        self._entries += len(arrivals)
        self._inner.admit_all(arrivals)

# DEPENDENCY INVERSION: the gate owns this interface; senders implement it
class Notifier(Protocol):
    def notify(self, driver, message): ...

class ConsoleNotifier:
    def notify(self, driver, message): print(f"{driver}: {message}")

# SINGLE RESPONSIBILITY: facts, pricing, wording, flow and counting each have their own class
class Ticket:
    def __init__(self, driver, hours, charging=False):
        self.driver = driver
        self.hours = hours
        self.charging = charging

# OPEN/CLOSED again: electricity is one more rule. Fixed charger power, so it depends only on hours
class Charging(PricingRule):
    def __init__(self, kw, per_kwh):
        self.kw = kw
        self.per_kwh = per_kwh

    def fee(self, hours):
        return hours * self.kw * self.per_kwh

class ReceiptFormatter:
    def render(self, ticket, fee):
        extra = " + charging" if ticket.charging else ""
        return f"{ticket.hours} h{extra}, Rs {fee}"

class ExitGate:
    def __init__(self, rule: PricingRule, charging: PricingRule, formatter, notifier: Notifier):
        self.rule = rule
        self.charging = charging
        self.formatter = formatter
        self.notifier = notifier

    def release(self, ticket):
        fee = self.rule.fee(ticket.hours)                # parking
        if ticket.charging:
            fee += self.charging.fee(ticket.hours)       # electricity
        self.notifier.notify(ticket.driver, self.formatter.render(ticket, fee))
        return fee

# wiring: the one place that names concrete classes
entry = CountingGate(EntryGate())                # this site counts; others use EntryGate() as is
power = Charging(kw=5, per_kwh=10)               # Rs 50 an hour
gate = ExitGate(Hourly(20), power, ReceiptFormatter(), ConsoleNotifier())
weekend = ExitGate(Flat(100), power, ReceiptFormatter(), ConsoleNotifier())

entry.admit(RegularSpot(), "KA-01")              # parks
gate.release(Ticket("KA-01", 3))                 # KA-01: 3 h, Rs 60

entry.admit(EvSpot(RegularSpot()), "KA-02")                   # parks, and prints: charging
weekend.release(Ticket("KA-02", 3, charging=True))     # KA-02: 3 h + charging, Rs 250

entry.admit_all([(RegularSpot(), "KA-03"), (RegularSpot(), "KA-04")])   # a fleet of two
print(entry.entries)                             # 4
```

---

## Sources

Recorded for orientation. **These were not fetched** (no literature survey was run for this module).

* Bloch, *Effective Java* (3rd ed.): "Favor composition over inheritance".
* Gamma, Helm, Johnson, Vlissides, *Design Patterns* (1994): "favor object composition over class inheritance".

---

**Verification note:** Status **🟡 written**. Split out of the OOP module so that it follows SOLID. The Python snippets in these notes and the Python, Java, C++ and Go demos were run. No memory-less verifier rounds were run.

**Next module:** [Phase 3 — Creational Patterns](../03-design-patterns/01-creational/README.md)
