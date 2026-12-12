# Cab Booking — Thought Tree (with LLD-tool retrieval)

🔙 [Back to LLD Problem Solutions](./README.md) · [Back to the tool catalog](../tool-catalog.md)

> **Problem (verbatim, thin)**: "Design a cab booking / ride-sharing system (Uber / Ola)."

---

## Seed — observe, don't abstract

> "Before a single class, what *does* a cab booking system do? A rider asks for a ride from a pickup to a drop-off, the system finds a driver near the pickup and assigns them, the trip starts, the driver drives, and on arrival the trip completes and the fare is settled — so the verbs are **request** (rider → trip), **match** (trip → driver), **start**, and **complete** (trip ends → fare), and the stateful thing at the centre is the **trip**, which cycles `REQUESTED → ACCEPTED → IN_TRIP → COMPLETED`. Nothing else is given."

Two things to hold: the verbs are **request / match / start / complete**, and the **trip** is the stateful object. There are also two *people* — the **rider** who asks and the **driver** who fulfils — and a **location** that ties both of them to a place.

---

## The thought stream (with tool retrieval)

### Thought 1 — a location is a pair, not two strings → the value object

> "'From here to there' is never one number. A pickup, a drop-off, and a driver's current position are each a **latitude and a longitude that always travel together** — you compare them (distance), you treat them as equal (value), but you never want one half to change mid-trip."

**Clarifying question #1 — "Is a location a first-class value, or two loose numbers?"**

*Observation that birthed it:* pickup, drop-off, and driver position are the same coordinate shape, compared by distance and equal by value.

**The fork:** two loose `double lat, lng` fields → they drift apart and can't be compared as one; a value object → immutable, value-equal coordinate.

🧰 **Retrieve: `record` [L1]** — `record Location(double lat, double lng)` with a `distanceTo(Location)` method. `record` is the honest carrier for a **value object**: identity-less, value-equal, immutable.

### Thought 2 — a trip cycles through phases → state

> "A trip is not a field you set once. It is `REQUESTED` (no driver yet) → `ACCEPTED` (a driver took it) → `IN_TRIP` (driving) → `COMPLETED` (arrived, fare settled), with a possible `CANCELLED` off-ramp. What is legal depends on the phase: you can't *start* a trip that hasn't been accepted, and you can't *complete* one that hasn't started."

**Clarifying question #2 — "Is a trip a flag, or does it have phases with phase-specific rules?"**

*Observation that birthed it:* the same `Trip` object behaves differently per lifecycle phase.

