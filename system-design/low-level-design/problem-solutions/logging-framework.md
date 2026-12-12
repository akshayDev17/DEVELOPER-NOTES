# Logging Framework — Thought Tree (with LLD-tool retrieval)

🔙 [Back to LLD Problem Solutions](./README.md) · [Back to the tool catalog](../tool-catalog.md)

> **Problem (verbatim, thin)**: "Design a logging framework (Log4j-lite)."

---

## Seed — observe, don't abstract

> "Before a single class, what *does* a logging framework do? A line of application code calls `log(level, message)`; the framework decides, against a configured threshold, whether that message is important enough to write, and if so fans it out to one or more destinations (console, file, database). So the verbs are **log**, **filter by level**, and **write to a sink**, and the central object is the **message** — a `level` plus a `body` — whose level is the *decision* that routes it. Nothing else is given."

Three things to hold: **log** is the verb, the **level** decides whether anything is written, and a **sink** is where it lands — one call, one filter, one or more writes.

---

## The thought stream (with tool retrieval)

### Thought 1 — levels are an ordered family, not four labels → a chain

> "`DEBUG`, `INFO`, `WARN`, `ERROR` are not four unrelated labels; they are ordered by severity. 'Should this message be written?' is not one boolean — it is a walk down that order, and each level owns one step of the walk."

**Clarifying question #1 — "Is 'write or drop' a single threshold check, or a per-level decision?"**

*Observation that birthed it:* filtering by level is a series of "is it at least this severe?" checks that all live in the same fixed order.

**The fork:** a scattered `if (level >= threshold)` at every call site (or a growing `switch`) → the rule is duplicated and drifts; vs. an ordered chain where each node owns one level and its pass/stop decision.

🧰 **Retrieve: Chain of Responsibility [L4]** — `AbstractLogProcessor` with `DebugLogProcessor → InfoLogProcessor → WarnLogProcessor → ErrorLogProcessor`, each holding a `next` pointer and its own level. `log(level, msg)` enters at the head; each processor asks "is this message at my severity?" and either writes-and-forwards or drops — the pass/stop decision lives in the level, not in the caller. Add a level by inserting a node, never by editing a dispatcher.

### Thought 2 — where a message lands is a family of destinations → strategy

> "'Write it' is not one thing. A surviving message can go to the console, a rolling file, a database, or a socket — and a production system usually wants *several at once*. Where a message lands is a family of interchangeable behaviours, and the message must not know or care which one runs."

**Clarifying question #2 — "Is the destination fixed, or must it vary (and stack)?"**

*Observation that birthed it:* a sink is swappable and composable — console in dev, file in prod, both under test.

**The fork:** hardcode `System.out.println` in the logger → not swappable, can't stack; vs. one interface with many implementations held in a list.

🧰 **Retrieve: Strategy [L4]** — a `LogSink` (Appender) interface with `ConsoleSink` / `FileSink` / `DatabaseSink`. The logger holds a `List<LogSink>` and fans the message out to each; every sink is interchangeable behind the same `write(LogMessage)`.

### Thought 3 — every class logs, and they must share one configuration → singleton

> "Every class in the system logs, and they must all agree on one configuration — one threshold, one set of sinks. If each class builds its own logger, you get N instances, each with its own (stale) settings, and a config change applied in one place never reaches the rest."

**Clarifying question #3 — "One shared logger, or many independent ones?"**

*Observation that birthed it:* the logger is a single shared service holding shared configuration, not a per-caller object.

**The fork:** many → config drift; one → enforce a single instance behind a global access point.

🧰 **Retrieve: Singleton [L4]** (thread-safe via **initialization-on-demand holder [L3]** or **enum singleton [L3]**) — `Logger.getInstance()`, with `LogManager` as the global access point (`LogManager.getLogger()`) that also owns configuration.

### Thought 4 — the message is read by many sinks → immutable value object

> "A message is more than text: it carries a level, a timestamp, the emitting class, and maybe a throwable. It is built once and read by every sink — possibly on a different thread — so it must never change after construction."

**Clarifying question #4 — "Is the message a bare `String`, or a structured, immutable record?"**

*Observation that birthed it:* the same message flows to many sinks concurrently; a mutable message is a race.

**The fork:** a mutable `String` → each sink re-derives timestamp/caller and they can step on each other; vs. an immutable carrier.

🧰 **Retrieve: record [L1] / immutable object [L3]** — `LogMessage(level, timestamp, message, throwable?)` as a value object; fields are final, so once published it needs no further guard.

### Thought 5 — config name → concrete sink is construction → factory

> "Configuration says `appender=file`, `appender=db`, `appender=console`. Turning a name into the right `LogSink` is a *creation* decision, and it appears wherever configuration is loaded — not just in one place."

**Clarifying question #5 — "Where does the name→sink mapping live?"**

*Observation that birthed it:* the type→concrete mapping is a repeated `switch` that should live in exactly one place.

**The fork:** scattered `new FileSink(...)` in the config parser → every caller couples to concrete sinks; vs. a factory owning the switch.

🧰 **Retrieve: Factory [L4]** — `LogSinkFactory.create(type)` maps `"console" | "file" | "db"` to the concrete sink; add a sink type by touching only the factory (the OCP-friendly shape).

### Thought 6 — many threads, one file → mutual exclusion

> "Logging is concurrent by nature — every thread in a running service logs. Two threads writing to the same file sink at once interleave their lines or corrupt the file; and the singleton itself must not be constructed twice."

**Clarifying question #6 — "Single-threaded, or concurrent?"**

