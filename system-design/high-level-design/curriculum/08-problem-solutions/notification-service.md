# Notification Service (Multi-Channel Push) — Thought Tree

🔙 [Back to Problem Solutions & Thought Trees](./README.md) · [Back to HLD master](../../README.md)

> **Problem (verbatim, thin)**: "Design a notification service (multi-channel push)."

---

## Contents

1. [Seed](#seed)
2. [The thought stream (with tool retrieval)](#the-thought-stream-with-tool-retrieval)
   - [Thought 1 — the caller must not wait on the slowest channel](#thought-1--the-caller-must-not-wait-on-the-slowest-channel)
   - [Thought 2 — one notification becomes three deliveries → fan-out](#thought-2--one-notification-becomes-three-deliveries--fan-out)
   - [Thought 3 — each channel fails in its own way → per-channel worker pools](#thought-3--each-channel-fails-in-its-own-way--per-channel-worker-pools)
   - [Thought 4 — one notification, three wordings → a template service](#thought-4--one-notification-three-wordings--a-template-service)
   - [Thought 5 — never send twice → idempotency](#thought-5--never-send-twice--idempotency)
   - [Thought 6 — a channel fails transiently → retries with backoff + jitter](#thought-6--a-channel-fails-transiently--retries-with-backoff--jitter)
   - [Thought 7 — some messages fail forever → a dead-letter queue](#thought-7--some-messages-fail-forever--a-dead-letter-queue)
3. [The collapse: tree → diagram](#the-collapse-tree--diagram)
4. [Tool-composition summary](#tool-composition-summary)
5. [Rote traps](#rote-traps)

---

## Seed

> "Before a single box, what *is* a notification service? One event — 'your package shipped' — must reach a user on several devices at once: a push to their phone, a text to their number, an email to their inbox — so the verbs are **send** and **deliver**, but the shape is the surprise: a single notification **fans out** into several deliveries, and each channel — push, SMS, email — is a different transport with its own failure mode, which means the whole design has to serve two guarantees at once: a notification must never arrive twice (**idempotency**) and never silently vanish (**retries + a dead-letter queue**)."

Three things to hold: **send** fans out over channels; each channel fails in its own way; and "never twice, never lost" is the guarantee every box below exists to serve.

---

## The thought stream (with tool retrieval)

### Thought 1 — the caller must not wait on the slowest channel

> "Follow the verb 'send'. A checkout service fires a notification as a side effect of a purchase — it should return to the customer in milliseconds, not wait for a push gateway, a carrier, and a mail server to each finish. So 'send' cannot mean 'deliver synchronously'; it must mean **hand it off and move on** — and that hand-off is the moment the notification becomes a queued job."

**Clarifying question #1 — "Does the caller block until every channel delivers, or is delivery decoupled (queued)?"**

*Observation that birthed it:* delivery touches three slow, independent transports, but the caller's latency budget is tiny — so send and deliver must not be the same operation.

**The fork:**
- **Synchronous** → the caller's latency is the *slowest* channel; a slow email server stalls the checkout.
- **Asynchronous (queued)** → the producer writes one event and returns; a worker delivers later. Delivery is decoupled from send.

🧰 **Retrieve: `Apache Kafka` [L5]** — the job queue; the producer appends one notification event to a durable topic and returns, and delivery happens asynchronously. Kafka is the right *shape* of queue here because the work is a **durable, replayable stream** (a `Commit log` [L2]) that must survive crashes — not a one-shot mailbox that forgets on delivery.

### Thought 2 — one notification becomes three deliveries → fan-out

> "Now look at the shape again. One notification is not one delivery — it is *three*: a push, an SMS, and an email. So the question is *where* the multiplication happens. If the producer writes three queue messages, it must know about every channel — and adding a channel means touching every producer. If the queue fans out instead, the producer writes **once**."

**Clarifying question #2 — "How does one notification become three deliveries — fan out at the producer, or fan out at the queue?"**

*Observation that birthed it:* one write fans out to N channels, and the producer should not carry the channel list.

**The fork:**
- **Producer fan-out** → the producer writes a message per channel; every new channel is a change to every producer.
- **Queue fan-out** → one topic, one **consumer group per channel**; push, SMS, and email each read the full stream independently. The producer knows nothing about channels.

🧰 **Retrieve: `Fan-out (pub/sub)` [L4]** over **`Consumer group` [L2]** — one notification lands on one `Topic` [L2]; three independent consumer groups (push, SMS, email) each read the same stream, so the fan-out lives in the queue, not in the producer.

### Thought 3 — each channel fails in its own way → per-channel worker pools

> "Push talks to APNs/FCM by device token; SMS talks to a rate-limited carrier gateway; email talks SMTP. Three different transports, three different failure modes — and one *consequence*: if all three share a single worker pool, a sick email provider can exhaust it and take push and SMS down with it. A failure in one channel must stay in that channel."

**Clarifying question #3 — "Do all three channels share one worker pool, or does each channel get its own isolated pool?"**

*Observation that birthed it:* the channels are independent I/O with independent failures, so a shared pool couples their fates.

**The fork:**
- **Shared pool** → one failing provider starves the whole pool; push dies because email is down.
- **Per-channel pools** → each channel has its own consumer group and its own thread/connection budget; a failure exhausts only its own pool.

🧰 **Retrieve: `Bulkhead` [L4]** — a separate worker pool per channel (its own `Consumer group` [L2] plus its own connection/thread budget), so a failing email provider exhausts only the email pool while push and SMS keep flowing.

### Thought 4 — one notification, three wordings → a template service

> "Look at the *content*. 'Your package shipped' is a 200-character push notification, a full HTML email with tracking links, and a 160-character SMS. The content is one thing; the rendering is three. If the producer pre-renders all three, it is coupled to every channel's format — and every channel change ripples back into every producer."

**Clarifying question #4 — "Does the producer send a fully-formed message per channel, or content + template that each channel renders?"**

*Observation that birthed it:* the same logical content is worded differently per channel, and that rendering is a per-channel concern, not a producer concern.

**The fork:**
- **Pre-render in the producer** → the producer carries three formats; a copy change touches every producer.
- **Render per channel** → the producer sends `(template id, payload, recipient)`; a dedicated template service renders each channel's format at consume time.

🧰 **Retrieve: template service — content vs rendering separation [L4]** — the producer ships a template id + payload, and the template service renders the push payload, the HTML email, and the 160-char SMS. This is a product-specific service (L5 grain) with no catalog entry — reached by observation the way the messaging app's Message Service is, not by the catalog.

### Thought 5 — never send twice → idempotency

> "Now the first hard guarantee. The queue delivers at-least-once, and retries can hand the same notification to a worker a second time. Two identical SMS is a real bug — so 'deliver' must be safe to repeat. The worker has to turn a redelivery into a no-op."

**Clarifying question #5 — "When a redelivery happens, do we need exactly-once, or is at-least-once plus dedup enough?"**

*Observation that birthed it:* delivery is at-least-once by construction, so a duplicate is *possible* — and "never twice" is a product requirement, not a nicety.

**The fork:**
- **At-most-once** → no duplicates, but a lost message is allowed — violates "never lost".
- **At-least-once + dedup** → each notification carries a unique id; the worker records it with the send so a repeat is skipped. This is exactly-once *in effect*.

🧰 **Retrieve: `idempotency key` [L1] + `Deduplication ID` [L1] + `Idempotent consumer` [L4]** — each notification carries a unique key; the worker writes the dedup marker and the send side effect in one `Atomic transaction (effect + dedup)` [L3], so a redelivery is a no-op. This is the practical `Exactly-once effect` [N]: at-least-once delivery + dedup, not a distributed transaction.

### Thought 6 — a channel fails transiently → retries with backoff + jitter

> "A push gateway times out. A carrier is momentarily busy. Those are transient failures — they should be retried. But a thousand workers retrying on the same fixed clock all fire at once and stampede the provider. The retry must be *spaced*, and *desynchronized*."

**Clarifying question #6 — "When a delivery fails, do we retry, and how do we space the retries?"**

*Observation that birthed it:* transient failures are common, but synchronized retries are a self-inflicted outage.

**The fork:**
- **No retry** → any blip loses the notification.
- **Fixed-delay retry** → every worker retries in lockstep, thundering the provider.
- **Exponential backoff + jitter** → the delay grows and each worker spreads it randomly, so retries desynchronize.

🧰 **Retrieve: `exponential backoff` [L3] + `jitter` [L3]** — the delay doubles per attempt and is spread with random jitter so N workers never retry in lockstep (a `Thundering herd` [N]); paired with `Message acknowledgment (ack)` [L3] so an unacked send is redelivered for the next attempt.

### Thought 7 — some messages fail forever → a dead-letter queue

> "Some notifications are not transiently sick — they are broken. A malformed payload, or a device token that the vendor has permanently revoked, will fail *every* retry. Retrying forever is worse than useless, but silently dropping it violates 'never lost'. The broken message needs a third door: set it aside."

**Clarifying question #7 — "After the retry budget is spent, where does a still-failing message go — dropped, or set aside for inspection?"**

*Observation that birthed it:* a poison message fails forever, and the two naive options (retry forever, drop) each break a guarantee.

**The fork:**
- **Drop** → silent loss, the exact thing "never lost" forbids.
- **Dead-letter queue** → after the retry budget, the message is routed to a DLQ for inspection, fixing, and replay — it is quarantined, not destroyed.

🧰 **Retrieve: `Dead Letter Queue (DLQ)` [L4]** (+ `Dead-lettering` [L4] / `Dead Letter Exchange/channel` [L4]) — after the retry budget is spent, the `Poison message` [N] is routed to the DLQ for inspection and replay instead of being dropped or retried forever.

---

## The collapse: tree → diagram

The diagram is the *conclusion* of the tree, not its start. Once the branches above are decided (a queued hand-off, queue-side fan-out, per-channel bulkheads, a template service, idempotent send, jittered retries, and a DLQ), the architecture is just the tree collapsed into boxes:

```mermaid
flowchart LR
    Prod["Producer<br/>(checkout, marketing, app)"]
    NS["Notification Service<br/>(accepts template id + payload + recipient)"]
    NS -->|"enqueue one event"| Topic[["Kafka topic<br/>(durable job queue)"]]

    Topic -->|"consumer group: push"| PW["Push worker pool<br/>(bulkhead)"]
    Topic -->|"consumer group: sms"| SW["SMS worker pool<br/>(bulkhead)"]
    Topic -->|"consumer group: email"| EW["Email worker pool<br/>(bulkhead)"]

    Tpl["Template Service"] -->|"render per channel"| PW
    Tpl --> SW
    Tpl --> EW

    Idem[("Idempotency store<br/>(dedup keys)")]
    PW -->|"check dedup key"| Idem
    SW -->|"check dedup key"| Idem
    EW -->|"check dedup key"| Idem

    PW -->|"retry + backoff/jitter"| APNs["APNs / FCM"]
    SW -->|"retry + backoff/jitter"| GW["SMS gateway"]
    EW -->|"retry + backoff/jitter"| SMTP["Email (SMTP)"]

    PW -->|"retries exhausted"| DLQ[("Dead Letter Queue")]
    SW -->|"retries exhausted"| DLQ
    EW -->|"retries exhausted"| DLQ
```

Every box exists *because* a branch of the tree required it: the Kafka topic because send must not wait on delivery; the three consumer groups because the fan-out lives in the queue, not the producer; the per-channel pools because a failure in one channel must stay in that channel; the template service because one content has three renderings; the idempotency store because "never twice" needs a dedup marker; and the DLQ because "never lost" forbids dropping a poison message.

---

## Tool-composition summary

| Fork | Tool retrieved | Level | Why *this* tool |
|---|---|---|---|
| caller must not wait on the slowest channel | `Apache Kafka` | L5 | durable, replayable job queue decoupling send from deliver |
| one notification → three deliveries | `Fan-out (pub/sub)` + `Consumer group` | L4 / L2 | one topic, one consumer group per channel; the producer writes once |
| each channel fails in its own way | `Bulkhead` | L4 | per-channel worker pool isolates a sick channel from the rest |
| one notification, three wordings | template service (content vs rendering separation) | L4 | producer sends template + payload; each channel renders its own format |
| never send twice | `idempotency key` + `Deduplication ID` + `Idempotent consumer` | L1 / L1 / L4 | redelivery becomes a no-op; `Atomic transaction (effect + dedup)` [L3] gives exactly-once effect |
| a channel fails transiently | `exponential backoff` + `jitter` | L3 | grow and spread retries so workers never retry in lockstep |
| a message fails forever | `Dead Letter Queue (DLQ)` | L4 | quarantine poison messages for inspection and replay, not silent drop |

---

## Rote traps

- ❌ Opening with "we'll use Kafka + a DLQ" before observing that one notification *fans out* into several channels, each with its own failure mode — the queue, the workers, and the safety net all fall out of that observation.
- ❌ One shared worker pool for all channels — a dead email provider then starves push and SMS; that is exactly what `Bulkhead` exists to prevent.
- ❌ Treating "at-least-once" as good enough — redelivery plus a non-idempotent worker sends the user the same SMS twice; the `idempotency key` is what closes the gap.
- ❌ Retrying on a fixed delay — N workers retry in lockstep and stampede the provider; `jitter` desynchronizes them.
- ❌ Dropping a message once the retry budget is spent — silent loss violates "never lost"; route it to the `DLQ` for inspection and replay.
- ❌ Pre-rendering every channel's message in the producer — that couples the producer to three formats; render per channel in the template service.
