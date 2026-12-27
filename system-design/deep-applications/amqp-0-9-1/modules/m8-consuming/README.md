# M8 · How Does a Consumer Receive a Message and Tell the Broker It's Done?

> **Module question:** How do consumer workers receive deliveries, settle them with acks/nacks, bound and space out retries, throttle via prefetch, share a queue across a pool, detach cleanly — and how does a one-off client pull a single message instead?
> **Domain spine:** E-commerce checkout publisher (`OrderSvc`) $\rightarrow$ AMQP Broker $\rightarrow$ Subscriber worker pools (Email, Inventory, Fraud).

---
## Table of contents

- [1. Registering interest — basic.consume and basic.deliver](#1-registering-interest--basicconsume-and-basicdeliver)
- [2. Settling the delivery — basic.ack, basic.nack, basic.reject](#2-settling-the-delivery--basicack-basicnack-basicreject)
- [3. Counting failures and spacing out retries](#3-counting-failures-and-spacing-out-retries)
- [4. Flow control — basic.qos (prefetch)](#4-flow-control--basicqos-prefetch)
- [5. Sharing one queue across a worker pool](#5-sharing-one-queue-across-a-worker-pool)
- [6. Detaching cleanly — basic.cancel](#6-detaching-cleanly--basiccancel)
- [7. Pulling instead of being pushed — basic.get](#7-pulling-instead-of-being-pushed--basicget)

---



A message is sitting in a durable queue. A worker process wants it. \
We derived in [M1's Doubt 2](../m1-origins/README.md#4-doubt-2--why-a-database-table-fails-as-a-queue) that pull-based polling wastes CPU and adds latency — so the broker must *push* messages to consumers the moment they're ready. \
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
  - this is a content-bearing method (the 4th one, alongside `publish`/`return`/`get-ok` from [M4 §3](../m4-methods/README.md#3-synchronous-rpcs-vs-asynchronous-streaming-and-content-bearing-methods)) — so it is immediately followed by a content header frame and body frame(s), exactly mirroring the publisher's own 3-frame sequence from [M7 §1](../m7-publishing/README.md#1-the-3-frame-sequence--method-content-header-body)
  - **what the delivery tag is actually for (The Tracking Ticket):**
    - when the broker pushes a message down to a worker, it needs a way to track upon the worker's reply - *which specific message* out of thousands in flight the worker is talking about
    - the broker stamps a temporary receipt number (**broker-assigned, per-channel, strictly-increasing, never-zero integer** (u64)) onto the delivery: the **`delivery-tag`** (e.g., `delivery_tag = 42`)
      - zero is reserved to mean "every message received so far" (used by the `multiple` flag in acknowledgements — see [§2](#2-settling-the-delivery--basicack-basicnack-basicreject))
      - **why per-channel, not per-connection:** channels are independent conversations ([M2 §3](../m2-framing/README.md#3-running-turns-in-parallel--add-a-channel-number)); each gets its own tag sequence so one channel's volume doesn't leak into another's numbering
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

> 💡 **Architectural Consequence: Destructive Deletion on ACK**
>
> - **In-Flight Persistence:** AMQP queues persist messages on disk/RAM **only while they are waiting to be processed**.
> - **Immediate Deletion:** The moment the broker receives `basic.ack`, **it immediately deletes the message from storage**.
> - **No Historical Replay:** An AMQP queue is a temporary task buffer, not a log file. Once a message is ACKed and deleted:
>   - A bug fix deployed 3 hours later **cannot** re-read or replay the ACKed messages from 3 hours ago.
>   - A new analytics service joining next week **cannot** read past historical events from the broker.
>   - Replayability requires keeping a separate archive outside AMQP (e.g., S3, database, or a log-based engine like Kafka).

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
  - `requeue=false`: the message is discarded or dead-lettered ([M6 §7](../m6-routing/README.md#7-the-default-exchange-and-the-dead-letter-lifecycle)'s DLX lifecycle) — this is how a poison message finally escapes the retry loop
- **the scope rule:** a delivery tag is valid **only within the channel it arrived on** — acking on the wrong channel, acking twice, or acking an unknown tag is a protocol violation (`406 PRECONDITION_FAILED`)
- **automatic requeue on disconnect:** if a worker's channel or connection dies before acking, every outstanding delivery is automatically requeued with `redelivered=true` — this is the claim-lease mechanism from [M1 Doubt 2's Queue Engine](../m1-origins/README.md#conclusion-doubt-2), now given its exact wire form
- **but "dies" how — what if the worker's machine loses power and never says goodbye?**
  - a crashed machine sends no `channel.close`, no `connection.close`, not even a TCP reset — on the broker's side the socket still looks open
  - the heartbeat timeout negotiated at connection time is what notices: after two missed heartbeats the broker declares the worker unreachable and drops the connection ([M5 §6](../m5-handshake/README.md#6-ending-a-lane-or-the-whole-pipe--channelclose-and-connectionclose)) — and every delivery it held unacknowledged is requeued with `redelivered=true`
- **but a worker can be alive and still never finish:**
  - the Email worker's job thread hangs forever on an SMTP server that accepted the TCP connection and then went silent
  - its client library's I/O thread keeps answering heartbeats the whole time — the connection is healthy, so nothing is ever requeued
  - the deliveries it holds are stuck with it indefinitely, while other workers sit idle — this is the case [M1 Doubt 2](../m1-origins/README.md#conclusion-doubt-2)'s "claim leases, automatically reclaimed … after a configured lease duration" was meant for
  - **RabbitMQ's answer — the delivery acknowledgement timeout:** if a delivery stays unacknowledged longer than the timeout (default **30 minutes**; configurable per queue with the `x-consumer-timeout` argument), the broker gives up on that consumer:
    - if the client advertised `consumer_cancel_notify` ([M5 §2](../m5-handshake/README.md#2-the-first-frame-and-authentication--connectionstart-and-start-ok)), the consumer is cancelled with a broker-sent `basic.cancel` ([§6](#6-detaching-cleanly--basiccancel)); otherwise its whole channel is closed with `406 PRECONDITION_FAILED`
    - either way, the stuck deliveries go back to the queue for another worker
    - from RabbitMQ 4.3 this timeout applies only to quorum queues ([M6 §6](../m6-routing/README.md#6-surviving-the-loss-of-the-whole-node--quorum-queues))
  - the lesson: heartbeats prove a worker's *connection* is alive; only the ack timeout notices that its *work* has stopped
- **but must a worker kill its own channel just to get its unacked messages back?**
  - e.g. the Email worker loses its SMTP connection while holding 20 unacked deliveries; it wants them all back in the queue, but closing and reopening its channel would also throw away its consumer registration and prefetch setting
  - **`basic.recover` (`classId=60, methodId=110`):** `requeue` (bit) — *"redeliver everything I hold unacknowledged on this channel"*
    - `requeue=true`: every unacked delivery goes back to the queue, marked `redelivered=true`, and may be delivered to any consumer
    - `requeue=false` (spec: redeliver to the same consumer) — **RabbitMQ does not support it**
  - **`basic.recover-ok` (60, 111):** no fields
  - it is the same requeue as the disconnect case, applied to the same unacked ledger — just requested explicitly, without tearing the channel down

Acknowledgement is solved: every delivery now ends in an ack, a requeue, or a dead-letter. But `requeue=false` — "how a poison message finally escapes the retry loop" — only works if some worker lives long enough to *choose* it. In [M6 §7](../m6-routing/README.md#7-the-default-exchange-and-the-dead-letter-lifecycle)'s death spiral, the workers *crash* on the poisoned message: each crash drops the connection, the message is requeued, and no one ever sends `requeue=false`. And a worker that does survive sees only `redelivered` — a single bit that reads the same on the 2nd attempt as on the 50th.

> *"How does the broker tell a message's first failure from its fiftieth — and end, or slow down, a retry loop that no worker ever ends?"*

## 3. Counting failures and spacing out retries

- **the instinct:** let the worker count — keep a counter per `message-id` in the worker's memory
- **why that breaks:**
  - the worker that crashes takes its memory with it
  - the next attempt usually lands on a *different* worker, which has never seen the message
  - and a requeue puts the original message back unchanged — no worker can stamp "attempt 3" onto it on the way back
  - so the count has to live where the message lives: in the broker
- **AMQP 0-9-1 has no such counter — RabbitMQ's quorum queues ([M6 §6](../m6-routing/README.md#6-surviving-the-loss-of-the-whole-node--quorum-queues)) add one:**
  - the queue counts unsuccessful delivery attempts per message and exposes the count in an **`x-delivery-count`** entry of the message's `headers` table ([M7 §1](../m7-publishing/README.md#1-the-3-frame-sequence--method-content-header-body)) on every redelivery
  - **`delivery-limit`** (queue argument `x-delivery-limit`; default **20** since RabbitMQ 4.0): once a message has been redelivered more times than the limit, the queue stops redelivering it — it is **dropped, or dead-lettered if the queue has a dead-letter exchange** (the 4th trigger in [M6 §7](../m6-routing/README.md#7-the-default-exchange-and-the-dead-letter-lifecycle))
  - the death spiral now ends on its own: after 20 crashes the poisoned message lands in quarantine, where the on-call engineer can inspect it ([§7](#7-pulling-instead-of-being-pushed--basicget))
  - a worker that survives can also read `x-delivery-count` and give up earlier itself — e.g. `basic.nack(requeue=false)` on the 3rd attempt
- **a second problem — retries come back instantly:**
  - a requeued message is redelivered within milliseconds
  - when the failure is transient — the SMTP provider is down for 5 minutes — all 20 attempts burn out in about a second, and a perfectly good receipt is dead-lettered
  - what's needed is a *wait* between attempts, ideally a growing one (backoff)
  - **the instinct:** the worker sleeps before it nacks
    - but while it sleeps it still holds the delivery, occupying one of its prefetch slots ([§4](#4-flow-control--basicqos-prefetch)) and doing no other work — and a long enough sleep trips the ack timeout ([§2](#2-settling-the-delivery--basicack-basicnack-basicreject))
- **AMQP has no "redeliver this in 5 minutes" — but [M6 §7](../m6-routing/README.md#7-the-default-exchange-and-the-dead-letter-lifecycle) already hinted at one built from parts: "a `retry_queue` with a 10-minute TTL":**
  - declare a delay queue `email_retry` with **no consumers**, `x-message-ttl = 60000`, `x-dead-letter-exchange = ""` (the default exchange) and `x-dead-letter-routing-key = "email_tasks"`
  - on a transient failure, the worker **acks** the failed delivery and **republishes a copy** into `email_retry`
  - nobody consumes `email_retry`; after 60 seconds the copy expires, is dead-lettered to the default exchange, and the default exchange routes it by name straight back into `email_tasks` — a delayed retry built only from queues, a TTL, and a dead-letter exchange
  - the copy is a *new* message, so the quorum queue's `x-delivery-count` starts again from zero; the worker therefore carries its own counter in the copy's `headers` (e.g. `retry-attempt: 2`) and, after the last attempt, publishes to the dead-letter exchange instead of the delay queue
- **exponential backoff needs a different delay on every attempt — 1 minute, then 5, then 30:**
  - `x-message-ttl` is one fixed delay for the whole queue
  - **the instinct:** set the delay per message instead, with the `expiration` property ([M7 §1](../m7-publishing/README.md#1-the-3-frame-sequence--method-content-header-body)) — a string of milliseconds, e.g. `"300000"` for 5 minutes
  - when a message has both, **the lower of the queue's `x-message-ttl` and the message's `expiration` applies**
  - **the trap:** an expired message is only removed when it **reaches the head of the queue** — so a 1-minute retry queued behind a 30-minute retry waits the full 30 minutes, blocked by the message in front of it (the same head-of-line problem as [M1 Doubt 3](../m1-origins/README.md#problem-subscription-selectors)'s filtered subscriptions)
  - so real setups use **one delay queue per backoff level** — `email_retry_1m`, `email_retry_5m`, `email_retry_30m` — each with its own `x-message-ttl`; within one queue every message has the same delay, so the head is always the first to expire
- this completes [M1's Doubt 2](../m1-origins/README.md#conclusion-doubt-2) failure lifecycle — **retry count → backoff → dead-letter** — built from AMQP's parts plus one RabbitMQ counter

Failures are now counted, spaced out, and finally quarantined. But a healthy worker has a different problem: a fast broker pushing to a slow worker will still overwhelm it — exactly the cascading OOM crash we derived in [M1's Doubt 3](../m1-origins/README.md#problem-consumer-prefetch).

> *"How does a worker tell the broker 'send me at most N unacknowledged messages at a time', so the broker never floods a slow worker's memory?"*

## 4. Flow control — basic.qos (prefetch)

- **the solution — `basic.qos` (classId=60, methodId=10):**
  ```
  field 1  prefetch-size   long (u32)   window in octets (always send 0 — RabbitMQ does not implement a non-zero byte window)
  field 2  prefetch-count  short (u16)  window in messages — the real lever
  field 3  global          bit          spec: 0 = this channel, 1 = whole connection
                                        RabbitMQ: 0 = per consumer, 1 = shared by all consumers on the channel
                                        (global=1 is deprecated, and disabled by default from RabbitMQ 4.3)
  ```
  - the broker replies `basic.qos-ok` (60, 11) with no fields
  - **the mechanism:** the broker will never have more than `prefetch-count` unacknowledged deliveries in flight to that consumer at once — exactly the concurrency throttle we derived abstractly in [M1 Doubt 3](../m1-origins/README.md#problem-consumer-prefetch)'s "consumer-driven prefetch" primitive
  - **Example — consumer-level throttling across different services:**
    - **Order Service Publisher Context:** recall our e-commerce checkout publisher from [M1 §8's architecture diagram](../m1-origins/README.md#8-the-architecture-we-just-uncovered--assembling-the-puzzle); while the Order Service is busy publishing `OrderPlaced` events on its channel, the downstream subscriber workers (Email, Fraud, Inventory) each independently open their own worker channels and enforce their own tailor-made prefetch throttling
    - **Email Worker** (lightweight I/O, takes ~500ms): calls `channel.basic_qos(prefetch_count=50)` $\rightarrow$ broker maintains up to 50 unacked emails in flight for it
    - **Fraud ML Worker** (heavy API calls, takes ~5 seconds): calls `channel.basic_qos(prefetch_count=2)` $\rightarrow$ broker holds back its queue volume, feeding it only 2 tasks at a time so its RAM never OOMs
    - each consumer worker process independently negotiates its own throughput window based on its native workload and hardware capacity
  - **a RabbitMQ deviation worth knowing:** the spec says prefetch should be shared across all consumers on a channel; RabbitMQ applies it **per individual consumer** instead (the `per_consumer_qos` capability) — a protocol detail that differs between implementations, exactly the kind of gap a from-scratch implementer must verify against their target broker

Each worker now controls its own pace. But the Email service is not one worker — it's a *pool* of five processes, all wanting work from `email_tasks`. In [M1 Doubt 3](../m1-origins/README.md#6-doubt-3--what-happens-when-you-pair-an-l7-load-balancer-with-a-queue-engine), "svc1's LB dispatches to one of svc1's worker instances" — the load balancer spread work across the pool. That load balancer is gone.

> *"When several workers consume the same queue, who decides which one gets each message — and what if a queue must be worked by only one consumer at a time?"*

## 5. Sharing one queue across a worker pool

- **the instinct:** give each worker its own queue — `email_tasks_1` … `email_tasks_5`, all bound to `orders`
- **why that breaks:** a binding copies every matching message into *every* bound queue ([M6 §4](../m6-routing/README.md#4-the-mechanism-of-routing--how-a-message-moves-from-exchange-to-queue)) — each receipt would be sent five times; and letting `OrderSvc` pick one of five queues drags the consumer's layout back into the publisher, exactly what Exchanges were invented to stop
- **the solution — competing consumers on one queue:**
  - all five workers call `basic.consume` on the same `email_tasks`
  - a queue holds one copy of each message, so each message goes to **exactly one** of them
  - the broker hands messages out **round-robin among the consumers that can take one right now**

> 💡 **Architectural Rule of Thumb: Worker Pools vs. Disjoint Services**
>
> - **Scale-out Workers of the SAME Service (Competing Consumers):**
>   - Share **ONE single queue** (e.g., 5 `EmailWorker` instances all consuming from `email_tasks`).
>   - The broker distributes messages **round-robin** — each message is processed by **exactly 1 worker**.
>
> - **Different / Disjoint Services (Pub-Sub / Fanout):**
>   - **MUST EACH HAVE THEIR OWN QUEUE** bound to the exchange (`email_queue`, `inventory_queue`, `fraud_queue`).
>   - The exchange broadcasts the message into **all N queues** — each service receives **100% of the published messages**.
>
> *Never connect two different services to the same queue, or they will steal messages from each other!*

- **prefetch quietly balances the pool:**
  - a consumer whose prefetch window ([§4](#4-flow-control--basicqos-prefetch)) is full is *blocked* — it is skipped until it acks something
  - so a worker that slows down (a big attachment, a slow SMTP reply) stops receiving, and its share flows to the others — no load balancer needed
- **not every worker is equal — consumer priority:**
  - `basic.consume`'s `arguments` table ([§1](#1-registering-interest--basicconsume-and-basicdeliver)) accepts `x-priority`, an integer (default `0`; higher wins; negatives allowed)
  - messages go to the highest-priority consumers while they can take them, and only spill to lower-priority ones when those are blocked; equal priorities share round-robin
  - e.g. Email workers on dedicated machines consume with `x-priority = 10`; cheap spot instances with `0` only pick up the overflow
- **but some queues must be worked by one consumer at a time:**
  - Inventory decrements stock: two `OrderPlaced` events for the same last item must be applied in order — with five competing consumers, event 1 and event 2 go to different workers and can finish in either order
  - **the instinct:** run only one Inventory worker — but if it dies, nothing consumes the queue until someone restarts it
  - **`exclusive` consumer** (field 6 of `basic.consume`, [§1](#1-registering-interest--basicconsume-and-basicdeliver)): the broker refuses any second consumer on the queue — one at a time is guaranteed, but there is still no standby; and RabbitMQ honours the flag only on classic queues (quorum queues ignore it)
  - **single active consumer:** declare the queue with `x-single-active-consumer = true` in its `arguments` ([M6 §2](../m6-routing/README.md#2-declaring-a-queue--the-storage-buffers))
    - any number of workers may register; the broker delivers to **only one** of them — the *active* consumer — while the rest wait
    - when the active consumer is cancelled or dies (e.g. detected by heartbeat timeout, [M5 §6](../m5-handshake/README.md#6-ending-a-lane-or-the-whole-pipe--channelclose-and-connectionclose)), the broker promotes another — order is kept, and a standby is always ready
    - works on classic and quorum queues; it cannot be combined with an `exclusive` consumer

The pool now shares its queue — evenly, by priority, or one at a time. But workers don't run forever: a rolling deploy or a scale-down sends `SIGTERM` to one worker in the pool while it holds several unacknowledged deliveries in flight.

> *"How does a worker stop receiving new messages entirely — without dropping the jobs it is already processing — and how does it learn if the broker cut it off instead?"*

## 6. Detaching cleanly — basic.cancel

- **the instinct:** on `SIGTERM`, just close the connection
- **why that breaks:**
  - every unacked delivery is requeued with `redelivered=true` ([§2](#2-settling-the-delivery--basicack-basicnack-basicreject)) — the half-finished jobs get done twice
  - and if it waits to finish them before closing, the broker keeps pushing new deliveries up to the prefetch window ([§4](#4-flow-control--basicqos-prefetch)) the whole time — the worker can never drain to zero
  - this is [M1 Doubt 3](../m1-origins/README.md#problem-consumer-lifecycle)'s graceful-shutdown problem: the L7 load balancer's health-check lag kept routing work to a dying worker
- **the solution — cancel the subscription, keep the channel:**
  - **`basic.cancel` (`classId=60, methodId=30`):** `consumer-tag` (shortstr) — which subscription to end (from `consume-ok`, [§1](#1-registering-interest--basicconsume-and-basicdeliver)); `nowait` (bit)
  - **`basic.cancel-ok` (60, 31):** `consumer-tag` (shortstr) — after this, no further deliveries for that tag will arrive
  - the channel and its unacked ledger stay intact: deliveries already received can still be acked normally
  - deliveries the broker sent *before* it processed the cancel may still arrive between `cancel` and `cancel-ok` — they must be processed and acked too
- **the graceful shutdown sequence, entirely over the existing socket:**
  1. `SIGTERM` arrives → worker sends `basic.cancel(consumer-tag)`
  2. broker replies `basic.cancel-ok` → no new deliveries from here on
  3. worker finishes its in-flight jobs and sends `basic.ack` for each ([§2](#2-settling-the-delivery--basicack-basicnack-basicreject))
  4. worker sends `channel.close` and `connection.close` ([M5 §6](../m5-handshake/README.md#6-ending-a-lane-or-the-whole-pipe--channelclose-and-connectionclose)) and exits
  - no health-check lag, no rejected deliveries, no duplicate work
- **the reverse direction — the broker cancels the consumer:**
  - a subscription can also end without the worker asking: the queue was deleted (`queue.delete`, [M6 §2](../m6-routing/README.md#2-declaring-a-queue--the-storage-buffers)), or the cluster node hosting it failed
  - in the plain spec, the worker is never told — it simply stops receiving, and sits idle forever believing the queue is empty
  - RabbitMQ's extension: if the client's `client_properties` ([M5 §2](../m5-handshake/README.md#2-the-first-frame-and-authentication--connectionstart-and-start-ok)) carry `capabilities` with `consumer_cancel_notify = true`, the broker sends **`basic.cancel`** *to the client* with the affected `consumer-tag`
  - the worker can then re-declare and re-subscribe, or alert, instead of silently starving

Every consumer so far has been a long-lived subscription — and we can now start one and end one cleanly. But not every client wants a subscription at all: in [M6 §7](../m6-routing/README.md#7-the-default-exchange-and-the-dead-letter-lifecycle), the on-call engineer needs to "inspect the failure" by looking at exactly one poisoned message sitting in the dead-letter queue.

> *"How does a client fetch exactly one message, once, without ever registering as a consumer?"*

## 7. Pulling instead of being pushed — basic.get

- **the instinct:** `basic.consume` on the dead-letter queue, take the first delivery, then `basic.cancel`
- **why that's awkward:**
  - the broker pushes up to the prefetch window ([§4](#4-flow-control--basicqos-prefetch)) at once — without a `basic.qos` limit, that is the entire dead-letter queue landing on the engineer's script
  - even with `prefetch_count=1`, it takes `qos` + `consume` + `cancel` round trips, plus handling deliveries that arrive late after the cancel ([§6](#6-detaching-cleanly--basiccancel)) — all to read one message
- **the solution — a synchronous pull:**
  - **`basic.get` (`classId=60, methodId=70`):** `ticket` (short, reserved), `queue` (shortstr), `no-ack` (bit)
  - the broker answers with exactly one of two replies:
    - **`basic.get-ok` (60, 71):** `delivery-tag` (longlong), `redelivered` (bit), `exchange` (shortstr), `routing-key` (shortstr), `message-count` (long) — the number of messages still ready in the queue
      - a content-bearing method ([M4 §3](../m4-methods/README.md#3-synchronous-rpcs-vs-asynchronous-streaming-and-content-bearing-methods)): followed by a content header frame and body frame(s), exactly like `basic.deliver`
    - **`basic.get-empty` (60, 72):** a single reserved `shortstr` — the queue has nothing to give
  - the delivery tag comes from the same per-channel sequence as `basic.deliver`, so settlement is unchanged ([§2](#2-settling-the-delivery--basicack-basicnack-basicreject)): the engineer inspects the message, then `basic.reject(requeue=true)` to leave it in quarantine, or `basic.ack` once it has been fixed and republished
  - `message-count` tells a one-off script when it has drained the queue
- **why workers should not use it:**
  - every `basic.get` is a full round trip for one message; a worker looping on it is [M1 Doubt 2](../m1-origins/README.md#4-doubt-2--why-a-database-table-fails-as-a-queue)'s polling dilemma all over again — hammer the broker with `get-empty` all night, or sleep between polls and add lag to every message
  - push (`basic.consume`) is for workers; pull (`basic.get`) is for one-off inspection and scripts

The full consumption lifecycle — register, receive, settle, retry, throttle, share, detach — is now complete, with a pull path for one-off reads. Every sub-problem of "deliver one message through a broker" has a concrete wire mechanism. But one question remains unanswered since [M6 §5](../m6-routing/README.md#5-the-durability-matrix-and-on-disk-recovery-sequence) first raised durability: how does the *publisher* actually find out whether its message survived?

> *"`basic.publish` has no reply frame at all — so how does a publisher ever learn whether the broker actually accepted and durably stored its message, rather than silently losing it?"*

---

## Sources
- [AMQP 0-9-1 Specification (OASIS / AMQP Working Group 2008)](https://www.amqp.org/spec/0.9.1) — accessed: 2026-12-24 · owns wire specification, method definitions, and frame layouts.
- [John O'Hara (2007), 'Toward a Commodity Enterprise Middleware', ACM Queue](https://queue.acm.org/detail.cfm?id=1242750) — accessed: 2026-12-24 · owns original broker architectural intent and enterprise messaging deconstruction at JPMorgan Chase.
- AMQP Working Group (2008), AMQP 0-9-1 Specification, Section 1.9 (Basic Class - Consuming and Acknowledging).

**Verification note:** Spliced directly from verified source file `amqp.md` and grounded against John O'Hara's foundational middleware research and the official AMQP 0-9-1 / RabbitMQ specification standards.
