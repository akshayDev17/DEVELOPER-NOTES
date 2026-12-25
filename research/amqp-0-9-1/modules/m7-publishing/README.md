# M7 · How Does the Publisher Actually Stream a Message onto the Wire?

> **Module question:** How is basic.publish structured into the 3-frame sequence with content headers and body chunks?
> **Cross-cutting threads:** Failure modes · Tradeoff ledger · AMQP 0-9-1 Spec at a glance
> **Domain spine:** E-commerce checkout publisher (`OrderSvc`) $
ightarrow$ AMQP Broker $
ightarrow$ Subscriber worker pools (Email, Inventory, Fraud).

---
## Table of contents

- [1. The 3-frame sequence — method, content header, body](#1-the-3-frame-sequence--method-content-header-body)
- [2. The bounce-back — basic.return](#2-the-bounce-back--basicreturn)

---



The routing topology is fully built: exchanges exist, queues exist, bindings connect them, durability is locked down. \
A producer is finally holding an actual business message — a 400-byte payload, a content type, maybe a TTL — and must put it on the wire. \
The first question in actually sending it:

> *"`basic.publish` only carries an exchange name and a routing key (per §3.3's content-bearing-method rule) — where do the message's metadata (content type, priority, TTL) and the actual body bytes go, and how does the publisher know if the message landed nowhere?"*

## 1. The 3-frame sequence — method, content header, body

We already derived in §3.3 that `basic.publish` is one of the 4 methods that must be followed by a Content Header frame (Type 2) and one or more Body frames (Type 3). Now we assemble the full picture.

- **Frame 1 — the method frame (`basic.publish`, classId=60, methodId=40):**
  ```
  field 1  ticket        short     reserved, must be 0
  field 2  exchange      shortstr  exchange name; "" = default exchange
  field 3  routing-key   shortstr  routing key
  field 4  mandatory     bit       1 = return message if unroutable
  field 5  immediate     bit       1 = return message if it cannot be delivered to a consumer now
  ```
  - fields 4 and 5 are consecutive bits — per §2.2's bit-packing rule, they pack LSB-first into one octet: `octet = mandatory<<0 | immediate<<1`
  - this frame carries **only routing instructions** — no body, no metadata. Why? Because routing instructions are fixed-schema (§2 encoding), but the message body is arbitrary-length business data that doesn't belong in a schema-bound method frame
- **Frame 2 — the content header frame (Type 2):** carries two things the receiver needs *before* any body bytes arrive:
  1. **total body size** (8 bytes, u64) — so the receiver knows exactly how many body-frame bytes to accumulate (same "know the finish line in advance" principle from §1.2's content-body derivation)
  2. **message properties** — content type, delivery mode, priority, TTL, etc. — encoded using the exact same property-flags bit-packing mechanism as §2.2, except property flags are packed **MSB-first** (bit 15 = first property), the mirror image of method-argument bit-packing
  3. **Example wire trace of a Content Header frame** (sending `content-type="application/json"`, `delivery-mode=2`, and an upcoming body of 15 bytes):
     ```
     Line 1 (Frame Header + Class + Weight + Body Size):
     02 | 00 01 | 00 00 00 23 | 00 3C | 00 00 | 00 00 00 00 00 00 00 0F
     └┘   └───┘   └─────────┘   └───┘   └───┘   └───────────────────────┘
     (1)   (2)        (3)        (4)     (5)               (6)
     type channel   payload     class  weight           bodySize
     (2)    (1)     len (35B)   (60)     (0)           (15 bytes)

     Line 2 (Property Flags + Values + Trailer):
     90 00 | 10 61 70 70 6C 69 63 61 74 69 6F 6E 2F 6A 73 6F 6E | 02 | CE
     └───┘   └───────────────────────────────────────────────────┘   └┘   └┘
      (7)                             (8)                            (9)  (10)
     flags               content-type: "application/json"          mode  frame
     (0x9000)                (shortstr: len 16 + chars)             (2)   -end
     ```
     - Notice that the metadata flags (`90 00`) AND their respective values (`"application/json"` and `02`) are packed right here inside Frame 2; the subsequent Body Frame (Frame 3) carries zero metadata and contains strictly the 15 raw payload bytes!
- **Frame 3+ — the body frame(s) (Type 3):** the raw business payload bytes, chunked per the `frame_max` negotiated in §4.3 (128 KB by default)

**The content header's property table** (14 properties, MSB-first flag bits 15 down to 2):

| Flag bit | Property | Type | Notes |
|---|---|---|---|
| 15 | `content-type` | shortstr | e.g. `application/json` |
| 14 | `content-encoding` | shortstr | e.g. `gzip` |
| 13 | `headers` | table | used by the headers exchange (§5.1) and `x-match` |
| 12 | `delivery-mode` | octet | **1** = transient, **2** = persistent (§5.3's Layer 3!) |
| 11 | `priority` | octet | 0..9, honoured only if `x-max-priority` set (§5.4) |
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
- only properties whose flag bit is set are present on the wire, encoded in strict flag order, skipping absent ones — exactly the same "sequential, schema-driven, no gaps" principle from §2 and §3.3

Now the publisher has fully assembled and sent all 3 frame types. But `basic.publish` is asynchronous (no `-ok` reply, per §3.3's streaming classification) — so what happens when the message matches zero queues?

> *"If `mandatory=true` and the routing key matches no bound queue, how does the broker tell the publisher the message went nowhere — since `basic.publish` itself has no reply frame?"*

## 2. The bounce-back — basic.return

- **the instinct:** the broker just silently drops unroutable messages
- **why that's dangerous:** a payment confirmation message silently vanishing because of a typo'd routing key is a production incident waiting to happen
- **the solution — `mandatory=true` + `basic.return` (classId=60, methodId=50, message's processing is mandatory in some queue):**
  - if the publisher sets `mandatory=true` and the exchange's routing algorithm (§5.1) matches **zero** bound queues, the broker sends back a *new, independent* Method+Header+Body sequence on the same channel: `basic.return`
  - `basic.return` carries `replyCode` (RabbitMQ sends `312`), `replyText` (`"NO_ROUTE"`), the original `exchangeName`, and `routingKey` — followed by the exact content header + body the publisher sent, bounced back untouched
  - **if `mandatory=false`** (the default) and no queue matches: the message is silently dropped — exactly the fire-and-forget tradeoff the publisher opted into
- **the `immediate` flag — a cautionary tale:**
  - the spec also defines `immediate=true` (return the message if no consumer is *currently* ready, even if a queue exists)
  - **RabbitMQ never implemented this** — it raises a hard `540 not_implemented` error and closes the whole connection if you set it
  - **the lesson:** always send `immediate=0` against RabbitMQ; a spec flag existing does not guarantee every broker implements it

A message now travels Publisher → Exchange → Queue reliably, with a bounce-back mechanism for routing failures. But the message is just sitting in the queue. Something has to pull it out and hand it to a worker.

> *"How does a Consumer actually register interest in a queue, and what shape does the broker's delivery take when it pushes a message down to that worker?"*

---

## Sources
- [AMQP 0-9-1 Specification (OASIS / AMQP Working Group 2008)](https://www.amqp.org/spec/0.9.1) — accessed: 2026-12-24 · owns wire specification, method definitions, and frame layouts.
- [John O'Hara (2007), 'Toward a Commodity Enterprise Middleware', ACM Queue](https://queue.acm.org/detail.cfm?id=1242750) — accessed: 2026-12-24 · owns original broker architectural intent and enterprise messaging deconstruction at JPMorgan Chase.
- AMQP Working Group (2008), AMQP 0-9-1 Specification, Section 1.9 (Basic Class - Publishing) & RabbitMQ Channel Engine.

**Verification note:** Spliced directly from verified source file `amqp.md` and grounded against John O'Hara's foundational middleware research and the official AMQP 0-9-1 / RabbitMQ specification standards.
