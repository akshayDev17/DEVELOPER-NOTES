# Hotel Room Reservation — Thought Tree (with LLD-tool retrieval)

🔙 [Back to LLD Problem Solutions](./README.md) · [Back to the tool catalog](../tool-catalog.md)

> **Problem (verbatim, thin)**: "Design a hotel room reservation system."

---

## Seed — observe, don't abstract

> "Before a single class, what *does* a hotel reservation system do? A guest searches for a room that is free across a span of dates, I hold the room for those dates, and later the guest checks in or cancels. So the verbs are **search** (dates → matching rooms), **reserve** (lock a room for a date range), **cancel** (release it, maybe for a fee), and **check in/out**. And the central stateful thing is not a boolean — it is a room's **availability**, a *set of committed date ranges*, where a new range conflicts if it overlaps an existing one. Nothing else is given."

Two things to hold: **search / reserve / cancel / check in/out** are the verbs, and the **date-range availability** of a room is the stateful thing — plus the fact that search, price, and cancellation policy all vary.

---

## The thought stream (with tool retrieval)

### Thought 1 — a room's availability is a set of date ranges → range index

> "A room is not 'free' or 'occupied' as a flat fact. It is free *for some spans of dates* and committed *for others*. Booking June 5–10 conflicts with an existing June 8–12 booking, but not with a May 20–25 one. So availability is a set of committed `[checkIn, checkOut)` ranges per room, and 'can I book this?' is an **overlap test** against that set."

**Clarifying question #1 — "Is a room a boolean, or a set of committed date ranges where two ranges may overlap?"**

*Observation that birthed it:* a boolean `isAvailable` can't say "booked this week, free next week" — availability is a *range* question, and the conflict is interval overlap, not flag equality.

**The fork:** `boolean isAvailable` → too weak (one room holds many non-overlapping bookings); a sorted range index → each room keeps its booked ranges, and a new span is checked by probing its neighbors.

🧰 **Retrieve: TreeMap [L2]** — `TreeMap<LocalDate, LocalDate>` per room, keyed by `checkIn` → `checkOut`; `floorEntry(checkIn)` (the last range starting at or before the new one) and `ceilingEntry(checkIn)` give the two neighbors, and O(log n) overlap detection. It is an in-memory range index — exactly the "sorted backing map" the catalog names.

### Thought 2 — rooms come in kinds → the type hierarchy

> "A Standard, a Deluxe, and a Suite are all 'rooms' — they share a room number and an availability map — but they differ in base rate, capacity, and amenities. And I never book a bare 'room'; I book a *kind* of room."

**Clarifying question #2 — "Is 'room' one class with a type string, or a hierarchy of kinds that share identity but differ in rate/capacity?"**

*Observation that birthed it:* the noun "room" is secretly a family — the kinds share state (number, status) but each answers "how much / how many guests" differently.

**The fork:** one `Room` + a `String type` → invalid types and `if/else` on type scattered everywhere; a hierarchy → a `Room` abstract base, with `StandardRoom`/`DeluxeRoom`/`Suite` extending it.

🧰 **Retrieve: `abstract class` [L1] + Inheritance (IS-A) [N]** — `Room` is abstract (I never instantiate a kind-less room) holding number + status; the subclasses add base rate and capacity. Inheritance is justified *because* the kinds share identity state but differ in the numbers they carry.

### Thought 3 — the kinds are a closed, known set → enum

> "STANDARD, DELUXE, SUITE are not an open-ended vocabulary. The set is fixed at build time, and every other part — the search filters, the rate table — keys on it. A string lets 'luxury suite' in as a silent fourth type."

**Clarifying question #3 — "Are room kinds an open string, or a closed, known set?"**

*Observation that birthed it:* the valid kinds are finite and fixed, and they act as a *key* the rest of the design references; an open string is one typo away from a phantom type.

**The fork:** an open string → typos and silent new types; a closed `enum` → a compile-time set, with `RoomType.STANDARD/DELUXE/SUITE` as the discriminator.

🧰 **Retrieve: `enum` [L1]** — `enum RoomType { STANDARD, DELUXE, SUITE }`; the hierarchy carries it as its discriminator (search keys on it, a factory switches on it). The enum is the *closed set*, the subclass is the *differing behavior* — two tools, two jobs.

### Thought 4 — "search" is a family of filters → strategy

> "'Find me a room' is not one rule. A guest filters by date range, by room type, by price ceiling, by guest count — often several at once. Each criterion is its own predicate, and the set of criteria changes per request."

