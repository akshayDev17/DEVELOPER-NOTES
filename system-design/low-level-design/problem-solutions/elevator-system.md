# Elevator System — Thought Tree (with LLD-tool retrieval)

🔙 [Back to LLD Problem Solutions](./README.md) · [Back to the tool catalog](../tool-catalog.md)

> **Problem (verbatim, thin)**: "Design an elevator system."

---

## Seed — observe, don't abstract

> "Before a single class, what *does* an elevator do? A rider on some floor presses a button to **request a ride**; the car must decide which floor to serve next, **move** there floor by floor, and on arrival **open and close its doors** so riders can step in and out. Riders already inside press floor buttons too, and those requests land in the same queue as the waiting riders outside. So the verbs are **request** (enqueue a pickup or drop-off), **move** (transition between floors in a direction), and **open/close doors** (a timed, safety-gated phase) — and the core is a **car that cycles through a handful of phases while draining a queue of pending requests**. Nothing else is given."

Two things to hold: **request / move / open-close** are the verbs, and the **car** is a stateful machine draining queued requests.

---

## The thought stream (with tool retrieval)

### Thought 1 — the car cycles through phases, not flags → state

> "An elevator car is not 'a position plus a few booleans'. It is **Idle** (parked, doors shut), **MovingUp**, **MovingDown**, and **DoorsOpen** — and the allowed actions differ per phase: you cannot open the doors while moving, and you cannot move while the doors are open. The same object behaves differently depending on the phase it is in."

**Clarifying question #1 — "Is the car a position plus flags, or does it have phases with phase-specific rules?"**

*Observation that birthed it:* "move with doors open" must be illegal — behaviour is phase-dependent, not a property of the numbers.

**The fork:** `int floor + boolean doorsOpen + boolean moving` → weak (permits illegal combinations); phases → each phase is its own class that allows only its own transitions.

🧰 **Retrieve: State [L4]** — `ElevatorCar` holds a `CarState` (interface) and delegates to `IdleState` / `MovingUpState` / `MovingDownState` / `DoorsOpenState`; the car moves itself between states. (For a machine-coding round you may collapse this to an **enum + guarded transitions [L1]**, but State is the honest tool for phase-specific behaviour.)

### Thought 2 — direction is a closed set → enum

> "The car only ever moves `UP` or `DOWN`, plus `IDLE` when parked. That is a closed set of two or three values that must never be a free-form string or a magic `int`."

**Clarifying question #2 — "Is direction a fixed small set, or an open value?"**

*Observation that birthed it:* a value like `"sideways"` or `7` should be unrepresentable — the set is known and closed.

**The fork:** `String dir` / `int dir` → invalid states representable; enum → the compiler and `switch` exhaustiveness enforce the closed set.

🧰 **Retrieve: `enum` [L1]** — `enum Direction { UP, DOWN, IDLE }`. The domain enum both the State machine and the dispatch algorithm read, so a request can carry a direction and the car can flip it at the ends of the shaft.

### Thought 3 — requests arrive from everywhere at once → queue + producer-consumer

> "Riders press buttons on many floors and inside the car, at arbitrary times. Each press is an independent event produced by a different source (a floor panel, a car panel), and all of them land in one shared queue that the controller drains. The producers (panels) outpace the consumer (one car) — work must buffer, not block the panels."

**Clarifying question #3 — "Do requests arrive concurrently from many sources, or sequentially?"**

*Observation that birthed it:* button presses are inherently concurrent events; the controller is a single consumer.

**The fork:** handle each press inline → panels block and requests interleave badly; buffer them → a bounded queue that producers `put` into and the controller `take`s from.

🧰 **Retrieve: `BlockingQueue` [L2] + producer-consumer [L4]** — a thread-safe bounded buffer; `put()` blocks when full (backpressure), `take()` blocks when empty (the controller idles). This is the shape the concurrency module names *producer-consumer*.

### Thought 4 — requests aren't FIFO → a priority structure

> "A request is not 'next in line'. If the car is at floor 2 moving up and a rider at floor 1 presses down, serving that request *first* wastes a trip. Requests must be ordered by target floor and direction, not by arrival time — 'soonest and in the current direction' wins."

**Clarifying question #4 — "Is the next request the oldest, or the nearest in the current direction?"**

*Observation that birthed it:* arrival order is the wrong key; the right key is the car's position and direction.

**The fork:** FIFO → wasted trips; ordered by floor/direction → a priority structure that hands out the next serveable request.

🧰 **Retrieve: `Min-Heap` [L2]** (or `PriorityBlockingQueue` [L2] for the concurrent, thread-safe version) — requests keyed by a comparator that ranks "in the current direction, nearest floor first"; `poll()` yields the next request to serve.

### Thought 5 — "which request next" is a policy → strategy

> "'Pick the next request' is not one rule. **FCFS** serves in arrival order; **SCAN** sweeps up to the top, then down to the bottom, like a disk arm; **LOOK** sweeps only as far as the farthest outstanding request, then reverses. The algorithm is a product decision that changes with the building."

**Clarifying question #5 — "Is the dispatch algorithm fixed, or must it vary (FCFS vs SCAN vs LOOK)?"**