**The fork:** `boolean inProgress` → too weak (can't distinguish accepted-but-not-driving); phases → each phase is its own state.

🧰 **Retrieve: State [L4]** — a `TripState` interface with `RequestedState` / `AcceptedState` / `InTripState` / `CompletedState`; the `Trip` delegates to its current state and moves itself between them. (For a machine-coding round you may collapse this to an **`enum` + guarded transitions [L1]**, but State is the honest tool for phase-specific behaviour.)

### Thought 3 — "find me a driver" is a policy → strategy

> "'Find me a driver' is not one rule. It could be *nearest driver*, *highest-rated driver*, or *shortest ETA*. That rule is an algorithm, and the rider's app should not care which one runs today."

**Clarifying question #3 — "Is driver selection fixed, or must it vary?"**

*Observation that birthed it:* matching is a policy that differs by product need and changes over time.

**The fork:** hardcode it → brittle; make it swappable → an interface with pluggable implementations.

🧰 **Retrieve: Strategy [L4]** — a `DriverMatchingStrategy` interface with `NearestDriverStrategy` / `HighestRatedDriverStrategy`. A family of swappable algorithms behind one interface, picked at runtime.

### Thought 4 — "how much do I pay" is a second policy → strategy again

> "'How much do I pay' is a *different* axis from 'who picks me up.' It can be base + per-km, multiplied by a surge at peak, or bumped by a night surcharge. Same shape as Thought 3 — swappable — but it varies independently."

**Clarifying question #4 — "Is the fare fixed, or variable by rule?"**

*Observation that birthed it:* fare is policy, independent of driver selection.

🧰 **Retrieve: Strategy [L4] (again)** — a `PricingStrategy` interface with `BaseFarePricing` / `SurgePricing` / `NightSurchargePricing`. This is the *second* Strategy in the design, on an independent axis — exactly what the catalog predicts.

### Thought 5 — the driver is itself a stateful resource → a second state machine

> "A driver is not 'on duty or off.' A driver cycles `OFFLINE → AVAILABLE → ON_TRIP → AVAILABLE`. Matching may only touch `AVAILABLE` drivers — you cannot match a driver who is already carrying a rider, and you cannot match one who has signed off."

**Clarifying question #5 — "Can any driver be matched, or only available ones?"**

*Observation that birthed it:* the driver is a finite, stateful resource with its own lifecycle, *separate from the trip's*.

**The fork:** match any driver → you double-book; model driver state → matching filters on `AVAILABLE`.

🧰 **Retrieve: State [L4]** — a *second* state machine: `Driver` holds a `DriverState` (`OfflineState` / `AvailableState` / `OnTripState`), and matching reads only drivers whose state is `Available`. (Or collapse to an **`enum DriverStatus` + guard [L1]**.)

### Thought 6 — two riders, one driver → concurrency

> "Two riders can request at the same instant and both be matched the same driver. 'Claim this driver' is a **check-then-act**: reading *available* and assigning the trip must be one atomic step, or the driver ends up on two trips."

**Clarifying question #6 — "Single-rider, or concurrent requests?"**

*Observation that birthed it:* matching is inherently concurrent (many riders against one shared pool of available drivers), and claim-a-driver is the classic race shape.

**The fork:** single-threaded → no guard; concurrent → guard the driver pool.

🧰 **Retrieve: `synchronized` / `ReentrantLock` [L1] + `ConcurrentHashMap` [L2]** — the available-driver registry; the claim is an atomic `remove(driverId, expectedDriver)` so exactly one rider wins the driver.

### Thought 7 — who owns the choreography → facade

> "Riders and drivers don't talk to each other directly. A rider asks to be matched; the system must create the trip, run the matching strategy, assign the driver, notify both, then carry the trip through start and complete. That is one fixed sequence, and no caller should re-implement it."

**Clarifying question #7 — "Who owns the request → match → assign → complete sequence?"**

*Observation that birthed it:* the flow is a fixed choreography over several collaborators (rider, driver, trip, two strategies).

**The fork:** let callers drive each step → duplicated and out-of-order; one coordinator → a single entry point hides the sequence.

🧰 **Retrieve: Facade [L4]** — `TripManager` is the "one simple entry point over several collaborators in a fixed order"; it holds both strategies and owns the trip's lifecycle calls. (Kept trivial, `TripManager` is just a class — Facade earns its name only because the sequence is fixed and callers shouldn't re-derive it.)

### Thought 8 — in-memory now, DB later → repository

> "Where do trips live? If the answer is 'a `HashMap` today, Postgres tomorrow,' then the domain classes (`Trip`, `Driver`) must not know about storage."

**Clarifying question #8 — "Is storage in-memory only, or swappable?"**

*Observation that birthed it:* storage is an implementation detail that changes; the business rules don't.

🧰 **Retrieve: Repository [L4] + clean/layered architecture [L5]** — a `TripRepository` (and `DriverRepository`) interface with an `InMemoryTripRepository`; the domain depends on the port, not the storage.

---

## The collapse: tree → class diagram