**Clarifying question #4 — "Is the search filter fixed, or a family of criteria composed per request?"**

*Observation that birthed it:* search is a set of independent predicates (dates, type, price, capacity) that combine, and the combination is chosen at runtime.

**The fork:** one hardcoded `search(type, range, ...)` → every new filter edits the method; a family → each criterion is a swappable object, and the search applies the list.

🧰 **Retrieve: Strategy [L4]** — a `SearchCriteria` interface with `DateRangeCriteria` / `RoomTypeCriteria` / `PriceRangeCriteria` / `GuestCountCriteria`; `BookingService.search` takes a list of criteria and keeps the rooms that satisfy all of them. A family of filter criteria behind one interface, picked at runtime.

### Thought 5 — the criteria share only a contract, the rooms share state → interface

> "The room kinds need a shared base because they share a room number and an availability map. The search criteria share *nothing* — no fields, no context — each just answers one predicate. Forcing them through an abstract class would be ceremony, not structure."

**Clarifying question #5 — "Do the filters share state, or only a contract?"**

*Observation that birthed it:* the room hierarchy and the filter family both "have subtypes", but one shares identity state and the other shares nothing — the two call for different primitives.

**The fork:** a shared abstract base for the filters → each carries an empty context it never uses; a pure interface → each criterion declares only `matches(...)`.

🧰 **Retrieve: `interface` [L1]** — `SearchCriteria` is a pure contract (`boolean matches(Room, LocalDate start, LocalDate end)`), unlike `Room`, which is an `abstract class` with shared state. Interface when you share a contract only; abstract class when you share state and partial implementation.

### Thought 6 — price varies by kind and season → a second strategy

> "'How much does this room cost for these nights' is not a constant. It varies by room type and by season/weekend. Same shape as Thought 4 — a swappable algorithm — but a *different* axis: search decides *which* room, pricing decides *what it costs*."

**Clarifying question #6 — "Is pricing fixed, or does it vary by kind and dates?"**

*Observation that birthed it:* rate is policy, independent of search; a base rate, a seasonal multiplier, and a weekend surcharge are different rules.

**The fork:** a flat `double rate` field → can't express seasonal or weekend pricing; a policy → the rate is computed by a swappable object.

🧰 **Retrieve: Strategy [L4] (again)** — `RatePolicy` (`BaseRatePolicy`, `SeasonalRatePolicy`, `WeekendRatePolicy`). The *second* Strategy in the design — the tool reused on a different axis, exactly what the catalog predicts.

### Thought 7 — cancellation is a policy that varies → a third strategy

> "'What happens if the guest cancels' is a rule, and it differs by rate plan: fully refundable, refundable up to 48 hours, or non-refundable. The refund depends on the reservation and *when* the cancellation happens, not on a single constant."

**Clarifying question #7 — "Is the cancellation rule fixed, or does the refund depend on the rate plan?"**

*Observation that birthed it:* cancellation is a swappable refund rule, and the rule is owned by the rate plan, not baked into the reservation.

**The fork:** a hardcoded `refund = 0` or full refund → wrong across plans; a policy → the refund amount is computed by the plan's own rule.

🧰 **Retrieve: Strategy [L4] (again)** — `CancellationPolicy` (`FreeCancellationPolicy`, `Refundable48hPolicy`, `NonRefundablePolicy`) returning the refund given (reservation, cancellation date). The *third* Strategy axis — search, price, and cancellation all vary, and each varies independently.

### Thought 8 — a reservation's life is a sequence of phases → state

> "A reservation is not a single status string. It is CONFIRMED → (CHECKED_IN → CHECKED_OUT) or → CANCELLED. I can't check into a cancelled reservation, and I can't cancel one that already checked out. Each phase allows different verbs."

**Clarifying question #8 — "Is a reservation a status flag, or phases with phase-specific rules?"**

*Observation that birthed it:* the reservation has a lifecycle — the same object behaves differently per phase, and the legal transitions form a closed graph.

**The fork:** a `String status` → illegal transitions slip through (`CANCELLED → CHECKED_IN`); phases → each phase is its own object that only exposes its legal moves.

🧰 **Retrieve: State [L4]** — `Reservation` holds a `ReservationStatus` state machine: `confirm()`, `checkIn()`, `checkOut()`, `cancel()` each advance only along the legal graph. (In a machine-coding round this may collapse to an **enum + guarded transitions [L1]**, but State is the honest tool for phase-specific behavior.)

---

## The collapse: tree → class diagram