*Observation that birthed it:* "which floor next" is a swappable algorithm, independent of the car's mechanics.

**The fork:** hardcode one → brittle and impossible to compare; swappable → an interface with pluggable implementations.

🧰 **Retrieve: Strategy [L4]** — `DispatchStrategy` interface with `FCFSDispatch` / `SCANDispatch` / `LOOKDispatch`. The controller holds a strategy and asks it which request to serve next; the car's motion and the request queue don't change when the policy does.

### Thought 6 — one car or a bank → thread pool

> "A single car runs one control loop: decide → move → open → close → decide again. But a building is often a *bank* of several cars, each running that same loop against the shared request queue. Spawning a thread per button press dies; so does one thread blocking on the whole bank."

**Clarifying question #6 — "One elevator, or a bank of N sharing one controller?"**

*Observation that birthed it:* each car runs the same control loop, and the number of cars is small and bounded.

**The fork:** thread-per-request → unbounded; one thread for everything → cars wait on each other; a bounded pool → one worker per car drains the shared queue.

🧰 **Retrieve: thread pool [L3]** (via `ExecutorService` [L1]) — a fixed set of workers, one per car, each running the same decide→move→serve loop and pulling from the shared `BlockingQueue`. Bounded, reused, and the pool owns thread lifecycle.

### Thought 7 — one controller → singleton

> "The controller — the thing that owns the request queue, the current dispatch strategy, and the car(s) — is one shared truth. Two `ElevatorController` objects would mean two queues and two different answers to 'where is the car?'."

**Clarifying question #7 — "One controller, or many?"**

*Observation that birthed it:* the controller is a single shared resource, not a per-request object.

**The fork:** many → split-brain; one → enforce a single instance.

🧰 **Retrieve: Singleton [L4]** (thread-safe via **enum singleton [L3]** or **initialization-on-demand holder [L3]**) — `ElevatorController.getInstance()`.

---

## The collapse: tree → class diagram

```mermaid
classDiagram
    class Direction {
        <<enumeration>>
        UP
        DOWN
        IDLE
    }

    class ElevatorCar {
        -int currentFloor
        -Direction direction
        -CarState state
        +requestFloor(int floor) void
        +move() void
        +openDoors() void
        +closeDoors() void
    }
    class CarState {
        <<interface>>
        +move(ElevatorCar) void
        +openDoors(ElevatorCar) void
        +closeDoors(ElevatorCar) void
    }
    class IdleState
    class MovingUpState
    class MovingDownState
    class DoorsOpenState
    CarState <|.. IdleState
    CarState <|.. MovingUpState
    CarState <|.. MovingDownState
    CarState <|.. DoorsOpenState
    ElevatorCar o-- CarState
    ElevatorCar --> Direction

    class Request {
        -int floor
        -Direction direction
    }

    class DispatchStrategy {
        <<interface>>
        +next(queue, currentFloor, direction) Request
    }
    class FCFSDispatch
    class SCANDispatch
    class LOOKDispatch
    DispatchStrategy <|.. FCFSDispatch
    DispatchStrategy <|.. SCANDispatch
    DispatchStrategy <|.. LOOKDispatch

    class ElevatorController {
        -PriorityBlockingQueue~Request~ requests
        -DispatchStrategy strategy
        -List~ElevatorCar~ cars
        +requestRide(int floor, Direction dir) void
        +run() void
    }
    ElevatorController o-- DispatchStrategy
    ElevatorController *-- ElevatorCar
    ElevatorController o-- Request : queues
```

---

## Tool-composition summary

| Fork | Tool retrieved | Level | Why *this* tool |
|---|---|---|---|
| car cycles through phases | **State** | L4 | behaviour varies by lifecycle phase |
| direction is a closed set | `enum` | L1 | invalid directions unrepresentable |
| requests arrive concurrently | `BlockingQueue` + **producer-consumer** | L2 / L4 | bounded thread-safe buffer with backpressure |
| requests aren't FIFO | `Min-Heap` (→ `PriorityBlockingQueue`) | L2 | order by floor/direction, not arrival |
| which request next is a policy | **Strategy** | L4 | swappable FCFS / SCAN / LOOK |
| one car or a bank | **thread pool** (+ `ExecutorService`) | L3 / L1 | one bounded worker per car |
| one controller | **Singleton** (+ enum singleton) | L4 / L3 | single shared controller truth |

---

## Rote traps to avoid

- ❌ Opening with "we'll use State + Strategy + Singleton + a heap" before observing *why* (phase-specific behaviour, swappable dispatch, one shared controller, ordered requests).
- ❌ Modeling the car as `int floor + boolean doorsOpen + boolean moving` before noticing its lifecycle — a boolean lets you "move with the doors open".
- ❌ `Direction` as a `String`/`int` when it's a closed `UP`/`DOWN` set that `enum` should make wrong-values unrepresentable.
- ❌ A plain FIFO queue for requests when the key is floor-and-direction — use a `Min-Heap` / `PriorityBlockingQueue`.
- ❌ Hardcoding SCAN (or FCFS) into the controller when dispatch is a swappable policy that varies by building.
