# Parking Lot — Thought Tree (with LLD-tool retrieval)

🔙 [Back to LLD Problem Solutions](./README.md) · [Back to the tool catalog](../tool-catalog.md)

> **Problem (verbatim, thin)**: "Design a parking lot."

---

## Seed — observe, don't abstract

> "Before a single class, what *does* a parking lot do? A vehicle drives in, I find it a free spot, hand the driver a ticket stamped with the entry time. Later the driver returns, pays for the duration, and the spot becomes free again. So the verbs are **park** (find spot → assign → ticket) and **unpark** (pay → free spot). And the central object is the **spot** — a finite, *stateful* resource that cycles `free → occupied → free`. Nothing else is given."

Two things to hold: **park** and **unpark** are the verbs, and the **spot** is the stateful resource.

---

## The thought stream (with tool retrieval)

### Thought 1 — vehicles and spots come in kinds → the type hierarchy

> "A motorbike and a truck do not fit the same spot. So 'vehicle' and 'spot' both come in *kinds*, and the kinds are closed and known up front."

**Clarifying question #1 — "What vehicle types and spot types do we support?"**

*Observation that birthed it:* different vehicles demand different spot sizes — the "same" noun is secretly a family.

**The fork:** a small closed set (`BIKE`, `CAR`, `TRUCK`) → model it as a closed hierarchy, not an open string.

🧰 **Retrieve: `abstract class` + `enum` [L1], Inheritance (IS-A) [N]** — `Vehicle` is an abstract base with a `VehicleType enum`; `Car/Bike/Truck` extend it. Inheritance here is justified *because* the subclasses share license/type state but differ in the spot they require.

### Thought 2 — "find me a spot" is a policy → strategy

> "'Find a free spot' is not one rule. It could be *nearest to the entrance*, or *lowest floor first*, or *any free spot*. That rule is an algorithm, and the caller should not care which one runs."

**Clarifying question #2 — "Is the spot-allocation rule fixed, or must it vary?"**

*Observation that birthed it:* "find" is a policy that differs by product need and will change over time.

**The fork:** hardcode it → brittle; make it swappable → an interface with pluggable implementations.

🧰 **Retrieve: Strategy [L4]** — `ParkingStrategy` interface with `NearestToEntranceStrategy` / `LowestFloorFirstStrategy`. A family of swappable algorithms behind one interface, picked at runtime.

### Thought 3 — building the right vehicle/spot is construction → factory

> "'Given a type, make the right vehicle' is a *creation* decision, and it appears in more than one place (entry gate, tests). Scattering `new Car(...)` everywhere couples every caller to the concrete classes."

**Clarifying question #3 — "Where does object creation live?"**

*Observation that birthed it:* the type→concrete mapping is a repeated `switch` that should live in exactly one place.

**The fork:** scattered `new` → brittle; centralize → a factory owns the type switch.

🧰 **Retrieve: Factory [L4]** — `VehicleFactory.create(VehicleType)` / `SpotFactory`. The single tolerated place that maps a type to a concrete implementation (also the OCP-friendly shape: add a new type by touching only the factory).

### Thought 4 — there is one lot → singleton

> "The system is one parking lot — one shared state (its floors and spots). Two `ParkingLot` objects would mean two different spot maps and two different truths."

**Clarifying question #4 — "One lot, or many independent lots?"**

*Observation that birthed it:* the lot is a single shared resource, not a per-request object.

**The fork:** many → each caller sees different state; one → enforce a single instance.

🧰 **Retrieve: Singleton [L4]** (thread-safe via **initialization-on-demand holder [L3]** or **enum singleton [L3]**) — `ParkingLot.getInstance()`.

### Thought 5 — the spot's life is a cycle → state

> "A spot is not a boolean. It is `Available → Reserved → Occupied → PaymentPending → Available`. Each phase allows different actions (you can't 'vacate' an available spot), and the behavior depends on the phase."

**Clarifying question #5 — "Is a spot a flag, or does it have phases with phase-specific rules?"**

*Observation that birthed it:* the spot has a *lifecycle* — the same object behaves differently per phase.

