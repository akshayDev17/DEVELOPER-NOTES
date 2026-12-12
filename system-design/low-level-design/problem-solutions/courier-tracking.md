# Courier & Package Tracking — Thought Tree (with LLD-tool retrieval)

🔙 [Back to LLD Problem Solutions](./README.md) · [Back to the tool catalog](../tool-catalog.md)

> **Problem (verbatim, thin)**: "Design a courier & package tracking system."

---

## Seed — observe, don't abstract

> "Before a single class, what *does* a courier tracking system do? A package is booked, then it is scanned at every checkpoint it passes through — each scan logs where it is and when — and its status advances until it is delivered, while the sender and the receiver are told about every change. So the verbs are **book**, **scan at checkpoint**, **advance status**, **notify**, and **deliver**; and the central object is the **shipment**, a *stateful* thing that cycles `BOOKED → IN_TRANSIT → OUT_FOR_DELIVERY → DELIVERED` and keeps an append-only **history of scans**. Nothing else is given."

Two things to hold: the **status cycle** (a shipment behaves differently in each phase) and the **scan history** (each scan is an append-only fact that the interested parties get told about).

---

## The thought stream (with tool retrieval)

### Thought 1 — a shipment's status is a life, not a flag → state

> "A package is not simply 'delivered or not'. It is booked, then in transit, then out for delivery, then delivered. Each phase changes what is legal next: you cannot mark a package 'out for delivery' while it is still booked, and once delivered there is nothing left to advance. The same `Shipment` object accepts *different* verbs in *different* phases."

**Clarifying question #1 — "Is a shipment a pile of flags, or a machine whose phase decides what is legal next?"**

*Observation that birthed it:* the verbs arrive in a strict order (`book` → `scan` → `advance` → `deliver`), and each is legal only in its own phase.

**The fork:** `String status` + scattered `if`s → illegal sequences (`DELIVERED` then `IN_TRANSIT`) slip through; phases → each phase is its own object implementing only its legal moves.

🧰 **Retrieve: State [L4]** — a `ShipmentState` contract with `BookedState` / `InTransitState` / `OutForDeliveryState` / `DeliveredState`; `Shipment` delegates the current verb to its current state, and each state performs the one transition it allows. (For a machine-coding round you may collapse this to an **enum + guarded transitions [L1]**, but State is the honest tool for phase-gated behaviour.)

### Thought 2 — the status labels are a closed set → enum

> "The phases I just named are not open text. 'Booked', 'in transit', 'out for delivery', 'delivered' — this is a small, closed, known list that the state machine moves through, that every tracking event records, and that the API reports. It must not be a free-form `String`."

**Clarifying question #2 — "Is the status a closed known set, or free-form input?"**

*Observation that birthed it:* the status vocabulary is fixed by the business; no courier types a novel status.

**The fork:** `String` → `"delivered"` vs `"Delivered"` vs `"delivred"` all compile; a closed type → compiler-checked and exhaustive.

🧰 **Retrieve: `enum` [L1]** — `ShipmentStatus { BOOKED, IN_TRANSIT, OUT_FOR_DELIVERY, DELIVERED }`. The closed set becomes a type shared by the state classes, the `TrackingEvent`, and the external API, so a typo cannot compile and a `switch` over it can be exhaustive.

### Thought 3 — a scan appends to a history, it does not overwrite a location → list

> "'Where is my package?' is answered by *history*, not by a single current-location field. Every scan at a checkpoint adds a fact to the package's route; the current location is just the *last* fact. Overwriting one `currentLocation` string throws away everything that came before it."

**Clarifying question #3 — "Is the route a single current position, or an ordered sequence of checkpoints?"**

*Observation that birthed it:* "scan at checkpoint" is a verb that fires repeatedly and must accumulate, not replace.

**The fork:** a scalar `currentLocation` → the trail is lost and 'where has it been' is unanswerable; a list → an append-only ordered history.

🧰 **Retrieve: `List` [L2] (of `TrackingEvent`)** — `Shipment` holds an ordered `List<TrackingEvent>`; each scan appends one event and the current location is read from the last. The route and its checkpoints are the same structure.

### Thought 4 — a tracking event is a fact, not a mutable record → immutable object

> "Once a package is scanned at a hub at 09:41, that event is history. No later operation should rewrite 'where and when it was'. A tracking log is an audit trail: the events must be append-only *and* immutable, otherwise the trail can be silently edited after the fact."

**Clarifying question #4 — "Can a logged event change after it is recorded?"**

*Observation that birthed it:* the scan log is evidence; its value depends on each entry staying exactly as recorded.

**The fork:** mutable events with setters → the history is editable and untrustworthy; immutable → each event is frozen at creation.

🧰 **Retrieve: `record` [L1] / immutable object [L3]** — `TrackingEvent` as a record carrying `Instant timestamp`, `String location`, `ShipmentStatus status`; all fields final, no setters, equality by value. The list may grow, but no element already in it ever changes.

### Thought 5 — a status change must reach the sender and the receiver → observer

> "When a shipment advances from 'in transit' to 'out for delivery', two people need to know: the sender and the receiver. But *who* exactly is told, and *how* (email? SMS? push?), is not the shipment's business — and it will change. If `Shipment.advanceStatus()` calls `sender.sendEmail()` and `receiver.sendSms()` directly, the domain is welded to the transport and to two hardcoded parties."

**Clarifying question #5 — "Does the shipment hardcode who gets notified and how, or publish the change to interested parties?"**

*Observation that birthed it:* "notify" is a verb whose recipients and channels vary, and the shipment should not know them.

**The fork:** direct calls into `sender`/`receiver` → new channels or parties ripple into `Shipment`; a subject-and-listeners → `Shipment` only publishes a status change, listeners subscribe.