*Observation that birthed it:* the sink is shared mutable state, and the singleton is a lazy-init check-then-act hazard.

**The fork:** single-threaded → no guard; concurrent → guard the shared write and the lazy construction.

🧰 **Retrieve: `synchronized` / `ReentrantLock` [L1]** — one lock per file sink (or one shared writer) so a `write(LogMessage)` is atomic; the singleton's construction is already covered by the holder idiom retrieved in Thought 3.

### Thought 7 — who owns whom → relationships

> "The logger *holds* its sinks and its processor chain; a factory *creates* a sink but does not own it. Those are different strengths of 'has-a', and mixing them is how a design gets tangled."

**Clarifying question #7 — "Does the part die with the whole?"**

*Observation that birthed it:* the *lifetime test* — if the whole is deleted, does the part go with it?

**The fork:** yes → ownership; no → a looser reference.

🧰 **Retrieve: Composition [N] vs Aggregation [N] (via the lifetime test [L3])** — `Logger *-- LogSink` (a sink dies with the logger that owns its configuration); `LogSinkFactory ..> LogSink` (the factory builds a sink it does not own); `AbstractLogProcessor o-- AbstractLogProcessor` (a chain node references, but does not own, its successor's lifetime).

### Thought 8 — a slow sink shouldn't block the caller → producer-consumer

> "A database or remote sink can stall for milliseconds or more. If the application thread that called `log()` blocks on that write, logging — meant to be nearly free — becomes a latency tax on the very code it observes."

**Clarifying question #8 — "Does the caller write synchronously, or enqueue and return?"**

*Observation that birthed it:* sinks have different latencies, and the caller's latency must not scale with the slowest sink.

**The fork:** synchronous write → a slow DB sink stalls the app; vs. an async queue → the caller enqueues and a worker drains.

🧰 **Retrieve: producer-consumer [L4] + `BlockingQueue` [L2]** — wrap any sink in an `AsyncLogSink` backed by a bounded `BlockingQueue`; producers enqueue `LogMessage`s and a worker thread drains to the real sink. (Optional, but the *bounded* queue also gives backpressure: degrade on overflow rather than grow unbounded.)

---

## The collapse: tree → class diagram

```mermaid
classDiagram
    class LogManager {
        +getLogger() Logger
    }
    class Logger {
        -AbstractLogProcessor firstProcessor
        -List~LogSink~ sinks
        -LogLevel threshold
        +getInstance() Logger
        +log(LogLevel, String) void
    }
    LogManager ..> Logger

    class LogLevel {
        <<enumeration>>
        DEBUG
        INFO
        WARN
        ERROR
    }

    class AbstractLogProcessor {
        <<abstract>>
        -LogLevel level
        -AbstractLogProcessor next
        +handle(LogMessage) void
    }
    class DebugLogProcessor
    class InfoLogProcessor
    class WarnLogProcessor
    class ErrorLogProcessor
    AbstractLogProcessor <|-- DebugLogProcessor
    AbstractLogProcessor <|-- InfoLogProcessor
    AbstractLogProcessor <|-- WarnLogProcessor
    AbstractLogProcessor <|-- ErrorLogProcessor
    AbstractLogProcessor o-- AbstractLogProcessor : "next"
    Logger o-- AbstractLogProcessor

    class LogMessage {
        -LogLevel level
        -Instant timestamp
        -String message
        -Throwable throwable
    }
    Logger ..> LogMessage

    class LogSink {
        <<interface>>
        +write(LogMessage) void
    }
    class ConsoleSink
    class FileSink
    class DatabaseSink
    LogSink <|.. ConsoleSink
    LogSink <|.. FileSink
    LogSink <|.. DatabaseSink
    Logger *-- LogSink

    class LogSinkFactory {
        +create(String) LogSink
    }
    LogSinkFactory ..> LogSink
```

---

## Tool-composition summary

| Fork | Tool retrieved | Level | Why *this* tool |
|---|---|---|---|
| levels are ordered | **Chain of Responsibility** | L4 | each level owns its pass/stop step |
| destinations vary & stack | **Strategy** | L4 | swappable sinks behind one interface |
| one shared logger | **Singleton** (+ holder idiom) | L4 / L3 | single shared configuration |
| message is read by many sinks | **record** / immutable object | L1 / L3 | immutable carrier, no post-publication guard |
| config name → concrete sink | **Factory** | L4 | one place owns the name switch |
| many threads, one file | `synchronized` / `ReentrantLock` | L1 | atomic write to a shared sink |
| who owns whom | **Composition vs Aggregation** (lifetime test) | N / L3 | part-dies-with-whole? |
| slow sink mustn't block the caller | **producer-consumer** + `BlockingQueue` | L4 / L2 | enqueue-and-return decoupling |

---

## Rote traps to avoid

- ❌ Opening with "we'll use Chain of Responsibility + Strategy + Singleton" before observing *why* (ordered levels, swappable sinks, one shared configuration).
- ❌ Treating levels as four unrelated strings instead of an ordered chain — the pass/stop decision belongs to the level, not the caller.
- ❌ Hardcoding `System.out.println` in the logger — the sink is a Strategy, and a production system stacks several.
- ❌ A mutable `LogMessage` shared across sinks on different threads — it must be immutable (a record).
- ❌ Synchronous writes to a slow sink — logging should be near-free for the caller; enqueue and let a worker drain.
- ❌ Composition vs Aggregation chosen by habit instead of the lifetime test (the logger *owns* its sinks; the factory only *builds* them).
