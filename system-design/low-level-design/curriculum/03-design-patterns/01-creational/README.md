# Phase 3.1 · GoF Creational Patterns

> **Module question:** Who decides which class gets built, how it is configured, and how many exist, and how do you keep that decision out of the code that only uses the object?
> **Cross-cutting threads:** Failure modes · Tradeoff ledger
> **Domain spine:** The parking lot, continued from where [Phase 2](../../02-composition-over-inheritance/README.md#worked-example-the-parking-lot-spine) left it.
> **Language:** Python in these notes (3.10 or newer), except [Singleton](#4-singleton), which is in C++17 with a Python version under each snippet.

This is the first of three modules behind **Phase 3** of the [LLD coursework](../../../README.md#phase-3-gang-of-four-gof-design-patterns).

## Table of contents

- [0. Where Phase 2 left us](#0-where-phase-2-left-us)
- [1. Factory Method](#1-factory-method)
- [2. Abstract Factory](#2-abstract-factory)
- [3. Builder](#3-builder)
- [4. Singleton](#4-singleton)
- [5. Prototype](#5-prototype)
- [Conclusion: which one do I need?](#conclusion-which-one-do-i-need)
- [Worked example: the parking lot spine](#worked-example-the-parking-lot-spine)
- [Design exercise](#design-exercise)
- [Runnable demos](#runnable-demos)
- [Sources](#sources)

---

## 0. Where Phase 2 left us

- Phase 2's lot ends with a **wiring block**: the one place that names concrete classes

```python
entry = CountingGate(EntryGate())
power = Charging(kw=5, per_kwh=10)
gate = ExitGate(Hourly(20), power, ReceiptFormatter(), ConsoleNotifier())
weekend = ExitGate(Flat(100), power, ReceiptFormatter(), ConsoleNotifier())

entry.admit(EvSpot(RegularSpot()), "KA-02")      # prints: charging
```

- Every one of those lines answers a question by writing a class name
  - **which** class? **with what** settings? **how many** of them?
- That is fine while one hand writes all of it

> *"The lot splits its entrance into lanes: cars, bikes, trucks. Every lane runs the same entry routine, but builds its own kind of vehicle and works its own equipment. Where does each lane's difference live?"*

---

## 1. Factory Method

### What a lane must do

- **A lane is set up once**, when it is installed, with:
  - the **kind** of vehicle it takes: car, bike or truck
  - the **entry gate** it parks vehicles through (Phase 2's, counting or not)
  - its **equipment**
    - car: a barrier
    - bike: a side gate
    - truck: a weighbridge
- **Each admission takes** only:
  - a free **spot**
  - a **plate**
- **Admitting a vehicle:**
  - refuse it if there is no plate
  - work the lane's equipment
    - car: lift the barrier
    - bike: open the side gate
    - truck: weigh it, and refuse anything over 12 tonnes
  - make a vehicle of the lane's kind, carrying the plate
  - park it in the spot, through the entry gate
  - hand the vehicle back

### First, one lane class and an `if`

- **the instinct:** tell the lane its kind, and branch inside the routine
  - Phase 0's `Vehicle` classes come back, because the lot must now know what arrived

```python
from enum import Enum

class Vehicle:
    def __init__(self, plate): self.plate = plate

class Car(Vehicle): pass
class Bike(Vehicle): pass
class Truck(Vehicle): pass

class Kind(Enum):
    CAR = "car"
    BIKE = "bike"
    TRUCK = "truck"

class Weighbridge:
    def tonnes(self, plate): return 9            # stands for the hardware

class Lane:
    def __init__(self, kind, gate, weighbridge=None):
        if not isinstance(kind, Kind):           # the text "truck" is not Kind.TRUCK
            raise TypeError(f"not a lane kind: {kind!r}")
        self.kind = kind
        self.gate = gate
        self.weighbridge = weighbridge

    def admit(self, spot, plate):
        if not plate: raise ValueError("no plate")
        if self.kind is Kind.TRUCK:
            if self.weighbridge.tonnes(plate) > 12: raise ValueError("too heavy")
            vehicle = Truck(plate)
        elif self.kind is Kind.BIKE:
            print("side gate opens")
            vehicle = Bike(plate)
        else:
            print("barrier lifts")
            vehicle = Car(plate)
        self.gate.admit(spot, vehicle)
        return vehicle
```

- <a id="problem-kind-aware"></a>**why that breaks:**
  - **open/closed is broken** ([OCP](../../01-solid-principles/README.md#2-o--openclosed-principle-ocp)): every new kind of lane edits the routine that **all** lanes run
  - add `SCOOTER` to `Kind`, forget its branch, and it falls into `else`: billed as a car
  - every lane carries everyone's equipment: a car lane has a `weighbridge` parameter
  - so we need another solution

### Next, hand the building to a simple factory

- **the instinct:** get the classes out of the routine with one table

```python
KINDS = {Kind.CAR: Car, Kind.BIKE: Bike, Kind.TRUCK: Truck}

class TableLane(Lane):
    def admit(self, spot, plate):
        if not plate: raise ValueError("no plate")
        if self.kind is Kind.TRUCK:                 # still here
            if self.weighbridge.tonnes(plate) > 12: raise ValueError("too heavy")
        elif self.kind is Kind.BIKE:
            print("side gate opens")
        else:
            print("barrier lifts")
        vehicle = KINDS[self.kind](plate)        # only this line improved
        self.gate.admit(spot, vehicle)
        return vehicle
```

- <a id="simple-factory"></a>a table like `KINDS` is a **simple factory**: most code called "Factory" is this, and it is **not** a GoF pattern
  - it is enough when **only the class** differs; the lanes differ in equipment too

- <a id="problem-equipment-ifs"></a>**why that is not enough:**
  - the table answers **what to build**, and nothing else
  - the equipment `if`s stay, so a new kind is still two edits that must agree
  - moving them onto `Truck` does not help: a weighbridge belongs to the **lane**, not the vehicle
  - **open/closed is still broken:** a new kind of lane still edits `admit`, so we need another solution

### The solution: write the routine once, leave the differing steps blank

- **Look at the routine again, and sort its steps**

| Step | Across lanes |
| :--- | :--- |
| refuse a missing plate | same |
| work the equipment | **differs** |
| make the vehicle | **differs** |
| park it through the gate, hand it back | same |

- **The same steps** are written once, in `admit`, in a base class: `EntryLane`
- **The differing steps** are what the `if` on `kind` was choosing between
  - `admit` still has to call them, in order, without knowing which lane it is
  - so each becomes a method that `admit` calls and a subclass writes
- **`create_vehicle(plate)`**: what vehicle to build
  - `admit` needs a vehicle to park, but must not name `Car`, `Bike` or `Truck`
- **`let_in(plate)`**: how to get a create vehicle through inside the `admit` method.
  - a barrier, a side gate and a weighbridge share nothing but the moment they are used
  - it is its own method because it runs **before** a vehicle exists, and can refuse it
  - it uses equipment that only its own lane holds
- **Why both are abstract**
  - the base class has no sensible default: any default is the old `else`, some lane's behaviour given to a lane nobody thought about
  - a lane that skips one cannot even be created
- **So every kind of lane is a subclass** that fills both: `CarLane`, `BikeLane`, `TruckLane`
  - a scooter tomorrow is a `ScooterLane`, and `admit` is not touched

```python
class EntryLane(ABC):
    def __init__(self, gate):
        self.gate = gate

    def admit(self, spot, plate):                # shared, never overridden
        if not plate: raise ValueError("no plate")
        self.let_in(plate)
        vehicle = self.create_vehicle(plate)
        self.gate.admit(spot, vehicle)
        return vehicle

    @abstractmethod
    def let_in(self, plate): ...                 # this lane's equipment

    @abstractmethod
    def create_vehicle(self, plate): ...         # the factory method

class CarLane(EntryLane):
    def let_in(self, plate): print("barrier lifts")
    def create_vehicle(self, plate): return Car(plate)

class BikeLane(EntryLane):
    def let_in(self, plate): print("side gate opens")
    def create_vehicle(self, plate): return Bike(plate)

class TruckLane(EntryLane):
    def __init__(self, gate, weighbridge):       # only this lane has one
        super().__init__(gate)
        self.weighbridge = weighbridge

    def let_in(self, plate):
        if self.weighbridge.tonnes(plate) > 12: raise ValueError("too heavy")

    def create_vehicle(self, plate): return Truck(plate)

lane = TruckLane(EntryGate(), Weighbridge())
print(type(lane.admit(RegularSpot(), "KA-11")).__name__)    # Truck
```

**Definition.** A **creator** runs a routine of its own and leaves the product to an overridable method. It uses the product through an interface. **Subclasses decide which concrete class.**

- that method is the **factory method**: here, `create_vehicle`
- the routine may leave **other** steps blank too: here, `let_in`, the lane's own behaviour
  - these are the lines that branched on `kind` for equipment in the first `Lane`
- a shared routine with blank steps filled by subclasses is GoF's **Template Method**
  - so `EntryLane` uses both: Template Method for `admit`, and one of its blank steps is a Factory Method

- a new kind of lane is one new class that fills `let_in` and `create_vehicle`; `admit` is not edited
- a forgotten step is impossible to ignore: a lane missing either method cannot be created
- each lane holds and asks only for its own equipment, and `let_in` is the only method that uses it
- **wiring picks the subclass**, when the lane is installed, and that choice fixes both behaviour and vehicle; nothing reads a kind at run time

### When to reach for it

The thought behind the definition: a fixed sequence of steps, where some steps differ per variant. If one differing step is "make the thing", that step is a factory method.

| Ask | If yes |
| :--- | :--- |
| Is there a shared algorithm around the differing steps? | a base class with blank steps can earn its place |
| Is one of those steps **creating** the object the routine uses? | that step is a Factory Method |
| Do the other differing steps change **behaviour** only? | they are Template Method hooks, like `let_in` |
| Does a **runtime value** pick the class? | simple factory: no subclass exists to decide |
| Does each variant differ **only** in what it builds? | pass the class or function in (composition, as in Phase 2) |

### Rules people get wrong

- **"Has `Factory` in the name" is not the test; "a subclass overrides the creation step" is**
  - the repo's [VehicleFactory](../../01-solid-principles/parking_lot/services/vehicle_factory.py) is a simple factory, and that is fine
- **Never call the factory method from the creator's `__init__`**
  - the subclass has not set its own fields yet, so the method reads something that does not exist
- It is inheritance, so it can suffer the fragile base class of [Phase 2](../../02-composition-over-inheritance/README.md#2-subclass-it)
- Return the abstraction (`Vehicle`), or callers are coupled to the concrete class again

<details>
<summary><b>Python, Go, Java, C++:</b> what changes between languages</summary>

- **Python:** classes and functions are values, so the "creator subclass" is often just a function you pass in
- **Go:** no inheritance, so the textbook shape cannot be written; pass the creating function
- **A subclass that changes the hook's signature**, say `create_vehicle(plate, color)`:

| Language | Result | You find out |
| :--- | :--- | :--- |
| Java | an overload, not an override; the abstract method is still unimplemented | compile time |
| C++ | `override` is rejected; without it the class stays abstract | compile time |
| Go | the type does not satisfy the interface | compile time |
| Python | **allowed**: `@abstractmethod` only checks that the name exists, and `admit()` raises `TypeError` | **run time** |

- In Python, run `mypy` in CI
  - an extra parameter **with a default** is fine
  - an extra **required** one demands more than the parent, which breaks [LSP](../../01-solid-principles/README.md#3-l--liskov-substitution-principle-lsp)

</details>

> **Tradeoff (the ledger entry):** Factory Method costs a subclass per variant and inheritance coupling; accepted when there is a real shared algorithm and the subclass is already chosen by wiring.

> *"Some lots are going paperless: number plate cameras instead of paper slips. Entry and exit must agree on how a visit is recorded. Who makes sure?"*

---

## 2. Abstract Factory

### What ticketing must do

- **At entry:** record the plate and the hour, then give the driver something
- **At exit:** find that record again, so Phase 2's gate can bill the hours
- **The lot is big:** several entry gates, several exit gates, a lost-ticket desk, and more get added over time
  - every one of them needs a part from the **same** system, sharing the **same** records

| Job | Paper | Paperless |
| :--- | :--- | :--- |
| `issuer`: record the entry | save it under a barcode | save it under the plate |
| `formatter`: word what the driver gets | a printed slip | an SMS |
| `reader`: find it at exit | scan the barcode | see the plate by camera |

### First, wire each part by hand

- **the instinct:** each part is an object, so construct the ones you need where you need them

```python
from threading import Lock

class SlipPrinter:                               # paper, at entry
    _printing = Lock()                           # one for all printers: two gates must not print the same barcode
    def __init__(self, slips): self.slips = slips
    def issue(self, plate, hour):
        with self._printing:
            barcode = f"BAR-{len(self.slips) + 1}"
            self.slips[barcode] = (plate, hour)
            return barcode

class SlipFormatter:                             # paper, at entry
    def message(self, key): return f"printed slip, barcode {key}"

class BarcodeScanner:                            # paper, at exit
    def __init__(self, slips): self.slips = slips
    def read(self, barcode): return self.slips[barcode]

class PlateRecorder:                             # paperless, at entry
    def __init__(self, visits): self.visits = visits
    def issue(self, plate, hour):
        self.visits[plate] = hour
        return plate

class SmsFormatter:                              # paperless, at entry
    def message(self, key): return f"SMS, {key} entered"

class PlateCamera:                               # paperless, at exit
    def __init__(self, visits): self.visits = visits
    def read(self, plate): return plate, self.visits[plate]

issuer = SlipPrinter({})                         # entry: paper
reader = PlateCamera({})                         # exit: someone wired the camera

issuer.issue("KA-01", 9)
try:
    reader.read("KA-01")
except KeyError:
    print("no record of KA-01")                  # the car is inside and cannot be billed
```

- <a id="problem-mixed-family"></a>**why that breaks:**
  - each part is valid on its own, so nothing objects when they are wired
  - it fails at the **exit**, with the driver waiting
  - it looks like a camera fault, so the first fix lands in a part that works
### Next, one function for the whole set

- **the instinct:** there are only two good sets, so write each one down in a single place

```python
from enum import Enum

class Mode(Enum):
    PAPER = "paper"
    PAPERLESS = "paperless"

def make_parts(mode, records):
    if mode is Mode.PAPER:
        return SlipPrinter(records), SlipFormatter(), BarcodeScanner(records)
    return PlateRecorder(records), SmsFormatter(), PlateCamera(records)
```

- The parts now match, but the lot is big and keeps changing
- <a id="problem-one-function"></a>**why that is not enough:**
  - every gate must be handed both `mode` and `records`, and handed the right pair
    - a new gate given an empty `records` cannot see the cars that came in elsewhere
  - **open/closed is still broken:** a third system, say RFID tags, edits this function
    - forget the edit, and RFID falls through to the paperless parts
  - nothing states what a system must supply, so a half-written branch is found only when a gate uses it
  - **a fourth part**, such as a lost-ticket handler, changes the tuple and every line that unpacks it
- With one entry, one exit and no third system coming, this function **is enough**: stop here

### The solution: one object per system, handing out its parts

- The object holds the **choice** and the **records**, so a gate is handed one thing
- What a system must supply is written down, once, as abstract methods

```python
class Ticketing(ABC):
    @abstractmethod
    def issuer(self): ...                        # records the entry
    @abstractmethod
    def formatter(self): ...                     # words what the driver gets
    @abstractmethod
    def reader(self): ...                        # finds the record at exit

class PaperTicketing(Ticketing):
    def __init__(self): self._slips = {}         # shared by this family's parts
    def issuer(self): return SlipPrinter(self._slips)
    def formatter(self): return SlipFormatter()
    def reader(self): return BarcodeScanner(self._slips)

class PaperlessTicketing(Ticketing):
    def __init__(self): self._visits = {}
    def issuer(self): return PlateRecorder(self._visits)
    def formatter(self): return SmsFormatter()
    def reader(self): return PlateCamera(self._visits)

def enter(issuer, formatter, plate, hour):
    key = issuer.issue(plate, hour)
    ConsoleNotifier().notify(plate, formatter.message(key))   # stands for printer or phone
    return key

def leave(reader, gate, shown, hour, charging=False):
    plate, since = reader.read(shown)            # shown: a barcode, or the plate
    return gate.release(Ticket(plate, hour - since, charging))

gate = ExitGate(Hourly(20), Charging(5, 10), ReceiptFormatter(), ConsoleNotifier())

system = PaperlessTicketing()                   # the one decision
issuer, formatter, reader = system.issuer(), system.formatter(), system.reader()

enter(issuer, formatter, "KA-01", hour=9)        # KA-01: SMS, KA-01 entered
leave(reader, gate, "KA-01", hour=12)            # KA-01: 3 h, Rs 60

gate_2_issuer = system.issuer()                  # a gate added later: same system, same records
enter(gate_2_issuer, formatter, "KA-02", hour=10)
leave(reader, gate, "KA-02", hour=12)            # KA-02: 2 h, Rs 40
```

**Definition.** An interface with **one creation method per product kind**. Each implementation makes a **consistent family**. The client holds only the factory.

| | `issuer` | `formatter` | `reader` |
| :--- | :--- | :--- | :--- |
| **`PaperTicketing`** | `SlipPrinter` | `SlipFormatter` | `BarcodeScanner` |
| **`PaperlessTicketing`** | `PlateRecorder` | `SmsFormatter` | `PlateCamera` |

- **A new system is a new row:** one class, nothing edited
- **A new product kind is a new column:** edit `Ticketing` **and every row**
  - this is the pattern's built-in cost

### The next requirement: a new column

- Drivers lose their proof: paper pays at the desk, paperless keys in the plate
- **the instinct:** branch on the system's name at the exit

```python
def lost_ticket_help(system):
    if system == "paper": return "pay the day rate at the desk"
    elif system == "paperless": return "key in your plate"
    return ""                                    # the next system offers nothing, silently
```

- **why that breaks:** the family already knows the system, and this asks for it again
- **the solution:** add `lost_ticket()` to `Ticketing`
  - a system that forgets it cannot be created at all: `TypeError`
  - this edit **is** modification, but not an OCP violation to design away: [OCP](../../01-solid-principles/README.md#2-o--openclosed-principle-ocp) guesses where change will come, and `Ticketing` is opened for new **systems**, treating its list of **jobs** as nearly fixed

### When to reach for it

The thought behind the definition: several things vary **together**, and a mismatched pair is a bug.

| Ask | If yes |
| :--- | :--- |
| Would mixing two systems' parts be wrong? | keep them together |
| Are they all built once, in one place? | one function or record is enough |
| Are they built in many places, over time? | a factory object earns its place |
| Do several config flags allow only some combinations? | that is the smell |
| Is **every** combination legal? | do **not** use it: pass the parts in one by one |
| Do new product kinds arrive more often than new families? | think twice: each kind edits every family |

### Rules people get wrong

- **Group only what must match**
  - the notifier works with either system, so it stays outside the factory ([ISP](../../01-solid-principles/README.md#4-i--interface-segregation-principle-isp))
- Choosing the family is itself a simple factory; keep it in **one** place
- **Abstract Factory is composition** (you hold a factory object); **Factory Method is inheritance**

<details>
<summary><b>When there is no family:</b> the pattern multiplies classes</summary>

- Three axes with three options each is **9** product classes either way
  - with true families: **3** factories
  - with every combination legal: **27** factories (3 × 3 × 3), built from the same 9 products
- The products stay additive; only the selection layer multiplies
- Passing the three parts in is then the right design
- Part-families are fine: an issuer and its reader must match, while the exit barrier may vary freely

</details>

<details>
<summary><b>Two more columns, and the bug each prevents</b></summary>

| Column | Paper | Paperless | The mixed-family bug |
| :--- | :--- | :--- | :--- |
| send again | reprint the slip | resend the SMS | a paperless driver is offered a reprint |
| audit list | barcodes issued | plates seen | the audit counts slips that were never printed |

</details>

<details>
<summary><b>Python and Go:</b> a family is often just a record</summary>

- If every product is one function or value, a frozen record does the job

```python
from dataclasses import dataclass

@dataclass(frozen=True)
class TicketingRecord:
    issuer: object
    formatter: object
    reader: object

slips = {}
PAPER = TicketingRecord(SlipPrinter(slips), SlipFormatter(), BarcodeScanner(slips))
```

- Go: a `struct` of `func` fields is the same idea
- Keep the class when products have several methods or state

</details>

> **Tradeoff (the ledger entry):** Abstract Factory costs an interface plus one implementation per family, and a new product kind edits them all; accepted when a mismatched family is a real bug and families arrive more often than kinds.

> *"At exit the driver must see each charge and the total. Paper prints that, paperless texts it. How do you make sure that both always show the same charges?"*

---

## 3. Builder

### What the exit bill must say

```text
         PAPER SLIP, no charging                           SMS, no charging
+----------------------------------------+    +----------------------------------------+
| KA-01                                  |    | KA-01 10:00-13:00;                     |
| 10:00 to 13:00                         |    | Parking 3h x Rs 20 = Rs 60;            |
| Parking   3 h x Rs 20  = Rs 60         |    | Total Rs 60;                           |
| TOTAL Rs 60                            |    | lot.example/r/KA-01                    |
| [barcode BAR-1]                        |    |                                        |
+----------------------------------------+    +----------------------------------------+

        PAPER SLIP, with charging                         SMS, with charging
+----------------------------------------+    +----------------------------------------+
| KA-02                                  |    | KA-02 10:00-13:00;                     |
| 10:00 to 13:00                         |    | Parking 3h x Rs 20 = Rs 60;            |
| Parking   3 h x Rs 20  = Rs 60         |    | Charging 3h x Rs 50 = Rs 150;          |
| Charging  3 h x Rs 50  = Rs 150        |    | Total Rs 210;                          |
| TOTAL Rs 210                           |    | lot.example/r/KA-02                    |
| [barcode BAR-2]                        |    |                                        |
+----------------------------------------+    +----------------------------------------+
```

- Every bill: plate, times, a line for each charge, the total, and a proof of payment
- The charging line appears only for a car on an EV spot
- The proof differs: a barcode on the slip, a link in the SMS

### First, each form writes its own

- **the instinct:** one function per form, each writing the whole bill

```python
class Bill:
    def __init__(self, plate, start, hours, rate, charge_rate=0):
        self.plate, self.start, self.end = plate, start, start + hours
        self.hours, self.rate, self.charge_rate = hours, rate, charge_rate
        self.parking = hours * rate
        self.charging = hours * charge_rate      # 0 for a car on a regular spot
        self.total = self.parking + self.charging

def slip_text(b, key):
    lines = [b.plate, f"{b.start}:00 to {b.end}:00",
             f"Parking   {b.hours} h x Rs {b.rate}  = Rs {b.parking}"]
    if b.charging:                               # added when charging spots arrived
        lines.append(f"Charging  {b.hours} h x Rs {b.charge_rate}  = Rs {b.charging}")
    lines.append(f"TOTAL Rs {b.total}")
    lines.append(f"[barcode {key}]")
    return "\n".join(lines)

def sms_text(b, key):
    parts = [f"{b.plate} {b.start}:00-{b.end}:00",
             f"Parking {b.hours}h x Rs {b.rate} = Rs {b.parking}"]
    parts.append(f"Total Rs {b.total}")
    parts.append(f"lot.example/r/{key}")
    return "; ".join(parts)

car = Bill("KA-01", 10, 3, rate=20)
ev = Bill("KA-02", 10, 3, rate=20, charge_rate=50)
print(slip_text(ev, "BAR-2"))
print(sms_text(ev, "KA-02"))                     # parking Rs 60, total Rs 210: Rs 150 unexplained
```

- <a id="problem-steps-twice"></a>**why that breaks:**
  - every form decides **which lines** to show, not just how to word them
  - so a new line or a new form can silently miss one: this SMS charges Rs 210 and explains only Rs 60

### Next, one shared list

- **the instinct:** decide the lines once, and let each form print them

```python
def bill_items(b, key):                          # what a bill says, once
    items = [("visit", b), ("parking", b)]
    if b.charging: items.append(("charging", b))
    items += [("total", b.total), ("proof", key)]
    return items

def print_slip(items):
    lines = []
    for name, v in items:
        if name == "visit": lines += [v.plate, f"{v.start}:00 to {v.end}:00"]
        elif name == "parking": lines.append(f"Parking   {v.hours} h x Rs {v.rate}  = Rs {v.parking}")
        elif name == "charging": lines.append(f"Charging  {v.hours} h x Rs {v.charge_rate}  = Rs {v.charging}")
        elif name == "total": lines.append(f"TOTAL Rs {v}")
        elif name == "proof": lines.append(f"[barcode {v}]")
    return "\n".join(lines)

def print_sms(items):
    parts = []
    for name, v in items:
        if name == "visit": parts.append(f"{v.plate} {v.start}:00-{v.end}:00")
        elif name == "parking": parts.append(f"Parking {v.hours}h x Rs {v.rate} = Rs {v.parking}")
        elif name == "charging": parts.append(f"Charging {v.hours}h x Rs {v.charge_rate} = Rs {v.charging}")
        elif name == "total": parts.append(f"Total Rs {v}")
        elif name == "proof": parts.append(f"lot.example/r/{v}")
    return "; ".join(parts)

print(print_sms(bill_items(ev, "KA-02")))        # the charging line is back
```

- The content is now decided once
- If the forms differed **only in layout**, one line of printing each would do: stop there
- <a id="problem-same-layout"></a>**why that is not enough for this lot:**
  - paper puts each charge on its own line, an SMS runs them together, and the proof differs in **kind**
  - so each printer is an `if` ladder over line names
  - **open/closed is broken:** a new line edits every ladder
  - a forgotten branch skips the line **silently**, which is the first bug again

### The solution: one director for the lines, one builder per form

```python
class BillBuilder(ABC):
    @abstractmethod
    def visit(self, b): ...
    @abstractmethod
    def parking(self, b): ...
    @abstractmethod
    def charging(self, b): ...
    @abstractmethod
    def total(self, amount): ...
    @abstractmethod
    def proof(self, key): ...

class SlipBuilder(BillBuilder):
    def __init__(self): self.lines = []
    def visit(self, b): self.lines += [b.plate, f"{b.start}:00 to {b.end}:00"]
    def parking(self, b): self.lines.append(f"Parking   {b.hours} h x Rs {b.rate}  = Rs {b.parking}")
    def charging(self, b): self.lines.append(f"Charging  {b.hours} h x Rs {b.charge_rate}  = Rs {b.charging}")
    def total(self, amount): self.lines.append(f"TOTAL Rs {amount}")
    def proof(self, key): self.lines.append(f"[barcode {key}]")
    def result(self): return "\n".join(self.lines)

class SmsBuilder(BillBuilder):
    def __init__(self): self.parts = []
    def visit(self, b): self.parts.append(f"{b.plate} {b.start}:00-{b.end}:00")
    def parking(self, b): self.parts.append(f"Parking {b.hours}h x Rs {b.rate} = Rs {b.parking}")
    def charging(self, b): self.parts.append(f"Charging {b.hours}h x Rs {b.charge_rate} = Rs {b.charging}")
    def total(self, amount): self.parts.append(f"Total Rs {amount}")
    def proof(self, key): self.parts.append(f"lot.example/r/{key}")
    def result(self): return "; ".join(self.parts)

def write_bill(builder, b, key):                 # the director: what is said, once
    builder.visit(b)
    builder.parking(b)
    if b.charging: builder.charging(b)
    builder.total(b.total)
    builder.proof(key)
    return builder.result()

print(write_bill(SmsBuilder(), ev, "KA-02"))
# KA-02 10:00-13:00; Parking 3h x Rs 20 = Rs 60; Charging 3h x Rs 50 = Rs 150; Total Rs 210; lot.example/r/KA-02
```

**Definition (GoF Builder).** One **construction process**, several representations. A director drives the steps; each concrete builder decides what the steps produce.

- a new charge is one step on the interface, one line in the director, and a method in every builder
  - a builder that forgets it cannot be created
- a new form is one new builder; the director is not edited
- `result()` is deliberately **not** on the interface: another form may produce something other than text
- **It looks like `Ticketing`** (an interface, one class per variant), but the methods do different work
  - an Abstract Factory method **hands out a separate object**: it answers **which parts belong together**
  - a Builder step **adds to one product** being built: it answers **what steps make one thing**
  - the test: swap two calls; the factory behaves the same, the bill changes

### Setting up a lot from an ops file, one line at a time

- A different problem, solved by a different thing that shares the name: the **fluent builder**
  - it neither replaces GoF's Builder nor is replaced by it
- **The requirement:**
  - operations staff describe a lot in a file: `floors = 3`, `spots_per_floor = 50`, `ev_spots_per_floor = 5`
  - some combinations are impossible, such as more EV spots than spots
  - a half-described lot must never be used

#### First, fill the object in as lines are read

```python
class OpenLot:
    floors = spots_per_floor = ev_spots_per_floor = 0

lot = OpenLot()
lot.ev_spots_per_floor = 5                       # half-built: 5 EV spots, 0 spots
print(lot.ev_spots_per_floor > lot.spots_per_floor)   # True, and anyone can use it now
```

- <a id="problem-half-built"></a>**why that breaks:**
  - the object is usable while half-built
  - there is no single moment at which to check it

#### Next, take everything in one constructor

- One long constructor in order brings its own trap, seen already on Phase 2's gate

```python
swapped = ExitGate(Charging(5, 10), Hourly(20), ReceiptFormatter(), ConsoleNotifier())
swapped.release(Ticket("KA-01", 3))              # KA-01: 3 h, Rs 150   <- should be 60
```

- <a id="problem-swapped-arguments"></a>two arguments of the same type can trade places and nothing notices
- **So name the arguments, and check them once.** This is not a pattern

```python
from dataclasses import dataclass

@dataclass(frozen=True, kw_only=True)
class LotConfig:
    name: str
    floors: int
    spots_per_floor: int
    ev_spots_per_floor: int = 0

    def __post_init__(self):                     # every cross-field rule, once
        if self.ev_spots_per_floor > self.spots_per_floor:
            raise ValueError("more EV spots than spots")
```

- positions are gone, and an impossible lot never exists
- `frozen` is **shallow**: a `list` field stays mutable, so use a `tuple`
- <a id="problem-all-at-once"></a>**why that is not enough here:** it needs every setting **together**, and they arrive one line at a time

#### The solution: collect, then build once

```python
class LotConfigBuilder:
    def __init__(self, name):
        self._settings = {"name": name}

    def floors(self, n): return self._set("floors", n)
    def spots_per_floor(self, n): return self._set("spots_per_floor", n)
    def ev_spots_per_floor(self, n): return self._set("ev_spots_per_floor", n)

    def _set(self, key, value):
        self._settings[key] = value
        return self                              # allows chaining

    def build(self):
        return LotConfig(**self._settings)       # checked here, once

builder = LotConfigBuilder("Mall")
for line in ["floors = 3", "spots_per_floor = 50", "ev_spots_per_floor = 5"]:
    key, value = line.split("=")
    getattr(builder, key.strip())(int(value))    # a misspelt setting fails on this line
cfg = builder.build()
print(cfg.floors, cfg.ev_spots_per_floor)        # 3 5
```

**Definition (fluent builder).** A second object that **collects settings step by step** and produces the product once, validated.

- **Would a dictionary do?** Collecting into one and calling `LotConfig(**settings)` works too
  - a misspelt key is then reported only at the end
  - the builder earns its class through **named methods**

### When to reach for it

| Ask | If yes |
| :--- | :--- |
| Must the same content come out in forms that differ in kind? | GoF Builder |
| Do the forms differ only in layout? | one list of items, printed two ways |
| Same-typed arguments side by side, or many optional ones? | keyword arguments |
| A rule spanning fields that must always hold? | validate once, at construction |
| Settings arriving one at a time? | fluent builder |
| Three or fewer clearly different arguments? | a plain constructor |

### Rules people get wrong

- **The two builders are not alternatives:** one is about forms of output, the other about collecting input
- **Validate when the product is made, not in each setter:** a setter cannot see later fields
- **Copy mutable inputs** at build time, or the "immutable" product changes under you
- A builder holds state: one thread, one object at a time
- A fluent builder repeats the product's field list, so a new field is two edits

<details>
<summary><b>Java and Go:</b> where the language gives less help</summary>

- **Java** has no keyword arguments, so the fluent builder (nested `Builder`, from *Effective Java*) is common
- **Go** has no keyword, default or overloaded arguments; the idiom is **functional options**: `NewConfig("Mall", 3, 50, WithEvSpots(5))`

</details>

> **Tradeoff (the ledger entry):** GoF Builder costs a step in every builder for each new item, and is accepted when the forms differ in kind. A fluent builder costs a second class that mirrors the product, and is accepted when settings arrive piecemeal.

> *"Entry code parks a vehicle in B7. Later, exit code must free B7 in that same lot. How does exit get hold of the lot entry used?"*

---

## 4. Singleton

- One server holds the lot; two **entry** gates, `gate_1` and `gate_2`, and the exit send it requests
  - a real web server runs your function on a thread of its own pool, one request per thread
  - there is no web server in the snippets, so a small `serve()` plays that part
- Each snippet shows three files, all built into **one program**: `parking_lot.h`, `web_server.h`, `main.cpp`
  - to run one: save each part under its name in one folder, then `clang++ -std=c++17 main.cpp && ./a.out`
  - `NEW` marks what changed since the previous snippet, and `GONE` what was taken out
- This section is in **C++**, because it shows every problem below and Python hides some
  - under each snippet, open **Python** for the same step in Python, or for why Python does not need it

### First, ask the class for the lot

- **the instinct:** let the class keep one lot, and give it to whoever asks
  - `main` says which spots exist; the first `get()` builds the lot with them

```cpp
// ========== parking_lot.h : the lot, and what a request does ==========
#include <chrono>
#include <iostream>
#include <map>
#include <stdexcept>
#include <string>
#include <thread>
#include <vector>
using namespace std;      // so we can write map, not std::map; fine in a small demo, avoid it in a real header

class ParkingLot {
public:
    static inline vector<string> spots_to_open;        // main sets this, before any request arrives

    static ParkingLot& get() {
        if (instance == nullptr)                       // check
            instance = new ParkingLot(spots_to_open);  // act
        return *instance;
    }

    void park(const string& spot, const string& plate) {
        if (!vehicles.at(spot).empty()) throw runtime_error(spot + " is taken");
        vehicles.at(spot) = plate;
    }

    string release(const string& spot) {
        string plate = vehicles.at(spot);
        vehicles.at(spot).clear();
        return plate;
    }

private:
    // private: only get() can build a lot; if this were public, any code could write
    //          ParkingLot other({"B7"}); and there would be a second lot that get() knows nothing about
    explicit ParkingLot(const vector<string>& spots) {
        this_thread::sleep_for(100ms);                 // building the lot takes a moment
        for (const auto& spot : spots) vehicles[spot]; // every spot starts empty
    }

    map<string, string> vehicles;                      // spot -> plate

    // static: one for the whole class, not one per lot
    // inline: defined right here; without it, this line only declares the variable, and a
    //         .cpp file must also say: ParkingLot* ParkingLot::instance = nullptr;
    static inline ParkingLot* instance = nullptr;      // nullptr: no lot yet
};

void on_entry(const string& spot, const string& plate) {
    try {
        ParkingLot::get().park(spot, plate);
        cout << plate + " parked in " + spot + "\n";
    } catch (const runtime_error& e) {
        cout << plate + ": " + e.what() + "\n";
    }
}

void on_exit(const string& spot) {
    string plate = ParkingLot::get().release(spot);
    cout << plate + " left " + spot + "\n";
}


// ========== web_server.h : stands in for a library, not your code ==========
#include <functional>
#include <thread>
#include <vector>
using namespace std;

// plays the web server: gives each request its own thread
void serve(const vector<function<void()>>& requests) {
    vector<thread> threads;
    // emplace_back(request): starts a new thread that runs request, and adds it to the end of the list
    // like Python: t = Thread(target=request); t.start(); threads.append(t)
    for (const auto& request : requests) threads.emplace_back(request);
    for (auto& t : threads) t.join();                  // join(): wait here until that thread has finished
}


// ========== main.cpp : startup, runs once ==========
#include "parking_lot.h"
#include "web_server.h"

int main() {
    ParkingLot::spots_to_open = {"B7", "B8"};

    // gate_1 and gate_2 ask for B7 at the same time
    serve({
        [] { on_entry("B7", "KA-01"); },               // KA-01 parked in B7
        [] { on_entry("B7", "KA-02"); },               // KA-02 parked in B7   <- same spot, sold twice
    });

    serve({ [] { on_exit("B7"); } });                  // KA-02 left B7   <- or KA-01; the other is still in B7, unrecorded
}
```

<details>
<summary><b>Python:</b> the same problem exists</summary>

```python
# ========== parking_lot.py : the lot, and what a request does ==========
import time


class ParkingLot:
    spots_to_open = []                             # main sets this, before any request arrives
    _instance = None                               # None: no lot yet; one for the whole class

    @classmethod
    def get(cls):
        if cls._instance is None:                  # check
            cls._instance = cls(cls.spots_to_open) # act
        return cls._instance

    def __init__(self, spots):
        time.sleep(0.1)                            # building the lot takes a moment
        self._vehicles = {spot: None for spot in spots}   # spot -> plate; every spot starts empty

    def park(self, spot, plate):
        if self._vehicles[spot] is not None:
            raise RuntimeError(f"{spot} is taken")
        self._vehicles[spot] = plate

    def release(self, spot):
        plate = self._vehicles[spot]
        self._vehicles[spot] = None
        return plate


def on_entry(spot, plate):
    try:
        ParkingLot.get().park(spot, plate)
        print(f"{plate} parked in {spot}")
    except RuntimeError as e:
        print(f"{plate}: {e}")


def on_exit(spot):
    plate = ParkingLot.get().release(spot)
    print(f"{plate} left {spot}")


# ========== web_server.py : stands in for a library, not your code ==========
from threading import Thread


# plays the web server: gives each request its own thread
def serve(requests):
    threads = [Thread(target=request) for request in requests]
    for t in threads:
        t.start()
    for t in threads:
        t.join()                                   # wait here until that thread has finished


# ========== main.py : startup, runs once ==========
from parking_lot import ParkingLot, on_entry, on_exit
from web_server import serve

if __name__ == "__main__":
    ParkingLot.spots_to_open = ["B7", "B8"]

    # gate_1 and gate_2 ask for B7 at the same time
    serve([
        lambda: on_entry("B7", "KA-01"),           # KA-01 parked in B7
        lambda: on_entry("B7", "KA-02"),           # KA-02 parked in B7   <- same spot, sold twice
    ])

    serve([lambda: on_exit("B7")])                 # KA-02 left B7   <- or KA-01; the other is still in B7, unrecorded
```

- **The GIL does not help:** it lets one thread run at a time, but Python can still switch threads between the check and the act
- **No private constructor in Python:** `ParkingLot(["B7"])` works from anywhere, so "only `get()` builds a lot" is a convention here

</details>

**Definition.** Exactly one instance **and** a global access point.

- **four things are wrong with this class**, and the rest of this section takes them one by one:
  1. two requests at the same time can build two lots
  2. copying the lot makes a second one
  3. even in one lot, two gates can sell B7 twice
  4. any function can change the lot, and nothing in its name or parameters tells you
- <a id="problem-two-copies"></a>**how 1 happens:**
  - vehicles reach `gate_1` and `gate_2` together, and the server gives each request a separate thread
  - both read the **same shared** `instance`, but before either has set it, so both see `nullptr` and each builds a lot (the problem of timing, when either threads access `instance`)
  - a vehicle parked in one lot is missing from the other
    - B7 is empty in both, so `gate_1` and `gate_2` can each send a vehicle to B7, and nothing raises
    - `instance` keeps only the lot stored last; the other is lost, with its record of the vehicle

### Lock `get()`

- **the solution:** one thread at a time through the check and the act

```cpp
// ========== parking_lot.h : the lot, and what a request does ==========
#include <chrono>
#include <iostream>
#include <map>
#include <mutex>                                       // NEW: for mutex and lock_guard
#include <stdexcept>
#include <string>
#include <thread>
#include <vector>
using namespace std;

class ParkingLot {
public:
    static inline vector<string> spots_to_open;        // main sets this, before any request arrives

    static ParkingLot& get() {
        lock_guard<mutex> hold(creating);              // NEW: one thread at a time from here to the end of get()
        if (instance == nullptr) instance = new ParkingLot(spots_to_open);
        return *instance;
    }

    void park(const string& spot, const string& plate) {
        if (!vehicles.at(spot).empty()) throw runtime_error(spot + " is taken");
        vehicles.at(spot) = plate;
    }

    string release(const string& spot) {
        string plate = vehicles.at(spot);
        vehicles.at(spot).clear();
        return plate;
    }

private:
    explicit ParkingLot(const vector<string>& spots) {
        this_thread::sleep_for(100ms);                 // building the lot takes a moment
        for (const auto& spot : spots) vehicles[spot];
    }

    map<string, string> vehicles;
    static inline ParkingLot* instance = nullptr;
    static inline mutex creating;                      // NEW: the lock, one for the whole class
};

void on_entry(const string& spot, const string& plate) {
    try {
        ParkingLot::get().park(spot, plate);
        cout << plate + " parked in " + spot + "\n";
    } catch (const runtime_error& e) {
        cout << plate + ": " + e.what() + "\n";
    }
}

void on_exit(const string& spot) {
    string plate = ParkingLot::get().release(spot);
    cout << plate + " left " + spot + "\n";
}


// ========== web_server.h : stands in for a library, not your code ==========
#include <functional>
#include <thread>
#include <vector>
using namespace std;

// plays the web server: gives each request its own thread
void serve(const vector<function<void()>>& requests) {
    vector<thread> threads;
    // emplace_back(request): starts a new thread that runs request, and adds it to the end of the list
    // like Python: t = Thread(target=request); t.start(); threads.append(t)
    for (const auto& request : requests) threads.emplace_back(request);
    for (auto& t : threads) t.join();                  // join(): wait here until that thread has finished
}


// ========== main.cpp : startup, runs once ==========
#include "parking_lot.h"
#include "web_server.h"

int main() {
    ParkingLot::spots_to_open = {"B7", "B8"};

    // one lot now, so the second vehicle is refused
    // gate_1 and gate_2 ask for B7 at the same time: either may win
    serve({
        [] { on_entry("B7", "KA-01"); },               // KA-01 parked in B7
        [] { on_entry("B7", "KA-02"); },               // KA-02: B7 is taken   <- or the other way round
    });

    serve({ [] { on_exit("B7"); } });                  // KA-01 left B7   <- whichever vehicle parked
}
```

<details>
<summary><b>Python:</b> the same fix works</summary>

```python
# ========== parking_lot.py : the lot, and what a request does ==========
import time
from threading import Lock                         # NEW


class ParkingLot:
    spots_to_open = []                             # main sets this, before any request arrives
    _instance = None
    _creating = Lock()                             # NEW: the lock, one for the whole class

    @classmethod
    def get(cls):
        with cls._creating:                        # NEW: one thread at a time in this block
            if cls._instance is None:
                cls._instance = cls(cls.spots_to_open)
            return cls._instance

    def __init__(self, spots):
        time.sleep(0.1)                            # building the lot takes a moment
        self._vehicles = {spot: None for spot in spots}

    def park(self, spot, plate):
        if self._vehicles[spot] is not None:
            raise RuntimeError(f"{spot} is taken")
        self._vehicles[spot] = plate

    def release(self, spot):
        plate = self._vehicles[spot]
        self._vehicles[spot] = None
        return plate


def on_entry(spot, plate):
    try:
        ParkingLot.get().park(spot, plate)
        print(f"{plate} parked in {spot}")
    except RuntimeError as e:
        print(f"{plate}: {e}")


def on_exit(spot):
    plate = ParkingLot.get().release(spot)
    print(f"{plate} left {spot}")


# ========== web_server.py : stands in for a library, not your code ==========
from threading import Thread


# plays the web server: gives each request its own thread
def serve(requests):
    threads = [Thread(target=request) for request in requests]
    for t in threads:
        t.start()
    for t in threads:
        t.join()                                   # wait here until that thread has finished


# ========== main.py : startup, runs once ==========
from parking_lot import ParkingLot, on_entry, on_exit
from web_server import serve

if __name__ == "__main__":
    ParkingLot.spots_to_open = ["B7", "B8"]

    # gate_1 and gate_2 ask for B7 at the same time: either may win
    serve([
        lambda: on_entry("B7", "KA-01"),           # KA-01 parked in B7
        lambda: on_entry("B7", "KA-02"),           # KA-02: B7 is taken   <- or the other way round
    ])

    serve([lambda: on_exit("B7")])                 # KA-01 left B7   <- whichever vehicle parked
```

- The cost is the same too: every `get()` waits its turn, even when the lot already exists

</details>

- **what this does:**
  - `creating` is the lock (a **mutex**): only one thread can have it at a time
    - it is `static`, so every thread uses the same one
  - `hold(creating)` takes that lock if it is free, **else waits** for it, and gives it back when `get()` returns
  - `gate_1` gets in first, builds the lot and leaves; `gate_2` waits at the `hold` line
  - `gate_2` then gets in, sees a lot already there, and returns that same one
- **Cleared:**
  - two requests at the same time can no longer build two lots
- **Remaining:**
  - copying the lot makes a second one
  - two gates can sell B7 twice
  - any function can change the lot, and nothing in its name or parameters tells you
- **Created:**
  - every call loses time to the lock
    - of 1,000 requests, all 1,000 queue for it, though only the first has a lot to build
    - each wait is short, so no gate is shut out; it is just wasted

### Check before locking

- **the solution:** take the lock only while there is no lot, then check again inside

```cpp
// ========== parking_lot.h : the lot, and what a request does ==========
#include <chrono>
#include <iostream>
#include <map>
#include <mutex>
#include <stdexcept>
#include <string>
#include <thread>
#include <vector>
using namespace std;

class ParkingLot {
public:
    static inline vector<string> spots_to_open;        // main sets this, before any request arrives

    static ParkingLot& get() {
        if (instance == nullptr) {                     // NEW: first check, no lock: the usual case skips the rest
            lock_guard<mutex> hold(creating);          // NEW place: taken only while there is no lot
            // the second check: another thread may have built the lot while this one waited
            if (instance == nullptr) instance = new ParkingLot(spots_to_open);
        }
        return *instance;
    }

    void park(const string& spot, const string& plate) {
        if (!vehicles.at(spot).empty()) throw runtime_error(spot + " is taken");
        vehicles.at(spot) = plate;
    }

    string release(const string& spot) {
        string plate = vehicles.at(spot);
        vehicles.at(spot).clear();
        return plate;
    }

private:
    explicit ParkingLot(const vector<string>& spots) {
        this_thread::sleep_for(100ms);                 // building the lot takes a moment
        for (const auto& spot : spots) vehicles[spot];
    }

    map<string, string> vehicles;
    static inline ParkingLot* instance = nullptr;
    static inline mutex creating;
};

void on_entry(const string& spot, const string& plate) {
    try {
        ParkingLot::get().park(spot, plate);
        cout << plate + " parked in " + spot + "\n";
    } catch (const runtime_error& e) {
        cout << plate + ": " + e.what() + "\n";
    }
}

void on_exit(const string& spot) {
    string plate = ParkingLot::get().release(spot);
    cout << plate + " left " + spot + "\n";
}


// ========== web_server.h : stands in for a library, not your code ==========
#include <functional>
#include <thread>
#include <vector>
using namespace std;

// plays the web server: gives each request its own thread
void serve(const vector<function<void()>>& requests) {
    vector<thread> threads;
    // emplace_back(request): starts a new thread that runs request, and adds it to the end of the list
    // like Python: t = Thread(target=request); t.start(); threads.append(t)
    for (const auto& request : requests) threads.emplace_back(request);
    for (auto& t : threads) t.join();                  // join(): wait here until that thread has finished
}


// ========== main.cpp : startup, runs once ==========
#include "parking_lot.h"
#include "web_server.h"

int main() {
    ParkingLot::spots_to_open = {"B7", "B8"};

    // right output, broken code: gate_2 may get a half-built lot (see below)
    // gate_1 and gate_2 ask for B7 at the same time: either may win
    serve({
        [] { on_entry("B7", "KA-01"); },               // KA-01 parked in B7
        [] { on_entry("B7", "KA-02"); },               // KA-02: B7 is taken   <- or the other way round
    });

    serve({ [] { on_exit("B7"); } });                  // KA-01 left B7   <- whichever vehicle parked
}
```

<details>
<summary><b>Python:</b> the same fix works, without the half-built lot</summary>

```python
# ========== parking_lot.py : the lot, and what a request does ==========
import time
from threading import Lock


class ParkingLot:
    spots_to_open = []                             # main sets this, before any request arrives
    _instance = None
    _creating = Lock()

    @classmethod
    def get(cls):
        if cls._instance is None:                  # NEW: first check, no lock: the usual case skips the rest
            with cls._creating:                    # NEW place: taken only while there is no lot
                # the second check: another thread may have built the lot while this one waited
                if cls._instance is None:
                    cls._instance = cls(cls.spots_to_open)
        return cls._instance

    def __init__(self, spots):
        time.sleep(0.1)                            # building the lot takes a moment
        self._vehicles = {spot: None for spot in spots}

    def park(self, spot, plate):
        if self._vehicles[spot] is not None:
            raise RuntimeError(f"{spot} is taken")
        self._vehicles[spot] = plate

    def release(self, spot):
        plate = self._vehicles[spot]
        self._vehicles[spot] = None
        return plate


def on_entry(spot, plate):
    try:
        ParkingLot.get().park(spot, plate)
        print(f"{plate} parked in {spot}")
    except RuntimeError as e:
        print(f"{plate}: {e}")


def on_exit(spot):
    plate = ParkingLot.get().release(spot)
    print(f"{plate} left {spot}")


# ========== web_server.py : stands in for a library, not your code ==========
from threading import Thread


# plays the web server: gives each request its own thread
def serve(requests):
    threads = [Thread(target=request) for request in requests]
    for t in threads:
        t.start()
    for t in threads:
        t.join()                                   # wait here until that thread has finished


# ========== main.py : startup, runs once ==========
from parking_lot import ParkingLot, on_entry, on_exit
from web_server import serve

if __name__ == "__main__":
    ParkingLot.spots_to_open = ["B7", "B8"]

    # gate_1 and gate_2 ask for B7 at the same time: either may win
    serve([
        lambda: on_entry("B7", "KA-01"),           # KA-01 parked in B7
        lambda: on_entry("B7", "KA-02"),           # KA-02: B7 is taken   <- or the other way round
    ])

    serve([lambda: on_exit("B7")])                 # KA-01 left B7   <- whichever vehicle parked
```

- **The half-built lot does not happen here:** `cls._instance = cls(...)` runs all of `__init__` first, and only then sets `_instance`

</details>

- **what this does:**
  - **first check:** a lot exists, so return it, with no lock
    - earlier this stage meant a wait, now thats gone 🎉
  - no lot, so this thread **might** be the one to build it: take the lock, or wait for it
  - **second check:** if another thread built the lot in the meantime, skip to `return *instance`
  - still no lot, so this thread **is** the one: build it
- This is **double-checked locking**
- **Cleared:**
  - once the lot exists, no call waits for the lock
- **Remaining:**
  - copying the lot makes a second one
  - two gates can sell B7 twice
  - any function can change the lot, and nothing in its name or parameters tells you
- **Created:**
  - a gate can get a half-built lot
    - `instance = new ...` is several steps: get memory, build the lot in it, store the address
    - the compiler or CPU may swap the last two, so `instance` is set **before** the lot is built
    - `gate_2` then sees "not `nullptr`" at the first check, skips the lock, and returns the unfinished lot

### Make the pointer atomic

- **the solution:** `atomic` makes the address visible only after the lot is built

```cpp
// ========== parking_lot.h : the lot, and what a request does ==========
#include <atomic>                                      // NEW: for atomic
#include <chrono>
#include <iostream>
#include <map>
#include <mutex>
#include <stdexcept>
#include <string>
#include <thread>
#include <vector>
using namespace std;

class ParkingLot {
public:
    static inline vector<string> spots_to_open;        // main sets this, before any request arrives

    static ParkingLot& get() {
        // NEW: load() and store() come with atomic: read the address, set the address
        ParkingLot* lot = instance.load();
        if (lot == nullptr) {
            lock_guard<mutex> hold(creating);
            lot = instance.load();
            if (lot == nullptr) {
                lot = new ParkingLot(spots_to_open);   // NEW: build it fully first, where only this thread sees it
                instance.store(lot);                   // NEW: only then show it to the other threads
            }
        }
        return *lot;
    }

    void park(const string& spot, const string& plate) {
        if (!vehicles.at(spot).empty()) throw runtime_error(spot + " is taken");
        vehicles.at(spot) = plate;
    }

    string release(const string& spot) {
        string plate = vehicles.at(spot);
        vehicles.at(spot).clear();
        return plate;
    }

private:
    explicit ParkingLot(const vector<string>& spots) {
        this_thread::sleep_for(100ms);                 // building the lot takes a moment
        for (const auto& spot : spots) vehicles[spot];
    }

    map<string, string> vehicles;
    static inline atomic<ParkingLot*> instance{nullptr}; // NEW: atomic around the same pointer
    static inline mutex creating;
};

void on_entry(const string& spot, const string& plate) {
    try {
        ParkingLot::get().park(spot, plate);
        cout << plate + " parked in " + spot + "\n";
    } catch (const runtime_error& e) {
        cout << plate + ": " + e.what() + "\n";
    }
}

void on_exit(const string& spot) {
    string plate = ParkingLot::get().release(spot);
    cout << plate + " left " + spot + "\n";
}


// ========== web_server.h : stands in for a library, not your code ==========
#include <functional>
#include <thread>
#include <vector>
using namespace std;

// plays the web server: gives each request its own thread
void serve(const vector<function<void()>>& requests) {
    vector<thread> threads;
    // emplace_back(request): starts a new thread that runs request, and adds it to the end of the list
    // like Python: t = Thread(target=request); t.start(); threads.append(t)
    for (const auto& request : requests) threads.emplace_back(request);
    for (auto& t : threads) t.join();                  // join(): wait here until that thread has finished
}


// ========== main.cpp : startup, runs once ==========
#include "parking_lot.h"
#include "web_server.h"

int main() {
    ParkingLot::spots_to_open = {"B7", "B8"};

    // same output as before, but no longer by luck: gate_2 can only get a finished lot
    // gate_1 and gate_2 ask for B7 at the same time: either may win
    serve({
        [] { on_entry("B7", "KA-01"); },               // KA-01 parked in B7
        [] { on_entry("B7", "KA-02"); },               // KA-02: B7 is taken   <- or the other way round
    });

    serve({ [] { on_exit("B7"); } });                  // KA-01 left B7   <- whichever vehicle parked
}
```

<details>
<summary><b>Python:</b> nothing to fix, so there is no atomic</summary>

```python
# ========== parking_lot.py : as above, with the one line that builds the lot split in two ==========
    @classmethod
    def get(cls):
        if cls._instance is None:
            with cls._creating:
                if cls._instance is None:
                    lot = cls(cls.spots_to_open)   # __init__ has finished: the lot is complete
                    cls._instance = lot            # only now can other threads see it
        return cls._instance
```

- **The order is fixed:** Python finishes the first line before it starts the second, and no other thread sees them swapped
- **The one way to get a half-built lot:** the common recipe that stores the object in `__new__`
  - `__init__` runs after `__new__`, so another thread can get a lot that has no `_vehicles` yet

</details>

- **`volatile` does not fix this in C++**, although it does in Java
- **Cleared:**
  - no gate can get a half-built lot
- **Remaining:**
  - copying the lot makes a second one
  - two gates can sell B7 twice
  - any function can change the lot, and nothing in its name or parameters tells you
- **Created:**
  - the code is fragile
    - two checks, a lock and an atomic, and removing any one still compiles

### Let the language build it once

- **the solution:** a `static` variable inside the function
  - `if (instance == nullptr)` is an ordinary `if` to the compiler; `static` is how you ask for "only once"
  - since C++11, the rulebook demands that the first call builds it and other threads wait, so the compiler adds the protection you wrote by hand above
  - same idea as a Python module: `lot = ParkingLot(...)` at the top of `lot.py` runs once, on the first import

```cpp
// ========== parking_lot.h : the lot, and what a request does ==========
#include <chrono>
#include <iostream>
#include <map>
#include <stdexcept>
#include <string>
#include <thread>
#include <vector>
using namespace std;

class ParkingLot {
public:
    static inline vector<string> spots_to_open;        // main sets this, before any request arrives

    static ParkingLot& get() {
        // NEW: built on the first call only; every later call gets the same lot
        // GONE: both checks, the instance pointer, the creating lock, and the atomic and mutex includes
        static ParkingLot lot(spots_to_open);
        return lot;
    }

    void park(const string& spot, const string& plate) {
        if (!vehicles.at(spot).empty()) throw runtime_error(spot + " is taken");
        vehicles.at(spot) = plate;
    }

    string release(const string& spot) {
        string plate = vehicles.at(spot);
        vehicles.at(spot).clear();
        return plate;
    }

private:
    // still private: static makes get() build only one lot, but cannot stop one being built elsewhere
    explicit ParkingLot(const vector<string>& spots) {
        this_thread::sleep_for(100ms);                 // building the lot takes a moment
        for (const auto& spot : spots) vehicles[spot];
    }

    map<string, string> vehicles;
};

void on_entry(const string& spot, const string& plate) {
    try {
        ParkingLot::get().park(spot, plate);
        cout << plate + " parked in " + spot + "\n";
    } catch (const runtime_error& e) {
        cout << plate + ": " + e.what() + "\n";
    }
}

void on_exit(const string& spot) {
    string plate = ParkingLot::get().release(spot);
    cout << plate + " left " + spot + "\n";
}


// ========== web_server.h : stands in for a library, not your code ==========
#include <functional>
#include <thread>
#include <vector>
using namespace std;

// plays the web server: gives each request its own thread
void serve(const vector<function<void()>>& requests) {
    vector<thread> threads;
    // emplace_back(request): starts a new thread that runs request, and adds it to the end of the list
    // like Python: t = Thread(target=request); t.start(); threads.append(t)
    for (const auto& request : requests) threads.emplace_back(request);
    for (auto& t : threads) t.join();                  // join(): wait here until that thread has finished
}


// ========== main.cpp : startup, runs once ==========
#include "parking_lot.h"
#include "web_server.h"

int main() {
    ParkingLot::spots_to_open = {"B7", "B8"};

    // same output as before, now from one line in get()
    // gate_1 and gate_2 ask for B7 at the same time: either may win
    serve({
        [] { on_entry("B7", "KA-01"); },               // KA-01 parked in B7
        [] { on_entry("B7", "KA-02"); },               // KA-02: B7 is taken   <- or the other way round
    });

    serve({ [] { on_exit("B7"); } });                  // KA-01 left B7   <- whichever vehicle parked
}
```

<details>
<summary><b>Python:</b> a module-level object</summary>

```python
# ========== settings.py : which spots exist ==========
spots_to_open = ["B7", "B8"]


# ========== parking_lot.py : the lot, and what a request does ==========
import time

from settings import spots_to_open


class ParkingLot:
    def __init__(self, spots):
        time.sleep(0.1)                            # building the lot takes a moment
        self._vehicles = {spot: None for spot in spots}

    def park(self, spot, plate):
        if self._vehicles[spot] is not None:
            raise RuntimeError(f"{spot} is taken")
        self._vehicles[spot] = plate

    def release(self, spot):
        plate = self._vehicles[spot]
        self._vehicles[spot] = None
        return plate


# NEW: runs once, when this file is first imported; every later import gets the same lot
# GONE: get(), both checks, _instance and the lock
lot = ParkingLot(spots_to_open)


def on_entry(spot, plate):
    try:
        lot.park(spot, plate)
        print(f"{plate} parked in {spot}")
    except RuntimeError as e:
        print(f"{plate}: {e}")


def on_exit(spot):
    plate = lot.release(spot)
    print(f"{plate} left {spot}")


# ========== web_server.py : stands in for a library, not your code ==========
from threading import Thread


# plays the web server: gives each request its own thread
def serve(requests):
    threads = [Thread(target=request) for request in requests]
    for t in threads:
        t.start()
    for t in threads:
        t.join()                                   # wait here until that thread has finished


# ========== main.py : startup, runs once ==========
from parking_lot import on_entry, on_exit
from web_server import serve

if __name__ == "__main__":
    # gate_1 and gate_2 ask for B7 at the same time: either may win
    serve([
        lambda: on_entry("B7", "KA-01"),           # KA-01 parked in B7
        lambda: on_entry("B7", "KA-02"),           # KA-02: B7 is taken   <- or the other way round
    ])

    serve([lambda: on_exit("B7")])                 # KA-01 left B7   <- whichever vehicle parked
```

- **Python does the "only once" part:** a file's code runs on its first import, and a second thread importing it waits until that is done
- **One difference:** the lot is built when the program starts, not on the first request
- **A trap:** `@functools.cache` on `get()` looks like a shortcut, but two threads calling it at the same time can still build two lots

</details>

- This is the **Meyers singleton**
- **Cleared:**
  - the fragile code: no checks, lock or atomic left to get wrong
- **Remaining:**
  - copying the lot makes a second one, as in the `on_entry` below
  - two gates can sell B7 twice
  - any function can change the lot, and nothing in its name or parameters tells you

```cpp
// ========== parking_lot.h : as above, only on_entry changes ==========
void on_entry(const string& spot, const string& plate) {
    try {
        auto lot = ParkingLot::get();                  // NEW: saved in a variable, but the & is forgotten: this is a copy
        lot.park(spot, plate);                         // NEW: parked in the copy, which is gone when on_entry returns
        cout << plate + " parked in " + spot + "\n";
    } catch (const runtime_error& e) {
        cout << plate + ": " + e.what() + "\n";
    }
}


// ========== main.cpp : startup, runs once ==========
#include "parking_lot.h"
#include "web_server.h"

int main() {
    ParkingLot::spots_to_open = {"B7", "B8"};

    // one request after the other: no overlap, so no lock can help
    serve({ [] { on_entry("B7", "KA-01"); } });        // KA-01 parked in B7
    serve({ [] { on_entry("B7", "KA-02"); } });        // KA-02 parked in B7   <- same spot, sold twice
}
```

<details>
<summary><b>Python:</b> this mistake does not exist</summary>

```python
# ========== parking_lot.py : as above, only on_entry changes ==========
def on_entry(spot, plate):
    try:
        same_lot = lot                             # NEW: another name for the same lot, not a copy
        same_lot.park(spot, plate)                 # NEW: so this parks in the real lot
        print(f"{plate} parked in {spot}")
    except RuntimeError as e:
        print(f"{plate}: {e}")


# ========== main.py : startup, runs once ==========
from parking_lot import on_entry
from web_server import serve

if __name__ == "__main__":
    # one request after the other, as in the C++ version
    serve([lambda: on_entry("B7", "KA-01")])       # KA-01 parked in B7
    serve([lambda: on_entry("B7", "KA-02")])       # KA-02: B7 is taken   <- no copy, so B7 sells once
```

- **`=` never copies in Python:** it only gives the same object another name
- To get a second lot, someone has to ask for it: `copy.copy(lot)`, `copy.deepcopy(lot)`, or `ParkingLot(...)` again

</details>

### Forbid copies

- **the solution:** delete the copy operations, and `auto lot = ParkingLot::get();` no longer compiles

```cpp
// ========== parking_lot.h : the lot, and what a request does ==========
#include <chrono>
#include <iostream>
#include <map>
#include <stdexcept>
#include <string>
#include <thread>
#include <vector>
using namespace std;

class ParkingLot {
public:
    static inline vector<string> spots_to_open;        // main sets this, before any request arrives

    static ParkingLot& get() {
        static ParkingLot lot(spots_to_open);
        return lot;
    }
    // NEW: C++ writes two copying functions for every class, even if you never do; = delete takes both away
    // 1. copy constructor: makes a new lot from an existing one, as in: auto lot = ParkingLot::get();
    //    - why delete it: that line needs this function, the compiler finds it deleted and refuses to
    //      build the program, so a second lot can never be made by copying
    ParkingLot(const ParkingLot&) = delete;
    // 2. copy assignment: overwrites an existing lot with another, as in: lot_a = lot_b;
    //    - why delete it: that line needs this function, the compiler finds it deleted and refuses to
    //      build the program, so a lot's record of its vehicles can never be overwritten by another's
    ParkingLot& operator=(const ParkingLot&) = delete;

    void park(const string& spot, const string& plate) {
        if (!vehicles.at(spot).empty()) throw runtime_error(spot + " is taken");
        
        // NEW, demo only: a pause between the check and the take, so that both gates see B7 empty
        // without it B7 can still sell twice, just rarely
        this_thread::sleep_for(100ms);
        
        vehicles.at(spot) = plate;
    }

    string release(const string& spot) {
        string plate = vehicles.at(spot);
        vehicles.at(spot).clear();
        return plate;
    }

private:
    explicit ParkingLot(const vector<string>& spots) {
        // GONE: in order to simulate both gates being inside park() together, the pause was moved from here to park()
        // real code would still be slow here: building the lot takes time, such as loading its spots
        for (const auto& spot : spots) vehicles[spot];
    }

    map<string, string> vehicles;
};

void on_entry(const string& spot, const string& plate) {
    try {
        ParkingLot::get().park(spot, plate);
        cout << plate + " parked in " + spot + "\n";
    } catch (const runtime_error& e) {
        cout << plate + ": " + e.what() + "\n";
    }
}

void on_exit(const string& spot) {
    string plate = ParkingLot::get().release(spot);
    cout << plate + " left " + spot + "\n";
}


// ========== web_server.h : stands in for a library, not your code ==========
#include <functional>
#include <thread>
#include <vector>
using namespace std;

// plays the web server: gives each request its own thread
void serve(const vector<function<void()>>& requests) {
    vector<thread> threads;
    // emplace_back(request): starts a new thread that runs request, and adds it to the end of the list
    // like Python: t = Thread(target=request); t.start(); threads.append(t)
    for (const auto& request : requests) threads.emplace_back(request);
    for (auto& t : threads) t.join();                  // join(): wait here until that thread has finished
}


// ========== main.cpp : startup, runs once ==========
#include "parking_lot.h"
#include "web_server.h"

int main() {
    ParkingLot::spots_to_open = {"B7", "B8"};

    // gate_1 and gate_2 ask for B7 at the same time
    serve({
        [] { on_entry("B7", "KA-01"); },               // KA-01 parked in B7
        [] { on_entry("B7", "KA-02"); },               // KA-02 parked in B7   <- same spot, sold twice
    });

    serve({ [] { on_exit("B7"); } });                  // KA-02 left B7   <- or KA-01; the other is still in B7, unrecorded
}
```

<details>
<summary><b>Python:</b> copying can be refused, but only while running</summary>

```python
# ========== settings.py : which spots exist ==========
spots_to_open = ["B7", "B8"]


# ========== parking_lot.py : the lot, and what a request does ==========
import time

from settings import spots_to_open


class ParkingLot:
    def __init__(self, spots):
        # GONE: the pause, moved from here to park()
        self._vehicles = {spot: None for spot in spots}

    # NEW: copy.copy(lot) calls this
    def __copy__(self):
        raise TypeError("the lot cannot be copied")

    # NEW: copy.deepcopy(lot) calls this
    def __deepcopy__(self, memo):
        raise TypeError("the lot cannot be copied")

    def park(self, spot, plate):
        if self._vehicles[spot] is not None:
            raise RuntimeError(f"{spot} is taken")
        # NEW, demo only: a pause between the check and the take, so that both gates see B7 empty
        time.sleep(0.1)
        self._vehicles[spot] = plate

    def release(self, spot):
        plate = self._vehicles[spot]
        self._vehicles[spot] = None
        return plate


lot = ParkingLot(spots_to_open)


def on_entry(spot, plate):
    try:
        lot.park(spot, plate)
        print(f"{plate} parked in {spot}")
    except RuntimeError as e:
        print(f"{plate}: {e}")


def on_exit(spot):
    plate = lot.release(spot)
    print(f"{plate} left {spot}")


# ========== web_server.py : stands in for a library, not your code ==========
from threading import Thread


# plays the web server: gives each request its own thread
def serve(requests):
    threads = [Thread(target=request) for request in requests]
    for t in threads:
        t.start()
    for t in threads:
        t.join()                                   # wait here until that thread has finished


# ========== main.py : startup, runs once ==========
from parking_lot import on_entry, on_exit
from web_server import serve

if __name__ == "__main__":
    # gate_1 and gate_2 ask for B7 at the same time
    serve([
        lambda: on_entry("B7", "KA-01"),           # KA-01 parked in B7
        lambda: on_entry("B7", "KA-02"),           # KA-02 parked in B7   <- same spot, sold twice
    ])

    serve([lambda: on_exit("B7")])                 # KA-02 left B7   <- or KA-01; the other is still in B7, unrecorded
```

- **C++ refuses to build the program; Python raises only when the copy line runs**
- Without these two methods, `copy.copy(lot)` gives a second lot that still shares the `_vehicles` dict
  - `copy.deepcopy(lot)` gives a fully separate one, where B7 can be sold again
- B7 still sells twice: that problem is the same in Python

</details>

- **Cleared:**
  - the lot can no longer be copied
- **Remaining:**
  - two gates can sell B7 twice
    - two threads can both be inside `park`, and both see B7 empty
    - everything so far protected **building** the lot, not **using** it
  - any function can change the lot, and nothing in its name or parameters tells you

### Lock the lot's own work

- **the solution:** a lock inside the lot, held while a spot changes hands

```cpp
// ========== parking_lot.h : the lot, and what a request does ==========
#include <chrono>
#include <iostream>
#include <map>
#include <mutex>                                       // NEW: for mutex and lock_guard
#include <stdexcept>
#include <string>
#include <thread>
#include <vector>
using namespace std;

class ParkingLot {
public:
    static inline vector<string> spots_to_open;        // main sets this, before any request arrives

    static ParkingLot& get() {
        static ParkingLot lot(spots_to_open);
        return lot;
    }
    ParkingLot(const ParkingLot&) = delete;
    ParkingLot& operator=(const ParkingLot&) = delete;

    void park(const string& spot, const string& plate) {
        // NEW: only one gate at a time gets past this line; the other waits here until park() returns
        //      so checking B7 and taking B7 happen as one step, and the second gate finds it taken
        lock_guard<mutex> hold(changing);
        if (!vehicles.at(spot).empty()) throw runtime_error(spot + " is taken");
        this_thread::sleep_for(100ms);                 // a pause, so that the two gates overlap
        vehicles.at(spot) = plate;
    }

    string release(const string& spot) {
        // NEW: the same lock, so no gate can be parking while a spot is being freed
        lock_guard<mutex> hold(changing);
        string plate = vehicles.at(spot);
        vehicles.at(spot).clear();
        return plate;
    }

private:
    explicit ParkingLot(const vector<string>& spots) {
        for (const auto& spot : spots) vehicles[spot];
    }

    map<string, string> vehicles;
    mutex changing;                                    // NEW: the lot's own lock, shared by park() and release()
};

void on_entry(const string& spot, const string& plate) {
    try {
        ParkingLot::get().park(spot, plate);
        cout << plate + " parked in " + spot + "\n";
    } catch (const runtime_error& e) {
        cout << plate + ": " + e.what() + "\n";
    }
}

void on_exit(const string& spot) {
    string plate = ParkingLot::get().release(spot);
    cout << plate + " left " + spot + "\n";
}


// ========== web_server.h : stands in for a library, not your code ==========
#include <functional>
#include <thread>
#include <vector>
using namespace std;

// plays the web server: gives each request its own thread
void serve(const vector<function<void()>>& requests) {
    vector<thread> threads;
    // emplace_back(request): starts a new thread that runs request, and adds it to the end of the list
    // like Python: t = Thread(target=request); t.start(); threads.append(t)
    for (const auto& request : requests) threads.emplace_back(request);
    for (auto& t : threads) t.join();                  // join(): wait here until that thread has finished
}


// ========== main.cpp : startup, runs once ==========
#include "parking_lot.h"
#include "web_server.h"

int main() {
    ParkingLot::spots_to_open = {"B7", "B8"};

    // gate_1 and gate_2 ask for B7 at the same time: either may win, but never both
    serve({
        [] { on_entry("B7", "KA-01"); },               // KA-01 parked in B7
        [] { on_entry("B7", "KA-02"); },               // KA-02: B7 is taken   <- or the other way round
    });

    serve({ [] { on_exit("B7"); } });                  // KA-01 left B7   <- whichever vehicle parked
}
```

<details>
<summary><b>Python:</b> the same problem, and the same fix</summary>

```python
# ========== settings.py : which spots exist ==========
spots_to_open = ["B7", "B8"]


# ========== parking_lot.py : the lot, and what a request does ==========
import time
from threading import Lock                         # NEW

from settings import spots_to_open


class ParkingLot:
    def __init__(self, spots):
        self._vehicles = {spot: None for spot in spots}
        self._changing = Lock()                    # NEW: the lot's own lock, shared by park() and release()

    # copy.copy(lot) calls this
    def __copy__(self):
        raise TypeError("the lot cannot be copied")

    # copy.deepcopy(lot) calls this
    def __deepcopy__(self, memo):
        raise TypeError("the lot cannot be copied")

    def park(self, spot, plate):
        with self._changing:                       # NEW: checking B7 and taking B7 happen as one step
            if self._vehicles[spot] is not None:
                raise RuntimeError(f"{spot} is taken")
            time.sleep(0.1)                        # a pause, so that the two gates overlap
            self._vehicles[spot] = plate

    def release(self, spot):
        with self._changing:                       # NEW: the same lock, so nobody parks while a spot is being freed
            plate = self._vehicles[spot]
            self._vehicles[spot] = None
            return plate


lot = ParkingLot(spots_to_open)


def on_entry(spot, plate):
    try:
        lot.park(spot, plate)
        print(f"{plate} parked in {spot}")
    except RuntimeError as e:
        print(f"{plate}: {e}")


def on_exit(spot):
    plate = lot.release(spot)
    print(f"{plate} left {spot}")


# ========== web_server.py : stands in for a library, not your code ==========
from threading import Thread


# plays the web server: gives each request its own thread
def serve(requests):
    threads = [Thread(target=request) for request in requests]
    for t in threads:
        t.start()
    for t in threads:
        t.join()                                   # wait here until that thread has finished


# ========== main.py : startup, runs once ==========
from parking_lot import on_entry, on_exit
from web_server import serve

if __name__ == "__main__":
    # gate_1 and gate_2 ask for B7 at the same time: either may win, but never both
    serve([
        lambda: on_entry("B7", "KA-01"),           # KA-01 parked in B7
        lambda: on_entry("B7", "KA-02"),           # KA-02: B7 is taken   <- or the other way round
    ])

    serve([lambda: on_exit("B7")])                 # KA-01 left B7   <- whichever vehicle parked
```

- The GIL does not help here either: `gate_2` can run between the check and the take of `gate_1`

</details>

- This is as good as a Singleton gets
- **Cleared:**
  - two gates can no longer sell B7 twice
- **Remaining:**
  - any function can change the lot, and nothing in its name or parameters tells you
    - a `print_bill("KA-01")` could free B7 inside, and you would only know by reading its body
    - all tests share the one lot: one test parks in B7, and the next test finds B7 taken
    - a test cannot give `on_exit` its own fresh lot, or a fake one: `on_exit` fetches the real one itself

### The way out: build it once, hand it over

- **the solution:** `main` calls `get()` once and hands the lot over
  - the entry and the exit are **given** the lot; they no longer fetch it
  - `get()` becomes private, and only `main` is let in, so nobody else can fetch it

```cpp
// ========== parking_lot.h : the lot, and what a request does ==========
#include <chrono>
#include <iostream>
#include <map>
#include <mutex>
#include <stdexcept>
#include <string>
#include <thread>
#include <vector>
using namespace std;

class ParkingLot {
public:
    static inline vector<string> spots_to_open;        // main sets this, before any request arrives

    ParkingLot(const ParkingLot&) = delete;
    ParkingLot& operator=(const ParkingLot&) = delete;

    void park(const string& spot, const string& plate) {
        lock_guard<mutex> hold(changing);
        if (!vehicles.at(spot).empty()) throw runtime_error(spot + " is taken");
        this_thread::sleep_for(100ms);                 // a pause, so that the two gates overlap
        vehicles.at(spot) = plate;
    }

    string release(const string& spot) {
        lock_guard<mutex> hold(changing);
        string plate = vehicles.at(spot);
        vehicles.at(spot).clear();
        return plate;
    }

private:
    // NEW: friend lets one named function use the private part of this class: here, the program's only main
    friend int main();

    // NEW place: get() is private now, so print_bill, or anything else but main, cannot call it
    static ParkingLot& get() {
        static ParkingLot lot(spots_to_open);
        return lot;
    }

    explicit ParkingLot(const vector<string>& spots) {
        for (const auto& spot : spots) vehicles[spot];
    }

    map<string, string> vehicles;
    mutex changing;
};

// NEW: on_entry now sits in a class that must be given the lot
class EntryDesk {
public:
    // NEW: the parameter says it uses the lot; ": lot(lot)" stores it, like self.lot = lot in Python
    explicit EntryDesk(ParkingLot& lot) : lot(lot) {}
    void on_entry(const string& spot, const string& plate) {
        try {
            lot.park(spot, plate);                     // NEW: the lot it was given, not ParkingLot::get()
            cout << plate + " parked in " + spot + "\n";
        } catch (const runtime_error& e) {
            cout << plate + ": " + e.what() + "\n";
        }
    }
private:
    ParkingLot& lot;                                   // NEW: the & means the same lot, not a copy
};

// NEW: the same change for on_exit
class ExitDesk {
public:
    explicit ExitDesk(ParkingLot& lot) : lot(lot) {}
    void on_exit(const string& spot) {
        string plate = lot.release(spot);
        cout << plate + " left " + spot + "\n";
    }
private:
    ParkingLot& lot;
};


// ========== web_server.h : stands in for a library, not your code ==========
#include <functional>
#include <thread>
#include <vector>
using namespace std;

// plays the web server: gives each request its own thread
void serve(const vector<function<void()>>& requests) {
    vector<thread> threads;
    // emplace_back(request): starts a new thread that runs request, and adds it to the end of the list
    // like Python: t = Thread(target=request); t.start(); threads.append(t)
    for (const auto& request : requests) threads.emplace_back(request);
    for (auto& t : threads) t.join();                  // join(): wait here until that thread has finished
}


// ========== main.cpp : startup, runs once ==========
#include "parking_lot.h"
#include "web_server.h"

int main() {
    ParkingLot::spots_to_open = {"B7", "B8"};

    ParkingLot& lot = ParkingLot::get();               // NEW: the only call to get(); the & means the same lot, not a copy
    EntryDesk entry(lot);                              // NEW: main hands it to the entry
    ExitDesk exit_desk(lot);                           // NEW: and the same one to the exit

    // gate_1 and gate_2 ask for B7 at the same time: either may win, but never both
    // NEW: [&] lets each request use entry and exit_desk, which belong to main
    serve({
        [&] { entry.on_entry("B7", "KA-01"); },        // KA-01 parked in B7
        [&] { entry.on_entry("B7", "KA-02"); },        // KA-02: B7 is taken   <- or the other way round
    });

    serve({ [&] { exit_desk.on_exit("B7"); } });       // KA-01 left B7   <- whichever vehicle parked
}
```

<details>
<summary><b>Python:</b> the same idea, kept by convention</summary>

```python
# ========== settings.py : which spots exist ==========
spots_to_open = ["B7", "B8"]


# ========== parking_lot.py : the lot, and what a request does ==========
import time
from threading import Lock


class ParkingLot:
    def __init__(self, spots):
        self._vehicles = {spot: None for spot in spots}
        self._changing = Lock()

    # copy.copy(lot) calls this
    def __copy__(self):
        raise TypeError("the lot cannot be copied")

    # copy.deepcopy(lot) calls this
    def __deepcopy__(self, memo):
        raise TypeError("the lot cannot be copied")

    def park(self, spot, plate):
        with self._changing:
            if self._vehicles[spot] is not None:
                raise RuntimeError(f"{spot} is taken")
            time.sleep(0.1)                        # a pause, so that the two gates overlap
            self._vehicles[spot] = plate

    def release(self, spot):
        with self._changing:
            plate = self._vehicles[spot]
            self._vehicles[spot] = None
            return plate


# GONE: the module-level lot, so no function can import it
# NEW: on_entry now sits in a class that must be given the lot
class EntryDesk:
    def __init__(self, lot):
        self._lot = lot

    def on_entry(self, spot, plate):
        try:
            self._lot.park(spot, plate)
            print(f"{plate} parked in {spot}")
        except RuntimeError as e:
            print(f"{plate}: {e}")


# NEW: the same change for on_exit
class ExitDesk:
    def __init__(self, lot):
        self._lot = lot

    def on_exit(self, spot):
        plate = self._lot.release(spot)
        print(f"{plate} left {spot}")


# ========== web_server.py : stands in for a library, not your code ==========
from threading import Thread


# plays the web server: gives each request its own thread
def serve(requests):
    threads = [Thread(target=request) for request in requests]
    for t in threads:
        t.start()
    for t in threads:
        t.join()                                   # wait here until that thread has finished


# ========== main.py : startup, runs once ==========
from parking_lot import EntryDesk, ExitDesk, ParkingLot
from settings import spots_to_open
from web_server import serve

if __name__ == "__main__":
    lot = ParkingLot(spots_to_open)                # NEW: main builds the lot
    entry = EntryDesk(lot)                         # NEW: main hands it to the entry
    exit_desk = ExitDesk(lot)                      # NEW: and the same one to the exit

    # gate_1 and gate_2 ask for B7 at the same time: either may win, but never both
    serve([
        lambda: entry.on_entry("B7", "KA-01"),     # KA-01 parked in B7
        lambda: entry.on_entry("B7", "KA-02"),     # KA-02: B7 is taken   <- or the other way round
    ])

    serve([lambda: exit_desk.on_exit("B7")])       # KA-01 left B7   <- whichever vehicle parked
```

- **There is no `friend` and no private constructor:** nothing stops other code from calling `ParkingLot(...)`
  - but that gives a separate, empty lot; no other file can import the real one, so `main.py` has to hand it over
- **Tests are easier than in C++:** each one can build its own fresh `ParkingLot`

</details>

- The lot is built **before** any request arrives, so the creation problems never come up
- **`friend int main();`** goes by the function's name and parameters, not by its file
  - a program has only one `main`, so there is no doubt which one is meant
  - a `main(int argc, char** argv)` does not match; the friend line must then say exactly that

| Rule | Who keeps it |
| :--- | :--- |
| there is only one lot | the compiler: private constructor, no copies |
| `EntryDesk` and `ExitDesk` must be given a lot | the compiler: `EntryDesk entry;` does not build |
| only `main` calls `get()` | the compiler: `get()` is private, and `main` is its only friend |

- **Cleared:**
  - a function can change the lot only if it was handed the lot, and its parameters or its class's constructor show that
- **Remaining:**
  - tests still share the one lot
    - a public constructor would give each test its own, but would also let any code build a second lot
- **Created:**
  - long constructor chains, as the lot is passed from object to object
    - five layers of pass-through means the layers are wrong

| Job | Singleton | Wiring (dependency injection) |
| :--- | :--- | :--- |
| Exactly one | the class enforces it | the class still enforces it |
| Reach it | `ParkingLot::get()` from anywhere | a constructor parameter; only `main` can call `get()` |
| Test it | state leaks between tests | the same: all tests share the one lot |

- **A limit both share:** "one" means one **per process**
  - two servers have two lots, and the truth must then sit in a shared database

<details>
<summary><b>The same climb in other languages</b></summary>

| Problem | Java | Go | C | Python |
| :--- | :--- | :--- | :--- | :--- |
| two threads build two | yes | yes | yes | yes |
| a half-built object is visible | yes; `volatile` fixes it | yes; `atomic.Pointer` | yes; C11 `_Atomic` | only if `__new__` stores the object before `__init__` runs |
| the simple form | a holder class | `sync.Once` | `pthread_once` | a module-level instance |
| a second object by another route | reflection, deserialising; an `enum` blocks both | code in the same package | anyone who can see the struct | calling the class again, `pickle` |

- **Eager creation** builds the object at load time, so the thread problems never arise
  - the cost: it is built even if nobody uses it
  - in C++, globals in different files have no fixed build order
- "One" can be narrower than a process
  - Java: one per class loader
  - Python: one per module name, so importing a file under two names makes two

</details>

### When a Singleton is still fine

| Ask | If yes |
| :--- | :--- |
| Is there a reason **outside the program** for one: a device handle, a process-wide registry? | Singleton can be right |
| Is the reason "everyone needs it"? | that is convenience: pass it in |
| Is it immutable, like an enum constant? | harmless |

- **Wiring does not remove factories**
  - an object made per call from runtime data still needs one: **inject the factory**, not the product
- A framework's "singleton" scope means one per container, enforced by the container

> **Tradeoff (the ledger entry):** Singleton costs hidden coupling, shared test state and a class that cannot be substituted; accepted only for a true one-per-process resource, and even then prefer one instance made by wiring.

> *"The lot has 30 floors, all with the same layout. Reading a single layout from the architect's file takes 400 ms. How do you get 30 separate floors without reading the file 30 times?"*

---

## 5. Prototype

- To run a snippet: save each part under its name in one folder, then `python3 main.py`

### First, read the file for every floor

- **the instinct:** each floor needs a layout, so read the file each time

```python
# ========== floor_layout.json : the architect's file ==========
{"A1": "regular", "A2": "ev"}


# ========== spots.py : the spots from Phase 2 ==========
from abc import ABC, abstractmethod

class Parkable(ABC):                             # interface: a vehicle can park here
    @abstractmethod
    def assign(self, vehicle): ...

class Chargeable(ABC):                           # interface: can charge a vehicle
    @abstractmethod
    def charge(self): ...

class RegularSpot(Parkable):
    def __init__(self): self.vehicle = None
    def assign(self, vehicle): self.vehicle = vehicle

class EvSpot(Parkable, Chargeable):              # holds any spot, and adds charging to it
    def __init__(self, inner: Parkable): self._inner = inner
    def assign(self, vehicle):
        self._inner.assign(vehicle)
        self.charge()
    def charge(self): print("charging")


# ========== floors.py : the floor, and how its layout is read ==========
import json
import time

from spots import EvSpot, RegularSpot

SPOTS = {"regular": RegularSpot, "ev": lambda: EvSpot(RegularSpot())}

def read_layout(path):
    print(f"reading {path}")
    time.sleep(0.4)                              # a real drawing is big and slow to read; this tiny one is not
    with open(path) as file:
        kinds = json.load(file)                  # {"A1": "regular", "A2": "ev"}
    return {spot_id: SPOTS[kind]() for spot_id, kind in kinds.items()}

class Floor:
    def __init__(self, name, spots):
        self.name = name
        self.spots = spots                       # spot id -> spot


# ========== main.py : build 30 floors ==========
import time

from floors import Floor, read_layout

start = time.time()
lot = [Floor(f"F{n}", read_layout("floor_layout.json"))     # reading floor_layout.json   <- printed 30 times
       for n in range(1, 31)]
print(f"{len(lot)} floors in {time.time() - start:.0f} s")  # 30 floors in 12 s
```

- **the problem left: the same file is read 30 times**
  - making a `Floor` is instant; reading the layout for it takes the 400 ms
  - all 30 reads give the same answer

### Read it once, copy the floor

- **the solution:** read the file for one floor, the **template**, and copy that floor in memory

```python
# ========== floor_layout.json : the architect's file ==========
{"A1": "regular", "A2": "ev"}


# ========== spots.py : the spots from Phase 2 ==========
from abc import ABC, abstractmethod

class Parkable(ABC):                             # interface: a vehicle can park here
    @abstractmethod
    def assign(self, vehicle): ...

class Chargeable(ABC):                           # interface: can charge a vehicle
    @abstractmethod
    def charge(self): ...

class RegularSpot(Parkable):
    def __init__(self): self.vehicle = None
    def assign(self, vehicle): self.vehicle = vehicle

class EvSpot(Parkable, Chargeable):              # holds any spot, and adds charging to it
    def __init__(self, inner: Parkable): self._inner = inner
    def assign(self, vehicle):
        self._inner.assign(vehicle)
        self.charge()
    def charge(self): print("charging")


# ========== floors.py : the floor, and how its layout is read ==========
import copy
import json
import time

from spots import EvSpot, RegularSpot

SPOTS = {"regular": RegularSpot, "ev": lambda: EvSpot(RegularSpot())}

def read_layout(path):
    print(f"reading {path}")
    time.sleep(0.4)                              # a real drawing is big and slow to read; this tiny one is not
    with open(path) as file:
        kinds = json.load(file)                  # {"A1": "regular", "A2": "ev"}
    return {spot_id: SPOTS[kind]() for spot_id, kind in kinds.items()}

class Floor:
    def __init__(self, name, spots):
        self.name = name
        self.spots = spots                       # spot id -> spot

def copy_floor(template, name):                  # NEW: copies a floor that is already in memory
    floor = copy.copy(template)                  # shallow: a new Floor, but the same spots dict
    floor.name = name
    return floor


# ========== main.py : build 30 floors ==========
import time

from floors import Floor, copy_floor, read_layout

start = time.time()
template = Floor("template", read_layout("floor_layout.json"))   # NEW: reading floor_layout.json   <- printed once
lot = [copy_floor(template, f"F{n}") for n in range(1, 31)]      # NEW: 30 copies, no reading
print(f"{len(lot)} floors in {time.time() - start:.1f} s")       # 30 floors in 0.4 s

first, second = lot[0], lot[1]
first.spots.pop("A1")                            # close A1 on the first floor only
print("A1" in second.spots)                      # False   <- the second floor lost it too
```

- <a id="problem-shallow-copy"></a>**the problem left: the copies share their spots**
  - `copy.copy` copies only the `Floor` itself: all 30 floors point to the **same** `spots` dict
  - so closing A1 on the first floor closes it on all 30
  - this is easy to miss: print the floors and you see F1, F2, F3..., so they look like separate floors

### Copy everything the floor holds

- **the solution:** `copy.deepcopy`, which also copies the dict and the spots in it

```python
# ========== floor_layout.json : the architect's file ==========
{"A1": "regular", "A2": "ev"}


# ========== spots.py : the spots from Phase 2 ==========
from abc import ABC, abstractmethod

class Parkable(ABC):                             # interface: a vehicle can park here
    @abstractmethod
    def assign(self, vehicle): ...

class Chargeable(ABC):                           # interface: can charge a vehicle
    @abstractmethod
    def charge(self): ...

class RegularSpot(Parkable):
    def __init__(self): self.vehicle = None
    def assign(self, vehicle): self.vehicle = vehicle

class EvSpot(Parkable, Chargeable):              # holds any spot, and adds charging to it
    def __init__(self, inner: Parkable): self._inner = inner
    def assign(self, vehicle):
        self._inner.assign(vehicle)
        self.charge()
    def charge(self): print("charging")


# ========== floors.py : the floor, and how its layout is read ==========
import copy
import json
import time

from spots import EvSpot, RegularSpot

SPOTS = {"regular": RegularSpot, "ev": lambda: EvSpot(RegularSpot())}

def read_layout(path):
    print(f"reading {path}")
    time.sleep(0.4)                              # a real drawing is big and slow to read; this tiny one is not
    with open(path) as file:
        kinds = json.load(file)                  # {"A1": "regular", "A2": "ev"}
    return {spot_id: SPOTS[kind]() for spot_id, kind in kinds.items()}

class Floor:
    def __init__(self, name, spots):
        self.name = name
        self.spots = spots                       # spot id -> spot

# GONE: copy_floor
class FloorTemplates:                            # NEW: keeps one template per kind of floor (GoF's "prototype manager")
    def __init__(self): self._templates = {}

    def register(self, key, floor):              # keeps its own copy, so nobody can change the template later
        self._templates[key] = copy.deepcopy(floor)

    def create(self, key, name):
        floor = copy.deepcopy(self._templates[key])   # NEW: deep: a new Floor, with its own dict and its own spots
        floor.name = name
        return floor


# ========== main.py : build 30 floors ==========
import time

from floors import Floor, FloorTemplates, read_layout

start = time.time()
floors = FloorTemplates()
floors.register("standard", Floor("template", read_layout("floor_layout.json")))   # reading floor_layout.json   <- printed once
lot = [floors.create("standard", f"F{n}") for n in range(1, 31)]                   # 30 copies, no reading
print(f"{len(lot)} floors in {time.time() - start:.1f} s")                         # 30 floors in 0.4 s

first, second = lot[0], lot[1]
first.spots.pop("A1")                            # close A1 on the first floor only
print("A1" in second.spots)                      # True   <- the second floor kept its own
```

- **Why it is called a prototype:** the word means "first form", the original that others are copied from
  - here it is the registered `Floor` **object**, not the `Floor` class: F1 to F30 are copies of it, and only the name differs
  - it is not a rough trial version, as in everyday use: it is a complete floor, with its full layout
- **the new problem: the store knows what is inside a floor**
  - `create(key, name)` sets `floor.name` itself, so `FloorTemplates` is coupled to `Floor`
  - give floors a `level`, and `FloorTemplates` has to change too, though it only stores templates
  - it can store nothing but floors: templates of signs would need a second class

### Let the floor copy itself

- **the solution:** the floor gets a `clone()`, and the store only calls it

```python
# ========== floor_layout.json : the architect's file ==========
{"A1": "regular", "A2": "ev"}


# ========== spots.py : the spots from Phase 2 ==========
from abc import ABC, abstractmethod

class Parkable(ABC):                             # interface: a vehicle can park here
    @abstractmethod
    def assign(self, vehicle): ...

class Chargeable(ABC):                           # interface: can charge a vehicle
    @abstractmethod
    def charge(self): ...

class RegularSpot(Parkable):
    def __init__(self): self.vehicle = None
    def assign(self, vehicle): self.vehicle = vehicle

class EvSpot(Parkable, Chargeable):              # holds any spot, and adds charging to it
    def __init__(self, inner: Parkable): self._inner = inner
    def assign(self, vehicle):
        self._inner.assign(vehicle)
        self.charge()
    def charge(self): print("charging")


# ========== floors.py : the floor, and how its layout is read ==========
import copy
import json
import time

from spots import EvSpot, RegularSpot

SPOTS = {"regular": RegularSpot, "ev": lambda: EvSpot(RegularSpot())}

def read_layout(path):
    print(f"reading {path}")
    time.sleep(0.4)                              # a real drawing is big and slow to read; this tiny one is not
    with open(path) as file:
        kinds = json.load(file)                  # {"A1": "regular", "A2": "ev"}
    return {spot_id: SPOTS[kind]() for spot_id, kind in kinds.items()}

class Floor:
    def __init__(self, name, spots):
        self.name = name
        self.spots = spots                       # spot id -> spot

    def clone(self, name):                       # NEW: the floor copies itself: it knows what a copy has to change
        floor = copy.deepcopy(self)
        floor.name = name
        return floor

class Templates:                                 # NEW name: it knows nothing about floors now
    def __init__(self): self._templates = {}

    def register(self, key, template):           # keeps its own copy, so nobody can change the template later
        self._templates[key] = copy.deepcopy(template)

    def create(self, key, **details):            # NEW: passes the details on, without looking at them
        return self._templates[key].clone(**details)


# ========== main.py : build 30 floors ==========
import time

from floors import Floor, Templates, read_layout

start = time.time()
floors = Templates()
floors.register("standard", Floor("template", read_layout("floor_layout.json")))   # reading floor_layout.json   <- printed once
lot = [floors.create("standard", name=f"F{n}") for n in range(1, 31)]              # NEW: name= goes on to Floor.clone
print(f"{len(lot)} floors in {time.time() - start:.1f} s")                         # 30 floors in 0.4 s

first, second = lot[0], lot[1]
first.spots.pop("A1")                            # close A1 on the first floor only
print("A1" in second.spots)                      # True   <- the second floor kept its own
```

- Give floors a `level` now, and only `Floor` changes
- To store templates of signs, give `Sign` a `clone()`; `Templates` stays as it is
- **Does adding `clone()` to `Floor` violate [OCP](../../01-solid-principles/README.md#2-o--openclosed-principle-ocp)? No:**
  - **no working code is edited:** `clone()` sits beside `__init__`, which does not change by a line
    - "the old behaviour stays the same" is not enough: a new `elif` in `fee()` keeps the old rates too, but it edits a working method, so every rate must be tested again
  - **it happens once:** 30 floors or 300, `clone()` is not touched again
    - a `to_sms()`, then a `to_pdf()`, then a `to_html()` would reopen `Floor` for every new format; that belongs in a class per format

**Definition.** Make a new object by **copying a configured one** instead of building it from scratch.

### When to reach for it

| Ask | If yes |
| :--- | :--- |
| Is construction expensive (parse, load, query)? | Prototype can pay off |
| Are the "types" **data** at runtime, such as layouts a user saved? | Prototype |
| Is the object immutable? | share one; no copying needed |
| Is construction cheap? | call the constructor |

### Rules people get wrong

- **The value is skipping expensive construction,** not that copying is neat
- **Shallow or deep decides correctness**
- `deepcopy` copies everything it reaches: a held lock raises, a held service gets duplicated
- A hand-written copy method needs a line for every new mutable field; forget one and it is shared again

<details>
<summary><b>Java and Go</b></summary>

- **Java:** prefer a copy constructor over `Cloneable`
  - `super.clone()` is shallow, and deep-cloning a `final` field will not compile
  - a copy constructor builds the **declared** type; if copies must keep their subclass, add an overridable `copy()` ([OOP](../../00-oop-foundations/README.md#8-equals-hashcode-and-clone))
  - `ArrayList.clone()` is shallow
- **Go:** `b := a` copies the struct, but a slice field still points at the same array

</details>

> **Tradeoff (the ledger entry):** Prototype costs a copying discipline that must be revisited whenever a field is added; accepted only when construction is the expensive part and the objects are mutable.

---

## Conclusion: which one do I need?

**Creational patterns are about construction.** Each moves one decision out of the code that only uses the object.

| Signal in the code | Reach for | Decision it isolates | Not this, because |
| :--- | :--- | :--- | :--- |
| the same `if` on a type, copied around | [simple factory](#simple-factory) (not GoF) | which class, from data | Factory Method: no subclass chooses |
| fixed steps around one "make it" step | [Factory Method](#problem-kind-aware) | which class, from the subclass | a type flag passed into the steps |
| parts that must match | [Abstract Factory](#problem-mixed-family) | which family | independent config flags |
| swappable arguments, cross-field rules | [keyword arguments](#problem-swapped-arguments) | how it is assembled | a long positional constructor |
| settings arrive one at a time | [fluent builder](#problem-all-at-once) | when it becomes usable | filling in a live object |
| same content, different forms | [GoF Builder](#problem-same-layout) | what the steps produce | one function per output |
| must exist [only once](#problem-two-copies) | one instance, passed in | how many | a global access point |
| expensive setup, mutable, an example exists | [Prototype](#problem-shallow-copy) | what gets copied | rebuilding; shallow copy |

- **Applying all five is the failure.** Most code needs one or two

<details>
<summary><b>Often called "creational", but not GoF</b></summary>

| Name | What it is |
| :--- | :--- |
| simple factory | one function with an `if` or a table |
| static factory method | a named constructor: `dict.fromkeys`, Java's `List.of` |
| dependency injection | pass collaborators in |
| lazy initialisation | build on first use |
| object pool | reuse expensive instances |
| multiton | one instance per key, with a singleton's costs |

</details>

---

## Worked example: the parking lot spine

Phase 2's final code, with this module's lessons applied. Each is marked with `# >>>`.

- **Entry is one call**, `entry.enter(...)`: take the spot, let the lane admit the vehicle, issue the ticket
  - if the lane refuses, the spot is given back
- **Exit is one call**, `weekday.leave(...)`: find the visit, free the spot, work out the charges, send the bill
  - whether to bill charging comes from the spot, so no caller can forget to say it

| Lesson | Applied here | Verdict |
| :--- | :--- | :--- |
| Simple factory | none for vehicles: each lane already knows its kind | **declined** |
| Factory Method | `CarLane`, `BikeLane`, `TruckLane` build their own vehicle | **used**: each lane has its own equipment and vehicle |
| Abstract Factory | `Ticketing` is handed over whole, and now also supplies the bill's builder | **used**: a paperless lot can neither scan a slip nor print a bill |
| GoF Builder | `write_bill` with `SlipBuilder` or `SmsBuilder` | **used**: the same charges, in two forms |
| Keyword arguments | `ExitDesk` takes two `PricingRule`s | **used**: they cannot trade places |
| Fluent builder | none: no settings arrive one at a time | **declined** |
| Singleton | `main` builds one `ParkingLot` and hands it to both desks | **declined**, but two of its lessons stay: no copies, and a lock around the lot's own work |
| Prototype | `Floor.clone()` and `Templates` | **used**: the layout file is read once for all floors |

<details>
<summary><b>The final code</b></summary>

- To run it: save each part under its name in one folder, then `python3 main.py`
- Phase 2's `ExitGate` became `ExitDesk`; its `admit_all` is left out, because no fleet arrives here

```python
# ========== floor_layout.json : the architect's file ==========
{"A1": "regular", "A2": "ev"}


# ========== pricing.py : what parking and charging cost ==========
from abc import ABC, abstractmethod

class PricingRule(ABC):
    @abstractmethod
    def fee(self, hours): ...
    @abstractmethod
    def detail(self, hours): ...                 # how the fee was worked out, for the bill

class Hourly(PricingRule):
    def __init__(self, rate): self.rate = rate
    def fee(self, hours): return hours * self.rate
    def detail(self, hours): return f"{hours} h x Rs {self.rate}"

class Flat(PricingRule):
    def __init__(self, price): self.price = price
    def fee(self, hours): return self.price
    def detail(self, hours): return "flat rate"

class Charging(PricingRule):
    def __init__(self, kw, per_kwh): self.per_hour = kw * per_kwh
    def fee(self, hours): return hours * self.per_hour
    def detail(self, hours): return f"{hours} h x Rs {self.per_hour}"


# ========== spots.py : the spots from Phase 2 ==========
from abc import ABC, abstractmethod

class Parkable(ABC):                             # interface: a vehicle can park here
    @abstractmethod
    def assign(self, vehicle): ...
    @abstractmethod
    def vacate(self): ...

class Chargeable(ABC):                           # interface: can charge a vehicle
    @abstractmethod
    def charge(self): ...

class RegularSpot(Parkable):
    def __init__(self): self.vehicle = None
    def assign(self, vehicle): self.vehicle = vehicle
    def vacate(self): self.vehicle = None

class EvSpot(Parkable, Chargeable):              # holds any spot, and adds charging to it
    def __init__(self, inner: Parkable): self._inner = inner
    def assign(self, vehicle):
        self._inner.assign(vehicle)
        self.charge()
    def vacate(self): self._inner.vacate()
    def charge(self): print("charging")


# ========== floors.py : the floor, and how its layout is read ==========
import copy
import json
import time

from spots import EvSpot, RegularSpot

SPOTS = {"regular": RegularSpot, "ev": lambda: EvSpot(RegularSpot())}

def read_layout(path):
    time.sleep(0.4)                              # a real drawing is big and slow to read; this tiny one is not
    with open(path) as file:
        kinds = json.load(file)                  # {"A1": "regular", "A2": "ev"}
    return {spot_id: SPOTS[kind]() for spot_id, kind in kinds.items()}

# >>> PROTOTYPE: the file is read for one floor; every other floor is a clone of it
class Floor:
    def __init__(self, name, spots):
        self.name = name
        self.spots = spots                       # spot id -> spot

    def clone(self, name):                       # the floor knows what a copy has to change
        floor = copy.deepcopy(self)
        floor.name = name
        return floor

class Templates:                                 # knows nothing about floors
    def __init__(self): self._templates = {}
    def register(self, key, template): self._templates[key] = copy.deepcopy(template)
    def create(self, key, **details): return self._templates[key].clone(**details)


# ========== parking_lot.py : who is parked where ==========
from threading import Lock

# >>> SINGLETON DECLINED: no get(); main builds one lot and hands it over
# >>> two of its lessons stay: no copies, and a lock around the lot's own work
class ParkingLot:
    def __init__(self, floors):
        self._spots = {f"{floor.name}-{spot_id}": spot
                       for floor in floors for spot_id, spot in floor.spots.items()}
        self._taken = set()
        self._changing = Lock()

    def __copy__(self): raise TypeError("the lot cannot be copied")
    def __deepcopy__(self, memo): raise TypeError("the lot cannot be copied")

    def take(self, spot_id):
        with self._changing:                     # checking and taking happen as one step
            if spot_id in self._taken:
                raise ValueError(f"{spot_id} is taken")
            spot = self._spots[spot_id]
            self._taken.add(spot_id)
            return spot

    def free(self, spot_id):
        with self._changing:
            spot = self._spots[spot_id]
            spot.vacate()
            self._taken.remove(spot_id)
            return spot


# ========== gates.py : the entry gates from Phase 2 ==========
from threading import Lock
from typing import Protocol

from spots import Parkable

class Admitting(Protocol):
    def admit(self, spot: Parkable, vehicle): ...

class EntryGate:
    def admit(self, spot: Parkable, vehicle): spot.assign(vehicle)

class CountingGate:                              # holds any gate, and counts what passes through it
    def __init__(self, inner: Admitting):
        self._inner = inner
        self._entries = 0
        self._counting = Lock()

    @property
    def entries(self): return self._entries

    def admit(self, spot, vehicle):
        with self._counting: self._entries += 1
        self._inner.admit(spot, vehicle)


# ========== lanes.py : one class per kind of lane ==========
from abc import ABC, abstractmethod

from gates import Admitting

class Vehicle:
    def __init__(self, plate): self.plate = plate

class Car(Vehicle): pass
class Bike(Vehicle): pass
class Truck(Vehicle): pass

class Weighbridge:
    def tonnes(self, plate): return 15 if plate == "KA-99" else 9    # stands for the hardware

# >>> FACTORY METHOD: admit is written once; each lane lets in and builds its own
class EntryLane(ABC):
    def __init__(self, gate: Admitting):
        self.gate = gate

    def admit(self, spot, plate):
        if not plate: raise ValueError("no plate")
        self.let_in(plate)
        vehicle = self.create_vehicle(plate)
        self.gate.admit(spot, vehicle)
        return vehicle

    @abstractmethod
    def let_in(self, plate): ...                 # this lane's equipment

    @abstractmethod
    def create_vehicle(self, plate): ...         # the factory method

class CarLane(EntryLane):
    def let_in(self, plate): print("barrier lifts")
    def create_vehicle(self, plate): return Car(plate)

class BikeLane(EntryLane):
    def let_in(self, plate): print("side gate opens")
    def create_vehicle(self, plate): return Bike(plate)

class TruckLane(EntryLane):
    def __init__(self, gate: Admitting, weighbridge):
        super().__init__(gate)
        self.weighbridge = weighbridge
    def let_in(self, plate):
        if self.weighbridge.tonnes(plate) > 12: raise ValueError(f"{plate} is too heavy")
    def create_vehicle(self, plate): return Truck(plate)


# ========== bills.py : what a bill says, and how each form words it ==========
from abc import ABC, abstractmethod

class Bill:
    def __init__(self, visit, end, parking, charging=None):      # two PricingRules; no charging on a regular spot
        hours = end - visit.start
        self.plate, self.start, self.end = visit.plate, visit.start, end
        self.parking = (parking.detail(hours), parking.fee(hours))
        self.charging = (charging.detail(hours), charging.fee(hours)) if charging else None
        self.total = self.parking[1] + (self.charging[1] if self.charging else 0)

# >>> BUILDER: write_bill decides which lines a bill has; each builder decides how they read
class BillBuilder(ABC):
    @abstractmethod
    def visit(self, bill): ...
    @abstractmethod
    def parking(self, detail, amount): ...
    @abstractmethod
    def charging(self, detail, amount): ...
    @abstractmethod
    def total(self, amount): ...
    @abstractmethod
    def proof(self, key): ...

class SlipBuilder(BillBuilder):
    def __init__(self): self.lines = []
    def visit(self, bill): self.lines += [bill.plate, f"{bill.start}:00 to {bill.end}:00"]
    def parking(self, detail, amount): self.lines.append(f"Parking   {detail} = Rs {amount}")
    def charging(self, detail, amount): self.lines.append(f"Charging  {detail} = Rs {amount}")
    def total(self, amount): self.lines.append(f"TOTAL Rs {amount}")
    def proof(self, key): self.lines.append(f"[barcode {key}]")
    def result(self): return "\n".join(self.lines)

class SmsBuilder(BillBuilder):
    def __init__(self): self.parts = []
    def visit(self, bill): self.parts.append(f"{bill.plate} {bill.start}:00-{bill.end}:00")
    def parking(self, detail, amount): self.parts.append(f"Parking {detail} = Rs {amount}")
    def charging(self, detail, amount): self.parts.append(f"Charging {detail} = Rs {amount}")
    def total(self, amount): self.parts.append(f"Total Rs {amount}")
    def proof(self, key): self.parts.append(f"lot.example/r/{key}")
    def result(self): return "; ".join(self.parts)

def write_bill(builder, bill, key):              # the director
    builder.visit(bill)
    builder.parking(*bill.parking)
    if bill.charging: builder.charging(*bill.charging)
    builder.total(bill.total)
    builder.proof(key)
    return builder.result()


# ========== ticketing.py : paper or paperless ==========
from abc import ABC, abstractmethod
from dataclasses import dataclass
from threading import Lock

from bills import SlipBuilder, SmsBuilder

@dataclass(frozen=True)
class Visit:                                     # what entry records, and exit needs back
    plate: str
    spot_id: str
    start: int

class Slips:                                     # paper's records, shared by its printers and scanners
    def __init__(self):
        self._visits = {}
        self._printed = 0
        self._changing = Lock()

    def add(self, visit):
        with self._changing:                     # two gates can never print the same barcode
            self._printed += 1
            barcode = f"BAR-{self._printed}"
            self._visits[barcode] = visit
            return barcode

    def remove(self, barcode):                   # a slip works once
        with self._changing: return self._visits.pop(barcode)

class SlipPrinter:                               # paper, at entry
    def __init__(self, slips): self.slips = slips
    def issue(self, visit): return self.slips.add(visit)

class SlipFormatter:                             # paper, at entry
    def message(self, key): return f"printed slip, barcode {key}"

class BarcodeScanner:                            # paper, at exit
    def __init__(self, slips): self.slips = slips
    def read(self, barcode): return self.slips.remove(barcode)

class PlateRecorder:                             # paperless, at entry
    def __init__(self, visits): self.visits = visits
    def issue(self, visit):
        self.visits[visit.plate] = visit
        return visit.plate

class SmsFormatter:                              # paperless, at entry
    def message(self, key): return f"SMS, {key} entered"

class PlateCamera:                               # paperless, at exit
    def __init__(self, visits): self.visits = visits
    def read(self, plate): return self.visits.pop(plate)

# >>> ABSTRACT FACTORY: one system hands out parts that match, now including the bill's form
class Ticketing(ABC):
    @abstractmethod
    def issuer(self): ...                        # records the entry
    @abstractmethod
    def formatter(self): ...                     # words what the driver gets at entry
    @abstractmethod
    def reader(self): ...                        # finds the record at exit
    @abstractmethod
    def bill_builder(self): ...                  # words the bill at exit; a new one per bill

class PaperTicketing(Ticketing):
    def __init__(self): self._slips = Slips()
    def issuer(self): return SlipPrinter(self._slips)
    def formatter(self): return SlipFormatter()
    def reader(self): return BarcodeScanner(self._slips)
    def bill_builder(self): return SlipBuilder()

class PaperlessTicketing(Ticketing):
    def __init__(self): self._visits = {}
    def issuer(self): return PlateRecorder(self._visits)
    def formatter(self): return SmsFormatter()
    def reader(self): return PlateCamera(self._visits)
    def bill_builder(self): return SmsBuilder()


# ========== desks.py : one call to enter, one call to leave ==========
from typing import Protocol

from bills import Bill, write_bill
from parking_lot import ParkingLot
from pricing import PricingRule
from spots import Chargeable
from ticketing import Ticketing, Visit

class Notifier(Protocol):
    def notify(self, driver, message): ...

class ConsoleNotifier:                           # stands for the printer or the phone
    def notify(self, driver, message): print(f"to {driver}:\n{message}")

# >>> SINGLETON'S WAY OUT: both desks are handed the lot; neither fetches it
# >>> ABSTRACT FACTORY: and both are handed the whole system, never its loose parts
class EntryDesk:
    def __init__(self, lot: ParkingLot, ticketing: Ticketing, notifier: Notifier):
        self._lot = lot
        self._issuer = ticketing.issuer()
        self._formatter = ticketing.formatter()
        self._notifier = notifier

    def enter(self, lane, spot_id, plate, hour):
        spot = self._lot.take(spot_id)
        try:
            lane.admit(spot, plate)
        except ValueError:
            self._lot.free(spot_id)              # the lane refused it, so the spot goes back
            raise
        key = self._issuer.issue(Visit(plate, spot_id, hour))
        self._notifier.notify(plate, self._formatter.message(key))
        return key

class ExitDesk:                                  # Phase 2's ExitGate, now handed the lot and the ticketing
    # >>> BUILDER'S OTHER LESSON: keyword-only, so the two PricingRules cannot trade places
    def __init__(self, *, lot: ParkingLot, ticketing: Ticketing,
                 parking: PricingRule, charging: PricingRule, notifier: Notifier):
        self._lot = lot
        self._ticketing = ticketing
        self._reader = ticketing.reader()
        self._parking = parking
        self._charging = charging
        self._notifier = notifier

    def leave(self, shown, hour):                # shown: a barcode, or the plate
        visit = self._reader.read(shown)
        spot = self._lot.free(visit.spot_id)
        charging = self._charging if isinstance(spot, Chargeable) else None    # the spot says it, not the caller
        bill = Bill(visit, hour, self._parking, charging)
        self._notifier.notify(visit.plate, write_bill(self._ticketing.bill_builder(), bill, shown))
        return bill.total


# ========== main.py : builds everything once, and hands it over ==========
from desks import ConsoleNotifier, EntryDesk, ExitDesk
from floors import Floor, Templates, read_layout
from gates import CountingGate, EntryGate
from lanes import BikeLane, CarLane, TruckLane, Weighbridge
from parking_lot import ParkingLot
from pricing import Charging, Flat, Hourly
from ticketing import PaperTicketing

if __name__ == "__main__":
    templates = Templates()
    templates.register("standard", Floor("template", read_layout("floor_layout.json")))    # the only read
    lot = ParkingLot([templates.create("standard", name=f"F{n}") for n in (1, 2)])         # the only lot

    ticketing = PaperTicketing()                 # the one choice; PaperlessTicketing() changes slip, reader and bill together
    notifier = ConsoleNotifier()
    power = Charging(kw=5, per_kwh=10)

    entry = EntryDesk(lot, ticketing, notifier)
    weekday = ExitDesk(lot=lot, ticketing=ticketing, parking=Hourly(20), charging=power, notifier=notifier)
    weekend = ExitDesk(lot=lot, ticketing=ticketing, parking=Flat(100), charging=power, notifier=notifier)

    gate_1 = CountingGate(EntryGate())
    gate_2 = CountingGate(EntryGate())
    car_lane = CarLane(gate_1)
    bike_lane = BikeLane(gate_1)
    truck_lane = TruckLane(gate_2, Weighbridge())

    first = entry.enter(car_lane, "F1-A1", "KA-01", hour=10)     # a regular spot
    weekday.leave(first, hour=13)                                # Rs 60

    second = entry.enter(car_lane, "F1-A2", "KA-02", hour=10)    # an EV spot
    weekend.leave(second, hour=13)                               # Rs 250: nobody had to say it was charging

    try:
        entry.enter(truck_lane, "F2-A1", "KA-99", hour=14)       # 15 tonnes
    except ValueError as e:
        print(e)                                                 # KA-99 is too heavy

    entry.enter(bike_lane, "F2-A1", "KA-11", hour=14)            # so F2-A1 is still free for the bike

    try:
        entry.enter(car_lane, "F2-A1", "KA-03", hour=15)
    except ValueError as e:
        print(e)                                                 # F2-A1 is taken

    print(gate_1.entries + gate_2.entries)                       # 3: the refused truck and car are not counted
```

**Output:**

```text
barrier lifts
to KA-01:
printed slip, barcode BAR-1
to KA-01:
KA-01
10:00 to 13:00
Parking   3 h x Rs 20 = Rs 60
TOTAL Rs 60
[barcode BAR-1]
barrier lifts
charging
to KA-02:
printed slip, barcode BAR-2
to KA-02:
KA-02
10:00 to 13:00
Parking   flat rate = Rs 100
Charging  3 h x Rs 50 = Rs 150
TOTAL Rs 250
[barcode BAR-2]
KA-99 is too heavy
side gate opens
to KA-11:
printed slip, barcode BAR-3
F2-A1 is taken
3
```

</details>

### The repo's [parking_lot/](../../01-solid-principles/parking_lot/)

| Pattern | What is there | Verdict |
| :--- | :--- | :--- |
| simple factory | `VehicleFactory.create_vehicle`, an `if/elif` | keep: the type arrives as data |
| Abstract Factory | none; one ticketing system | adopt when a second system, such as paperless, arrives |
| Builder | `main.py` builds slots with a list comprehension | adopt once configuration has rules |
| Prototype | one floor, built by hand | adopt only if loading a layout is expensive |
| Singleton | none: `ParkingLot(floors, strategy)` takes everything in | keep it that way |

---

## Design exercise

> *Paper-based. Think, then write.*

**Task.** The lot becomes a platform for many cities. Five requirements arrive in one meeting:

- **(a)** each city has its own plate format, tariff and receipt layout; a Pune desk must never print a Berlin receipt
- **(b)** a lot has 12 settings (3 required), edited by ops in a file; impossible combinations must fail at load, **not at 2 a.m.**
- **(c)** every city starts from one of three floor layouts; computing one takes 400 ms and a city has 30 floors
- **(d)** a metrics client wraps one TCP connection; the team lead says "just make it a Singleton"
- **(e)** truck, bike and EV lanes differ only in what they build from a sensor reading; validating, auditing and ticketing are shared

1. For each of (a) to (e), name **one pattern (or "none")** and **one alternative you rejected, with the reason**
2. For (a): a holiday calendar must now match the region too. What does that cost, and where?
3. For (d): write a one-paragraph ADR. What breaks in tests, and who owns "exactly one"?
4. For (e): Factory Method or a table of classes? State the condition under which you would switch
5. For (c): what must the copy include, and what goes wrong if a layout later gains a mutable field?

<details>
<summary>Check your answers after writing them</summary>

- (a) Abstract Factory; rejected: independent flags. A new product kind edits the interface and every region
- (b) keyword arguments or a fluent builder, validated once; rejected: a 12-argument positional constructor
- (c) Prototype, copying on register and on create; rejected: rebuilding 30 times
- (d) one instance made at wiring and passed in behind an interface; rejected: a classic Singleton
- (e) Factory Method **if** each lane is its own subclass; a table if the lane is chosen by a value read at runtime

</details>

**Why this exercise matters.** In an interview, naming the pattern is the easy half. The marks are in saying **why not the neighbour**.

---

## Runnable demos

Java and Python programs, one folder per topic, with a before, an after and self-checks. **They predate this rewrite**, so their class names and scenarios differ from the notes.

| Topic | Java | Python |
| :--- | :--- | :--- |
| Factory Method | [01](java/01_factory_method/Main.java) | [01](python/01_factory_method/main.py), [per-kind rules](python/01_factory_method/per_kind_rules.py), [registry](python/01_factory_method/admitting_factory.py) |
| Abstract Factory | [02](java/02_abstract_factory/Main.java), [fiscal note](java/02_abstract_factory/FiscalInvoice.java) | [02](python/02_abstract_factory/main.py), [fiscal note](python/02_abstract_factory/fiscal_invoice.py) |
| Builder | [03](java/03_builder/Main.java) | [03](python/03_builder/main.py) |
| Singleton | [04](java/04_singleton/Main.java) | [04](python/04_singleton/main.py) |
| Prototype | [05](java/05_prototype/Main.java) | [05](python/05_prototype/main.py) |
| Wiring instead of Singleton | [06](java/06_di_replaces_singleton/Main.java) | [06](python/06_di_replaces_singleton/main.py) |
| Patterns in the standard library | [07](java/07_jdk_tour/Main.java) | [07](python/07_jdk_tour/main.py) |
| Wiring the lot | [08](java/08_parking_wiring/Main.java) | [08](python/08_parking_wiring/main.py) |

- Java 16 or newer: `javac -Xlint:all -d out Main.java && java -cp out Main`
- Python 3.12 or newer: `python3 main.py`

---

## Sources

Recorded for orientation. **These were not fetched** (see Verification note).

- Gamma, Helm, Johnson, Vlissides, *Design Patterns* (1994): the five creational patterns
- Freeman and Robson, *Head First Design Patterns* (2nd ed.)
- Bloch, *Effective Java* (3rd ed.): static factories, builders, singletons, dependency injection, `clone`. Item numbers are left out because they were never checked against the book
- Goetz, *Java Concurrency in Practice*: safe initialisation and double-checked locking
- Videos and portals: see the resources under [Phase 3](../../../README.md#phase-3-gang-of-four-gof-design-patterns)

---

**Verification note:** Status **🟡 written**. Rewritten along the chain of needs, continuing Phase 2's parking lot. The Python snippets in these notes were run. The C++ in section 4 was compiled and run (Apple clang 17), and its Python versions were run (CPython 3.13), with pauses added to force the overlaps; the half-built lot was not reproduced, because no working race detector was available. No sources were fetched and no memory-less verifier rounds were run. Claims about Java, Go and C++ behaviour are carried over from the previous version and were not re-run. The demos are unchanged.

**Previous module:** [Phase 2 — Composition over Inheritance](../../02-composition-over-inheritance/README.md)
**Next module:** [GoF Structural Patterns](../02-structural/README.md)
