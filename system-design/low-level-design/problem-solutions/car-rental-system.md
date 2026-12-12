# Car Rental System — Thought Tree (with LLD-tool retrieval)

🔙 [Back to LLD Problem Solutions](./README.md) · [Back to the tool catalog](../tool-catalog.md)

> **Problem (verbatim, thin)**: "Design a car rental system (Zoomcar / Hertz)."

---

## Seed — observe, don't abstract

> "Before a single class, what *does* a car rental system do? A customer walks into a store, finds an available vehicle, and reserves it for a date range; later the vehicle comes back and the customer pays a bill. So the verbs are **search** (find an available vehicle), **reserve** (lock a vehicle to a window of time), **return** (check the vehicle back in), and **pay** (produce a bill). And the central stateful thing is the **reservation** — a vehicle pinned to a time window that must not overlap any other reservation for that same vehicle. But there is a second thing I cannot miss: a rental is never just *the car*. It is a **base vehicle plus optional stacked extras** — GPS, a child seat, insurance — each of which wraps the base and adds to the price. Nothing else is given."

Two things to hold: **search / reserve / return / pay** are the verbs, and there are two stateful cores — the **reservation** (a non-overlapping time window per vehicle) and the **rental** (a base vehicle wrapped in optional add-ons).

---

## The thought stream (with tool retrieval)

### Thought 1 — vehicles come in kinds → the type hierarchy

> "A hatchback, an SUV, and a truck are all 'vehicles', but they differ in what they seat, what they haul, and what they cost per day. 'Vehicle' is secretly a family, and its members are closed and known up front."

**Clarifying question #1 — "What vehicle kinds do we support, and do they share a common shape?"**

*Observation that birthed it:* different vehicles share identity, plate and odometer state but differ in kind — the "same" noun is a closed family, not an open string.

**The fork:** an open string for "type" → any typo is a valid vehicle; a closed hierarchy → the shared shape lives in a base, the kinds as known constants.

🧰 **Retrieve: `abstract class` + `enum` [L1], Inheritance (IS-A) [N]** — `Vehicle` is an abstract base carrying `licenseNumber`, `odometer`, and a `VehicleType enum`; `Car` / `SUV` / `Truck` extend it. Inheritance is justified *because* the subclasses share that state yet differ in what they carry and cost.

### Thought 2 — add-ons wrap the base vehicle → decorator

> "A rental is not a flat price. A customer takes the base car, or the car plus GPS, or the car plus a child seat, or the car plus GPS and insurance — the extras stack, and each one adds to the cost. Every combination is a legal rental, and I cannot enumerate them as separate classes."

**Clarifying question #2 — "Can add-ons be combined and stacked on top of a base rental, each adding its own charge?"**

*Observation that birthed it:* the rental is a base price plus an optional, open-ended *stack* of extras — composition, not a fixed menu.

**The fork:** one subclass per combination → combinatorial explosion (`CarWithGpsAndInsurance`, …); wrap → each extra is a same-shaped wrapper that adds its own charge and forwards to the thing it wraps.

🧰 **Retrieve: Decorator [L4]** — a `Rental` base (`VehicleRental`) wrapped by `GPSDecorator` / `InsuranceDecorator` / `ChildSeatDecorator`. Each decorator implements the same `Rental` contract, adds its own line item to `cost()`, and delegates the rest to the inner rental — so any stack of extras is just nested wrappers.

### Thought 3 — the wrapper and the wrapped answer the same verbs → interface

> "The whole point of an add-on is that the customer should not care whether they are holding a bare car or a car wrapped in three extras. The bare rental and every wrapper must answer the same verbs — `cost()` and `description()` — so they are interchangeable."

**Clarifying question #3 — "What single contract do the bare rental and all its wrappers share?"**

*Observation that birthed it:* a wrapped rental must be indistinguishable from a bare one to its caller — that is the contract, not any one implementation.

**The fork:** the caller reaches concrete wrapper classes → every new add-on ripples into the caller; a contract → the caller depends only on the shape.

🧰 **Retrieve: `interface` [L1] (+ program to interface [N])** — `Rental` as an interface with `cost()` and `description()`; the base vehicle and every decorator realize it. The bill asks a `Rental` for its cost and never knows how many wrappers are in the stack.

### Thought 4 — every add-on shares the same wrapping skeleton → abstract class

> "Every add-on decorator needs the same plumbing: a field for the rental it wraps, a constructor that takes it, and a default `cost()`/`description()` that delegates. That body is identical whether the wrapper adds GPS or insurance — it belongs in a shared, partially-built base, not retyped per decorator."

