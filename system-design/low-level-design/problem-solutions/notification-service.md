# Notification Service — Thought Tree (with LLD-tool retrieval)

🔙 [Back to LLD Problem Solutions](./README.md) · [Back to the tool catalog](../tool-catalog.md)

> **Problem (verbatim, thin)**: "Design a notification service (multi-channel engine)."

---

## Seed — observe, don't abstract

> "Before a single class, what *does* a notification service do? One message is **composed** from a **template**, **dispatched** to one or more **channels** — email, SMS, push — each a different transport with different latency, while some notifications (an OTP, a fraud alert) **outrank** the routine ones, and someone downstream always wants to know whether the send actually landed; so the verbs are **compose → render template → dispatch to channel → track status**, the central object is the **notification** (a payload + a chosen channel + a priority), and each channel is a different way of sending. Nothing else is given."

Four things to hold: **compose → render → dispatch → track** is the pipeline, a **channel** is a different transport behind one intent, **priority** decides who jumps the queue, and **status** is the change everyone wants to hear about.

---

## The thought stream (with tool retrieval)

### Thought 1 — one message, several different transports → a swappable family

> "'Send this' is not one thing. A notification can go over **email**, **SMS**, or **push** — three different wire protocols, three different latencies, three different failure shapes. The service's job is to *dispatch*, not to know how any single transport works."

**Clarifying question #1 — "Do all channels share one contract, or does the service talk to each differently?"**

*Observation that birthed it:* the same "send" verb resolves to a family of interchangeable behaviours, and the caller must not care which one runs.

**The fork:** `if channel == EMAIL … else if SMS … else if PUSH` in the service → every new channel edits working code; vs. one interface with many implementations, picked at runtime.

🧰 **Retrieve: Strategy [L4]** — a `NotificationChannel` interface with `EmailChannel` / `SmsChannel` / `PushChannel` behind it. Each channel is an interchangeable algorithm behind one `send(…)`; add a channel (WhatsApp, in-app) by adding a class, never by editing the dispatcher.

### Thought 2 — each channel is a foreign vendor → adapter

> "'Email' isn't just another channel — it is a *vendor*. SMTP, Twilio, FCM/APNs each speak their own protocol, and none of them looks like our `send(payload)` call. If the service reaches straight into those SDKs, it is now coupled to three external systems."

**Clarifying question #2 — "Does each channel wrap a foreign vendor SDK, or does the service own the vendor calls itself?"**

*Observation that birthed it:* a channel's internals are a vendor protocol, and a vendor swap must not ripple past the channel boundary.

**The fork:** vendor calls scattered through the service → every Twilio/SMTP change touches the core; vs. each channel adapts its vendor behind the shared interface.

🧰 **Retrieve: Adapter [L4]** — `EmailChannel` wraps an `SmtpClient`, `SmsChannel` wraps a `TwilioClient`, `PushChannel` wraps an `FcmClient`; each translates `send(RenderedMessage)` into the vendor's protocol. Note the pairing: **Strategy** (Thought 1) is the inward contract the service sees; **Adapter** is the outward translation each channel performs.

### Thought 3 — the body is a template, not a literal string → a rendering technique

> "A 'we shipped your order' or 'your OTP is 123456' message is the *same sentence* for millions of recipients — only the name, order id, or code changes. Hardcoding a string per user is a maintenance bomb; what varies must be filled in at send time, not baked in."

**Clarifying question #3 — "Is the message a literal string, or a template rendered with per-recipient values?"**

*Observation that birthed it:* the content has two layers — an invariant skeleton and a per-recipient fill — and they change on different clocks.

**The fork:** literal strings per notification → duplicated, drifting copy; vs. a named template + a payload, rendered on demand.

🧰 **Retrieve: registry (lookup table) [L3] + immutable object [L3]** — a `TemplateManager` holding `Map<String, Template>` (a `HashMap` [L2] keyed by name/type) of immutable templates. `render(name, payload)` substitutes the placeholders — the *rendering-with-placeholders* technique — and because templates are shared read-only across threads, they never change after registration.

### Thought 4 — the payload is read by renderer and every channel → immutable carrier

> "A `NotificationPayload` is built once and read everywhere: the template renderer fills from it, then each channel reads it — possibly on a different worker thread. If it can mutate, two readers can see different values and one channel sends the wrong name or code."

**Clarifying question #4 — "Is the payload a mutable bag, or a fixed, immutable carrier?"**

*Observation that birthed it:* the same payload flows to many readers concurrently, so mutation is a race.

**The fork:** mutable getters/setters → readers step on each other; vs. an immutable carrier, fixed at construction.

