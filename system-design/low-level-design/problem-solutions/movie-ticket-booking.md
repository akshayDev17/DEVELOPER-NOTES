# Movie Ticket Booking — Thought Tree (with LLD-tool retrieval)

🔙 [Back to LLD Problem Solutions](./README.md) · [Back to the tool catalog](../tool-catalog.md)

> **Problem (verbatim, thin)**: "Design a movie ticket booking system (BookMyShow / cinema)."

---

## Seed — observe, don't abstract

> "Before a single class, what *does* a movie booking system do? A user picks a cinema, a movie, a show time, then a handful of seats; the system **holds** those seats while the user pays, then **confirms** the hold into a booking. So the verbs are **search shows**, **select seats**, **hold seats**, **pay**, **confirm booking**. And the dangerous verb is *hold* — two users can click the *same* seat at the *same* instant, a check-then-act race on shared seat state. Two things vary while this happens: the **price** of a seat (peak vs off-peak, screen format, seat type) and the **status** of a seat (free → held → booked), which every other open seat map must see change. Nothing else is given."

Two things to hold: the **seat** is the shared, contended resource whose status cycles `free → held → booked` and whose price varies; the verbs are **hold** and **confirm**.

---

## The thought stream (with tool retrieval)

### Thought 1 — "free / held / booked" is a closed vocabulary, not open text → enum

> "A seat is available, or it is being held while someone pays, or it is booked. A booking is pending, confirmed, or cancelled. A seat is regular, recliner, or premium. None of these is user-authored text — they are a small, fixed list, and I keep wanting to compare them and `switch` over them."

**Clarifying question #1 — "Are seat status, booking status, and seat type free-form strings, or a closed known set?"**

*Observation that birthed it:* the nouns carry a fixed vocabulary; `"reserved"` and `"reserve"` both compile and silently diverge.

**The fork:** a `String` → typos, no exhaustiveness, no compile-time guard; a closed type → the compiler rejects the wrong value.

🧰 **Retrieve: `enum` [L1]** — `SeatStatus { AVAILABLE, LOCKED, BOOKED }`, `BookingStatus { PENDING, CONFIRMED, CANCELLED }`, `SeatType { REGULAR, RECLINER, PREMIUM }`, `PaymentStatus { PENDING, SUCCESS, FAILED }`. The closed set becomes a type, so a bad status cannot compile and a `switch` over it can be exhaustive.

### Thought 2 — a seat exists only inside a specific show → composition

> "The physical seat 10-D is a *different* bookable thing in the 7 pm show than in the 10 pm show, and that show lives on one screen of one cinema. 'Which seat am I holding?' is meaningless without 'which show, on which screen, in which cinema?' The nouns nest — a cinema owns screens, screens host shows, shows own their seat map."

**Clarifying question #2 — "Is a seat a standalone object, or does it exist only inside a show?"**

*Observation that birthed it:* the identity of a seat is scoped by its show; a flat global seat list gives the wrong identity.

**The fork:** a flat global seat registry → the same seat number collides across shows; nested containment → a seat is identified by `(show, row, number)` and dies with its show.

🧰 **Retrieve: Composition [N] (via the lifetime test [L3])** — `Cinema *-- Screen *-- Show *-- Seat`. A seat is a *part* of its show: if the show is deleted, its seat map goes with it. The lifetime test (does the part die with the whole?) picks composition over a looser reference.

### Thought 3 — two users grab the same seat at the same instant → the race

> "User A and user B both load the seat map, both see 10-D as AVAILABLE, both click 'book'. If the read (is it free?) and the write (mark it held) are separate operations, both succeed, and the seat is double-booked. 'Hold a seat' is a **check-then-act** hazard on shared seat state."

**Clarifying question #3 — "Single-threaded demo, or many users selecting seats at once?"**

*Observation that birthed it:* `check(status == AVAILABLE) → act(status = LOCKED)` is the classic race shape, and booking is inherently concurrent (thousands of sessions).

**The fork:** no guard → two users both win the same seat; an atomic check-then-act → exactly one of them wins.

🧰 **Retrieve: `synchronized` / `ReentrantLock` [L1] + `ConcurrentHashMap` [L2]** — a `SeatLockManager` whose `lockSeat()` makes "is it free → mark it held" one atomic step: the per-seat lock (or a `ConcurrentHashMap` holding `seatId → holder`) so the check and the act cannot interleave.

### Thought 4 — a hold cannot last forever → TTL

