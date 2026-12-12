# Pub-Sub Broker — Thought Tree (with LLD-tool retrieval)

🔙 [Back to LLD Problem Solutions](./README.md) · [Back to the tool catalog](../tool-catalog.md)

> **Problem (verbatim, thin)**: "Design a pub-sub message broker (Kafka-lite)."

---

## Seed — observe, don't abstract

> "Before any class, what *does* a pub-sub broker do? A publisher writes a message to a named **topic** and is done — it does not wait for, or even know, the readers. Many **subscribers**, each registered to that topic, read the messages at their **own pace**; a slow subscriber falls behind without slowing the publisher or the others. So the verbs are **publish** (write to a topic), **subscribe** (register interest), **consume** (read and advance), and **track offset** (remember where each reader is). And the central object is the **topic** — a named channel of messages that decouples the writers from the readers in time and pace. Nothing else is given."

Two things to hold: **publish / subscribe / consume / track offset** are the verbs, and the **topic** is the decoupling point — a publisher never meets a subscriber, and each reader carries its own position.

---

## The thought stream (with tool retrieval)

### Thought 1 — one writer, many readers, neither knows the other → Observer

> "A publisher calls `publish(topic, message)` and returns; it never holds a reference to the readers. Meanwhile ten subscribers each get the message. The writer must not know who is listening, and the listeners must not know about each other."

**Clarifying question #1 — "Does the publisher know its subscribers?"**

*Observation that birthed it:* delivery is one-to-many and decoupled — the writer is finished the moment it writes.

**The fork:** hardcode recipients → coupling; a subscription model → the publisher writes to a topic, subscribers register with it.

🧰 **Retrieve: Observer [L4]** (in-process) / **Pub/Sub [L4]** (broker-mediated) — the `Topic` is the subject: `subscribe(Subscriber)` registers listeners known only by interface, and `publish(Message)` fans out to them. Pub/Sub is the same idea with the broker as the middleman that removes every writer→reader coupling.

### Thought 2 — one queue is one lane → partition for parallelism

> "If a topic is a single ordered queue, every consumer contends for the same sequence and there is only one lane — one slow reader stalls the rest. But a hot topic must be readable by many consumers at once."

**Clarifying question #2 — "Is a topic one queue, or is it split?"**

*Observation that birthed it:* a single ordered log is a single-lane bottleneck; parallelism needs many lanes.

**The fork:** one queue → serialized consumers; split → each partition is an independent ordered lane.

🧰 **Retrieve: partition (append-only ordered log) [L2]** — a `Topic` is divided into `Partition`s; each partition is an ordered, append-only sequence of messages, and the partition count is the parallelism ceiling (a partition is consumed by at most one reader at a time).

### Thought 3 — every reader at its own pace → offset

> "The publisher writes at its own rate; a slow subscriber must be able to fall behind and later resume exactly where it stopped — without the broker re-sending from the start or skipping what it missed. So 'where am I' is a property of the reader, not of the topic."

**Clarifying question #3 — "Do consumers read in lock-step, or independently?"**

*Observation that birthed it:* "each reads at their own pace" means the topic cannot hold one shared position; position is per-consumer.

**The fork:** a single shared cursor → a slow reader drags everyone; a per-consumer position → each reader owns its place.

🧰 **Retrieve: offset tracking [L3]** — each consumer keeps an **offset** (a monotonic position into its partition), the replay-position cursor; the same stable-position-key idea as cursor (keyset) pagination [L3], applied to a log so a reader can pause, crash, and resume without loss or duplication. (Where the offset is *committed* — before or after processing — is what separates at-most-once from at-least-once.)

### Thought 4 — "many subscribers" is two different goals → consumer group

> "'Many subscribers' hides two different goals. One is fan-out: several *independent* consumers must each see the whole stream. The other is parallel work: within a team of consumers, the partitions must be divided so no message is processed twice. Those two goals need different machinery."

