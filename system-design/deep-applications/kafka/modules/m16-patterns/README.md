# M16 · Practical applications & patterns

> **Module question:** Which recurring jobs do Kafka's few verbs solve, and when should you pick something else?
> **Domain spine:** `page-views` events (200,000 per second at peak) $\rightarrow$ a partitioned, replicated Kafka topic $\rightarrow$ consumer groups (feed builder, abuse detector, search indexer, log store, and later an ML team).

---

## Table of contents

- [1. Work queue — competing consumers on one topic](#1-work-queue--competing-consumers-on-one-topic)
- [2. Log-based pub/sub — one event, every independent reader](#2-log-based-pubsub--one-event-every-independent-reader)
- [3. Ordering per key — the partition is the ordering lane](#3-ordering-per-key--the-partition-is-the-ordering-lane)
- [4. Replay and reprocessing — the log remembers](#4-replay-and-reprocessing--the-log-remembers)
- [5. Event sourcing and materialized views](#5-event-sourcing-and-materialized-views)
- [6. Change data capture (CDC) — a database as the producer](#6-change-data-capture-cdc--a-database-as-the-producer)
- [7. Stream processing — read, transform, write](#7-stream-processing--read-transform-write)
- [8. Log aggregation, metrics and audit trails](#8-log-aggregation-metrics-and-audit-trails)
- [9. Request/reply over Kafka — and why it is not its native shape](#9-requestreply-over-kafka--and-why-it-is-not-its-native-shape)
- [10. Retry and dead-letter handling (Kafka has no built-in DLQ)](#10-retry-and-dead-letter-handling-kafka-has-no-built-in-dlq)
- [11. Choosing Kafka, a queue, or both](#11-choosing-kafka-a-queue-or-both)
- [12. Anti-patterns worth avoiding](#12-anti-patterns-worth-avoiding)

---

**Where this fits.** Origins and [M2 Framing](../m2-framing/README.md)–[M13 Implementation walkthrough](../m13-implementation/README.md) solved the problem "one record from a producer to a partition, then to a consumer, in order". Real systems use the same handful of verbs to solve a small set of recurring jobs. This section maps each job to the Kafka constructs that do it — the API, the config that matters, the exact field — and ends with when *not* to pick Kafka.

## 1. Work queue — competing consumers on one topic
**The job.** Many independent tasks, N workers sharing them, each task done once.

**How to build it.**
- One topic with P partitions. Create **one consumer group** with at most P members: each partition is assigned to exactly one member (`JoinGroup`/`SyncGroup`, [M9 §5 Sharing partitions in a group](../m9-consuming/README.md#5-sharing-partitions-in-a-group--the-classic-group-protocol)); records in a partition are processed by one member at a time
- Producer and consumer address the partition explicitly (`Produce{topicName, partitionIndex, recordsBatch}`; `Fetch{topicName, partitionIndex, fetchOffset}`) — or the producer's partitioner picks it ([M8 §4 Which partition](../m8-producing/README.md#4-which-partition--the-producer-chooses))
- Commit the offset **after** processing: `OffsetCommit` of the next offset to consume, with `enable.auto.commit = false`. A crash between processing and commit means redelivery → at least once → the consumer must be idempotent ([M9 §8 Remembering how far the group got](../m9-consuming/README.md#8-remembering-how-far-the-group-got--offsetcommit-and-offsetfetch))
- Parallelism is capped by P: workers beyond the partition count sit idle; adding partitions (`CreatePartitions`) does not re-shard old data
- Long processing can exceed `max.poll.interval.ms` and force a rebalance — keep the poll loop moving, or pause/resume
- Kafka has **no per-message acknowledgement and no built-in dead-letter queue**: the consumer owns retry and poison handling ([§10 Retry and dead-letter handling](#10-retry-and-dead-letter-handling-kafka-has-no-built-in-dlq)). Share groups (KIP-932, Kafka 4.0+) add queue-style per-record acknowledgement

| Concern | Kafka construct |
|---|---|
| Work sharing | one consumer group; `JoinGroup`/`SyncGroup` partition assignment |
| Done | `OffsetCommit(nextOffset)` after processing |
| Crash → redelivery | re-`Fetch` from the last committed offset; `enable.auto.commit = false` |
| Retry / poison | retry topic / dead-letter topic ([§10 Retry and dead-letter handling](#10-retry-and-dead-letter-handling-kafka-has-no-built-in-dlq)) |
| Parallelism | partition count P |

## 2. Log-based pub/sub — one event, every independent reader
**The job.** Every interested system reads **all** events on its own schedule; one slow reader must not slow the others.

**How to build it.**
- One topic. Each system uses its **own consumer group** (same `consumerGroupId` = share the work; different id = independent copy). Every group tracks its own offset
- Retention is the window: default `log.retention.hours = 168` (7 days), or size-based; the broker stores **one copy** for all groups. A group that falls behind beyond retention gets `OFFSET_OUT_OF_RANGE` ([M9 §11 Falling behind](../m9-consuming/README.md#11-falling-behind--lag-retention-and-out-of-range-offsets))
- Independent readers rewind or start from zero; sharing work needs the same group id ([§4 Replay and reprocessing](#4-replay-and-reprocessing--the-log-remembers))
- Unlike an AMQP fanout exchange, nothing is deleted when a consumer acknowledges: the log is the "queue". The trade-off is retention, not delivery-time copying

## 3. Ordering per key — the partition is the ordering lane
**The job.** All events about one entity (order, user, device) must be processed in the order they happened.

**How to build it.**
- Give each record a **key**: the producer's default partitioner sends the same key to the same partition — `toPositive(murmur2(key)) % partitionCount` ([M8 §4 Which partition](../m8-producing/README.md#4-which-partition--the-producer-chooses)). Same partition → per-partition order → a consumer sees that key's records in order
- Reading order **across partitions is not defined**; do not rely on it
- Keep key cardinality balanced; one hot key means one hot partition ([§12 Anti-patterns worth avoiding](#12-anti-patterns-worth-avoiding))
- Adding partitions changes the key→partition mapping (`CreatePartitions`); per-key ordering holds for records after the change, not retroactively for the old mapping
- A globally ordered stream is a one-partition topic — one consumer, one partition's throughput

| Concern | Kafka construct |
|---|---|
| Same key, same order | `record.key` → default partitioner |
| Ordering scope | per `partitionIndex` only |
| Hot key | choose key / salt; monitor partition skew |

## 4. Replay and reprocessing — the log remembers
**The job.** Re-run yesterday's events through a fixed bug, or start a new projection from the beginning.

**How to build it.**
- Consumers choose where to read: `Fetch{fetchOffset}`; the committed offset is only a starting hint — **seek** to any offset inside retention
- A new consumer group with `auto.offset.reset = earliest` reads from the log start (default `latest` reads only new records); `ListOffsets` finds earliest/latest/by timestamp ([M9 §4 Where to start](../m9-consuming/README.md#4-where-to-start--listoffsets))
- Reset a group's offsets (commit a new offset or use the admin reset) to redo a range for an existing group
- Replays repeat side effects — the consumer must be **idempotent**; if it also produces, use transactions for Kafka→Kafka ([§7 Stream processing](#7-stream-processing--read-transform-write))
- The replay window is retention (or, for compacted topics, the retained latest value per key) — events older than retention are gone (`OFFSET_OUT_OF_RANGE`)

## 5. Event sourcing and materialized views
**The job.** The log is the source of truth; UI/state is a projection built from it.

**How to build it.**
- Topic = ordered event history (facts, past tense). A projection = consumer group reading from the start into a database or state store
- Use **log compaction** (`cleanup.policy = compact`) to keep the latest value per key for state topics; a tombstone (key with a `null` value) deletes the key; compaction is asynchronous — duplicates and tombstones can still appear while cleaning (`delete.retention.ms` bounds it)
- Kafka Streams / ksqlDB / Flink build the materialized views for you (libraries, not protocol); a plain consumer can do the same with its own store
- The log gives order per key, not queries: point lookups and joins live in the materialized view, not in Kafka

## 6. Change data capture (CDC) — a database as the producer
**The job.** Every row change in a database becomes an event other systems react to.

**How to build it.**
- A CDC connector (Debezium on Kafka Connect) reads the database log (binlog/WAL) and produces topics with `Produce`; key = primary key, so all changes to one row keep order in one partition ([§3 Ordering per key](#3-ordering-per-key--the-partition-is-the-ordering-lane))
- Snapshot + streaming: an initial snapshot, then the log tail; state topics can be compacted to "latest state per key"
- Topics are the contract: versioned schemas (schema registry), independent consumer groups downstream
- Connect is an application on top of Kafka, not a protocol feature; its offset and error topics are ordinary Kafka topics

## 7. Stream processing — read, transform, write
**The job.** Consume events, compute, produce derived events — with each input counted exactly once.

**How to build it.**
- Read via `Fetch` with consumer-group offsets; write via `Produce`; make the read→process→write atomic per partition: `isolation.level = read_committed`, `enable.auto.commit = false`, and the transactional producer (`InitProducerId`, `AddPartitionsToTxn`, `TxnOffsetCommit`, `EndTxn` — [M8 §7 All or nothing across partitions](../m8-producing/README.md#7-all-or-nothing-across-partitions--transactions))
- Transactions cover Kafka→Kafka; an external side effect (HTTP call, DB write) still needs idempotency or an outbox
- `read_committed` hides aborted records; the consumer can only read up to the **last stable offset** ([M8 §8 Hiding aborted records from readers](../m8-producing/README.md#8-hiding-aborted-records-from-readers--isolation-levels))
- Kafka Streams / Flink implement this loop; the protocol part is the same request sequence

## 8. Log aggregation, metrics and audit trails
**The job.** High-volume append of machine events, retained for days or years, read by several analysis systems.

**How to build it.**
- Many producers (agents) → topic(s), typically partitioned by host/source; high throughput through batching and compression ([M7 §5 What exactly gets compressed](../m7-record-batch/README.md#5-what-exactly-gets-compressed))
- `acks = all` + `min.insync.replicas ≥ 2` + replication factor ≥ 3 if loss on a broker failure is unacceptable ([M6 §5 When is a write safe](../m6-log-model/README.md#5-when-is-a-write-safe--acks-mininsyncreplicas-and-committed))
- Retention sized to the analysis need (`log.retention.ms`/`log.retention.bytes`); tiered storage moves older segments off broker disk
- Audit trails: long retention, immutable append; read via independent consumer groups; compact only for "latest state", never for the audit history
- Consumers index/aggregate/alert, each with its own group and lag ([M9 §11 Falling behind](../m9-consuming/README.md#11-falling-behind--lag-retention-and-out-of-range-offsets))

## 9. Request/reply over Kafka — and why it is not its native shape
**The job.** A service wants an answer to a request and the team already runs Kafka.

**How to build it.**
- Request topic + **reply topic**; the request carries a `correlationId` in record headers and a reply topic name (the same idea as AMQP's `reply-to`/`correlation-id`); the responder consumes the request group, produces to the reply topic with the same `correlationId`; the requester matches by id
- Share requests across responders with one consumer group on the request topic; each requester reads replies from its own topic or its own group
- Timeouts are the application's job; a missing reply looks exactly like a slow one
- Kafka has no broker-side routing to a reply path and consumers pull, so **for synchronous RPC prefer HTTP/gRPC**; use Kafka for fire-and-forget events or stream processing. When it must be Kafka, a per-requester reply topic with `auto.offset.reset = latest` is the simplest shape

## 10. Retry and dead-letter handling (Kafka has no built-in DLQ)
**The job.** A consumer keeps failing on a record; don't block the partition forever, don't lose the record.

**How to build it.**
- **Retry topics**: on failure, produce the record to `topic.retry` (or `topic.retry.5s` / `topic.retry.5m` with delaying consumers) and commit the original offset; track attempts in headers; after N attempts produce to `topic.dead` and commit
- **In-place retry** (don't commit, seek back) blocks the partition's later records — acceptable only when the failure is transient and the record must be processed before moving on
- Kafka Connect has a built-in DLQ (`errors.deadletterqueue.topic.name`); plain consumers implement the equivalent
- A dead-letter topic is just another topic: a consumer group inspects it, fixes and republishes, or drops with an audit record
- Offsets vs ordering: retry topics change ordering for the retried record; if per-key order matters, key the retry topic with the same key
- Never loop forever synchronously in the poll loop — it triggers a rebalance when `max.poll.interval.ms` passes ([§1 Work queue](#1-work-queue--competing-consumers-on-one-topic))

## 11. Choosing Kafka, a queue, or both
The full side-by-side is [M10 §2 The other protocol](../m10-kafka-or-a-queue/README.md#2-the-other-protocol--kafka-against-amqp-side-by-side). In one table:

| You need… | Kafka (log) | AMQP / RabbitMQ-style queue |
|---|---|---|
| Work queue with per-message ack | competing consumers + commit; share groups (KIP-932, 4.0+) | native |
| Rich routing (topic/fanout/headers) | consumer-side filtering | native exchanges |
| Per-message TTL, priority, DLQ | not built in — consumer/application features | native |
| RPC / request-reply | possible, but awkward ([§9 Request/reply over Kafka](#9-requestreply-over-kafka--and-why-it-is-not-its-native-shape)) | native `reply-to`/`correlation-id` |
| Replay / rewind / many independent readers | ✅ retention + offsets | RabbitMQ streams only |
| Ordered partitions at high throughput | ✅ sequential log append | bounded by single-queue throughput |
| Long retention, log aggregation, CDC | ✅ | retention = queue; no replay after ack |

They are not exclusive: RabbitMQ streams add a log, Kafka share groups approximate queues; choose per workload, not per company.

## 12. Anti-patterns worth avoiding
- **Using Kafka as a database** — no point lookups or queries beyond latest-per-key on compacted topics; keep a materialized view elsewhere
- **One consumer group for unrelated workloads** — work stealing mixes concerns and splits partitions arbitrarily; use separate groups
- **Long processing in the poll loop** — `max.poll.interval.ms` expiry triggers a rebalance storm; keep handlers short or pause/resume
- **Committing before processing** — the offset moves, the work can be lost (at most once); commit after the work
- **Auto-commit on by default with side effects** — `enable.auto.commit = true` commits on a timer, not after processing
- **Too many partitions** — more metadata, more rebalance time, more file handles, longer end-to-end latency; size to throughput needs
- **Hot keys** — one key = one partition = one consumer; salt the key or design a composite key
- **Relying on ordering across partitions** — only per-partition order exists
- **Short retention on a replayable log** — readers behind the window get `OFFSET_OUT_OF_RANGE`; size retention to the slowest consumer
- **No replication guarantee** — `acks=all` + `min.insync.replicas ≥ 2` + RF ≥ 3 when loss is unacceptable
- **Auto topic creation in production** — `auto.create.topics.enable` is on by default; a typo creates a topic with default settings; disable it
- **`auto.offset.reset = latest` (the default) for a new reader** — a new group starts at the end and misses history; set `earliest` for backfill
- **Oversized records** — broker `message.max.bytes` (≈1 MB default) rejects; batch and compress, or use a claim-check (body in object storage)

---

## Sources
- [Apache Kafka, "Protocol" guide](https://kafka.apache.org/protocol.html) — owns the wire protocol: framing, headers, types and versioning.
- [Kafka message schemas (`clients/src/main/resources/common/message`)](https://github.com/apache/kafka/tree/trunk/clients/src/main/resources/common/message) — owns the per-API request and response layouts.

**Verification note:** Split from `system-design/deep-applications/archive/kafka.md`. Claims are sourced inline and in [M18 §2 References](../m18-appendix/README.md#2-references); the limits of certainty are in [M18 §3 Notes on certainty](../m18-appendix/README.md#3-notes-on-certainty).
