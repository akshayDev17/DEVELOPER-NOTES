## 6. The sub-problem: actually sending it — basic.publish and its content

**The problem.** The publisher has a message — exchange, routing key, metadata (content type, priority, TTL, headers…), body bytes — and must put it on the wire. How is one message spread over frames? And what happens when it routes to no queue at all?

**The solution in one line.** One **content-bearing method** frame (`basic.publish`), then exactly one **content header** frame (class id, body size, property flags, property list), then one or more **body** frames — all on the same channel, never interleaved with other content there. `mandatory` + **`basic.return`** tells the publisher when nobody was listening.

---

### 6.1 basic.publish and its content

```
basic.publish  classId=60 methodId=40
field 1  ticket        short   reserved, must be 0
field 2  exchange      shortstr  exchange name; "" = default exchange
field 3  routing-key   shortstr  routing key
field 4  mandatory     bit    1 = return message if unroutable
field 5  immediate     bit    1 = return message if it cannot be delivered to a consumer now
-- bits 4 and 5 share one octet, LSB first: octet = mandatory<<0 | immediate<<1
then: content header frame + body frame(s), on the same channel
```

Rules and RabbitMQ behaviour:

- `basic.publish` is **asynchronous**: there is no `publish-ok`. Errors surface as a **channel exception** (`channel.close`) or a **connection exception**. Publishing to a nonexistent exchange → **404 not-found** (channel error).
- Publishing to an exchange declared `internal` → **403 access-refused**.
- **`immediate=true` is not implemented by RabbitMQ**: `rabbit_channel.erl` raises `not_implemented, "immediate=true"` → **540**, a *hard* error that closes the **connection**. Always send `immediate = 0` when publishing to RabbitMQ.
- `mandatory=true` with no matching queue: the broker sends `basic.return` (with the message content) and then, if the channel is in confirm mode, `basic.ack` for the message (see §8.1). If the channel is not in confirm mode, an unroutable mandatory message is still returned.
- `mandatory=false` and no matching queue: silently dropped.

**Content header for a `basic` message** — property flag bits and the property types, in wire order / bit order:

| Flag bit | Property (wire field) | Plain name | Type | Notes |
|---|---|---|---|---|
| 15 | `content-type` | MIME content type | shortstr | e.g. `application/json` |
| 14 | `content-encoding` | MIME content encoding | shortstr | e.g. `gzip` |
| 13 | `headers` | message headers | table | used by the headers exchange and `x-match` |
| 12 | `delivery-mode` | persistence | octet | **1** = non-persistent, **2** = persistent |
| 11 | `priority` | message priority | octet | 0..9 (0..`x-max-priority-1` for a priority queue) |
| 10 | `correlation-id` | correlation identifier | shortstr | application-level RPC correlation |
| 9 | `reply-to` | reply-to address | shortstr | usually a private reply queue name |
| 8 | `expiration` | message TTL | shortstr | **a decimal-string number of milliseconds** |
| 7 | `message-id` | application message id | shortstr | used for dedupe by convention |
| 6 | `timestamp` | message timestamp | timestamp (u64) | **seconds** since epoch |
| 5 | `type` | message type name | shortstr | application-level |
| 4 | `user-id` | creating user id | shortstr | RabbitMQ validates it against the authenticated username |
| 3 | `app-id` | creating application id | shortstr | application-level |
| 2 | `cluster-id` / `reserved` | reserved | shortstr | must be empty |

`propertyFlags`: bits 15..2 carry presence of the 14 properties, bit 0 is the continuation bit ("bit 0 set → another 16-bit property-flags word follows"), bit 1 reserved. A property present with a byte flag must be encoded **in this order**, skipping absent ones. Bit properties cannot exist in the `basic` class; all 14 are non-bit.

**`expiration` is a string** (`shortstr`), not an integer — e.g. `"60000"` for 60 s of per-message TTL.

---

### 6.2 basic.return, mandatory and the immediate flag

| Method | ID | Fields, wire order |
|---|---|---|
| `basic.return` | 60 / 50 | `replyCode` u16 · `replyText` shortstr · `exchangeName` shortstr · `routingKey` shortstr — **then content header + body** |