🧰 **Retrieve: record [L1] / immutable object [L3]** — `NotificationPayload(to, placeholders…)` as a value object with `final` fields; once published it needs no further guard.

### Thought 5 — name → concrete channel is construction → factory

> "The notification says 'send via SMS'. Turning that `ChannelType` into an `SmsChannel` is a *creation* decision, and it appears wherever a notification is enqueued or dispatched — not just in one place."

**Clarifying question #5 — "Where does the type→channel mapping live?"**

*Observation that birthed it:* the type→concrete switch is a repeated decision that should live in exactly one place.

**The fork:** scattered `new SmsChannel(…)` at every dispatch point → every caller couples to concrete channels; vs. a factory owning the switch.

🧰 **Retrieve: Factory [L4]** — `NotificationChannelFactory.create(ChannelType)` maps `EMAIL | SMS | PUSH` to the concrete channel; add a channel by touching only the factory (the OCP-friendly shape).

### Thought 6 — some notifications outrank others → a priority queue

> "An OTP or a fraud alert must go *now*; a marketing blast can wait. A FIFO queue means a customer's one-time passcode sits behind ten thousand promotional emails — the ordering is wrong before the first send happens."

**Clarifying question #6 — "Is the dispatch queue FIFO, or ordered by urgency?"**

*Observation that birthed it:* notifications have a *rank*, and 'next out' must be 'highest rank', not 'first in'.

**The fork:** a plain queue → urgent messages starve behind bulk; vs. an ordered structure that hands out the highest priority first.

🧰 **Retrieve: `PriorityBlockingQueue` [L2]** (backed by a **`Min-Heap` [L2]**) — the queue is keyed by a priority comparator, so `poll()` always yields the highest-priority notification; the *blocking* variant matters because the queue is shared across producer and worker threads (reached in Thought 7).

### Thought 7 — a slow channel must not block the caller → producer-consumer

> "An SMS or push gateway can take hundreds of milliseconds to answer. If the thread that called `send()` blocks on that round-trip, a fast operation — 'queue this notification' — becomes a latency tax on the very code that emits it."

**Clarifying question #7 — "Does `send()` block on the slowest channel, or enqueue and return?"**

*Observation that birthed it:* channels have wildly different latencies, and the caller's latency must not scale with the slowest one.

**The fork:** synchronous dispatch → a stalled gateway stalls the caller; vs. enqueue-and-return with a pool of workers draining.

🧰 **Retrieve: producer-consumer [L4] + thread pool [L3]** — the caller enqueues a `Notification` into the `PriorityBlockingQueue` from Thought 6, and a pool of workers drains it, resolving the channel and sending. One queue serves both jobs: it is the *priority* structure (Thought 6) *and* the producer-consumer buffer (here). Note the catalog's `PriorityBlockingQueue` is unbounded — if backpressure matters, cap the queue explicitly and degrade on overflow rather than grow without bound.

### Thought 8 — status changes must be broadcast → observer

> "When a send succeeds or fails, *several* parties care — an audit log, a retry counter, an analytics dashboard, the original caller — and that set will grow. The service should not hardcode 'tell the auditor, then tell the retryer'; it should publish the change and let whoever is listening react."

**Clarifying question #8 — "Does the service call each interested party, or publish to listeners it doesn't know?"**

*Observation that birthed it:* a status change is an event with an open-ended audience, and the subject must not know its listeners.

**The fork:** hardcoded calls to each consumer → every new consumer edits the service; vs. publish to any number of listeners known only by interface.

🧰 **Retrieve: Observer [L4]** — a `StatusListener` interface with `onStatusChange(Notification, NotificationStatus)`; `AuditLogListener` / `RetryListener` / `AnalyticsListener` register with the service, and the service notifies them when a send resolves to `SENT` or `FAILED`.

### Thought 9 — who owns whom → relationships

> "The service *holds* its channels and templates; a channel *uses* its vendor client; the factory *builds* a channel but does not own it; listeners outlive any one notification. Those are different strengths of 'has-a', and mixing them is how a design gets tangled."

**Clarifying question #9 — "Does the part die with the whole?"**

*Observation that birthed it:* the *lifetime test* — if the whole is deleted, does the part go with it?

**The fork:** yes → ownership; no → a looser reference.

🧰 **Retrieve: Composition [N] vs Aggregation [N] (via the lifetime test [L3])** — `NotificationService *-- NotificationChannel` and `*-- TemplateManager` (they die with the service); `NotificationService o-- StatusListener` and `o-- NotificationChannelFactory` (listeners and the factory outlive it); `NotificationChannelFactory ..> NotificationChannel` (the factory builds a channel it does not own).

