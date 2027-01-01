# Phase 1 · SOLID Principles & Clean Code

> **Module question:** How do you write classes that survive the next requirement without being edited and re-tested everywhere?
> **Cross-cutting threads:** Failure modes · Tradeoff ledger
> **Domain spine:** The parking lot, continued from where [Phase 0 · OOP](../00-oop-foundations/README.md) left it.
> **Language:** Python in these notes. The five runnable demos also exist in [java/](java/), [c/](c/), [cpp/](cpp/), [python/](python/) and [golang/](golang/).

This is the extended module behind **Phase 1** of the [LLD coursework](../../README.md#phase-1-solid-principles--clean-code). The mechanisms (polymorphism, interfaces, composition) are explained in [Phase 0](../00-oop-foundations/README.md) and linked here, not repeated.

---

## Table of contents

- [0. Where Phase 0 left us](#0-where-phase-0-left-us)
- [1. Single Responsibility](#1-s--single-responsibility-principle-srp)
- [2. Open/Closed](#2-o--openclosed-principle-ocp)
- [3. Liskov Substitution](#3-l--liskov-substitution-principle-lsp)
- [4. Interface Segregation](#4-i--interface-segregation-principle-isp)
- [5. Dependency Inversion](#5-d--dependency-inversion-principle-dip)
- [Conclusion: what the problems built](#conclusion-what-the-problems-built)
- [Worked example: the parking lot spine](#worked-example-the-parking-lot-spine)
- [Design exercise](#design-exercise)
- [Runnable demos](#runnable-demos)
- [Sources](#sources)

---

## 0. Where Phase 0 left us

- The lot parks and releases vehicles
  - `Vehicle` is an abstract class; `Car`, `Bike`, `Truck` inherit it
  - `ParkingSpot` guards its own `_vehicle`
  - `ParkingStrategy` picks the spot
  - `Ticket` can print itself

```python
class Ticket:
    def __init__(self, vehicle, spot):
        self.vehicle = vehicle
        self.spot = spot

    def print_on(self, printer):
        printer.write(f"{self.vehicle.plate} at {self.spot.spot_id}")
```

- It works. Then the requirements start arriving, and each one means **changing code that already works**.
- The first: *"Charge by the hour, and show the amount on the ticket."*

> *"The ticket knows the spot and the vehicle. Should it work out the money too?"*

---

## 1. S · Single Responsibility Principle (SRP)

- **the instinct:** the ticket has the data, so give it the maths as well

```python
class Ticket:
    RATE = 20

    def __init__(self, plate, minutes):
        self.plate = plate
        self.minutes = minutes

    def hours(self):
        return -(-self.minutes // 60)            # round up: 61 minutes is 2 hours

    def fee(self):
        return self.hours() * self.RATE

    def receipt(self):
        return f"{self.plate}: {self.hours()} h, Rs {self.fee()}"
```

- <a id="problem-two-bosses"></a>**why that breaks:**
  - the receipt designer wants the real duration printed, not the rounded-up one
  - they edit `hours()` to return `self.minutes / 60`
  - the receipt looks right, and **every bill just changed**: 61 minutes now costs Rs 20.33, not Rs 40
  - accounts and the designer are editing the same class, and neither knows what else leans on it
- **the solution: one class per source of change**

```python
class Ticket:                                    # the facts
    def __init__(self, plate, minutes):
        self.plate = plate
        self.minutes = minutes

class FeeCalculator:                             # accounts changes this
    def fee(self, minutes):
        return -(-minutes // 60) * 20

class ReceiptPrinter:                            # the designer changes this
    def render(self, ticket, fee):
        return f"{ticket.plate}: {ticket.minutes / 60:.2f} h, Rs {fee}"
```

**Definition.** A class should have **one reason to change**, meaning one stakeholder whose requests change it.

### Rules people get wrong

- **"Does one thing" is not the test; "one reason to change" is**
  - a class with ten methods is fine if one stakeholder drives every change
  - ask "who would request this change?" for each method; two answers means two classes
- **Splitting early is also a failure**
  - with one stakeholder there is nothing to separate yet
  - split when a second reason actually appears
- **In this repo:** `Ticket` in [parking_lot/models/ticket.py](parking_lot/models/ticket.py) still bills (`bill_ticket`) **and** prints (`print_ticket`)

> **Tradeoff (the ledger entry):** SRP costs more classes and one more hop to follow a flow; accepted because each class changes for one reason and can be tested alone.

Accounts now owns `FeeCalculator`. Next week they ask for a weekend rate, and a flat rate for bikes.

> *"What happens to the calculator when cars, bikes and weekends each need a different rate?"*

---

## 2. O · Open/Closed Principle (OCP)

- **the instinct:** one more branch

```python
class FeeCalculator:
    def fee(self, kind, hours):
        if kind == "weekend":
            return hours * 30
        elif kind == "bike":
            return 10
        else:
            return hours * 20
```

- <a id="problem-if-ladder"></a>**why that breaks:**
  - tomorrow brings a new vehicle (an EV) or a new scheme (a monthly pass)
  - each one means another branch in the one method every payment passes through
  - so all the fees that already worked must be tested again
  - `fee("Weekend", 2)` returns 40, the weekday price: a typo loses money with **no error**
- **the solution: one call, and a new class per rate**

```python
from abc import ABC, abstractmethod

class PricingRule(ABC):
    @abstractmethod
    def fee(self, hours): ...

class Weekday(PricingRule):
    def fee(self, hours): return hours * 20

class Weekend(PricingRule):
    def fee(self, hours): return hours * 30

class ExitGate:
    def __init__(self, rule):
        self.rule = rule

    def amount_due(self, hours):
        return self.rule.fee(hours)              # never edited for a new rate

weekday_gate = ExitGate(Weekday())               # the rule is chosen here
weekend_gate = ExitGate(Weekend())

print(weekday_gate.amount_due(2))                # 40: Weekday.fee ran
print(weekend_gate.amount_due(2))                # 60: same gate code, Weekend.fee ran
```

**Definition.** Software should be **open for extension, closed for modification**: it can be given new behaviour **without editing the code that already works**.

- **An `elif` is not extension**
  - it only adds lines, but adds them **inside** a working method
  - that method changes, so that is modification
- **Extension happens outside:** a new class, written next to the old ones

| A monthly pass arrives | `if/elif` calculator | `PricingRule` classes |
| :--- | :--- | :--- |
| What you write | a branch inside `fee()` | a class, `MonthlyPass` |
| Existing code edited | `FeeCalculator.fee` | none in `ExitGate`, `Weekday` or `Weekend` |
| What must be re-tested | every rate in that method | `MonthlyPass` |

- **Closed:** `ExitGate` and the rules already written
- **Open:** `PricingRule`, the place where new classes plug in
- The mechanism is [polymorphism](../00-oop-foundations/README.md#4-polymorphism) behind an [interface](../00-oop-foundations/README.md#3-interfaces)
- The usual packaging is the Strategy pattern (Phase 3)

### Rules people get wrong

- **"Closed" is about the logic, not every file**
  - something must still pick the rule: a registry, a factory, or start-up code
  - that place gains one line per new rate; keep it to **one** place
  - in this repo, `VehicleFactory`'s `if/elif` chain is that tolerated place
- **Do not open what has one case**
  - the first rate needs no interface; create it when the **second** arrives
- A branch over a fixed set that never grows (days of the week) is not a violation
- A class per rule also turns the silent typo into a loud error

> **Tradeoff (the ledger entry):** OCP costs an interface and indirection, and guesses where change will come; accepted at points that have already changed once, because the next change then adds a class and edits nothing tested.

Anyone can now write a rule and plug it in. The exit gate never looks inside it.

> *"The gate trusts whatever it is handed. What can a plugged-in class break?"*

---

## 3. L · Liskov Substitution Principle (LSP)

- **the instinct:** it subclasses the right parent and has the right methods, so it fits
- Two ways that goes wrong in the lot
  - a subclass **refuses** to do what the parent promised
  - a subclass **quietly changes more** than the parent did

### Way 1: the subclass refuses

- Towed cars pay at the office, so someone plugs that into the exit gate as one more [pricing rule](#2-o--openclosed-principle-ocp)

```python
class TowingHold(PricingRule):                   # towed cars settle at the office
    def fee(self, hours):
        raise RuntimeError("pay at the office")  # compiles, overrides, breaks the promise

ExitGate(TowingHold()).amount_due(2)             # the gate crashes, the barrier stays down
```

- <a id="problem-refusing-subclass"></a>**why that breaks:**
  - `ExitGate` did nothing wrong: it asked a pricing rule for a fee
  - the promise of `PricingRule.fee` is "you get an amount back", and this one never gives it
- **the tempting patch:** `if isinstance(self.rule, TowingHold)` inside the gate
  - the gate is edited again, which undoes [section 2](#2-o--openclosed-principle-ocp)
- **the fix:** something that cannot name a fee is not a `PricingRule`

```python
class TowingOffice:                              # not a PricingRule: the gate never receives it
    def settle(self, plate):
        return f"{plate}: collect at the office"
```

<details>
<summary><b>The classic version: Bird and Penguin</b></summary>

```python
class Bird:
    def fly(self): return "flies"

class Penguin(Bird):
    def fly(self): raise RuntimeError("penguins cannot fly")

def migrate(flock):                              # written against Bird
    return [bird.fly() for bird in flock]        # crashes on the first penguin
```

- Same shape as `TowingHold`

| Bird | Parking lot |
| :--- | :--- |
| `Bird.fly()` promises flight | `PricingRule.fee()` promises an amount |
| `Penguin` cannot fly | `TowingHold` cannot give one |
| `Penguin` leaves the flying branch | `TowingHold` leaves the pricing family |

- **No rewrite of `Penguin.fly()` can fix it:** it can only raise, do nothing, or lie
- So the fault is in the **contract**, which promises more than every subclass can deliver
- The fix: `Bird` keeps what all birds do (`eat`); `fly` moves into `FlyingBird`

</details>

<details>
<summary><b>The same failure with parking spots:</b> a spot that refuses vehicles</summary>

- Floor staff want a space behind a pillar listed as a spot, but closed to vehicles

```python
class ParkingSpot:
    def __init__(self, spot_id):
        self.spot_id = spot_id
        self._vehicle = None

    def is_free(self):
        return self._vehicle is None

    def assign(self, vehicle):                   # promise: a free spot accepts it
        self._vehicle = vehicle

class ClosedSpot(ParkingSpot):
    def assign(self, vehicle):
        raise RuntimeError("closed")             # compiles, overrides, breaks the promise

def park(spots, vehicle):                        # written against ParkingSpot
    for spot in spots:
        if spot.is_free():
            spot.assign(vehicle)
            return spot.spot_id

park([ClosedSpot("P1"), ParkingSpot("A1")], "KA-01")   # RuntimeError, with A1 free
```

- **why that breaks:**
  - `park` did nothing wrong: it asked a free spot to take a car
  - one odd spot in the list crashes the entry gate
- **the tempting patch:** `if isinstance(spot, ClosedSpot): continue`
  - every caller now has to know every odd subclass
- **the fix:** promise only what every subclass can keep

```python
class Space:                                     # shown on the map
    def __init__(self, space_id):
        self.space_id = space_id

class ParkingSpot(Space):                        # a space that takes vehicles
    def __init__(self, space_id):
        super().__init__(space_id)
        self._vehicle = None

    def assign(self, vehicle):
        self._vehicle = vehicle

class ClosedSpace(Space):                        # has no assign() to break
    pass
```

</details>

### Way 2: the subclass changes more

- The admin screen sets two things about a tariff, one at a time

```python
class Tariff:
    def __init__(self):
        self.hourly = 20
        self.daily_cap = 200

    def set_hourly(self, amount): self.hourly = amount
    def set_daily_cap(self, amount): self.daily_cap = amount

    def fee(self, hours):
        return min(hours * self.hourly, self.daily_cap)

class FlatTariff(Tariff):                        # "one price": keep both numbers equal
    def set_hourly(self, amount): self.hourly = self.daily_cap = amount
    def set_daily_cap(self, amount): self.hourly = self.daily_cap = amount

def configure(tariff):                           # the admin screen
    tariff.set_hourly(50)
    tariff.set_daily_cap(300)
    return tariff.fee(2)

print(configure(Tariff()))                       # 100
print(configure(FlatTariff()))                   # 300
```

- <a id="problem-quiet-extra-write"></a>**why that breaks:**
  - the screen relies on setting the cap **leaving the hourly rate alone**
  - `FlatTariff` overwrites it: a 2-hour stay costs 300 instead of 100
  - nothing raises, and no caller uses `isinstance`
- **what really happened:** the subclass added a rule of its own, and keeping it breaks an invariant the parent's callers implicitly assumed
  - `Tariff`'s invariant: the hourly rate and the daily cap are **independent**, so setting one leaves the other alone
- **the fix:** share only what both can honour, and drop the setters

```python
from dataclasses import dataclass

@dataclass(frozen=True)
class HourlyTariff:
    hourly: int
    daily_cap: int
    def fee(self, hours): return min(hours * self.hourly, self.daily_cap)

@dataclass(frozen=True)
class FlatTariff:
    price: int
    def fee(self, hours): return self.price
```

<details>
<summary><b>The classic version: Rectangle and Square</b></summary>

```python
class Rectangle:
    def __init__(self):
        self.width = self.height = 0
    def set_width(self, w): self.width = w
    def set_height(self, h): self.height = h
    def area(self): return self.width * self.height

class Square(Rectangle):
    def set_width(self, w): self.width = self.height = w
    def set_height(self, h): self.width = self.height = h

def stretch(r):                                  # the client
    r.set_width(5)
    r.set_height(4)
    return r.area()                              # expects 20; a Square gives 16
```

- Same shape as `FlatTariff`

| Rectangle and Square | Parking lot |
| :--- | :--- |
| `set_width`, `set_height` | `set_hourly`, `set_daily_cap` |
| `Square` keeps width == height | `FlatTariff` keeps hourly == cap |
| area 16, not 20 | fee 300, not 100 |

- `Square` adds a stronger rule, `width == height`
  - inside `set_width` it cannot both keep that rule and leave `height` unchanged
- **No override can fix it** while both setters are in the parent's contract
- The fix: two immutable types that share only `area()`
- **"IS-A" in English is not "IS-A" in behaviour:** a square is a rectangle in maths, but not as a changeable object

</details>

**Definition.** Code written against a type must keep working when given **any subtype**.

- So a child must keep **every promise its parent made**, not just have the same method names
  - **explicit** promises: written down, such as "`fee` returns an amount"
  - **implicit** ones: never written, but callers rely on them, such as "setting the cap leaves the hourly rate alone"
- The parent's **contract** is all of these together

### Checking LSP: four steps

1. **Write the parent's contract down.** For each method:
   - what it **requires** (preconditions)
   - what it **guarantees** (postconditions)
   - what it **leaves unchanged**
   - which **exceptions** it raises
   - and the type's **invariants** (what is always true)
2. **Check the subclass, method by method**
   - **Inputs:** accepts everything the parent accepts? (preconditions not stronger)
   - **Outputs:** delivers everything the parent promises? (postconditions not weaker)
   - **Invariants:** keeps the parent's?
   - **Failures:** raises anything new?
3. **Run the parent's tests on every subclass**
   - one test suite written against the parent, run unchanged on each child
   - a failing clause is a violation, found mechanically ([ContractTest.java](java/03_lsp/ContractTest.java); same idea as the repository contract tests in [Clean Architecture](../05-schema-api-architecture/03-clean-architecture/README.md))
4. **Watch for smells.** A quick screen, **not** the test:
   - an override that raises, does nothing, or undoes parent behaviour
   - an override that writes **more** state than the parent
   - a new input restriction, or a "not supported for X" comment
   - callers using `isinstance` to special-case a subclass

The two lot cases through the steps:

| Step | `TowingHold` | `FlatTariff` |
| :--- | :--- | :--- |
| 1. Contract broken | "`fee` returns an amount" | "`set_daily_cap` leaves `hourly` unchanged" |
| 2. Which check fails | outputs, and a new exception | outputs and invariants |
| 3. Parent's test | `fee(2)` returns a number → fails | `hourly` still 50 after setting the cap → fails |
| 4. Smell | raises in an override | writes more state |

- **Steps 2 and 3 decide.** Step 4 can miss things: `FlatTariff` raises nothing and needs no `isinstance`

> **Tradeoff (the ledger entry):** LSP costs more, narrower types instead of one broad hierarchy; accepted because callers can rely on the parent type without checking what they were handed.

### Where the lot stands now

The three principles so far, in one place:

```python
from abc import ABC, abstractmethod

# S: facts and wording live apart, each with one owner
class Ticket:
    def __init__(self, plate, hours):
        self.plate = plate
        self.hours = hours

class ReceiptPrinter:
    def render(self, ticket, amount):
        return f"{ticket.plate}: {ticket.hours} h, Rs {amount}"

# O: a new rate is a new class
class PricingRule(ABC):
    @abstractmethod
    def fee(self, hours): ...                    # L: every rule returns an amount

class Weekday(PricingRule):
    def fee(self, hours): return hours * 20

class ExitGate:
    def __init__(self, rule, printer):
        self.rule = rule
        self.printer = printer

    def release(self, ticket):
        return self.printer.render(ticket, self.rule.fee(ticket.hours))

# L: every spot keeps the parent's promise
class Spot(ABC):
    @abstractmethod
    def assign(self, vehicle): ...               # a free spot accepts any vehicle

class RegularSpot(Spot):
    def assign(self, vehicle): self.vehicle = vehicle

print(ExitGate(Weekday(), ReceiptPrinter()).release(Ticket("KA-01", 2)))   # KA-01: 2 h, Rs 40
```

- `Spot` promises one thing, `assign`, and `RegularSpot` keeps it
- The gates depend on that promise

Now the ParkingLot owner installs chargers: **EV spots park a car and also charge it**, and report the units used.

> *"`Spot` is the parent of every spot. Where do `charge()` and the meter reading go?"*

---

## 4. I · Interface Segregation Principle (ISP)

- **the instinct:** every spot is a spot, so put it on the parent

```python
class Spot(ABC):
    @abstractmethod
    def assign(self, vehicle): ...
    @abstractmethod
    def charge(self): ...
    @abstractmethod
    def reading_kwh(self): ...

class RegularSpot(Spot):
    def assign(self, vehicle): self.vehicle = vehicle
    def charge(self): raise NotImplementedError
    def reading_kwh(self): raise NotImplementedError
```

- <a id="problem-fat-interface"></a>**why that breaks:**
  - ordinary spots must fake two methods, and faking by raising is [the refusing subclass](#problem-refusing-subclass) again
  - the entry gate only parks, yet a change to `charge()` reaches every spot it uses
- **the solution: one small interface per job**

```python
class Parkable(ABC):
    @abstractmethod
    def assign(self, vehicle): ...

class Chargeable(ABC):
    @abstractmethod
    def charge(self): ...

class RegularSpot(Parkable):
    def assign(self, vehicle): self.vehicle = vehicle

class EvSpot(Parkable, Chargeable):
    def assign(self, vehicle):
        self.vehicle = vehicle
        self.charge()                            # parking here starts charging
    def charge(self): print("charging")

def admit(spot: Parkable, vehicle):              # knows nothing about charging
    spot.assign(vehicle)

admit(RegularSpot(), "KA-01")                    # parks
admit(EvSpot(), "KA-02")                         # parks, and prints: charging
```

**Definition.** **No client should depend on methods it does not use.** Prefer several small role interfaces over one fat one.

### Rules people get wrong

- **ISP is stated from the client's side**
  - the entry gate should not be affected when charging changes
  - "forced to implement unused methods" is the symptom on the implementer's side, not the definition
- Name by capability (`Chargeable`), not `ISpot`
- **Do not shred everything into one-method interfaces**
  - keep together the methods the same callers use together
- A default method in the parent hides the stub, but callers still depend on the fat interface
- **In this repo:** `SlotAllocationStrategy` has one method ([parking_strategy.py](parking_lot/services/parking_strategy.py))

<details>
<summary><b>Python and Go:</b> where small interfaces are the default style</summary>

- **Python:** `typing.Protocol` matches by shape, with no inheritance
  - see `Clock` in [the Python rate limiter](../00-oop-foundations/python/examples/03_rate_limiter/solution.py)
- **Go:** interfaces are satisfied implicitly and declared by the **consumer**
  - see the header comment in [the Go rate limiter](../00-oop-foundations/golang/examples/03_rate_limiter/solution.go)

</details>

> **Tradeoff (the ledger entry):** ISP costs more interface names and sometimes several parents; accepted because a change to one capability stops rippling into callers that never used it.

The driver now wants an SMS receipt at the exit.

> *"Who creates the thing that sends the SMS?"*

---

## 5. D · Dependency Inversion Principle (DIP)

- **the instinct:** the gate sends it, so the gate creates the sender

```python
class SmsGateway:                                # vendor library: not ours to edit
    def send_sms(self, number, body):
        print(f"SMS to {number}: {body}")        # the real one costs money

class ExitGate:
    def __init__(self):
        self.sms = SmsGateway()

    def release(self, number, fee):
        self.sms.send_sms(number, f"Paid Rs {fee}")
```

- <a id="problem-built-inside"></a>**why that breaks:**
  - testing the exit sends a real message
  - switching to email means editing `ExitGate`, whose job did not change
  - the gate's rules depend on one vendor's method names

### First fix: whoever creates the gate passes the sender in

```python
class ExitGate:
    def __init__(self, sms):                     # dependency injection
        self.sms = sms

    def release(self, number, fee):
        self.sms.send_sms(number, f"Paid Rs {fee}")

gate = ExitGate(SmsGateway())                    # start-up chooses
gate.release("98450", 40)
```

- **solved:** a test can pass in a fake, so nothing real is sent
- **still broken:**
  - the gate calls `send_sms`: if the vendor renames it, the gate is edited
  - the exit gate, the EV charger panel and the overstay alert would each call the vendor, so a rename edits all three

### Second fix: also put the vendor behind a helper

```python
class SmsHelper:                                 # ours: the only code that calls the vendor
    def send_receipt_sms(self, number, body):
        SmsGateway().send_sms(number, body)

class ExitGate:
    def __init__(self, helper):                  # still passed in
        self.helper = helper

    def release(self, number, fee):
        self.helper.send_receipt_sms(number, f"Paid Rs {fee}")

gate = ExitGate(SmsHelper())
gate.release("98450", 40)
```

- **solved:** a vendor rename now edits one place, `SmsHelper`, however many callers there are
- **still broken:**
  - the gate still speaks in SMS terms: `send_receipt_sms` and a phone `number`
  - switching to email means editing the gate, or an email class pretending to be an SMS helper

### The solution: the gate says what it needs, in its own words

```python
from typing import Protocol

class Notifier(Protocol):                        # ours, shaped by what the gate needs
    def notify(self, driver, message): ...

class SmsNotifier:
    def notify(self, driver, message):
        SmsGateway().send_sms(driver, message)

class EmailNotifier:
    def notify(self, driver, message):
        print(f"Email to {driver}: {message}")

class FakeNotifier:
    def __init__(self): self.sent = []
    def notify(self, driver, message): self.sent.append((driver, message))

class ExitGate:
    def __init__(self, notifier: Notifier):
        self.notifier = notifier

    def release(self, driver, fee):
        self.notifier.notify(driver, f"Paid Rs {fee}")

ExitGate(SmsNotifier()).release("98450", 40)     # SMS to 98450: Paid Rs 40
ExitGate(EmailNotifier()).release("a@b.in", 40)  # Email to a@b.in: Paid Rs 40

fake = FakeNotifier()
ExitGate(fake).release("98450", 40)
assert fake.sent == [("98450", "Paid Rs 40")]    # tested, and nothing was sent
```

- **solved, the problem the helper left:** the gate no longer knows SMS exists
  - email is a new class and a different start-up line; `ExitGate` is untouched
- **what never goes away:** something still calls the vendor, and `SmsNotifier` is that one place

| Problem | Built inside | Passed in | Plus a helper | `Notifier` |
| :--- | :-: | :-: | :-: | :-: |
| A test sends a real SMS | ❌ | ✅ | ✅ | ✅ |
| A vendor rename edits every caller | ❌ | ❌ | ✅ | ✅ |
| Switching to email edits the gate | ❌ | ❌ | ❌ | ✅ |

**Definition.** High-level policy should not depend on low-level detail. **Both depend on an abstraction, shaped by what the high-level side needs.**

- The direction has turned round: the sender now depends on the gate's interface, not the gate on the sender

### Three terms that get mixed up

| Term | What it is |
| :--- | :--- |
| **DIP** | A **principle** about the *direction* of dependencies |
| **Dependency injection** | A **technique**: pass dependencies in from outside |
| **IoC container** | A **framework** that does the passing for you |

**What a container does,** using `ExitGate`, `Notifier` and `SmsNotifier` from above:

```python
import inspect

class Container:
    def __init__(self):
        self.choices = {}

    def register(self, wanted, concrete):
        self.choices[wanted] = concrete

    def build(self, cls):
        cls = self.choices.get(cls, cls)
        params = inspect.signature(cls).parameters.values()      # what does its constructor ask for?
        return cls(*[self.build(p.annotation) for p in params])  # build those first

box = Container()
box.register(Notifier, SmsNotifier)              # the only line that chooses
gate = box.build(ExitGate)                       # no SmsNotifier() written anywhere
gate.release("98450", 40)                        # SMS to 98450: Paid Rs 40
```

| | Who writes `ExitGate(SmsNotifier())` |
| :--- | :--- |
| **By hand** | you, at start-up |
| **With a container** | nobody: it reads `notifier: Notifier` and builds it |

- With one gate and one sender, don't bother; it pays off when objects need objects that need more objects
- **"Inversion of control":** the framework calls your constructors, not you
- **It is not DIP:** the gate depends on `Notifier` whoever does the wiring
- Real ones: Spring (Java); `dependency-injector` or `punq` (Python)

### Rules people get wrong

- **Injecting a concrete class is injection but not DIP**
  - `ExitGate(SmsGateway())` still makes the gate call `send_sms`
- **The interface belongs to the consumer's module**
  - if it sits next to the vendor code, the dependency still points down
- **Invert only at volatile boundaries:** database, clock, network, payment gateway
  - stable values (`str`, `list`) need no interface
- **In this repo**
  - `ParkingLot(floors, strategy)` receives its strategy through the constructor
  - the `Clock` in [OOP problem 3](../00-oop-foundations/problems/03_rate_limiter.md) is the same idea
  - the layered form of this rule is the Dependency Rule in [Phase 5](../../README.md#phase-5-schema-design-api-contracts--clean-architecture)

> **Tradeoff (the ledger entry):** DIP costs an interface plus wiring code somewhere; accepted at volatile boundaries because logic becomes testable with fakes and the detail can be swapped without editing it.

---

## Conclusion: what the problems built

| | Principle | Solves | Smell |
| :-: | :--- | :--- | :--- |
| **S** | Single Responsibility | [two owners editing one class](#problem-two-bosses) | a class edited for unrelated requests |
| **O** | Open/Closed | [a ladder that grows with every rate](#problem-if-ladder) | `if/else` on a type tag |
| **L** | Liskov Substitution | [a subclass that refuses](#problem-refusing-subclass) or [quietly does more](#problem-quiet-extra-write) | an override that raises or writes extra state |
| **I** | Interface Segregation | [methods a class has to fake](#problem-fat-interface) | stubs that raise |
| **D** | Dependency Inversion | [a detail built inside the rules](#problem-built-inside) | `Concrete()` inside business logic |

- **None of these is a rule to apply everywhere**
  - each trades more types and indirection for easier change
  - the ledger entries say when that is worth it
- **The one failure mode behind all five:** treating a new requirement as an edit to working code, not as an addition next to it

---

## Worked example: the parking lot spine

All five in one small design. The comments in capitals name them.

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

class EvSpot(RegularSpot, Chargeable):
    def assign(self, vehicle):
        super().assign(vehicle)
        self.charge()                            # parking here starts charging

    def charge(self): print("charging")

class EntryGate:
    def admit(self, spot: Parkable, vehicle):    # knows parking, nothing about charging
        spot.assign(vehicle)

# DEPENDENCY INVERSION: the gate owns this interface; senders implement it
class Notifier(Protocol):
    def notify(self, driver, message): ...

class ConsoleNotifier:
    def notify(self, driver, message): print(f"{driver}: {message}")

# SINGLE RESPONSIBILITY: facts, pricing, wording and flow each have their own class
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
entry = EntryGate()
power = Charging(kw=5, per_kwh=10)               # Rs 50 an hour
gate = ExitGate(Hourly(20), power, ReceiptFormatter(), ConsoleNotifier())
weekend = ExitGate(Flat(100), power, ReceiptFormatter(), ConsoleNotifier())

entry.admit(RegularSpot(), "KA-01")              # parks
gate.release(Ticket("KA-01", 3))                 # KA-01: 3 h, Rs 60

entry.admit(EvSpot(), "KA-02")                   # parks, and prints: charging
weekend.release(Ticket("KA-02", 3, charging=True))     # KA-02: 3 h + charging, Rs 250
```

### The repo's [parking_lot/](parking_lot/)

Run it with `python3 main.py` from that folder.

| Principle | Where it shows up | Where it falls short |
| :--- | :--- | :--- |
| **S** | `ParkingSlot`, `ParkingFloor`, `ParkingLot`, a strategy and a factory each have one job | `Ticket` bills **and** prints |
| **O** | [new_strategy_demo.py](parking_lot/new_strategy_demo.py) adds `FarthestSlotStrategy` with no edits to `ParkingLot`, `ParkingFloor` or `NearestSlotStrategy` | `VehicleFactory.create_vehicle` is an `if/elif` per vehicle type (a tolerated, single place) |
| **L** | Not exercised: `Bike`, `Car`, `Truck` differ only by a type tag | n/a |
| **I** | The strategy interface has one method | n/a |
| **D** | `ParkingLot(floors, strategy)` is wired from `main.py` | n/a |

---

## Design exercise

> *Paper-based. Think, then write.*

**Task.** The parking lot gets three new requirements:

- **(a)** EV spots with a per-kWh surcharge
- **(b)** an exit receipt by SMS, email, or nothing, chosen by the driver
- **(c)** pricing that is hourly on weekdays and flat on weekends

1. For each requirement, name the principle it tests and **one existing class that must not be edited**.
2. For (a): is `EvSpot` usable everywhere a `ParkingSpot` is? Write the contract of `assign()` that it has to keep.
3. For (b): write the narrowest interface the exit flow needs, and say what you would **not** put in it.
4. For (c): who **owns** the pricing interface, and who creates the concrete rule? Write a one-paragraph ADR.

**Solution:** [design-exercise/](design-exercise/README.md). Write your own answer first.

**Why this exercise matters.** In an interview the first design usually works; the follow-up requirement is where the marks are. Being able to say "this goes in a new class, and `ParkingLot` is not edited" is the whole skill.

---

## Runnable demos

Five small before/after programs, one per principle, in five languages. They use their own examples (invoice, payment, bird and rectangle, printer, report).

| Principle | Java | Same demo elsewhere |
| :--- | :--- | :--- |
| SRP (invoice) | [01_srp](java/01_srp/Main.java) | `01_srp` in c/, cpp/, python/, golang/ |
| OCP (payment) | [02_ocp](java/02_ocp/Main.java); early stubs in [OCP Violation/](<OCP Violation>) | `02_ocp` |
| LSP (bird, rectangle) | [03_lsp](java/03_lsp/Main.java), [ContractTest.java](java/03_lsp/ContractTest.java) | `03_lsp` |
| ISP (printer) | [04_isp](java/04_isp/Main.java) | `04_isp` |
| DIP (report) | [05_dip](java/05_dip/Main.java) | `05_dip` |

Run from inside an example folder:

| Language | Run |
| :--- | :--- |
| Java | `javac -d out Main.java && java -cp out Main` |
| C | `clang -std=c11 -Wall -Wextra -Wpedantic -Werror -o sol main.c && ./sol` |
| C++ | `g++ -std=c++17 -Wall -Wextra -Wpedantic -Werror -o sol main.cpp && ./sol` |
| Python | `python3 -I main.py` (needs Python 3.12 or newer) |
| Go | `go run main.go` (no `go.mod` needed) |

The LSP contract suite: `javac -d out Main.java ContractTest.java && java -cp out ContractTest` from [java/03_lsp](java/03_lsp/).

---

## Sources

Recorded for orientation. **These were not fetched during this rewrite** (see Verification note).

- freeCodeCamp, [SOLID Principles Explained in Plain English](https://www.freecodecamp.org/news/solid-principles-explained-in-plain-english/) (the original notes' reference)
- Martin, *Clean Code* and *Clean Architecture* (as listed in the [Phase 1 resources](../../README.md#phase-1-solid-principles--clean-code))
- Liskov and Wing, "A Behavioral Notion of Subtyping" (ACM TOPLAS, 1994): the contract rules in section 3
- Meyer, *Object-Oriented Software Construction* (1988): origin of the open/closed idea
- Videos: see the Primary Study Resources under Phase 1 in the [parent README](../../README.md#phase-1-solid-principles--clean-code)

---

**Verification note:** Status **🟡 written**. Rewritten along the chain of needs on the parking lot, in the shape of the Phase 0 notes (instinct, why it breaks, solution, the question the next section answers). The Python snippets in these notes were run. No sources were fetched and no memory-less verifier rounds were run. The runnable demos and `parking_lot/` are unchanged by this rewrite. Carried over from the previous run of the demos: AddressSanitizer could not be run for the C and C++ ports, and type-checker claims in the Python ports are not verified.

**Next module:** [Phase 2 — Composition over Inheritance](../02-composition-over-inheritance/README.md): adding to a class without editing it.