🧰 **Retrieve: Observer [L4]** — `Shipment` holds a list of `ShipmentStatusListener` and calls `onStatusChanged(shipment, from, to)` on each; the sender and receiver (`Customer`) implement the interface. Add a channel or a third party by adding a listener, never by editing `Shipment`.

### Thought 6 — the shipment references people it does not own → association

> "The shipment has a sender and a receiver, but they are not *parts* of the shipment. A customer books many shipments and outlives every one of them — if a shipment is cancelled or archived, the person must not vanish with it. The shipment *refers to* the customer; it does not *own* them."

**Clarifying question #6 — "Does the shipment own its sender/receiver, or merely hold a reference to them?"**

*Observation that birthed it:* the lifetime test — a `Customer` predates and survives any single shipment.

**The fork:** composition → the shipment would create/destroy the person (wrong); association → a reference whose lifecycle the customer outlives.

🧰 **Retrieve: Association [N] (via the lifetime test [L3])** — `Shipment --> Customer` (sender and receiver): the shipment holds references, calls on them, and notifies them, but their lifecycle is independent.

### Thought 7 — "track this number" is a lookup behind a port → repository

> "'Track package #12345' is the whole point of the system: given a tracking number, return the shipment and its event history. Where that shipment lives — a `HashMap` today, a database tomorrow — is a storage detail the domain classes must not know about."

**Clarifying question #7 — "Is storage in-memory only, or swappable behind a port?"**

*Observation that birthed it:* the tracking lookup is the system's core read, and storage is an implementation detail that changes.

**The fork:** domain classes reaching into a `HashMap` directly → coupled to storage; a port → the domain depends on an interface only.

🧰 **Retrieve: Repository [L4] + `HashMap` index [L2] (+ layered architecture [L5])** — a `ShipmentRepository` interface with `findByTrackingNumber(String)` and `save(Shipment)`, backed by an `InMemoryShipmentRepository` over a `HashMap<String, Shipment>` keyed by tracking number. The domain depends on the port, not the storage.

---

## The collapse: tree → class diagram

```mermaid
classDiagram
    class Shipment {
        -String trackingNumber
        -ShipmentState state
        -Customer sender
        -Customer receiver
        -List~TrackingEvent~ events
        -List~ShipmentStatusListener~ listeners
        +scanAtCheckpoint(String) void
        +advanceStatus() void
        +deliver() void
        +getStatus() ShipmentStatus
        +addListener(ShipmentStatusListener) void
        -notifyListeners(ShipmentStatus, ShipmentStatus) void
    }

    class ShipmentState {
        <<interface>>
        +scanAtCheckpoint(Shipment, String) void
        +advanceStatus(Shipment) void
        +deliver(Shipment) void
        +status() ShipmentStatus
    }
    class BookedState
    class InTransitState
    class OutForDeliveryState
    class DeliveredState
    ShipmentState <|.. BookedState
    ShipmentState <|.. InTransitState
    ShipmentState <|.. OutForDeliveryState
    ShipmentState <|.. DeliveredState
    Shipment o-- ShipmentState : current phase

    class ShipmentStatus {
        <<enumeration>>
        BOOKED
        IN_TRANSIT
        OUT_FOR_DELIVERY
        DELIVERED
    }
    ShipmentState ..> ShipmentStatus : reports

    class TrackingEvent {
        -Instant timestamp
        -String location
        -ShipmentStatus status
    }
    Shipment *-- TrackingEvent : route history

    class ShipmentStatusListener {
        <<interface>>
        +onStatusChanged(Shipment, ShipmentStatus, ShipmentStatus) void
    }
    class Customer {
        -String id
        -String name
        -String email
        -String phone
    }
    ShipmentStatusListener <|.. Customer
    Shipment --> ShipmentStatusListener : notifies
    Shipment --> Customer : sender
    Shipment --> Customer : receiver

    class ShipmentRepository {
        <<interface>>
        +findByTrackingNumber(String) Shipment
        +save(Shipment) void
    }
    class InMemoryShipmentRepository
    ShipmentRepository <|.. InMemoryShipmentRepository
    Shipment ..> ShipmentRepository
```

---

## Tool-composition summary

| Fork | Tool retrieved | Level | Why *this* tool |
|---|---|---|---|
| status is a lifecycle | **State** | L4 | same object acts differently per phase |
| status labels are a closed set | `enum` | L1 | closed vocabulary, compiler-checked |
| scans accumulate into a route | `List` (of `TrackingEvent`) | L2 | append-only ordered history |
| an event is a historical fact | `record` / immutable object | L1 / L3 | the audit trail must never change |
| a change must reach sender & receiver | **Observer** | L4 | subject publishes to interface-only listeners |
| shipment references people it doesn't own | **Association** (lifetime test) | N / L3 | reference, not ownership |
| "track this number" lookup | **Repository** + `HashMap` index | L4 / L2 | storage behind a port, keyed lookup |

---

## Rote traps to avoid

- ❌ Opening with "we'll use State + Observer + Repository" before observing *why* (a lifecycle, a fan-out to interested parties, a swappable lookup).
- ❌ Modeling status as a `String` (`"delivered"` vs `"Delivered"`) or a `boolean delivered` — the four phases and the illegal transitions need a typed set and a state machine.
- ❌ Storing one `currentLocation` string and overwriting it on each scan — that destroys the route history the whole product is built on; append to a `List<TrackingEvent>` instead.
- ❌ Making `Shipment` call `sender.sendEmail()` / `receiver.sendSms()` directly — the domain gets welded to two parties and one channel; publish to `ShipmentStatusListener`s instead.
- ❌ Treating a logged `TrackingEvent` as mutable — an audit trail whose entries can be edited stops being evidence; make it a `record`.
