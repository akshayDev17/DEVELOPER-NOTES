# M7 · How Does the Publisher Actually Stream a Message onto the Wire?

> **Module question:** How is basic.publish structured into the 3-frame sequence with content headers and body chunks — and how does the broker push back when a message goes nowhere, or when the broker itself is overwhelmed?
> **Domain spine:** E-commerce checkout publisher (`OrderSvc`) $\rightarrow$ AMQP Broker $\rightarrow$ Subscriber worker pools (Email, Inventory, Fraud).

---
## Table of contents

- [1. The 3-frame sequence — method, content header, body](#1-the-3-frame-sequence--method-content-header-body)
- [2. The bounce-back — basic.return](#2-the-bounce-back--basicreturn)
- [3. When the broker itself is drowning — channel.flow and connection.blocked](#3-when-the-broker-itself-is-drowning--channelflow-and-connectionblocked)

---



The routing topology is fully built: exchanges exist, queues exist, bindings connect them, durability is locked down. \
A producer is finally holding an actual business message — a 400-byte payload, a content type, maybe a TTL — and must put it on the wire. \
The first question in actually sending it:

> *"`basic.publish` only carries an exchange name and a routing key (per [M4 §3](../m4-methods/README.md#3-synchronous-rpcs-vs-asynchronous-streaming-and-content-bearing-methods)'s content-bearing-method rule) — where do the message's metadata (content type, priority, TTL) and the actual body bytes go, and how does the publisher know if the message landed nowhere?"*

## 1. The 3-frame sequence — method, content header, body

We already derived in [M4 §3](../m4-methods/README.md#3-synchronous-rpcs-vs-asynchronous-streaming-and-content-bearing-methods) that `basic.publish` is one of the 4 methods that must be followed by a Content Header frame (Type 2) and one or more Body frames (Type 3). Now we assemble the full picture.

- **Frame 1 — the method frame (`basic.publish`, classId=60, methodId=40):**
  ```
  field 1  ticket        short     reserved, must be 0
  field 2  exchange      shortstr  exchange name; "" = default exchange
  field 3  routing-key   shortstr  routing key
  field 4  mandatory     bit       1 = return message if unroutable
  field 5  immediate     bit       1 = return message if it cannot be delivered to a consumer now
  ```
  - fields 4 and 5 are consecutive bits — per [M3 §2](../m3-encoding/README.md#2-packing-several-flags-into-one-octet)'s bit-packing rule, they pack LSB-first into one octet: `octet = mandatory<<0 | immediate<<1`
  - this frame carries **only routing instructions** — no body, no metadata. Why? Because routing instructions are fixed-schema ([M3](../m3-encoding/README.md) encoding), but the message body is arbitrary-length business data that doesn't belong in a schema-bound method frame
- **Frame 2 — the content header frame (Type 2):** carries two things the receiver needs *before* any body bytes arrive:
  1. **total body size** (8 bytes, u64) — so the receiver knows exactly how many body-frame bytes to accumulate (same "know the finish line in advance" principle from [M2 §2](../m2-framing/README.md#2-naming-the-kind-of-turn--add-a-type-field)'s content-body derivation)
  2. **message properties** — content type, delivery mode, priority, TTL, etc. — encoded using the exact same property-flags bit-packing mechanism as [M3 §2](../m3-encoding/README.md#2-packing-several-flags-into-one-octet), except property flags are packed **MSB-first** (bit 15 = first property), the mirror image of method-argument bit-packing
  3. **Example wire trace of a Content Header frame** (sending `content-type="application/json"`, `delivery-mode=2`, and an upcoming body of 15 bytes):
     ```
     Line 1 (Frame Header + Class + Weight + Body Size):
     02 | 00 01 | 00 00 00 20 | 00 3C | 00 00 | 00 00 00 00 00 00 00 0F
     └┘   └───┘   └─────────┘   └───┘   └───┘   └───────────────────────┘
     (1)   (2)        (3)        (4)     (5)               (6)
     type channel   payload     class  weight           bodySize
     (2)    (1)     len (32B)   (60)     (0)           (15 bytes)

     Line 2 (Property Flags + Values + Trailer):
     90 00 | 10 61 70 70 6C 69 63 61 74 69 6F 6E 2F 6A 73 6F 6E | 02 | CE
     └───┘   └───────────────────────────────────────────────────┘   └┘   └┘
      (7)                             (8)                            (9)  (10)
     flags               content-type: "application/json"          mode  frame
     (0x9000)                (shortstr: len 16 + chars)             (2)   -end
     ```
     - Notice that the metadata flags (`90 00`) AND their respective values (`"application/json"` and `02`) are packed right here inside Frame 2; the subsequent Body Frame (Frame 3) carries zero metadata and contains strictly the 15 raw payload bytes!
- **Frame 3+ — the body frame(s) (Type 3):** the raw business payload bytes, chunked per the `frame_max` negotiated in [M5 §3](../m5-handshake/README.md#3-negotiating-operational-limits--connectiontune-and-tune-ok) (RabbitMQ's default is 128 KB) — at most `frame_max − 8` payload bytes per body frame, since the 7-byte header and the frame-end byte count toward the limit

**The content header's property table** (14 properties, MSB-first flag bits 15 down to 2):

| Flag bit | Property | Type | Notes |
|---|---|---|---|
| 15 | `content-type` | shortstr | e.g. `application/json` |
| 14 | `content-encoding` | shortstr | e.g. `gzip` |
| 13 | `headers` | table | used by the headers exchange ([M6 §4](../m6-routing/README.md#4-the-mechanism-of-routing--how-a-message-moves-from-exchange-to-queue)) and `x-match` |
| 12 | `delivery-mode` | octet | **1** = transient, **2** = persistent ([M6 §5](../m6-routing/README.md#5-the-durability-matrix-and-on-disk-recovery-sequence)'s Layer 3!) |
| 11 | `priority` | octet | 0..255, honoured only if `x-max-priority` set; values above the queue's maximum are treated as the maximum ([M6 §7](../m6-routing/README.md#7-the-default-exchange-and-the-dead-letter-lifecycle)) |
| 10 | `correlation-id` | shortstr | application-level RPC correlation |
| 9 | `reply-to` | shortstr | usually a private reply queue name |
| 8 | `expiration` | shortstr | **a decimal-string** number of milliseconds (not an integer!) |
| 7 | `message-id` | shortstr | used for dedupe by convention |
| 6 | `timestamp` | u64 | seconds since epoch |
| 5 | `type` | shortstr | application-level message type name |
| 4 | `user-id` | shortstr | validated against the authenticated username |
| 3 | `app-id` | shortstr | application-level |
| 2 | `cluster-id` | shortstr | reserved, must be empty |

- bit 0 is the continuation bit (another 16-bit flags word follows if set); bit 1 is reserved
- only properties whose flag bit is set are present on the wire, encoded in strict flag order, skipping absent ones — exactly the same "sequential, schema-driven, no gaps" principle from [M3](../m3-encoding/README.md) and [M4 §3](../m4-methods/README.md#3-synchronous-rpcs-vs-asynchronous-streaming-and-content-bearing-methods)

Now the publisher has fully assembled and sent all 3 frame types. But `basic.publish` is asynchronous (no `-ok` reply, per [M4 §3](../m4-methods/README.md#3-synchronous-rpcs-vs-asynchronous-streaming-and-content-bearing-methods)'s streaming classification) — so what happens when the message matches zero queues?

> *"If `mandatory=true` and the routing key matches no bound queue, how does the broker tell the publisher the message went nowhere — since `basic.publish` itself has no reply frame?"*

## 2. The bounce-back — basic.return

- **the instinct:** the broker just silently drops unroutable messages
- **why that's dangerous:** an `OrderPlaced` event silently vanishing because of a typo'd routing key is a production incident waiting to happen
- **the solution — `mandatory=true` + `basic.return` (classId=60, methodId=50, message's processing is mandatory in some queue):**
  - if the publisher sets `mandatory=true` and the exchange's routing algorithm ([M6 §4](../m6-routing/README.md#4-the-mechanism-of-routing--how-a-message-moves-from-exchange-to-queue)) matches **zero** bound queues, the broker sends back a *new, independent* Method+Header+Body sequence on the same channel: `basic.return`
  - `basic.return` carries `replyCode` (RabbitMQ sends `312`), `replyText` (`"NO_ROUTE"`), the original `exchangeName`, and `routingKey` — followed by the exact content header + body the publisher sent, bounced back untouched
  - **if `mandatory=false`** (the default) and no queue matches: the message is silently dropped — exactly the fire-and-forget tradeoff the publisher opted into
- **the `immediate` flag — a cautionary tale:**
  - the spec also defines `immediate=true` (return the message if no consumer is *currently* ready, even if a queue exists)
  - **RabbitMQ dropped support for it in version 3.0** — since then it raises a hard `540 not_implemented` error and closes the whole connection if you set it
  - **the lesson:** always send `immediate=0` against RabbitMQ; a spec flag existing does not guarantee every broker implements it

`basic.return` tells the publisher about **one** message that went nowhere. But the publisher is still streaming blind — `basic.publish` has no reply, so nothing in the conversation ever tells it to slow down.

> *"`basic.return` covers a single unroutable message — but what tells a publisher that the broker as a whole can't keep up with it?"*

## 3. When the broker itself is drowning — channel.flow and connection.blocked

- **the instinct:** the broker just keeps reading publishes as fast as they arrive and buffers them
- **why that breaks:**
  - on Black Friday, `OrderSvc` publishes 20,000 `OrderPlaced` events per second while the Email workers drain 2,000 — `email_tasks` grows by 18,000 messages every second
  - [M6 §7](../m6-routing/README.md#7-the-default-exchange-and-the-dead-letter-lifecycle)'s `x-max-length` caps *one* queue, but the broker's RAM and disk are shared by **every** queue, vhost, and connection on it
  - once memory or disk runs out, the broker crashes — and takes every queue, every tenant, and every connection down with it: [M1 Doubt 1](../m1-origins/README.md#3-doubt-1--why-volatile-ram-and-background-threads-fail)'s RAM hazard, moved into the broker
  - and `basic.publish` is asynchronous ([M4 §3](../m4-methods/README.md#3-synchronous-rpcs-vs-asynchronous-streaming-and-content-bearing-methods)): there is no reply the broker could delay to slow the publisher down
- **the spec's answer — `channel.flow`:**
  - **`channel.flow` (`classId=20, methodId=20`):** `active` (bit); either peer may send it
    - `active=false`: *"stop sending me content on this channel"*; `active=true`: *"resume"*
  - **`channel.flow-ok` (20, 21):** `active` (bit) — the peer confirms it has paused or resumed
  - in principle the broker sends `channel.flow(active=false)` to a fast publisher, and the publisher stops issuing `basic.publish` until it sees `active=true`
- **RabbitMQ does not use it — the `immediate` lesson again:**
  - RabbitMQ supports `channel.flow` only partially: `active=false` is not supported, and the broker never uses `channel.flow` to slow a publisher
  - for pausing *deliveries to a consumer*, `basic.qos` ([M8 §4](../m8-consuming/README.md#4-flow-control--basicqos-prefetch)) is the better tool
- **what RabbitMQ does instead — two layers:**
  - **layer 1 — TCP backpressure:** when a memory or disk alarm fires, the broker **stops reading from the sockets of publishing connections**; the publisher's TCP send buffer fills, its socket writes block, and it is throttled whether it understands why or not
    - consumers are not blocked — they keep draining queues, which is the only way out of the alarm
  - **layer 2 — telling the publisher why:**
    - a blocked socket looks exactly like a dead network; a publisher that can't tell the difference may time out, reconnect, and retry — piling more load onto an already drowning broker
    - so RabbitMQ adds two methods on **Channel 0** (connection-scoped, because the alarm is broker-wide), a RabbitMQ extension:
      - **`connection.blocked` (`classId=10, methodId=60`):** `reason` (shortstr), e.g. `"low on memory"`
      - **`connection.unblocked` (`classId=10, methodId=61`):** no fields
    - the client must opt in: in `connection.start-ok` ([M5 §2](../m5-handshake/README.md#2-the-first-frame-and-authentication--connectionstart-and-start-ok)), its `client_properties` carry a `capabilities` table containing `connection.blocked = true`
    - `connection.blocked` is sent to publishing connections the **first time** the broker runs low on a resource; `connection.unblocked` follows once **all** resource alarms have cleared
    - with that signal, `OrderSvc` can stop publishing, buffer locally, or alert — instead of mistaking an overloaded broker for a network failure

A message now travels Publisher → Exchange → Queue reliably, with a bounce-back for routing failures and a brake for when the broker itself is overwhelmed. But the message is just sitting in the queue. Something has to pull it out and hand it to a worker.

> *"How does a Consumer actually register interest in a queue, and what shape does the broker's delivery take when it pushes a message down to that worker?"*

---

## Sources
- [AMQP 0-9-1 Specification (OASIS / AMQP Working Group 2008)](https://www.amqp.org/spec/0.9.1) — accessed: 2026-12-24 · owns wire specification, method definitions, and frame layouts.
- [John O'Hara (2007), 'Toward a Commodity Enterprise Middleware', ACM Queue](https://queue.acm.org/detail.cfm?id=1242750) — accessed: 2026-12-24 · owns original broker architectural intent and enterprise messaging deconstruction at JPMorgan Chase.
- AMQP Working Group (2008), AMQP 0-9-1 Specification, Section 1.9 (Basic Class - Publishing) & RabbitMQ Channel Engine.

**Verification note:** Spliced directly from verified source file `amqp.md` and grounded against John O'Hara's foundational middleware research and the official AMQP 0-9-1 / RabbitMQ specification standards.