**Clarifying question #4 — "Do the decorators share enough body to justify a partial base, or is the interface all there is?"**

*Observation that birthed it:* the wrapped-reference field plus delegation is duplicated across every add-on.

**The fork:** pure interface only → each decorator re-implements the field and the delegation; a partial base → the shared skeleton lives once, subclasses override only their own charge.

🧰 **Retrieve: `abstract class` [L1]** — an abstract `AddonDecorator` holding the wrapped `Rental`, a constructor for it, and default delegating `cost()`/`description()`; `GPSDecorator` / `InsuranceDecorator` / `ChildSeatDecorator` extend it and add only their own line item.

### Thought 5 — pricing varies → strategy

> "'How much does a day cost' is not one rule. It can be per category, per vehicle, seasonal, or promotional, and it changes with the business. The cost-per-day is a policy, and the caller should not care which one runs."

**Clarifying question #5 — "Is pricing fixed, or must it vary (per category, seasonal, promotional)?"**

*Observation that birthed it:* pricing is an algorithm that differs by product need and changes over time, independent of the vehicle's mechanics.

**The fork:** hardcode one formula → brittle and impossible to run a promotion; swappable → an interface with pluggable implementations.

🧰 **Retrieve: Strategy [L4]** — a `PricingStrategy` interface with `DailyPricing` / `HourlyPricing` / `SeasonalPricing`. The base rental asks its strategy for the rate; swapping the strategy changes the price without touching the reservation or the vehicle.

### Thought 6 — a vehicle's life is a cycle → state

> "A vehicle is not a boolean 'available or not'. It is **Available → Reserved → Rented → InMaintenance → Available**. Each phase allows different actions: you cannot rent a vehicle that is in maintenance, and you cannot return one that is already available. The behaviour depends on the phase."

**Clarifying question #6 — "Is a vehicle a flag, or does it have phases with phase-specific rules?"**

*Observation that birthed it:* the vehicle has a lifecycle — the same object behaves differently per phase, and most actions are illegal in the wrong phase.

**The fork:** `boolean available` → too weak (cannot express Reserved / InMaintenance); phases → each phase is its own state that allows only its own transitions.

🧰 **Retrieve: State [L4]** — `Vehicle` holds a `VehicleState` (interface) and delegates to `AvailableState` / `ReservedState` / `RentedState` / `InMaintenanceState`; the vehicle moves itself between states. (For a machine-coding round you may collapse this to an **enum + guarded transitions [L1]**, but State is the honest tool for phase-specific behaviour.)

### Thought 7 — reservations must not overlap → conflict resolver + range index

> "A vehicle can have many reservations over time, but no two may cover the same day. A new reservation is valid only if its window starts after the previous one ends and ends before the next one begins. That is an interval-overlap invariant, and it must be checked on every single reserve."

**Clarifying question #7 — "How do we reject a reservation whose dates overlap an existing one for the same vehicle?"**

*Observation that birthed it:* the reservation timeline is a set of intervals, and the core rule is non-overlap — a conflict check, not a boolean flag.

**The fork:** scan every reservation → O(n) and easy to get wrong; keep each vehicle's reservations sorted by start date → check only the two neighbours.

🧰 **Retrieve: `TreeMap` [L2] (in-memory range index) + a conflict resolver as the single owner of the invariant [N]** — a `ReservationConflictResolver` keeps each vehicle's reservations in a `TreeMap` keyed by start date, finds the floor/ceiling neighbours, and asserts `newStart >= prevEnd && newEnd <= nextStart`. The non-overlap rule lives in exactly one place.

### Thought 8 — two customers, one window → atomicity

> "Two customers can press 'reserve' on the same vehicle at the same instant. Both run the overlap check, both see 'no conflict', and both insert — a double-booking. The check and the insert are a **check-then-act** hazard; they must be one atomic step."

**Clarifying question #8 — "Single-threaded, or concurrent?"**

*Observation that birthed it:* `check(overlap) → act(insert)` is the classic race shape, and booking is inherently concurrent (many stores, many customers).

**The fork:** single-threaded → no guard; concurrent → guard the per-vehicle reservation timeline.

🧰 **Retrieve: `synchronized` / `ReentrantLock` [L1]** — lock the per-vehicle reservation check-and-insert so `overlap? → insert` cannot interleave between two reserve calls for the same vehicle.

---

## The collapse: tree → class diagram

