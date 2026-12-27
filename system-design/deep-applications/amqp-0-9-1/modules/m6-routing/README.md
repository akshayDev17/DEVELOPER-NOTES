# M6 · Where Does the Message Go — Exchanges, Bindings, and Routing Rules

> **Module question:** How do exchanges route messages to queues using direct, fanout, topic, and headers algorithms?
> **Domain spine:** E-commerce checkout publisher (`OrderSvc`) $\rightarrow$ AMQP Broker $\rightarrow$ Subscriber worker pools (Email, Inventory, Fraud).

---

## Table of contents

- [1. Declaring an Exchange — the entry point for publishers](#1-declaring-an-exchange--the-entry-point-for-publishers)
- [2. Declaring a Queue — the storage buffers](#2-declaring-a-queue--the-storage-buffers)
- [3. Wiring Exchange to Queue — queue.bind](#3-wiring-exchange-to-queue--queuebind)
- [4. The Mechanism of Routing — how a message moves from Exchange to Queue](#4-the-mechanism-of-routing--how-a-message-moves-from-exchange-to-queue)
- [5. The Durability Matrix and On-Disk Recovery Sequence](#5-the-durability-matrix-and-on-disk-recovery-sequence)
- [6. Surviving the loss of the whole node — quorum queues](#6-surviving-the-loss-of-the-whole-node--quorum-queues)
- [7. The Default Exchange and the Dead Letter Lifecycle](#7-the-default-exchange-and-the-dead-letter-lifecycle)

---


We now have an active, authenticated connection and Channel 1 is ready. In our first-principles derivation in [M1's Doubt 3](../m1-origins/README.md#6-doubt-3--what-happens-when-you-pair-an-l7-load-balancer-with-a-queue-engine), we proved that publishing directly to a physical queue URL breaks as soon as we need fan-out, content-based routing, or consumer migration. The publisher emits to an abstract **Exchange**, which routes messages into **Queues** through **Bindings**. The first question in building this topology:

> *"How do we create an Exchange, and if an exchange holds zero messages, where do messages actually wait for consumers?"*

## 1. Declaring an Exchange — the entry point for publishers

An exchange is an in-memory routing table; it does not store messages on disk. The client creates an exchange by calling `exchange.declare` on Channel 1 (`classId=40, methodId=10`).

- **the declaration wire arguments:**
  - `ticket` (short): reserved (`0`)
  - `exchange` (shortstr): name of the exchange (e.g. `"orders"`)
  - `type` (shortstr): assigns the routing algorithm (`"direct"`, `"fanout"`, `"topic"`, or `"headers"`)
  - `passive` (bit): if true, do not create; only verify whether it already exists (returns 404 if missing)
  - `durable` (bit): if true, the exchange definition survives broker restarts
  - `auto_delete` (bit): if true, deleted automatically when the last queue unbinds from it
  - `internal` (bit): if true, clients cannot publish to it directly (used strictly for chained exchange-to-exchange bindings)
  - `nowait` (bit): if true, don't wait for `exchange.declare-ok`
  - `arguments` (table): optional vendor extensions
- **the broker confirms creation (`exchange.declare-ok` — 40, 11):**
  - confirms the named exchange is registered and ready in memory
- **and the reverse — removing it on purpose:**
  - `auto_delete` covers *automatic* removal; but an operator retiring the `orders` exchange needs to remove it explicitly
  - the danger: deleting an exchange that queues are still bound to silently cuts every one of those routes — publishers keep publishing, and every message is dropped
  - **`exchange.delete` (40, 20):** `ticket` (short, reserved), `exchange` (shortstr), `if-unused` (bit), `nowait` (bit)
    - `if-unused=true`: delete only if **nothing is bound to it**; otherwise the broker refuses with `406 PRECONDITION_FAILED` (a channel error, [M5 §6](../m5-handshake/README.md#6-ending-a-lane-or-the-whole-pipe--channelclose-and-connectionclose)) and the exchange stays
  - **`exchange.delete-ok` (40, 21):** no fields

The exchange is registered, but it has zero storage capacity. If a message arrived right now, it would be instantly dropped.

> *"Where do messages actually sit waiting for consumers, what are their durability and lifecycle rules, and how do we create them?"*

## 2. Declaring a Queue — the storage buffers

While an exchange is stateless routing logic, a **Queue** is the stateful FIFO buffer that physically holds messages in memory and disk until consumers process them.

- **Creating a Queue (`queue.declare` — 50, 10):**
  - the client declares a queue on Channel 1:
    - `ticket` (short): reserved (`0`)
    - `queue` (shortstr): name of the queue (e.g. `"email_tasks"`). If sent empty `""`, the **server generates a unique name** (e.g. `amq.gen-JzTY...`), useful for private temporary reply queues
    - `passive` (bit): if true, do not create; fail with 404 if it does not already exist
    - `durable` (bit): does the queue survive broker restarts?
      - `true`: queue metadata and persistent messages survive broker reboot
      - `false`: transient in-memory queue; wiped cleanly on restart
    - `exclusive` (bit): is this queue private to this one TCP connection?
      - `true`: only the creating connection may consume from it; when the connection closes, the queue is automatically deleted
    - `auto_delete` (bit): is the queue temporary?
      - `true`: queue is automatically deleted the moment its **last consumer disconnects**
    - `nowait` (bit): if true, don't wait for reply
    - `arguments` (table): optional plugins (`x-max-priority`, `x-dead-letter-exchange`, `x-message-ttl`)
- **The Broker replies (`queue.declare-ok` — 50, 11):**
  - returns 3 fields:
    1. `queue` (shortstr): confirmed name (critical if server-generated)
    2. `message_count` (long / 4 bytes): count of ready messages currently backed up
    3. `consumer_count` (long / 4 bytes): count of active worker consumers listening
- **Cleaning up — and the two numbers `declare-ok` just handed us:**
  - `exclusive` and `auto_delete` cover *automatic* removal; operators also need to empty or remove a queue on purpose
  - but removing a queue blindly is dangerous in exactly two ways — and they are the two counts `declare-ok` returns:
    - **`message_count > 0`:** the queue still holds unprocessed work (unsent receipt emails) that would be destroyed
    - **`consumer_count > 0`:** workers are still attached and would be cut off mid-stream
  - **`queue.purge` (50, 30):** `ticket` (short, reserved), `queue` (shortstr), `nowait` (bit)
    - empties the ready messages, but leaves the queue, its bindings, and its consumers intact
    - **`queue.purge-ok` (50, 31):** `message_count` (long) — how many messages were thrown away
  - **`queue.delete` (50, 40):** `ticket` (short, reserved), `queue` (shortstr), `if-unused` (bit), `if-empty` (bit), `nowait` (bit)
    - erases the queue, severs its bindings, and detaches its consumers (who learn about it via a broker-sent `basic.cancel`, [M8 §6](../m8-consuming/README.md#6-detaching-cleanly--basiccancel))
    - `if-unused=true`: delete only if `consumer_count = 0`
    - `if-empty=true`: delete only if `message_count = 0`
    - if a condition fails, the broker refuses with `406 PRECONDITION_FAILED` (a channel error, [M5 §6](../m5-handshake/README.md#6-ending-a-lane-or-the-whole-pipe--channelclose-and-connectionclose)) and the queue survives
    - **`queue.delete-ok` (50, 41):** `message_count` (long) — how many messages were deleted along with the queue

We now have an Exchange (`orders`) and a Queue (`email_tasks`). But they sit inside the broker completely disconnected from each other.

> *"How do we physically attach a Queue to an Exchange so messages can flow between them?"*

## 3. Wiring Exchange to Queue — queue.bind

Having an exchange and a queue does nothing until a **binding** rule connects them together.

- **The Binding Call (`queue.bind` — 50, 20):**
  - the client calls `queue.bind` on Channel 1:
    - `queue` (shortstr): `"email_tasks"`
    - `exchange` (shortstr): `"orders"`
    - `routing_key` (shortstr): `"orders.critical"` (the pattern or filter to attach to this link)
    - `arguments` (table): metadata filter headers (if using a headers exchange), or empty
- **The Broker confirms (`queue.bind-ok` — 50, 21):**
  - the broker attaches the queue to the exchange's internal routing table
- **Exchange-to-Exchange Bindings (`exchange.bind` — 40, 30, a RabbitMQ extension, not in the 0-9-1 spec):**
  - an exchange can also bind to another exchange, allowing hierarchical routing pipelines
  - fields: `ticket` (short, reserved), `destination` (shortstr), `source` (shortstr), `routing-key` (shortstr), `nowait` (bit), `arguments` (table)
  - messages published to `source` that match the binding are routed onward into `destination`, which applies its own bindings
  - `exchange.bind(destination="logging_exchange", source="orders", routing_key="#")` — every order event also flows into the logging pipeline
  - the broker confirms with **`exchange.bind-ok` (40, 31)**, no fields
- **But wiring must also be reversible:**
  - [M1's Doubt 3 (Problem 3)](../m1-origins/README.md#problem-logical-destinations) demanded that on-call engineers can reroute traffic live — e.g. move order receipts from `email_tasks` to a backup `email_tasks_fallback` during an outage — without redeploying `OrderSvc`
  - adding the new binding is only half of that; the old route must be cut, or both queues get every receipt
  - **`queue.unbind` (50, 50):** `ticket` (short, reserved), `queue`, `exchange`, `routing-key` (shortstr), `arguments` (table) — must match the original binding exactly; there is **no `nowait` bit**, so the client always waits for the reply
    - **`queue.unbind-ok` (50, 51):** no fields
  - **`exchange.unbind` (40, 40):** `ticket`, `destination`, `source`, `routing-key`, `nowait`, `arguments` — the mirror of `exchange.bind`
    - **`exchange.unbind-ok` (40, 51):** no fields — note `51`, not `41`: the one reply that breaks [M4 §3](../m4-methods/README.md#3-synchronous-rpcs-vs-asynchronous-streaming-and-content-bearing-methods)'s `request + 1` convention
  - live reroute = `queue.bind(email_tasks_fallback, orders, …)` then `queue.unbind(email_tasks, orders, …)` — the publisher never knows
- **The pipeline is physically wired.** But how does the Exchange evaluate incoming messages against the bindings attached to it?

> *"Now that multiple queues are wired to an exchange with different binding keys, what are the exact mathematical algorithms the exchange uses to decide which bound queues receive a copy?"*

## 4. The Mechanism of Routing — how a message moves from Exchange to Queue

Before examining the 4 matching formulas, we must understand the physical mechanism: **what actually happens inside the broker's memory when a message hits an exchange?**

- **1. An Exchange holds zero storage:**
  - it has no disk log, no RAM buffer, and no queue of its own
  - what an exchange physically holds is simply an **in-memory table of Binding pointers**:
  ```
  [Exchange: "orders"]
      ├── Binding 1 ──► pointer to Queue A ("email_tasks")     [key = "orders.critical"]
      ├── Binding 2 ──► pointer to Queue B ("inventory_tasks") [key = "orders.*"]
      └── Binding 3 ──► pointer to Queue C ("fraud_tasks")     [key = "orders.#"]
  ```
- **2. The Arrival & Evaluation:**
  - the publisher emits `basic.publish` with `exchange="orders"` and a `routing_key`
  - the broker loops through all bindings registered on that exchange, passing `(msg.routing_key, binding.key)` into the exchange's routing algorithm
- **3. In-Memory Pointer Injection (Zero Network Copying):**
  - for every binding where the algorithm returns `true`:
    - the broker immediately appends a **reference/pointer to the message into that Queue's FIFO buffer**
    - if 3 queues match (fan-out), the broker does not re-encode or re-transmit the payload 3 times; it simply clones the in-memory pointer into all 3 queue structures
    - with exchange-to-exchange bindings ([§3](#3-wiring-exchange-to-queue--queuebind)), matching continues through every chained exchange; if the same queue is reached by two different paths, it still receives **one** copy — the broker collects the set of matching queues first, then delivers once per queue
  - if **zero** bindings match:
    - the exchange has nowhere to put the message; the message is **instantly dropped into the void** (or bounced back via `basic.return` if `mandatory=true`)

Now that we see the physical mechanism — evaluating a message against a list of binding pointers — what are the exact rules that decide whether a binding returns `true` or `false`?

- **Where `type` comes from:** it is the immutable routing algorithm assigned to the exchange when it was declared in [§1](#1-declaring-an-exchange--the-entry-point-for-publishers) (`exchange.declare(..., type=...)`), dictating which of the 4 matching rules below evaluates its bindings.

- **The 4 Fundamental Routing Algorithms:**

  1. **Direct Exchange (`type="direct"`): Exact Equality**
     - matches if and only if the message's `routing_key` is identical to the queue's `binding_key`
     - **mathematical rule:** `route(msg, binding) = (msg.routing_key == binding.binding_key)`
     - *Use case:* 1-to-1 targeted command dispatch (e.g. `routing_key="orders.critical"` lands only in queues bound with `"orders.critical"`).

  2. **Fanout Exchange (`type="fanout"`): Blind Broadcast**
     - completely **ignores** `routing_key`
     - duplicates the message into **every single queue bound to it** unconditionally
     - **mathematical rule:** `route(msg, binding) = true`
     - *Use case:* Pure pub/sub broadcast (e.g. an `OrderPlaced` event delivered simultaneously to Email, Inventory, and Fraud queues).

  3. **Topic Exchange (`type="topic"`): Dot-Delimited Wildcard Pattern Matching**
     - keys are words separated by dots (`.`), e.g. `orders.eu.electronics`
     - bindings use two special wildcards:
       - `*` (star) matches **exactly one word** between dots:
         - `orders.*.electronics` matches `orders.eu.electronics` and `orders.us.electronics`, but **fails** on `orders.eu.berlin.electronics`
       - `#` (hash) matches **zero, one, or multiple words**:
         - `orders.#` matches `orders`, `orders.eu`, and `orders.eu.berlin.electronics`
     - *Use case:* Multi-dimensional selective subscriptions (e.g. a worker subscribing to all European critical events with `*.eu.critical.#`).

  4. **Headers Exchange (`type="headers"`): Multiplexing on Metadata Attributes**
     - completely **ignores** `routing_key`
     - inspects the message's custom **headers table** against the binding's arguments table
     - uses special binding argument `x-match`:
       - `x-match="all"`: message must contain **every** key-value pair listed in the binding
       - `x-match="any"`: message matches if it contains **at least one** key-value pair
     - *Use case:* Content-based routing on payload attributes (e.g. routing by `{"format": "pdf", "encrypted": true}`).

The routing algorithms and queue bindings are fully wired. But before publishing a message, what happens if the broker crashes? How do we save state to disk, and how does the broker reconstruct that state when it boots back up?

> *"If a broker process crashes and restarts, which pieces of the routing topology and which messages survive — and what is the exact sequence the broker executes to recover state from disk?"*

## 5. The Durability Matrix and On-Disk Recovery Sequence

[M1's Doubt 1](../m1-origins/README.md#3-doubt-1--why-volatile-ram-and-background-threads-fail) proved that in-memory queues vanish on server restarts. In AMQP, survival is not a single global toggle — it requires **three distinct layers cooperating together**:

- **The 3-Layer Persistence Contract:**
  - **Layer 1: The Exchange must be durable** (`exchange.declare(durable=True)`)
    - if false $\rightarrow$ exchange metadata is wiped on reboot; publishers can no longer route new messages
  - **Layer 2: The Queue must be durable** (`queue.declare(durable=True)`)
    - if false $\rightarrow$ the queue itself disappears on reboot, discarding all buffered messages along with it
  - **Layer 3: The Message itself must request persistence** (`basic.publish(..., properties=BasicProperties(delivery_mode=2))`)
    - unlike Layer 1 and 2, this is not an exchange/queue flag — it is a metadata property attached to the message itself (carried in the Content Header frame right behind `basic.publish`):
      - `delivery_mode = 1` (transient): stored in RAM only; high throughput, but lost if broker reboots
      - `delivery_mode = 2` (persistent): broker writes the message to disk / replicated log
    - **the trap:** publishing with `delivery_mode=1` into a `durable=True` queue still loses the message on reboot! The queue survives, but its in-memory contents vanish

| Exchange `durable` | Queue `durable` | Message `delivery_mode` | Survives Broker Reboot? |
|---|---|---|---|
| `true` | `true` | `2` (persistent) | **YES — Queue, Exchange, and Message all survive** |
| `true` | `true` | `1` (transient) | Queue survives, but **message is lost** |
| `true` | `false` | `2` (persistent) | **Message is lost** (durable message in a transient queue makes no sense) |
| `false` | `true` | `2` (persistent) | Message safe in queue, but **exchange vanishes** (cannot publish new messages) |

- **The Golden Rule:**
  To survive a crash: **Durable Exchange + Durable Queue + Persistent Message (`delivery_mode=2`)**.

- **The Load-from-Disk Recovery Sequence (What happens when the broker boots back up):**
  Saving to disk is only half the contract. \
  When RabbitMQ boots up after a power outage or restart, it executes an orderly **3-phase recovery sequence**:
  1. **Phase 1: Reconstructing the Topology (Metadata Store):**
     - the broker reads its internal metadata database (Khepri / Mnesia)
     - every Exchange marked `durable=True` is recreated in RAM
     - every Queue marked `durable=True` is recreated in RAM, and all durable Bindings between them are restored
     - *(any exchange, queue, or binding created with `durable=False` is completely gone and ignored)*
  2. **Phase 2: Rebuilding the Queue Message Lines (Replaying On-Disk Segments):**
     - each durable queue initializes its storage engine and mounts its on-disk append-only segment files
     - it scans the committed message records: for every message stamped with `delivery_mode=2`, it loads the message index into RAM and restores its status to **Ready** at its original FIFO position
     - *(any message published with `delivery_mode=1` never touched disk; it vanished the instant power dropped)*
  3. **Phase 3: Restoring In-Flight Unacknowledged Deliveries:**
     - what if a message was out with a worker when the crash occurred?
     - because the broker died before receiving `basic.ack`, the acknowledgement was never committed
     - the recovery engine treats the delivery as never acknowledged: the message is restored to the queue, flagged with `redelivered=True`, ready to be dispatched to the next worker upon reconnection!

The recovery sequence brings durable state back after a reboot. But look at where it reads from: Phase 1 reads the node's own metadata store, Phase 2 replays the node's own segment files. Everything depends on that one machine coming back with its disk intact.

> *"What if the node never comes back — a dead disk, a terminated VM — how can a queue survive the loss of the very machine it lives on?"*

## 6. Surviving the loss of the whole node — quorum queues

- **the instinct:** just make the disk safer (RAID, backups)
- **why that's not enough:**
  - the queue is still *served* by one machine — while it is down, nobody can publish to `email_tasks` or consume from it, even if its disk is perfectly safe
  - and a backup taken an hour ago doesn't contain the receipts `OrderSvc` published in the last hour
- **the real fix — keep live copies of the queue on several machines:** this is exactly what [M1's Doubt 3](../m1-origins/README.md#6-doubt-3--what-happens-when-you-pair-an-l7-load-balancer-with-a-queue-engine) derived for its queue engine:
  - **one leader per queue:** a queue is a single FIFO line, so exactly one replica may own the tail (serialising every enqueue) and the head (serialising every claim) — if two replicas accepted writes independently, ordering would fracture and two workers could be handed the "same next" message
  - **followers that copy the leader's log:** every enqueue and every settlement is replicated to them
  - **a write counts once a majority has it (Raft):** with 3 replicas, 2 must have the message before it is considered safe
- **RabbitMQ's form of it — the quorum queue** (a RabbitMQ feature, not part of the 0-9-1 spec):
  - declared with the ordinary `queue.declare` ([§2](#2-declaring-a-queue--the-storage-buffers)), with one entry in its `arguments` table: `x-queue-type = "quorum"`
  - always durable, and never `exclusive` — a queue whose whole purpose is outliving machines can't be tied to one connection
  - RabbitMQ places it on 3 nodes by default: a 3-member queue keeps working if 1 node fails, a 5-member queue if 2 fail
  - **if the leader's node dies:** the remaining members elect a new leader from among themselves and carry on, with the same messages in the same order
  - **if a majority is unreachable** (e.g. a network split leaves 1 of 3 members alone): the isolated member cannot form a majority, so it cannot accept writes — this is what prevents two halves of a split cluster from each running their own diverging copy of `email_tasks`
- **what changes for publishers and consumers:**
  - a publisher's durability confirmation ([M9 §1](../m9-confirms/README.md#1-publisher-confirms--an-asynchronous-acknowledgement-channel)) is sent only once a majority of members has the message — "durable" now means "on several machines", not "on one disk"
  - quorum queues are also where RabbitMQ puts its newer safety features — counting failed deliveries ([M8 §3](../m8-consuming/README.md#3-counting-failures-and-spacing-out-retries)) and timing out stuck workers ([M8 §2](../m8-consuming/README.md#2-settling-the-delivery--basicack-basicnack-basicreject))
  - a few classic-queue features behave differently: `x-max-priority` is ignored (quorum queues always support priorities), and `x-overflow = "reject-publish-dlx"` ([§7](#7-the-default-exchange-and-the-dead-letter-lifecycle)) is not supported

Durable state now survives a reboot, and replicated state survives losing a node. But operational reality brings up two final questions before we stream messages:
1. Does every simple app really have to declare custom exchanges and bindings just to send a message?
2. What happens when a buggy message causes workers to crash repeatedly, or a queue fills beyond capacity?

> *"Does every single message require creating custom exchanges and bindings — and what built-in mechanisms protect queues from poison-message death spirals?"*

## 7. The Default Exchange and the Dead Letter Lifecycle

Before we leave topology to stream messages, two vital operational mechanisms must be in place:

- **1. The Default Exchange (Publishing without creating an exchange):**
  - the broker automatically provides a built-in pre-declared direct exchange named **`""` (the empty string)**
  - **the magic routing rule:** every time any queue is declared, the broker **implicitly binds that queue to `""` with a `routing_key` equal to the queue's name**!
  - publishing to `exchange=""` with `routing_key="email_tasks"` drops the message straight into queue `"email_tasks"` with zero custom routing boilerplate

- **2. The Queue Operational Controls (`x-arguments`):**
  - queues are not infinite RAM pits; they are configured using the 8th parameter (`arguments` table) from [M3 §5](../m3-encoding/README.md#5-key-value-dictionaries--field-tables-and-self-describing-tags):
    - **`x-message-ttl` (int ms):** per-queue expiration time; messages older than this are dropped or dead-lettered
    - **`x-max-length` / `x-max-length-bytes` (int):** capacity caps to protect broker RAM
    - **`x-overflow` (string):** what happens when the cap is hit:
      - `drop-head` (default): drop the oldest message to make room — or dead-letter it, if a dead-letter exchange is configured (below)
      - `reject-publish`: refuse the incoming message from the publisher
      - `reject-publish-dlx`: refuse the incoming message, and also dead-letter it
    - **`x-max-priority` (int 1–255; 2–4 levels recommended):** turns the queue into a priority queue

- **3. The Problem of Poison Messages (How the Dead Letter Exchange was born):**
  - suppose a bug causes a publisher to emit corrupted JSON into the `email_tasks` queue
  - Worker 1 receives it $\rightarrow$ crashes with a parsing exception $\rightarrow$ unacknowledged message returns to queue head
  - Worker 2 receives it $\rightarrow$ crashes $\rightarrow$ returns to queue head
  - **the death spiral:** the entire worker fleet burns 100% CPU crashing on this single bad message, while thousands of healthy emails back up behind it
  - **the naive instinct:** just discard/delete the message when a worker gives up
    - *why this fails:* silent data loss! Was it a customer's order? Engineers need to inspect the failure, fix the bug, and replay the message
  - **the architectural realization — reuse the Exchange:**
    - where do messages get routed in AMQP? **To an Exchange!**
    - we do not need to invent a brand new "error storage engine" or special quarantine file
    - the queue itself can simply act as an internal publisher: the moment a message fails permanently, **route it to a designated secondary exchange — a Dead Letter Exchange (DLX)**!
    - *Why this is brilliant:* because it lands in a regular exchange, all our routing tools from [§4](#4-the-mechanism-of-routing--how-a-message-moves-from-exchange-to-queue) apply to errors: you can bind an `alerts_queue` to notify on-call, an `audit_queue` to write to S3, or a `retry_queue` with a 10-minute TTL!

- **Configuring the DLX Lifecycle (`x-arguments`):**
  - configured via queue parameter `x-dead-letter-exchange = "my_dlx"` (and optional `x-dead-letter-routing-key`):
    - **when does a message get dead-lettered?**
      1. a worker negatively acknowledges it with `basic.nack(requeue=False)` or `basic.reject(requeue=False)`
      2. the message's TTL (`x-message-ttl`) expires while waiting in line
      3. the queue hits its max length limit (`x-max-length`): under the default `drop-head`, the oldest message is dead-lettered to make room; under `reject-publish-dlx`, the rejected new message is
      4. a quorum queue ([§6](#6-surviving-the-loss-of-the-whole-node--quorum-queues)) has redelivered it more times than its `delivery-limit` — the counter that ends a crash loop no worker ever ends ([M8 §3](../m8-consuming/README.md#3-counting-failures-and-spacing-out-retries))
    - **what happens:** the broker strips the message from the main queue and publishes it to the named DLX, preserving the error in an isolated quarantine queue without blocking the queue head

The entire storage and routing infrastructure is now bulletproof: exchanges are declared, queues are bounded and protected by DLX lifecycles, and durability is locked down.

Now, a publisher is finally ready to place an actual message onto the wire.

> *"How does the publisher actually stream a message — how is `basic.publish` combined with content headers and body chunks on the wire, and what happens if a message matches zero queues?"*

---

---

## Sources
- [AMQP 0-9-1 Specification (OASIS / AMQP Working Group 2008)](https://www.amqp.org/spec/0.9.1) — accessed: 2026-12-24 · owns wire specification, method definitions, and frame layouts.
- [John O'Hara (2007), 'Toward a Commodity Enterprise Middleware', ACM Queue](https://queue.acm.org/detail.cfm?id=1242750) — accessed: 2026-12-24 · owns original broker architectural intent and enterprise messaging deconstruction at JPMorgan Chase.

**Verification note:** Spliced directly from verified source file `amqp.md` and grounded against John O'Hara's foundational middleware research and the official AMQP 0-9-1 / RabbitMQ specification standards.
