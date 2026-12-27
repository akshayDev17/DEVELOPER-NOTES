# M1 · Origins — why a log, when a broker already exists

> **Module question:** Why does a log exist when a message broker already does fan-out, and what does it take to turn one into a partitioned, replicated log?
> **Domain spine:** `page-views` events (200,000 per second at peak) $\rightarrow$ a partitioned, replicated Kafka topic $\rightarrow$ consumer groups (feed builder, abuse detector, search indexer, log store, and later an ML team).

---

## Table of contents

- [1. The baseline: the message broker we already built](#1-the-baseline-the-message-broker-we-already-built)
- [2. Where the broker strains: the nature of activity data](#2-where-the-broker-strains-the-nature-of-activity-data)
- [3. Doubt 1 — the broker already does fan-out, so why not bind one queue per reader?](#3-doubt-1--the-broker-already-does-fan-out-so-why-not-bind-one-queue-per-reader)
- [4. Doubt 2 — then stop deleting: keep every event and let each reader remember how far it got](#4-doubt-2--then-stop-deleting-keep-every-event-and-let-each-reader-remember-how-far-it-got)
- [5. Conclusion from Doubt 2 — the workload needs a log engine, not a queue engine](#5-conclusion-from-doubt-2--the-workload-needs-a-log-engine-not-a-queue-engine)
- [6. Doubt 3 — one log on one machine: what happens when it is too hot, too big, or the machine dies?](#6-doubt-3--one-log-on-one-machine-what-happens-when-it-is-too-hot-too-big-or-the-machine-dies)
- [7. Conclusion from Doubt 3 — a single log engine becomes a distributed system](#7-conclusion-from-doubt-3--a-single-log-engine-becomes-a-distributed-system)
- [8. The architecture we just uncovered — assembling the puzzle](#8-the-architecture-we-just-uncovered--assembling-the-puzzle)
- [9. The philosophical kernel and hence the Kafka protocol](#9-the-philosophical-kernel-and-hence-the-kafka-protocol)

---

## 1. The baseline: the message broker we already built
  - AMQP 0-9-1 ended with a complete answer to *"one program needs work done, and it should not wait for it"*:
    - a publisher emits to an **exchange**; **bindings** copy the message into one **queue** per interested service
    - the broker **pushes** each message to a consumer, throttled by **prefetch** (`basic.qos`)
    - the consumer **acks** each delivery by its `delivery-tag`; the broker then **deletes** the message
    - a crash before the ack → the message goes back to the head of the queue and is redelivered
  - the assumption under all of it: **a message is a unit of work** — it is done once, by one worker, and then it is forgotten
  - for commands ("send this receipt", "charge this card", "resize this image") that assumption is exactly right

![AMQP 0-9-1 Baseline Message Broker Architecture](initial-state-amqp-broker-cream.jpg)

## 2. Where the broker strains: the nature of activity data
  - a large social site records what its users *do*: every page view, search, click, ad impression, profile visit — plus its own operational exhaust (service logs, metrics)
    - this is where the log-centric architecture came from: LinkedIn encountered this exact challenge when scaling activity streams (Kreps, Narkhede, Rao, *"Kafka: a Distributed Messaging System for Log Processing"*, NetDB 2011)
  - **the running example for this whole document:** one stream of `page-views` events, say **200,000 events per second** at peak (an illustrative number), each a small record: `{user: 42, page: "/jobs/123", at: 1735123456789}`
  - who reads that stream:
    - **the feed builder** — updates "people also viewed" within seconds; real-time
    - **the abuse detector** — flags scraping bots; real-time, but slow per event (heavy models)
    - **the search indexer** — keeps popularity scores fresh; minutes behind is fine
    - **the ML & audit team** — needs access to *the last 7 days* of events to train models, run backtests, or replay past streams after bug fixes
  - notice what kind of thing a page view is:
    - it is not a command to anyone; it is a **fact** — *"user 42 viewed /jobs/123 at 12:30:56"*
    - nobody "completes" a fact; many readers each **use** it, independently, at their own speed
    - some readers are not running right now (a job paused for a day), and some do not exist yet (the ML team)

![AMQP Baseline Conflicts & Problematic Assumptions](section2-amqp-conflicts-slashed-cream.jpg)

## 3. Doubt 1 — the broker already does fan-out, so why not bind one queue per reader?
  - the engineer's immediate reach: a fanout exchange `page-views`, three bound queues (`feed`, `abuse`, `search`), one consumer pool per queue — exactly [AMQP 0-9-1 M6 §4 The Mechanism of Routing](../../../amqp-0-9-1/modules/m6-routing/README.md#4-the-mechanism-of-routing--how-a-message-moves-from-exchange-to-queue)
  - **walk 200,000 events/second through it:**
    - <a id="problem-copies-per-reader"></a>**every reader multiplies the broker's work.**
      - the broker appends a reference to the message into every bound queue, without copying the payload ([AMQP 0-9-1 M6 §4 The Mechanism of Routing](../../../amqp-0-9-1/modules/m6-routing/README.md#4-the-mechanism-of-routing--how-a-message-moves-from-exchange-to-queue)), and each queue keeps its own entry, its own position, its own ready/unacked state for that message. 
      - Each bound queue belongs to one disjoint application (e.g., Feed, Abuse, Search), NOT one per worker instance. A worker pool of the same application shares its single queue via competing consumers (round-robin), while distinct applications MUST each have their own separate queue bound to the fanout exchange ([AMQP 0-9-1 M8 §5 Sharing one queue across a worker pool](../../../amqp-0-9-1/modules/m8-consuming/README.md#5-sharing-one-queue-across-a-worker-pool)). 
      - The fanout appends a reference to each message into all 3 queues.
      - **3 readers → 600,000 queue entries per second** to create, track and later remove. 
      - **A fourth reader adds another 200,000**.
    - <a id="problem-ack-bookkeeping"></a>**every delivery is an expensive bookkeeping state machine.** 
      - Each of those deliveries gets a `delivery-tag`, sits in an unacked tracking ledger, waits for a `basic.ack` frame over TCP, and is then deleted from storage — [AMQP 0-9-1 M8 §2 Settling the delivery](../../../amqp-0-9-1/modules/m8-consuming/README.md#2-settling-the-delivery--basicack-basicnack-basicreject). 
      - **The CPU bottleneck is NOT streaming raw bytes over the wire — it is managing per-message state.**
        - Streaming 200 MB/s of raw bytes over network sockets is straightforward for OS kernels using DMA.
        - What chokes the broker is executing 4 separate state mutations for every single (message, reader) pair: `Enqueue` → `Deliver` (assign `delivery-tag`, insert into unacked tracking table) → `ACK` (lookup tag in table, remove entry) → `Delete` (update queue pointers, schedule disk/RAM garbage collection).
        - At 600,000 deliveries per second, that requires **2.4 million random memory and index updates per second**.
        - The broker's cost grows as **`events × readers`**, turning a 200,000 msg/sec input stream into millions of state updates that starve the CPU and disk indexes.
    - <a id="problem-slow-reader"></a>**the slow reader is a time bomb.** 
      - A reader that is paused for a day — a job that is switched off overnight, say — keeps its queue growing all that time: 200,000 × 86,400 = **17,280,000,000 messages** waiting by the time it wakes. 
      - A broker queue is designed to be a short buffer that stays near-empty; holding a day of data means paging it to disk, and a broker under memory pressure **throttles its publishers** (RabbitMQ's memory alarm blocks publishing connections). 
      - One reader that is *allowed* to be slow ends up slowing down the producer — and with it, every other reader.
    - <a id="problem-delete-on-ack"></a>**reading destroys — forcing an ugly dual-system workaround.** 
      - Once `Feed` or `Abuse` acks event #1041, it is permanently erased from the broker:
        - The ML team arriving next month cannot see last week's training data — nothing was kept for a reader that did not yet exist.
        - If a bug ships in `Abuse` that mis-scores events for 3 hours, fixing the bug doesn't fix past data — those 3 hours of ACKed events cannot be re-read.
      - **The standard industry workaround at the time:** Add a 4th queue (`hdfs_sink`) that reads events live and dumps raw files into an external data lake (Hadoop / S3).
      - **Why this workaround sucked:**
        1. It increased work to **800,000 queue entries/sec** (making the CPU bottleneck worse).
        2. It forced companies to operate **two separate infrastructure stacks** (AMQP for real-time messaging + Hadoop/S3 for historical batch analytics).
        3. Real-time apps used AMQP queues while ML apps used Hadoop files, splitting data paradigms and forcing duplicate pipelines.
  - **in short:** the broker's core assumption — *a message is work, done once, then forgotten* — is the exact opposite of this workload's shape: *a fact, used many times, by readers who arrive and progress independently*

![AMQP Broker Straining Under Activity Data (200,000 events/sec)](section2-amqp-straining-cream.jpg)

## 4. Doubt 2 — then stop deleting: keep every event and let each reader remember how far it got
  - this one sentence turns out to redesign everything. Follow its consequences one at a time.
  - **consequence 1 — the line becomes a log.**
    - if reading never removes anything, then nothing ever leaves the front of the line; new events only ever arrive at the back
    - nothing is updated in place either — a page view that happened never "changes"
    - a sequence that is only ever appended to, in arrival order, and never edited, is a **log** — the same structure a database keeps as its write-ahead log, or a server keeps as its access log
    - each entry gets a number in arrival order — 0, 1, 2, … — its **offset**: *the 1042nd event in this log is at offset 1041*, forever
  - **consequence 2 — a reader's whole state collapses to one number.**
    - in the queue, "how far did the feed builder get?" was a *set*: which deliveries are unacked, which tags are outstanding, which messages were requeued
    - in a log, nothing moves and the reader reads in order — so if it has processed offset 1041, then it has processed everything at or before 1041
    - so "how far did I get" is **one integer: the offset of the next event to read** — 1042
    - 4 readers = **4 integers**, instead of 800,000 state changes per second. A fifth reader costs the system one more integer.
      <details>
      <summary>What this costs — the queue features that one number cannot express</summary>

      - **no per-message ack or reject.** A position says "everything before 1042 is done". It cannot say "1041 failed, but 1042–1050 are done" — the AMQP `basic.nack(requeue=true)` of a single message ([AMQP 0-9-1 M8 §2 Settling the delivery](../../../amqp-0-9-1/modules/m8-consuming/README.md#2-settling-the-delivery--basicack-basicnack-basicreject)) has no equivalent
      - **no broker-side redelivery or dead-lettering.** A poison event at offset 1041 is the reader's problem: skip it, retry it in place, or copy it to a separate "dead-letter" log itself ([M16 §10 Retry and dead-letter handling](../m16-patterns/README.md#10-retry-and-dead-letter-handling-kafka-has-no-built-in-dlq) — a log engine has no built-in DLQ)
      - **no per-message parallelism inside one ordered line.** Two workers cannot split one log message-by-message without bringing the per-message state back — Doubt 3 solves sharing a different way
      - that is the trade: the reader gives up per-message flexibility, and in exchange the system's cost stops growing with events × readers

      </details>
    - who keeps that number? The reader can keep it itself — or, so that a restarted reader can resume, hand it to the system to store (that is [M9 §8 Remembering how far the group got](../m9-consuming/README.md#8-remembering-how-far-the-group-got--offsetcommit-and-offsetfetch), and the system stores it… in a log)
  - **consequence 3 — the reader should pull, not be pushed.**
    - Pushing requires the broker to track per-consumer windows (AMQP `basic.qos`) and pace backlogs for readers running at vastly different speeds — from real-time to paused for a day.
    - With a log, the reader simply **pulls** at its own pace: *"give me what you have from offset 1042, up to 1 MB"* — the broker tracks zero per-consumer delivery state.
    - <a id="problem-pull-spin"></a>**The polling dilemma & long polling:** To prevent caught-up readers from spinning CPU on empty pull responses, the fetch request uses a **long poll** (*"wait up to 500 ms at the broker until at least 64 KB is ready"* — [M9 §1 Asking for records without spinning](../m9-consuming/README.md#1-asking-for-records-without-spinning--the-fetch-request)'s `maxWaitMs` / `minBytes`).
  - **consequence 4 — the log lives on disk, and that is fine.**
    - a log that holds 7 days of 200,000 events/second is 120 billion events — terabytes. That cannot live in RAM
    - *"but disks are slow"* — **random** disk access is slow. A log is never accessed randomly:
      - writes only ever **append at the tail** — purely sequential
      - real-time readers read **just behind the tail** — data that was written moments ago, which the operating system's page cache still holds in memory
      - batch readers do **long sequential scans** — the access pattern disks are best at
      - Benchmarks on a six-disk array measured the gap: "the performance of linear writes … is about 600MB/sec but the performance of random writes is only about 100k/sec–a difference of over 6000X"
    - so the [slow-reader time bomb](#problem-slow-reader) disappears: a reader that is a day behind is not "a deep queue the broker must manage" — it is just a reader positioned further back in a file. It costs disk space, nothing else, and it slows no one down
  - **consequence 5 — deletion is decoupled from reading.**
    - if reading never deletes, something else must, or the disk fills up
    - the rule becomes **retention**: keep the last 7 days (or the last 500 GB), and delete whatever is older
    - store the log as a series of files ("segments"), and retention is deleting the oldest *file* — one cheap operation for millions of events, instead of millions of individual deletes
    - a variant: for a log of "latest value per key" data (user profile updates), keep at least the newest record for each key and discard older ones — **compaction** ([M6 §6 If reading deletes nothing, what does](../m6-log-model/README.md#6-if-reading-deletes-nothing-what-does--retention-compaction-tombstones-deleterecords))
    - and [the ML team](#problem-delete-on-ack) gets its 7 days for free; the buggy abuse detector **rewinds** its offset 3 hours and re-reads
  - **consequence 6 — store the bytes the producer sent, and send those same bytes to readers.**
    - the broker never edits a stored event, so it has no reason to decode and re-encode one
    - if producer, disk and reader all share one binary format, the broker can append what arrives and later hand the same bytes to a reader straight from the file — the operating system can copy file → socket without the bytes ever entering the broker's own memory (`sendfile(2)`, "zero-copy")
      <details>
      <summary>Why AMQP cannot use zero-copy and must load messages into broker memory</summary>

      - **Incoming Unpacking:** On `basic.publish`, the AMQP broker receives separate Method, Content-Header, and Body frames over TCP. It must parse the Header frame in user-space RAM to extract routing keys, headers tables, and delivery properties.
      - **Outgoing Frame Construction:** On delivery, the broker **cannot** send the publisher's raw bytes to a consumer. It must construct a brand-new `basic.deliver` frame header containing consumer-specific fields generated on the fly: `delivery_tag`, `consumer_tag`, and the `redelivered` bit.
      - **Copy & Context Switch Overhead:** Every delivery forces CPU context switches and memory copies: Kernel Socket Buffer → Broker User-Space RAM (to parse `basic.publish`) → Broker User-Space RAM (to build `basic.deliver` header) → Kernel Socket Buffer. Zero-copy (`sendfile(2)`) is impossible because the header bytes sent over the wire differ for every consumer subscription.

      </details>
    - and producers send events in **batches**, so a batch can be compressed as a unit and stays compressed on disk and on the wire — [M7 The record batch](../m7-record-batch/README.md) is that format, the *record batch*
  - **"why not just a database table, then?"** — AMQP 0-9-1 Origins (Doubt 2) rejected SQL for a queue because of the *claim*: an atomic update per message, contended by every worker. A log has no claim and no update at all — only appends and range reads by position. A relational table would charge for row updates, secondary indexes, per-row locks and MVCC versions that a log never uses; and finding "offset 1042" needs no B-tree — a small, sparse index from offset to file position is enough.

![Single-Machine Log Engine Architecture](section4-single-machine-log-engine-cream.jpg)

<a id="conclusion-doubt-2"></a>
## 5. Conclusion from Doubt 2 — the workload needs a log engine, not a queue engine

**We have now officially discarded the traditional message queue for activity streams.** 

Queues are built for ephemeral task distribution (do a unit of work once, ACK it, and delete it). For streams of facts, trying to bend a queue engine to fit leads to CPU state churn, memory alarms, and duplicate storage workarounds. 

We replace the queue engine model entirely with a **Log Engine** built on these core principles:

  - **an append-only, ordered log with numbered positions (offsets)** — nothing moves, nothing is updated; solves [delete-on-ack](#problem-delete-on-ack)
  - **no Exchanges or routing bindings** — publishers write directly to a named log (topic); the broker does zero exchange routing, binding evaluation, or message copying
  - **reader-owned position: one integer per reader** — solves [per-message ack bookkeeping](#problem-ack-bookkeeping) and makes [each extra reader](#problem-copies-per-reader) cost one integer instead of a copy of the stream's state
  - **pull, with a long poll** — each reader sets its own pace; solves the [push-to-a-paused-reader problem](#problem-slow-reader) without the [polling dilemma](#problem-pull-spin)
  - **disk-resident, sequential access, served from the page cache** — depth is free; a slow reader slows nobody
  - **retention by time or size (and compaction), not by consumption** — deleting old files, not individual messages; replay and late readers come free
  - **one binary format shared by producer, disk and reader, written in compressed batches** — no re-encoding, zero-copy reads
  - **This is the log engine.**

![Queue Engine vs Log Engine Architectural Comparison](section5-queue-vs-log-comparison-cream.jpg)

## 6. Doubt 3 — one log on one machine: what happens when it is too hot, too big, or the machine dies?
  - <a id="problem-hot-log"></a>**too hot or too big for one machine.**
    - one log is one sequence of appends, on one disk, behind one network card. At some point 200,000 events/second (or 7 days of them) exceeds what one machine holds or moves
    - the fix: **split the stream into several independent logs** under one name. The name is a **topic** (`page-views`); each independent log is a **partition** (`page-views-0` … `page-views-11`); each partition has its own offsets starting at 0
    - partitions live on different **broker server machines**, so the topic's storage, network throughput, and I/O scale horizontally across the broker cluster
    - **the cost: order exists only inside a partition.** Offset 1041 in partition 3 and offset 1041 in partition 7 have no "before/after" relationship
      - which order does the feed builder actually need? *All of user 42's events in order* — not a global order of every user's clicks
      - so send every event **with the same key to the same partition**: `partition = hash(user_id) mod 12`. Order per key is kept; total order is not needed
      - <span style="color:red">**Thought probe:** Changing the partition count $N$ in standard `hash(key) % N` breaks key routing for future events. To minimize key remapping when scaling partitions live, consider Jump Consistent Hashing (`jump_consistent_hash(key, N)`):</span>
        - <span style="color:red">When adding the 13th partition ($P_{12}$): $\approx 92.3\%$ ($\frac{12}{13}$) of `user_id`s stay in their original partitions (mapping never moves).</span>
        - <span style="color:red">Only $\approx 7.7\%$ ($\frac{1}{13}$) of `user_id`s "flock" to new Partition 12, drawn evenly from across the existing 12 partitions.</span>
    - **who computes that hash?** In AMQP 0-9-1, the *broker* decided where a message went (exchange + bindings + routing key). \
    Here the **producer** names the partition itself, and the broker enforces nothing about keys ([M8 §4 Which partition](../m8-producing/README.md#4-which-partition--the-producer-chooses))
      - why not let the broker decide? Routing in the broker means the broker must read every event's key and evaluate rules on the hot path; keeping the broker ignorant of contents is what lets it [append and serve bytes without decoding them](#conclusion-doubt-2)
      - so all the flexibility of AMQP's exchanges (topic patterns, headers matching) is gone from the broker, on purpose; a reader that only wants some events reads them all and filters ([M16 Practical patterns](../m16-patterns/README.md))
  - <a id="problem-sharing-reads"></a>**one reader is not one process.** The abuse detector is slow per event; it runs 10 instances. How do 10 instances share one stream? *(basically: how multiple worker instances of the same service cooperatively share reading one event stream without duplicating work)*
    - AMQP 0-9-1's answer was a **shared worker pool on one queue**: all 10 `AbuseDetector` instances consume from `abuse_queue`, and the broker hands messages out round-robin, tracking per-message delivery state for each worker
    - but a claim per message is exactly the per-message state [Doubt 2 just removed](#problem-ack-bookkeeping). Bringing it back would bring back its cost
    - the fix: share **whole partitions** instead of messages. Each of the 12 partitions is read by **exactly one** of the 10 instances at a time; that instance owns the partition's position (one integer, still)
      - this group of instances, reading as one logical reader, is a **consumer group** (`abuse-detector`)
      - **concrete example (10 workers sharing 12 partitions):** Worker 1 reads P0 & P1; Worker 2 reads P2 & P3; Workers 3–10 read P4–P11 (1 partition each). Each worker tracks only 1 offset integer per partition it owns.
      - **parallelism is capped by partitions**: 12 partitions → at most 12 busy instances; a 13th sits idle
      - **different applications are different groups**: `feed-builder`, `abuse-detector`, `search-indexer` each read *all* partitions, each with its own positions — publish/subscribe, with **no copies** of anything
    - **new questions this raises, with no answer yet inside the log engine:**
      - who decides which instance owns which partition — and who notices when an instance dies, or a new one starts, and **re-divides** them? → something must coordinate each group: a **group coordinator** ([M9 §5 Sharing partitions in a group](../m9-consuming/README.md#5-sharing-partitions-in-a-group--the-classic-group-protocol))
      - when partition 7 moves from a dead instance to a live one, where does the new owner start? → the group's positions must be **stored somewhere durable** ([M9 §8 Remembering how far the group got](../m9-consuming/README.md#8-remembering-how-far-the-group-got--offsetcommit-and-offsetfetch))

![Topic Partitioning & Consumer Group Partition Ownership](section6a-partitioning-consumer-groups-cream.jpg)

  - <a id="problem-machine-death"></a>**when a broker server holding a partition dies.** Its disk is gone, and with it every event in that partition that no one has read.
    - the fix: keep **copies (replicas)** of each partition on other machines
    - which copy takes writes? Exactly the reasoning of AMQP 0-9-1 Origins (Doubt 3): an ordered line can have only **one writer**, or two machines each assign "offset 1042" to different events. So each partition has one **leader** that accepts all appends, and **followers** that copy it
    - how does a follower copy? It needs "everything after my last offset, in order" — which is **exactly what a reader asks for**. So a follower *is* a reader: it sends the same pull request a consumer sends, marked "I am broker 2" ([M6 §2 Keeping copies identical](../m6-log-model/README.md#2-keeping-copies-identical--leader-followers-isr-and-the-fetch-that-replicates)). No separate replication protocol
    - when is an event **safe**? When the followers that are keeping up (the **in-sync replicas**, ISR) have it too. The offset below which every in-sync replica has the data is the **high watermark**; readers are only shown events below it, so no reader sees an event that could vanish in a failover ([M6 §4 What may a reader see](../m6-log-model/README.md#4-what-may-a-reader-see--three-offsets))
    - how long does the producer wait before it is told "done"? It chooses: no answer at all, the leader's own write, or every in-sync replica (`acks`, [M6 §5 When is a write safe](../m6-log-model/README.md#5-when-is-a-write-safe--acks-mininsyncreplicas-and-committed)) — the durability contract AMQP 0-9-1 needed publisher confirms for, chosen per request here
    - who decides that a leader is dead, picks a new one from the ISR, and tells everyone? → a **controller**, whose decisions are themselves stored as… a replicated log (KRaft, [M6 §9 Who decides leaders](../m6-log-model/README.md#9-who-decides-leaders--kraft-the-metadata-log)). A leader that missed the memo must be stoppable → a **leader epoch** that increases on every change ([M6 §3 Stopping a stale leader](../m6-log-model/README.md#3-stopping-a-stale-leader--the-leader-epoch))
  - <a id="problem-finding-the-leader"></a>**the client must find the leader.** With 12 partitions × 3 replicas spread over many brokers, where does a producer send the append for partition 7?
    - AMQP 0-9-1 Origins (Doubt 3) put an L7 load balancer in front of the queue servers. Here a proxy in the path would add a network hop to every byte and break [zero-copy](#conclusion-doubt-2)
    - instead: **any broker can answer a metadata question** — *"which brokers exist, and who leads each partition of `page-views`?"* — and the client then connects **directly** to each leader ([M5 §3 Where is the data](../m5-conversation/README.md#3-where-is-the-data--bootstrap-and-the-metadata-request)–[M5 §5 Keeping the map fresh](../m5-conversation/README.md#5-keeping-the-map-fresh--caching-refreshing-and-routing)). When a leader moves, the old one answers "not the leader", and the client asks again
  - <a id="problem-retry-duplicates"></a>**retries write duplicates.** A producer sends a batch; the leader appends it; the answer is lost in a network blip. The producer cannot tell "never arrived" from "arrived, answer lost" (the Two Generals problem from AMQP 0-9-1 Origins). If it retries, the log holds the batch twice.
    - **the fix — the idempotent producer ([M8 §5 A retry that must not duplicate](../m8-producing/README.md#5-a-retry-that-must-not-duplicate--idempotence)):**
      - During startup (`InitProducerId`), the broker assigns the producer a unique ID (`producerId = 101`) and epoch (`producerEpoch = 0`).
      - The producer numbers its batches sequentially per partition starting at 0 (`seq = 0, 1, 2, ...`), attaching `producerId=101` and `seq=42` to every batch header.
      - When the leader receives a retried batch for `producerId=101, seq=42`, it detects that `seq=42` was already written to the log, **discards the duplicate payload write**, and **re-sends the ACK** so the producer can safely advance to `seq=43`.
  - <a id="problem-atomic-writes"></a>**writes that must happen together.** A stream processor reads an input stream, computes output counts, writes to an output stream, and commits its consumer position to a position log. Without a transaction, a crash mid-way corrupts data:
    - **Crash after output write, before offset commit:** On restart, the processor re-reads the input offset and writes output a second time → **Duplicate counts**.
    - **Crash after offset commit, before output write:** On restart, the processor sees the input offset already committed and skips to the next message → **Skipped message**.
    - **the fix — transactional producing & 2PC ([M8 §7](../m8-producing/README.md#7-all-or-nothing-across-partitions--transactions)–[M8 §8](../m8-producing/README.md#8-hiding-aborted-records-from-readers--isolation-levels)):**
      - **Registration & Fencing:** The client registers a configured string (`transactionalId`) with a `TransactionCoordinator` broker (`InitProducerId`), receiving a producer ID and an incremented epoch. Older zombie producer instances with lower epochs are fenced (blocked).
      - **Uncommitted Appends:** Output record batches and consumer offset commits are written to their target partition logs and tagged as uncommitted.
      - **Two-Phase Commit (2PC):** Upon completing the batch, the client requests a commit (`endTransaction`). The coordinator appends a control marker (`COMMIT` or `ABORT`) to every affected partition log (including output data topics and `__consumer_offsets`).
        - (A control batch is a system marker written directly into the log file containing no user data, acting as an in-log `COMMIT` or `ABORT` bookmark for downstream readers).
      - **Consumer Isolation (`read_committed`):** Downstream readers configured with `isolation.level = read_committed` buffer uncommitted batches in memory and emit records only after a `COMMIT` marker is read. If an `ABORT` marker is read, data batches are discarded and the consumer offset commit is rolled back, allowing a restarted processor to resume cleanly from its last committed offset.
    - **worked example (`page-count-processor-1`):**
      - **The Actors & Step-by-Step Flow:**
        - **Consumer Worker (`page-count-processor-1`):** Stream processor application executing the loop: Step 1 (Fetch raw click from Broker A) → Step 2 (Compute total count `4500 + 1 = 4501` in CPU/RAM) → Step 3 (Produce output count to Broker B) → Step 4 (Send offset commit to Broker C).
        - **Broker A (Leader of `page-views-3`):** Host for partition 3 of `page-views` (the raw input page-click stream). Reads offset 1041 from `page-views-3.log` on disk and streams the bytes to the worker.
        - **Broker B (Leader of `view-counts-1`):** Host for partition 1 of `view-counts` (the processed output total-views stream). Receives the output count from the worker, appends it as an uncommitted batch (`PID=101, epoch=1`) to `view-counts-1.log` on disk, and replicates it.
        - **Broker C (Leader of `__consumer_offsets-17`):** Host for partition 17 of `__consumer_offsets` (the internal position log). Receives the offset commit record `(group="count-app", partition=3, offset=1041)`, appends it as an uncommitted batch to `__consumer_offsets-17.log` on disk, and replicates it.
      - **Happy Path (Commit):** Processor calls `endTransaction(COMMIT)`. The Coordinator writes a `COMMIT` marker to its log and appends `COMMIT` control batches to `view-counts-1` and `__consumer_offsets-17`. Readers of `view-counts-1` (such as a front-end client displaying page view counts) configured with `isolation.level = read_committed` see `COMMIT` and deliver `count = 4501` to the app.
        <details>
        <summary>Click to view on-disk log file layout for the Happy Path (Commit)</summary>

        ```text
        Inside view-counts-1.log (Output Data Log File):
        Offset | Batch Type      | Transaction Header         | Data Payload / Action
        ───────┼─────────────────┼────────────────────────────┼─────────────────────────────────────────────────
        0..99  | [Data Batch]    | non-transactional          | (old committed counts: 4498, 4499, 4500)
        100    | [Data Batch]    | PID=101, epoch=1           | count = 4501  ◄── [UNCOMMITTED: Held in RAM by reader]
        101    | [CONTROL BATCH] | PID=101, CONTROL = COMMIT  | ◄── [COMMIT MARKER: Reader releases offset 100 to App!]

        Inside __consumer_offsets-17.log (Position Log File):
        Offset | Batch Type      | Transaction Header         | Data Payload / Action
        ───────┼─────────────────┼────────────────────────────┼─────────────────────────────────────────────────
        0..49  | [Data Batch]    | non-transactional          | (old committed position: page-views-3 -> offset 1040)
        50     | [Data Batch]    | PID=101, epoch=1           | page-views-3 -> offset 1041  ◄── [UNCOMMITTED]
        51     | [CONTROL BATCH] | PID=101, CONTROL = COMMIT  | ◄── [COMMIT MARKER: Position 1041 is officially active!]
        ```

        </details>

![Transactional 2PC Happy Path (Commit Worked Example)](section6b1-happy-path-commit-cream.jpg)

      - **Sad Path (Crash / Abort):** Processor crashes mid-way (or calls `abortTransaction()`). The Coordinator times out and appends `ABORT` control batches to `view-counts-1` and `__consumer_offsets-17`. `read_committed` readers see `ABORT` and silently discard uncommitted counts, while the offset commit is rolled back so a restarted processor resumes cleanly from offset 1041 without duplicate counts or skipped messages.
        <details>
        <summary>Click to view on-disk log file layout for the Sad Path (Crash / Abort)</summary>

        ```text
        Inside view-counts-1.log (Output Data Log File):
        Offset | Batch Type      | Transaction Header         | Data Payload / Action
        ───────┼─────────────────┼────────────────────────────┼─────────────────────────────────────────────────
        0..99  | [Data Batch]    | non-transactional          | (old committed counts: 4498, 4499, 4500)
        100    | [Data Batch]    | PID=101, epoch=1           | count = 4501  ◄── [UNCOMMITTED: Held in RAM by reader]
        101    | [CONTROL BATCH] | PID=101, CONTROL = ABORT   | ◄── [ABORT MARKER: Reader DISCARDS offset 100 from RAM!]

        Inside __consumer_offsets-17.log (Position Log File):
        Offset | Batch Type      | Transaction Header         | Data Payload / Action
        ───────┼─────────────────┼────────────────────────────┼─────────────────────────────────────────────────
        0..49  | [Data Batch]    | non-transactional          | (old committed position: page-views-3 -> offset 1040)
        50     | [Data Batch]    | PID=101, epoch=1           | page-views-3 -> offset 1041  ◄── [UNCOMMITTED]
        51     | [CONTROL BATCH] | PID=101, CONTROL = ABORT   | ◄── [ABORT MARKER: Offset 50 discarded! Active stays 1040]
        ```

        </details>

![Transactional 2PC Sad Path (Abort & Rollback Worked Example)](section6b2-sad-path-abort-cream.jpg)

## 7. Conclusion from Doubt 3 — a single log engine becomes a distributed system
  - **topics split into partitions; order per partition; the producer picks the partition by key** — solves [the hot log](#problem-hot-log)
  - **consumer groups that own whole partitions, a coordinator that divides them, and stored group positions** — solves [sharing reads without per-message claims](#problem-sharing-reads)
  - **leader + follower replicas, followers that replicate by reading, an in-sync set, a high watermark, `acks`, a controller and leader epochs** — solves [machine death](#problem-machine-death)
  - **metadata from any broker, then direct connections to leaders** — solves [finding the leader](#problem-finding-the-leader) without a proxy in the path
  - **producer ids and per-partition sequence numbers** — solves [duplicate appends on retry](#problem-retry-duplicates)
  - **transactions across partitions, with aborted data hidden from careful readers** — solves [writes that must happen together](#problem-atomic-writes)
  - **This is Apache Kafka — a distributed, partitioned, replicated commit log. The language its clients and brokers speak over TCP is the Kafka protocol.**

![The Distributed Partitioned Replicated Commit Log Summary](section7-distributed-commit-log-summary-cream.jpg)

## 8. The architecture we just uncovered — assembling the puzzle
  ```text
   PRODUCERS                             KAFKA CLUSTER                                     CONSUMER GROUPS
                     ┌──────────────────────────────────────────────────────────┐
   web server ──┐    │   broker 1             broker 2             broker 3     │      feed-builder (3 instances)
   (key=user)   │    │ ┌──────────────────┐ ┌──────────────────┐ ┌────────────┐ │       ├─ owns p0, p3, …  offset 1042
                ├───►│ │ page-views-0   L │ │ page-views-0   F │ │ pv-0     F │ │◄──────┤
   mobile API ──┘    │ │ view-counts-1  L │ │ view-counts-1  F │ │ pv-1     F │ │ Fetch └─ ...
                     │ │ __offsets-17   F │ │ __offsets-17   L │ │ __off-17 F │ │
      Produce ───────│ └────────▲─────────┘ └────────┬─────────┘ └─────┬──────┘ │
      (to leaders)   │          └── followers Fetch from leader ───────┘        │
                     │  group coordinator: who owns which partition;            │
                     │  committed offsets live in __consumer_offsets            │
                     │  controller quorum (KRaft): leaders, ISR, topics         │
                     └──────────────────────────────────────────────────────────┘
                L = leader replica, F = follower replica
                page-views-0  = Partition 0 of input stream topic "page-views"
                view-counts-1 = Partition 1 of output stream topic "view-counts"
                __offsets-17  = Partition 17 of internal position topic "__consumer_offsets"
  ```

![Kafka Cluster Architecture - Assembling the Puzzle](section8-cluster-architecture-assembly-cream.jpg)

### 8.1 Brokers host many topics

  - **Brokers host partitions from multiple topics simultaneously:** As shown in the cluster diagram, a single physical broker server (e.g., `broker 1`) holds partition log directories on disk for `page-views`, `view-counts`, `__consumer_offsets`, and any other topic concurrently, distributing storage and network I/O across the cluster.

  - **1. The entities**
    - **The producer** — names a topic and a **partition** (by hashing the key) and appends a **batch** of records to that partition's leader
      - born from [the hot log](#problem-hot-log): it, not the broker, decides placement
    - **The broker** — a server holding replicas of many partitions as segment files on disk; for each partition it leads, it assigns offsets and appends; for each it follows, it fetches from the leader
      - deliberately **unaware of contents**: it validates and stores batches, it does not route on them
    - **The topic and its partitions** — each partition an append-only log; the unit of ordering, replication, retention and parallelism
      - born from [the log engine](#conclusion-doubt-2) and [the hot log](#problem-hot-log)
    - **Replicas: leader, followers, ISR, high watermark** — born from [machine death](#problem-machine-death)
    - **The consumer group** — readers sharing partitions, one owner per partition, each with one offset per partition
      - born from [sharing reads](#problem-sharing-reads)
    - **The group coordinator** — a broker that owns a group's membership and stores its committed offsets in an internal log (`__consumer_offsets`)
    - **The controller quorum** — decides leaders and ISR and stores the cluster's metadata in its own replicated log

### 8.2 How producers and readers reach the brokers

Producer

1. Bootstrap: the producer opens a TCP connection to one broker server from its bootstrap.servers list. Any broker will do.
2. Metadata request: over that connection it asks, "which brokers exist, and who is the leader of each partition of page-views?"
3. Map cache: the response gives every broker's host and port, plus the leader broker for each partition. The producer caches it.
4. Produce: for each record, it picks a partition (by key hash). It sends a Produce request for that partition to the broker server that leads that partition, over a connection to that broker.

The producer talks to broker servers. It sends each request to the broker that leads the target partition.

Reader (consumer)

1. Bootstrap: the reader opens a TCP connection to one broker server from its bootstrap.servers list, the same as the producer.
2. Metadata request: it asks the same question: the brokers, and the leader of each partition of the topics it reads.
3. Group coordination: the group's coordinator is a broker server. The reader joins its consumer group there and is told which partitions it owns (for example page-views-0 and page-views-3).
4. Fetch: for each partition it owns, it sends a Fetch request (partition plus the offset it wants) to the broker server that leads that partition.
5. Commit: after processing, it sends its offset to the group coordinator, which stores it in __consumer_offsets.

The reader also talks to broker servers, and sends each Fetch to the broker that leads that partition.

### 8.3 The whole log flow, end to end

1. A producer has records to log to a stream (topic), such as `page-views`.
2. For each record, the producer hashes its key to pick a partition. Records with the same key always go to the same partition.
3. The producer groups the records by partition, so each partition gets its own batch.
4. The producer sends each batch to that partition's leader broker.
5. The leader appends the batch to the end of the partition's log and assigns each record the next offset number. Only the leader accepts writes.
6. Follower brokers copy the partition by reading from the leader. Once enough of them have the records, they are safe, and readers can see them.
7. The reader that owns the partition in its consumer group fetches records from the leader, starting at the group's committed offset for that partition.
8. The reader processes those records.
9. The reader commits the next offset to read to the group coordinator, which stores it in `__consumer_offsets`.
   - The committed value is the last processed offset plus one.
   - The committed offset moves forward and can be reset backward.
   - If the reader crashes before committing, the next reader reprocesses the records after the last commit.

## 9. The philosophical kernel and hence the Kafka protocol
  - **The philosophical kernel:**
    - **a queue** = *"here is a job; someone do it once"* → the broker tracks every job until it is done, then forgets it. Smart broker, simple consumer.
    - **a log** = *"this happened"* → the system keeps the facts in order for a while, and every reader tracks only its own place. Simple broker, smart consumer.
    - neither replaces the other: a work queue of commands is still a queue's job ([AMQP 0-9-1 §13.10 Work queue or event stream? Choosing a broker model](../../../archive/amqp.md#1310-work-queue-or-event-stream-choosing-a-broker-model) and [M16 §11 Choosing Kafka, a queue, or both](../m16-patterns/README.md#11-choosing-kafka-a-queue-or-both) here compare them). The log wins when the same facts feed many readers, at different speeds, including readers that do not exist yet
  - **Hence the Kafka protocol:**
    - it is **not** an API on top of HTTP and **not** just a file format: it is a length-prefixed binary request/response protocol over TCP whose messages are defined by **versioned schemas**, and whose *records* travel in a binary format that the producer, the broker's disk and the consumer all share
    - **broker-to-broker replication uses the same protocol.** A follower is literally a consumer: it sends `Fetch` with a replica id that says "I am broker 7, not a client" — that single field is the whole difference
    - **KRaft is the metadata layer, not the client protocol.** Topics, partitions, ISRs, leaders, configs, quotas and SCRAM credentials live in a Raft-replicated log called `__cluster_metadata`, written by a quorum of **controllers**. Brokers and controllers talk over the same framing (`Vote`, `BeginQuorumEpoch`, `FetchSnapshot`, `BrokerRegistration`, `AlterPartition`, …), and brokers **forward** controller-bound admin requests, but the protocol a client speaks to a broker is unchanged. ZooKeeper was never on the client wire either; it was the brokers' metadata store, and it was removed in Kafka 4.0
    - **what is not the protocol:** Kafka Streams, Kafka Connect and ksqlDB are libraries and applications that *use* it; they add internal topics (Streams' changelog and repartition topics, Connect's offset and config topics) but nothing to the wire. Exactly-once processing in Streams is built from the transactional producer plus `read_committed` ([M8 §7 All or nothing across partitions](../m8-producing/README.md#7-all-or-nothing-across-partitions--transactions), [M8 §8 Hiding aborted records from readers](../m8-producing/README.md#8-hiding-aborted-records-from-readers--isolation-levels))
    - every request, field and byte derived in [M2 Framing](../m2-framing/README.md)–[M9 Consuming](../m9-consuming/README.md) exists to make the conversations above real over raw TCP; [M10 §2 The other protocol](../m10-kafka-or-a-queue/README.md#2-the-other-protocol--kafka-against-amqp-side-by-side) lines Kafka up against AMQP question by question

A developer at the social site (a user of your Kafka solution) writes only this:

```python
producer = KafkaProducer(bootstrap_servers=["broker-1:9092", "broker-2:9092"], acks="all")
producer.send("page-views", key=b"user-42", value=b'{"page": "/jobs/123"}')

consumer = KafkaConsumer("page-views", group_id="feed-builder", bootstrap_servers=["broker-1:9092"])
for record in consumer:            # long-polls Fetch, commits offsets in the background
    update_feed(record.key, record.value)
```

Your Kafka client library (the SDK you ship to them) turns those calls into requests on the wire:

```
Social-site developer
        │  calls send(topic, key, value) / iterates the consumer
        ▼
Your Kafka client library (SDK)
        │  ApiVersions + Metadata → hash key to a partition → find its leader
        │  batch records per partition → encode a record batch → Produce
        │  join the group → Fetch from assigned partitions → OffsetCommit
        ▼
Raw TCP sockets (one per broker)
        │  length-prefixed request/response bytes
        ▼
Your Kafka brokers
        │  read the request, dispatch on its API key, append to / read from partition logs
        ▼
Segment files on disk (the same record-batch bytes)
```

The developer never touches a request header, a varint or a CRC. Those are entirely your SDK's and your broker's concern — and they are what the rest of this document builds, one question at a time.

---

## Sources
- [Apache Kafka, "Protocol" guide](https://kafka.apache.org/protocol.html) — owns the wire protocol: framing, headers, types and versioning.
- [Kafka message schemas (`clients/src/main/resources/common/message`)](https://github.com/apache/kafka/tree/trunk/clients/src/main/resources/common/message) — owns the per-API request and response layouts.
- Kreps, Narkhede, Rao (2011), "Kafka: a Distributed Messaging System for Log Processing", NetDB — owns the original motivation for a log.
- [Apache Kafka, "Design"](https://raw.githubusercontent.com/apache/kafka/trunk/docs/design/design.md) — owns persistence, pull-based consumption and the cost arguments.

**Verification note:** Split from `system-design/deep-applications/archive/kafka.md`. Claims are sourced inline and in [M18 §2 References](../m18-appendix/README.md#2-references); the limits of certainty are in [M18 §3 Notes on certainty](../m18-appendix/README.md#3-notes-on-certainty).
