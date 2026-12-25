# M8 · How Does a Consumer Receive a Message and Tell the Broker It's Done?

> **Module question:** How do consumer workers receive deliveries, settle them with acks/nacks, and throttle via prefetch?
> **Cross-cutting threads:** Failure modes · Tradeoff ledger · AMQP 0-9-1 Spec at a glance
> **Domain spine:** E-commerce checkout publisher (`OrderSvc`) $
ightarrow$ AMQP Broker $
ightarrow$ Subscriber worker pools (Email, Inventory, Fraud).

---
## Table of contents

- [1. Registering interest — basic.consume and basic.deliver](#1-registering-interest--basicconsume-and-basicdeliver)
- [2. Settling the delivery — basic.ack, basic.nack, basic.reject](#2-settling-the-delivery--basicack-basicnack-basicreject)
- [3. Flow control — basic.qos (prefetch)](#3-flow-control--basicqos-prefetch)

---



A message is sitting in a durable queue. A worker process wants it. \
We derived in Doubt 3 that pull-based polling wastes CPU and adds latency — so the broker must *push* messages to consumers the moment they're ready. \
The first question in building this:

> *"How does a worker register itself as a listener on a queue — and once registered, what does the broker's unsolicited push frame actually look like?"*

## 1. Registering interest — basic.consume and basic.deliver

- **the instinct:** the worker calls a method telling the broker "start pushing me messages from this queue"
- **the solution — `basic.consume` (classId=60, methodId=20):**
  ```
  field 1  ticket            short     reserved, must be 0
  field 2  queue             shortstr  which queue to consume from
  field 3  consumer-tag      shortstr  empty = server generates one
  field 4  no-local          bit       (RabbitMQ ignores this — do not rely on it)
  field 5  no-ack            bit       1 = auto-ack (fire-and-forget, no manual ack needed)
  field 6  exclusive         bit       1 = only this consumer may consume from the queue
  field 7  no-wait           bit       1 = don't wait for consume-ok
  field 8  arguments         table     e.g. x-priority for consumer priority
  ```
  - the broker replies `basic.consume-ok` (60, 21) carrying the (possibly server-generated) `consumer-tag`
  - **a consumer is a request, not a durable subscription** — it lasts only as long as the channel it was declared on, or until explicitly cancelled
- **the broker's push (`basic.deliver`, classId=60, methodId=60):**
  - this is a content-bearing method (the 4th one, alongside `publish`/`return`/`get-ok` from §3.3) — so it is immediately followed by a content header frame and body frame(s), exactly mirroring the publisher's own 3-frame sequence from §6.1
  - **what the delivery tag is actually for (The Tracking Ticket):**
    - when the broker pushes a message down to a worker, it needs a way to track upon the worker's reply - *which specific message* out of thousands in flight the worker is talking about
    - the broker stamps a temporary receipt number (**broker-assigned, per-channel, strictly-increasing, never-zero integer** (u64)) onto the delivery: the **`delivery-tag`** (e.g., `delivery_tag = 42`)
      - zero is reserved to mean "every message received so far" (used by the `multiple` flag in acknowledgements — see §7.2)
      - **why per-channel, not per-connection:** channels are independent conversations (§1.3); each gets its own tag sequence so one channel's volume doesn't leak into another's numbering
      - imagine this as a claim-check token given to you at the counter.
    - when the worker finishes processing the task, it reports back: *"I have finished **delivery-tag 42**"* via `basic.ack(delivery_tag=42)`
    - without this tag, the broker would have zero idea which message to delete from the queue when a worker replies
    - if the same message is requeued and delivered a second time, it gets a **brand new delivery tag**, 
    - and the moment it is acked, that tag is thrown away forever
  - also carries `consumer-tag` (which consumer this is for), `redelivered` (a bit — advisory only, a message *may* be redelivered to a different worker than the first attempt), `exchange`, and `routing-key`

The worker is now receiving a continuous stream of `basic.deliver` frames, each stamped with a unique delivery tag. But nothing has told the broker whether any of them were actually processed successfully.

> *"How does the worker tell the broker 'I finished task #42, you can delete it' — or 'task #42 failed, put it back' — using that delivery tag?"*

## 2. Settling the delivery — basic.ack, basic.nack, basic.reject

- **the instinct:** the worker sends back the delivery tag with a yes/no verdict
- **the solution — three settlement methods, all keyed by `delivery-tag`:**
  - **`basic.ack` (classId=60, methodId=80):** `delivery-tag` (u64) + `multiple` (bit)
    - positive acknowledgement — "task #8 is done, you may delete it from the queue"
    - **how `multiple=true` actually works:**
      - the wire frame carries **only one single tag** (e.g., `delivery_tag = 8`) and one flag (`multiple = true`)
      - this acts as a shorthand command to the broker's ledger: *"I am acknowledging tag 8, and because `multiple=true`, I confirm I have successfully processed every older unacknowledged delivery on this channel (delivery tags 5, 6, 7, and 8) as well"*
      - the broker wipes all of them off its ledger at once in a single frame, saving four separate round trips
  - **`basic.reject` (classId=60, methodId=90):** `delivery-tag` (u64) + `requeue` (bit) — single-message only, no batching
    - `basic.reject(delivery_tag=42, requeue=true)` $\rightarrow$ "Put this message back at the front of the queue right now." (e.g., Database timeout, temporary network blip).
    - `basic.reject(delivery_tag=42, requeue=false)` $\rightarrow$ "Discard this message immediately, or send it to the Dead Letter Exchange if one is configured." (e.g., Malformed JSON, corrupted payload).
  - **`basic.nack` (classId=60, methodId=120, a RabbitMQ extension):** `delivery-tag` + `multiple` + `requeue` — batching negative acknowledgement, the best of both `ack` and `reject`
  - **Example trace — what happens when some messages fail in a batch:**
    <details>
    <summary>Click to view step-by-step trace of how the broker ledger tracks unacked tags with multiple=true</summary>

    Suppose 10 messages were delivered (tags 1 through 10). 
    - **Initial State (Broker's Unacked Ledger):** `[1, 2, 3, 4, 5, 6, 7, 8, 9, 10]`
    - **Step 1 — Messages 1 to 5 succeed:**
      - Worker sends `basic.ack(5, multiple=true)`
      - Broker finds all unacked tags $\le 5$ (`1, 2, 3, 4, 5`) and deletes them from the ledger.
      - **Remaining Ledger:** `[6, 7, 8, 9, 10]` *(Notice tags 1–5 are completely gone and cannot be touched again).*
    - **Step 2 — Messages 6, 7, and 8 fail:**
      - Worker calls `basic.reject(6, requeue=true)`, `basic.reject(7, requeue=true)`, `basic.reject(8, requeue=true)` (or a batch `basic.nack(8, multiple=true, requeue=true)`).
      - The broker processes them and removes them from the unacked ledger, requeueing them.
      - **Remaining Ledger:** `[9, 10]` *(Tags 6, 7, and 8 are also gone from the unacked ledger).*
    - **Step 3 — Messages 9 and 10 succeed:**
      - Worker sends `basic.ack(10, multiple=true)`
      - Broker finds all unacked tags $\le 10$ on its *current* ledger (`[9, 10]`) and deletes them.
      - **Remaining Ledger:** `[]` (Empty).
    - **The takeaway:** `multiple=true` doesn't blindly assume numbers 1 through 10. It tells the broker: *"Wipe everything currently on your active channel ledger up to this tag."* Because failed tags were already settled and removed in Step 2, they are safely untouched.

    </details>
- **what `requeue` actually decides:**
  - `requeue=true`: the message is placed back at (or near) its original position in the queue — another worker (or this one) will receive it again
  - `requeue=false`: the message is discarded or dead-lettered (§5.4's DLX lifecycle) — this is how a poison message finally escapes the retry loop
- **the scope rule:** a delivery tag is valid **only within the channel it arrived on** — acking on the wrong channel, acking twice, or acking an unknown tag is a protocol violation (`406 PRECONDITION_FAILED`)
- **automatic requeue on disconnect:** if a worker's channel or connection dies before acking, every outstanding delivery is automatically requeued with `redelivered=true` — this is the claim-lease mechanism from Doubt 2's Queue Engine, now given its exact wire form

Acknowledgement is solved. But a fast broker pushing to a slow worker will still overwhelm it — exactly the cascading OOM crash we derived in Doubt 3.

> *"How does a worker tell the broker 'send me at most N unacknowledged messages at a time', so the broker never floods a slow worker's memory?"*

## 3. Flow control — basic.qos (prefetch)

- **the solution — `basic.qos` (classId=60, methodId=10):**
  ```
  field 1  prefetch-size   long (u32)   window in octets (always send 0 — RabbitMQ does not implement a non-zero byte window)
  field 2  prefetch-count  short (u16)  window in messages — the real lever
  field 3  global          bit          apply per-connection instead of per-consumer (largely deprecated)
  ```
  - the broker replies `basic.qos-ok` (60, 11) with no fields
  - **the mechanism:** the broker will never have more than `prefetch-count` unacknowledged deliveries in flight to that consumer at once — exactly the concurrency throttle we derived abstractly in Doubt 3's "consumer-driven prefetch" primitive
  - **Example — consumer-level throttling across different services:**
    - **Order Service Publisher Context:** recall our e-commerce checkout publisher from Origins (§3.3 architecture diagram); while the Order Service is busy publishing `OrderPlaced` events on its channel, the downstream subscriber workers (Email, Fraud, Inventory) each independently open their own worker channels and enforce their own tailor-made prefetch throttling
    - **Email Worker** (lightweight I/O, takes ~500ms): calls `channel.basic_qos(prefetch_count=50)` $\rightarrow$ broker maintains up to 50 unacked emails in flight for it
    - **Fraud ML Worker** (heavy API calls, takes ~5 seconds): calls `channel.basic_qos(prefetch_count=2)` $\rightarrow$ broker holds back its queue volume, feeding it only 2 tasks at a time so its RAM never OOMs
    - each consumer worker process independently negotiates its own throughput window based on its native workload and hardware capacity
  - **a RabbitMQ deviation worth knowing:** the spec says prefetch should be shared across all consumers on a channel; RabbitMQ applies it **per individual consumer** instead (the `per_consumer_qos` capability) — a protocol detail that differs between implementations, exactly the kind of gap a from-scratch implementer must verify against their target broker

The full consumption lifecycle — register, receive, settle, throttle — is now complete. Every sub-problem of "deliver one message through a broker" has a concrete wire mechanism. But one question remains unanswered since §5.3 first raised durability: how does the *publisher* actually find out whether its message survived?

> *"`basic.publish` has no reply frame at all — so how does a publisher ever learn whether the broker actually accepted and durably stored its message, rather than silently losing it?"*

---

## Sources
- [AMQP 0-9-1 Specification (OASIS / AMQP Working Group 2008)](https://www.amqp.org/spec/0.9.1) — accessed: 2026-12-24 · owns wire specification, method definitions, and frame layouts.
- [John O'Hara (2007), 'Toward a Commodity Enterprise Middleware', ACM Queue](https://queue.acm.org/detail.cfm?id=1242750) — accessed: 2026-12-24 · owns original broker architectural intent and enterprise messaging deconstruction at JPMorgan Chase.
- AMQP Working Group (2008), AMQP 0-9-1 Specification, Section 1.9 (Basic Class - Consuming and Acknowledging).

**Verification note:** Spliced directly from verified source file `amqp.md` and grounded against John O'Hara's foundational middleware research and the official AMQP 0-9-1 / RabbitMQ specification standards.
