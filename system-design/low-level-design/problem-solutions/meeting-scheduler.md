# Meeting Scheduler — Thought Tree (with LLD-tool retrieval)

🔙 [Back to LLD Problem Solutions](./README.md) · [Back to the tool catalog](../tool-catalog.md)

> **Problem (verbatim, thin)**: "Design a meeting scheduler (Google Calendar-lite)."

---

## Seed — observe, don't abstract

> "Before a single class, what *does* a meeting scheduler do? Someone books a meeting: they name a time range, list some attendees, and ask for a room. I must find a room that is **free across that whole range** and big enough for the headcount, and I must not hand the same room to two overlapping meetings — nor double-book a person into two overlapping meetings. So the verbs are **book**, **check overlap**, **match room** (to capacity), and **track invite status**. The central stateful thing is not a room or a person alone — it is a room's **booked time ranges** (and a person's), where two meetings conflict exactly when their ranges overlap. Nothing else is given."

Two things to hold: **book / check overlap / match room / track invite status** are the verbs, and the **booked time ranges** of a room — and of a person — are the stateful thing, plus the fact that room matching varies.

---

## The thought stream (with tool retrieval)

### Thought 1 — "is this room free 10–11?" is a range query → the overlap test

> "A room is not 'free' or 'busy' as one flat fact. It is free *over some time ranges* and committed *over others*. Booking 10:00–11:00 conflicts with an existing 10:30–11:30, but not with one ending exactly at 10:00. So a room's availability is a *set of booked `[start, end)` intervals*, and 'can I book this room?' is an **overlap test** against that set."

**Clarifying question #1 — "Is a room a boolean, or a set of booked intervals where two intervals may overlap?"**

*Observation that birthed it:* a boolean `isFree` can't say "free at 10, busy at 11" — availability is a *range* question, and the conflict is interval overlap, not flag equality.

**The fork:** `boolean isFree` → too weak (one room holds many non-overlapping bookings); a sorted range index → each room keeps its booked intervals, and a new span is checked by probing its neighbors.

🧰 **Retrieve: TreeMap [L2]** — `TreeMap<Instant, Instant>` per room, keyed by `start` → `end`; `floorEntry(start)` (the last booking starting at or before the new one) and `ceilingEntry(start)` (the first starting at or after) give the two neighbors, turning overlap detection into an O(log n) probe. It is an in-memory range index — exactly the "sorted backing map" the catalog names.

### Thought 2 — a meeting's span is a value, not an entity → immutable interval

> "A meeting is not a pair of loose timestamps. `start` and `end` travel together, must satisfy `start < end`, and two intervals are equal when their endpoints are equal. That is a *value*: it has no id of its own, and two meetings that happen to span the same time share the same interval value."

**Clarifying question #2 — "Is an interval an entity with identity, or a value defined entirely by its endpoints?"**

*Observation that birthed it:* the interval carries an invariant (`start < end`) and equality-by-value, and nothing about it needs identity.

**The fork:** two loose fields everywhere → the invariant can be violated and equality is broken; a value type → one place enforces `start < end` and value equality.

🧰 **Retrieve: `record` [L1] + immutable object [L3]** — `record Interval(Instant start, Instant end)` with a compact constructor that rejects `start >= end`; the record supplies value-based `equals()`/`hashCode()` and immutability for free. Once built, an interval never mutates, so a booked interval can be shared safely across the calendar and the meeting.

### Thought 3 — "match room" is a policy → strategy

> "'Find me a room' is not one rule. It could be *any room that seats everyone*, or *the smallest room that still fits* (to spare the big ones), or *the room with the best equipment*. Each is a different matching policy, and the caller should not care which one runs."

**Clarifying question #3 — "Is the room-matching rule fixed, or must it vary?"**

*Observation that birthed it:* matching a room to (free interval + headcount) is a policy that differs by product need and will change over time.

**The fork:** hardcode "first room with capacity ≥ attendees" → brittle; make it swappable → an interface with pluggable implementations.