```mermaid
classDiagram
    class CarRentalSystem {
        -List~Store~ stores
        +search(Store, DateRange, VehicleType) List~Vehicle~
    }
    class Store {
        -List~Vehicle~ vehicles
        -ReservationConflictResolver resolver
        +reserve(Vehicle, DateRange, Rental) VehicleReservation
        +returnVehicle(VehicleReservation) void
    }
    CarRentalSystem *-- Store

    class Vehicle {
        <<abstract>>
        -String licenseNumber
        -int odometer
        -VehicleType type
        -VehicleState state
        +reserve() void
        +returnVehicle() void
        +sendToMaintenance() void
    }
    class Car
    class SUV
    class Truck
    Vehicle <|-- Car
    Vehicle <|-- SUV
    Vehicle <|-- Truck

    class VehicleType {
        <<enumeration>>
        CAR
        SUV
        TRUCK
    }
    Vehicle --> VehicleType

    class VehicleState {
        <<interface>>
        +reserve(Vehicle) void
        +returnVehicle(Vehicle) void
        +sendToMaintenance(Vehicle) void
    }
    class AvailableState
    class ReservedState
    class RentedState
    class InMaintenanceState
    VehicleState <|.. AvailableState
    VehicleState <|.. ReservedState
    VehicleState <|.. RentedState
    VehicleState <|.. InMaintenanceState
    Vehicle o-- VehicleState

    class Rental {
        <<interface>>
        +cost() double
        +description() String
    }
    class VehicleRental {
        -Vehicle vehicle
        -DateRange dates
        -PricingStrategy pricing
        +cost() double
        +description() String
    }
    Rental <|.. VehicleRental

    class AddonDecorator {
        <<abstract>>
        #Rental wrapped
        +AddonDecorator(Rental)
        +cost() double
        +description() String
    }
    class GPSDecorator
    class InsuranceDecorator
    class ChildSeatDecorator
    Rental <|.. AddonDecorator
    AddonDecorator <|-- GPSDecorator
    AddonDecorator <|-- InsuranceDecorator
    AddonDecorator <|-- ChildSeatDecorator
    AddonDecorator o-- Rental : wrapped

    class PricingStrategy {
        <<interface>>
        +pricePerDay(Vehicle) double
    }
    class DailyPricing
    class HourlyPricing
    class SeasonalPricing
    PricingStrategy <|.. DailyPricing
    PricingStrategy <|.. HourlyPricing
    PricingStrategy <|.. SeasonalPricing
    VehicleRental o-- PricingStrategy

    class ReservationConflictResolver {
        +isAvailable(Vehicle, DateRange) boolean
        +add(VehicleReservation) void
        +remove(VehicleReservation) void
    }
    Store o-- ReservationConflictResolver

    class VehicleReservation {
        -String id
        -Vehicle vehicle
        -DateRange dates
        -Rental rental
        +conflicts(DateRange) boolean
    }
    class DateRange {
        -LocalDate start
        -LocalDate end
    }
    Store *-- VehicleReservation
    VehicleReservation --> Rental
    VehicleReservation --> DateRange

    class Bill {
        -String id
        -double total
        +addLineItem(Rental) void
        +computeTotal() double
    }
    VehicleReservation --> Bill
```

---

## Tool-composition summary

| Fork | Tool retrieved | Level | Why *this* tool |
|---|---|---|---|
| vehicles come in kinds | `abstract class` + `enum`, Inheritance | L1 / N | closed family sharing state, differing in kind |
| add-ons wrap the base | **Decorator** | L4 | stack extras as wrappers, not subclasses |
| wrapper and wrapped share one contract | `interface` (+ program to interface) | L1 / N | the caller sees only the `Rental` shape |
| decorators share a wrapping skeleton | `abstract class` | L1 | wrapped-reference + delegation lives once |
| pricing varies | **Strategy** | L4 | swappable daily / hourly / seasonal rate |
| vehicle life is a cycle | **State** | L4 | behaviour varies by lifecycle phase |
| reservations must not overlap | `TreeMap` + conflict resolver (invariant) | L2 / N | range index + one owned non-overlap rule |
| two customers, one window | `synchronized` / `ReentrantLock` | L1 | make check-then-act atomic |

---

## Rote traps to avoid

- ❌ Opening with "we'll use Decorator + Strategy + State" before observing *why* (stacked extras, swappable pricing, vehicle lifecycle).
- ❌ Modeling add-ons as a subclass per combination (`CarWithGps`, `CarWithGpsAndInsurance`) — combinatorial explosion; wrap instead.
- ❌ A `boolean available` on the vehicle before noticing its lifecycle (Reserved / InMaintenance cannot be a boolean).
- ❌ Enforcing the overlap rule with a full-list scan on every reserve — keep each vehicle's timeline sorted and check only the neighbours.
- ❌ Letting the overlap check and the insert run as two separate steps under concurrency — two customers double-book the same window.