```mermaid
classDiagram
    class Location {
        <<record>>
        -double lat
        -double lng
        +distanceTo(Location) double
    }

    class Rider {
        -String id
        -String name
        -Location location
        +requestRide(pickup, dropoff) Trip
    }
    class Driver {
        -String id
        -String name
        -Location location
        -DriverState state
        +acceptTrip(Trip) void
        +completeTrip(Trip) void
    }
    class DriverState {
        <<interface>>
    }
    class OfflineState
    class AvailableState
    class OnTripState
    DriverState <|.. OfflineState
    DriverState <|.. AvailableState
    DriverState <|.. OnTripState
    Driver o-- DriverState

    class Trip {
        -String id
        -TripState state
        -Rider rider
        -Driver driver
        -Location pickup
        -Location dropoff
        +request() void
        +accept(Driver) void
        +start() void
        +complete() void
    }
    class TripState {
        <<interface>>
    }
    class RequestedState
    class AcceptedState
    class InTripState
    class CompletedState
    TripState <|.. RequestedState
    TripState <|.. AcceptedState
    TripState <|.. InTripState
    TripState <|.. CompletedState
    Trip o-- TripState

    Trip o-- Rider
    Trip o-- Driver
    Trip *-- Location : pickup/dropoff

    class TripManager {
        -DriverMatchingStrategy matcher
        -PricingStrategy pricer
        -TripRepository repo
        +requestRide(rider, pickup, dropoff) Trip
        +matchDriver(Trip) Driver
        +startTrip(Trip) void
        +completeTrip(Trip) double
    }
    class DriverMatchingStrategy {
        <<interface>>
        +match(rider, drivers) Driver
    }
    class NearestDriverStrategy
    class HighestRatedDriverStrategy
    DriverMatchingStrategy <|.. NearestDriverStrategy
    DriverMatchingStrategy <|.. HighestRatedDriverStrategy
    TripManager o-- DriverMatchingStrategy

    class PricingStrategy {
        <<interface>>
        +calculate(Trip) double
    }
    class BaseFarePricing
    class SurgePricing
    class NightSurchargePricing
    PricingStrategy <|.. BaseFarePricing
    PricingStrategy <|.. SurgePricing
    PricingStrategy <|.. NightSurchargePricing
    TripManager o-- PricingStrategy

    class TripRepository {
        <<interface>>
        +save(Trip) void
        +find(String) Trip
    }
    class InMemoryTripRepository
    TripRepository <|.. InMemoryTripRepository
    TripManager ..> TripRepository
    TripManager ..> Trip
```

---

## Tool-composition summary

| Fork | Tool retrieved | Level | Why *this* tool |
|---|---|---|---|
| a location is a pair, not two strings | `record` (value object) | L1 | identity-less, value-equal, immutable coordinate |
| a trip cycles through phases | **State** | L4 | legal actions differ per phase |
| driver selection is a policy | **Strategy** | L4 | swappable algorithm behind one interface |
| fare varies by rule | **Strategy** (2nd) | L4 | independent second swap axis |
| a driver is also a stateful resource | **State** (2nd) | L4 | matching may only touch AVAILABLE drivers |
| two riders, one driver | `synchronized`/`ReentrantLock` + `ConcurrentHashMap` | L1 / L2 | make claim-a-driver atomic |
| who owns the choreography | **Facade** | L4 | one entry point over a fixed sequence |
| in-memory now, DB later | **Repository** + clean layering | L4 / L5 | storage behind a port |

---

## Rote traps to avoid

- ❌ Opening with "we'll use Strategy + State + Facade" before observing *why* (swappable matching/pricing, trip phases, a fixed choreography).
- ❌ Modeling a trip as `boolean inProgress` before noticing its lifecycle — *accepted-but-not-driving* can't be a boolean.
- ❌ Collapsing matching and pricing into one strategy interface "because both are strategies" — they vary independently, so they are two swap axes.
- ❌ Matching any driver instead of only `AVAILABLE` ones — the driver has its own state machine; ignoring it double-books.
- ❌ A plain `HashMap` for the available-driver pool under concurrent requests — claim-a-driver is check-then-act; it needs an atomic claim or a lock.
