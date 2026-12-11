# WebSocket Chat Server — Thought Tree (with LLD-tool retrieval)

🔙 [Back to LLD Problem Solutions](./README.md) · [Back to the tool catalog](../tool-catalog.md)

> **Problem (verbatim, thin)**: "Design a WebSocket-based chat server — manage live connections and route messages between users."

---

## Seed — observe, don't abstract

> "What does a chat server *do*? A client opens a connection; the server must **remember it** so it can push messages later. When one client sends a message, the server must decide **who receives it** and deliver. When a client leaves, the server must **forget it**. So the verbs are **connect** (register the socket), **send** (route a message), and **disconnect** (unregister) — and the core is a **registry of live connections** plus a **routing decision**. Nothing else is given."

---

## The thought stream (with tool retrieval)

### Thought 1 — the server must remember every live connection → a concurrent registry

> "To push to user X, I need X's open socket. So there is a shared map `sessionId → connection`, read and written by every thread that handles a connect/send/disconnect."

**Clarifying question #1 — "Is this single-connection or many concurrent connections?"**

*Observation that birthed it:* connections arrive and die constantly, from many clients at once — the registry is shared mutable state.

**The fork:** single-threaded → a plain `HashMap`; concurrent → a thread-safe map.

🧰 **Retrieve: `ConcurrentHashMap` [L2]** — `sessionId → Connection`. Individual ops are atomic (safe `put/remove/get`), and compound needs are handled by its atomic `computeIfAbsent/remove(k,v)` methods.

### Thought 2 — a message fans out to many → observer / pub-sub

> "A message to a room must reach N connections; a status change must notify subscribers. That's *one source, many listeners*, and the source must not know who the listeners are."

**Clarifying question #2 — "Who receives a message — one user, a room, or everyone?"**

*Observation that birthed it:* delivery is one-to-many, and the sender is decoupled from the recipients.

**The fork:** hardcoded recipients → coupling; decoupled → a subscription model.

🧰 **Retrieve: Observer [L4]** (in-process) or **Pub/Sub [L4]** (cross-process) — a `Room`/`Topic` is the subject; `Connection`s subscribe; the subject publishes to listeners it knows only by interface.

### Thought 3 — many sockets, but threads are expensive → pool + queue

> "Hundreds of connections each produce messages. Spawning one thread per connection dies at scale; you want a fixed set of workers draining a queue of incoming messages."

**Clarifying question #3 — "How do we process messages without a thread per connection?"**

*Observation that birthed it:* connections vastly outnumber the threads you can afford; work must be queued and drained.

**The fork:** thread-per-connection → unbounded; workers-over-a-queue → bounded.

🧰 **Retrieve: `ExecutorService` / thread pool [L1/L3] + `BlockingQueue` [L2] + producer-consumer [L4]** — producers (connection readers) enqueue; a fixed worker pool drains.

### Thought 4 — a client's messages must stay in order → a per-connection queue

> "If I send 'A' then 'B', the server must deliver 'A' then 'B'. A single shared queue processed by many workers would let B overtake A."

**Clarifying question #4 — "Does per-connection order matter?"**

*Observation that birthed it:* chat reads as a timeline; reordering is visibly wrong.

**The fork:** best-effort → reordered chat; ordered → a FIFO per connection.

🧰 **Retrieve: `BlockingQueue` [L2] (FIFO)** — one outbound queue per connection, drained in order.

### Thought 5 — one connection manager → singleton

> "The registry and the dispatcher are one shared thing; two of them means two registries and lost messages."

**Clarifying question #5 — "One manager, or many?"**

🧰 **Retrieve: Singleton [L4]** — `ConnectionManager.getInstance()` owning the registry and the dispatch.

### Thought 6 — "send" means different things → routing strategy

> "'Send' is not one rule: direct to one user, fan-out to a room, or broadcast to everyone. The routing varies."

**Clarifying question #6 — "Is routing fixed or multi-mode?"**