- The broker sends `basic.return` when a message is **unroutable and published `mandatory`**, or (in a spec-compliant broker) when `immediate` was set and no consumer was available.
- RabbitMQ sends `replyCode = 312`, `replyText = "NO_ROUTE"` for the mandatory case (`rabbit_channel:basic_return/5` looks the code up from the `no_route` atom in the framing table).
- The message content follows the method frame exactly as it was published. Ordering: `basic.return` before the confirm.
- In a **transactional** channel RabbitMQ sends `basic.return` before `tx.commit-ok`; older versions differed (immediate vs on commit).
- `immediate`: the spec says a message that cannot be delivered *to a consumer immediately* (pending data on the queue, or no consumers) is returned with `replyCode 313 no-consumers`. **RabbitMQ does not implement it and closes the connection with 540 if you set it.** A minimal broker can either implement 313 as the spec describes, or do what RabbitMQ does; document which.

**Where this leaves you.** The message bytes are in a queue. Next: how a consumer gets them and tells the broker it is done — see §7.

---

## 7. The sub-problem: actually receiving it and confirming — consume, deliver, ack

**The problem.** A consumer wants messages from a queue. How do they arrive, how does the broker remember what is still unacknowledged, how does the consumer say "done" or "not done, requeue", and how do you stop a fast broker from drowning a slow consumer? What about priority and exclusive consumers?

**The solution in one line.** `basic.consume` registers a consumer and the broker pushes `basic.deliver` frames; each delivery gets a per-channel, never-zero **delivery tag**; `basic.ack` / `basic.nack` / `basic.reject` settle it; `basic.qos` sets a **prefetch** window of unacknowledged deliveries; `basic.get` is the synchronous pull alternative.

---

### 7.1 basic.consume, basic.cancel, basic.deliver, basic.get

| Method | ID | Fields, wire order |
|---|---|---|
| `basic.consume` | 60 / 20 | `ticket` u16 (0) · `queueName` shortstr · `consumerTag` shortstr (**empty = server generates**) · **bits:** `doNotDeliverToSelfFlag` (no-local), `skipAcknowledgementFlag` (no-ack), `exclusiveFlag`, `doNotWaitForReplyFlag` · `consumerArguments` table |
| `basic.consume-ok` | 60 / 21 | `consumerTag` shortstr |
| `basic.cancel` | 60 / 30 | `consumerTag` shortstr · **bit:** `doNotWaitForReplyFlag` |
| `basic.cancel-ok` | 60 / 31 | `consumerTag` shortstr |
| `basic.deliver` | 60 / 60 | `consumerTag` shortstr · `deliveryTag` **u64** · **bit:** `redeliveredFlag` · `exchangeName` shortstr · `routingKey` shortstr — **then content header + body** |
| `basic.get` | 60 / 70 | `ticket` u16 (0) · `queueName` shortstr · **bit:** `skipAcknowledgementFlag` |
| `basic.get-ok` | 60 / 71 | `deliveryTag` u64 · **bit:** `redeliveredFlag` · `exchangeName` shortstr · `routingKey` shortstr · `messageCount` u32 — **then content header + body** |
| `basic.get-empty` | 60 / 72 | `reserved` shortstr (must be `""`) |

Semantics:

- **A consumer is a request for messages, not a durable subscription.** "Consumers last as long as the channel they were declared on, or until the client cancels them."
- **`consumerTag` is per-channel.** Two channels (even on the same connection) may use the same tag. Supplying a tag that already exists on that channel → 530 not-allowed. An empty tag means the server generates one and returns it in `basic.consume-ok`.
- **`no-local`** — "the server will not send messages to the connection that published them". **RabbitMQ ignores it** (`no_local = _Unsupported` in `rabbit_channel.erl`). Do not depend on it.
- **`no-ack` (= auto-ack / "fire and forget")**: the server considers the message delivered as soon as it has written it to the socket and dequeues it immediately. "Messages can get lost if a client dies before they are delivered to the application." Prefetch is **ignored** for no-ack consumers.
- **`exclusive`** (consumer): no other consumer on the queue; conflicts → 403 access-refused.
- **`basic.cancel`**: no further deliveries for that tag, but "the client may receive an arbitrary number of messages in between sending the cancel method and receiving the cancel-ok reply". Messages already delivered still need acknowledgement.
- **Server-sent `basic.cancel`** (RabbitMQ extension, capability `consumer_cancel_notify`): if the queue is deleted or the node hosting it fails, RabbitMQ sends `basic.cancel` to the client instead of going silent. Not sent when the broker is responding to a client `basic.cancel`. The client then answers `basic.cancel-ok`.
- **`basic.get` is a synchronous pull.** `get-ok` carries the message content; `get-empty` means nothing available. A message from `get-ok` **must be acknowledged** unless `no-ack` was set on the `get`. `basic.get` is explicitly "for specific types of application where synchronous functionality is more important than performance" — prefer `consume`.
- **`redeliveredFlag`**: "hint that the message may already have been processed". The client MUST NOT rely on it: "a fully robust client must be able to track duplicate received messages on non-transacted, and locally-transacted channels." RabbitMQ sets it `false` on first delivery, `true` on redelivery, and a message **may** be redelivered to a **different** consumer.
- **Automatic requeueing**: with manual acks, any delivery not acked is requeued when the channel or connection closes — including TCP loss, process crash and channel-level protocol exceptions. The requeued message arrives with `redeliveredFlag = true`.