> "I hold 10-D while the user pays. But if the user abandons the checkout, or the browser dies, that seat must free itself — otherwise it is dead stock for the whole show. The hold is a *lease*, not a permanent assignment: it has a lifetime, and after it the seat falls back to AVAILABLE on its own."

**Clarifying question #4 — "If a user selects a seat and never pays, when does the seat become free again?"**

*Observation that birthed it:* a lock with no expiry leaks seats; the hold needs a deadline, and nobody should have to remember to release it.

**The fork:** hold until an explicit release → an abandoned session leaks the seat for the whole show; a lease with an expiry → the hold auto-expires and the seat returns to AVAILABLE.

🧰 **Retrieve: `TTL` [L3]** — the `SeatLockManager` stores `seatId → expiryTime` and *expires on access*: before answering "is 10-D free?" it evicts every hold whose deadline has passed, inside the same lock hold. The expiry is checked lazily, so no background sweeper is needed.

### Thought 5 — one user's seat change must reach every other user's screen → Observer

> "When A locks 10-D, every other user staring at the seat map must see it go grey *now*, not on their next refresh. The seat's status is a subject that many open views depend on, and each change is an event those views must react to."

**Clarifying question #5 — "When a seat changes status, how do all the other open seat maps learn about it?"**

*Observation that birthed it:* seat status is shared, and many observers (open sessions) must react to each change; polling leaves stale maps and invites double-booking attempts.

**The fork:** poll → stale seat maps and phantom bookings; push → the seat notifies its registered observers on every status change.

🧰 **Retrieve: Observer [L4]** — the `Seat` is the subject, holding a list of `SeatStatusObserver` (interface); each open seat-map view registers and receives `onSeatStatusChanged(seat)`, so a lock or release propagates to every screen in real time.

### Thought 6 — the price is not one number → Strategy

> "'How much does 10-D cost?' has no single answer. It depends on the time of day, the day of the week, the screen format (2D / 3D / IMAX), and the seat type. That rule is an algorithm, and the caller should not care which one runs — but it must be swappable, because a weekend surcharge and a recliner premium are different policies."

**Clarifying question #6 — "Is the price fixed per show, or does it vary with time, format, and seat type?"**

*Observation that birthed it:* cost is a policy that changes by product need and differs across show kinds; the same "price a seat" call must resolve differently.

**The fork:** hardcode one price formula → brittle, one more rule means editing working code; swappable → a pricing algorithm behind one interface, picked at runtime.

🧰 **Retrieve: Strategy [L4]** — a `PricingStrategy` interface with `PeakPricing`, `WeekendPricing`, `FormatPricing`; each takes `(show, seat, when)` and returns the price. A family of interchangeable algorithms behind one interface.

### Thought 7 — the booking service calls through contracts it doesn't own → interface

> "The service must hold seats, charge money, and price seats — and it should not care *which* lock manager or *which* payment gateway does the work. Whether payment runs on Stripe, Razorpay, or a test mock, and whether the lock manager is in-memory or Redis-backed, is none of the booking service's business. It only needs to know *what* each thing can do, not *how*."

**Clarifying question #7 — "What single contract does the booking service call through, regardless of the concrete lock manager / payment gateway / pricing?"**

*Observation that birthed it:* the caller should be coupled to a shape, not to concrete classes, so a swapped gateway or lock manager never ripples into the booking logic.

**The fork:** call concrete classes → every swap ripples into the service; a contract → the service depends on the shape only.

🧰 **Retrieve: `interface` [L1] (+ program to interface [N])** — `SeatLockManager`, `PaymentGateway`, and `PricingStrategy` as interfaces; the `BookingService` holds fields typed to these contracts, never to `StripePaymentGateway` or an in-memory lock map. A new gateway or pricing rule is added without touching the caller.

### Thought 8 — charge and mark-booked must commit together → atomicity

> "'Confirm booking' is two steps: charge the card, then move the seat from LOCKED to BOOKED. If the charge succeeds but the seat flip fails (the hold expired mid-payment), the user paid for a seat they don't have; if the seat is flipped before the charge commits and the charge fails, the seat is held for nothing. The two steps share the seat's status and the payment's status, and both are shared state."

**Clarifying question #8 — "Must 'charge + mark booked' commit as one unit, against shared seat and payment state?"**

*Observation that birthed it:* pay → confirm is a two-step, and the hold can expire while the payment is in flight.

**The fork:** independent steps → a half-completed transaction strands someone's money or someone's seat; one atomic unit → both happen or neither.

🧰 **Retrieve: `synchronized` [L1] (or a transaction / Unit of Work [L4])** — treat charge + confirm as one critical section: re-verify the hold is still live, run the charge, and flip the seat, all under the same guard so a concurrent expiry or a second user cannot interleave; on any failure, roll the seat back to AVAILABLE.