**Clarifying question #4 — "Do all subscribers read every message, or do they split the work?"**

*Observation that birthed it:* "many readers" is ambiguous — every message to everyone, versus divide-and-conquer.

**The fork:** one flat list of subscribers → either double-processing or single-file; a **consumer group** → each partition is assigned to exactly one consumer in the group (parallel, no overlap), while *different* groups each get the full stream (fan-out).

🧰 **Retrieve: Strategy [L4]** — *which* consumer gets *which* partition is a policy: a `PartitionAssignor` interface with `RangeAssignStrategy` / `RoundRobinAssignStrategy` / `StickyAssignStrategy`. The invariant the assignment must keep — **exactly one consumer per partition within a group** — is what turns "many readers" into load-balancing instead of duplicate work.

### Thought 5 — writer and readers run at different speeds → bounded buffer

> "A publisher can burst messages faster than the slowest consumer drains them. If the broker buffers without limit, one slow subscriber grows memory until the broker dies. The broker must hold the in-between work in a bounded buffer and apply backpressure."

**Clarifying question #5 — "Is the buffer between publisher and consumers unbounded, or capped?"**

*Observation that birthed it:* publish and consume run at different speeds, so something must hold the difference — and that something must not grow forever.

**The fork:** an unbounded queue → a slow reader kills the node; a bounded buffer → the queue caps, and overflow blocks (or drops, per the delivery contract).

🧰 **Retrieve: `BlockingQueue` [L2] + producer-consumer [L4]** — a bounded `BlockingQueue` (e.g. `ArrayBlockingQueue`) holds each partition's pending messages; `put` blocks the publisher at capacity and `take` blocks the consumer when empty. That is the producer-consumer pattern with backpressure built in.

### Thought 6 — delivery must not block the publisher → worker pool

> "If `publish` does the fan-out inline, the publisher waits on the slowest subscriber. Delivery is the slow part — it belongs on a fixed set of background workers, not on the caller's thread."

**Clarifying question #6 — "Does publish deliver synchronously, or hand off to workers?"**

*Observation that birthed it:* the publisher is done the moment it writes; delivering to each subscriber is separate, slower work.

**The fork:** inline delivery → the publisher's latency is the slowest reader's; a worker pool → publish enqueues and returns, workers drain the queue and deliver.

🧰 **Retrieve: thread pool [L3] + `ExecutorService` [L1]** — a fixed worker pool owns the delivery threads; the broker submits a delivery task per message and reuses threads instead of spawning one per message. (The same worker-pool idiom the Threads module teaches for "run queued tasks on N threads.")

### Thought 7 — a message is written once, read many times → immutable

> "Once published, a message must be the same bytes for every reader, even if readers consume it hours apart. If a reader could mutate the message in the log, it would corrupt what later readers see. So a message is fixed at publish time."

**Clarifying question #7 — "Can a message change after it is published?"**

*Observation that birthed it:* one writer, many readers, different times — a shared value that must not change.

**The fork:** mutable message → one reader's edit corrupts another's view; immutable → the value is fixed at construction and safe to share.

🧰 **Retrieve: immutable object [L3] / `record` [L1]** — `Message` is an immutable carrier (`record` with key, value, timestamp) fixed at construction; sharing it across threads needs no guard because no one can change it.

### Thought 8 — the broker must find topics by name, concurrently → registry

> "`publish("orders", m)` and `subscribe("orders", s)` both resolve a name to the same `Topic`. Publishers and subscribers hit this lookup from many threads at once, and topics are created and torn down while running."

**Clarifying question #8 — "One topic at a time, or many concurrent topics?"**

*Observation that birthed it:* the name→topic map is shared mutable state, written and read concurrently.

**The fork:** a plain `HashMap` → races on concurrent put/get; a thread-safe map → atomic single operations.

