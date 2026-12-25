# M9 · How Does the Publisher Know It Actually Worked?

> **Module question:** How do publisher confirms, delivery guarantees, and transactions provide durability guarantees?
> **Cross-cutting threads:** Failure modes · Tradeoff ledger · AMQP 0-9-1 Spec at a glance
> **Domain spine:** E-commerce checkout publisher (`OrderSvc`) $
ightarrow$ AMQP Broker $
ightarrow$ Subscriber worker pools (Email, Inventory, Fraud).

---
## Table of contents

- [1. Publisher confirms — an asynchronous acknowledgement channel](#1-publisher-confirms--an-asynchronous-acknowledgement-channel)
- [2. Delivery guarantees — what the protocol gives you, and what you still owe](#2-delivery-guarantees--what-the-protocol-gives-you-and-what-you-still-owe)

---



We proved in §5.3 that true durability requires three cooperating layers (durable exchange + durable queue + persistent message). \
But knowing the *flags* are set is not the same as knowing a *specific message* actually made it to disk. \
`basic.publish` is asynchronous — fire and forget, by design (§3.3). \
The first question in closing this gap:

> *"Without a reply frame, how can the publisher ever distinguish 'the broker durably stored message #41' from 'message #41 vanished into the void'?"*

## 1. Publisher confirms — an asynchronous acknowledgement channel

- **the instinct:** make `basic.publish` synchronous — block until the broker replies
- **why that instinct fails:** blocking on every single publish destroys throughput, exactly the round-trip-serialization problem we identified in §3.3 for why `publish`/`ack` have no synchronous reply in the first place
- **the solution — a parallel, asynchronous confirmation channel, not a synchronous reply:**
  - **Confirm Mode**
    - the client opts in once per channel: `confirm.select` (classId=85, methodId=10) — broker replies `confirm.select-ok` (85, 11)
    - once in confirm mode, **both peers independently count every publish starting at 1** — this publish sequence number is never sent explicitly; it is simply the Nth message published on that channel
  - **Actual confirms**
    - the **broker** later **sends `basic.ack`** (the *same* method, classId=60 methodId=80, that workers use to settle consumption!) back **to the publisher**, whose `delivery-tag` field is reinterpreted here as the **publish sequence number**
  - `multiple=true` batches confirmations exactly as it batches consumer acks — one frame can confirm a whole run of publishes at once
- **when exactly is the confirm sent:**
  - **unroutable message:** confirmed (or returned via `basic.return`, always arriving first) the instant the exchange's routing logic (§5.1) finds zero matching queues
  - **routable message:** confirmed only once **every** matching queue has durably accepted it — for a persistent message in a durable queue, that means written to disk (RabbitMQ batches fsyncs, so expect tens to hundreds of milliseconds of latency, not microseconds)
  - **confirms can arrive out of order** relative to publish order, because different messages become durable at different times — the publisher must track outstanding sequence numbers, not assume FIFO confirmation
- **the guarantee this closes:** every message published on a confirm-mode channel is confirmed or nacked **exactly once** — never both, never neither. This is the mechanism Doubt 3 demanded when it asked for "a specific durability guarantee" from the broker.

Publisher confirms solve "did my publish survive" — but they say nothing about what happens after that, during consumption. The full picture needs one more question answered: what combination of confirms and acks yields which delivery guarantee?

> *"Combining publisher confirms (did the broker keep it) with consumer acks (did the worker finish it) — what are the actual achievable delivery guarantees, and what does each one still require the application to do itself?"*

## 2. Delivery guarantees — what the protocol gives you, and what you still owe

Publisher confirms and consumer acks are **completely independent and mutually unaware** of each other — one covers publisher→broker, the other covers broker→consumer. Combining them yields exactly these outcomes, no more:

| Guarantee | How to get it | What you still pay for |
|---|---|---|
| **At most once** | consumer uses `no-ack=true` (auto-ack on delivery) | messages are lost on worker crash; no back-pressure via prefetch |
| **At least once** | consumer manually acks only after finishing work; publisher uses `confirm.select` | duplicates are possible on redelivery — the worker **must be idempotent** |
| **Effectively once** | at-least-once + consumer-side deduplication keyed on `message-id` or a business key | the protocol has no "exactly once" primitive — you implement the dedupe layer yourself |

- **why there is no built-in exactly-once:** the protocol can guarantee a message is *delivered* at least once (via redelivery on crash) or *confirmed* as accepted (via publisher confirms), but it cannot guarantee a worker's side-effect (charging a card, sending an email) happens exactly once without the application tracking what it has already processed
- **ordering is per-queue, not global:** within one queue, FIFO holds in the common case; multiple consumers round-robin (or respect consumer priority); requeues and priority queues can reorder messages relative to strict arrival order

Confirms and acks give you everything the wire protocol can promise. A heavier-weight alternative — transactions — exists for batching multiple publishes/acks atomically, at a steep cost.

> **Every sub-problem of "deliver one message reliably through a broker" now has a concrete, wire-level solution: framing (§1), encoding (§2), operation addressing (§3), the connection handshake (§4), routing topology (§5), publishing (§6), consumption (§7), and durability guarantees (§8). The next step is assembling all of it into a working implementation.**

---

## Sources
- [AMQP 0-9-1 Specification (OASIS / AMQP Working Group 2008)](https://www.amqp.org/spec/0.9.1) — accessed: 2026-12-24 · owns wire specification, method definitions, and frame layouts.
- [John O'Hara (2007), 'Toward a Commodity Enterprise Middleware', ACM Queue](https://queue.acm.org/detail.cfm?id=1242750) — accessed: 2026-12-24 · owns original broker architectural intent and enterprise messaging deconstruction at JPMorgan Chase.
- RabbitMQ Official Documentation & Extensions — Publisher Confirms Specification (Class 85).

**Verification note:** Spliced directly from verified source file `amqp.md` and grounded against John O'Hara's foundational middleware research and the official AMQP 0-9-1 / RabbitMQ specification standards.
