# M9 · How Does the Publisher Know It Actually Worked?

> **Module question:** How do publisher confirms (and nacks) tell a publisher what survived, what must it do when the connection dies mid-flight, and how do confirms and consumer acks combine into delivery guarantees?
> **Domain spine:** E-commerce checkout publisher (`OrderSvc`) $\rightarrow$ AMQP Broker $\rightarrow$ Subscriber worker pools (Email, Inventory, Fraud).

---
## Table of contents

- [1. Publisher confirms — an asynchronous acknowledgement channel](#1-publisher-confirms--an-asynchronous-acknowledgement-channel)
- [2. When the connection dies with publishes still unconfirmed](#2-when-the-connection-dies-with-publishes-still-unconfirmed)
- [3. Delivery guarantees — what the protocol gives you, and what you still owe](#3-delivery-guarantees--what-the-protocol-gives-you-and-what-you-still-owe)

---



We proved in [M6 §5](../m6-routing/README.md#5-the-durability-matrix-and-on-disk-recovery-sequence) that true durability requires three cooperating layers (durable exchange + durable queue + persistent message). \
But knowing the *flags* are set is not the same as knowing a *specific message* actually made it to disk. \
`basic.publish` is asynchronous — fire and forget, by design ([M4 §3](../m4-methods/README.md#3-synchronous-rpcs-vs-asynchronous-streaming-and-content-bearing-methods)). \
The first question in closing this gap:

> *"Without a reply frame, how can the publisher ever distinguish 'the broker durably stored message #41' from 'message #41 vanished into the void'?"*

## 1. Publisher confirms — an asynchronous acknowledgement channel

- **the instinct:** make `basic.publish` synchronous — block until the broker replies
- **why that instinct fails:** blocking on every single publish destroys throughput, exactly the round-trip-serialization problem we identified in [M4 §3](../m4-methods/README.md#3-synchronous-rpcs-vs-asynchronous-streaming-and-content-bearing-methods) for why `publish`/`ack` have no synchronous reply in the first place
- **the solution — a parallel, asynchronous confirmation channel, not a synchronous reply:**
  - **Confirm Mode**
    - the client opts in once per channel: `confirm.select` (classId=85, methodId=10) — broker replies `confirm.select-ok` (85, 11)
    - once in confirm mode, **both peers independently count every publish starting at 1** — this publish sequence number is never sent explicitly; it is simply the Nth message published on that channel
  - **Actual confirms**
    - the **broker** later **sends `basic.ack`** (the *same* method, classId=60 methodId=80, that workers use to settle consumption!) back **to the publisher**, whose `delivery-tag` field is reinterpreted here as the **publish sequence number**
  - `multiple=true` batches confirmations exactly as it batches consumer acks — one frame can confirm a whole run of publishes at once
- **when exactly is the confirm sent:**
  - **unroutable message:** confirmed with `basic.ack` the instant the exchange's routing logic ([M6 §4](../m6-routing/README.md#4-the-mechanism-of-routing--how-a-message-moves-from-exchange-to-queue)) finds zero matching queues — and if it was published with `mandatory=true`, it is *also* returned via `basic.return`, which always arrives **before** the `basic.ack`
  - **routable message:** confirmed only once **every** matching queue has durably accepted it — for a persistent message in a durable queue, that means written to disk (RabbitMQ batches fsyncs, so expect tens to hundreds of milliseconds of latency, not microseconds)
  - **refused message — `basic.nack`:** the broker can also decline responsibility for a message, and then sends `basic.nack` (classId=60, methodId=120 — again the same method consumers use, travelling in the other direction) with that publish's sequence number:
    - when the target queue is full and was declared with `x-overflow = "reject-publish"` ([M6 §7](../m6-routing/README.md#7-the-default-exchange-and-the-dead-letter-lifecycle)) — "refuse the incoming message from the publisher" is delivered to the publisher as exactly this nack
    - when an internal error occurs in the broker process responsible for a queue
    - a nack means the broker did **not** keep the message: the publisher must republish it later, or report the failure — silently moving on would lose a receipt
  - **confirms can arrive out of order** relative to publish order, because different messages become durable at different times — the publisher must track outstanding sequence numbers, not assume FIFO confirmation
- **the guarantee this closes:** every message published on a confirm-mode channel is confirmed or nacked **exactly once** — never both, never neither. This is the mechanism [M1's Doubt 3](../m1-origins/README.md#problem-durability-levels) demanded when it asked for "a specific durability guarantee" from the broker.

That promise has an unstated condition: the channel must live long enough to deliver the answer. [M5 §6](../m5-handshake/README.md#6-ending-a-lane-or-the-whole-pipe--channelclose-and-connectionclose) showed that a connection can die with no handshake at all — a cut network, a dead broker node, a missed heartbeat — taking every outstanding confirm with it.

> *"If the connection dies while publishes are still unconfirmed, what does the publisher actually know — and what must it do?"*

## 2. When the connection dies with publishes still unconfirmed

- **the situation:** `OrderSvc` has published sequence numbers 1–100 on a confirm-mode channel; `basic.ack(90, multiple=true)` has arrived; then the connection drops
- **what the publisher knows about 91–100: nothing.** For each one, three histories look identical from the publisher's side:
  1. it never reached the broker
  2. it reached the broker and was stored — the confirm was lost on the dying connection
  3. it reached the broker but was not yet stored when the failure hit
- **the two instincts, and why both fail:**
  - *assume they were stored* → in histories 1 and 3 the receipt is silently lost
  - *assume they were lost and republish* → in history 2 the message is now stored twice
  - only the second loses nothing — so the rule is: **republish every unconfirmed message**, and accept that some will be duplicates
- **why the sequence numbers can't help:**
  - sequence numbers belong to a *channel* ([§1](#1-publisher-confirms--an-asynchronous-acknowledgement-channel)); the reconnected publisher opens a new channel, sends `confirm.select` again, and its numbering restarts at 1
  - so the publisher must track outstanding messages by **its own key** (e.g. the order id), not by sequence number — and map each republish to its new sequence number on the new channel
- **making the duplicates recognisable:**
  - AMQP 0-9-1 has no broker-side deduplication — two publishes are two messages, even with identical bytes
  - so the publisher stamps every message with a stable **`message-id`** property ([M7 §1](../m7-publishing/README.md#1-the-3-frame-sequence--method-content-header-body)) — the *same* id on the original and on every republish — giving consumers something to recognise a copy by

Duplicates now come from both ends of the broker: consumers see redeliveries ([M8 §2](../m8-consuming/README.md#2-settling-the-delivery--basicack-basicnack-basicreject)), and publishers republish after a lost connection. Publisher confirms solve "did my publish survive" — but they say nothing about what happens after that, during consumption. The full picture needs one more question answered: what combination of confirms and acks yields which delivery guarantee?

> *"Combining publisher confirms (did the broker keep it) with consumer acks (did the worker finish it) — what are the actual achievable delivery guarantees, and what does each one still require the application to do itself?"*

## 3. Delivery guarantees — what the protocol gives you, and what you still owe

Publisher confirms and consumer acks are **completely independent and mutually unaware** of each other — one covers publisher→broker, the other covers broker→consumer. Combining them yields exactly these outcomes, no more:

| Guarantee | How to get it | What you still pay for |
|---|---|---|
| **At most once** | consumer uses `no-ack=true` (auto-ack on delivery) | messages are lost on worker crash; no back-pressure via prefetch |
| **At least once** | consumer manually acks only after finishing work; publisher uses `confirm.select` | duplicates are possible — from consumer redelivery and from publisher republish after a lost connection ([§2](#2-when-the-connection-dies-with-publishes-still-unconfirmed)) — the worker **must be idempotent** |
| **Effectively once** | at-least-once + consumer-side deduplication keyed on `message-id` or a business key | the protocol has no "exactly once" primitive — you implement the dedupe layer yourself |

- **why there is no built-in exactly-once:** the protocol can guarantee a message is *delivered* at least once (via redelivery on crash) or *confirmed* as accepted (via publisher confirms), but it cannot guarantee a worker's side-effect (charging a card, sending an email) happens exactly once without the application tracking what it has already processed
- **ordering is per-queue, not global:** within one queue, FIFO holds in the common case; multiple consumers round-robin (or respect consumer priority — [M8 §5](../m8-consuming/README.md#5-sharing-one-queue-across-a-worker-pool)); requeues and priority queues can reorder messages relative to strict arrival order

Confirms and acks give you everything the wire protocol can promise.

> **Every sub-problem of "deliver one message reliably through a broker" now has a concrete, wire-level solution: framing ([M2](../m2-framing/README.md)), encoding ([M3](../m3-encoding/README.md)), operation addressing ([M4](../m4-methods/README.md)), the connection handshake ([M5](../m5-handshake/README.md)), routing topology ([M6](../m6-routing/README.md)), publishing ([M7](../m7-publishing/README.md)), consumption ([M8](../m8-consuming/README.md)), and durability guarantees (this module). The next step is assembling all of it into a working implementation.**

---

## Sources
- [AMQP 0-9-1 Specification (OASIS / AMQP Working Group 2008)](https://www.amqp.org/spec/0.9.1) — accessed: 2026-12-24 · owns wire specification, method definitions, and frame layouts.
- [John O'Hara (2007), 'Toward a Commodity Enterprise Middleware', ACM Queue](https://queue.acm.org/detail.cfm?id=1242750) — accessed: 2026-12-24 · owns original broker architectural intent and enterprise messaging deconstruction at JPMorgan Chase.
- RabbitMQ Official Documentation & Extensions — Publisher Confirms Specification (Class 85).

**Verification note:** Spliced directly from verified source file `amqp.md` and grounded against John O'Hara's foundational middleware research and the official AMQP 0-9-1 / RabbitMQ specification standards.