---

## The collapse: tree → class diagram

```mermaid
classDiagram
    class Cinema {
        -String id
        -String name
        -String city
        +listShows(date) List~Show~
    }
    class Screen {
        -String id
        -String number
    }
    class Show {
        -String id
        -String movie
        -Instant startTime
        +getSeatMap() List~Seat~
    }
    Cinema *-- Screen
    Screen *-- Show
    Show *-- Seat

    class Seat {
        -String id
        -String row
        -int number
        -SeatType type
        -SeatStatus status
        +lock() boolean
        +unlock() void
        +confirm() void
    }
    class SeatType {
        <<enumeration>>
        REGULAR
        RECLINER
        PREMIUM
    }
    class SeatStatus {
        <<enumeration>>
        AVAILABLE
        LOCKED
        BOOKED
    }
    Seat --> SeatType
    Seat --> SeatStatus

    class SeatLockManager {
        -ConcurrentHashMap~String, Instant~ holds
        +lockSeat(Show, Seat, Duration ttl) boolean
        +releaseSeat(Show, Seat) void
        +isLocked(Show, Seat) boolean
    }

    class SeatStatusObserver {
        <<interface>>
        +onSeatStatusChanged(Seat) void
    }
    class SeatMapView
    SeatStatusObserver <|.. SeatMapView
    Seat o-- SeatStatusObserver

    class PricingStrategy {
        <<interface>>
        +price(Show, Seat, Instant) double
    }
    class PeakPricing
    class WeekendPricing
    class FormatPricing
    PricingStrategy <|.. PeakPricing
    PricingStrategy <|.. WeekendPricing
    PricingStrategy <|.. FormatPricing

    class PaymentGateway {
        <<interface>>
        +charge(double, PaymentMethod) Payment
    }
    class StripePaymentGateway
    class MockPaymentGateway
    PaymentGateway <|.. StripePaymentGateway
    PaymentGateway <|.. MockPaymentGateway

    class BookingService {
        -SeatLockManager lockManager
        -PaymentGateway paymentGateway
        -PricingStrategy pricing
        +book(Show, List~Seat~, PaymentMethod) Booking
    }
    BookingService ..> SeatLockManager
    BookingService ..> PaymentGateway
    BookingService o-- PricingStrategy

    class Booking {
        -String id
        -List~Seat~ seats
        -BookingStatus status
        -double amount
    }
    class BookingStatus {
        <<enumeration>>
        PENDING
        CONFIRMED
        CANCELLED
    }
    Booking --> BookingStatus
    Booking o-- Seat

    class Payment {
        -String id
        -double amount
        -PaymentStatus status
    }
    class PaymentStatus {
        <<enumeration>>
        PENDING
        SUCCESS
        FAILED
    }
    Payment --> PaymentStatus
    Booking o-- Payment
```

---

## Tool-composition summary

| Fork | Tool retrieved | Level | Why *this* tool |
|---|---|---|---|
| free / held / booked is a closed set | `enum` | L1 | fixed vocabulary, compiler-checked |
| a seat exists only inside a show | **Composition** (lifetime test) | N / L3 | the part dies with the whole |
| two users, one seat | `synchronized` / `ReentrantLock` + `ConcurrentHashMap` | L1 / L2 | make check-then-act atomic |
| a hold must expire | `TTL` | L3 | expire on access, in the same lock hold |
| a seat change must reach every viewer | **Observer** | L4 | subject notifies its registered views |
| the price varies | **Strategy** | L4 | swappable algorithm behind one interface |
| caller programs against a shape | `interface` (+ program to interface) | L1 / N | lock-manager & gateway contracts |
| charge + mark-booked must commit together | `synchronized` (or transaction / Unit of Work) | L1 / L4 | two steps as one atomic unit |

---

## Rote traps to avoid

- ❌ Opening with "we'll use Observer + Strategy + TTL" before observing *why* (status propagation, variable pricing, an expiring hold).
- ❌ Modeling the seat as `boolean isBooked` and trusting an unguarded check-then-act — two users double-book the same seat.
- ❌ Holding a seat with no expiry — an abandoned checkout leaks the seat for the whole show; the hold needs a TTL.
- ❌ `HashMap` for the lock manager's holds when booking is concurrent — the seat map is shared state; it needs `ConcurrentHashMap` plus a lock on the compound operation.
- ❌ Hardcoding one price formula, or letting seat maps go stale via polling — price and status both vary, so each needs a swappable / observable shape.
