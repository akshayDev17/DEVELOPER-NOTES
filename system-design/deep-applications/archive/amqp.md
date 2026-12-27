# AMQP — A Low-Level Implementation Reference

You have a publisher, a consumer, and one message that has to travel from one to the other through a broker. That sentence is the whole problem, and the AMQP wire protocol is what it takes to make it true on real networks. This document solves it the way you would build it: it states the problem, breaks it into the sub-problems that solving it forces — one per chapter — and zooms into the bytes for each sub-problem before moving on to the next.

Every number, ID and byte in this document was taken from a primary source (the 0-9-1 XML/PDF specification, RabbitMQ's own source code and docs, or the OASIS AMQP 1.0 XML parts). Sources are linked at the end and, where a claim is subtle, inline. Where two primary sources **disagree**, both are shown and the de-facto behaviour is called out.

---

## Table of contents

- [Origins — why a broker exists at all](#origins--why-a-broker-exists-at-all)
- [1. How does one turn begin and end on a raw TCP socket?](#1-how-does-one-turn-begin-and-end-on-a-raw-tcp-socket)
  - [1.1 The immediate instinct — put a length at the front](#11-the-immediate-instinct--put-a-length-at-the-front)
  - [1.2 Naming the kind of turn — add a type field](#12-naming-the-kind-of-turn--add-a-type-field)
  - [1.3 Running turns in parallel — add a channel number](#13-running-turns-in-parallel--add-a-channel-number)
  - [1.4 Catching drift — add a frame-end marker](#14-catching-drift--add-a-frame-end-marker)
- [2. How do you write a value inside the payload, such that both sides read back the same thing?](#2-how-do-you-write-a-value-inside-the-payload-such-that-both-sides-read-back-the-same-thing)
  - [2.1 The simplest value — a whole number, and the byte-order problem](#21-the-simplest-value--a-whole-number-and-the-byte-order-problem)
  - [2.2 Packing several flags into one octet](#22-packing-several-flags-into-one-octet)
  - [2.3 Overflow and interruption — finishing the bit-packing rule](#23-overflow-and-interruption--finishing-the-bit-packing-rule)
  - [2.4 Variable-length text — shortstr and longstr](#24-variable-length-text--shortstr-and-longstr)
  - [2.5 Key-value dictionaries — field tables and self-describing tags](#25-key-value-dictionaries--field-tables-and-self-describing-tags)
- [3. How do you signal which specific operation you want to execute?](#3-how-do-you-signal-which-specific-operation-you-want-to-execute)
  - [3.1 The vocabulary is finite — discovering the command set](#31-the-vocabulary-is-finite--discovering-the-command-set)
  - [3.2 Two-level numeric addressing — classId and methodId](#32-two-level-numeric-addressing--classid-and-methodid)
  - [3.3 Synchronous RPCs vs. Asynchronous streaming, and content-bearing methods](#33-synchronous-rpcs-vs-asynchronous-streaming-and-content-bearing-methods)
- [4. How do two peers start a conversation from a dead start?](#4-how-do-two-peers-start-a-conversation-from-a-dead-start)
  - [4.1 The very first bytes — negotiating the protocol itself (The Protocol Header)](#41-the-very-first-bytes--negotiating-the-protocol-itself-the-protocol-header)
  - [4.2 The first frame and authentication — connection.start and start-ok](#42-the-first-frame-and-authentication--connectionstart-and-start-ok)
  - [4.3 Negotiating operational limits — connection.tune and tune-ok](#43-negotiating-operational-limits--connectiontune-and-tune-ok)
  - [4.4 Isolating environments and opening the connection — connection.open and open-ok](#44-isolating-environments-and-opening-the-connection--connectionopen-and-open-ok)
  - [4.5 Activating virtual lanes — channel.open and open-ok](#45-activating-virtual-lanes--channelopen-and-open-ok)
- [5. Where does the message go — exchanges, queues, bindings, and routing rules](#5-where-does-the-message-go--exchanges-queues-bindings-and-routing-rules)
  - [5.1 Declaring an Exchange — the entry point for publishers](#51-declaring-an-exchange--the-entry-point-for-publishers)
  - [5.2 Declaring a Queue — the storage buffers](#52-declaring-a-queue--the-storage-buffers)
  - [5.3 Wiring Exchange to Queue — queue.bind](#53-wiring-exchange-to-queue--queuebind)
  - [5.4 The Mechanism of Routing — how a message moves from Exchange to Queue](#54-the-mechanism-of-routing--how-a-message-moves-from-exchange-to-queue)
  - [5.5 The Durability Matrix and On-Disk Recovery Sequence](#55-the-durability-matrix-and-on-disk-recovery-sequence)
  - [5.6 The Default Exchange and the Dead Letter Lifecycle](#56-the-default-exchange-and-the-dead-letter-lifecycle)
- [6. How does the publisher actually stream a message onto the wire?](#6-how-does-the-publisher-actually-stream-a-message-onto-the-wire)
  - [6.1 The 3-frame sequence — method, content header, body](#61-the-3-frame-sequence--method-content-header-body)
  - [6.2 The bounce-back — basic.return](#62-the-bounce-back--basicreturn)
- [7. How does a consumer receive a message and tell the broker it's done?](#7-how-does-a-consumer-receive-a-message-and-tell-the-broker-its-done)
  - [7.1 Registering interest — basic.consume and basic.deliver](#71-registering-interest--basicconsume-and-basicdeliver)
  - [7.2 Settling the delivery — basic.ack, basic.nack, basic.reject](#72-settling-the-delivery--basicack-basicnack-basicreject)
  - [7.3 Flow control — basic.qos (prefetch)](#73-flow-control--basicqos-prefetch)
- [8. How does the publisher know it actually worked?](#8-how-does-the-publisher-know-it-actually-worked)
  - [8.1 Publisher confirms — an asynchronous acknowledgement channel](#81-publisher-confirms--an-asynchronous-acknowledgement-channel)
  - [8.2 Delivery guarantees — what the protocol gives you, and what you still owe](#82-delivery-guarantees--what-the-protocol-gives-you-and-what-you-still-owe)
  - [8.3 Transactions — the superseded alternative](#83-transactions--the-superseded-alternative)
- [9. Errata, RabbitMQ deviations, and gotchas](#9-errata-rabbitmq-deviations-and-gotchas)
  - [9.1 The RabbitMQ errata list, condensed](#91-the-rabbitmq-errata-list-condensed)
  - [9.2 RabbitMQ extensions on top of 0-9-1](#92-rabbitmq-extensions-on-top-of-0-9-1)
  - [9.3 RabbitMQ defaults worth knowing](#93-rabbitmq-defaults-worth-knowing)
  - [9.4 Implementation pitfalls, in the order you will hit them](#94-implementation-pitfalls-in-the-order-you-will-hit-them)
- [10. The other protocol — AMQP 1.0](#10-the-other-protocol--amqp-10)
  - [What is fundamentally new in AMQP 1.0 (vs. what we built in §1–§8)](#what-is-fundamentally-new-in-amqp-10-vs-what-we-built-in-18)
  - [10.1 Model: connection, session, link](#101-model-connection-session-link)
  - [10.2 Headers and frames](#102-headers-and-frames)
  - [10.3 Performatives](#103-performatives)
  - [10.4 Message format and sections](#104-message-format-and-sections)
  - [10.5 Credit-based flow control](#105-credit-based-flow-control)
  - [10.6 Settlement and outcomes](#106-settlement-and-outcomes)
  - [10.7 The AMQP 1.0 type system](#107-the-amqp-10-type-system)
  - [10.8 How AMQP 1.0 maps onto real brokers](#108-how-amqp-10-maps-onto-real-brokers)
- [11. Putting it together — the implementation walkthrough (pseudocode)](#11-putting-it-together--the-implementation-walkthrough-pseudocode)
  - [11.1 Primitives to write first](#111-primitives-to-write-first)
  - [11.2 Frame encoder / decoder](#112-frame-encoder--decoder)
  - [11.3 Client handshake trace (with a real frame decode)](#113-client-handshake-trace-with-a-real-frame-decode)
  - [11.4 Publish trace and byte layout](#114-publish-trace-and-byte-layout)
  - [11.5 Consume trace and byte layout](#115-consume-trace-and-byte-layout)
  - [11.6 Connection state machine](#116-connection-state-machine)
  - [11.7 Channel state machine](#117-channel-state-machine)
  - [11.8 Tracking unacknowledged deliveries](#118-tracking-unacknowledged-deliveries)
  - [11.9 Minimal broker loop](#119-minimal-broker-loop)
  - [11.10 Annotated byte samples](#1110-annotated-byte-samples)
  - [11.11 Ordered implementation checklist](#1111-ordered-implementation-checklist)
  - [11.12 How to use this doc to build the sample implementation](#1112-how-to-use-this-doc-to-build-the-sample-implementation)
- [12. RabbitMQ in its distributed form — clustering, consensus, and surviving machine death](#12-rabbitmq-in-its-distributed-form--clustering-consensus-and-surviving-machine-death)
  - [12.1 The Cluster Illusion — logical single broker across physical Erlang nodes](#121-the-cluster-illusion--logical-single-broker-across-physical-erlang-nodes)
  - [12.2 The Evolution of Replication — from Classic Mirrored Queues to Quorum Queues](#122-the-evolution-of-replication--from-classic-mirrored-queues-to-quorum-queues)
  - [12.3 Leader Failover and Client Reconnection](#123-leader-failover-and-client-reconnection)
  - [12.4 Network Partitions and CAP Theorem — pause_minority vs autoheal](#124-network-partitions-and-cap-theorem--pause_minority-vs-autoheal)
  - [12.5 Cross-Datacenter Distribution — Federation and Shovel](#125-cross-datacenter-distribution--federation-and-shovel)
- [13. Practical applications & patterns](#13-practical-applications--patterns)
  - [13.1 Work queue — many workers sharing one queue](#131-work-queue--many-workers-sharing-one-queue)
  - [13.2 Publish/subscribe — one event, every interested system](#132-publishsubscribe--one-event-every-interested-system)
  - [13.3 Routing by key — only the events a service cares about](#133-routing-by-key--only-the-events-a-service-cares-about)
  - [13.4 Topic — wildcard subscriptions](#134-topic--wildcard-subscriptions)
  - [13.5 RPC — a request and its reply](#135-rpc--a-request-and-its-reply)
  - [13.6 Delayed / scheduled messages](#136-delayed--scheduled-messages)
  - [13.7 Retry, dead-lettering and poison messages](#137-retry-dead-lettering-and-poison-messages)
  - [13.8 Priority, ordering and single-active-consumer](#138-priority-ordering-and-single-active-consumer)
  - [13.9 Event-driven microservices — emit facts, let each service react](#139-event-driven-microservices--emit-facts-let-each-service-react)
  - [13.10 Work queue or event stream? Choosing a broker model](#1310-work-queue-or-event-stream-choosing-a-broker-model)
  - [13.11 Anti-patterns worth avoiding](#1311-anti-patterns-worth-avoiding)
- [14. Background: versions, standards, who speaks what](#14-background-versions-standards-who-speaks-what)
  - [14.1 The version family](#141-the-version-family)
  - [14.2 AMQP 0-9-1: the "RabbitMQ dialect"](#142-amqp-0-9-1-the-rabbitmq-dialect)
  - [14.3 AMQP 1.0: a different protocol, not a newer version](#143-amqp-10-a-different-protocol-not-a-newer-version)
  - [14.4 Who speaks what](#144-who-speaks-what)
- [15. References](#15-references)
- [Notes on certainty](#notes-on-certainty)

---

## Origins — why a broker exists at all

- **The baseline: client-server**
  - one program wants another to do something and get an answer **now** → it calls it directly
  - the client knows the address, connects to it, expects a synchronous reply
  - server down → the client gets an error; acceptable, because it is right there to retry or show the failure
  - no middleman — and none needed
- **Where synchronous client-server breaks: the nature of async side-jobs**
  - in a pure sync call, the client waits until *everything* is done before getting an answer
  - but almost every real workflow has non-essential side-jobs:
    - coffee order placed → email receipt, update loyalty points, notify barista tablet
      - even the actual order being cooked/made is a side process.
      - basically these side jobs shouldn't stop others in line from placing their orders, think of it in this manner
    - user signs up → send welcome email across the internet
  - if you do side-jobs synchronously, a slow downstream (e.g. an email service taking 30s or going down completely) **breaks the front door**: the user cannot even place an order or sign up
  - the core insight (the deli counter ticket): **separate the moment you ask for something from the moment someone actually does it**
  - the front door does the minimum essential work (validates, stores, answers with success in 20ms), and drops a ticket in the back for workers to chew through at their own pace
- **Doubt 1: "Why can't the client/server just fire an async request and move on?"**
  - spawn a background thread, fire a non-blocking HTTP call, or fire-and-forget: why isn't that enough?
  - **where does the ticket live?** in the web server process's volatile RAM
  - **the RAM hazard (restarts wipe work, outages crash the server):**
    - if the web server restarts or deploys a new build, memory wipes — the customer got the green tick, but the receipt and loyalty points vanish forever
    - if the downstream email service goes down for an hour, pending tasks accumulate in memory until Out-Of-Memory (OOM) crashes the *entire* checkout server
  - **in short:** an async call doesn't create durability or backpressure; it just sweeps pending work into volatile RAM and prays nothing restarts or stalls
- **Doubt 2: "If volatile RAM is the issue, just write the task to a persistent database table (`status = 'PENDING'`) and have workers poll it"**
  - the engineer's immediate retort: write the order and its side-jobs into disk-backed SQL, answer with the green tick, and let background worker threads drain the table — why isn't a DB table enough?
  - **but first: which shape of durable storage can even do this?** before judging the engineer's reach for SQL, let's check what else exists and whether any of it fits better
    - **key-value store** — no notion of "oldest" or any order at all
      - to get FIFO out of it you'd hand-build a sorted index on top; at that point you've invented your own ordering structure on a store that wasn't meant for it
    - **LSM-tree store** — write-optimised: new writes go into an in-memory buffer, then get flushed to disk in sorted batches, merged later in the background
      - a queue has **two kinds of writes**, not one:
        - **enqueue (producer-side write)** — append a new ticket at the tail; sequential, high-rate, no cross-worker coordination needed; LSM is perfect for this
        - **claim (consumer-side write)** — a read-then-exclusive-write: "I will be the one worker who gets this row" — needs atomic, cross-worker visibility on each claim
          <details>
          <summary>Why does a claim strictly require atomicity and cross-worker visibility?</summary>

          - since tickets must be processed in strict FIFO order, workers can't just pick random tickets to dodge collisions
          - hence, the ticket at the queue's front needs to leave first — one target, every worker
          - *atomic*: when worker A starts claiming this ticket, worker B can't interleave its own claim-steps between A's steps (shared resource, critical section, avoid racing)
          - *cross-worker visibility*: the instant worker A has written its claim, every other worker sees it — worker B reading row #42 even a microsecond later must already see "owner=A", never a stale "still available" view
          - LSM's speed comes from deliberately skipping exactly that coordination (buffered, batched writes)

          </details>
      - net: LSM solves the enqueue; it does nothing for the claim, which is where the contention actually lives
    - **relational table** — the one the engineer reached for, the one already running under half the company's services; so let's see what it actually does under this load:
      - **the polling dilemma (latency vs. wasted CPU):** workers must poll `SELECT * FROM tasks WHERE status = 'PENDING' LIMIT 10`; poll every 10ms and you hammer DB CPU/IO on empty tables all night; poll every 5s and every task suffers up to 5s of artificial lag
      - **lock contention & table bloat — twenty workers racing for the same oldest rows:**
        - **20 workers competing for tickets do `SELECT ... FOR UPDATE SKIP LOCKED`:**
          - `FOR UPDATE` still guarantees no two workers ever claim the same row — that part never breaks
          - `SKIP LOCKED` fixes the waiting a worker did naively: skip the locked row, go claim the next one instead
        - **persistence table bloat — a relational table isn't built for a FIFO line:**
          <details>
          <summary>How index thrashing, MVCC dead tuples, and vacuum overhead choke relational queue tables</summary>

          - every worker's query enters the `status = 'PENDING'` index at the same point — the oldest rows, sorted together
          - nothing shards that read path by default — sharding is a feature you'd have to build yourself
          - so every worker ends up hammering the same physical index pages at once — **index thrashing**
          - **MVCC (Multi-Version Concurrency Control) never overwrites a row in place:**
            - every `UPDATE` writes a whole new version of the row, and leaves the old version behind, untouched, as a **dead tuple**
            - claiming a ticket is one `UPDATE` (`PENDING → PROCESSING`), finishing it is a second `UPDATE` (`→ DONE`) — two dead tuples per ticket
            - those dead tuples pile up at the queue's full throughput, and reclaiming them is a background job — **vacuum overhead**
          - everyone is still converging on that same hot, sorted region of the index at once — **lock contention at scale**

          </details>
      - **the table keeps growing a list of problems, not answers — none of this comes free on a database never designed for it:**
        <details>
        <summary>The list of broker features you are forced to hand-code inside SQL</summary>

        - who resets a row if the worker that claimed it dies mid-task — a **visibility timeout**, hand-built
        - how many times a failed row gets retried, and with what growing delay — **exponential backoff**, hand-built
        - where a row goes once it has failed too many times to make sense — a second table, hand-built
        - which workers should even see which rows, if more than one kind of job shares the table — **routing**, hand-built

        </details>
      - **in short:** every one of those is a feature you now have to invent by hand, on a table that was built for `WHERE customer_id = 42`, not for millions of rows appearing and disappearing at the front and back of a line
- <a id="conclusion-doubt-2"></a>**Conclusion from Doubt 2 — the workload demands a purpose-built queue engine, and every primitive it needs traces back to a failure above:**
  - **FIFO ordering is structural, not indexed** — the queue IS a line, not a sorted table; solves KV's missing order + the B-tree thrashing
  - **a *ticket-claim* is a first-class atomic operation (not read+UPDATE)** — the engine exposes a single `receive()` primitive that picks the next unclaimed ticket and marks it claimed in one indivisible step; no composed SQL, no MVCC, no dead tuples — solves LSM's unaffordable coordination + relational's MVCC dead tuples
  - **push-based delivery** — solves the polling dilemma: the engine notifies workers, nobody hammers an empty table
  - **claim leases, automatically reclaimed** — solves "who resets the row if the claiming worker dies?" — the engine tracks claim ownership and reclaims abandoned claims after a configured lease duration
  - **failure lifecycle baked in — retry count → backoff → dead-letter** — on failure: increment retry count, wait an (exponentially growing) delay before redelivery, after N failures route to a separate dead-letter queue for humans; solves the hand-built list
  - **multiple named queues, each with its own workers and policies** — different kinds of work (email, analytics, inventory) need their own lines, their own worker pools, their own retry/backoff rules, and the ability to scale independently
  - **operational concerns — handled by the engine; exact design choices are implementation-level, not protocol-level:**
    - queue capacity limits with overflow policies (drop oldest, reject new, dead-letter)
    - persistence modes (in-memory, disk-spill, fully durable on write)
    - vertical scaling (more RAM/CPU/disk) and horizontal scaling (clustering, replicated queues)
    - operational metrics (queue depth, throughput, unacked count) exposed for external auto-scaling
  - **This is the queue engine.**
- **Doubt 3: "ok then — can I pair my L7 LB with the queue engine from Doubt 2's conclusion?"**
  - the engineer's next reach: use what's already understood — an L7 LB for Query Engine (QELB) for HTTP routing and distribution, the queue engine servers (QES) for durable async storage; wire them together
  - **Ingest (publishing side):**
    - client sends HTTP request (for svc1) to QELB
    - QELB **consistent-hashes on service name** → svc1 always routes to the QES node that leads svc1's queue (fixes fragmentation — all svc1 traffic ends up in one line, not split across QES nodes)
    - QES_leader (analogous to a Redis master) auto-creates `queue_svc1` on first write
      - a queue is a single FIFO line; even in a distributed cluster with replicas (imagine a setup like Redis: 1 master / `QES_leader` taking writes, and read-only follower replicas waiting to step up on failure), only the master can accept writes for that queue
      - if multiple nodes accept writes for the same queue independently:
        - global ordering fractures — nobody knows which node's append came first
        - ticket-claims race across split brains — two nodes each hand out what they believe is the "next" ticket
      - therefore, exactly one authoritative master must own both ends:
        - the **tail** — single writer serializing all enqueues
        - the **head** — single arbiter serializing all claims
    - QES_leader **synchronously replicates the write to a quorum of peer QES nodes via Raft** (fixes Single Point Of Failure — the queue survives QES_leader's death; another node takes leadership)
    - only once quorum confirms, QELB returns `HTTP 2xx` to the client
    - each queue has configurable **capacity + overflow policy** (drop oldest, reject new, or dead-letter) — bounds unbounded growth
    - **but natural follow-up thoughts here have no answer inside this model:**
      - <a id="problem-durability-levels"></a>*"what does 2xx actually mean — received in memory, written to disk, replicated to quorum, or already dequeued by a forwarder?"* → HTTP response codes can't express durability levels; no publisher-confirm primitive exists
        <details>
        <summary>Why can't the client and server just use their existing TCP connection to communicate this?</summary>

        - **Hack 1: Put the contract in custom HTTP response JSON** (`{"status": "ACCEPTED", "durability": "QUORUM_DISK"}`)
          - application convention, not a protocol guarantee — every client and service must hand-write custom parsers
          - head-of-line blocking — HTTP request-response forces the client to block waiting on disk/quorum roundtrips per message, choking publishing throughput
        - **Hack 2: Keep the raw TCP socket open for async pushbacks** (client pipelines writes, server pushes back "msg #101 is on disk")
          - the moment you do this, you abandoned standard HTTP and reinvented an asynchronous, pipelined messaging protocol over TCP with sequence numbers and acknowledgements
          - this is literally the invention of AMQP's **Publisher Confirms** (`confirm.select` + `basic.ack`)

        </details>
      - <a id="problem-fanout"></a>*"what if one event (e.g. 'order placed') needs to land in svc1's queue AND svc2's queue AND svc3's queue?"* → the client has to know all three and POST three times; adding svc4 means changing every client — no fanout primitive
        - **What is an event and why we are suddenly interested in it:**
          - up to now, every request was a targeted **command**: `POST /svc1` means *"Email Service, go send an email!"*
          - but when a user taps "Pay", what actually occurred is a business fact: **an order was placed**
          - notice how completely different systems consume that exact same fact:
            - **Email Service:** consumes the fact to email the customer a receipt
            - **Inventory Service:** consumes the same fact to decrement warehouse stock
            - **Analytics / Fraud Service:** consumes the same fact to update fraud risk models and dashboards
          - the publisher shouldn't command these services; it simply announces a fact of reality: **an event**
        - **How the current setup (Client + L7 QELB + QE with HTTP) fails to handle an event:**
          <details>
          <summary>Why L7 1-to-1 routing breaks on broadcast facts</summary>

          - the L7 QELB model is fundamentally 1-to-1 (one HTTP request targets one URL, landing in one queue)
          - to share an event, the client is forced to loop and make multiple calls: `POST /email`, `POST /inventory`, `POST /analytics`
          - **brittle coupling:** Checkout must maintain a hardcoded registry of every service that cares about an order; when Marketing launches Loyalty Points tomorrow ($X \rightarrow X+1$), engineers must edit and redeploy Checkout code
          - **partial failure risk:** if the client succeeds on Email and Inventory but crashes or times out before Analytics, the system is left in an inconsistent split state

          </details>
        - **What is truly needed to handle an event (germinating AMQP concepts):**
          <details>
          <summary>The architectural requirements that force Exchanges, Queues, and Bindings</summary>

          - **publish once:** the producer should emit the event a single time to a logical distribution point, without knowing or caring who is listening
          - **independent subscriber queues:** each interested service should have its own dedicated queue, completely decoupled from the producer
          - **broker-controlled fan-out:** the messaging infrastructure itself must take that single published event and duplicate it into every matching subscriber queue simultaneously
          - **dynamic subscription:** adding a new consumer (or retiring an old one) should just mean attaching or removing a queue at the broker — with zero code changes or redeployments to the publisher

          </details>
      - <a id="problem-content-routing"></a>*"what if the routing decision depends on the message body (premium customers → premium queue), not the URL?"* → QELB only sees URL/headers; the QES sees opaque bytes — no content-based routing
      - <a id="problem-cross-queue-atomicity"></a>*"what if one event needs to land in svc1's AND svc2's queue atomically — all-or-nothing?"* → two independent writes, two independent confirmations — no cross-queue transaction
      - <a id="problem-logical-destinations"></a>*"what if I want to publish to a logical name ('order-events') and let the broker decide which queue(s) it maps to today?"*
        - **the URL IS the destination:** in this HTTP model, hitting `POST /email-service` physically dictates the queue created on disk (`queue_email-service`); the publisher is directly married to the physical layout of the consumer
        <details>
        <summary>Three real-world scenarios where physical URLs break (Problems 1, 2, and 3)</summary>

        - **Problem 1: Consumer internal upgrades ripple into the producer**
          - if the email team rewrites their engine or migrates to a new format (`email-service-v2`), traffic cannot be switched on the server side
          - the Checkout service's codebase must be edited, re-tested, and redeployed just to change the URL from `/email-service` to `/email-service-v2`
          - a consumer's internal plumbing change leaks out and forces production deployments across all its publishers
        - **Problem 2: Consumer routing logic gets forced into the producer's brain**
          - if Email wants separate queues for urgent order receipts vs. bulk marketing newsletters, the Checkout service must now write `if/else` logic to choose between `/email-urgent` and `/email-bulk`
          - the producer now owns operational policies that don't belong to it
        - **Problem 3: Urgent live rerouting is impossible without code deployments**
          - during peak traffic or downstream outages, on-call engineers cannot dynamically reroute traffic to a backup or fast-lane queue on the fly
          - every routing tweak requires an engineer modifying publisher source code, running CI/CD, and risking a core checkout deployment

        </details>
        - **what is truly needed:** **logical-to-physical decoupling** — the publisher emits to an abstract concept (an AMQP **Exchange**), and the broker maps that name to physical queues via dynamic routing rules (AMQP **Bindings**) without the publisher ever knowing or caring
  - **Dispatch (consumption side):**
    - each QES runs internal **forwarder workers** for the queues it currently leads
    - a forwarder picks the next message from a queue — the engine marks it **claimed with a lease** (our claim-lease primitive, reused one layer down)
    - forwarder looks up svc1's LB address from a local **service registry** (synced from Consul / K8s DNS) — fixes service discovery
    - forwarder HTTP-POSTs the message body to svc1's LB
    - svc1's LB dispatches to one of svc1's worker instances; the worker processes and responds
    - **2xx within the lease window** → forwarder deletes the message from the queue
    - **5xx, timeout, or lease expiry** → message returns to the queue; retry count increments; our failure lifecycle (retry → backoff → dead-letter) takes over
    - forwarder throttles on **503 from svc1's LB** — backpressure propagates naturally
    - **but natural follow-up thoughts here also have no answer inside this model:**
      - <a id="problem-consumer-prefetch"></a>*"can svc1's workers tell the QES 'I can handle at most 5 at a time, don't send more until I ack some'?"* → services are HTTP endpoints; they have no channel to the QES to express concurrency limits — the forwarder dictates it unilaterally; no consumer-side prefetch
      - <a id="problem-explicit-ack"></a>*"can svc1 ack ONLY after actually finishing the work, rather than at HTTP-response time?"*
        <details>
        <summary>Why HTTP Double-ACK hits the Two Generals' Problem and how AMQP solves it</summary>

        - **Attempting a "Double ACK" over HTTP (and why it breaks):**
          - Ack 1: Worker sends `200 OK {"status": "RECEIVED"}`; forwarder starts a lease timer
          - Ack 2: When finished, Worker makes a reverse HTTP call: `POST /queue/jobs/42/completed`
          - **What happens if the Completion ACK call fails? (The Two Generals' Problem):**
            - the worker successfully finished the work, but its reverse HTTP call to QES times out or fails
            - QES never gets Ack 2 → lease expires → QES assumes worker died and hands Task #42 to Worker B
            - Worker B runs the job a second time (duplicate charge, double email)
            - to fix this you would need an Ack for the Ack, creating an infinite regression of HTTP calls over ephemeral, independent connections
        - **The clean AMQP solution:**
          - the worker keeps **one persistent TCP connection** to the broker
          - the broker pushes the message down the pipe
          - when the worker finishes 10 seconds later, it sends a single 8-byte frame back up the same pipe: `basic.ack(delivery_tag=42)`
          - clean, stateful, and bidirectional on a single socket — zero ambiguous reverse HTTP calls

        </details>
      - <a id="problem-consumer-lifecycle"></a>*"can svc1's worker say 'I'm shutting down gracefully, stop assigning me more'?"*
        <details>
        <summary>Why L7 health check lag ruins graceful shutdowns vs basic.cancel</summary>

        - **attempting a "graceful shutdown" workaround using the L7 LB (and why it breaks):**
          - Worker 3 receives a `SIGTERM` (e.g. during a routine rolling deploy or auto-scale down)
          - it has 2 long-running jobs in progress that will take 20 seconds to finish
          - to stop getting new jobs, Worker 3 fails its LB health check (returns `503 Service Unavailable`)
          - **the health check polling lag:** it takes 5 to 15 seconds for an L7 LB to poll health checks and mark an instance as "unhealthy"; during those 10 seconds, the QES forwarder is still blasting HTTP POSTs at the LB, and the LB is still routing new jobs to Worker 3!
          - Worker 3 is forced to reject them (`503`), forcing the QES forwarder to catch 503s, back off, and retry
          - **rolling deploy catastrophe:** if all workers cycle during a deploy, the service LB returns `502 / 503` across the board; the QES forwarder spams dead-letter queues assuming the service is dead, when it was simply restarting
        - **The clean AMQP solution:**
          - the worker simply sends one clean command up its existing TCP pipe: `basic.cancel(consumer_tag)`
          - the broker instantly stops sending new messages to that worker
          - the worker finishes its 2 active jobs, sends `basic.ack`, closes its socket, and exits cleanly
          - zero health check lag, zero dropped requests, zero 503 retries, and zero false dead-lettering

        </details>
      - <a id="problem-subscription-selectors"></a>*"can svc1 subscribe to a FILTERED view of the queue (only messages with priority = high)?"*
        <details>
        <summary>Why filtered subscription over a single physical FIFO line is impossible</summary>

        - **FIFO head-of-line blocking:** the queue was created per service (`queue_svc1`) and strictly pops from the front; a low-priority job at the head blocks all high-priority jobs behind it
        - **skipping breaks the storage engine:** to fetch a high-priority job from deeper in the queue, the engine would have to scan past the head, juggle multiple read-pointers over the same file, and shatter its simple FIFO storage guarantees
        - **the LB reject dance is disastrous:** the forwarder would have to POST the low-priority job to the LB, have the LB reject it because only high-priority workers are idle, and shove it back into the queue in an endless, CPU-burning retry loop

        </details>
  - **Horizontal scaling of a hot service:**
    - svc1's queue too hot for one QES's capacity → **shard by request-key hash**: `queue_svc1_shard0` on QES1, `queue_svc1_shard1` on QES2, etc.
    - QELB extends its consistent hash to include shard-selection (hash of request body or a header)
    - each shard behaves as an independent queue with its own forwarder pool
    - combined throughput scales linearly with shard count
    - known trade-off (not a hole — a cost you accept): FIFO ordering is preserved **per shard**, not globally across svc1 — acceptable for most workloads, unacceptable for ones that need strict total order across all svc1 traffic
- **Conclusion from Doubt 3 — the LB + queue-engine combination works for 1:1 async forwarding, but a true messaging system demands a protocol and an intermediary with these primitives — every one tracing back to a failure above:**
  - **publisher confirms** — the broker explicitly confirms durability contracts (e.g. `basic.ack` on quorum write); solves [HTTP 2xx's inability to express whether a ticket is in transient RAM, on disk, or replicated](#problem-durability-levels)
  - **broker-managed fan-out** — the broker duplicates a single published event into multiple independent subscriber queues simultaneously; solves [the client having to loop and POST to every department separately](#problem-fanout)
  - **logical-to-physical routing (Exchanges + Bindings)** — publishers emit to an abstract exchange, and dynamic rules wire it to physical queues; solves [consumer internal upgrades (v1 → v2) and priority rerouting leaking into publisher code](#problem-logical-destinations)
  - **content-based routing** — the broker inspects message metadata/attributes to decide the destination; solves [QELB's blindness to payload bodies](#problem-content-routing)
  - **cross-queue atomic publishing** — all-or-nothing multi-queue delivery inside the broker; solves [partial failures where Email gets an order but Analytics is missed](#problem-cross-queue-atomicity)
  - **consumer-driven prefetch (`basic.qos`)** — workers tell the broker "push at most N unacked messages at a time"; solves [QES forwarders overwhelming heavy worker processes into cascading OOM crashes](#problem-consumer-prefetch)
  - **stateful bidirectional ACK (`basic.ack`) over a persistent socket** — the worker holds one TCP connection and ACKs only upon actual task completion; solves [HTTP's Double-ACK failure and the Two Generals' Problem](#problem-explicit-ack)
  - **protocol-level consumer lifecycle (`basic.cancel`)** — worker signals instant, graceful detachment before finishing in-flight jobs; solves [L7 LB health-check polling lag, 503 retry storms, and false dead-lettering during deploys](#problem-consumer-lifecycle)
  - **broker-side subscription filtering** — unneeded messages never enter the worker's queue; solves [FIFO head-of-line blocking and storage-engine pointer corruption](#problem-subscription-selectors)
  - **This is the Message Broker (and the wire protocol it speaks is AMQP).**
- **The Architecture We Just Uncovered: Assembling the Puzzle**

![AMQP Full Stack Architecture](amqp-architecture.png)

  - having hit every wall in client-server, databases, and load balancers, the complete architecture of a message broker (and AMQP) now falls into place — not by committee design, but as the inevitable resolution to our 9 unresolvable problems:
  - **1. The Core In-Broker Entities (Separating Routing from Storage)**
    - **The Publisher (Producer):**
      - emits an event with an abstract destination name and optional routing metadata
      - **completely blind to the infrastructure:** has zero knowledge of physical servers, consumer IP addresses, or whether 0 or 50 systems are listening
    - **The Exchange (The Stateless Router):**
      - born from the [failure of physical URLs](#problem-logical-destinations) and [payload blindness](#problem-content-routing)
      - acts as an internal post-office sorting desk: receives messages, inspects routing keys/headers, and routes copies into queues
      - **holds zero messages on disk:** an exchange does not store data; if a message arrives and matches no bindings, it is discarded or returned instantly
    - **The Bindings (The Dynamic Rules):**
      - born from the [fan-out nightmare](#problem-fanout) and the [head-of-line filtering trap](#problem-subscription-selectors)
      - the configurable routing wires configured between Exchanges and Queues
      - allows consumers to dynamically subscribe to exactly the slice of events they care about (e.g. `orders.critical` vs. `orders.bulk`) without touching the publisher's code
    - **The Queues (The Stateful Buffers):**
      - born from the [failure of relational databases as queues](#conclusion-doubt-2) (Doubt 2's Queue Engine)
      - persistent, strict FIFO lines with native atomic claim operations, disk-spill/quorum replication, and dead-letter failure lifecycles
      - **dedicated per concern:** each service/consumer pool consumes from its own queue, isolating failures and preventing cross-team contention
    - **The Consumers (The Workers):**
      - maintain long-lived, stateful, persistent TCP connections directly to the broker
      - execute heavy background tasks at their own natural pace without HTTP reverse-polling
  - **2. The Wire Interaction Protocol (The Conversations Over TCP)**
    - **Publishing Pipeline & Durability Contracts (`Publisher Confirms`):**
      - born from the [ambiguity of HTTP 2xx status codes](#problem-durability-levels)
      - publisher turns on confirm mode over its TCP socket (`confirm.select`)
      - publisher streams messages non-stop with sequence numbers (`#101, #102...`) without blocking
      - broker streams asynchronous ACKs (`basic.ack`) back only after the message is safely committed to disk/quorum replicas
    - **Flow Control & Concurrency Guard (`Consumer Prefetch / basic.qos`):**
      - born from the [cascading OOM worker crashes](#problem-consumer-prefetch)
      - the consumer dictates the pace: tells the broker *"send me at most N unacknowledged messages at a time"*
      - the broker pauses push delivery to that specific worker until the worker settles existing in-flight jobs
    - **Settlement & Safety Protocol (`basic.ack` / `basic.nack`):**
      - born from the [HTTP Double-ACK and Two Generals' failure](#problem-explicit-ack)
      - the worker finishes the 10-second processing task to absolute completion
      - the worker sends a single 8-byte frame up its existing socket: `basic.ack(delivery_tag)`
      - if the worker crashes before sending the ACK, the broker's claim lease expires and the ticket cleanly returns to the queue head
    - **Instant Graceful Detachment (`basic.cancel`):**
      - born from the [15-second L7 LB health-check polling lag and 503 deploy storms](#problem-consumer-lifecycle)
      - upon `SIGTERM`, worker sends `basic.cancel` over the socket; broker immediately stops assigning it new tasks
      - worker drains active in-flight jobs, sends ACKs, closes connection, and exits cleanly
  - **The Philosophical Kernel:**
    - **client-server** = the coupling *"I know you, and I want an answer now"* → direct connection is the right design
    - **messaging** = *"a business fact occurred, and whoever cares will handle it when they can"* → the broker is the minimum architecture that makes that true
    - the middleman is not a tax; it is the entity that owns the shared state neither side can own alone: routing tables, buffering, durable delivery contracts, and consumer coordination
  - **Hence AMQP:**
    - AMQP is **not** a producer-to-consumer protocol; it is the physical wire specification that makes the conversations above real over raw TCP
    - every frame, method, and header derived in §1–§9 exists solely to give physical wire reality to the broker architecture derived above
    - §0 formalizes what must be true for a message to count as solved, and §1 starts cutting the bytes

The developer at the payment company (a user of your AMQP solution) writes only this:

```python
channel = connection.open_channel(1)
channel.queue_declare("payments.pending")
channel.publish(exchange="orders", routing_key="payment.created", body=payload)
```

Your AMQP client library (the SDK you ship to them) translates those calls into actual frame bytes on the wire:

```
Payment company developer
        │  calls high-level API (queue_declare, publish, ack...)
        ▼
Your AMQP client library (SDK)
        │  constructs frames, picks type, stamps channel, serializes
        ▼
Raw TCP socket
        │  bytes
        ▼
Your AMQP Broker
        │  reads frames, routes by channel, dispatches by type
        ▼
Your AMQP server library
```

The payment developer never touches a frame. The frame is entirely your SDK's concern — that is what the SDK is for.

---
## 1. How does one turn begin and end on a raw TCP socket?

We know what must travel between Publisher, Broker, and Consumer — the Architecture told us that. \
Each side speaks in **turns**: the Publisher's turn to say "declare queue", the Broker's turn to say "queue.declare-ok", the Consumer's turn to send "ack", the Broker's turn to push a delivery. \
The first question in actually building it:

> *"All of these turns travel over raw TCP — and TCP gives you nothing but a byte stream. How does either side know where one turn ends and the next begins?"*

### 1.1 The immediate instinct — put a length at the front

The moment you do this, you have invented a named structure: a **frame**.

- the sender writes how many bytes follow; the receiver reads that number and takes exactly that many bytes — that is one complete turn, delivered as a self-describing unit
- **`[length][payload]` is the embryonic frame**
- the length field is **fixed at 4 bytes** (u32, big-endian, 1 byte = 8 bits)
  - fixed width means the receiver always reads exactly 4 bytes first — no ambiguity about where the length ends
  - if the length were variable width, you'd need a "length of the length" — infinite regress; fixed width breaks that loop
- *Example* — two frames in a row on the wire:
  - Frame 1, payload `hello` (5 bytes):
    ```
    00 00 00 05 68 65 6c 6c 6f
    └─length─┘ └───hello────┘
    ```
  - Frame 2, payload `ack` (3 bytes): sender writes `00 00 00 03 61 63 6b`
  - byte stream: `00 00 00 05 68 65 6c 6c 6f 00 00 00 03 61 63 6b`
  - receiver reads 4 → `5` → takes 5 bytes → one frame done → reads 4 → `3` → takes 3 → second frame done
  - no ambiguity — the frame boundary is in the frame itself

The receiver has a complete frame — but the payload is just raw bytes.

> *"Is it a structured command ('declare queue', 'ack', 'publish'...)? Or a chunk of a business payload (part of a large message being streamed)? Or a pulse ('heartbeat')? These are fundamentally different shapes — how does the receiver know which parser to run?"*

### 1.2 Naming the kind of turn — add a type field

One byte prepended that names the kind of turn — the receiver reads it first, picks the right parser, then reads the rest.

- **the frame grows: `[type][length][payload]`**
- the type field is **1 byte (u8)** — a design bet: 256 possible turn types, the protocol currently uses 4 of them; if tomorrow 20-bit types were needed, the protocol version would change, not the frame mid-stream — both sides are locked to this convention once they connect
- **Example — same two frames, now with a type field:**
  - Frame 1 is a method call (type `1`), payload `hello` (5 bytes):
    ```
    01 00 00 00 05 68 65 6c 6c 6f
    └┘ └───────┘ └─────────────┘
     │    length      hello
    type
    ```
  - Frame 2 is a heartbeat (type `8`), empty payload (0 bytes): `08 00 00 00 00`
  - byte stream: `01 00 00 00 05 68 65 6c 6c 6f 08 00 00 00 00`
  - receiver reads 1 → `1` → "method call, I know its parser" → reads 4 → `5` → takes 5 bytes → frame done
  - receiver reads 1 → `8` → "heartbeat, nothing to parse" → reads 4 → `0` → takes 0 bytes → frame done
  - one byte, all ambiguity gone — the frame now carries both its own boundary and its own kind
- **So which types must exist, and why?** — derived directly from what the Architecture said must travel:
  - **type `1` — method** (`0x01`): protocol commands between peers — "declare this queue", "bind this exchange", "I want to consume", "ack this delivery"; structured operations with named fields; the core vocabulary of the protocol
  - **type `2` — content header** (`0x02`): when a Publisher sends a business message, its metadata travels in its own frame — how big is the payload in total? what content type? what priority? TTL?; the receiver needs this *before* any payload bytes arrive so it knows how much to expect
  - **type `3` — content body** (`0x03`): the raw bytes of the business message payload; a large payload cannot fit in a single frame — frame size is capped (negotiated at connection time, typically 128 KB); so the payload is chopped into chunks, each sent as a separate type `3` frame, and the receiver accumulates them until it has received exactly as many bytes as the content header declared

    Example — sending a 350 KB image, with a frame cap of 128 KB:
    - content header frame (type `2`): declares total payload size = 358,400 bytes
    - content body frame 1 (type `3`): bytes 0 – 131,071 (128 KB chunk)
    - content body frame 2 (type `3`): bytes 131,072 – 262,143 (128 KB chunk)
    - content body frame 3 (type `3`): bytes 262,144 – 358,399 (remaining ~94 KB)
    - receiver accumulates all 3 chunks; once it has received exactly 358,400 bytes it knows the full payload is complete — the content header told it the finish line
  - **type `8` — heartbeat** (`0x08`): either side can go silent on a TCP connection (firewall idle timeout, kernel freeze) without the connection being visibly dropped; **heartbeat is a no-op ping — empty payload**, just proof of life; the receiver notes the peer is alive and does nothing else
  - these 4 cover everything: **commands** (method), **message metadata** (content header), **message body chunks** (content body), **liveness** (heartbeat) — no other kind of turn exists in AMQP 0-9-1
  - *(note: the PDF spec writes the heartbeat type as `4`, the XML spec and all implementations use `8` — this is a known erratum; use `8`)*

Everything so far — "declare queue", "publish", "ack", "heartbeat" — is going over the same single stream of bytes between Publisher and Broker; this single stream is what we'll call a **channel**, and right now there is only one. What if the Publisher wants to declare a queue AND publish a message at the same time, without waiting for one to finish?

- **why parallel, not sequential:**
  - `declare queue` needs a round trip — send it, wait for `queue.declare-ok`
  - if every operation waits for the previous one's round trip, latency stacks up
  - a real process isn't doing one task — it has independent concerns running at once
    - e.g. one part publishing orders continuously
    - another part occasionally declaring queues for new customers
    - neither depends on the other finishing first
  - **head-of-line blocking:** force them onto one channel, one at a time → a slow `declare queue` round trip stalls unrelated publishes behind it
  - **connection cost:** opening a new TCP + AMQP handshake per concern is expensive — reuse one connection, let concerns run independently inside it
- both tasks send frames onto the same channel — the frames from task A and task B arrive as one continuous sequence of bytes; the receiver cannot tell where task A's frames end and task B's begin — this is **interleaving**
- **why interleaving breaks things:** some turns are not a single frame — a "publish" is three frames in sequence (method → content header → body chunks); if another task's frame lands in the middle of those three, the Broker was expecting a content header but got something else entirely — the sequence is corrupted
- **the root cause:** frames carry no ownership tag — no indicator of which task they belong to — so the receiver has no way to separate them

> *"If we allow multiple channels on one TCP connection, carrying turns in parallel — how does the receiver know which channel a given frame belongs to?"*

### 1.3 Running turns in parallel — add a channel number

Picture it concretely first — one TCP connection per client, multiple channels inside it:

- Publisher ↔ Broker:
  ```
  Publisher Process                    Broker Process
        │                                    │
        │◄──────── one TCP connection ───────►│
        │                                    │
        │  channel 0 (connection-level)      │
        │  channel 1 (queue declare)         │
        │  channel 2 (basic.publish)         │
        │  channel 3 (another publish)       │
        │  ...all multiplexed on that        │
        │  one TCP socket                    │
  ```
- Consumer ↔ Broker (a separate TCP connection, same idea):
  ```
  Consumer Process                     Broker Process
        │                                    │
        │◄──────── one TCP connection ───────►│
        │                                    │
        │  channel 0 (connection-level)      │
        │  channel 1 (basic.consume)         │
        │  channel 2 (another consume)       │
  ```
- the Broker holds **one TCP connection per client**, not one per channel — channels are virtual lanes painted on top of that one pipe

**Add a channel number to the frame.** A 2-byte integer that tags which logical stream this frame belongs to — the receiver reads it right after the type and routes the frame to the right handler.

- **the frame grows: `[type][channel][length][payload]`**
- channel `0` is reserved for the connection itself — connection setup, teardown, heartbeats; every other number (`1`, `2`, `3`, ...) is an independent logical stream multiplexed over the same TCP socket
- 2 bytes = up to 65,535 channels on one connection; both sides negotiate the actual maximum at connection time
- **Example — three simultaneous streams on one TCP connection:**
  - Publisher declares a queue on channel `1`:
    ```
    01 00 01 00 00 00 0D 71 75 65 75 65 2e 64 65 63 6c 61 72 65
    └┘ └─┘ └───────┘ └─────────────────────────────────────┘
     │  │     length              queue.declare
     │ channel
    type
    ```
  - Publisher publishes a message on channel `2`:
    ```
    01 00 02 00 00 00 0D 62 61 73 69 63 2e 70 75 62 6c 69 73 68
    └┘ └─┘ └───────┘ └─────────────────────────────────────┘
     │  │     length              basic.publish
     │ channel
    type
    ```
  - Broker sends a heartbeat (whole connection, channel `0`): type=`08`, channel=`00 00`, length=`00 00 00 00`
  - all three are interleaved on the same byte stream — the receiver reads the channel number and dispatches: channel `1` goes to its queue-declare handler, channel `2` goes to its publish handler, channel `0` heartbeat is noted and discarded
  - neither stream blocks the other — they share the TCP connection without stepping on each other

> *"The receiver knows the type, the channel, and the length — but how does it know the bytes it assembled are correct and that it didn't drift out of sync due to a bug or corruption?"*

### 1.4 Catching drift — add a frame-end marker

A fixed sentinel byte — `0xCE` — appended right after the payload; after reading exactly `length` payload bytes, the receiver checks that the very next byte is `0xCE`.

- **the frame grows one final time: `[type][channel][length][payload][frame-end]`**
- **why this specific check matters:** if a bug or corruption flips a bit in the length field, the receiver reads the wrong number of payload bytes and silently starts parsing the next frame's header from the wrong offset — every frame after that is garbage, and nothing in the stream says so
- the frame-end byte catches this **immediately**, at most one frame late — not after it has cascaded through the rest of the connection
- this is not a replacement for length-based framing — it is a cheap, late-stage sanity check that catches drift as close to the point of failure as possible
- **Example — a correct frame:**
  ```
  01 00 01 00 00 00 05 68 65 6c 6c 6f CE
  └┘ └─┘ └───────┘ └─────────────┘ └┘
   │  │     length      hello      │
   │ channel                  frame-end
  type
  ```
  - receiver reads type, channel, length (`5`), takes exactly 5 payload bytes (`hello`), then reads the next byte — it is `CE` — match, frame accepted, move on to the next frame
- **Example — a miscounted frame, caught:**
  ```
  01 00 01 00 00 00 06 68 65 6c 6c 6f CE 01 00 02 ...
  └┘ └─┘ └───────┘ └───────────────┘
   │  │     length   (says 6 — wrong — swallows the real frame-end as "payload")
   │ channel
  type
  ```
  - the length field reads `6` instead of `5` — one stray bit, one off-by-one bug — and the receiver takes 6 bytes as payload: `68 65 6c 6c 6f CE`; the real frame-end byte gets eaten as if it were data
  - receiver then checks the *next* byte for frame-end — but that byte is `01`, the start of the next frame's type field, not `0xCE`
  - mismatch → the receiver knows it has drifted out of sync, and can stop and close the connection instead of silently misparsing everything from here on

The frame itself is fully solved — type, channel, length, payload, frame-end. But the payload has been treated as an opaque blob the whole way through (`hello`, `queue.declare`, `basic.publish` — just strings stood in for the real thing). A real "declare queue" needs to carry a queue name, some flags, maybe arguments; a real "publish" needs an exchange name, a routing key.

> *"How does the sender write a string, a number, a flag — inside that payload — such that the receiver on a completely different machine, maybe a different language, reads back the exact same values?"*

## 2. How do you write a value inside the payload, such that both sides read back the same thing?

We know the frame is fully solved — type, channel, length, payload, frame-end. \
But every example so far used a placeholder string (`hello`, `queue.declare`, `basic.publish`) standing in for the real thing. \
A real turn needs real values inside that payload: a queue name (a string), a flag (true or false), maybe a count (a number), maybe a whole map of arguments. \
The first question in actually building this:

> *"Two peers — maybe on different machines, maybe written in different languages — need to write and read the exact same value from the same bytes. How does the sender write a string, a number, a flag, such that the receiver gets back exactly what was sent?"*
>
> - **the two peers here are genuinely independent:** one is the Publisher's machine (e.g. the payment company's server, running your AMQP client SDK), the other is your Broker's machine — not the same box, not under the same control
> - **different hardware is possible:** the Publisher's server and the Broker's server could sit on different CPU architectures, each with its own native way of storing multi-byte numbers in memory
> - **different languages are possible:** the Publisher's SDK might be written in Python, your Broker might be written in Erlang, Go, or C — each with its own native integer representation
> - neither side controls the other's hardware or language choice — which is exactly why the wire encoding has to be a single, fixed, shared convention, not "whatever this language's native integer happens to look like in memory"

### 2.1 The simplest value — a whole number, and the byte-order problem

The immediate instinct: just write the number's bytes directly onto the wire. A number like `5` is `5` in binary — write that.

- **Q1: in what order of bytes to read a particular number**: a multi-byte number has more than one way to arrange its bytes: is the most significant byte written first, or last?
  - **Example — the ambiguity:** the number 300 in binary is `00000001 00101100` (2 bytes: `01 2C`)
    - if the sender's machine writes the most-significant byte first: `01 2C`
    - if the sender's machine writes the least-significant byte first: `2C 01`
    - the receiver has no way to tell which convention was used just by looking at the bytes — `01 2C` read the "wrong" way comes out as `11276`, not `300`
  - **why this actually happens:** different CPU architectures store multi-byte values in memory in different orders (x86 is little-endian; many network and embedded chips are big-endian) — if each side just dumps its own native memory layout onto the wire, the two sides disagree
  - **the fix: pick one fixed order for the wire, independent of either side's native order** — **big-endian** ("network byte order"): most significant byte first, always, no matter what either machine's CPU prefers internally
    - "network byte order" is itself a long-standing convention (used throughout TCP/IP, hence the name) — AMQP adopts the same convention so it composes cleanly with the rest of the network stack
    - a machine whose native order differs must explicitly convert before writing and after reading — a cheap, bounded, one-time conversion, instead of letting hardware-dependent ambiguity bleed into the protocol
- **Q2: a number also needs a fixed number of bytes to represent its own length**: otherwise the receiver won't know how many bytes to read before it can start interpreting them — exactly the same width problem already solved for the frame's length field in §1.1
  - the receiver has to already know, ahead of time, which width a given field uses — the method definition fixes this per field, so there is no separate "how many bytes" prefix the way there was for the frame length
  - a handful of fixed widths cover every whole number the protocol needs:
    - **octet** — 1 byte, unsigned 8-bit (0 to 255)
    - **short** — 2 bytes, unsigned 16-bit, big-endian
    - **long** — 4 bytes, unsigned 32-bit, big-endian
    - **longlong** — 8 bytes, unsigned 64-bit, big-endian
- **Example — `octet` (1 byte), the number 42:**
  ```
  2A
  └┘
  octet
  ```
  - a single byte, no ordering question possible — `0x2A` = 42
- **Example — `short` (2 bytes), the number 300:**
  ```
  01 2C
  └─short─┘
  ```
  - MSB first: `01` (high byte), then `2C` (low byte) → `0x012C` = 300
- **Example — `long` (4 bytes), the number 1,000,000:**
  ```
  00 0F 42 40
  └───long───┘
  ```
  - MSB first: `00`, `0F`, `42`, `40` → `0x000F4240` = 1,000,000
- **Example — `longlong` (8 bytes), the number 10,000,000,000:**
  ```
  00 00 00 02 54 0B E4 00
  └────────longlong────────┘
  ```
  - MSB first: `00 00 00 02 54 0B E4 00` → `0x00000002540BE400` = 10,000,000,000 — a value that would not even fit in 4 bytes (max `long` value is ~4.29 billion), which is exactly why `longlong` exists
  - in every case above, any receiver, regardless of its own CPU's native byte order, interprets the bytes identically, because the wire format never depended on either side's hardware in the first place

Numbers are solved. But a lot of what AMQP needs to say isn't a number at all — it's a plain yes/no: is this queue durable? is it auto-delete? is it exclusive? A single method can carry five or six of these flags.

> *"Does each yes/no flag really need its own whole byte? That's a lot of wasted bits for a value that only ever needs one."*

### 2.2 Packing several flags into one octet

The immediate instinct: a flag needs only 1 bit, and a single octet has 8 of them — so pack several flags into the same byte instead of giving each its own.

- **the question this immediately raises: which bit means which flag, and in what order?** two peers reading the same octet must agree, bit for bit, on the mapping, or `durable=true, internal=false` on one side becomes `durable=false, internal=true` on the other
- **the fix: pack bits low-first (LSB), in the order the flags are declared** — the first flag goes in bit 0, the second in bit 1, the third in bit 2, and so on, up to bit 7
  - "accumulated into whole octets... starting from the low bit in each octet" — both sides apply the exact same rule, so there is nothing to negotiate at connection time; it is baked into the protocol definition of each method
  - any bits left over after the last flag (because fewer than 8 flags were packed) are just padded with `0`
- **Example — `exchange.declare` has 5 consecutive flags:** `passive, durable, auto_delete, internal, nowait`
  ```
  bit:    7  6  5  4  3  2  1  0
  value:  0  0  0  e  d  c  b  a

  a = passive
  b = durable
  c = auto_delete
  d = internal
  e = nowait
  ```
  - if a Publisher declares a queue with `durable=true` and every other flag `false`: `durable` is the 2nd flag declared, so it occupies bit 1 → octet = `00000010` = `0x02`
  - if `durable=true` AND `nowait=true`: bit 1 set (durable) and bit 4 set (nowait) → octet = `00010010` = `0x12`
  - the receiver unpacks the same octet by checking the same bit positions in the same order — no ambiguity, because the order was fixed by the method's own definition, not inferred at runtime

Five flags fit in one octet with 3 bits spare. But a method could just as easily declare 10 or 12 boolean flags in a row.

> *"What happens once there are more bit flags than fit in a single octet — and what happens if a flag run is interrupted partway through by a field that isn't a bit at all, like a string?"*

### 2.3 Overflow and interruption — finishing the bit-packing rule

**Problem A — more than 8 flags.** The instinct is the same one used everywhere else in this derivation: when a fixed-width unit fills up, start a new one.

- the first 8 flags fill octet 1 (bits 0–7); flag 9 starts a fresh octet 2 at bit 0, flag 10 at bit 1, and so on
- **the one rule that matters: never split a single flag across two octets** — a flag is either fully inside the current octet, or it starts the next one; there is no such thing as "half a flag" spanning a byte boundary
- **Example — 10 consecutive flags, `a` through `j`:**
  ```
  octet 1:  bit 7 6 5 4 3 2 1 0
            val  h g f e d c b a

  octet 2:  bit 7 6 5 4 3 2 1 0
            val  0 0 0 0 0 0 j i
  ```
  - octet 1 carries flags `a`–`h` (8 flags, bits 0–7, fully packed)
  - octet 2 carries flags `i`–`j` (2 flags, bits 0–1), with bits 2–7 padded `0`
  - receiver reads octet 1, unpacks 8 flags, reads octet 2, unpacks the remaining 2 — same LSB-first rule applied twice

**Problem B — a non-bit field interrupts the flag run.** Say a hypothetical method `queue.configure` has arguments, in this exact order: `durable` (bit), `auto_delete` (bit), `queue_name` (shortstr), `exclusive` (bit). A Publisher calls it with `durable=true`, `auto_delete=false`, `queue_name="orders"`, `exclusive=true`.

- the instinct that *doesn't* work: wait and see if more bits show up before deciding how to pack — but the frame has to be read strictly in order, field by field; nothing can "hold open" a partially-filled octet across an arbitrary gap while something else (the string) gets written in between
- **the fix — the flush rule:** the moment a non-bit field appears, whatever bits have accumulated so far are immediately written out as one complete octet, padding the unused high bits with `0` — even if fewer than 8 bits were ever set
- after the non-bit field, if bit fields resume, they start a **brand new octet** at bit 0 — they never reuse or continue the one that was flushed early
- **Step 1 — `durable` and `auto_delete` are consecutive bits; they pack together and flush immediately, because the very next argument (`queue_name`) is not a bit:**
  ```
  octet:        bit 7 6 5 4 3 2 1 0
                val  0 0 0 0 0 0 0 1
                                   │
                              durable=1 (bit 0)
                           auto_delete=0 (bit 1)
  ```
  = `0x01` — only 2 of 8 bits are meaningful, the rest are padding, but the octet is still emitted whole, right now
- **Step 2 — `queue_name = "orders"` is encoded as a `shortstr` (1-byte length, then the UTF-8 bytes):**
  ```
  06 6F 72 64 65 72 73
  └┘ └──────orders──────┘
  length
  ```
  = `06 6F 72 64 65 72 73` (length `6`, then `o r d e r s`)
- **Step 3 — `exclusive` arrives after the string. It cannot rejoin Step 1's octet — that one is already flushed and gone. It starts a fresh octet:**
  ```
  octet:        bit 7 6 5 4 3 2 1 0
                val  0 0 0 0 0 0 0 1
                                   │
                             exclusive=1 (bit 0)
  ```
  = `0x01`
- **the full byte sequence for these four arguments, in order:**
  ```
  01 06 6F 72 64 65 72 73 01
  └┘ └──────shortstr────┘ └┘
  (1)                     (2)
  (1) durable+auto_delete octet    (2) exclusive octet
  ```
- the receiver applies the identical logic in reverse: read a bit-typed field → accumulate; the moment the next field in the method's own definition is non-bit → flush and read it as a whole octet; resume accumulating fresh if bit fields appear again later — nothing is ambiguous, because both sides already agree, from the method's fixed argument list, exactly which fields are bits and which aren't, and in what order

**Both problems at once.** A hypothetical method has, in order: 7 consecutive bit flags (`a`–`g`), a `short` argument `weight`, then 12 more consecutive bit flags (`h`–`s`). Values: `a=1, b=0, c=1, d=0, e=1, f=0, g=1`, `weight=1000`, `h=1, i=0, j=1, k=0, l=1, m=0, n=1, o=0, p=1, q=1, r=0, s=1`.

```
(NULL=0 g=1 f=0 e=1 d=0 c=1 b=0 a=1)
0101 0101 = 55

55 03 E8 55 0B
└┘ └──┘ └┘ └┘
(1) (2) (3)(4)
(1) a–g octet    (2) weight (short)    (3) h–o octet    (4) p–s octet
```

- **A clarifying note: the frame has zero knowledge of the payload's internal structure, especially its datatypes.** 
  - Its job ended the moment it said "here are N bytes, type = method, channel = X, frame-end verified" — it never looks inside those N bytes. 
  - Argument count, argument order, argument type — none of that is frame-level information.
- **So how does the receiver correctly read `06 6F 72...` as a shortstr, and `03 E8` as a short, with no tags anywhere in the bytes themselves?** 
  - Both sides already share a hardcoded schema per method — baked into the client/server library from the spec, not derived from the bytes at decode time. 
  - The schema says *"this method's 3rd argument is always a shortstr"* — the receiver applies that because it already knows which method this is, not because the bytes "look like" anything.
- **This is a strict separation of concerns:** 
  - framing (§1) is a transport-layer job — boundary, coarse kind, channel, integrity — generic and reusable, knowing nothing about content; 
  - argument encoding (this section onward) is an application-layer job — schema-driven, specific to each method, living entirely in code both sides already agree on ahead of time.
- **But this creates a dependency:** decoding a method's arguments correctly requires knowing *which* method this is *first* — which is exactly the problem §3 solves next.

Numbers are solved, flags are solved. But a queue name, a routing key, an exchange name — these are text, and nobody fixed their length in advance the way an integer's width is fixed.

> *"How do you encode a string whose length isn't known ahead of time, the same way a number's width is known ahead of time?"*

### 2.4 Variable-length text — shortstr and longstr

We already solved this exact kind of problem once — in §1.1, a frame's payload boundary was solved with a length prefix. The same idea, reapplied one level down: put a length in front of the characters.

- **the immediate instinct: `[length][UTF-8 bytes]`**
- **but how wide should the length prefix itself be?**
  - most strings AMQP actually needs are short, human-chosen names: a queue name, an exchange name, a routing key, a consumer tag — none of these realistically need more than a couple dozen characters
  - spending 4 bytes (like the frame's own length field) just to say "6" (for `"orders"`) is wasteful when 1 byte already covers 0–255 characters — more than enough for any reasonable name
- **the fix: a 1-byte length prefix for ordinary names — called `shortstr`:** `[1-byte length, 0–255][that many UTF-8 bytes]`
  - **Example — `"orders"` as a shortstr:**
    ```
    06 6F 72 64 65 72 73
    └┘ └──────orders──────┘
    length
    ```
- **but a 1-byte length caps out at 255 bytes — too small for everything else the protocol needs to carry:** a list of supported SASL mechanisms, an authentication response payload, or (later) a message body running into megabytes
- **the fix: a second string type with a wider length field — called `longstr`:** `[4-byte length, up to ~4 billion][that many bytes]` — the same 4-byte width already established for the frame's own length field
  - **Example — `"PLAIN"` (a SASL mechanism name) as a longstr:**
    ```
    00 00 00 05 50 4C 41 49 4E
    └───length───┘ └────PLAIN────┘
    ```
  - **Example — a 400-byte token/API key with punctuation characters (cannot fit in `shortstr`):**
    - say an API key begins with `sk_live_#99!~*` and totals exactly 400 ASCII bytes
    - 400 decimal = `0x0190` hex → 4-byte big-endian length prefix is `00 00 01 90`
    ```
    00 00 01 90 73 6B 5F 6C 69 76 65 5F 23 39 39 21 7E 2A ... (386 more bytes)
    └───length───┘ └────────────────────────────payload────────────────────────────┘
    (400 bytes)   s  k  _  l  i  v  e  _  #  9  9  !  ~  *
    ```
    - `shortstr`'s 1-byte length prefix maxes out at 255; `longstr` handles the 400 bytes cleanly because its 4-byte length prefix allows up to 4 GB
  - unlike `shortstr`, a `longstr` can hold **any bytes**, not only UTF-8 text — it is also the type later used for raw binary values inside a field table

Two string widths now exist for two different needs: `shortstr` for short, protocol-level names; `longstr` for anything that might legitimately be large or arbitrary.

Numbers, flags, and strings are all solved individually as fixed positional arguments. \
But methods often have one special argument slot — usually the final parameter named `arguments` (e.g. `queue_declare(ticket, queue, passive, durable, exclusive, auto_delete, nowait, arguments)`) — that must hold arbitrary custom configuration (`{"x-max-priority": 10, "x-message-ttl": 60000}`). \
This map is NOT a Python `**kwargs` replacement for the whole function call; it is literally just **one single positional argument** whose internal contents cannot be hardcoded into the protocol spec.

> *"How do you encode a single argument slot that contains an arbitrary dictionary of key-value pairs — when every other argument before it relied on a fixed schema where keys and types were known in advance?"*

### 2.5 Key-value dictionaries — field tables and self-describing tags

Every argument we encoded so far was **strictly positional**: the method's schema dictated its type and position ahead of time (*"argument 1 is a 2-byte short, argument 2 is a shortstr, arguments 3–7 are bits"*).

- **why the `arguments` parameter breaks that fixed model:**
  - `queue.declare` has 7 fixed positional parameters, and then an 8th parameter: `arguments`
  - the protocol designers could not predict every future plugin or broker feature (dead-lettering, TTLs, max-length, queue priorities)
  - so while arguments 1–7 are fixed positional values, **argument 8 is a dynamic key-value dictionary**
- **the solution — self-describing pairs wrapped in a length prefix:** this data type is called a **field table** (`table`)
  - **1. Outer boundary:** a 4-byte total byte length prefix ($L$) so the receiver knows exactly how many bytes this single parameter consumes
  - **2. Inside the table:** consecutive key-value pairs:
    - **key:** encoded as a `shortstr` (1-byte length prefix + UTF-8 string)
    - **type tag:** a **1-byte ASCII character** explicitly announcing what data type follows (e.g. `'I'` = 32-bit int, `'S'` = string, `'t'` = boolean)
    - **value:** encoded strictly according to the rules of that announced tag
- **the wire structure of a single pair:**
  ```
  [shortstr key] [1-octet type tag] [value bytes]
  ```
- **the wire structure of the whole table:**
  ```
  [4 octets total byte length L] [pair 1] [pair 2] ... [pair N]
  ```

- **Example — encoding `queue.declare`'s `arguments` parameter with `{"priority": 5}`:**
  - key: `"priority"` (8 characters) $\rightarrow$ `shortstr`: `08 70 72 69 6F 72 69 74 79` (9 bytes)
  - type tag: `'I'` (signed 32-bit integer, ASCII `0x49`) (1 byte)
  - value: `5` as a 4-byte big-endian `long`: `00 00 00 05` (4 bytes)
  - pair size: $9 + 1 + 4 = 14$ bytes (`0x0000000E`)
  ```
  00 00 00 0E 08 70 72 69 6F 72 69 74 79 49 00 00 00 05
  └──length─┘ └──────key: priority──────┘ └┘ └──val: 5──┘
  (14 bytes)                              tag
                                         ('I')
  ```
  - the receiver reads 4 bytes of total table length (`14`), enters a loop, reads the key `"priority"`, reads the tag `'I'`, immediately knows to read exactly 4 bytes of integer, and terminates cleanly when all 14 bytes are consumed

- **A key rule of AMQP field tables:**
  - **A key is ALWAYS a string (`shortstr`).** Just like JSON keys, keys cannot be raw integers or booleans.
  - **A value can be ANY supported type** (int, bool, string, timestamp, nested map, etc.), signaled by its 1-byte type tag.

- **The type tags (1-byte ASCII Chars) table (how values are distinguished inside a table):**
  - `'t'` (`0x74` / dec 116, 1 byte): boolean (`0` = false, anything else true)
  - `'b'` (`0x62` / dec 98, 1 byte): signed 8-bit integer
  - `'B'` (`0x42` / dec 66, 1 byte): unsigned 8-bit integer
  - `'s'` (`0x73` / dec 115, 2 bytes): signed 16-bit integer *(RabbitMQ convention: `s` = int16)*
  - `'u'` (`0x75` / dec 117, 2 bytes): unsigned 16-bit integer
  - `'I'` (`0x49` / dec 73, 4 bytes): signed 32-bit integer
  - `'i'` (`0x69` / dec 105, 4 bytes): unsigned 32-bit integer
  - `'l'` (`0x6C` / dec 108, 8 bytes): signed 64-bit integer
  - `'L'` (`0x4C` / dec 76, 8 bytes): unsigned/signed 64-bit integer
  - `'f'` (`0x66` / dec 102, 4 bytes): IEEE-754 single-precision float
  - `'d'` (`0x64` / dec 100, 8 bytes): IEEE-754 double-precision float
  - `'S'` (`0x53` / dec 83, 4-byte length + bytes): `longstr` string
  - `'A'` (`0x41` / dec 65, 4-byte length + values): array of tagged values (`[tag][value][tag][value]...`)
  - `'T'` (`0x54` / dec 84, 8 bytes): timestamp (64-bit POSIX seconds)
  - `'F'` (`0x46` / dec 70, 4-byte length + pairs): nested field table (allowing maps inside maps)
  - `'V'` (`0x56` / dec 86, 0 bytes): void / null (no value octets follow)

- **Example — putting it together: a single dictionary containing three different value types at once:**
  - say a queue is configured with `{"count": 42, "urgent": true, "env": "prod"}`:
    - **Pair 1 (`"count": 42`):** key `"count"` (6B) + tag `'I'` (1B) + int `42` (4B) = 11 bytes
    - **Pair 2 (`"urgent": true`):** key `"urgent"` (7B) + tag `'t'` (1B) + bool `01` (1B) = 9 bytes
    - **Pair 3 (`"env": "prod"`):** key `"env"` (4B) + tag `'S'` (1B) + `longstr` `"prod"` (4B len + 4B text = 8B) = 13 bytes
    - **Total table payload length:** $11 + 9 + 13 = 33$ bytes (`0x00000021`)
  ```
  00 00 00 21 | 05 63 6F 75 6E 74 49 00 00 00 2A | 06 75 72 67 65 6E 74 74 01 | 03 65 6E 76 53 00 00 00 04 70 72 6F 64
  └─table len─┘ └──────────pair 1: count=42──────┘ └────pair 2: urgent=true───┘ └──────pair 3: env="prod"─────────────┘
   (33 bytes)      key(6B) + tag(1B) + val(4B)       key(7B) + tag(1B) + val(1B)    key(4B) + tag(1B) + val(8B)
                    = 11 bytes                        = 9 bytes                      = 13 bytes
  ```
  - **how the receiver knows the dictionary has ended:**
    - receiver decrements remaining bytes: $33 \rightarrow 22 \rightarrow 13 \rightarrow 0$
    - when exactly 33 bytes have been parsed, the dictionary loop exits immediately — no special closing delimiter needed!

Every primitive data type — numbers, bit flags, short strings, long strings, and dynamic maps — is now completely defined and unambiguous down to the bit.

The receiver can now unpack any payload. But an urgent question remains: before unpacking the arguments, which specific operation is this payload actually trying to execute?

> *"How does the sender signal whether this frame is a 'queue.declare', an 'exchange.bind', or a 'basic.publish' — before its arguments are parsed?"*

---

## 3. How do you signal which specific operation you want to execute?

We know how to encode every single data type inside the payload — integers, bits, strings, and dictionaries. \
In §1, our toy examples wrote literal strings like `"queue.declare"` or `"basic.publish"` inside the payload to stand in for the operation. \
The first question in actually executing operations:

> *"Sending string function names like 'queue.declare' wastes 13 bytes on every single frame, requires string parsing across different programming languages, and is slow. How does the sender identify the exact command — cheaply, unambiguously, and in a fixed number of bytes — before its arguments begin?"*

### 3.1 The vocabulary is finite — discovering the command set

Before we can number or index commands, we must observe an essential fact: **the set of operations in AMQP is not arbitrary or infinite.**

- in a generic RPC system (like gRPC or REST), users invent infinite function names (`calculateTaxes`, `processImage`, `updateUserProfile`)
- but a message broker is **infrastructure**, not application business logic:
  - clients only ever need to do a small, finite set of structural operations:
    1. Manage the physical socket (**Connection**: start, tune, open, close)
       - **tune (`channel_max`):** *"how many parallel tasks can we talk about at once?"* — caps active channels so the client doesn't OOM the broker
       - **tune (`frame_max`):** *"how loud / big can a single turn of speech be?"* — caps single frame byte size (e.g. 128 KB) so internal socket buffers never overflow
       - **tune (`heartbeat`):** *"if neither of us speaks for 60 seconds, do we assume the call dropped?"* — agrees on liveness check interval to close silent dead sockets cleanly
    2. Manage virtual multiplexed streams (**Channel**: open, close)
    3. Configure routing tables (**Exchange**: declare, delete, bind (*binds exchange to another exchange for chained routing*) )
    4. Configure message buffers (**Queue**: declare, bind (*binds queue to an exchange so it receives matching messages*), purge(empty a queue), delete (delete a queue) — )
    5. Move and settle messages (**Basic**: publish(producer to broker), consume, deliver(broker to consumer), ack, nack(*i failed to process this*), cancel, qos(*Stop overwhelming me with load*))
    6. Coordinate multi-queue durability contracts (**Confirm** & **Tx**: select, commit)
- because this vocabulary is fixed and known to both the client SDK and the broker ahead of time, we do not need to transmit arbitrary text names over the wire

> *"Since both sides already know the complete universe of commands in advance, why send strings at all? Can we assign them numbers — and if so, how should those numbers be structured?"*

### 3.2 Two-level numeric addressing — classId and methodId

The immediate instinct: assign every command a simple flat integer ID (`1` = declare queue, `2` = bind exchange, `3` = publish, ...).

- **why a flat list gets messy:**
  - AMQP has dozens of operations grouped around distinct architectural domains: connection management, channels, exchanges, queues, basic message transfer, transactions, confirmations
  - flattening them into one giant 1–100 enum loses domain boundaries and makes error handling and permission scopes messy (e.g. "close all queue operations" vs "close the whole connection")
- **the solution — two-level hierarchical indexing:**
  - **Level 1 — `classId` (2 bytes, `short`):** identifies the domain entity being addressed (e.g. `Connection`, `Channel`, `Exchange`, `Queue`, `Basic`)
  - **Level 2 — `methodId` (2 bytes, `short`):** identifies the specific action on that entity (e.g. `declare`, `bind`, `publish`, `consume`, `ack`)
- **the wire layout of every Method frame payload:**
  - a method payload begins with exactly 4 bytes of numeric routing:
  ```
  [2 octets: classId] [2 octets: methodId] [arguments...]
  ```
- **Example — comparing the string toy vs the real 4-byte identifier:**
  - In our §1 toy example, we wrote the ASCII string `"queue.declare"` (13 bytes):
    `71 75 65 75 65 2E 64 65 63 6C 61 72 65` (13 bytes)
  - In real AMQP 0-9-1:
    - `Queue` class = **50** (`0x0032`)
    - `declare` method = **10** (`0x000A`)
    - On the wire, the operation is just **4 bytes**:
    ```
    00 32 00 0A
    └─┘   └─┘
     │     methodId = 10 (declare)
    classId = 50 (Queue)
    ```
  - The receiver reads the first 4 bytes of the payload:
    1. Sees `classId = 50, methodId = 10`.
    2. Instantly looks up its hardcoded jump table: *"This is `queue.declare`! Its argument schema is: ticket (short), queue (shortstr), passive (bit), durable (bit)..."*
    3. Proceeds to parse the arguments that follow using the exact schema rules we derived in §2.

- **The Core Classes & their methodId numbers:**
  - **Class 10 (`Connection`):** `start=10`, `start-ok=11`, `tune=30`, `tune-ok=31`, `open=40`, `open-ok=41`, `close=50`, `close-ok=51`
  - **Class 20 (`Channel`):** `open=10`, `open-ok=11`, `flow=20`, `flow-ok=21`, `close=40`, `close-ok=41`
  - **Class 40 (`Exchange`):** `declare=10`, `declare-ok=11`, `delete=20`, `delete-ok=21`, `bind=30`, `bind-ok=31`, `unbind=40`, `unbind-ok=51`
  - **Class 50 (`Queue`):** `declare=10`, `declare-ok=11`, `bind=20`, `bind-ok=21`, `purge=30`, `purge-ok=31`, `delete=40`, `delete-ok=41`, `unbind=50`, `unbind-ok=51`
  - **Class 60 (`Basic`):** `qos=10`, `qos-ok=11`, `consume=20`, `consume-ok=21`, `cancel=30`, `cancel-ok=31`, `publish=40`, `return=50`, `deliver=60`, `ack=80`, `reject=90`, `nack=120`
  - **Class 85 (`Confirm`):** `select=10`, `select-ok=11`
  - **Class 90 (`Tx`):** `select=10`, `select-ok=11`, `commit=20`, `commit-ok=21`, `rollback=30`, `rollback-ok=31`

- **Putting it all together — constructing a complete real-world wire frame:** 

  Now we combine every single concept derived across **§1** (frame boundaries, type, channel, length, frame-end), **§2** (data types, bit-packing, strings, dictionaries), and **§3** (classId and methodId) into **one complete, living wire frame**.

  Say a developer at our payment company writes this line of Python code:

  ```python
  channel.queue_declare(queue="orders", durable=True, arguments={"priority": 5})
  ```

  Here is how the AMQP client SDK physically compiles that call into wire bytes from scratch:

  - **Step 1: The Method's Fixed Argument Schema**
    From the AMQP specification, the arguments for `Queue.declare` (Class 50, Method 10) are strictly defined in this order:
    1. `ticket`: **short** (reserved, always 0) $\rightarrow$ `00 00` (2 bytes)
    2. `queue`: **shortstr** (`"orders"`) $\rightarrow$ `06 6F 72 64 65 72 73` (7 bytes)
    3. `passive`: **bit** (`0`)
    4. `durable`: **bit** (`1`)
    5. `exclusive`: **bit** (`0`)
    6. `auto_delete`: **bit** (`0`)
    7. `nowait`: **bit** (`0`)
      - Bits 3–7 are contiguous; they pack into **1 single octet** (LSB-first): `00000010` = `0x02` (1 byte)
    8. `arguments`: **table** (`{"priority": 5}`)
      - key `"priority"` (8 chars) $\rightarrow$ `shortstr`: `08 70 72 69 6F 72 69 74 79` (9 bytes)
      - tag `'I'` $\rightarrow$ `0x49` (1 byte)
      - value `5` $\rightarrow$ `long`: `00 00 00 05` (4 bytes)
      - table length prefix: $9 + 1 + 4 = 14$ bytes (`0x0000000E`) (4 bytes)
      - total table parameter bytes: $4 + 14 = 18$ bytes

  - **Step 2: Assemble the Payload** \
  The payload begins with the 4-byte operation identifier (`classId` + `methodId`), followed by the encoded arguments:
    - `classId`: `50` (`0x0032`)
    - `methodId`: `10` (`0x000A`)
    - `arguments`: ticket (2B) + queue (7B) + bits (1B) + table (18B) = 28 bytes
    - **Total Payload Size:** $4 + 28 = \mathbf{32\text{ bytes}}$ (`0x00000020`).

  - **Step 3: Wrap Inside the §1 Frame Header and Trailer**
    - **Frame Type:** `1` (Method frame) $\rightarrow$ `0x01` (1 byte)
    - **Channel Number:** `1` $\rightarrow$ `0x0001` (2 bytes)
    - **Payload Size:** `32` $\rightarrow$ `0x00000020` (4 bytes)
    - **Payload Bytes:** The 32 bytes from Step 2
    - **Frame-End:** `0xCE` (1 byte)
    - **Total Wire Frame Size:** $1 + 2 + 4 + 32 + 1 = \mathbf{40\text{ bytes}}$.

  - **The Complete 40-Byte Wire Frame on the Socket:**

    ```
    Line 1 (Header + Method + Ticket + Queue):
    01 | 00 01 | 00 00 00 20 | 00 32 | 00 0A | 00 00 | 06 6F 72 64 65 72 73
    └┘   └───┘   └─────────┘   └───┘   └───┘   └───┘   └───────────────────┘
    (1)   (2)        (3)        (4)     (5)     (6)             (7)

    Line 2 (Flags + Arguments Table + Trailer):
    02 | 00 00 00 0E 08 70 72 69 6F 72 69 74 79 49 00 00 00 05 | CE
    └┘   └──────────────────────────────────────────────────────┘   └┘
    (8)                             (9)                            (10)
    ```

    | # | Field Name | Width | Wire Bytes | Value / Meaning |
    |---|---|---|---|---|
    | **(1)** | `frameType` | 1 byte | `01` | Type 1 = Method Frame (from §1.2) |
    | **(2)** | `channelNumber` | 2 bytes | `00 01` | Channel 1 (from §1.3) |
    | **(3)** | `payloadSize` | 4 bytes | `00 00 00 20` | Payload length = 32 bytes (from §1.1) |
    | **(4)** | `classId` | 2 bytes | `00 32` | Class 50 = Queue (from §3.2) |
    | **(5)** | `methodId` | 2 bytes | `00 0A` | Method 10 = declare (from §3.2) |
    | **(6)** | `ticket` | 2 bytes | `00 00` | Reserved ticket = 0 (from §2.1) |
    | **(7)** | `queue` | 7 bytes | `06 6F 72 64 65 72 73` | shortstr: len 6 + `"orders"` (from §2.4) |
    | **(8)** | `bits` | 1 byte | `02` | `00000010` = durable=1, others=0 (from §2.2) |
    | **(9)** | `arguments` | 18 bytes | `00 00 00 0E 08 70...` | table: len 14 + `"priority"` + tag `'I'` + `5` (from §2.5) |
    | **(10)**| `frame-end` | 1 byte | `CE` | Sentinel byte = `0xCE` (from §1.4) |

  - **Checking against the negotiated `frame_max` (Why this needs only 1 frame):**
    - the total wire size of this command is **40 bytes** (payload is 32 bytes)
    - the negotiated real-world frame size limit (`frame_max`) agreed during `connection.tune` is **128 KB (131,072 bytes)**
    - because $40 \text{ bytes} \ll 131,072 \text{ bytes}$, the entire method call easily fits inside a single frame — there is zero need for splitting or multi-frame chunking; the sender writes this single 40-byte unit onto the socket and moves on
  - **How the Broker's Engine Parses This in Real Time:**
    1. **Reads 7 bytes (Header):**
      - Byte 1 = `01` $\rightarrow$ *"This is a Method frame."*
      - Bytes 2–3 = `00 01` $\rightarrow$ *"Route this to Channel 1's state machine."*
      - Bytes 4–7 = `00 00 00 20` $\rightarrow$ *"Read exactly 32 bytes of payload."*
    2. **Reads 32 bytes (Payload):**
      - Bytes 8–9 = `00 32` $\rightarrow$ *"Class 50 (Queue)."*
      - Bytes 10–11 = `00 0A` $\rightarrow$ *"Method 10 (declare). Load queue.declare argument schema!"*
      - Bytes 12–13 $\rightarrow$ ticket = `0`.
      - Bytes 14–20 $\rightarrow$ reads `06`, takes 6 chars $\rightarrow$ `queue_name = "orders"`.
      - Byte 21 = `0x02` $\rightarrow$ checks bit 1: `durable = true`.
      - Bytes 22–39 $\rightarrow$ reads 4-byte len (`14`), consumes table pairs $\rightarrow$ `{"priority": 5}`.
    3. **Reads 1 byte (Trailer):**
      - Byte 40 = `CE` $\rightarrow$ `0xCE` matches! Frame is verified intact, zero desync.
    4. **Execution:**
      - The broker creates the durable queue `"orders"` with priority 5 on disk, and sends back `queue.declare-ok`!

We can now identify any command with 4 bytes (`classId` + `methodId`) and encode its arguments completely. But commands in messaging systems are not all identical: some are synchronous RPCs that require an immediate confirmation (*"did the queue declare succeed?"*), while others are fire-and-forget streaming events (*"here is a published message, do not block me"*). Furthermore, some commands carry an attached payload body, while others are pure metadata.

> *"How does the protocol distinguish between synchronous commands that require an immediate '-ok' response vs asynchronous streaming commands — and how does it signal which methods are accompanied by message content?"*

### 3.3 Synchronous RPCs vs. Asynchronous streaming, and content-bearing methods

Now that we can address any operation with `classId` + `methodId`, a critical operational problem emerges: **methods cannot all be handled with the same network loop.**

- **Problem 1: Synchronous RPCs vs Asynchronous Events**
  - **Synchronous RPCs (`-ok` methods):**
    - when a client sends `queue.declare` (50, 10), it **must block and wait** for the broker's verdict before doing anything else
    - if the queue creation succeeds, the broker replies on the same channel with `queue.declare-ok` (50, 11)
    - if the declaration fails (e.g. invalid arguments), the broker sends `channel.close` or `connection.close` with an error code
    - **convention:** synchronous success replies are systematically assigned **`request_methodId + 1`** (`declare=10 → declare-ok=11`, `bind=20 → bind-ok=21`, `open=10 → open-ok=11`, `tune=30 → tune-ok=31`)
  - **Asynchronous Fire-and-Forget Streaming:**
    - when a client sends `basic.publish` (60, 40), or a worker replies with `basic.ack` (60, 80), stopping to wait for a synchronous reply per message would destroy publishing throughput (reducing it to network ping round-trip times!)
    - so `basic.publish`, `basic.deliver`, `basic.ack`, `basic.nack`, and `basic.reject` **have no `-ok` reply frames**
    - they are streamed pipelined onto the socket without blocking
    - *(durability confirmation is handled asynchronously via Publisher Confirms on Class 85, never by synchronous RPC)*

- **Problem 2: Which methods carry a payload body?**
  - Most methods are pure metadata (e.g. `queue.declare` only needs its arguments, then stops)
  - But four specific methods represent **moving an actual message body across the wire**:
    1. `basic.publish` (Producer $\rightarrow$ Broker: publishing a message)
    2. `basic.deliver` (Broker $\rightarrow$ Consumer: pushing a message to a worker)
    3. `basic.return` (Broker $\rightarrow$ Producer: unroutable message bounced back under `mandatory=true`)
    4. `basic.get-ok` (Broker $\rightarrow$ Consumer: reply to a synchronous pull request)
  - **The 3-frame sequence rule:**
    - the protocol spec hardcodes that whenever one of these 4 methods appears, **the Method frame MUST be immediately followed by a Content Header frame (Type 2), which is then followed by one or more Content Body frames (Type 3)**
    - for all other methods, the Method frame is standalone and complete on its own

Every command's wire ID, argument schema, synchronous/asynchronous nature, and content-carrying expectations are now completely defined.

We have the entire protocol language down to the bit. But right now, we are sitting in front of a raw, closed TCP socket. Both machines know how to talk, but nobody has spoken a word yet.

> *"How do two peers open this conversation from a dead start — what is the exact handshake that verifies the protocol version, authenticates credentials, and agrees on tuning limits before any queues or messages can even be mentioned?"*

---

## 4. How do two peers start a conversation from a dead start?

In §1–§3, we derived the complete wire vocabulary: frames, data types, and method IDs. In §3.2, we even assembled a complete 40-byte `queue.declare` frame. But right now, both machines are sitting in front of a brand new, raw TCP socket on port 5672. Neither machine has spoken. No channel exists. Neither peer knows the other's identity or capabilities.

> *"Can the client immediately fire a `queue.declare` or `basic.publish` frame the moment TCP connects? Why must there be an opening handshake first?"*

### 4.1 The very first bytes — negotiating the protocol itself (The Protocol Header)

The immediate instinct: TCP three-way handshake finishes $\rightarrow$ client immediately sends a Type 1 Method frame (`connection.open` or `queue.declare`).

- **why this crashes immediately:**
  - the server listening on port 5672 is a general-purpose message broker (or a multi-protocol proxy)
  - it **does not know what client just connected**: is it an AMQP 0-9-1 client? an AMQP 1.0 client? an HTTP health check? an SSH scanner?
  - worse, AMQP 0-9-1 frames and AMQP 1.0 frames have **completely incompatible byte layouts** — if the server tries to parse an AMQP 1.0 frame with an AMQP 0-9-1 parser, the frame desynchronizes and crashes
  - **the chicken-and-egg trap:** you cannot send an AMQP frame to negotiate the protocol, because until the server knows the protocol, it cannot parse your frame!
- **the solution — a raw, un-framed 8-byte magic greeting:**
  - the client writes **exactly 8 bytes** directly onto the bare TCP socket — with **zero frame header and zero `0xCE` trailer**:
  ```
  +---+---+---+---+---+---+---+---+
  |'A'|'M'|'Q'|'P'| 0 | 0 | 9 | 1 |
  +---+---+---+---+---+---+---+---+
  ```
  - **Bytes 0–3:** The 4-character ASCII constant `"AMQP"` (`0x41 0x4D 0x51 0x50`)
  - **Byte 4:** Protocol ID constant = `0` (classic AMQP)
  - **Byte 5:** Major version = `0`
  - **Byte 6:** Minor version = `9`
  - **Byte 7:** Revision = `1`
- **the wire byte trace:**
  ```
  41 4D 51 50 00 00 09 01
  └────AMQP──┘ └┘ └┘ └┘ └┘
                │  │  │  revision = 1
                │  │  minor = 9
                │  major = 0
               protocolId = 0
  ```
- **how the server reacts:**
  - **if the server supports 0-9-1:** it sends nothing back yet! It simply switches its internal socket reader to the AMQP 0-9-1 frame parser we derived in §1, and prepares to speak first.
  - **if the server DOES NOT support 0-9-1:** it writes back its own 8-byte header containing the highest version it *does* support (e.g. `AMQP 0 0 8 0`), and immediately closes the TCP socket.
- **The generic 8-byte structure and its variations across AMQP specs:**
  ```
  Bytes:  0   1   2   3    4    5    6    7
          'A' 'M' 'Q' 'P' [Proto] [Maj] [Min] [Rev]
  ```
  | Protocol / Layer | Wire Bytes (Hex) | Byte Breakdown | Meaning |
  |---|---|---|---|
  | **AMQP 0-9-1 (Default / RabbitMQ)** | `41 4D 51 50 00 00 09 01` | `0, 0, 9, 1` | Classic AMQP 0-9-1 (what we are building) |
  | **AMQP 0-9 (Legacy)** | `41 4D 51 50 01 01 00 09` | `1, 1, 0, 9` | AMQP 0-9 spec |
  | **AMQP 0-8 (Historic)** | `41 4D 51 50 01 01 08 00` | `1, 1, 8, 0` | Original 2006 prototype spec |
  | **AMQP 1.0 (Core Transport)** | `41 4D 51 50 00 01 00 00` | `0, 1, 0, 0` | AMQP 1.0 (OASIS standard: Major=1, Minor=0) |
  | **AMQP 1.0 (TLS Security Layer)** | `41 4D 51 50 02 01 00 00` | `2, 1, 0, 0` | Protocol ID `2` = Client requests TLS upgrade before core 1.0 |
  | **AMQP 1.0 (SASL Security Layer)** | `41 4D 51 50 03 01 00 00` | `3, 1, 0, 0` | Protocol ID `3` = Client requests SASL auth handshake before core 1.0 |

Both machines have now agreed on the protocol version down to the byte. The server's 0-9-1 frame engine is active. But who speaks first, and how does the server verify who you are?

> *"Now that both sides speak AMQP 0-9-1, who sends the first real frame — does the client ask to log in, or does the server demand credentials?"*

### 4.2 The first frame and authentication — connection.start and start-ok

The immediate instinct: the client connected, so the client should speak first by sending a login frame (`"my user is Alice, my password is secret"`).

- **why the client speaking first breaks authentication:**
  - how does the client know what authentication mechanism the server even supports?
  - does this broker want a plain password (`PLAIN`)? Kerberos (`GSSAPI`)? an X.509 certificate (`EXTERNAL`)? a custom LDAP token?
  - if the client blindly blasts a plaintext password at a server that requires Kerberos or certificate auth, it leaks credentials into a rejecting socket
- **the solution — the server speaks first (`connection.start`):**
  - the client (Producer and/or Consumer) sends its 8-byte greeting and **silently waits**
  - the server emits the very first AMQP frame on the connection: a Method frame on **Channel 0** (`classId=10, methodId=10`)
  - **what the server announces in `connection.start`:**
    1. `server_properties` (table): metadata about the broker (`product="RabbitMQ"`, `version="3.13"`, cluster capabilities)
    2. `mechanisms` (longstr): space-separated list of accepted auth protocols, e.g. `"PLAIN AMQPLAIN"`
    3. `locales` (longstr): e.g. `"en_US"`
- **the client responds with credentials (`connection.start-ok`):**
  - the client reads the server's offered mechanisms, picks one it supports (typically `"PLAIN"`), and replies on Channel 0 (`classId=10, methodId=11`):
    1. `client_properties` (table): client metadata (`product="pika"`, `platform="Python 3.11"`, desired capabilities)
    2. `mechanism` (shortstr): e.g. `"PLAIN"`
    3. `response` (longstr): the raw credentials encoded per the chosen SASL mechanism's RFC
- **The PLAIN SASL encoding (RFC 4616):**
  - for standard username and password auth, the format is NUL-separated bytes:
  ```
  [0x00] [username bytes] [0x00] [password bytes]
  ```
  - **Example — authenticating with user `"guest"`, password `"guest"`:**
    ```
    00 67 75 65 73 74 00 67 75 65 73 74
    └┘ └───guest────┘ └┘ └───guest────┘
    NUL               NUL
    ```
    - length = 12 bytes; wrapped in `longstr` $\rightarrow$ `00 00 00 0C 00 67 75 65 73 74 00 67 75 65 73 74`
- **why channel 0?**
  - notice that this entire handshake happens on **Channel 0**
  - no virtual channels (`1, 2, ...`) are allowed to exist yet because the connection itself is unauthenticated!

The server verifies the credentials. The client is authenticated. But before we open channels or declare queues, the two machines must settle their operational boundaries.

> *"How do the client and server negotiate buffer limits, frame sizes, and heartbeat intervals so neither machine crashes the other?"*

### 4.3 Negotiating operational limits — connection.tune and tune-ok

Authentication is complete. But the broker server and the client are different machines with different memory capacities.

- **why negotiation is required (the asymmetry of two peers):**
  - if the client decides to open 50,000 parallel channels, the broker might run out of channel tracking RAM
  - if the client sends a single 10 MB frame, it might blow past the broker's OS socket buffer limits
  - if the network cable is pulled silently, both sides will sit on zombie half-open TCP connections forever
- **the solution — the broker proposes limits (`connection.tune`):**
  - the broker sends a Method frame on **Channel 0** (`classId=10, methodId=30`):
    1. `channel_max` (short / 2 bytes): maximum number of channels allowed on this connection (e.g. `2047`)
    2. `frame_max` (long / 4 bytes): maximum byte size of any single frame (e.g. `131072` = 128 KB)
    3. `heartbeat` (short / 2 bytes): recommended heartbeat timeout in seconds (e.g. `60`)
- **the client confirms its limits (`connection.tune-ok`):**
  - the client cannot exceed the broker's proposed limits (it can request smaller, but never larger)
  - the client replies on Channel 0 (`classId=10, methodId=31`) with its agreed numbers:
    - e.g. `channel_max=1000`, `frame_max=131072`, `heartbeat=60`
  - **the binding contract:**
    - from this moment forward, neither peer may send a frame exceeding 128 KB
    - the client will never use a channel ID higher than 1000
    - every 60 seconds of network silence triggers an empty heartbeat frame (Type 8) to prove the socket is alive

Operational boundaries are now locked. But an enterprise broker hosts many isolated environments (e.g. `development`, `staging`, `production`) and multiple tenant systems on the same physical server.

> *"How does the client specify which isolated environment / tenant namespace (virtual host) it wants to work in — and how does the connection finally transition to 'ready'?"*

### 4.4 Isolating environments and opening the connection — connection.open and open-ok

Credentials are authenticated and limits are tuned. But a single message broker server is rarely used by only one application or one environment.

- **why global names cause collisions:**
  - if Team Payments names their queue `"orders"`, and Team Logistics also names their queue `"orders"` on the same broker, they will steal each other's messages
  - running separate physical brokers for `development`, `staging`, and `production` (or for different clients) is expensive and operationally wasteful
- **the solution — Virtual Hosts (`vhost`):**
  - a **vhost** is a completely isolated logical namespace inside the broker (like an independent database inside PostgreSQL, or a virtual host in Apache/Nginx)
  - every queue, exchange, and binding lives inside exactly one vhost
  - a queue named `"orders"` in vhost `/payments` and a queue named `"orders"` in vhost `/logistics` have zero connection to each other
- **the client requests its namespace (`connection.open`):**
  - the client sends a Method frame on **Channel 0** (`classId=10, methodId=40`):
    1. `virtual_host`: a `shortstr` naming the namespace (default is `"/"`, or custom like `"/production"`)
    2. `capabilities`: reserved `shortstr` (send `""`)
    3. `insist`: reserved `bit` (send `0`)
  - **Example — requesting the default vhost `"/"`:**
    ```
    01 2F
    └┘ └┘
    len "/"
    ```
- **the broker confirms readiness (`connection.open-ok`):**
  - the broker checks user permissions for that vhost:
    - if the user has access $\rightarrow$ broker replies on Channel 0 with `connection.open-ok` (`classId=10, methodId=41`)
    - if unauthorized or vhost does not exist $\rightarrow$ broker rejects and closes connection
- **the milestone: The Connection is now OPEN!**
  - the entire connection handshake on **Channel 0** is complete!
  - `protocol-header → connection.start → start-ok → tune → tune-ok → open → open-ok`
  - the physical TCP pipe is officially an authenticated, tuned, and scoped AMQP connection

The connection is open! But Channel 0 is reserved for connection-level management. We cannot declare queues or publish messages on Channel 0.

> *"How do we open an actual working virtual channel (e.g. Channel 1) — and what is the exact wire handshake to activate it?"*

### 4.5 Activating virtual lanes — channel.open and open-ok

With the physical TCP connection open and scoped to a vhost, the client can now spin up independent virtual lanes for actual work.

- **how channels are opened:**
  - the client simply picks an unused channel integer (e.g. `1`, up to the negotiated `channel_max`)
  - the client sends a Method frame using that target channel number:
    - **Header:** `frameType=1`, **`channelNumber=1`**, `payloadSize=...`
    - **Payload:** `classId=20` (Channel), `methodId=10` (`open`), `outOfBand` (reserved `shortstr`, send `""`)
- **the broker confirms channel activation (`channel.open-ok`):**
  - the broker initializes internal state machine trackers for Channel 1
  - replies on **Channel 1** with `classId=20, methodId=11` (`open-ok`)
- **the channel is now active:**
  - Channel 1 can now send commands, publish messages, declare queues, and consume tasks
  - opening another channel (e.g. Channel 2 for a background thread) follows the exact same pattern independently on the same TCP socket
  - if Channel 2 crashes due to an error, Channel 1 continues operating unaffected!

Both the connection and Channel 1 are active. Now, a publisher has a message to send. But as we proved in our architectural derivation, publishers never publish directly to queues — they publish to an abstract routing entity.

> *"How do we create an Exchange, how many routing types exist, and how do their exact mathematical matching rules decide where a message lands?"*

---

## 5. Where does the message go — exchanges, queues, bindings, and routing rules

We now have an active, authenticated connection and Channel 1 is ready. In our first-principles derivation in Doubt 3, we proved that publishing directly to a physical queue URL breaks as soon as we need fan-out, content-based routing, or consumer migration. The publisher emits to an abstract **Exchange**, which routes messages into **Queues** through **Bindings**. The first question in building this topology:

> *"How do we create an Exchange, and if an exchange holds zero messages, where do messages actually wait for consumers?"*

### 5.1 Declaring an Exchange — the entry point for publishers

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

The exchange is registered, but it has zero storage capacity. If a message arrived right now, it would be instantly dropped.

> *"Where do messages actually sit waiting for consumers, what are their durability and lifecycle rules, and how do we create them?"*

### 5.2 Declaring a Queue — the storage buffers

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
- **Cleaning up (`purge` vs `delete`):**
  - **`queue.purge` (50, 30):** empties all messages out of the queue, but leaves the queue and its connected workers intact
  - **`queue.delete` (50, 40):** completely erases the queue from disk, severs bindings, and detaches consumers

We now have an Exchange (`orders`) and a Queue (`email_tasks`). But they sit inside the broker completely disconnected from each other.

> *"How do we physically attach a Queue to an Exchange so messages can flow between them?"*

### 5.3 Wiring Exchange to Queue — queue.bind

Having an exchange and a queue does nothing until a **binding** rule connects them together.

- **The Binding Call (`queue.bind` — 50, 20):**
  - the client calls `queue.bind` on Channel 1:
    - `queue` (shortstr): `"email_tasks"`
    - `exchange` (shortstr): `"orders"`
    - `routing_key` (shortstr): `"orders.critical"` (the pattern or filter to attach to this link)
    - `arguments` (table): metadata filter headers (if using a headers exchange), or empty
- **The Broker confirms (`queue.bind-ok` — 50, 21):**
  - the broker attaches the queue to the exchange's internal routing table
- **Exchange-to-Exchange Bindings (`exchange.bind` — 40, 30):**
  - an exchange can also bind to another exchange, allowing hierarchical routing pipelines
  - `exchange.bind(destination="logging_exchange", source="orders", routing_key="#")`
- **The pipeline is physically wired.** But how does the Exchange evaluate incoming messages against the bindings attached to it?

> *"Now that multiple queues are wired to an exchange with different binding keys, what are the exact mathematical algorithms the exchange uses to decide which bound queues receive a copy?"*

### 5.4 The Mechanism of Routing — how a message moves from Exchange to Queue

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
  - if **zero** bindings match:
    - the exchange has nowhere to put the message; the message is **instantly dropped into the void** (or bounced back via `basic.return` if `mandatory=true`)

Now that we see the physical mechanism — evaluating a message against a list of binding pointers — what are the exact rules that decide whether a binding returns `true` or `false`?

- **Where `type` comes from:** it is the immutable routing algorithm assigned to the exchange when it was declared in §5.1 (`exchange.declare(..., type=...)`), dictating which of the 4 matching rules below evaluates its bindings.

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

### 5.5 The Durability Matrix and On-Disk Recovery Sequence

Doubt 2 proved that in-memory queues vanish on server restarts. In AMQP, survival is not a single global toggle — it requires **three distinct layers cooperating together**:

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
     - the recovery engine treats the delivery lease as expired: the unacknowledged message is restored to the head of the queue, flagged with `redelivered=True`, ready to be dispatched to the next worker upon reconnection!

The recovery sequence guarantees that durable state resumes seamlessly after a reboot. But operational reality brings up two final questions before we stream messages:
1. Does every simple app really have to declare custom exchanges and bindings just to send a message?
2. What happens when a buggy message causes workers to crash repeatedly, or a queue fills beyond capacity?

> *"Does every single message require creating custom exchanges and bindings — and what built-in mechanisms protect queues from poison-message death spirals?"*

### 5.6 The Default Exchange and the Dead Letter Lifecycle

Before we leave topology to stream messages, two vital operational mechanisms must be in place:

- **1. The Default Exchange (Publishing without creating an exchange):**
  - the broker automatically provides a built-in pre-declared direct exchange named **`""` (the empty string)**
  - **the magic routing rule:** every time any queue is declared, the broker **implicitly binds that queue to `""` with a `routing_key` equal to the queue's name**!
  - publishing to `exchange=""` with `routing_key="email_tasks"` drops the message straight into queue `"email_tasks"` with zero custom routing boilerplate

- **2. The Queue Operational Controls (`x-arguments`):**
  - queues are not infinite RAM pits; they are configured using the 8th parameter (`arguments` table) from §2.5:
    - **`x-message-ttl` (int ms):** per-queue expiration time; messages older than this are dropped or dead-lettered
    - **`x-max-length` / `x-max-length-bytes` (int):** capacity caps to protect broker RAM
    - **`x-overflow` (string):** what happens when the cap is hit:
      - `drop-head` (default): discard the oldest message to make room
      - `reject-publish`: refuse the incoming message from the publisher
    - **`x-max-priority` (int 1–10):** turns the queue into a priority queue

- **3. The Problem of Poison Messages (How the Dead Letter Exchange was born):**
  - suppose a bug causes a publisher to emit corrupted JSON into the `email_tasks` queue
  - Worker 1 receives it $
ightarrow$ crashes with a parsing exception $
ightarrow$ unacknowledged message returns to queue head
  - Worker 2 receives it $
ightarrow$ crashes $
ightarrow$ returns to queue head
  - **the death spiral:** the entire worker fleet burns 100% CPU crashing on this single bad message, while thousands of healthy emails back up behind it
  - **the naive instinct:** just discard/delete the message when a worker gives up
    - *why this fails:* silent data loss! Was it an important financial transaction? Engineers need to inspect the failure, fix the bug, and replay the message
  - **the architectural realization — reuse the Exchange:**
    - where do messages get routed in AMQP? **To an Exchange!**
    - we do not need to invent a brand new "error storage engine" or special quarantine file
    - the queue itself can simply act as an internal publisher: the moment a message fails permanently, **route it to a designated secondary exchange — a Dead Letter Exchange (DLX)**!
    - *Why this is brilliant:* because it lands in a regular exchange, all our routing tools from §5.4 apply to errors: you can bind an `alerts_queue` to notify on-call, an `audit_queue` to write to S3, or a `retry_queue` with a 10-minute TTL!

- **Configuring the DLX Lifecycle (`x-arguments`):**
  - configured via queue parameter `x-dead-letter-exchange = "my_dlx"` (and optional `x-dead-letter-routing-key`):
    - **when does a message get dead-lettered?**
      1. a worker negatively acknowledges it with `basic.nack(requeue=False)` or `basic.reject(requeue=False)`
      2. the message's TTL (`x-message-ttl`) expires while waiting in line
      3. the queue hits its max length limit (`x-max-length`) under `x-overflow = "reject-publish-dlx"`
    - **what happens:** the broker strips the message from the main queue and publishes it to the named DLX, preserving the error in an isolated quarantine queue without blocking the queue head

The entire storage and routing infrastructure is now bulletproof: exchanges are declared, queues are bounded and protected by DLX lifecycles, and durability is locked down.

Now, a publisher is finally ready to place an actual message onto the wire.

> *"How does the publisher actually stream a message — how is `basic.publish` combined with content headers and body chunks on the wire, and what happens if a message matches zero queues?"*

---

## 6. How does the publisher actually stream a message onto the wire?

The routing topology is fully built: exchanges exist, queues exist, bindings connect them, durability is locked down. \
A producer is finally holding an actual business message — a 400-byte payload, a content type, maybe a TTL — and must put it on the wire. \
The first question in actually sending it:

> *"`basic.publish` only carries an exchange name and a routing key (per §3.3's content-bearing-method rule) — where do the message's metadata (content type, priority, TTL) and the actual body bytes go, and how does the publisher know if the message landed nowhere?"*

### 6.1 The 3-frame sequence — method, content header, body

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

### 6.2 The bounce-back — basic.return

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

## 7. How does a consumer receive a message and tell the broker it's done?

A message is sitting in a durable queue. A worker process wants it. \
We derived in Doubt 3 that pull-based polling wastes CPU and adds latency — so the broker must *push* messages to consumers the moment they're ready. \
The first question in building this:

> *"How does a worker register itself as a listener on a queue — and once registered, what does the broker's unsolicited push frame actually look like?"*

### 7.1 Registering interest — basic.consume and basic.deliver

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

### 7.2 Settling the delivery — basic.ack, basic.nack, basic.reject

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

### 7.3 Flow control — basic.qos (prefetch)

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

## 8. How does the publisher know it actually worked?

We proved in §5.3 that true durability requires three cooperating layers (durable exchange + durable queue + persistent message). \
But knowing the *flags* are set is not the same as knowing a *specific message* actually made it to disk. \
`basic.publish` is asynchronous — fire and forget, by design (§3.3). \
The first question in closing this gap:

> *"Without a reply frame, how can the publisher ever distinguish 'the broker durably stored message #41' from 'message #41 vanished into the void'?"*

### 8.1 Publisher confirms — an asynchronous acknowledgement channel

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

### 8.2 Delivery guarantees — what the protocol gives you, and what you still owe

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

## 9. Errata, RabbitMQ deviations, and gotchas

### 9.1 The RabbitMQ errata list, condensed

RabbitMQ's [AMQP 0-9-1 Errata](https://www.rabbitmq.com/amqp-0-9-1-errata) has 30 numbered entries. All 30, with the interpretation that matters for an implementer:

| # | Topic | RabbitMQ's interpretation |
|---|---|---|
| 1 | "consumer" is used loosely | Means "client" generally, and specifically the triple {connection, channel, consumer-tag} in `basic.consume`. |
| 2 | `basic.recover` with `requeue=false` | Underspecified for `basic.get` deliveries and cancelled consumers; RabbitMQ does not redeliver `get` messages and does not check whether a consumer was cancelled. |
| 3 | **Field types** | The 0-9-1 tag list conflicts with the Qpid/Rabbit one; **RabbitMQ uses the Qpid/Rabbit tags** (`s`=int16, `l`=signed 64, `x`=byte array, `S`=string) and treats decimals as **signed**. |
| 4 | `field-array` | Its 4-byte length is the **total byte length of the encoded values**, like a table. |
| 5 | Exclusive/auto-delete deletion timing | RabbitMQ deletes auto-delete queues **synchronously** on `basic.cancel`, channel close and connection close; exclusive queues synchronously on channel/connection close. An auto-delete queue is not deleted if it never had a consumer, or if its consumer crashed without `basic.cancel`. |
| 6 | Equivalence / pre-existence error code | RabbitMQ raises **406 precondition-failed**. The spec's separate "connection error `not-allowed` on type mismatch" is redundant and should be removed. |
| 7 | Exclusive rule coverage | RabbitMQ extends exclusivity to `queue.declare` (incl. passive), `queue.bind`, `queue.unbind`, `queue.purge`, `queue.delete`, `basic.consume`, `basic.get`. |
| 8 | Which error wins | Exclusivity is checked **first** — you get 405 resource-locked even if there are other problems. |
| 9 | `passive` + `no-wait` | RabbitMQ ignores the spec sentence that says such a declare "has no effect": a passive declare of a missing/foreign entity still raises a channel exception. |
| 10 | `channel-max`/`frame-max` = 0 | A server sending 0 means no limit; RabbitMQ treats **any** value in `tune-ok` as valid for `channel-max`, and enforces an upper bound for `frame-max` only when it advertised one. |
| 11 | `frame-max` vs method/header frames | `frame-max` is specified as a total frame size limit, but methods and content headers cannot be split; **RabbitMQ ignores `frame-max` for them**. |
| 12 | Heartbeat format | The grammar's heartbeat doesn't fit the frame format; RabbitMQ/Qpid/OpenAMQ all send the **8-byte general frame** (`08`, channel 0, payload size 0, `CE`). |
| 13 | Heartbeat monitoring start | The spec says the client monitors after `connection.open`, but the client *sends* `open`. |
| 14 | Default exchange | RabbitMQ prevents **all** access except publishing: no declare, bind, unbind, delete, and no exchange-to-exchange binding with it. |
| 15 | EBNF | `8*OCTET` means "at least 8" in their grammar notation; the intent was "8 OCTET". |
| 16 | Strings vs bytes | The spec is confused about UTF-8 vs raw octets. RabbitMQ validates UTF-8 on `shortstr` and raises a frame error otherwise. |
| 17 | **Missing 312 `no-route`** | The 0-9-1 spec forgot to define it; RabbitMQ sends 312 with `basic.return` for unroutable `mandatory` messages. |
| 18 | 502 "channel exception" | The spec's wording for an unnamed queue is wrong: it is a **connection** exception. |
| 19 | auto-delete vs exclusive | The spec's "deletes any auto-delete owned by that connection" should say "exclusive queues". |
| 20 | Durability of `amq.*` | Undefined in the spec; RabbitMQ declares them durable (Qpid Java declares them transient, which breaks interop). |
| 21 | `basic.reject` with unknown tag | Undefined; RabbitMQ raises precondition-failed, like `basic.ack`. |
| 22 | "Invalid heartbeat" | Identifying a frame as a heartbeat and invalid at once is incoherent. |
| 23 | Required `server-properties.host` | RabbitMQ does **not** supply `host` (information leak). |
| 24 | `no-wait` on synchronous commands | Missing on `queue.unbind`, `basic.qos`, `basic.recover`, `tx.select`, `tx.commit`, `tx.rollback` — "`queue.unbind` is the most glaring departure". |
| 25 | auto-delete exchanges | Deprecated in 0-9-1; **RabbitMQ supports them** (un-deprecated). |
| 26 | internal exchanges | Deprecated in 0-9-1; **RabbitMQ supports them** (un-deprecated). |
| 27 | basic content field comments | The spec's comments talk about "queues that implement persistence/priorities" — misleading; `delivery-mode` controls survival, `priority` can be used at any stage. |
| 28 | `basic.recover` synchronicity | Not marked `synchronous="1"` in the XML even though it is the synchronous sibling of `basic.recover-async`. |
| 29 | **Heartbeat frame type** | PDF says **4**, XML says **8**. RabbitMQ uses **8**. |
| 30 | durable + exclusive | Undefined; RabbitMQ treats it as an **exclusive transient** queue. |

---

### 9.2 RabbitMQ extensions on top of 0-9-1

Additions in the [extended XML](https://www.rabbitmq.com/resources/specs/amqp0-9-1.extended.xml) and [extensions page](https://www.rabbitmq.com/docs/extensions):

| Extension | Wire surface | Client capability to advertise |
|---|---|---|
| Publisher confirms | class 85 `confirm.select`/`select-ok`; broker sends `basic.ack`/`basic.nack` | `publisher_confirms` |
| `basic.nack` (batch negative ack) | `basic.nack` = 60 / 120 | `basic.nack` |
| Exchange-to-exchange bindings | `exchange.bind` 40/30, `bind-ok` 40/31, `unbind` 40/40, `unbind-ok` 40/**51** | `exchange_exchange_bindings` |
| Consumer cancel notification | broker sends `basic.cancel` (60/30) | `consumer_cancel_notify` |
| Consumer priorities | `basic.consume` argument `x-priority` | `consumer_priorities` |
| Per-consumer QoS | `basic.qos` prefetch applies per consumer | `per_consumer_qos` |
| Blocked connection notifications | `connection.blocked` 10/60, `connection.unblocked` 10/61 | `connection.blocked` |
| Credential rotation | `connection.update-secret` 10/70, `update-secret-ok` 10/71 | — (RabbitMQ extension for OAuth tokens) |
| Authentication failure notification | server sends `connection.close` 403 on login failure instead of dropping | `authentication_failure_close` |
| Direct reply-to | pseudo-queue `amq.rabbitmq.reply-to` | `direct_reply_to` |
| Alternate exchanges | `exchange.declare` argument `alternate-exchange` | — |
| Sender-selected distribution | `basic.publish` `CC`/`BCC` header lists | — |
| Per-queue / per-message TTL | `x-message-ttl`, message `expiration` property | — |
| Dead-letter exchanges | `x-dead-letter-exchange`, `x-dead-letter-routing-key` | — |
| Queue length limits | `x-max-length`, `x-max-length-bytes`, `x-overflow` | — |
| Priority queues | `x-max-priority` | — |
| Single active consumer | `x-single-active-consumer` | — |
| Validated `user-id` | content property `user-id` checked against the login | — |
| Newer stream extensions | `basic.credit` 60/200, `credit-ok` 60/201, `credit-drained` 60/202 | — |

Not extensions, but RabbitMQ **un-deprecations**: `exchange.declare.auto-delete`, `exchange.declare.internal`, and `access.request` implemented as a no-op for old clients.

---

### 9.3 RabbitMQ defaults worth knowing

From [docs: limits](https://www.rabbitmq.com/docs/limits), [docs: heartbeats](https://www.rabbitmq.com/docs/heartbeats), [docs: networking](https://www.rabbitmq.com/docs/networking), and the `rabbit.schema`/`rabbit_framing.hrl` sources:

| Setting | Default | Notes |
|---|---|---|
| AMQP 0-9-1 / 1.0 port | 5672 | all interfaces |
| AMQPS port | 5671 | when TLS is configured |
| Default virtual host | `/` | |
| `frame_max` (offered in `tune`) | 131072 (128 KiB) | "should not be changed" |
| `initial_frame_max` (before tuning) | 8192 | |
| Minimum negotiable `frame_max` | 8192 | spec's `frame-min-size` constant is 4096 |
| `heartbeat` (offered in `tune`) | 60 s | send every 30 s; dead after 2 misses |
| `max_channels_per_connection` | 2047 (docs) | config schema notes 0 = no limit |
| `handshake_timeout` | 10000 ms | |
| `ssl_handshake_timeout` | 5000 ms | |
| AMQP 1.0 `session_max_per_connection` | 64 | |
| AMQP 1.0 `link_max_per_session` | 256 | |
| queue/exchange names, routing keys, consumer tags | 255 bytes | shortstr limits |
| auth mechanisms built in | `PLAIN`, `AMQPLAIN`, `ANONYMOUS` (enabled by default), `RABBIT-CR-DEMO` (off), `EXTERNAL` (plugin) | |
| `frame-end` | 206 (`0xCE`) | |
| `FRAME_MIN_SIZE` constant | 8192 | `rabbit_framing.hrl` |
| `EMPTY_FRAME_SIZE` | 8 | asserted at startup |

---

### 9.4 Implementation pitfalls, in the order you will hit them

1. **Frame-end.** Write `0xCE`, read it, validate it, and remember it is **not** in `payloadSize`.
2. **Heartbeat frame type is 8**, not 4. The PDF's type list is wrong; the XML and RabbitMQ use 8.
3. **Bit packing is LSB-first** for method arguments; **property flags are MSB-first with bit 15 as the first property and bit 0 as the continuation flag.** Two helpers, two orders.
4. **Field-table tag `s` is int16** (RabbitMQ/Qpid) even though the 0-9-1 grammar calls it a short string. `S` is the string. `l` is signed. `V` has no bytes. `x` is a byte array.
5. **Channel number 0** is only for connection-class frames and heartbeats. Content frames on channel 0 → 504.
6. **Content assembly is per channel and non-overlappable**: method → exactly one header → body frames until `bodySizeBytes`. A method frame on the same channel aborts it; mixed classes → 501; missing/extra body → 505.
7. **The content header's `contentClassId` must equal the method's classId** — mismatch is a **connection** error 501.
8. **The content header's `weight` must be 0.**
9. **`frame-max` bounds total frame size**, so the body payload is `frameMaximum - 8`; method and header frames are exempt in RabbitMQ.
10. **`basic.publish` has no reply.** Errors come as `channel.close` / `connection.close`. Do not wait for an ack unless the channel is in confirm mode.
11. **`immediate=true` closes the connection with 540 on RabbitMQ.** So does `channel.flow{active=false}` and `basic.qos{prefetch_size != 0}`.
12. **`prefetch_size` must be 0**; **`prefetch_count` is per consumer in RabbitMQ** (not per channel as the spec says); `basic.qos{global=true}` is deprecated and silently downgraded to `global=false` when not permitted.
13. **Delivery tags are per channel, broker-assigned, never 0, strictly increasing.** Client `0` only with `multiple=true` ("all so far"). Acks on the wrong channel → 406.
14. **Unknown/duplicate delivery tag → 406**, and the channel dies. Never silently ignore.
15. **Exchange `unbind-ok` is 40/51.** Do not correct it.
16. **Unroutable `mandatory` publish** → `basic.return` with code 312 **and then** the confirm ack; `basic.return` carries content.
17. **`exchange.bind`/`unbind` are extensions** — do not send them unless the server advertises `exchange_exchange_bindings`.
18. **`no-local` is ignored by RabbitMQ.** Do not build behaviour on it.
19. **`redeliveredFlag` is advisory.** Handle duplicates; the protocol cannot give you exactly-once.
20. **`queue.unbind` has no `no-wait`** and always gets an `unbind-ok`; `queue.declare` with an empty name declares a server-named queue, but an empty `queue` in *other* methods means "last queue declared on this channel".
21. **Negotiation is asymmetric and 0 is special**: client may not send 0 when the server sent non-zero; frame_max must be ≥ 8192 or 0; > server's limit is a 530 close.
22. **UTF-8**: shortstr is UTF-8 and RabbitMQ rejects invalid UTF-8 with a frame error. `user-id` is checked against the authenticated user.
23. **Back-pressure**: RabbitMQ's flow control is TCP back-pressure plus `connection.blocked`; it does **not** send `channel.flow`. If you read slowly, expect TCP-level pressure rather than protocol notices.
24. **Cleanup on close**: requeue unacked deliveries with `redelivered=true`, delete exclusive queues, delete auto-delete resources, cancel consumers.
25. **AMQP 1.0 is not 0-9-1 with different numbers**: no frame-end, `SIZE`-driven framing, timestamps in milliseconds, performatives instead of class/method IDs, credit instead of prefetch, and RabbitMQ insists on SASL (`AMQP\x03\x01\x00\x00`).

---

## 10. The other protocol — AMQP 1.0

Everything below is from the OASIS AMQP 1.0 specification parts (`amqp-core-*-v1.0-os.xml`), cited by part. Do not try to reuse your 0-9-1 codec: the framing is different, the type system is different, the method model is different, and there are **no exchange/queue/binding methods**.

### What is fundamentally new in AMQP 1.0 (vs. what we built in §1–§8)

If you read the AMQP 0-9-1 protocol we just derived, you built a system intimately tied to a **Broker** architecture (Exchanges, Queues, Bindings, Publisher Confirms). AMQP 1.0 is an entirely different protocol (standardized by OASIS, backed by Microsoft, Red Hat, Apache Qpid) with a completely different philosophy:

| Architectural Dimension | What we derived in §1–§8 (AMQP 0-9-1) | What is completely new in AMQP 1.0 |
|---|---|---|
| **Topology & Entities** | Broker-centric: hardcodes **Exchanges, Queues, Bindings** directly in the protocol wire methods (`queue.declare`, `exchange.bind`). | Peer-to-peer transport: **Zero concept of exchanges or queues in the wire protocol**. A node connects to an abstract `address` via unidirectional **Links**. A broker is just one kind of peer. |
| **Connection Hierarchy** | **Connection $\rightarrow$ Channels** (channels are independent virtual lanes). | **Connection $\rightarrow$ Sessions $\rightarrow$ Links** (a 3-tier hierarchy: bidirectional Sessions group multiple unidirectional Links). |
| **Framing** | Fixed 7-byte header (`type`, `channel`, `length`), trailing sentinel `0xCE`. | 8-byte header (`SIZE`, `DOFF`, `TYPE`, `channel`), **No trailing `0xCE` sentinel** (size is strictly authoritative). |
| **Command Architecture** | Two-level numeric RPCs (`classId` + `methodId`) with hardcoded positional schemas. | **Performatives**: composite structured records described by numeric 64-bit descriptor codes (e.g. `@open`, `@begin`, `@attach`, `@transfer`, `@flow`, `@disposition`). |
| **Flow Control** | **Consumer Prefetch (`basic.qos`)**: broker unilaterally pushes up to $N$ unacked messages. | **Link-Credit Flow Control (`@flow`)**: receiver explicitly grants numeric "credits" to the sender link; sender can only emit while credit $> 0$. |
| **Message Settlement** | Imperative ack/nack (`basic.ack`, `basic.nack`) tied to monotonic channel delivery tags. | **Stateful Link Settlement (`@disposition`)**: fine-grained outcomes: `accepted`, `rejected`, `released`, `modified`. Can be pre-settled (fire-and-forget) or unsettled. |
| **Type Encoding** | Ad-hoc primitives (`shortstr`, `octet`, `long`, `field-table` with ASCII tags). | **Uniform Type System**: every value carries a format-code byte describing width, signedness, and category (primitive vs compound lists/maps). |

---
### 10.1 Model: connection, session, link

- **connection** — a TCP/TLS connection, with a *container-id*, frame-size and channel limits, idle timeout, capabilities.
- **channel** — inside a connection, AMQP 1.0 multiplexes **unidirectional channels**, mapped in two directions. A **session** is the bidirectional conversation formed by a pair of channels (an incoming and an outgoing). `begin` announces "this session lives on this outgoing channel"; `remote-channel` tells the peer which of its incoming channels to pair it with. "It is RECOMMENDED that implementations always assign the lowest available unused channel number."
- **session** — "a bidirectional sequential conversation between two containers that provides a grouping for related links." Sessions provide a shared delivery sequence across their links, so multiple links can be acknowledged together; sessions also have windows.
- **link** — a **unidirectional** message flow, from a **sender** link endpoint to a **receiver** link endpoint, attached to one session by a `handle`. A link carries a `name`, `role` (`sender`/`receiver`), `source` and `target` (each optionally a *terminus* with an address and durability/expiry policies).
- **No exchange/queue objects.** Messages are addressed by the `target.address` / `source.address` of the terminus (and the message's `properties.to`). RabbitMQ maps those addresses to its own exchanges and queues; ActiveMQ Artemis maps them to its destinations and auto-creates queues.
- **Settlement** exists at the link level: a delivery is *settled* when both sides agree about its outcome, either pre-settled (fire-and-forget) or unsettled until a `disposition` arrives.

So: 0-9-1's **channel** is a multiplexing lane you address methods on; 1.0's **link** is a typed, unidirectional, credit-controlled message pipe. `basic.publish` to an exchange ≈ `transfer` on a sender link whose target is an address. `basic.consume` ≈ attaching a receiver link to a source address.

---

### 10.2 Headers and frames

**Protocol-header negotiation** is the same shape as 0-9-1, with different ids (transport §2.2, security §5.2/5.3):

| Layer | Header bytes |
|---|---|
| AMQP (bare) | `AMQP` `0x00` `0x01` `0x00` `0x00` |
| TLS security layer | `AMQP` `0x02` `0x01` `0x00` `0x00` |
| SASL security layer | `AMQP` `0x03` `0x01` `0x00` `0x00` |

- The TCP client MUST send its header immediately; the server may wait for it. On mismatch or unsupported version, the server sends a header with a supported version and closes.
- **RabbitMQ requires the SASL layer for AMQP 1.0** and rejects `AMQP\x00\x01\x00\x00` (it answers with the SASL header and closes); AMQP 1.0 connections to RabbitMQ therefore start with `AMQP\x03\x01\x00\x00` and a SASL exchange.

**Frame layout** (transport §2.3). There is no frame-end octet — the size field is authoritative:

```
 0        4       5       6       8                    4*DOFF              SIZE
+--------+-------+-------+-------+--------------------+-------------------+
|  SIZE  | DOFF  | TYPE  |  channel (AMQP frames)   | extended header   | frame body … |
+--------+-------+-------+-------+--------------------+-------------------+
  u32      u8      u8      u16 (AMQP frames only)      (DOFF*4 - 8) bytes  (SIZE - DOFF*4)
```

- **SIZE** — total frame size in octets (header + extended header + body). A frame with `SIZE < 8` is malformed.
- **DOFF** — data offset, a count of **4-byte words** to the start of the body; minimum 2 (8 bytes). `DOFF*4 - 8` gives the extended-header length, which is "IGNORED" for AMQP frames.
- **TYPE** — `0x00` = AMQP frame, `0x01` = SASL frame.
- **Bytes 6-7** of an AMQP frame are the **channel** (u16). So an AMQP 1.0 frame header is the first 8 bytes: `SIZE` + `DOFF` + `TYPE` + `channel`.
- **Body** = a **performative** (a described type, §10.3) followed by an opaque payload (for `transfer`, the message bytes).
- **Empty frames** (header only, no body) are the AMQP 1.0 "heartbeat": "an AMQP frame with no body MAY be used to generate artificial traffic as needed to satisfy any negotiated idle timeout interval." Send them on channel 0 unless a channel number is already negotiated. They must only be sent after `open` and must not be sent after `close`.

---

### 10.3 Performatives

Performatives are AMQP 1.0's methods. Each is a **composite type** identified by a **descriptor** `0x00:0x00NNNN`. Field lists (in order, with mandatory ones marked ✱):

| Performative | Descriptor | Fields |
|---|---|---|
| `open` | `0x10` | container-id ✱, hostname, max-frame-size (default 4294967295), channel-max (default 65535), idle-time-out, outgoing-locales, incoming-locales, offered-capabilities, desired-capabilities, properties |
| `begin` | `0x11` | remote-channel, next-outgoing-id ✱, incoming-window ✱, outgoing-window ✱, handle-max (default 4294967295), offered-capabilities, desired-capabilities, properties |
| `attach` | `0x12` | name ✱, handle ✱, role ✱, snd-settle-mode, rcv-settle-mode, source, target, unsettled, incomplete-unsettled, initial-delivery-count, max-message-size, offered-capabilities, desired-capabilities, properties |
| `flow` | `0x13` | next-incoming-id, incoming-window ✱, next-outgoing-id ✱, outgoing-window ✱, handle, delivery-count, link-credit, available, drain, echo, properties |
| `transfer` | `0x14` | handle ✱, delivery-id, delivery-tag, message-format, settled, more, rcv-settle-mode, state, resume, aborted, batchable |
| `disposition` | `0x15` | role ✱, first ✱, last, settled, state, batchable |
| `detach` | `0x16` | handle ✱, closed, error |
| `end` | `0x17` | error |
| `close` | `0x18` | error |

SASL frames (descriptor `0x40`-`0x44`): `sasl-mechanisms` (0x40, field `sasl-server-mechanisms` ✱), `sasl-init` (0x41, fields `mechanism` ✱, `initial-response`, `hostname`), `sasl-challenge` (0x42, `challenge`), `sasl-response` (0x43, `response`), `sasl-outcome` (0x44, `code` ✱, `additional-data`).

Supporting composite types: `error` (0x1d: condition ✱, description, info); `source` (0x28) / `target` (0x29) with `address`, `durable`, `expiry-policy`, `timeout`, `dynamic`, `dynamic-node-properties`, `distribution-mode`, `filter`, `default-outcome`, `outcomes`, `capabilities`; `accepted` (0x24), `rejected` (0x25), `released` (0x26), `modified` (0x27), `received` (0x23).

Field notes:

- `open.hostname` is the **virtual host** in broker mappings (RabbitMQ routes by `hostname` for vhost selection).
- `open.channel-max` default `65535` is a *maximum channel number*, `max-frame-size` default `4294967295` (u32 max).
- `attach.source` / `attach.target` are the addresses; `attach.role` is `sender` or `receiver`. The sender carries `initial-delivery-count` (its starting `delivery-count` sequence number).
- `transfer.more` = "the message has more content" — a transfer may carry the message in multiple frames, and the final one has `more=false`.
- `disposition` acknowledges a **range** of deliveries: `first` .. `last` inclusive (inclusive of both), with `state` set to an outcome. `role` is the role of the *sender* of the disposition.
- `flow.echo` = "request state from partner"; `flow.drain` = "drain mode: I want no more credit".

**Connection, session and link handshake:**

```
TCP connect
  -> protocol header (AMQP 1.0 or 0x03 for SASL)
  [SASL exchange if using 0x03: sasl-mechanisms / sasl-init / sasl-outcome]
  C: open           S: open
  C: begin(channel 0)   S: begin(remote-channel=0)
  C: attach(handle 0, role=sender,   target={address:"/queue/q"})
  S: attach(handle 0, role=receiver, source={address:"/queue/q"})
  C: transfer(...)  /  S: disposition(...)
  C: detach         ...  C: end  ...  C: close
```

The spec also prints an explicit **connection state table** (`START`, `HDR_RCVD`, `HDR_SENT`, `HDR_EXCH`, `OPEN_PIPE`, `OPEN_SENT`, `OPEN_RCVD`, `CLOSE_PIPE`, `CLOSE_RCVD`, `CLOSE_SENT`, `DISCARDING`, `END`) with legal sends/receives per state — worth copying if you implement 1.0 for real.

---

### 10.4 Message format and sections

A message is a sequence of **sections**, each a described type in the AMQP type system. Order is fixed:

```
header | delivery-annotations | message-annotations | properties | application-properties | data/amqp-sequence/amqp-value | footer
```

"An *annotated message* consists of the bare message plus sections for annotation at the front and back." The **bare message** (properties + application properties + body) is **immutable** inside the AMQP network — intermediaries must not change it.

| Section | Descriptor | Multiplicity | Content |
|---|---|---|---|
| `header` | `0x70` | 0..1 | `durable`, `priority`, `ttl`, `first-acquirer`, `delivery-count` |
| `delivery-annotations` | `0x71` | 0..1 | map; annotations added by the delivery path, "can be modified by any node along the delivery path" |
| `message-annotations` | `0x72` | 0..1 | map; annotations added by infrastructure (immutable legally) |
| `properties` | `0x73` | 0..1 | `message-id`, `user-id`, `to`, `subject`, `reply-to`, `correlation-id`, `content-type`, `content-encoding`, `absolute-expiry-time`, `creation-time`, `group-id`, `group-sequence`, `reply-to-group-id` |
| `application-properties` | `0x74` | 0..1 | map of string→simple types; the user's headers |
| `data` | `0x75` | 0..n | opaque binary |
| `amqp-sequence` | `0x76` | 0..n | list of values |
| `amqp-value` | `0x77` | 0..1 | a single AMQP value |
| `footer` | `0x78` | 0..1 | map; "may be modified by any node along the delivery path" |

A message must have either `data` sections, `amqp-sequence` sections, or a single `amqp-value` section — and their order relative to each other is constrained (`data` and `amqp-sequence` may appear multiple times; `amqp-value` only once).

The `header.delivery-count` is the AMQP 1.0 twin of the quorum queue's delivery limit; the spec defines `delivery-count` on `header` and RabbitMQ's quorum queues increment it on rejections.

---

### 10.5 Credit-based flow control

This is the biggest behavioural difference from 0-9-1's `basic.qos`.

- **Link-level credit.** Per link and direction, the receiver grants the sender **`link-credit`** — the number of **additional** transfers allowed. The sender maintains `delivery-count` (a **sequence number**, not a count) and must not increase it beyond `delivery-count + link-credit`.
- The spec's invariant (transport §2.6.7): for a sender, `link-credit_snd := delivery-count_rcv + link-credit_rcv - delivery-count_snd`. Each time the sender increases `delivery-count` it MUST decrease `link-credit` by the same amount.
- **Session windows.** Every session has `incoming-window` and `outgoing-window` on `begin`/`flow`; `open` establishes connection-level `channel-max`. Session flow control limits total *in-flight* transfers; link flow control limits how many can be sent to a particular link.
- **`available`** (from the sender in `flow`) tells the receiver how many more messages the sender could supply — it lets a receiver ask for exactly what exists. `drain` makes a sender consume all its credit and advance `delivery-count` as far as possible.
- **`echo`** requests the partner's current state. **`detach`/`end`** free resources.
- **Why this is better than a channel-wide prefetch** (RabbitMQ's own list of AMQP 1.0-only benefits): a client can "dynamically adjust and prioritize how many messages it wants to receive from specific source queues"; a single connection can be "safely and efficiently" used for both publishing and consuming; one overloaded queue does not block others on the same connection; consumers can be paused/resumed; SAC handover keeps ordering; the source can inform the consumer about an approximate number of available messages.
- **Practical mapping**: `basic.qos(prefetchCount)` ≈ granting `link-credit = prefetchCount` on a link and replenishing credit as messages are settled. But credit is **per link**, whereas 0-9-1's prefetch is per channel/consumer.

**Idle timeout** in 1.0 is negotiated per direction in `open.idle-time-out` (milliseconds). "Each peer has its own (independent) idle timeout… the value in idle-time-out SHOULD be **half** the peer's actual timeout threshold." Idle = no frames for the threshold → close gracefully with a `close` frame. Your own timeout is independent of the value you advertise.

---

### 10.6 Settlement and outcomes

- A delivery is **settled** when both ends no longer need to track it. **`settled=false`** means the sender wants an *unsettled* transfer, so the receiver will send a **`disposition`** telling the outcome. `settled=true` is pre-settled ("fire and forget").
- `snd-settle-mode` (`unsettled`, `settled`, `mixed`) and `rcv-settle-mode` (`first`, `second`) on `attach` negotiate the settlement policy. **`mixed`** allows per-message choice — a 1.0-only feature RabbitMQ advertises as a benefit ("a publisher can decide on a per-message basis whether to receive confirmations").
- **Outcomes** (`state` in a `disposition`, or `default-outcome` in a terminus): `accepted` (0x24), `rejected` (0x25, carries an `error`), `released` (0x26), `modified` (0x27, with `delivery-failed`, `undeliverable-here`, `message-annotations`), `received` (0x23, with `section-number`, `section-offset`).
- **Mapping to 0-9-1** (RabbitMQ's documented mapping, `docs/amqp`):

| AMQP 1.0 outcome | AMQP 0-9-1 equivalent | Meaning |
|---|---|---|
| `accepted` | `basic.ack` | processed; RabbitMQ may delete the message |
| `rejected` | `basic.nack`/`basic.reject` with `requeue=false` | invalid/unprocessable; dead-letter or drop |
| `released` | `basic.nack`/`basic.reject` with `requeue=true` | not processed; requeue and redeliver |
| `modified` | (no direct equivalent) | processed with modified annotations; `undeliverable-here=true` → dead-letter, else requeue |

- `disposition` covers a **range**: `first`..`last`, `settled` tells whether the range is settled by this frame, `state` the outcome.

---

### 10.7 The AMQP 1.0 type system

Primitive encodings (types §1.6). All multi-octet integers in network byte order. The codes are what you match on when decoding:

| Type | Codes | Width | Notes |
|---|---|---|---|
| null | `0x40` | 0 | |
| boolean | `0x56` (1 octet), `0x41` true, `0x42` false | 1 / 0 | |
| ubyte | `0x50` | 1 | unsigned 8-bit |
| ushort | `0x60` | 2 | |
| uint | `0x70`, `smalluint` `0x52`, `uint0` `0x43` | 4 / 1 / 0 | "compact encodings" of uint |
| ulong | `0x80`, `smallulong` `0x53`, `ulong0` `0x44` | 8 / 1 / 0 | |
| byte | `0x51` | 1 | 2's-complement |
| short | `0x61` | 2 | |
| int | `0x71`, `smallint` `0x54` | 4 / 1 | |
| long | `0x81`, `smalllong` `0x55` | 8 / 1 | |
| float | `0x72` | 4 | IEEE-754 binary32 |
| double | `0x82` | 8 | IEEE-754 binary64 |
| decimal32/64/128 | `0x74` / `0x84` / `0x94` | 4 / 8 / 16 | IEEE-754 decimal, BID encoding |
| char | `0x73` | 4 | UTF-32BE |
| timestamp | `0x83` | 8 | **milliseconds** since Unix epoch (contrast 0-9-1's seconds) |
| uuid | `0x98` | 16 | RFC 4122 |
| binary | `vbin8` `0xa0`, `vbin32` `0xb0` | 1 or 4 + n | length-prefixed |
| string | `str8-utf8` `0xa1`, `str32-utf8` `0xb1` | 1 or 4 + n | UTF-8, no BOM |
| symbol | `sym8` `0xa3`, `sym32` `0xb3` | 1 or 4 + n | 7-bit ASCII symbolic values |
| list | `list0` `0x45`, `list8` `0xc0`, `list32` `0xd0` | 0 / 1 / 4 | compound |
| map | `map8` `0xc1`, `map32` `0xd1` | 1 / 4 | compound |
| array | `array8` `0xe0`, `array32` `0xf0` | 1 / 4 | compound, **single type code for all elements** |

Points where 1.0 differs sharply from 0-9-1:

- **Described types**: a type is optionally preceded by a **descriptor** value (a symbol or ulong) that gives semantic meaning; performatives and message sections use this. That is how `open` is a described list: descriptor `0x10`, then a list.
- **Compact encodings** (`0x43`, `0x52`, `0x53`, `0x41`, `0x42`, `0x45`) mean the same value may have several legal encodings; decoders must accept all, encoders *should* use the smallest.
- **Timestamp is milliseconds**, 0-9-1's is seconds.
- `symbol` vs `string` are distinct wire types in 1.0; 0-9-1 has no symbol.
- Arrays share a single type code and, optionally, a single descriptor across elements.

---

### 10.8 How AMQP 1.0 maps onto real brokers

- **RabbitMQ**: RabbitMQ's core broker accepts 1.0 on the same port as 0-9-1 (protocol-header sniffing), routes by `open.hostname` (vhost and possibly node), and maps `attach.target.address` / `source.address` to exchanges/queues using an address syntax. It supports SASL (PLAIN / ANONYMOUS / EXTERNAL and the OAuth-token-as-password pattern), the anonymous relay terminus (publishing without a link), 1.0 outcomes, and 1.0-only features (filter expressions, `modified`, deferral, sender-selected settle modes). SASL is mandatory.
- **Azure Service Bus**: "uses AMQP 1.0 as its primary means of communication"; all supported SDKs use AMQP 1.0; AMQP over WebSockets on port 443 is available; any AMQP 1.0 stack works (Proton, uAMQP, go-amqp, rhea, .NET Lite).
- **Apache ActiveMQ Artemis**: AMQP 1.0 acceptor by default on `61616` and `5672`; SASL PLAIN/ANONYMOUS/GSSAPI; **there is no notion of "topics"** — a receiving link to a multicast address is treated as a subscription and a subscription queue is created; a dynamic link auto-creates a temporary queue; a `Coordinator` target handles transactions; idle timeout is configured via `amqpIdleTimeout` and advertised as half of it.

The lesson for anyone implementing an AMQP 1.0 broker: **addresses are opaque strings to the protocol**. Mapping `address` → exchange → queue → consumer is entirely your broker's business. That is exactly the "broker-model independent" claim in the OASIS spec.

---

## 11. Putting it together — the implementation walkthrough (pseudocode)

Language-neutral pseudocode. Explicit big-endian arithmetic. The variable names follow the vocabulary conventions established in Origins. A working minimal 0-9-1 implementation needs roughly: a big-endian reader/writer, a bit writer with the flush rule, a field-table codec, a frame codec, a method table with field readers/writers per method, a connection state machine, a channel table, and (for a broker) a queue/binding store.

---

### 11.1 Primitives to write first

```
# ---------- fixed-width unsigned, big-endian, no alignment ----------

function writeUnsigned(output, value, octetCount):
    for shift from 8*(octetCount-1) down to 0 step 8:
        appendOctet(output, (value >> shift) & 0xFF)

function readUnsigned(input, octetCount) -> value:
    result = 0
    repeat octetCount times:
        result = (result << 8) | nextOctet(input)      # truncated to 16/32/64 bits by the type
    return result

# ---------- strings ----------

function writeShortString(output, text):
    encoded = utf8Encode(text)
    if length(encoded) > 255: fail("shortstr exceeds 255 octets")
    if containsOctet(encoded, 0x00): fail("shortstr must not contain NUL")
    appendOctet(output, length(encoded))
    appendBytes(output, encoded)

function readShortString(input) -> text:
    octetCount = nextOctet(input)
    return utf8Decode(takeBytes(input, octetCount))     # RabbitMQ rejects invalid UTF-8 with 501

function writeLongString(output, bytes):
    writeUnsigned(output, length(bytes), 4)
    appendBytes(output, bytes)

function readLongString(input) -> bytes:
    octetCount = readUnsigned(input, 4)
    return takeBytes(input, octetCount)

# ---------- bits: LSB first, flush on the first non-bit field ----------

state BitPackState:
    bufferedOctet  = 0
    bufferedBitIndex = 0

function writeBit(packState, flag):
    if flag: packState.bufferedOctet = packState.bufferedOctet | (1 << packState.bufferedBitIndex)
    packState.bufferedBitIndex = packState.bufferedBitIndex + 1
    if packState.bufferedBitIndex == 8:
        appendOctet(output, packState.bufferedOctet)
        packState.bufferedOctet = 0
        packState.bufferedBitIndex = 0

function flushBits(packState):                      # ALWAYS call before a non-bit field
    if packState.bufferedBitIndex > 0:
        appendOctet(output, packState.bufferedOctet)
        packState.bufferedOctet = 0
        packState.bufferedBitIndex = 0

function readBit(readState) -> flag:
    if readState.bitsLeftInCurrentOctet == 0:
        readState.currentOctet = nextOctet(input)
        readState.bitsLeftInCurrentOctet = 8
        readState.nextBitIndex = 0
    flag = ((readState.currentOctet >> readState.nextBitIndex) & 1) != 0
    readState.nextBitIndex = readState.nextBitIndex + 1
    readState.bitsLeftInCurrentOctet = readState.bitsLeftInCurrentOctet - 1
    return flag
```

**The `readBit` helper must be reset when a non-bit argument has been read** — after any non-bit field, the next bit read starts a new octet. Keep one `readState` per method payload.

```
# ---------- field table ----------

function writeFieldTable(output, pairs):
    pairBytes = newBuffer()
    for (fieldName, typeTag, fieldValue) in pairs:
        writeShortString(pairBytes, fieldName)
        appendOctet(pairBytes, asciiCode(typeTag))
        writeFieldValue(pairBytes, typeTag, fieldValue)
    writeUnsigned(output, length(pairBytes), 4)     # length of the encoded PAIRS, in octets
    appendBytes(output, pairBytes)

function readFieldTable(input) -> pairs:
    totalOctets = readUnsigned(input, 4)
    region = takeBytes(input, totalOctets)          # parse inside this slice only
    pairs = []
    while region is not empty:
        fieldName = readShortString(region)
        typeTag   = asciiCharacter(nextOctet(region))
        fieldValue = readFieldValue(region, typeTag)
        append(pairs, (fieldName, typeTag, fieldValue))
    return pairs
```

`writeFieldValue` / `readFieldValue` — the tag table from §2.4, with the RabbitMQ meanings (`s` = signed 16-bit, `S` = string, `l` = signed 64-bit):

```
function writeFieldValue(out, tag, value):
    switch tag:
        case 'S': writeLongString(out, value)                 # string
        case 'x': writeLongString(out, value)                 # byte array — same shape
        case 't': appendOctet(out, value ? 1 : 0)
        case 'b': writeSigned(out, value, 1)
        case 'B': writeUnsigned(out, value, 1)
        case 's': writeSigned(out, value, 2)
        case 'u': writeUnsigned(out, value, 2)
        case 'I': writeSigned(out, value, 4)
        case 'i': writeUnsigned(out, value, 4)
        case 'l': writeSigned(out, value, 8)                  # RabbitMQ: signed
        case 'L': writeSigned(out, value, 8)                  # accepted as signed
        case 'f': writeIeee754Binary32(out, value)
        case 'd': writeIeee754Binary64(out, value)
        case 'D': appendOctet(out, value.scale); writeSigned(out, value.mantissa, 4)
        case 'T': writeUnsigned(out, value, 8)                 # seconds since epoch
        case 'F': writeFieldTable(out, value)
        case 'A': writeFieldArray(out, value)
        case 'V': pass                                         # zero octets
        default:  fail("unknown field type tag")
```

```
function writeFieldArray(out, elements):
    elementBytes = newBuffer()
    for (typeTag, elementValue) in elements:
        appendOctet(elementBytes, asciiCode(typeTag))
        writeFieldValue(elementBytes, typeTag, elementValue)
    writeUnsigned(out, length(elementBytes), 4)
    appendBytes(out, elementBytes)
```

---

### 11.2 Frame encoder / decoder

```
constant FRAME_TYPE_METHOD           = 1
constant FRAME_TYPE_CONTENT_HEADER   = 2
constant FRAME_TYPE_CONTENT_BODY     = 3
constant FRAME_TYPE_HEARTBEAT        = 8
constant FRAME_END_OCTET             = 0xCE     # 206
constant FRAME_OVERHEAD_OCTETS       = 8        # 1 + 2 + 4 + 1

function encodeFrame(frameType, channelNumber, payloadBytes) -> bytes:
    output = newBuffer()
    appendOctet(output, frameType)
    writeUnsigned(output, channelNumber, 2)
    writeUnsigned(output, length(payloadBytes), 4)
    appendBytes(output, payloadBytes)
    appendOctet(output, FRAME_END_OCTET)
    return output

function decodeFrame(input) -> frame:
    frameType      = nextOctet(input)
    channelNumber  = readUnsigned(input, 2)
    payloadSize    = readUnsigned(input, 4)
    payloadBytes   = takeBytes(input, payloadSize)
    trailerOctet   = nextOctet(input)
    if trailerOctet != FRAME_END_OCTET:
        fatalConnectionError(501, "bad frame-end octet")        # close socket, send nothing
    if frameType not in {FRAME_TYPE_METHOD, FRAME_TYPE_CONTENT_HEADER,
                         FRAME_TYPE_CONTENT_BODY, FRAME_TYPE_HEARTBEAT}:
        fatalConnectionError(501, "unknown frame type")
    return frame{frameType, channelNumber, payloadBytes}
```

Method frame payload:

```
function encodeMethodFrame(channelNumber, classId, methodId, argumentBytes) -> bytes:
    payload = newBuffer()
    writeUnsigned(payload, classId, 2)
    writeUnsigned(payload, methodId, 2)
    appendBytes(payload, argumentBytes)
    return encodeFrame(FRAME_TYPE_METHOD, channelNumber, payload)

function decodeMethodPayload(payloadBytes) -> (classId, methodId, remainingBytes):
    cursor = newReader(payloadBytes)
    classId  = readUnsigned(cursor, 2)
    methodId = readUnsigned(cursor, 2)
    return (classId, methodId, cursor)
```

Content header frame:

```
function encodeContentHeaderFrame(channelNumber, contentClassId, bodySizeBytes,
                                  propertyFlagsWord, encodedProperties) -> bytes:
    payload = newBuffer()
    writeUnsigned(payload, contentClassId, 2)
    writeUnsigned(payload, 0, 2)                     # contentWeight: unused, must be 0
    writeUnsigned(payload, bodySizeBytes, 8)         # total body octets, all body frames summed
    writeUnsigned(payload, propertyFlagsWord, 2)     # bit 15 = first property, bit 0 = continuation
    appendBytes(payload, encodedProperties)
    return encodeFrame(FRAME_TYPE_CONTENT_HEADER, channelNumber, payload)

function decodeContentHeaderPayload(payloadBytes) -> header:
    cursor = newReader(payloadBytes)
    header.contentClassId    = readUnsigned(cursor, 2)
    header.contentWeight     = readUnsigned(cursor, 2)
    header.bodySizeBytes     = readUnsigned(cursor, 8)
    header.propertyFlagsWord = readUnsigned(cursor, 2)
    header.encodedProperties = remainingBytes(cursor)
    return header
```

Body frames, split to fit `frameMaximum`:

```
function encodeBodyFrames(channelNumber, messageBody, negotiatedFrameMaximum) -> list of frames:
    if negotiatedFrameMaximum == 0:
        maximumPerFrame = length(messageBody)        # 0 means "no limit"
    else:
        maximumPerFrame = negotiatedFrameMaximum - FRAME_OVERHEAD_OCTETS
    frames = []
    offset = 0
    while offset < length(messageBody):
        chunkLength = min(maximumPerFrame, length(messageBody) - offset)
        chunk = slice(messageBody, offset, chunkLength)
        append(frames, encodeFrame(FRAME_TYPE_CONTENT_BODY, channelNumber, chunk))
        offset = offset + chunkLength
    return frames                                  # empty list when the body is zero-length
```

Property list for the `basic` class:

```
function encodeBasicProperties(properties) -> (propertyFlagsWord, propertyBytes):
    orderedProperties = [
        # index 0 occupies flag bit 15, index 13 occupies flag bit 2
        ("contentType",     "shortstr"),
        ("contentEncoding", "shortstr"),
        ("headers",         "table"),
        ("deliveryMode",    "octet"),
        ("priority",        "octet"),
        ("correlationId",   "shortstr"),
        ("replyTo",         "shortstr"),
        ("expiration",      "shortstr"),
        ("messageId",       "shortstr"),
        ("timestamp",       "timestamp"),
        ("type",            "shortstr"),
        ("userId",          "shortstr"),
        ("appId",           "shortstr"),
        ("clusterId",       "shortstr")
    ]
    propertyFlagsWord = 0
    propertyBytes = newBuffer()
    for propertyIndex, (name, kind) in orderedProperties:
        if properties[name] is absent: continue
        propertyFlagsWord = propertyFlagsWord | (1 << (15 - propertyIndex))
        appendEncodedProperty(propertyBytes, kind, properties[name])
    return (propertyFlagsWord, propertyBytes)
                                              # bit 0 stays 0: no continuation word
```

---

### 11.3 Client handshake trace (with a real frame decode)

```
clientState = { state: "notConnected" }

1. socket = tcpConnect(host, port)                            # 5672 plain, 5671 TLS
2. sendBytes(socket, ASCII("AMQP") + [0, 0, 9, 1])            # 8 octets, no frame wrapper
3. frame = readFrame(socket)                                  # expect method frame on channel 0
   -> frameType=1, channelNumber=0, classId=10, methodId=10  # connection.start

   A real connection.start payload, decoded octet by octet (this is the hex from §9.10):
     00 0a              classId  = 10 (connection)
     00 0a              methodId = 10 (start)
     00 09              versionMajor = 0, versionMinor = 9
     00 00 00 28        serverProperties: field table, 40 encoded octets
        07 "product" 53 00 00 00 08 "RabbitMQ"    # key+tag 'S'+longstr value
        07 "version" 53 00 00 00 06 "3.13.0"
     00 00 00 0e        offeredSecurityMechanisms: longstr, 14 octets = "PLAIN AMQPLAIN"
     00 00 00 05        offeredLocales: longstr, 5 octets = "en_US"
     ce                 frame-end

4. clientState.state = "awaitingTune"
   chooseMechanism(offeredSecurityMechanisms) = "PLAIN"
   authenticationResponse = [0x00] + utf8(userName) + [0x00] + utf8(password)
   send connection.start-ok:
      class 10 / method 11
        clientProperties:        field table  (product, version, platform, capabilities{table})
        mechanismName:           shortstr "PLAIN"
        authenticationResponse:  longstr    [0x00 "guest" 0x00 "guest"]
        localeName:              shortstr "en_US"

5. frame = readFrame(socket)  -> classId=10, methodId=30     # connection.tune
      channelMaximum           = readUnsigned(2)
      frameMaximum             = readUnsigned(4)
      heartbeatTimeoutSeconds  = readUnsigned(2)

6. negotiate:
      negotiatedChannelMaximum      = chooseChannelMaximum(serverValue = channelMaximum)
      negotiatedFrameMaximum        = chooseFrameMaximum(serverValue = frameMaximum)
      negotiatedHeartbeatSeconds    = chooseHeartbeat(serverValue = heartbeatTimeoutSeconds)
   send connection.tune-ok:
      class 10 / method 31 with those three values in the same order
   startHeartbeatTimer(interval = negotiatedHeartbeatSeconds / 2) if > 0

7. send connection.open:
      class 10 / method 40
        virtualHostName: shortstr "/"
        capabilities:    shortstr ""      # reserved
        insistFlag:      bit 0            # reserved
8. frame = readFrame(socket) -> classId=10, methodId=41      # connection.open-ok
   clientState.state = "open"
```

`connection.secure`/`connection.secure-ok` (10/20, 10/21) is only used by challenge-response mechanisms; with PLAIN they never appear. A minimal client can treat any `connection.secure` as unsupported.

---

### 11.4 Publish trace and byte layout

```
1. channelNumber = client.allocateChannelNumber()              # first free 1..negotiatedChannelMaximum
2. send channel.open on that channelNumber:  class 20 / method 10, outOfBand = ""
   read channel.open-ok:                     class 20 / method 11, channelNumber unchanged
   channelState = { phase: "open", pendingContent: none,
                    nextDeliveryTagForConsumers: 0, unackedDeliveries: [] }

3. (optional, for confirms) send confirm.select: class 85 / method 10, noWait = 0
   read confirm.select-ok:                       class 85 / method 11
   channelState.confirmMode = true

4. send basic.publish:
      channelNumber = 1
      classId = 60, methodId = 40
      exchangeName  = "orders.exchange"
      routingKey    = "new.order"
      mandatoryFlag = 0
      immediateFlag = 0
   → method frame bytes (33-octet payload):
     01 00 01 00 00 00 21         frame header: type 1, channel 1, payloadSize 33
     00 3c 00 28                  classId 60, methodId 40
     00 00                        ticket (reserved, 0)
     0f "orders.exchange"         exchangeName, 15 octets
     09 "new.order"               routingKey, 9 octets
     00                           bits: mandatory<<0 | immediate<<1 = 0
     ce                           frame-end

5. send content header frame (same channel):
     02 00 01 00 00 00 1a         type 2, channel 1, payloadSize 26
     00 3c                        contentClassId 60   (must match the method's classId)
     00 00                        contentWeight 0     (must be 0)
     00 00 00 00 00 00 00 05      bodySizeBytes 5
     90 00                        propertyFlags 0x9000 = bit15 content-type + bit12 delivery-mode
     0a "text/plain"              content-type shortstr, 10 octets
     02                           delivery-mode octet = 2 (persistent)
     ce

6. send content body frame(s) (same channel):
     03 00 01 00 00 00 05         type 3, channel 1, payloadSize 5
     "hello"                      5 octets
     ce

7. (if the channel is in confirm mode) await the broker's basic.ack on channel 1
   with deliveryTag equal to this publish's sequence number (counting from 1).
```

The four-step ordering is mandatory: **method, header, then body frames**, all on one channel, with nothing else for that channel inserted between them.

---

### 11.5 Consume trace and byte layout

```
1. send basic.qos (optional but do it first):
      class 60 / method 10, prefetchSizeBytes = 0, prefetchCount = 10, connectionWideFlag = 0
   read basic.qos-ok: class 60 / method 11

2. send basic.consume:
      class 60 / method 20
        ticket                 = 0
        queueName              = "orders"
        consumerTag            = "worker-1"      (or "" to let the broker name it)
        noLocal                = 0
        noAck                  = 0               (manual acknowledgement)
        exclusive              = 0
        noWait                 = 0
        consumerArguments      = empty table
   → 35-byte frame; exact bytes in §9.10
   read basic.consume-ok: class 60 / method 21, consumerTag = "worker-1"

3. broker sends a delivery — three frames, all on the channel:
   method frame: basic.deliver
                     consumerTag   = "worker-1"
                     deliveryTag   = 1               (u64, broker-assigned, per channel)
                     redelivered   = 0
                     exchangeName  = "orders.exchange"
                     routingKey    = "new.order"
   header frame:    contentClassId 60, weight 0, bodySizeBytes 5,
                    propertyFlags, properties
   body frame:      "hello"

4. client processes the message, then acknowledges:
      send basic.ack: class 60 / method 80
        deliveryTag  = 1
        multipleFlag = 0
      (no reply; the broker simply removes the delivery from its unacked map)

5. on cancelled/failed processing:
      send basic.nack: class 60 / method 120
        deliveryTag  = 1
        multipleFlag = 0
        requeueFlag  = 1        # requeue; 0 = discard or dead-letter
      or basic.reject: class 60 / method 90, deliveryTag, requeueFlag
```

**What the broker must be able to do at step 3**: build `basic.deliver`, then immediately the header and body frames on the same channel, then remember `(channelNumber, deliveryTag) → (queue, message)` until ack/nack/reject or channel/connection close.

---

### 11.6 Connection state machine

```
connectionState.phase:
  "awaitingProtocolHeader"   -> on 8 octets: check header, then send connection.start
  "awaitingStartOk"          -> on connection.start-ok: authenticate; send connection.tune
  "awaitingTuneOk"           -> on connection.tune-ok: validate limits; start heartbeater
  "awaitingOpen"             -> on connection.open: resolve vhost; send connection.open-ok
  "open"                     -> any channel frame; any connection-level method
  "closing"                  -> sent connection.close, waiting for connection.close-ok (30 s cap)
  "abruptlyClosed"           -> socket gone; requeue everything, release exclusive resources
```

Rules to encode:

- Only `connection.start-ok` is legal in `awaitingStartOk`; only `tune-ok` in `awaitingTuneOk`; only `open` in `awaitingOpen`. Anything else is **503 command-invalid** (or close without data).
- While `closing`, accept only `connection.close-ok`.
- On `connection.close` (either direction), reply `connection.close-ok` and close the socket. On unexpected socket loss, skip the handshake and clean up.
- **Cleanup is the important part**: delete the connection's exclusive queues, cancel its consumers, requeue all its channels' unacknowledged deliveries with `redeliveredFlag = true`, release its auto-delete resources.
- Heartbeat bookkeeping: record `lastOctetReceivedAt` on every read. If `now - lastOctetReceivedAt > 2 * negotiatedHeartbeatSeconds`, close the socket (no close handshake; the spec says close without `connection.close`/`close-ok` and log an error). Send a heartbeat frame when nothing has been written for `negotiatedHeartbeatSeconds / 2`.

---

### 11.7 Channel state machine

```
channelState.phase: "opening" | "open" | "closing" | "closed"
channelState.pendingContent: none | {
    contentClassId,        # class of the content-bearing method that opened the content
    expectBodyBytes,       # total remaining body octets
    propertyFlagsWord,
    properties,            # decoded lazily, after the header frame
    bodyChunks             # list of fragments in arrival order
}
```

Transitions and checks:

| Event | Legal when | Effect |
|---|---|---|
| `channel.open` | channel not in use | allocate `channelState`, reply `channel.open-ok` |
| any method | `channelState.phase == "open"` | dispatch; else **504 channel-error** (connection error) |
| method frame with a class/method that has content | phase open and `pendingContent == none` | open `pendingContent`, wait for a header frame |
| content header frame | `pendingContent != none` and no header yet | validate `contentClassId == pendingContent.contentClassId`, set `expectBodyBytes = bodySizeBytes` |
| content body frame | `pendingContent != none` and header seen | append fragment, decrement `expectBodyBytes` |
| any other frame for this channel while `pendingContent != none` | — | the spec says a non-content frame **terminates** the content; treat incomplete content as **505 unexpected-frame** |
| `expectBodyBytes == 0` | — | content complete → hand to application / route it |
| `channel.close` | any | reply `channel.close-ok`, requeue this channel's unacked deliveries, drop `pendingContent` |

Checks that catch real bugs:

- A content **body** frame arriving before the header → 505.
- A header frame whose `contentClassId` differs from the method's `classId` → **501 frame-error** (connection error).
- Body octets arriving **in excess** of `bodySizeBytes` → 505.
- Content frames on channel 0 → **504 channel-error**.
- A second content-bearing method while content is pending → 505.
- A content frame for a channel with `pendingContent == none` → 505.

---

### 11.8 Tracking unacknowledged deliveries

Every channel that consumes keeps a **delivery record** per outstanding `deliveryTag`:

```
deliveryRecord:
    deliveryTag        # u64, assigned by the broker, never 0, strictly increasing per channel
    queueName          # which queue it came from
    consumerTag        # which consumer received it
    messageRecord      # immutable message (body + properties + exchange + routingKey)
    redeliveredFlag    # false on first delivery

channelState.nextDeliveryTagToAssign = 1
```

Accepting an acknowledgement:

```
function handleAcknowledgement(channelState, deliveryTag, multipleFlag, requeueFlag):
    if multipleFlag and deliveryTag == 0:
        settled = all of channelState.unackedDeliveries
    elif multipleFlag:
        settled = every record with record.deliveryTag <= deliveryTag
    else:
        settled = the single record with deliveryTag == deliveryTag

    if settled is empty and not multipleFlag:
        raiseChannelError(406, "PRECONDITION_FAILED - unknown delivery tag " + deliveryTag)
        return

    for record in settled:
        remove(record) from channelState.unackedDeliveries
        if positiveAcknowledgement:
            forget(record.messageRecord)                 # it may now be deleted
        else if requeueFlag:
            insertAtHead(record.queueName, record.messageRecord with redelivered=true)
        else:
            discardOrDeadLetter(record)
```

Rules that matter:

- **Unknown or duplicate tag** → 406 `precondition-failed` ("unknown delivery tag N"), a channel error. RabbitMQ does exactly this.
- **`multipleFlag` with `deliveryTag = 0`** = "all outstanding". Legal for `basic.ack` and `basic.nack`.
- A tag from another channel is unknown on this channel (`channel-local` rule).
- **Acks are per channel; the broker must never conflate channels.**
- On channel/connection close, requeue everything left in `unackedDeliveries` **with `redeliveredFlag = true`** and in reverse delivery order so the oldest message ends up at the head.
- Keep delivery tags strictly increasing and never reuse one. On restart (or after a channel closes and reopens) tags restart from 1 on the new channel.
- `basic.get-ok` consumes a delivery tag from the same sequence, so acking a `get` message uses the same code path.

---

### 11.9 Minimal broker loop

```
onTcpAccept(socket):
    connectionState = { phase: "awaitingProtocolHeader", socket,
                        negotiatedChannelMaximum: 0, negotiatedFrameMaximum: 0,
                        negotiatedHeartbeatSeconds: 0, channels: empty map }
    startHandshakeTimeout(10 seconds)

function readLoop(connectionState):
    while socket is open:
        frame = decodeFrame(socket)                          # blocks, validates frame-end
        connectionState.lastOctetReceivedAt = now()
        if frame.frameType == FRAME_TYPE_HEARTBEAT:
            if frame.channelNumber != 0: connectionError(501, "heartbeat on non-zero channel")
            continue
        if frame.frameType == FRAME_TYPE_METHOD:
            dispatch(connectionState, frame)
        elif frame.frameType == FRAME_TYPE_CONTENT_HEADER:
            acceptContentHeader(connectionState, frame)
        elif frame.frameType == FRAME_TYPE_CONTENT_BODY:
            acceptContentBody(connectionState, frame)

function dispatch(connectionState, frame):
    classId, methodId, argumentCursor = decodeMethodPayload(frame.payloadBytes)
    if classId == 10: handleConnectionClass(connectionState, methodId, argumentCursor)
    else:
        channelState = connectionState.channels[frame.channelNumber]
        if channelState is none: connectionError(504, "channel not open")
        else: handleChannelClass(connectionState, channelState, classId, methodId, argumentCursor)
```

```
function handleChannelClass(connectionState, channelState, classId, methodId, args):
    if classId == 20: handleChannelMethods(...)        # open, open-ok, flow, flow-ok, close, close-ok
    if classId == 40: handleExchangeMethods(...)       # declare, delete, bind, unbind
    if classId == 50: handleQueueMethods(...)          # declare, bind, unbind, purge, delete
    if classId == 60: handleBasicMethods(...)          # qos, consume, cancel, publish, ack, reject,
                                                       # recover, nack, get
    if classId == 85: handleConfirmMethods(...)        # select
    if classId == 90: handleTransactionMethods(...)    # select, commit, rollback
    else: connectionError(503, "unimplemented method")  # RabbitMQ behaviour
```

```
# ---------- routing ----------

function routeMessage(exchange, routingKey, messageRecord) -> list of destination queues:
    destinations = []
    for binding in exchange.bindings:
        if exchange.kind == "direct" and binding.routingKey == routingKey:        append(binding)
        if exchange.kind == "fanout":                                            append(binding)
        if exchange.kind == "topic"  and topicMatches(binding.routingKey, routingKey): append(binding)
        if exchange.kind == "headers" and headersMatch(binding.arguments, messageRecord.properties.headers):
                                                                                 append(binding)
    return uniqueByDestination(destinations)        # a queue must receive the message at most once
```

```
# ---------- publish handling ----------

function handleBasicPublish(connectionState, channelState, method, content):
    exchange = lookUpExchange(connectionState.virtualHost, method.exchangeName)
    if exchange is none:                    channelError(404, "no exchange '" + method.exchangeName + "'")
    if exchange.internalFlag:               channelError(403, "cannot publish to internal exchange")

    destinations = routeMessage(exchange, method.routingKey, content)

    for queue in destinations:
        if queue.overLengthLimit():
            if queue.overflowBehaviour == "reject-publish":
                rememberPublishRejected(channelState, message)     # confirm-mode basic.nack
                continue
            if queue.overflowBehaviour == "reject-publish-dlx":
                deadLetter(queue, content); continue
            removeOldest(queue)                                    # "drop-head" (default)
        appendToQueue(queue, content)

    if destinations is empty and method.mandatoryFlag:
        sendBasicReturn(channelState, 312, "NO_ROUTE",
                        method.exchangeName, method.routingKey, content)

    if channelState.confirmMode:
        channelState.publishSequence = channelState.publishSequence + 1
        sendBasicAck(channelState, channelState.publishSequence, multiple = false)
        # or basic.nack if any Queue.Reject happened

    for queue in destinations: tryDeliver(queue)
```

```
# ---------- delivery ----------

function tryDeliver(queue):
    while length(queue.readyMessages) > 0:
        consumer = pickActiveConsumer(queue)
        if consumer is none: return                       # no consumer, or all blocked by prefetch
        if consumer.prefetchSaturated(): return           # unacked count >= prefetchCount (if non-zero)
        messageRecord = popFront(queue.readyMessages)
        channelState  = consumer.channelState
        deliveryTag   = channelState.nextDeliveryTagToAssign
        channelState.nextDeliveryTagToAssign = deliveryTag + 1

        if not consumer.noAck:
            add(channelState.unackedDeliveries,
                deliveryRecord{deliveryTag, queue.queueName, consumer.consumerTag,
                               messageRecord, redeliveredFlag: messageRecord.wasDeliveredBefore})

        sendBasicDeliver(channelState, consumer.consumerTag, deliveryTag,
                         messageRecord.redeliveredFlag, messageRecord.exchangeName,
                         messageRecord.routingKey)
        sendContentHeader(channelState, contentClassId = 60, bodySizeBytes = length(messageRecord.body),
                          properties = messageRecord.properties)
        sendContentBody(channelState, messageRecord.body, negotiatedFrameMaximum)

        if consumer.noAck: forget(messageRecord)          # auto-ack: the broker is done with it
```

`pickActiveConsumer` implements round-robin among active consumers at the highest `x-priority`, honours `x-single-active-consumer` by picking only the active one, and treats a consumer as blocked when its unacked count has reached its prefetch count. Remember **RabbitMQ's prefetch is per consumer**, not shared per channel.

```
# ---------- cleanup ----------

function onChannelClosed(connectionState, channelState):
    for record in reverse(channelState.unackedDeliveries):
        markAsRedelivered(record.messageRecord)
        pushFront(record.queueName, record.messageRecord)
    for each consumer in channelState: cancelConsumer(consumer)
    delete(channelState)

function onConnectionClosed(connectionState):
    for channelState in connectionState.channels: onChannelClosed(...)
    delete every queue with exclusiveFlag owned by this connection
    delete auto-delete queues that lost their last consumer
    close socket
```

---

### 11.10 Annotated byte samples

These samples were **derived by encoding the field lists and types from the spec XML**, and cross-checked against RabbitMQ's generated encoder (`encode_method_fields/1`, `encode_properties/1`) and binary generator (`create_frame/3`). They are correct encodings, but the specific *values* (product names, queue names, credentials) are illustrative — a live RabbitMQ's `connection.start` carries more properties than shown.

**`connection.start` — 85 bytes total, payload 77**

```
01 00 00 00 00 00 4d 00 0a 00 0a 00 09 00 00 00 28 07 70 72 6f 64 75 63 74 53 00 00 00 08 52 61 62
62 69 74 4d 51 07 76 65 72 73 69 6f 6e 53 00 00 00 06 33 2e 31 33 2e 30 00 00 00 0e 50 4c 41 49 4e
20 41 4d 51 50 4c 41 49 4e 00 00 00 05 65 6e 5f 55 53 ce
```

| Octets | Value | Field |
|---|---|---|
| `01` | 1 | `frameType` = method |
| `00 00` | 0 | `channelNumber` |
| `00 00 00 4d` | 77 | `payloadSize` |
| `00 0a` | 10 | `classId` = connection |
| `00 0a` | 10 | `methodId` = start |
| `00 09` | 0, 9 | `versionMajor` = 0, `versionMinor` = 9 |
| `00 00 00 28` | 40 | `serverProperties`: field-table byte length |
| `07 70 72 6f 64 75 63 74` | | key `product` (shortstr, 7) |
| `53` | `'S'` | value type tag: long string |
| `00 00 00 08 52 61 62 62 69 74 4d 51` | `RabbitMQ` | value |
| `07 76 65 72 73 69 6f 6e` | | key `version` |
| `53 00 00 00 06 33 2e 31 33 2e 30` | `3.13.0` | value |
| `00 00 00 0e` | 14 | `offeredSecurityMechanisms` longstr length |
| `50 4c 41 49 4e 20 41 4d 51 50 4c 41 49 4e` | `PLAIN AMQPLAIN` | mechanisms |
| `00 00 00 05` | 5 | `offeredLocales` longstr length |
| `65 6e 5f 55 53` | `en_US` | locales |
| `ce` | 206 | frame-end |

**`basic.publish` for `orders.exchange` / `new.order` — 41 bytes total, payload 33**

```
01 00 01 00 00 00 21 00 3c 00 28 00 00 0f 6f 72 64 65 72 73 2e 65 78 63 68 61 6e 67 65 09 6e 65 77
2e 6f 72 64 65 72 00 ce
```

| Octets | Value | Field |
|---|---|---|
| `01` | 1 | method frame |
| `00 01` | 1 | `channelNumber` |
| `00 00 00 21` | 33 | `payloadSize` |
| `00 3c` | 60 | `classId` = basic |
| `00 28` | 40 | `methodId` = publish |
| `00 00` | 0 | `ticket` (reserved, must be 0) |
| `0f` + 15 octets | `orders.exchange` | `exchangeName` |
| `09` + 9 octets | `new.order` | `routingKey` |
| `00` | 0 | bits: `mandatoryFlag`=0 (bit 0), `immediateFlag`=0 (bit 1) |
| `ce` | | frame-end |

**Its content header — 34 bytes total, payload 26**

```
02 00 01 00 00 00 1a 00 3c 00 00 00 00 00 00 00 00 00 05 90 00 0a 74 65 78 74 2f 70 6c 61 69 6e 02 ce
```

| Octets | Value | Field |
|---|---|---|
| `02 00 01 00 00 00 1a` | | type 2, channel 1, payloadSize 26 |
| `00 3c` | 60 | `contentClassId` (must equal the method's classId) |
| `00 00` | 0 | `contentWeight` (must be 0) |
| `00 00 00 00 00 00 00 05` | 5 | `bodySizeBytes` |
| `90 00` | 0x9000 | `propertyFlags`: bit 15 (`content-type`) + bit 12 (`delivery-mode`) |
| `0a` + `74 65 78 74 2f 70 6c 61 69 6e` | `text/plain` | `content-type` |
| `02` | 2 | `delivery-mode` = persistent |
| `ce` | | frame-end |

**Its body frame — 13 bytes**

```
03 00 01 00 00 00 05 68 65 6c 6c 6f ce
```

**Other verified samples** (all derived the same way):

```
connection.tune      channelMaximum=2047, frameMaximum=131072, heartbeatTimeoutSeconds=60
  01 00 00 00 00 00 0c 00 0a 00 1e 07 ff 00 02 00 00 00 3c ce

connection.open      virtualHostName="/", capabilities="", insist=0
  01 00 00 00 00 00 08 00 0a 00 28 01 2f 00 00 ce

channel.open         channel 1, outOfBand=""
  01 00 01 00 00 00 05 00 14 00 0a 00 ce

queue.declare        channel 1, queueName="orders", durable=1, others 0, empty arguments table
  01 00 01 00 00 00 12 00 32 00 0a 00 00 06 6f 72 64 65 72 73 02 00 00 00 00 ce
                                     ^^ ticket  ^^^^^^ name     ^^ bits = 0x02 -> durable(bit 1)

queue.bind           channel 1, queue="orders", exchange="orders.exchange", routingKey="new.order"
  01 00 01 00 00 00 2c 00 32 00 14 00 00 06 6f 72 64 65 72 73 0f 6f 72 64 65 72 73 2e 65 78 63 68 61
  6e 67 65 09 6e 65 77 2e 6f 72 64 65 72 00 00 00 00 00 ce

basic.consume        channel 1, queue="orders", consumerTag="worker-1", all four bits 0, empty table
  01 00 01 00 00 00 1b 00 3c 00 14 00 00 06 6f 72 64 65 72 73 08 77 6f 72 6b 65 72 2d 31 00 00 00 00 00 ce

basic.deliver        channel 1, consumerTag="worker-1", deliveryTag=1, redelivered=0,
                     exchange="orders.exchange", routingKey="new.order"
  01 00 01 00 00 00 30 00 3c 00 3c 08 77 6f 72 6b 65 72 2d 31 00 00 00 00 00 00 00 01 00 0f 6f 72 64
  65 72 73 2e 65 78 63 68 61 6e 67 65 09 6e 65 77 2e 6f 72 64 65 72 ce
                                    ^^ deliveryTag (8 octets) = 1

basic.ack            channel 1, deliveryTag=1, multiple=0
  01 00 01 00 00 00 0d 00 3c 00 50 00 00 00 00 00 00 00 01 00 ce
                                ^^ class 60, method 80

confirm.select       channel 1, noWait=0
  01 00 01 00 00 00 05 00 55 00 0a 00 ce
                          ^^ class 85 (0x55), method 10

connection.close     channel 0, replyCode=200, replyText="", classId=0, methodId=0
  01 00 00 00 00 00 0b 00 0a 00 32 00 c8 00 00 00 00 00 ce

heartbeat
  08 00 00 00 00 00 00 ce
```

Notice in `queue.declare` how `02` (one octet) encodes `durableFlag = true` with `passive`/`exclusive`/`auto-delete`/`no-wait` all false: bit 1 set = `durable`. That is the whole bit-packing rule in one byte.

---

### 11.11 Ordered implementation checklist

1. **Big-endian unsigned reader/writer** (`u8`, `u16`, `u32`, `u64`) and the `shortstr`/`longstr` codecs. Unit-test against the hex in §9.10.
2. **Bit reader/writer** with the flush rule and **two** orderings: LSB-first for method bits, MSB-first for property flags. Test both.
3. **Field table + field array codec** with tags `t b B s u I i l L f d D S A T F V x`. Test a table with a nested table and a `V`.
4. **Frame codec** with the `0xCE` check and the type whitelist (1, 2, 3, 8).
5. **Method ID table** for classes 10, 20, 40, 50, 60, 85, 90 — including `exchange.unbind-ok = {40, 51}` and only-4-content-methods.
6. **Prove you can parse a real `connection.start`** by connecting to RabbitMQ and decoding the hex. This is the cheapest end-to-end codec validation available.
7. **Frame reader loop with content assembly** per channel: pending method → header → body until `bodySizeBytes` is consumed.
8. **Client handshake** — header, `start-ok` with PLAIN, `tune-ok`, `open`. Print `serverProperties.capabilities` and the negotiated `frameMaximum`/`heartbeat`.
9. **Heartbeat**: send at half the interval, kill the connection after two missed intervals, and code the negative-negotiation rule (0 → max, else min) next to `tune-ok`.
10. **Channel open/close** and the error path: on `channel.close`, reply `channel.close-ok`, log `replyCode`/`replyText`/failing class+method, do not tear down the connection.
11. **Broker store**: exchanges (kind, durable, auto-delete, internal, arguments), queues (flags + messages), bindings (exchange → destination + routingKey + arguments). Persist durable metadata; persist persistent messages of durable queues.
12. **Routing**: direct (exact), fanout (all), topic (`*` one segment, `#` zero or more), headers (`x-match` all/any/all-with-x/any-with-x). Deduplicate destinations.
13. **`basic.publish` + content**: decode, route, store, then `basic.return` (312) if mandatory and unroutable.
14. **`basic.consume` + delivery**: round-robin among active consumers, honour `prefetchCount` per consumer and `x-priority`, assign `deliveryTag` per channel, write method+header+body.
15. **Acknowledgement loop**: `basic.ack`/`nack`/`reject` with `multipleFlag`, unknown-tag → 406, requeue on channel/connection close with `redeliveredFlag`.
16. **`basic.qos`** (prefetch count only; send `prefetch_size = 0`; `global=true` deprecated) and `basic.get`.
17. **Publisher confirms**: `confirm.select`, per-channel publish sequence from 1, `basic.ack` with `multipleFlag`, `basic.nack` on internal failure, `basic.return` before ack.
18. **Transactions** (`tx.select`/`commit`/`rollback`) only if you need them — confirm mode is usually the right answer.
19. **`queue.declare` edge cases**: empty name → server-generated name; passive → 404 or `declare-ok`; non-equivalence → 406; exclusive conflicts → 405; destructive operations (`purge`, `delete`, `get`) honouring "not awaiting acknowledgement".
20. **Dead-letter path**: `x-dead-letter-exchange` / `x-dead-letter-routing-key`, triggered by reject-with-requeue-false, TTL expiry (`x-message-ttl`), length overflow, queue delete.
21. **`mandatory` semantics**: `basic.return` + content, reply code 312, then (in confirm mode) the `basic.ack`.
22. **Fuzz the decoder**: random truncations, wrong `frameType`, wrong class/method combinations, oversized and undersized bodies, bad `frame-end`. Every one must produce a clean error, never a crash or a hang.
23. **Interop test against RabbitMQ**: publish with your client, consume with `rabbitmqadmin`, then the reverse. Then run two of your clients against your own broker.

---

### 11.12 How to use this doc to build the sample implementation

A suggested order of work and file layout. Each step is independently testable, and each has a byte sample above to compare against.

| Step | Build | Test it by |
|---|---|---|
| 1 | `wireTypes` — `write/readUnsigned`, `write/readShortString`, `write/readLongString`, bit writer/reader (two orderings) | round-trip every type; then hand-decode the `queue.declare` sample in §9.10 |
| 2 | `fieldTable` — `write/readFieldTable`, `write/readFieldValue` | encode `{"product":"RabbitMQ"}` and compare against the bytes inside the `connection.start` sample |
| 3 | `frames` — `encodeFrame`, `decodeFrame`, method/header/body payload codecs | encode `basic.publish` from §9.4 and diff against the sample |
| 4 | `methods` — IDs + field readers/writers for the methods in §3.2, §5, §6–§8 | round-trip each method you implement |
| 5 | `clientHandshake` — header, start-ok PLAIN, tune-ok, open | connect to a real RabbitMQ; assert you decode `connection.start` and get `open-ok` |
| 6 | `clientPublish` — channel.open, basic.publish + header + body | publish to the default exchange targeting a queue name; read it with `rabbitmqadmin get` |
| 7 | `clientConsume` — basic.qos, basic.consume, deliver assembly, ack | consume in a loop; assert delivery tags increment and acks are accepted |
| 8 | `brokerRouter` — exchange store, binding store, queue store, `routeMessage` | unit-test direct/fanout/topic `*`/`#`, headers `x-match` |
| 9 | `brokerDeliver` — consumer registry, delivery tags, unacked map, prefetch | consume from your own broker with your own client |
| 10 | `brokerLifecycle` — exclusive/auto-delete, requeue on close, `basic.return`, confirms | run your client against your broker twice: once with `mandatory=true` and no binding, once with a consumer that never acks |

Rules of thumb:

- **Write the decoder first and print everything.** The fastest way to validate is to decode a capture from RabbitMQ and compare field by field with the spec XML.
- **Keep content assembly per channel**, not per connection, from day one; retrofitting it is painful.
- **Never block the connection loop on one channel's socket write.** A slow consumer on channel 1 must not stall channel 0 heartbeats or channel 2 publishes.
- **Make every error path produce a `channel.close` or `connection.close`** with the right code instead of throwing; that is what a client library expects.
- The **§9.10 samples are the golden vectors** for your codec tests.

---

## 12. RabbitMQ in its distributed form — clustering, consensus, and surviving machine death

Through §1–§8, we derived the complete wire protocol between a client and a broker. In that derivation, the broker was assumed to be a single machine sitting at `broker.company.com:5672`. The first question when putting this into real production:

> *"What happens when the physical server hosting the broker catches fire, loses power, or suffers a kernel panic? Even if our queues were marked `durable=True`, the disk is dead and the machine is gone. How do we cluster multiple broker nodes together such that zero messages are lost when hardware dies?"*

### 12.1 The Cluster Illusion — logical single broker across physical Erlang nodes

The immediate instinct: run 3 independent RabbitMQ servers (`broker1`, `broker2`, `broker3`) behind an L4 load balancer.

- **why independent brokers fail:**
  - if a publisher connects to `broker1` and declares queue `"orders"`, `broker2` and `broker3` know nothing about it
  - a consumer connecting through the load balancer to `broker2` will ask for queue `"orders"` and get a `404 NOT_FOUND` error!
  - to act as a unified messaging system, the nodes must form a **single logical cluster**
- **the Erlang distribution backbone:**
  - RabbitMQ nodes run on the Erlang VM (BEAM); they discover each other using an **Erlang cookie** (a shared secret string)
  - nodes communicate over an internal Erlang distribution port (default `25672`), forming a fully connected mesh
- **metadata vs message payload (what is shared vs what is local):**
  - **Shared cluster-wide (Metadata):** every node stores an identical copy of the routing tables (all Exchanges, all Bindings, all Users, all Vhosts, all Queue definitions)
    - previously stored in **Mnesia** (Erlang's distributed DBMS); modern RabbitMQ migrates this to **Khepri** (a Raft-based metadata store)
    - *Result:* a client can connect to **any node in the cluster**, and that node immediately recognizes every exchange and queue
  - **Node-local (Message Payloads):** in classic queues, the actual messages inside a queue reside on **one specific node** (the queue owner)
- **transparent inter-node proxying:**
  - if Queue `"orders"` physically lives on Node 1, but a consumer connects to Node 3 and calls `basic.consume("orders")`:
    - Node 3 does NOT return an error
    - Node 3 internally proxies the AMQP frames across the cluster network to Node 1, fetches the messages, and hands them to the consumer
    - to the client SDK, the cluster looks and behaves like a single giant broker

Clients can connect anywhere and metadata is global. But if the physical queue payload only sits on one node, what happens when that node dies?

> *"If a queue's messages live on Node 1, and Node 1's power supply fails, aren't those messages trapped or permanently lost until Node 1 reboots? How do we replicate the queue payload across multiple nodes?"*

### 12.2 The Evolution of Replication — from Classic Mirrored Queues to Quorum Queues

The immediate instinct: duplicate every incoming message across all 3 nodes in the cluster.

- **The Legacy Attempt — Classic Mirrored Queues (`ha-mode`):**
  - RabbitMQ originally solved this with "Mirrored Queues": one node was the **Master**, other nodes were **Mirrors**
  - the master received publishes, replicated them over Erlang distribution to mirrors, and then confirmed the publish
  - **why Classic Mirrored Queues failed and were deprecated:**
    1. **Unsynchronized joining:** when a new mirror joined a hot queue, synchronizing it blocked the entire queue, causing catastrophic message latency spikes
    2. **Network partitions cause split-brain:** if a network blip separated Node 1 from Node 2 & 3, both sides thought the other died; Node 1 remained master, Node 2 promoted itself to master, and both accepted writes — splitting the queue into two conflicting realities with silent data loss when reconnected
    3. **No formal consensus:** mirroring had no mathematical quorum proof; edge-case failures corrupted message ordering
- **The Modern Solution — Quorum Queues (Built on Raft):**
  - modern RabbitMQ introduced **Quorum Queues** (`x-queue-type="quorum"`), built directly on the **Raft Consensus Algorithm** (the exact distributed consensus model we derived in Doubt 2!)
  - instead of a fragile master/mirror relationship, a quorum queue consists of a **Raft replica group** (typically 3 or 5 nodes):
    - **1 Leader replica:** handles all client reads and writes
    - **Follower replicas:** replicate the leader's append-only Raft log to disk
- **How a Quorum Queue confirms a publish:**
  - publisher sends `basic.publish` to a quorum queue with 3 replicas (Leader on Node 1, Followers on Node 2 and Node 3)
  - Leader (Node 1) writes the message to its on-disk log and broadcasts it to Node 2 and Node 3
  - the moment **a majority quorum** (2 out of 3 nodes: Leader + at least 1 Follower) writes the entry to disk:
    - the entry is **committed**
    - the broker sends `basic.ack` (Publisher Confirm) back to the publisher
  - even if Node 3 is completely offline or lagging, the queue continues operating at full speed without waiting!

Quorum replication guarantees that committed messages survive. But what happens when the Leader node itself suddenly crashes?

> *"When the Raft leader node crashes, how is a new leader elected, what happens to in-flight unacknowledged deliveries, and can messages be duplicated?"*

### 12.3 Leader Failover and Client Reconnection

- **Sub-Second Raft Leader Election:**
  - Followers detect the leader's silence via Raft heartbeat timeouts (typically ~1000ms)
  - Followers immediately trigger a Raft election; the follower with the most up-to-date log is elected the new Leader
  - zero human intervention; failover completes in under a second
- **What happens to the connected clients?**
  - the TCP connection between the client and the dead Leader node abruptly drops
  - the client's AMQP SDK detects socket termination and initiates **automatic reconnection**
  - the client connects to another healthy node in its cluster node list (`[node1, node2, node3]`) or through the L4 load balancer
- **The In-Flight Message Recovery (At-Least-Once in action):**
  - any message that was pushed to a consumer (`basic.deliver`) but **not yet acknowledged (`basic.ack`)** before the crash is returned to the queue by the new leader
  - when the consumer reconnects, the new leader pushes those messages again, with `redelivered=true`
  - this is why consumer idempotency (§8.2) is mandatory in distributed systems: failover guarantees *at least once*, never *exactly once*

Consensus handles single node crashes cleanly. But what happens when the physical network between two datacenters or availability zones is severed completely?

> *"What happens during a Network Partition (Split-Brain) — does the cluster choose Consistency (stop accepting writes) or Availability (keep accepting writes on both sides)?"*

### 12.4 Network Partitions and CAP Theorem — pause_minority vs autoheal

When network switches fail, a cluster of 3 nodes can be sliced into two isolated islands: **Island A (Node 1)** and **Island B (Node 2 & Node 3)**.

- **The CAP Theorem Dilemma:**
  - a network partition ($P$) is unavoidable in physical networks
  - you MUST choose between **Consistency ($CP$)** and **Availability ($AP$)**
- **How Quorum Queues handle partitions (Strict CP):**
  - **Island B (2 nodes):** possesses 2 out of 3 votes = **Majority Quorum**. It continues electing leaders, accepting publishes, and serving consumers normally
  - **Island A (1 node):** possesses only 1 vote = **Minority**. It can never achieve a majority quorum (2/3); it refuses all writes and pauses processing
  - *Result:* **Zero split-brain, zero data loss, zero conflicting message states!**
- **Cluster-Wide Partition Handling Strategies (for metadata / classic queues):**
  - **`pause_minority` (Recommended for data safety):**
    - nodes that detect they are in a minority partition immediately pause themselves and close client connections
    - only the majority partition serves traffic
    - when the network heals, paused nodes unpause and sync up cleanly
  - **`autoheal` (Optimized for uptime over strict consistency):**
    - both sides continue running; when the network heals, the cluster picks the partition with the most clients, and **completely restarts the other partition** (wiping any un-replicated writes that occurred during the split)
  - **`ignore` (Danger):**
    - does nothing; leads to permanent split-brain until manual human intervention

A single cluster operates over low-latency LAN across local Availability Zones. But what if a company wants to replicate messages across continents (e.g. US-East to EU-West)?

> *"Why is clustering over high-latency WAN / inter-region networks an anti-pattern — and how do Federation and Shovel solve cross-region message transfer?"*

### 12.5 Cross-Datacenter Distribution — Federation and Shovel

The immediate instinct: stretch a single 6-node RabbitMQ cluster across North America and Europe.

- **why WAN clustering fails:**
  - Erlang distribution and Raft consensus require high-bandwidth, ultra-low latency, and reliable heartbeats
  - cross-continental latency (100ms+) and WAN packet drops cause Raft heartbeat timeouts, triggering constant election storms, false partitions, and cluster collapse
  - **The Law of Distributed RabbitMQ:** **Never stretch a cluster across a WAN. A cluster lives within one local datacenter/region.**
- **The Solution: Loose Coupling across Datacenters**
  RabbitMQ provides two distinct mechanisms that speak standard AMQP over WAN to bridge independent clusters:

  1. **The Shovel:**
     - an automated, fault-tolerant background pipe that acts as a simple worker
     - consumes messages from a queue in Cluster A (US) and publishes them to an exchange/queue in Cluster B (EU)
     - handles network disconnections, buffers locally, and resumes automatically
     - *Use case:* Moving bulk data or migrating queues from one cluster to another.

  2. **Federation (Federated Exchanges & Queues):**
     - links an exchange in EU to an "upstream" exchange in US
     - messages published in the US are transmitted over the WAN to the EU **only if there are active consumers listening on the EU queue**!
     - *Use case:* Global pub/sub where each region only pulls the events its local services actually care about.

---

## 13. Practical applications & patterns

**Where this fits.** §0–§9 solved the problem "one message from a publisher to a consumer, correctly". Real systems use the same handful of verbs to solve a small set of recurring jobs. This section maps each job to the AMQP constructs that do it — exchange type, flags, exact fields — and ends with when *not* to pick AMQP.

### 13.1 Work queue — many workers sharing one queue

**The job.** One producer emits tasks faster than one worker can do them; you want N workers sharing the load, each task done once.

**How to build it.**
- Declare one queue (durable if tasks must survive a broker restart); no exchange needed — publish to the **default exchange** with `routingKey = queueName`
- Start N consumers on that queue with `basic.consume{no-ack = false}`
- The broker load-balances deliveries round-robin among active consumers (§7.4)
- Set `basic.qos{prefetch-count}` per consumer (e.g. 1–10) so no worker is handed more than it can process; in RabbitMQ prefetch is **per consumer** (§7.3)
- Ack **after** the work is done (`basic.ack`); on failure `basic.nack{requeue = true}` for transient, `requeue = false` (or `basic.reject`) for permanent
- On quorum queues, `x-delivery-limit` caps redeliveries, then dead-letters — see §13.8

| Concern | AMQP field |
|---|---|
| Route to the queue | `exchangeName = ""`, `routingKey = queueName` |
| Work sharing | N × `basic.consume` on the same queue |
| Worker load | `basic.qos.prefetchCount` |
| Done | `basic.ack.deliveryTag` |
| Retry / give up | `basic.nack.requeueFlag`; `x-delivery-limit` |

(Reference: RabbitMQ tutorial 2, Work Queues.)

### 13.2 Publish/subscribe — one event, every interested system

**The job.** One event must reach several independent subsystems (audit, analytics, notification) — and the publisher should not know who is listening.

**How to build it.**
- Declare a **fanout** exchange; every subscriber declares its **own** queue and binds it to the exchange (`queue.bind` with any `routingKey` — fanout ignores it)
- Each subscriber consumes from its own queue, with its own acks, retries, DLQ — the queues decouple the subscribers from each other and from the publisher
- Make the exchange **durable** and the queues **durable**, and publish with `delivery-mode = 2` (persistent) if messages must survive a broker restart; while a subscriber is down, its durable queue holds the backlog
- Use **auto-delete** queues for transient subscribers (deleted when their last consumer cancels)
- A slow subscriber gets its own backlog and does not slow the others — as long as its queue is bounded or monitored

| Concern | AMQP field |
|---|---|
| Broadcast | `exchange.declare.type = "fanout"` |
| Subscriber queue | `queue.declare` + `queue.bind` per subscriber |
| Survive restart | `durable = true` on exchange + queues; message `delivery-mode = 2` |
| Temporary subscription | `auto-delete = true`, optional `exclusive` |

(Reference: RabbitMQ tutorial 3, Publish/Subscribe.)

### 13.3 Routing by key — only the events a service cares about

**The job.** Events have types (`order.created`, `order.cancelled`, `payment.failed`) and each service only wants some of them.

**How to build it.**
- Declare a **direct** exchange; bind each queue with the exact routing keys it wants
- Publish with `routingKey = "order.created"` etc.
- A key bound to several queues → each gets a **copy**; a key bound to none → the message is **dropped** (unless `mandatory = true` → `basic.return`, §6.2)
- A queue can be bound with multiple keys (bind once per key)

| Concern | AMQP field |
|---|---|
| Select by type | `exchange.declare.type = "direct"` |
| Match | `queue.bind.routingKey` == `basic.publish.routingKey` |
| Detect unroutable | `basic.publish.mandatoryFlag` + `basic.return` |

(Reference: RabbitMQ tutorial 4, Routing.)

### 13.4 Topic — wildcard subscriptions

**The job.** Subscriptions are patterns over structured keys: "everything about orders", "every EU event", "all audit events".

**How to build it.**
- Declare a **topic** exchange; routing keys are dot-separated words (`orders.eu.created`)
- Binding pattern: `*` matches exactly one word, `#` matches zero or more (§5.1) — `orders.#` gets all orders, `*.eu.*` gets every EU event with three words
- Everything from §13.3 applies: copies per matching queue, dropped when no binding matches
- Matching is per binding — keep patterns simple and few; wildcard matching is linear in pattern/word count

For property-based matching instead of routing keys, use the **headers** exchange with `x-match = all/any` (§5.1).

| Concern | AMQP field |
|---|---|
| Select by pattern | `exchange.declare.type = "topic"` |
| Pattern | `queue.bind.routingKey` containing `*` / `#` |
| Property match | `exchange.declare.type = "headers"`, `bindingArguments` with `x-match` |

(Reference: RabbitMQ tutorial 5, Topics.)

### 13.5 RPC — a request and its reply

**The job.** A service wants an answer to a request (a synchronous call) without opening a direct network connection.

**How to build it.**
- **Server:** consumes a long-lived request queue, and for each request publishes the reply with `routingKey = properties.reply-to` through the default exchange (or its own exchange)
- **Client:** sets content properties `reply-to` (where to send the answer) and `correlation-id` (a unique per-request id); consumes from the reply queue and matches the reply by `correlation-id` — one reply queue per client, reused across requests is the common shape (exclusive/auto-delete, or a durable one for long-lived tasks)
- Timeouts: a reply that never arrives must not leak a request — track pending `correlation-id`s and expire them
- **Direct reply-to** (RabbitMQ): the requester consumes from the pseudo-queue `amq.rabbitmq.reply-to` (no-ack) and sets `reply-to` to it — no real queue is created and the reply goes straight to the requester's channel. The trade-off is **at-most-once** for replies (no buffering): use it only when a lost reply can be retried; use a real classic queue for durable buffering or when one requester needs high reply throughput

| Concern | AMQP field |
|---|---|
| Where to reply | content property `reply-to` |
| Which request a reply answers | content property `correlation-id` |
| Request queue | `basic.consume` on a durable queue |
| Direct reply-to | `reply-to = "amq.rabbitmq.reply-to"`, consume it with `no-ack` |

(Reference: RabbitMQ tutorial 6, RPC; docs: Direct Reply-To.)

### 13.6 Delayed / scheduled messages

**The job.** Run a task N milliseconds from now, or deliver a message at a future time.

**How to build it.**
- Per-queue TTL: `queue.declare{x-message-ttl = milliseconds, x-dead-letter-exchange = workExchange}` — messages that expire are dead-lettered into the work exchange and routed to the work queue
- Per-message TTL: content property `expiration` (a **string** number of milliseconds, e.g. `"60000"`) — the message expires on its own
- Caveat: TTL is evaluated when a message reaches the **head** of its queue — a message stuck behind a long-lived one lingers longer than its TTL. For precise scheduling use the RabbitMQ delayed-message exchange plugin, or one delay queue per delay bucket

| Concern | AMQP field |
|---|---|
| Queue-level delay | `x-message-ttl` (queue argument) |
| Per-message delay | `expiration` content property (shortstr, milliseconds) |
| Where the expired message goes | `x-dead-letter-exchange` (+ optional `x-dead-letter-routing-key`) |

(Reference: RabbitMQ docs: Time-to-Live; Dead Letter Exchanges.)

### 13.7 Retry, dead-lettering and poison messages

**The job.** A consumer fails on a message again and again — because of a bug, a malformed payload, or a downstream outage. Don't block the queue, don't lose the message, don't spin forever.

**How to build it.**
- Ack only on success; on failure `basic.nack{requeue = false}` or `basic.reject{requeue = false}` → by the queue's `x-dead-letter-exchange` the message is routed to a **dead-letter queue** (or exchange) for inspection
- `requeue = true` is a retry with the message back at head — fine for transient errors; repeated requeue with no backoff is a requeue/redelivery **loop** (§7.1) — retry **with delay** via §13.6
- Quorum queues: `x-delivery-limit` (default 20) counts `basic.reject` and dead-letters or drops after the limit (`basic.nack` does not count it) (§7.2)
- A dead-letter queue needs a consumer/alert of its own; DLQ messages are inspected, fixed and republished
- Balance bounded retries against losing genuinely transient work: 3–5 retries with growing delay (delay queue) then DLQ is the usual shape

| Concern | AMQP field |
|---|---|
| Dead-letter target | `x-dead-letter-exchange`, `x-dead-letter-routing-key` |
| Bounded retries | `x-delivery-limit` (quorum queues) |
| Retry decision | `basic.reject` / `basic.nack` `requeueFlag` |
| Retry delay | TTL + DLX (§13.6) |

(Reference: RabbitMQ docs: Dead Letter Exchanges; Negative Acknowledgements.)

### 13.8 Priority, ordering and single-active-consumer

**The job.** Run urgent messages first; keep strict order for one key; make sure only one consumer processes at a time.
**How to build it.**
- **Priority:** declare the queue with `x-max-priority` (0–9 recommended; classic queues only), publish with the content property `priority` (octet) — higher priority is delivered first, same priority FIFO (§7.4)
- **Per-key ordering:** publish everything for an entity with the same `routingKey` → same queue → one consumer, or a queue per key; with N consumers, order is only per-queue and round-robin reassigns messages
- **Single active consumer:** queue argument `x-single-active-consumer = true` — only one consumer receives; the others are standby and take over on failure (ordering preserved)
- Consumer preference for standby ordering: `x-priority` consumer argument (§7.4)

### 13.9 Event-driven microservices — emit facts, let each service react

**The job.** Service A must tell B and C that something happened, without A knowing who B and C are, and without losing the event if a service is down.

**How to build it.**
- **Choreography:** publish an event (topic/fanout exchange) with `delivery-mode = 2` to durable exchanges + durable queues; each interested service owns its queue and consumer and is independently restartable
- The **publisher** uses `confirm.select` + waits for `basic.ack` before considering the event published; the **consumer** is idempotent (dedupe on `message-id` or a business key) because delivery is at-least-once (§8)
- **Outbox pattern** (not a protocol feature): write the event into the service's database in the same transaction as the state change, then a relay publishes it with confirms — this avoids the classic "DB committed, publish failed" gap
- Events are facts in the past tense (`OrderPlaced`); commands (imperative, one recipient) go to a single queue (work queue, §13.1); replies use `reply-to` (§13.5)
- Keep a `dead-letter` queue per service (§13.7)

### 13.10 Work queue or event stream? Choosing a broker model

**The job.** AMQP/RabbitMQ fits the queue+broker-side-routing jobs below; a log/kafka-style system fits the other column.

| You need… | AMQP / RabbitMQ (smart broker) | Kafka-style log (smart consumer) |
|---|---|---|
| Task distribution with work stealing | ✅ queues, per-consumer prefetch | share-group semantics come from KIP-932 |
| Rich routing by key / topic / headers | ✅ exchanges + bindings | topic + partition only, consumer-side filtering |
| Per-message TTL, priority, DLQ | ✅ first class | not in protocol; consumer/application work |
| Request/reply RPC | ✅ `reply-to` + direct reply-to | client builds it |
| Replay / rewind / multiple independent readers | RabbitMQ streams since 3.9 (log) | ✅ offset-based replay is the model |
| High-throughput append, long retention, ordered partitions | streams (smaller scale) | ✅ partitioned log, sequential I/O |
| Exactly-once-ish processing | at-least-once + idempotent consumer | at-least-once + idempotent consumer / transactional producer |
| Per-message ack tracking on the broker | ✅ broker tracks unacked | offsets only — broker tracks no per-message state |

Rule of thumb: **per-message work with broker-side routing and redelivery → AMQP/RabbitMQ; event history that readers can rewind → log**. They are not exclusive — RabbitMQ streams offer a log, Kafka share groups (KIP-932) approximate queues.

### 13.11 Anti-patterns worth avoiding

- **Ack before processing** — the message is deleted the moment it is acked; a crash loses work. Ack after the work (or after a durable hand-off)
- **Unbounded prefetch** — `basic.qos` with `prefetchCount = 0` lets the broker flood the consumer; memory grows with backlog
- **One global queue for all event types** — every consumer sees everything and filtering leaks into application code; use topic/headers exchange routing
- **No dead-letter target** — permanent failures block the queue forever (poison message) or vanish silently
- **Relying on `mandatory` without confirms** — the returned message is best-effort; combine `mandatory`, `basic.return` and `confirm.select` when the loss matters
- **Using `expiration` or `x-message-ttl` for tight scheduling** — TTL is head-of-line evaluated (§13.6); use delay queues or the delayed plugin
- **Durable queue, non-persistent messages** — the queue survives a restart, its transient messages do not (`delivery-mode = 1` unless you mean it)
- **Assuming exactly-once delivery from the broker** — the protocol cannot do it; at-least-once + idempotent consumer is the design (§8.2)

---

## 14. Background: versions, standards, who speaks what

"AMQP" expands to **Advanced Message Queuing Protocol** (the 1.0 specification and various vendor pages use "Advanced Message Queuing Protocol", and the OASIS title is "Advanced Message Queuing Protocol (AMQP) Version 1.0"). It is a **wire-level binary messaging protocol**: the standard specifies the exact bit layout of every message on the network, not an API. A Java client and a Python client talking AMQP to a broker written in Erlang all put the same bytes on the socket. That is why implementations in different languages interoperate, and why a from-scratch implementation is a reasonable exercise.

---

### 14.1 The version family

| Version | Status | Notes |
|---|---|---|
| AMQP 0-8 | Historical (mid-2000s) | "Classic" AMQP. Exchanges, queues, bindings, `basic.*`. |
| AMQP 0-9 | Historical (mid-2000s) | Same family; RabbitMQ's protocol header parser even treats the 0-9 header as 0-9-1. |
| **AMQP 0-9-1** | **Published 2008 by the AMQP Working Group; frozen. Not an ISO or OASIS standard.** | The version this document is mostly about. RabbitMQ is the reference implementation. The PDF and XML are hosted by RabbitMQ at [rabbitmq/amqp-0.9.1-spec](https://github.com/rabbitmq/amqp-0.9.1-spec). |
| **AMQP 1.0** | **OASIS Standard (October 2012); also ISO/IEC 19464:2014.** | A **redesigned, wire-incompatible** protocol: connection/session/link, no exchanges or queues in the spec. |

Key consequences:

- **0-9-1 and 1.0 are not two versions of one thing.** They are two different protocols. RabbitMQ implements 0-9-1 natively and 1.0 natively in the core broker (1.0 was a plugin in older releases). They share the string "AMQP" and little else.
- **The 0-9-1 line stopped.** There is no 0-9-2 and no "0-10". The 0-10 draft was an experiment that was superseded by the 1.0 redesign. RabbitMQ hosts the 0-9-1 PDF, XML and the errata, and treats them as the normative artifact for the protocol it implements — with RabbitMQ's errata document being the *de facto* corrections.
- **RabbitMQ recommends AMQP 1.0 for new applications**, while stating it will support 0-9-1 indefinitely ([docs: compatibility and conformance](https://www.rabbitmq.com/docs/specification)). Note that "recommended" is a direction of travel, not a deprecation: the 0-9-1 features in §11.2 have no 1.0 equivalent in some cases.

---

### 14.2 AMQP 0-9-1: the "RabbitMQ dialect"

AMQP 0-9-1 is a **broker-oriented** protocol. Its model is baked into the wire methods: the protocol itself defines *exchanges*, *queues* and *bindings* as first-class protocol objects with declare/delete methods. That is the defining property of 0-9-1: **the messaging topology is part of the protocol**.

The AMQP Working Group stopped revising the 0-9-1 line after this release — its later work became AMQP 1.0, a different protocol — so 0-9-1 is effectively **frozen/withdrawn** as a standards-track document: there is no 0-9-2, no errata process in the original group, and no ISO/OASIS blessing. What plays that role today is the **RabbitMQ-hosted errata** document, which is the de-facto normative interpretation for anyone who wants to interoperate with RabbitMQ.

Three artifacts define it in practice:

1. **The XML spec** — machine-readable, one `<class>` per protocol class, one `<method>` per method, each with an `index` (the ID on the wire) and the ordered `<field>` list. This is what you implement against. RabbitMQ publishes two variants:
   - [amqp0-9-1.xml](https://www.rabbitmq.com/resources/specs/amqp0-9-1.xml) — the original, exactly as published.
   - [amqp0-9-1.extended.xml](https://www.rabbitmq.com/resources/specs/amqp0-9-1.extended.xml) — the original **plus RabbitMQ's added methods**: `confirm.select`/`confirm.select-ok`, `exchange.bind`/`bind-ok`, `exchange.unbind`/`unbind-ok`, `basic.nack`, server-sent `basic.ack`/`basic.nack`/`basic.cancel`, `connection.blocked`/`unblocked`, `connection.update-secret`/`update-secret-ok`, and the un-deprecation of `exchange.declare{auto-delete}` and `exchange.declare{internal}`.
2. **The PDF spec** — the prose: data types, framing rules, grammar. Useful for rules the XML cannot express (bit packing order, content framing).
3. **RabbitMQ's errata** — [AMQP 0-9-1 Errata](https://www.rabbitmq.com/amqp-0-9-1-errata), 30 numbered ambiguities with RabbitMQ's interpretation. This is where you learn which of two spec statements is the one that matters. §11.1 summarises all 30.

---

### 14.3 AMQP 1.0: a different protocol, not a newer version

- **Standard**: [OASIS AMQP 1.0](https://docs.oasis-open.org/amqp/core/v1.0/os/amqp-core-complete-v1.0-os.html), also ISO/IEC 19464:2014.
- **Origin**: started at JPMorgan Chase; development moved to an OASIS technical committee; the OASIS standard was released October 2012 (per [Microsoft's AMQP 1.0 overview](https://learn.microsoft.com/en-us/azure/service-bus-messaging/service-bus-amqp-overview)).
- **Model**: `connection` → `session` → `link` (sender→receiver). **No exchange, queue or binding is defined by the specification.** The 1.0 spec is *broker-model independent*: it defines sources and targets by address and leaves what sits behind an address to the implementation.
- **Spec parts** (all under `https://docs.oasis-open.org/amqp/core/v1.0/os/`): `amqp-core-overview-v1.0-os.xml`, `-types-`, `-transport-`, `-messaging-`, `-transactions-`, `-security-`.

Details in §10.

---

### 14.4 Who speaks what

| Product | AMQP 0-9-1 | AMQP 1.0 | Evidence |
|---|---|---|---|
| **RabbitMQ** (core broker) | Native, primary dialect | Native in the core broker | "RabbitMQ core broker implements the AMQP 1.0 specification and AMQP 0-9-1 specification with a number of AMQP 0-9-1 extensions" — [docs: compatibility](https://www.rabbitmq.com/docs/specification) |
| **Azure Service Bus** | no | Yes, "primary means of communication" | [Azure Service Bus AMQP 1.0 support](https://learn.microsoft.com/en-us/azure/service-bus-messaging/service-bus-amqp-overview) |
| **Apache ActiveMQ Artemis** | no | Yes; default acceptors on ports `61616` and `5672`; SASL PLAIN/ANONYMOUS/GSSAPI | [Artemis AMQP guide](https://artemis.apache.org/components/artemis/documentation/latest/amqp.html) |
| **Apache Qpid** (broker + Proton client libraries, Dispatch Router) | Qpid Broker-J historically spoke 0-9-1-ish (`AMQPLAIN` is named after it) | Yes; Proton is a reference 1.0 stack | RabbitMQ `rabbit_auth_mechanism_amqplain` comment: "AMQPLAIN, as used by Qpid Python test suite"; Proton listed in Microsoft's client list |
| Any AMQP 1.0 stack | — | Java (Qpid Proton-J), C/C++ (Proton-C, uAMQP), Go (azure-go-amqp, Proton-Go), .NET (AMQP.NET Lite), JavaScript (rhea) | [Microsoft's listed clients](https://learn.microsoft.com/en-us/azure/service-bus-messaging/service-bus-amqp-overview) |

Practical takeaway: **if you want maximum interop across vendors, that is AMQP 1.0. If you want the RabbitMQ topology model on the wire (exchanges, queues, bindings, `basic.*`), that is AMQP 0-9-1.**

---

## 15. References

Primary sources actually fetched and used while writing this document.

**AMQP 0-9-1 specification and machine-readable artifacts**

- AMQP 0-9-1 specification XML (original): <https://www.rabbitmq.com/resources/specs/amqp0-9-1.xml>
- AMQP 0-9-1 specification XML with RabbitMQ extensions: <https://www.rabbitmq.com/resources/specs/amqp0-9-1.extended.xml>
- AMQP 0-9-1 specification PDF: <https://www.rabbitmq.com/resources/specs/amqp0-9-1.pdf>
- Specification repository (PDF, XML, errata, reference PDF): <https://github.com/rabbitmq/amqp-0.9.1-spec>
- RabbitMQ, "AMQP 0-9-1 Protocol Specification" (downloads and 1.0/0-9-1 distinction): <https://www.rabbitmq.com/amqp-0-9-1-protocol>
- RabbitMQ, "AMQP 0-9-1 Errata": <https://www.rabbitmq.com/amqp-0-9-1-errata>
- RabbitMQ, "Compatibility and Conformance" / spec differences: <https://www.rabbitmq.com/docs/specification> and <https://www.rabbitmq.com/docs/spec-differences>
- RabbitMQ, "AMQP 0-9-1 Protocol Extensions": <https://www.rabbitmq.com/docs/extensions>

**RabbitMQ source code (behavioural ground truth)**

- `deps/rabbit_common/include/rabbit_framing.hrl` — frame-type, reply-code and `FRAME_MIN_SIZE` constants: <https://github.com/rabbitmq/rabbitmq-server/blob/main/deps/rabbit_common/include/rabbit_framing.hrl>
- `deps/rabbit_common/include/rabbit.hrl` — `EMPTY_FRAME_SIZE = 8`: <https://github.com/rabbitmq/rabbitmq-server/blob/main/deps/rabbit_common/include/rabbit.hrl>
- `deps/rabbit_common/src/rabbit_framing_amqp_0_9_1.erl` — generated method/field/property encoders, `method_id/1`, `method_has_content/1`: <https://github.com/rabbitmq/rabbitmq-server/blob/main/deps/rabbit_common/src/rabbit_framing_amqp_0_9_1.erl>
- `deps/rabbit_common/src/rabbit_binary_generator.erl` — frame construction, content-body splitting, `build_heartbeat_frame/0`: <https://github.com/rabbitmq/rabbitmq-server/blob/main/deps/rabbit_common/src/rabbit_binary_generator.erl>
- `deps/rabbit_common/src/rabbit_binary_parser.erl` — field-table tag parsing, UTF-8 validation: <https://github.com/rabbitmq/rabbitmq-server/blob/main/deps/rabbit_common/src/rabbit_binary_parser.erl>
- `deps/rabbit/src/rabbit_reader.erl` — protocol-header parsing, version negotiation, `tune`/`tune-ok` validation: <https://github.com/rabbitmq/rabbitmq-server/blob/main/deps/rabbit/src/rabbit_reader.erl>
- `deps/rabbit/src/rabbit_channel.erl` — method dispatch, `immediate=true` and `prefetch_size` rejections, `channel.flow`, `confirm.select`/`tx.select` guards, `basic.return`: <https://github.com/rabbitmq/rabbitmq-server/blob/main/deps/rabbit/src/rabbit_channel.erl>
- `deps/rabbit/src/rabbit_vhost.erl` — pre-declared exchanges and their durability/internal flags: <https://github.com/rabbitmq/rabbitmq-server/blob/main/deps/rabbit/src/rabbit_vhost.erl>
- `deps/rabbit/src/rabbit_exchange_type_headers.erl` — `x-match` values and matching: <https://github.com/rabbitmq/rabbitmq-server/blob/main/deps/rabbit/src/rabbit_exchange_type_headers.erl>
- `deps/rabbit/src/rabbit_auth_mechanism_plain.erl` and `rabbit_auth_mechanism_amqplain.erl` — SASL response parsing: <https://github.com/rabbitmq/rabbitmq-server/blob/main/deps/rabbit/src/rabbit_auth_mechanism_plain.erl> and <https://github.com/rabbitmq/rabbitmq-server/blob/main/deps/rabbit/src/rabbit_auth_mechanism_amqplain.erl>
- `deps/rabbit/priv/schema/rabbit.schema` — `frame_max` 131072 / `initial_frame_max` 4096-in-schema vs 8192-in-code, heartbeat mapping: <https://github.com/rabbitmq/rabbitmq-server/blob/main/deps/rabbit/priv/schema/rabbit.schema>

**RabbitMQ documentation** (fetched as markdown from `rabbitmq/rabbitmq-website`)

- Heartbeats and TCP keepalives: <https://www.rabbitmq.com/docs/heartbeats>
- Consumer acknowledgements and publisher confirms: <https://www.rabbitmq.com/docs/confirms>
- Consumer prefetch: <https://www.rabbitmq.com/docs/consumer-prefetch>
- Negative acknowledgements: <https://www.rabbitmq.com/docs/nack>
- Consumers (incl. single active consumer): <https://www.rabbitmq.com/docs/consumers>
- Consumer priorities: <https://www.rabbitmq.com/docs/consumer-priority>
- Consumer cancel notification: <https://www.rabbitmq.com/docs/consumer-cancel>
- Exchanges (types, default exchange, pre-declared, bindings): <https://www.rabbitmq.com/docs/exchanges>
- Queues (durability, temporary, exclusive, x-arguments): <https://www.rabbitmq.com/docs/queues>
- Dead lettering: <https://www.rabbitmq.com/docs/dlx>
- Time-to-live: <https://www.rabbitmq.com/docs/ttl>
- Queue length limits and overflow: <https://www.rabbitmq.com/docs/maxlength>
- Priority queues: <https://www.rabbitmq.com/docs/priority>
- Streams: <https://www.rabbitmq.com/docs/streams>
- Quorum queues: <https://www.rabbitmq.com/docs/quorum-queues>
- Connections and client/server capabilities: <https://www.rabbitmq.com/docs/connections>
- Blocked connection notifications: <https://www.rabbitmq.com/docs/connection-blocked>
- Access control and authentication mechanisms: <https://www.rabbitmq.com/docs/access-control>
- Virtual hosts: <https://www.rabbitmq.com/docs/vhosts>
- Flow control: <https://www.rabbitmq.com/docs/flow-control>
- Limits: <https://www.rabbitmq.com/docs/limits>
- Networking and ports: <https://www.rabbitmq.com/docs/networking>
- Broker semantics (`tx`): <https://www.rabbitmq.com/docs/semantics>
- AMQP 1.0 in RabbitMQ, outcomes mapping, AMQP 1.0 vs 0-9-1: <https://www.rabbitmq.com/docs/amqp>
- Deprecated features (global QoS): <https://www.rabbitmq.com/docs/deprecated-features>

- Direct Reply-To (pseudo-queue, at-most-once replies): <https://www.rabbitmq.com/docs/direct-reply-to>
- RabbitMQ tutorials (work queues, pub/sub, routing, topics, RPC, confirms): <https://www.rabbitmq.com/tutorials>
- Delayed message exchange plugin: <https://github.com/rabbitmq/rabbitmq-delayed-message-exchange>
- Classic queues (reply-queue buffering): <https://www.rabbitmq.com/docs/classic-queues>

**AMQP 1.0 (OASIS)**

- AMQP 1.0 complete specification: <https://docs.oasis-open.org/amqp/core/v1.0/os/amqp-core-complete-v1.0-os.html>
- Part 0 Overview (XML): <https://docs.oasis-open.org/amqp/core/v1.0/os/amqp-core-overview-v1.0-os.xml>
- Part 1 Types (XML): <https://docs.oasis-open.org/amqp/core/v1.0/os/amqp-core-types-v1.0-os.xml>
- Part 2 Transport (XML): <https://docs.oasis-open.org/amqp/core/v1.0/os/amqp-core-transport-v1.0-os.xml>
- Part 3 Messaging (XML): <https://docs.oasis-open.org/amqp/core/v1.0/os/amqp-core-messaging-v1.0-os.xml>
- Part 4 Transactions (XML): <https://docs.oasis-open.org/amqp/core/v1.0/os/amqp-core-transactions-v1.0-os.xml>
- Part 5 Security (XML): <https://docs.oasis-open.org/amqp/core/v1.0/os/amqp-core-security-v1.0-os.xml>
- AMQP 1.0 standard page: <https://www.oasis-open.org/standard/amqp/>

**Other brokers / standards**

- Microsoft Learn, "AMQP 1.0 support in Azure Service Bus": <https://learn.microsoft.com/en-us/azure/service-bus-messaging/service-bus-amqp-overview>
- Apache ActiveMQ Artemis, "AMQP": <https://artemis.apache.org/components/artemis/documentation/latest/amqp.html>
- ISO/IEC 19464:2014 (AMQP 1.0): <https://www.iso.org/standard/64955.html>
- IETF RFC 4422 (SASL): <https://datatracker.ietf.org/doc/html/rfc4422>
- IETF RFC 4616 (SASL PLAIN): <https://datatracker.ietf.org/doc/html/rfc4616>

---

## Notes on certainty

- The **`frame-heartbeat` value** is the only place where the primary sources flatly contradict each other (PDF type list 4 vs XML and all implementations 8). Verified against the XML constant, the RabbitMQ header, the generator code, and erratum #29 — **8 is correct in practice**.
- **RabbitMQ's `channel_max` default** is documented as 2047 in `docs/limits` but the config schema comment says 0 ("no limit"); older releases have sent different values. Always read it from `connection.tune`. Likewise `initial_frame_max` is 8192 in the docs/constants but the schema comment shows 4096.
- **Field-table tag semantics** (`s` = int16, `l` = signed, `x` = byte array) follow RabbitMQ/Qpid, not the 0-9-1 grammar. Both are documented so you can recognise a spec-conformant-but-incompatible peer.
- **`connection.secure`/`secure-ok`** is partially specified; no modern RabbitMQ mechanism uses it. Treat as challenge-response and do not implement unless you need `RABBIT-CR-DEMO`.
- The **byte samples** in §9.10 are derived from the spec field order and cross-checked against RabbitMQ's generated encoder, not captured from a live socket; treat them as golden encodings of the documented fields, with illustrative values.
- **AMQP 1.0 details** are from the OASIS XML parts; where broker-specific behaviour is described (RabbitMQ's SASL requirement, Artemis's subscription-by-link semantics, Service Bus's WebSocket transport), it is labelled as such.