*Observation that birthed it:* the destination policy differs by message type.

**The fork:** a big `if/else` on target type → brittle; a swappable router → clean.

🧰 **Retrieve: Strategy [L4]** — `RoutingStrategy` (`DirectRouting`, `RoomRouting`, `BroadcastRouting`).

### Thought 7 — each connection's outbound buffer is touched by one writer → confinement

> "If exactly one thread (the connection's writer) owns its outbound queue, then there is no race on that queue — no lock needed, by construction."

**Clarifying question #7 — "Can we remove sharing instead of locking it?"**

*Observation that birthed it:* not all shared state needs a lock; some can be *confined* to one thread.

**The fork:** lock every queue → contention; confine → no lock.

🧰 **Retrieve: thread confinement [L3]** — one writer per connection's send buffer; the registry is the *only* lock-contended structure.

### Thought 8 — a retried send may deliver twice → idempotency

> "If the client retries (network blip), the same logical message may be routed twice. The receiver must not show a duplicate."

**Clarifying question #8 — "Do we deduplicate retries?"**

*Observation that birthed it:* retries + at-least-once delivery → duplicates.

**The fork:** ignore → duplicate bubbles; dedup → one delivery per logical message.

🧰 **Retrieve: idempotency key [L3]** — each message carries a client-generated id; the receiver (or a per-connection dedup set) skips already-seen ids.

---

## The collapse: tree → class diagram

```mermaid
classDiagram
    class Connection {
        -String sessionId
        -BlockingQueue~Message~ outbound
        +send(Message) void
        +close() void
    }
    class ConnectionManager {
        -ConcurrentHashMap~String, Connection~ connections
        +register(Connection) void
        +unregister(String) void
        +get(String) Connection
        +route(Message) void
    }
    ConnectionManager o-- Connection : owns registry

    class MessageRouter {
        <<interface>>
        +route(Message) void
    }
    class DirectRouting
    class RoomRouting
    class BroadcastRouting
    MessageRouter <|.. DirectRouting
    MessageRouter <|.. RoomRouting
    MessageRouter <|.. BroadcastRouting
    ConnectionManager o-- MessageRouter

    class Room {
        -List~Connection~ subscribers
        +subscribe(Connection) void
        +publish(Message) void
    }
    Room o-- Connection : notifies

    class WorkerPool {
        -BlockingQueue~Message~ inbound
        +submit(Message) void
    }
    WorkerPool ..> MessageRouter : drains to
```

---

## Tool-composition summary

| Fork | Tool retrieved | Level | Why *this* tool |
|---|---|---|---|
| remember live connections | `ConcurrentHashMap` | L2 | shared `sessionId → socket` map, atomic ops |
| one-to-many delivery | **Observer / Pub-Sub** | L4 | decoupled subject → listeners |
| many sockets, few threads | **thread pool** + `BlockingQueue` + **producer-consumer** | L1/L2/L4 | bounded workers drain a queue |
| per-connection order | `BlockingQueue` (FIFO) | L2 | one outbound queue per connection |
| one manager | **Singleton** | L4 | single registry + dispatcher |
| routing varies | **Strategy** | L4 | swappable destination policy |
| remove the race instead of locking it | **thread confinement** | L3 | one writer per connection buffer |
| retries deliver twice | **idempotency key** | L3 | dedup by message id |

---

## Rote traps to avoid

- ❌ Opening with "we'll use Observer + Singleton + a thread pool" before observing *why* (one-to-many delivery, one shared registry, many sockets / few threads).
- ❌ `HashMap` for the connection registry — it's written from many threads; use `ConcurrentHashMap`.
- ❌ Thread-per-connection at scale — unbounded; a bounded worker pool over a queue is the tool.
- ❌ Locking every per-connection buffer when the writer can simply be **confined** to one thread.
- ❌ Treating "send" as one method when routing is genuinely multi-mode (direct / room / broadcast).