🧰 **Retrieve: `ConcurrentHashMap` [L2]** — the broker's `name → Topic` registry; `putIfAbsent` creates-or-gets a topic atomically, and `get` is lock-free.

---

## The collapse: tree → class diagram

```mermaid
classDiagram
    class Message {
        <<record>>
        -String key
        -String value
        -Instant timestamp
    }

    class Partition {
        -int id
        -BlockingQueue~Message~ log
        +append(Message) void
        +poll() Message
    }

    class Topic {
        -String name
        -List~Partition~ partitions
        +publish(Message) void
        +subscribe(Subscriber) void
    }
    Topic *-- Partition

    class Subscriber {
        <<interface>>
        +onMessage(Message) void
    }
    class Consumer {
        -long offset
        +consume() void
    }
    Subscriber <|.. Consumer
    Topic o-- Subscriber : notifies

    class PartitionAssignor {
        <<interface>>
        +assign(partitions, consumers) Map~Partition, Consumer~
    }
    class RangeAssignStrategy
    class RoundRobinAssignStrategy
    PartitionAssignor <|.. RangeAssignStrategy
    PartitionAssignor <|.. RoundRobinAssignStrategy

    class ConsumerGroup {
        -String id
        -PartitionAssignor assignor
        -Map~Partition, Consumer~ assignments
        -Map~Partition, long~ offsets
        +rebalance() void
    }
    ConsumerGroup o-- PartitionAssignor
    ConsumerGroup *-- Consumer

    class Publisher {
        +publish(Topic, Message) void
    }

    class Broker {
        -ConcurrentHashMap~String, Topic~ topics
        -ExecutorService deliveryPool
        +createTopic(name, partitions) Topic
        +publish(name, Message) void
        +subscribe(name, Subscriber) void
    }
    Broker *-- Topic
    Broker ..> ConsumerGroup
    Publisher ..> Broker
```

---

## Tool-composition summary

| Fork | Tool retrieved | Level | Why *this* tool |
|---|---|---|---|
| one writer, many decoupled readers | **Observer** (+ Pub/Sub) | L4 | subject fans out to listeners known only by interface |
| one queue is one lane | **partition (ordered log)** | L2 | split the topic into independent ordered lanes; the parallelism ceiling |
| each reader at its own pace | **offset tracking** (cursor) | L3 | per-consumer replay position, so pause/crash/resume loses nothing |
| "many readers" is ambiguous | **Consumer Group** + **Strategy** | L4 | exclusive partition assignment; policy picks who-gets-what |
| writer/reader speed mismatch | **`BlockingQueue`** + producer-consumer | L2 / L4 | bounded buffer with backpressure |
| delivery must not block publish | **thread pool** + `ExecutorService` | L3 / L1 | fixed workers drain the delivery queue |
| message shared across readers/times | **immutable object** / `record` | L3 / L1 | fixed at construction, safe to share |
| name→topic lookup, concurrent | **`ConcurrentHashMap`** | L2 | shared registry, atomic get/putIfAbsent |

---

## Rote traps to avoid

- ❌ Opening with "we'll use Observer + a thread pool + `ConcurrentHashMap`" before observing *why* (decoupled one-to-many, background delivery, a concurrent name→topic registry).
- ❌ Modeling a topic as one `List`/`Queue` and calling it done — a single ordered log is a one-lane bottleneck; partitioning is what makes it parallel.
- ❌ Treating "many subscribers" as one thing — fan-out (every message to every group) and parallel consumption (one consumer per partition within a group) are different; collapsing them double-delivers.
- ❌ Forgetting offsets — "each reads at its own pace" means position is per-consumer; without an offset a slow or crashed consumer replays from the start or misses messages.
- ❌ An unbounded buffer between publisher and consumers — a slow reader grows memory until the broker dies; the queue must be bounded (backpressure).
- ❌ A mutable `Message` — one reader's edit corrupts what a later reader sees; the log is append-only and messages are immutable.