**The fork:** `boolean isFree` → too weak (can't express Reserved/PaymentPending); phases → each phase is its own state.

🧰 **Retrieve: State [L4]** — `ParkingSpot` holds a `SpotState` (interface) and delegates to `AvailableState` / `OccupiedState` / …; the spot moves itself between states. (For a machine-coding round you may collapse this to an **enum + guarded transitions [L1]**, but State is the honest tool for phase-specific behavior.)

### Thought 6 — two cars racing for one spot → concurrency

> "If two threads read `isFree == true` on the same spot and both assign it, you double-book. Spot assignment is a **check-then-act** hazard: the read and the write must be one atomic step."

**Clarifying question #6 — "Single-threaded, or concurrent?"**

*Observation that birthed it:* `check(isFree) → act(assign)` is the classic race shape, and parking is inherently concurrent (many gates).

**The fork:** single-threaded → no guard; concurrent → guard the shared spot map.

🧰 **Retrieve: `synchronized` / `ReentrantLock` [L1] + `ConcurrentHashMap` [L2]** — lock the assignment (or use `ConcurrentHashMap` with an atomic compound op) so `isFree? → assign` cannot interleave.

### Thought 7 — who owns whom → relationships

> "The lot contains floors; floors contain spots; the lot *uses* a strategy. Those are different strengths of 'has-a': a floor dies with its lot, but a strategy outlives it."

**Clarifying question #7 — "Does the part die with the whole?"**

*Observation that birthed it:* the *lifetime test* — if the whole is deleted, does the part go with it?

**The fork:** yes → ownership; no → a looser reference.

🧰 **Retrieve: Composition [N] vs Aggregation [N] (via the lifetime test [L3])** — `ParkingLot *-- ParkingFloor *-- ParkingSpot` (composition, owns lifecycle); `ParkingLot o-- ParkingStrategy` (aggregation, outlives).

### Thought 8 — payment varies → a second strategy axis

> "'How much do I pay' can be hourly, flat, or per vehicle type. Same shape as Thought 2 — a swappable algorithm — but a *different* axis."

**Clarifying question #8 — "Is pricing fixed or variable?"**

*Observation that birthed it:* cost is policy, independent of spot-finding.

🧰 **Retrieve: Strategy [L4] (again)** — `PricingStrategy` (`HourlyPricing`, `FlatPricing`). Note this is the *second* Strategy in the design — the tool is reused on a different axis, which is exactly what the catalog predicts.

### Thought 9 — in-memory now, DB later → repository

> "Where do tickets live? If the answer is 'a `HashMap` today, Postgres tomorrow', then the domain classes (Spot, Ticket) must not know about storage."

**Clarifying question #9 — "Is storage in-memory only, or swappable?"**

*Observation that birthed it:* storage is an implementation detail that changes; the business rules don't.

🧰 **Retrieve: Repository [L4] + Clean/layered architecture [L5]** — a `TicketRepository` interface with an `InMemoryTicketRepository`; the domain depends on the port, not the storage.

---

## The collapse: tree → class diagram

```mermaid
classDiagram
    class Vehicle {
        <<abstract>>
        -String licenseNumber
        -VehicleType type
    }
    class Car
    class Bike
    class Truck
    Vehicle <|-- Car
    Vehicle <|-- Bike
    Vehicle <|-- Truck

    class ParkingSpot {
        -int id
        -SpotType type
        -SpotState state
        +assign(Vehicle) boolean
        +vacate() void
    }
    class SpotState {
        <<interface>>
    }
    class AvailableState
    class OccupiedState
    SpotState <|.. AvailableState
    SpotState <|.. OccupiedState
    ParkingSpot o-- SpotState

    class ParkingFloor {
        -Map~SpotType, List~ParkingSpot~~ spots
        +getAvailableSpot(SpotType) ParkingSpot
    }
    class ParkingLot {
        -List~ParkingFloor~ floors
        -ParkingStrategy strategy
        +park(Vehicle) Ticket
        +unpark(Ticket) double
    }
    ParkingLot *-- ParkingFloor
    ParkingFloor *-- ParkingSpot

    class ParkingStrategy {
        <<interface>>
        +findSpot(floors, VehicleType) ParkingSpot
    }
    class NearestToEntranceStrategy
    class LowestFloorFirstStrategy
    ParkingStrategy <|.. NearestToEntranceStrategy
    ParkingStrategy <|.. LowestFloorFirstStrategy
    ParkingLot o-- ParkingStrategy

    class Ticket {
        -String id
        -Instant entryTime
        -Vehicle vehicle
        -ParkingSpot spot
    }
    class TicketRepository {
        <<interface>>
    }
    class InMemoryTicketRepository
    TicketRepository <|.. InMemoryTicketRepository
    ParkingLot ..> TicketRepository
```

---

## Tool-composition summary

| Fork | Tool retrieved | Level | Why *this* tool |
|---|---|---|---|
| vehicles/spots come in kinds | `abstract class` + `enum`, Inheritance | L1 / N | closed family sharing state, differing in fit |
| spot-finding is a policy | **Strategy** | L4 | swappable algorithm behind one interface |
| type→concrete creation | **Factory** | L4 | one place owns the type switch |
| one shared lot | **Singleton** (+ holder idiom) | L4 / L3 | single shared resource |
| spot has phases | **State** | L4 | behavior varies by lifecycle phase |
| two cars, one spot | `synchronized`/`ReentrantLock` + `ConcurrentHashMap` | L1 / L2 | make check-then-act atomic |
| who owns whom | **Composition vs Aggregation** (lifetime test) | N / L3 | part-dies-with-whole? |
| pricing varies | **Strategy** (2nd) | L4 | second independent swap axis |
| in-memory now, DB later | **Repository** + clean layering | L4 / L5 | storage behind a port |

---

## Rote traps to avoid

- ❌ Opening with "we'll use Strategy + Factory + Singleton" before observing *why* (swappable allocation, centralized creation, single shared state).
- ❌ Modeling a spot as `boolean isFree` before noticing its lifecycle (Reserved/PaymentPending can't be a boolean).
- ❌ `HashMap<Spot>` when the parking is concurrent — the spot map is shared state; it needs `ConcurrentHashMap` or a lock.
- ❌ Composition vs Aggregation chosen by habit instead of the lifetime test.
- ❌ Two different strategy axes (allocation vs pricing) collapsed into one interface because "both are strategies" — they vary independently.