🧰 **Retrieve: Strategy [L4]** — `RoomMatchStrategy` interface with `findRoom(List<MeetingRoom>, Interval, int attendees)`; `AnyFreeRoomStrategy` returns the first free room with enough seats, `SmallestFitsStrategy` returns the smallest such room. A family of swappable algorithms behind one interface, picked at runtime.

### Thought 4 — an invite response is a closed set → enum

> "When a meeting is booked, each attendee is invited and must answer. The answer is always one of exactly three things: **ACCEPTED**, **DECLINED**, or **TENTATIVE** (not yet answered). The set is closed and fixed at build time, and the rest of the design — the meeting's attendee list, the final headcount — keys on it."

**Clarifying question #4 — "Is an attendee's response an open string, or a closed, known set?"**

*Observation that birthed it:* the valid statuses are finite and fixed, and they act as a *key* the rest of the design references; an open string is one typo away from a phantom status.

**The fork:** an open string → typos and silent new statuses; a closed `enum` → a compile-time set, with `InviteStatus.ACCEPTED / DECLINED / TENTATIVE`.

🧰 **Retrieve: `enum` [L1]** — `enum InviteStatus { ACCEPTED, DECLINED, TENTATIVE }`; the `Meeting` carries `Map<User, InviteStatus>` and the scheduler counts `ACCEPTED` for the final headcount. The enum is the *closed set*; nothing else needs to vary.

### Thought 5 — the overlap test runs on two axes → calendar, owned

> "The same 'is it free over this interval?' question is asked twice: once about the *room* (two meetings must not share a room) and once about the *person* (one person can't be in two meetings at once). So each `MeetingRoom` and each `User` owns a **Calendar** — its own `TreeMap` of booked intervals — and `book` must pass *both* overlap checks. The calendar dies with its owner: a deleted room's bookings go with it."

**Clarifying question #5 — "Does the calendar belong to its owner, or float independent of it?"**

*Observation that birthed it:* the lifetime test — if the room/user is deleted, the calendar's ranges go with it — and the fact that the range index is instantiated *twice* (the room axis and the attendee axis), not once.

**The fork:** a free-floating global calendar → one structure can't separate "this room's bookings" from "this person's meetings"; ownership → each owner holds its own calendar.

🧰 **Retrieve: Composition [N] (via the lifetime test [L3])** — `MeetingRoom *-- Calendar` and `User *-- Calendar`. The `TreeMap` from Thought 1 is reused on the second axis — the catalog's own note that a tool recurs under different cues.

### Thought 6 — two organizers race for the last room → concurrency

> "If two organizers read 'room A is free at 10–11' and both book it, you double-book. Booking is a **check-then-act** hazard: the read (is it free?) and the write (insert the interval) must be one atomic step, and scheduling is inherently concurrent — many people book at once."

**Clarifying question #6 — "Single-threaded, or concurrent?"**

*Observation that birthed it:* `check(isFree) → act(insert interval)` is the classic race shape, and two users can target the same room at the same time.

**The fork:** single-threaded → no guard; concurrent → guard the shared calendar.

🧰 **Retrieve: `synchronized` / `ReentrantLock` [L1] + `ConcurrentHashMap` [L2]** — lock the calendar's overlap-check-and-insert (or back the room index with `ConcurrentHashMap`, where a compound operation is the atomic unit) so two `isFree? → book` calls cannot interleave.

### Thought 7 — "book" is a fixed sequence, not a single step → facade

> "'Book' is not one operation. It is *check the room's calendar, check every attendee's calendar, match a room by capacity, create the meeting, and attach the invite statuses* — a fixed sequence over several collaborators. Every caller of the scheduler needs that whole sequence; nobody should hand-assemble it."

**Clarifying question #7 — "Is 'book' one method, or a sequence callers must assemble themselves?"**

*Observation that birthed it:* booking orchestrates several collaborators in a fixed order, and that order is the scheduler's job, not the caller's.

**The fork:** expose the raw steps → callers repeat the sequence and can get it wrong; one entry point → the scheduler owns the sequence.