---

## The collapse: tree → class diagram

```mermaid
classDiagram
    class NotificationService {
        -NotificationChannelFactory channelFactory
        -TemplateManager templates
        -PriorityBlockingQueue~Notification~ queue
        -List~StatusListener~ listeners
        +send(NotificationRequest) void
        +enqueue(Notification) void
    }

    class Notification {
        -String id
        -ChannelType channelType
        -int priority
        -NotificationStatus status
        -NotificationPayload payload
    }
    NotificationService *-- Notification

    class NotificationPayload {
        <<record>>
        -String to
        -Map~String, String~ placeholders
    }
    Notification *-- NotificationPayload

    class TemplateManager {
        -Map~String, Template~ templates
        +render(String name, NotificationPayload) RenderedMessage
    }
    class Template {
        -String body
    }
    TemplateManager *-- Template
    NotificationService *-- TemplateManager

    class ChannelType {
        <<enumeration>>
        EMAIL
        SMS
        PUSH
    }

    class NotificationChannel {
        <<interface>>
        +send(RenderedMessage) NotificationStatus
    }
    class EmailChannel
    class SmsChannel
    class PushChannel
    NotificationChannel <|.. EmailChannel
    NotificationChannel <|.. SmsChannel
    NotificationChannel <|.. PushChannel

    class SmtpClient
    class TwilioClient
    class FcmClient
    EmailChannel o-- SmtpClient : adapts
    SmsChannel o-- TwilioClient : adapts
    PushChannel o-- FcmClient : adapts

    class NotificationChannelFactory {
        +create(ChannelType) NotificationChannel
    }
    NotificationChannelFactory ..> NotificationChannel
    NotificationService o-- NotificationChannelFactory

    class NotificationStatus {
        <<enumeration>>
        PENDING
        SENT
        FAILED
    }

    class StatusListener {
        <<interface>>
        +onStatusChange(Notification, NotificationStatus) void
    }
    class AuditLogListener
    class RetryListener
    class AnalyticsListener
    StatusListener <|.. AuditLogListener
    StatusListener <|.. RetryListener
    StatusListener <|.. AnalyticsListener
    NotificationService o-- StatusListener
```

---

## Tool-composition summary

| Fork | Tool retrieved | Level | Why *this* tool |
|---|---|---|---|
| channels vary | **Strategy** | L4 | swappable family behind one interface |
| each channel is a vendor | **Adapter** | L4 | wrap a foreign SDK, translate to our contract |
| body has placeholders | **registry (lookup table)** + **immutable object** | L3 / L3 | named template store; shared read-only templates |
| payload read by many | **record** / immutable object | L1 / L3 | immutable carrier, no post-publication guard |
| type → concrete channel | **Factory** | L4 | one place owns the type switch |
| urgency differs | **`PriorityBlockingQueue`** (Min-Heap) | L2 / L2 | ordered queue, highest priority first |
| slow channel mustn't block | **producer-consumer** + thread pool | L4 / L3 | enqueue-and-return decoupling |
| status must be broadcast | **Observer** | L4 | publish to listeners known only by interface |
| who owns whom | **Composition vs Aggregation** (lifetime test) | N / L3 | part-dies-with-whole? |

---

## Rote traps to avoid

- ❌ Opening with "we'll use Strategy + Observer + a priority queue" before observing *why* (swappable channels, broadcast status, ordered dispatch).
- ❌ Hardcoding `if channel == EMAIL … else if SMS` in the service — the channel is a **Strategy**, and a new channel is a new class, not an edit.
- ❌ Reaching into SMTP/Twilio/FCM from the service core — each channel is an **Adapter** over its vendor; the vendor swap stays inside the channel.
- ❌ Confusing a template *engine* (string placeholder substitution) with the **Template Method [L4]** pattern (a fixed algorithm skeleton) — unrelated tools.
- ❌ Storing the message as a literal per-user string instead of a template + payload — the skeleton and the fill vary on different clocks.
- ❌ A mutable `NotificationPayload` shared across the renderer and channels on worker threads — it must be immutable (a `record`).
- ❌ A FIFO queue for all notifications — an OTP must not wait behind marketing mail; the queue is priority-ordered.
- ❌ Blocking the caller on the slowest channel — enqueue and let a worker drain (producer-consumer).
- ❌ Hardcoding who gets told about a send's outcome — that set grows; publish via **Observer**.
- ❌ Composition vs Aggregation chosen by habit instead of the lifetime test (the service *owns* its channels; the factory only *builds* them).