---

### 7.2 basic.ack, basic.nack, basic.reject

| Method | ID | Fields, wire order |
|---|---|---|
| `basic.ack` | 60 / 80 | `deliveryTag` u64 · **bit:** `multipleFlag` |
| `basic.reject` | 60 / 90 | `deliveryTag` u64 · **bit:** `requeueFlag` (default in RabbitMQ's record: true) |
| `basic.nack` *ext* | 60 / 120 | `deliveryTag` u64 · **bits:** `multipleFlag`, `requeueFlag` |

- **`deliveryTag` is broker-assigned, per channel, strictly increasing, and must never be 0.** "The server MUST NOT use a zero value for delivery tags. Zero is reserved for client use, meaning 'all messages so far received'." RabbitMQ documents delivery tags as monotonic positive integers, presented as such by client libraries; the maximum is `9223372036854775807` (it is a 64-bit *signed* long in the client libraries). RabbitMQ's `basic.get-ok` also uses the same per-channel tag sequence.
- **Scope is the channel.** "The delivery tag is valid only within the channel from which the message was received. A client MUST NOT receive a message on one channel and then acknowledge it on another." Acking on the wrong channel, acking an unknown tag, or acking twice → **PRECONDITION_FAILED "unknown delivery tag N"** (channel error).
- **`multipleFlag = true`**: acknowledges all outstanding tags **up to and including** `deliveryTag` on that channel. `multiple = true, deliveryTag = 0` means "all outstanding". Example from RabbitMQ docs: with tags 5,6,7,8 outstanding, an ack of tag 8 with `multiple=true` acks 5→8; with `multiple=false` only 8.
- **`basic.ack`** is a positive acknowledgement. **`basic.reject`** is negative for exactly one delivery and cannot batch (`requeue` decides requeue vs discard/dead-letter). **`basic.nack`** is RabbitMQ's batching negative acknowledgement with the same three arguments as ack plus requeue.
- **`requeue = true`** puts the message back on the queue: "when a message is requeued, it will be placed to its original position in its queue, if possible", otherwise "closer to queue head".
- **Quorum queues distinguish `reject` from `nack`**: `basic.reject` signals processing **failed** and increments the message's delivery count (towards `x-delivery-limit`); `basic.nack` says "not processed now" and does **not** increment it. On classic queues the two are effectively interchangeable.
- **Ack semantics for a message obtained by `basic.get`** follow the same channel-scoped tag rules.
- **`basic.ack` is also used by the broker → client** in confirm mode (§8.1). So both directions of the same method ID exist.

---

### 7.3 Prefetch: basic.qos

```
basic.qos     classId=60 methodId=10
  field 1 prefetch-size   long   (u32)  window in octets
  field 2 prefetch-count  short  (u16)  window in messages
  field 3 global          bit           apply connection-wide instead of per channel
basic.qos-ok  classId=60 methodId=11    (no fields)
```

- `prefetchCount` = maximum number of **unacknowledged** deliveries before the broker must stop sending. `0` means "no specific limit". `prefetchSizeBytes` is a window in octets; `0` means no limit. The limit is ignored for `no-ack` consumers.
- The spec allows a broker to send *less* than allowed but "MUST NOT send more".
- **RabbitMQ deviation (documented): `prefetch_count` applies separately to each *consumer* on the channel, not shared across the channel.** The spec says "shared across all consumers on the channel"; RabbitMQ says "applied separately to each new consumer on the channel". This is the `per_consumer_qos` capability.
- `global = true` means a **connection-wide** (per-channel in the spec; RabbitMQ implements it as a limiter across the channel's consumers) limit. RabbitMQ: "the AMQP 0-9-1 specification does not explain what happens if you invoke `basic.qos` multiple times with different `global` values. RabbitMQ interprets this as meaning that the two prefetch limits should be enforced independently." So a consumer needs *both* limits to allow it: effective limit = min of the two, checked independently.
- **Global (per-channel) QoS is a deprecated feature, denied by default starting with RabbitMQ 4.3.** When `global=true` is not permitted, RabbitMQ **silently treats the call as `global=false`** (`rabbit_channel.erl` rewrites the field and reprocesses) rather than erroring.
- **`prefetch_size != 0` is NOT_IMPLEMENTED in RabbitMQ** — it raises a hard error (`not_implemented, "prefetch_size!=0"`). **Always send `prefetch_size = 0`.**
- Setting `basic.qos` before `basic.consume` is the normal order; `qos-ok` then applies to consumers created afterwards on the channel.

---

### 7.4 Consumer priority, single active consumer, priority queues

- **Consumer priorities** — `basic.consume` argument `x-priority` (integer, default 0, may be negative). "Higher numbers indicate higher priority." A consumer is **active** if it could receive a message without waiting (its prefetch not saturated, network not congested); otherwise **blocked**. Round-robin among active consumers of the same highest priority; lower-priority consumers only get messages when higher-priority ones are blocked. RabbitMQ "will not wait for a high priority blocked consumer to become unblocked if there is an active lower priority consumer ready."
- **Single active consumer** — queue argument `x-single-active-consumer = true`: only one consumer on the queue receives messages; others are on standby and take over if the active one goes away. Ordering is preserved through the handover.
- **Priority queues** — queue argument `x-max-priority` (integer, 0..255; 0–9 recommended). The message's `priority` property (octet) is then honoured: higher priority delivered first, same priority FIFO. Classic queues only; quorum queues give the full 0-31 range and ignore `x-max-priority`. RabbitMQ's base requirement in the spec is muddier: "The server MUST implement at least 2 priority levels for basic messages, where priorities 0-4 and 5-9 are treated as two distinct levels" and "MAY implement up to 10".
- **Delivery limits** — quorum queues: `x-delivery-limit` (default 20). When a message's delivery-count exceeds the limit it is dead-lettered or discarded. Only `basic.reject` (and `basic.get`-based rejects) counts toward it.

**Where this leaves you.** A message travelled publisher → exchange → queue → consumer and was acknowledged. Next: what the *publisher* can rely on — see §8.

---

## 8. The sub-problem: knowing it worked — confirms, guarantees, transactions

**The problem.** `basic.publish` has no reply. Did the broker take responsibility for the message, or did it vanish? What does "at least once" really guarantee, and what must the application still do itself (idempotency, dedupe)? What would the `tx` class buy instead?

**The solution in one line.** **Publisher confirms**: `confirm.select` puts a channel in confirm mode, and the broker answers each publish with `basic.ack` (or `basic.nack`) carrying a publish sequence number. Around that, choose a delivery guarantee — at-most-once, at-least-once, effectively-once — and only then decide whether transactions are worth it.

---

### 8.1 Publisher confirms

A RabbitMQ **protocol extension** (class 85), and the successor to transactions for publisher data safety.

```
client -> confirm.select{ nowaitFlag }      classId=85 methodId=10
server -> confirm.select-ok                  classId=85 methodId=11   (unless nowait)
```

- Once a channel is in **confirm mode**, both peers count publishes **starting at 1**. The broker then sends `basic.ack` (class 60, method 80) on the same channel whose `deliveryTag` is the **publish sequence number**, with `multipleFlag` allowed to cover a run of messages.
- In exceptional cases the broker sends `basic.nack` with the same meaning; in that context **`requeueFlag` must be ignored**. `basic.nack` is only emitted if an internal error happens in the queue process.
- **A channel in confirm mode cannot become transactional, and vice versa.** RabbitMQ: `tx.select` on a confirm channel → 406 `PRECONDITION_FAILED "cannot switch from confirm to tx mode"`; `confirm.select` on a transactional channel → 406 `"cannot switch from tx to confirm mode"`.
- **When is the confirm sent?**
  - Unroutable message: as soon as the exchange reports an empty routing list. If `mandatory` was set, `basic.return` arrives **before** the `basic.ack`.
  - Routable: when **all** target queues have accepted it. For a persistent message to a durable queue, that means **written to disk** (RabbitMQ batches fsyncs, so ack latency of a few hundred milliseconds is normal); for quorum queues, a quorum of replicas has accepted it.
  - **Confirm order is not guaranteed** to match publish order: different messages become ready at different times. Confirm asynchronously.
- Every message published on a confirm channel is confirmed or nack'd **exactly once**. "No message will be both confirmed and nack'd."
- Confirms are **independent of consumer acks**: they cover the publisher→node and node→queue-leader path only, not consumer processing.
- **`basic.return` ordering**: always received before the corresponding `basic.ack`/`basic.nack`.
- **Data safety nuance**: a broker can still lose a *transient* message or an *unconfirmed* persistent message on restart; the guarantee only exists when the publisher uses confirms and treats an unconfirmed message as "may have been lost".

---

### 8.2 Delivery guarantees

| Guarantee | How to get it | What you pay |
|---|---|---|
| **At most once** | `basic.consume{ no-ack = true }` (auto-ack), or manual ack without requeue | messages can be lost on consumer crash; no back-pressure via prefetch |
| **At least once** | `basic.consume{ no-ack = false }` + `basic.ack` after processing; use `basic.nack`/`basic.reject` with `requeue=true` for retry; make the **publisher** use `confirm.select` | duplicates are possible; consumer must be **idempotent** |
| **Effectively once** | at-least-once delivery + publisher confirms + **consumer-side deduplication** keyed on `message-id` or a business key | you implement dedupe; the protocol has no "exactly once" |
| **Transactions** | `tx.select` + `tx.commit` per batch | ~250× throughput cost compared with confirms (RabbitMQ docs) |

Protocol-level facts that bound what is achievable:

- Delivery is **per channel**, and a channel may carry interleaved deliveries with increasing delivery tags.
- `redeliveredFlag` is advisory; the broker may deliver the same message to a different consumer.
- Ordering: per queue, messages are FIFO in the general case; with multiple consumers RabbitMQ round-robins (or honours consumer priority). Priorities and requeues can reorder.
- Publisher confirms cover **publisher → broker**; consumer acks cover **broker → consumer**. They are "entirely orthogonal and unaware of each other".

---

### 8.3 tx vs confirms

| Method | ID | Fields |
|---|---|---|
| `tx.select` | 90 / 10 | none — `tx.select-ok` 90/11 |
| `tx.commit` | 90 / 20 | none — `tx.commit-ok` 90/21 |
| `tx.rollback` | 90 / 30 | none — `tx.rollback-ok` 90/31 |

Semantics, per RabbitMQ's own semantics page:

- AMQP transactions apply to **`basic.publish`** and **`basic.ack`**. RabbitMQ additionally made **`basic.reject`** transactional. **Exchange/queue/binding creation/deletion and consuming/getting are NOT transactional.**
- On the consuming side, the *acknowledgements* are transactional, not the consuming: **rollback does not requeue consumed messages**; the client can still ack/reject them later.
- Atomicity is guaranteed (per the spec) only when a transaction touches a single queue; RabbitMQ provides **no atomicity guarantee at all** — a fault during `tx.commit` can expose a subset of publishes.
- `tx.commit-ok` in RabbitMQ means "all transaction effects are visible and the broker has accepted responsibility". For acks, `commit-ok` means "the acknowledgements have been received", **not** that they were persisted.
- Errors in transactional `publish`/`ack` are detected immediately by RabbitMQ, but reported asynchronously (these methods have no reply).
- A channel is transactional *or* in confirm mode, never both (§8.1).
- RabbitMQ's summary: the `tx` class is "closer to providing a 'batching' feature than ACID capabilities".

**Where this leaves you.** Every sub-problem of "deliver one message through a broker" now has a solution. Next: assemble them into running code — see §9.

---

## 9. Putting it together — the implementation walkthrough (pseudocode)