```mermaid
classDiagram
    class Hotel {
        -String name
        -Map~RoomType, List~Room~~ rooms
        +search(List~SearchCriteria~, LocalDate, LocalDate) List~Room~
    }

    class Room {
        <<abstract>>
        -String number
        -RoomType type
        -TreeMap~LocalDate, LocalDate~ bookedRanges
        +isAvailable(LocalDate, LocalDate) boolean
        +book(LocalDate, LocalDate) void
        +release(LocalDate, LocalDate) void
    }
    class StandardRoom
    class DeluxeRoom
    class Suite
    Room <|-- StandardRoom
    Room <|-- DeluxeRoom
    Room <|-- Suite
    Hotel *-- Room

    class RoomType {
        <<enum>>
        STANDARD
        DELUXE
        SUITE
    }
    Room ..> RoomType

    class BookingService {
        -RatePolicy ratePolicy
        +search(List~SearchCriteria~, LocalDate, LocalDate) List~Room~
        +reserve(Room, Guest, LocalDate, LocalDate) Reservation
        +cancel(Reservation, LocalDate) double
    }
    BookingService ..> Hotel
    BookingService ..> SearchCriteria
    BookingService ..> RatePolicy
    BookingService ..> Reservation

    class SearchCriteria {
        <<interface>>
        +matches(Room, LocalDate, LocalDate) boolean
    }
    class DateRangeCriteria
    class RoomTypeCriteria
    class PriceRangeCriteria
    class GuestCountCriteria
    SearchCriteria <|.. DateRangeCriteria
    SearchCriteria <|.. RoomTypeCriteria
    SearchCriteria <|.. PriceRangeCriteria
    SearchCriteria <|.. GuestCountCriteria

    class RatePolicy {
        <<interface>>
        +rate(Room, LocalDate, LocalDate) double
    }
    class BaseRatePolicy
    class SeasonalRatePolicy
    class WeekendRatePolicy
    RatePolicy <|.. BaseRatePolicy
    RatePolicy <|.. SeasonalRatePolicy
    RatePolicy <|.. WeekendRatePolicy

    class CancellationPolicy {
        <<interface>>
        +refund(Reservation, LocalDate) double
    }
    class FreeCancellationPolicy
    class Refundable48hPolicy
    class NonRefundablePolicy
    CancellationPolicy <|.. FreeCancellationPolicy
    CancellationPolicy <|.. Refundable48hPolicy
    CancellationPolicy <|.. NonRefundablePolicy

    class Reservation {
        -String id
        -LocalDate checkIn
        -LocalDate checkOut
        -ReservationStatus status
        +confirm() void
        +checkIn() void
        +checkOut() void
        +cancel(LocalDate) double
    }
    Reservation ..> ReservationStatus
    Reservation ..> Room
    Reservation ..> Guest
    Reservation o-- CancellationPolicy

    class ReservationStatus {
        <<enum>>
        CONFIRMED
        CANCELLED
        CHECKED_IN
        CHECKED_OUT
    }

    class Guest {
        -String id
        -String name
        -String email
    }
```

---

## Tool-composition summary

| Fork | Tool retrieved | Level | Why *this* tool |
|---|---|---|---|
| availability is a set of date ranges | `TreeMap` | L2 | in-memory range index; a two-neighbor probe is the overlap test |
| rooms come in kinds | `abstract class` + Inheritance | L1 / N | shared identity state, differing rate/capacity |
| kinds are a closed set | `enum` | L1 | compile-time set that search and a factory key on |
| search is a family of filters | **Strategy** | L4 | swappable predicates composed per request |
| filters share a contract only | `interface` | L1 | pure contract, no shared state |
| price varies | **Strategy** (2nd) | L4 | independent rate axis |
| cancellation varies | **Strategy** (3rd) | L4 | refund rule owned by the rate plan |
| reservation has phases | **State** (+ enum + guarded transitions) | L4 / L1 | phase-specific verbs, legal transitions only |

---

## Rote traps to avoid

- ❌ Opening with "we'll use TreeMap + Strategy + State" before observing *why* (range overlap, swappable filters, phase-dependent verbs).
- ❌ Modeling a room as `boolean isAvailable` — it can't express "booked June 8–12 but free June 13–20"; availability is a *set of date ranges*.
- ❌ Checking for a conflict by scanning every reservation in a list — a `TreeMap` keyed by check-in turns overlap into a two-neighbor probe.
- ❌ Collapsing search, price, and cancellation into one "strategy" interface because "they're all strategies" — they vary independently.
- ❌ Modeling a reservation as a `String status` — it lets `CANCELLED → CHECKED_IN` through; phases gate the verbs.