🧰 **Retrieve: Facade [L4]** — `MeetingScheduler.book(title, interval, attendees)` is the single entry point over `Calendar` (overlap), `RoomMatchStrategy` (match), `Meeting` (create), and `InviteStatus` (attach). One simple facade over several collaborators in a fixed order.

---

## The collapse: tree → class diagram

```mermaid
classDiagram
    class Interval {
        <<record>>
        -Instant start
        -Instant end
        +overlaps(Interval) boolean
    }

    class Meeting {
        -String id
        -String title
        -Interval interval
        -MeetingRoom room
        -User organizer
        -Map~User, InviteStatus~ attendeeStatus
    }
    Meeting ..> Interval
    Meeting ..> MeetingRoom
    Meeting ..> User
    Meeting ..> InviteStatus

    class Calendar {
        -TreeMap~Instant, Instant~ bookedRanges
        +isFree(Interval) boolean
        +book(Interval) void
        +release(Interval) void
    }

    class MeetingRoom {
        -String id
        -String name
        -int capacity
        -Calendar calendar
    }
    MeetingRoom *-- Calendar

    class User {
        -String id
        -String name
        -Calendar calendar
    }
    User *-- Calendar

    class MeetingScheduler {
        -RoomMatchStrategy roomMatchStrategy
        -Map~String, MeetingRoom~ rooms
        +book(String, Interval, List~User~) Meeting
        +isFree(MeetingRoom, Interval) boolean
    }
    MeetingScheduler ..> RoomMatchStrategy
    MeetingScheduler ..> MeetingRoom
    MeetingScheduler ..> Meeting

    class RoomMatchStrategy {
        <<interface>>
        +findRoom(List~MeetingRoom~, Interval, int) MeetingRoom
    }
    class AnyFreeRoomStrategy
    class SmallestFitsStrategy
    RoomMatchStrategy <|.. AnyFreeRoomStrategy
    RoomMatchStrategy <|.. SmallestFitsStrategy

    class InviteStatus {
        <<enum>>
        ACCEPTED
        DECLINED
        TENTATIVE
    }
```

---

## Tool-composition summary

| Fork | Tool retrieved | Level | Why *this* tool |
|---|---|---|---|
| "free 10–11?" is a range question | `TreeMap` | L2 | in-memory range index; a two-neighbor probe is the overlap test |
| an interval is a value with an invariant | `record` + immutable object | L1 / L3 | value equality + `start < end` enforced once, shared safely |
| "match room" is a policy | **Strategy** | L4 | swappable matching algorithm behind one interface |
| invite response is a closed set | `enum` | L1 | compile-time set the meeting and headcount key on |
| calendar dies with its owner, and is used twice | **Composition** (lifetime test) | N / L3 | part-dies-with-whole; the index recurs on room + attendee axes |
| two users, one room | `synchronized`/`ReentrantLock` + `ConcurrentHashMap` | L1 / L2 | make check-then-act atomic |
| "book" is a fixed sequence | **Facade** | L4 | one entry point over several collaborators |

---

## Rote traps to avoid

- ❌ Opening with "we'll use TreeMap + Strategy + enum + Facade" before observing *why* (range overlap, swappable matching, a closed status set, a fixed booking sequence).
- ❌ Modeling a room (or a person) as `boolean isFree` — it can't express "free at 10, booked at 11"; availability is a *set of booked intervals*.
- ❌ Checking for a conflict by scanning every meeting in a list — a `TreeMap` keyed by start turns overlap into a two-neighbor probe.
- ❌ Checking only the room and forgetting the attendee — a meeting needs *both* the room free and every attendee free; the overlap test runs on two axes.
- ❌ Modeling the invite response as a `String status` — it lets `"maybe-later"` in as a silent fourth status; the set is exactly ACCEPTED / DECLINED / TENTATIVE.
- ❌ Hardcoding "first room with enough seats" — matching is a policy that varies (smallest-fits vs any-free); it is a Strategy, not a constant.
