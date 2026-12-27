# M8 · How does a producer append a record — and know it is safe?

> **Module question:** How does a producer append a record and know it is safe?
> **Domain spine:** `page-views` events (200,000 per second at peak) $\rightarrow$ a partitioned, replicated Kafka topic $\rightarrow$ consumer groups (feed builder, abuse detector, search indexer, log store, and later an ML team).

---

## Table of contents

- [1. The append request — `Produce`](#1-the-append-request--produce)
- [2. The leader's answer — the `Produce` response](#2-the-leaders-answer--the-produce-response)
- [3. When the answer is an error — which to retry](#3-when-the-answer-is-an-error--which-to-retry)
- [4. Which partition — the producer chooses](#4-which-partition--the-producer-chooses)
- [5. A retry that must not duplicate — idempotence](#5-a-retry-that-must-not-duplicate--idempotence)
- [6. The knobs — durability, retries, ordering and timeouts](#6-the-knobs--durability-retries-ordering-and-timeouts)
- [7. All or nothing across partitions — transactions](#7-all-or-nothing-across-partitions--transactions)
- [8. Hiding aborted records from readers — isolation levels](#8-hiding-aborted-records-from-readers--isolation-levels)
- [9. Putting it together — how the producer assembles and seals a batch](#9-putting-it-together--how-the-producer-assembles-and-seals-a-batch)

---

We know what a partition is ([M6 The log model](../m6-log-model/README.md)): an ordered log with one leader, a set of in-sync followers, and a high watermark below which a record is committed. \
We know the exact bytes of what gets appended ([M7 The record batch](../m7-record-batch/README.md)): one record batch, with a placeholder `baseOffset` the leader overwrites, a CRC-32C, and three producer fields (`producerId`, `producerEpoch`, `baseSequence`) we have so far written as `-1`. \
Origins asked three things of the producer that nothing has answered on the wire yet: [the producer, not the broker, chooses the partition](../m1-origins/README.md#problem-hot-log), [a retry must not write the same record twice](../m1-origins/README.md#problem-retry-duplicates), and [a group of writes across partitions must land all-or-nothing](../m1-origins/README.md#problem-atomic-writes). \
The first question in actually appending:

> *"The producer holds a sealed batch for partition 3 of `page-views`, and a connection to that partition's leader. What request carries the batch, and what must come back so the producer knows where — and whether — it landed?"*

## 1. The append request — `Produce`
**The immediate instinct:** send the batch to the leader and wait for the offset it was given.

- that instinct is almost exactly right — the one thing it leaves open is **how long to wait**: until the leader has the batch on its own log? until every in-sync follower has it? not at all?
- [M6 §5 When is a write safe](../m6-log-model/README.md#5-when-is-a-write-safe--acks-mininsyncreplicas-and-committed) already showed those are three different promises with three different failure modes, so the request has to say which one the producer wants
- and one connection to one leader usually leads *several* partitions the producer is writing to, so sending one request per partition wastes round trips — the request should carry **many partitions, one batch each**

**The fix — `ProduceRequest` (key 0):** a list of topics, each with a list of (partition, batch), plus how many replicas to wait for and how long.

`validVersions: "3-14"` on 4.x/trunk (versions 0–2 were removed in 4.0); `flexibleVersions: "9+"`; header v1 for 0–8 and v2 for 9+.

| Field | Type | Versions | Plain name | Meaning |
|---|---|---|---|---|
| `TransactionalId` | `NULLABLE_STRING` | 3+ | `transactionalId` | "The transactional ID, or null if the producer is not transactional." |
| `Acks` | `INT16` | 0+ | `acksMode` | "0 for no acknowledgments, 1 for only the leader and -1 for the full ISR" |
| `TimeoutMs` | `INT32` | 0+ | `requestTimeoutMilliseconds` | "The timeout to await a response in milliseconds" |
| `TopicData` | `[]TopicProduceData` | 0+ | `topicProduceDataList` | |
| → `Name` | `STRING` | **0–12** | `topicName` | |
| → `TopicId` | `UUID` | **13+** | `topicId` | "Version 13 replaces topic names with topic IDs (KIP-516)" |
| → `PartitionData` | `[]PartitionProduceData` | 0+ | `partitionProduceDataList` | |
| →→ `Index` | `INT32` | 0+ | `partitionIndex` | |
| →→ `Records` | `RECORDS` (nullable) | 0+ | `recordBatchBytes` | **one batch** |

- **`acksMode` is the "how long to wait" from the instinct** — `0`, `1` or `-1`, with exactly the meanings [M6 §5 When is a write safe](../m6-log-model/README.md#5-when-is-a-write-safe--acks-mininsyncreplicas-and-committed) derived. The producer picks the promise per request.
- **`TimeoutMs` is the broker-side wait for replication**, not a network timeout. It bounds how long the leader holds the request open waiting for `acksMode` replicas. A client must always set its own request timeout *above* it, or it will give up on a request the leader is still legitimately holding.
- **Version 3 is the minimum that matters**: it added `transactionalId` *and* record batch format v2 support: "Version 3 adds the transactional ID… Version 3 also adds support for Kafka Message Format v2." Below it, there is no magic-2 batch ([M7 §1 The immediate instinct](../m7-record-batch/README.md#1-the-immediate-instinct--one-message-one-envelope-magic-01)) and therefore no idempotence and no transactions.
- **Version 4** adds nothing but a promise: "the requester must be prepared to handle a `KAFKA_STORAGE_ERROR`."
- **Version 7** allows zstd ([M7 §5 What exactly gets compressed](../m7-record-batch/README.md#5-what-exactly-gets-compressed)). **Version 8** adds the response's `RecordErrors`/`ErrorMessage` (KIP-467). **Version 9** is flexible ([M3 §6 Shrinking the lengths themselves](../m3-encoding/README.md#6-shrinking-the-lengths-themselves--compact-strings-bytes-and-arrays), [M3 §7 Growing a message without a new version](../m3-encoding/README.md#7-growing-a-message-without-a-new-version--tagged-fields-kip-482)). **Version 13** switches to topic ids.
- **`Records = null` is legal and means "no records for this partition"** — a partition entry with no batch is a no-op, and the broker answers it with `errorCode = 0`, `baseOffset = -1`.
- **One batch per partition, never split** ([M7 §9 Where batches sit in a Produce and a Fetch](../m7-record-batch/README.md#9-where-batches-sit-in-a-produce-and-a-fetch--and-how-a-reader-walks-them)). Grouping records into per-partition batches is the producer's job, before the request is built.

**Example — what a producer puts in one `Produce`:**
- the producer has records queued for `page-views` partitions 3 and 7, both led by broker 2, and for partition 5, led by broker 4
- it sends **one** `Produce` to broker 2 — `acksMode = -1`, `TimeoutMs = 30000`, `TopicData = [ page-views: [ (3, batch A), (7, batch B) ] ]`
- and a **separate** `Produce` to broker 4 carrying `(5, batch C)` — a request goes to one leader, so it can only carry partitions that broker leads ([M5 §5 Keeping the map fresh](../m5-conversation/README.md#5-keeping-the-map-fresh--caching-refreshing-and-routing))

The request is on the wire, carrying its `correlationId` ([M2 §3 Matching answers to questions](../m2-framing/README.md#3-matching-answers-to-questions--the-correlation-id-and-the-client-id)). Unless `acksMode = 0` — which gets no response at all ([M2 §3 Matching answers to questions](../m2-framing/README.md#3-matching-answers-to-questions--the-correlation-id-and-the-client-id)) — something comes back.

> *"What does the leader answer — and how does the producer learn the offsets of records it never numbered?"*

## 2. The leader's answer — the `Produce` response
**The immediate instinct:** answer "ok" or "failed" for the whole request.

- **why that fails:** the request named several partitions, possibly on different disks, with different ISRs. Partition 3 can succeed while partition 7 has too few in-sync replicas. A single verdict would force the producer to resend batch A along with batch B — and a resent batch A is a duplicate.
- and "ok" alone is not enough: the producer sent only a placeholder `baseOffset` ([M7 §2 Make the batch the unit](../m7-record-batch/README.md#2-make-the-batch-the-unit--the-record-batch-header-byte-by-byte)), so it does not yet know *where* its records went

**The fix — a per-partition answer carrying the assigned base offset.**

**`ProduceResponse` (key 0)** — `validVersions: "3-14"`, `flexibleVersions: "9+"`, header v0 for 0–8, v1 for 9+.

| Field | Type | Versions | Plain name | Meaning |
|---|---|---|---|---|
| `Responses` | `[]TopicProduceResponse` | 0+ | `topicProduceResponseList` | one per **requested** topic |
| → `Name` / `TopicId` | `STRING` (0–12) / `UUID` (13+) | | `topicName` / `topicId` | |
| → `PartitionResponses` | | 0+ | `partitionProduceResponseList` | |
| →→ `Index` | `INT32` | 0+ | `partitionIndex` | |
| →→ `ErrorCode` | `INT16` | 0+ | `errorCode` | 0 or a produce error ([§3 When the answer is an error](#3-when-the-answer-is-an-error--which-to-retry)) |
| →→ `BaseOffset` | `INT64` | 0+ | `baseOffset` | the offset the leader assigned to the batch's **first** record |
| →→ `LogAppendTimeMs` | `INT64` | **2+** | `logAppendTimeMilliseconds` | broker clock, or `-1` under CreateTime |
| →→ `LogStartOffset` | `INT64` | **5+** | `logStartOffset` | lets a producer notice a retention sweep |
| →→ `RecordErrors` | `[]RecordError` | **8+** | `recordErrorList` | "The batch indices of records that caused the batch to be dropped" |
| →→→ `BatchIndex` | `INT32` | 8+ | `failingBatchIndex` | |
| →→→ `BatchIndexErrorMessage` | `NULLABLE_STRING` | 8+ | `failingBatchErrorMessage` | |
| →→ `ErrorMessage` | `NULLABLE_STRING` | **8+** | `errorMessage` | "the common root cause" |
| →→ `CurrentLeader` (tag 0) | `{leader_id, leader_epoch}` | 10+ | `currentLeaderBrokerId`, `currentLeaderEpoch` | KIP-951: lets the producer retry straight at the new leader |
| `ThrottleTimeMs` | `INT32` | **1+** | `throttleTimeMilliseconds` | |
| `NodeEndpoints` (tag 0) | `[]NodeEndpoint` | 10+ | `nodeEndpointList` | endpoints for the leaders named above |

- **`BaseOffset` is the whole point of the response.** A batch of n records starting at `baseOffset` occupies offsets `baseOffset … baseOffset + lastOffsetDelta`. A client that reports per-record offsets computes them from `baseOffset + offsetDelta` ([M7 §3 Records that share a header](../m7-record-batch/README.md#3-records-that-share-a-header--deltas-and-varints-inside-each-record)) — the producer numbered its records 0, 1, 2 *relative* to the batch; the leader supplies the absolute start.
- **Per-partition errors, not per-request.** One bad partition in a `Produce` does not fail the others; each partition answer carries its own `errorCode`.
- **The response may name a new leader (v10+)**, through the tagged `CurrentLeader` and `NodeEndpoints` ([M3 §7 Growing a message without a new version](../m3-encoding/README.md#7-growing-a-message-without-a-new-version--tagged-fields-kip-482)) — a retry hint that avoids a `Metadata` round trip.
- **`ThrottleTimeMs` is honoured by sleeping**, not by retrying hard ([M11 §4 Throttling and quotas](../m11-administration/README.md#4-throttling-and-quotas)).
- **`logAppendTimeMilliseconds` is `-1` under CreateTime** ([M7 §6 Whose clock](../m7-record-batch/README.md#6-whose-clock--create-time-vs-log-append-time)) — "not applicable", not an error.

<details>
<summary>How this compares with AMQP's publisher confirm</summary>

- in [AMQP 0-9-1 M9 §1 Publisher confirms](../../../amqp-0-9-1/modules/m9-confirms/README.md#1-publisher-confirms--an-asynchronous-acknowledgement-channel), `basic.publish` has **no reply at all**; the publisher opts into confirm mode, both sides count publishes silently, and the broker later sends `basic.ack` with the publish sequence number — out of order, possibly batched with `multiple=true`
- Kafka never needed a separate confirm channel: **every** `Produce` (except `acksMode = 0`) already has a response, matched by `correlationId` ([M2 §3 Matching answers to questions](../m2-framing/README.md#3-matching-answers-to-questions--the-correlation-id-and-the-client-id)), and pipelining comes from sending several requests before reading their responses
- and the Kafka answer carries something an AMQP confirm cannot: the **position** the record was given — because in a log the position is permanent and meaningful ([M6 §1 The address of a record](../m6-log-model/README.md#1-the-address-of-a-record--topic-partition-offset)), whereas a queue message has no stable position to report

</details>

Most of the time `errorCode` is `0`. When it is not, the producer has to decide: send the same batch again, refresh its view of the cluster first, or give up.

> *"Which produce errors are worth retrying — and which mean 'retrying will never help'?"*

## 3. When the answer is an error — which to retry
**The immediate instinct:** retry everything a few times.

- **why that fails both ways:**
  - retrying `MESSAGE_TOO_LARGE` wastes the producer's whole `delivery.timeout.ms` on a batch that will never fit
  - retrying `NOT_LEADER_OR_FOLLOWER` *to the same broker* fails identically forever — the leader moved; the fix is to refresh metadata first, then retry at the new leader
  - and retrying `REQUEST_TIMED_OUT` may write the batch twice — the first attempt may already be in the log (that is [§5 A retry that must not duplicate](#5-a-retry-that-must-not-duplicate--idempotence)'s problem)
- so each error needs a known class: retriable or not, and *what to do before* retrying

**The fix — the protocol guide's own error table carries a "Retriable" column.** The `Retriable` column below is from the protocol guide's own error table — a column headed "Retriable" with `True`/`False` per code. It is the authoritative answer to "should I retry the same request".

<span style="color:red">**Error:** the table below lists `UNKNOWN_TOPIC_OR_PARTITION` as code **1** and `UNKNOWN_TOPIC_ID` as code **3**. The correct codes are `UNKNOWN_TOPIC_OR_PARTITION` = **3** and `UNKNOWN_TOPIC_ID` = **100**. Code 1 is `OFFSET_OUT_OF_RANGE`. [M11 §5 The error code table](../m11-administration/README.md#5-the-error-code-table) (the full error table) already has the correct codes. Fix: change the two rows to 3 and 100.</span>

| Code | Name | Retriable | What you do |
|---|---|---|---|
| 0 | `NONE` | — | done |
| 1 | `UNKNOWN_TOPIC_OR_PARTITION` | yes | refresh metadata; the topic may be being created |
| 3 | `UNKNOWN_TOPIC_ID` | yes | refresh metadata (topic ids change on recreate) |
| 5 | `LEADER_NOT_AVAILABLE` | yes | refresh metadata, back off, retry |
| 6 | `NOT_LEADER_OR_FOLLOWER` | yes | the common one: refresh metadata, retry at the new leader |
| 7 | `REQUEST_TIMED_OUT` | yes | retry; the batch may or may not be there — idempotence decides |
| 10 | `MESSAGE_TOO_LARGE` | **no** | the record exceeds `max.message.bytes` |
| 17 | `INVALID_TOPIC_EXCEPTION` | no | bad name |
| 18 | `RECORD_LIST_TOO_LARGE` | no | "The request included message batch larger than the configured segment size on the server" — `log.segment.bytes` |
| 19 | `NOT_ENOUGH_REPLICAS` | yes | the ISR is below `min.insync.replicas` |
| 20 | `NOT_ENOUGH_REPLICAS_AFTER_APPEND` | yes | "Messages are written to the log, but to fewer in-sync replicas than required" |
| 21 | `INVALID_REQUIRED_ACKS` | no | `acksMode` not in {0, 1, -1} |
| 29 | `TOPIC_AUTHORIZATION_FAILED` | no | ACLs |
| 32 | `INVALID_TIMESTAMP` | no | timestamp outside the accepted range |
| 35 | `UNSUPPORTED_VERSION` | no | the batch's magic or the request version is not supported |
| 42 | `INVALID_REQUEST` | no | malformed, or an incompatible broker |
| 43 | `UNSUPPORTED_FOR_MESSAGE_FORMAT` | no | "The message format version on the broker does not support the request" |
| 45 | `OUT_OF_ORDER_SEQUENCE_NUMBER` | no | idempotent producer used a sequence the broker did not expect |
| 46 | `DUPLICATE_SEQUENCE_NUMBER` | — | the batch was already appended; **this is a success in disguise** (code 46 is not an error to the producer) |
| 47 | `INVALID_PRODUCER_EPOCH` | — | a zombie producer was fenced; get a new epoch |
| 49 | `INVALID_PRODUCER_ID_MAPPING` | no | the producer id is not assigned to this transactional id |
| 51 | `CONCURRENT_TRANSACTIONS` | yes | another operation on the same transaction is in flight |
| 52 | `TRANSACTION_COORDINATOR_FENCED` | no | a coordinator is no longer current |
| 56 | `KAFKA_STORAGE_ERROR` | yes | disk error on the leader |
| 59 | `UNKNOWN_PRODUCER_ID` | — | retention deleted the producer's state; reset the sequence |
| 74 | `FENCED_LEADER_EPOCH` | yes | refresh metadata |
| 75 | `UNKNOWN_LEADER_EPOCH` | yes | refresh metadata |
| 76 | `UNSUPPORTED_COMPRESSION_TYPE` | no | the broker cannot decode the codec |
| 87 | `INVALID_RECORD` | no | a record failed broker-side validation |
| 90 | `PRODUCER_FENCED` | no | a newer producer with the same `transactionalId` |
| 120 | `TRANSACTION_ABORTABLE` | no | KIP-890; abort the transaction and carry on |

- **`NOT_LEADER_OR_FOLLOWER` covers both cases.** "For requests intended only for the leader, this error indicates that the broker is not the current leader. For requests intended for any replica, this error indicates that the broker is not a replica of the topic partition." There is no separate `NOT_LEADER` code.
- **`REPLICA_NOT_AVAILABLE` (9) is a subset:** "Produce/Fetch requests and other requests intended only for the leader or follower return `NOT_LEADER_OR_FOLLOWER` if the broker is not a replica of the topic-partition."
- **Most retriable errors are really "your metadata is stale" errors** (3, 5, 6, 74, 75) — exactly the refresh-on-error loop of [M5 §5 Keeping the map fresh](../m5-conversation/README.md#5-keeping-the-map-fresh--caching-refreshing-and-routing). The response's `CurrentLeader` tag (v10+) short-cuts the refresh.
- the full table, for every API, is [M11 §5 The error code table](../m11-administration/README.md#5-the-error-code-table)

The error table says *whether* to retry. But it has quietly assumed the producer already knows *which partition* a record belongs to — the request names one per batch.

> *"Who decides that a `page-views` record for user 42 goes to partition 3 — and why isn't it the broker?"*

## 4. Which partition — the producer chooses
**The immediate instinct:** let the broker decide, like an AMQP exchange routes by routing key ([AMQP 0-9-1 M6 §4 The Mechanism of Routing](../../../amqp-0-9-1/modules/m6-routing/README.md#4-the-mechanism-of-routing--how-a-message-moves-from-exchange-to-queue)).

- **why Kafka does not:** to route by key the broker would have to sit in front of every partition and look inside each record — but a `Produce` goes **directly to one partition's leader** ([M5 §5 Keeping the map fresh](../m5-conversation/README.md#5-keeping-the-map-fresh--caching-refreshing-and-routing)), and the batch is opaque bytes the broker stores and serves without re-encoding ([M7 §9 Where batches sit in a Produce and a Fetch](../m7-record-batch/README.md#9-where-batches-sit-in-a-produce-and-a-fetch--and-how-a-reader-walks-them)). There is no broker-side point at which "route this record" could happen without breaking both.
- Origins already settled it: [the producer chooses the partition](../m1-origins/README.md#problem-hot-log), so records with the same key land in the same ordered lane

"The Kafka clients directly control this assignment, the brokers themselves enforce no particular semantics of which messages should be published to a particular partition." There is **no partitioner in the protocol** — `Produce` names partitions; the broker does not hash a key.

**The fix — a deterministic client-side function of the key.** What the Java client does, from `BuiltInPartitioner`:

```
function partitionForKey(serializedKeyBytes, partitionCount):
    return positive(murmur2(serializedKeyBytes)) % partitionCount
```

<span style="color:red">**Thought probe:** Changing the partition count $N$ in standard `hash(key) % N` breaks key routing for future events. To minimize key remapping when scaling partitions live, consider Jump Consistent Hashing (`jump_consistent_hash(key, N)`):</span>
  - <span style="color:red">When adding the 13th partition ($P_{12}$): $\approx 92.3\%$ ($\frac{12}{13}$) of `user_id`s stay in their original partitions (mapping never moves).</span>
  - <span style="color:red">Only $\approx 7.7\%$ ($\frac{1}{13}$) of `user_id`s "flock" to new Partition 12, drawn evenly from across the existing 12 partitions.</span>

- **The default keyed partitioner is `murmur2` (the 32-bit MurmurHash2 function) with `toPositive`, taken modulo the partition count.** "the default hashing function to choose a partition from the serialized key bytes."
- **`toPositive` is `hash & 0x7fffffff`** — masking the sign bit, *not* `abs()`. Using `abs()` gives different partitions for `Integer.MIN_VALUE` and, more importantly, is a different function than the one everyone else uses. Two clients that want to agree on partitioning must use the identical function.
- **A custom partitioner is a client-side function only.** The broker has no idea, which is why "If two clients want to use the same partitioning scheme they must use the same method to compute the mapping of key to partition."

**The doubt that follows — and with no key?**
- the instinct is round-robin: record 1 to partition 0, record 2 to partition 1, …
- **why that fails:** every record opens a new tiny batch on a different partition, so batching (and with it compression, [M7 §5 What exactly gets compressed](../m7-record-batch/README.md#5-what-exactly-gets-compressed)) collapses
- **Without a key, Kafka does not round-robin** (since KIP-794 it is *sticky*): a partition is chosen pseudo-randomly, and the producer keeps sending to it until it has produced `batch.size` bytes, then switches. `BuiltInPartitioner.nextPartition` picks `random % availablePartitionCount` where `random = toPositive(ThreadLocalRandom.nextInt())`, and may weight by per-partition queue depth (adaptive partitioning) and by rack.
- **`partitioner.adaptive.partitioning.enable`** (default true) weights partitions by how much data is queued towards them; **`partitioner.availability.timeout.ms`** excludes slow partitions; **`partitioner.rack.aware`** prefers partitions led by a broker in the producer's rack (`client.rack`); **`partitioner.ignore.keys`** ignores keys entirely.

**The protocol consequence:** the caller must supply a `partitionIndex` per record. A client library that offers "produce by key" must compute the partition itself, then group records by (topic, partition) into batches, then send those partitions in one `Produce` per leader.

**Example — `page-views` with 12 partitions:**
- the record for user `42` has key bytes `"42"`; the producer computes `toPositive(murmur2("42")) % 12` and gets some partition `p`; every later record keyed `"42"` gets the same `p`, so user 42's views stay in offset order
- a keyless heartbeat-style record goes to whichever partition is currently "sticky", and the next ~16 KB of keyless records join it in the same batch
- **adding partitions breaks the mapping** — `% 13` sends `"42"` somewhere else; that is why `CreatePartitions` ([M11 §1 `CreateTopics`, `DeleteTopics`, `CreatePartitions`, `DeleteRecords`](../m11-administration/README.md#1-createtopics-deletetopics-createpartitions-deleterecords)) is a decision about ordering, not just capacity

The producer can now build a `Produce` for any record. And it can read the answer. What it cannot yet do is survive the most common answer of all: *no answer*.

> *"The request times out. Was the batch appended or not? If the producer sends it again and the first attempt did land, the log has the same views twice — how is a retry made safe?"*

## 5. A retry that must not duplicate — idempotence
**The problem the broker solves:** "If a producer attempts to publish a message and experiences a network error, it cannot be sure if this error happened before or after the message was committed." Before 0.11 the only choice was to resend, giving at-least-once.

**The immediate instinct:** just retry. **Why it fails:**
- the leader appended batch A and replicated it; the response was lost (a dropped connection, a `REQUEST_TIMED_OUT`); the producer resends batch A
- the leader appends it **again**, at new offsets — the log is append-only ([M6 §1 The address of a record](../m6-log-model/README.md#1-the-address-of-a-record--topic-partition-offset)), so nothing can be "un-appended"
- every reader now sees those page views twice

**The second instinct:** let the broker remember what it has already appended, and drop the repeat.
- **the doubt:** remember *what*? Comparing record bytes is expensive and wrong (two genuinely different views can be byte-identical). The broker needs an **identity for the writer** and a **position in that writer's stream**.

**The fix — a producer id plus a per-partition sequence number**, in the design doc's words:

> "the broker assigns each producer an ID and deduplicates messages using a sequence number that is sent by the producer along with every message."

The id is obtained once, up front:

**`InitProducerIdRequest` (key 22)** — `validVersions: "0-6"`, `flexibleVersions: "2+"`, header v1 for 0–1 and v2 for 2+.

| Field | Type | Versions | Plain name | Meaning |
|---|---|---|---|---|
| `TransactionalId` | `NULLABLE_STRING` | 0+ | `transactionalId` | "or null if the producer is not transactional" |
| `TransactionTimeoutMs` | `INT32` | 0+ | `transactionTimeoutMilliseconds` | "the time in ms to wait before aborting idle transactions" |
| `ProducerId` | `INT64` | 3+ | `producerId` | KIP-360: resume after `INVALID_PRODUCER_EPOCH` |
| `ProducerEpoch` | `INT16` | 3+ | `producerEpoch` | checked against the broker's; a mismatch is an error |
| `Enable2Pc` | `BOOLEAN` | 6+ (trunk) | `enableTwoPhaseCommitFlag` | KIP-939 |
| `KeepPreparedTxn` | `BOOLEAN` | 6+ (trunk) | `keepPreparedTransactionFlag` | KIP-939 |

**Response:** `ThrottleTimeMs`, `ErrorCode`, `ProducerId`, `ProducerEpoch` (plus KIP-939 fields at v6).

And the sequence travels in the batch header fields [M7 §2 Make the batch the unit](../m7-record-batch/README.md#2-make-the-batch-the-unit--the-record-batch-header-byte-by-byte) introduced and left at `-1`. The wire enforcement, from *Message Format*:

> "The base sequence number must be preserved for duplicate checking (the broker checks incoming Produce requests for duplicates by verifying that the first and last sequence numbers of the incoming batch match the last from that producer)."

So the rules:

1. **On a fresh producer**, call `InitProducerId` with `transactionalId = null` and get `producerId` and `producerEpoch`.
2. **Per (topic, partition)**, keep a counter `nextSequenceNumber`, starting at 0. A batch's header carries `baseSequence = nextSequenceNumber`; after the batch is built, `nextSequenceNumber += recordCount`.
3. **The broker keeps, per producer and partition, the last `(epoch, firstSequence, lastSequence)` it appended**, and rejects a batch whose sequence is not the next expected one (`OUT_OF_ORDER_SEQUENCE_NUMBER` 45) or which exactly matches the last one (`DUPLICATE_SEQUENCE_NUMBER` 46 — no new append).
4. **The broker retains a bounded window of producer state** — `RecordBatch.NUM_BATCHES_RETAINED_PER_PRODUCER` (5) batches. This is why `max.in.flight.requests.per.connection` must not exceed that when idempotence is on: the Java client throws a `ConfigException` — "To use the idempotent producer, `max.in.flight.requests.per.connection` must be set to at most 5." Beyond the window, a retry could not be recognised.
5. **`producerEpoch` fences a restarted producer.** A new `InitProducerId` for the same `transactionalId` bumps the epoch, so any in-flight batch from the previous instance is rejected with `INVALID_PRODUCER_EPOCH` (47) — the zombie is stopped. "a restarted application causes any in-flight transaction from the previous instance to abort."
6. **`UNKNOWN_PRODUCER_ID` (59) means the broker forgot you** — usually because retention removed the partition's records that carried your producer state: "Once the last records of the producerId are removed, the producer's metadata is removed from the broker, and future appends by the producer will return this exception." Reset the sequence.

<details>
<summary>Step-by-step trace: a lost response, a retry, and the dedupe</summary>

Producer `producerId = 9001`, `producerEpoch = 0`, writing to `page-views` partition 3.

- **Batch A** — 3 records, `baseSequence = 0` (covers sequences 0–2). Leader appends at offsets 500–502, records `(epoch 0, first 0, last 2)` for producer 9001. The response is lost.
- **Batch B** — 2 records, `baseSequence = 3` (sequences 3–4), already in flight on the same connection. Leader expects 3, gets 3 → appends at 503–504, records `(0, 3, 4)`.
- **Retry of batch A** — same bytes, `baseSequence = 0`. The leader finds `first 0, last 2` among the last five batches it retained for 9001 → **no append**, answers `DUPLICATE_SEQUENCE_NUMBER` (46). The producer treats it as success; offsets 500–502 hold exactly one copy.
- **A bug instead** — a batch arrives with `baseSequence = 7` when the leader expects 5 → `OUT_OF_ORDER_SEQUENCE_NUMBER` (45): a gap means a batch went missing, and accepting it would silently reorder the partition.
- **A zombie** — the process is restarted with the same `transactionalId`; the new instance's `InitProducerId` bumps the epoch to 1. A late batch from the old instance with epoch 0 → `INVALID_PRODUCER_EPOCH` (47).

</details>

**Since Kafka 3.0 the defaults favour idempotence:** `enable.idempotence` defaults to **`true`**, and `acks` defaults to **`all`** (on trunk at least — `ACKS_CONFIG` default is `"all"`). The producer validates the combination: "Note that enabling idempotence requires this config value to be 'all'." and "Must set `retries` to non-zero when using the idempotent producer." If you set `acks=1` or `retries=0` without explicitly asking for idempotence, the client silently **disables** idempotence.

- **contrast with [AMQP 0-9-1 M9 §3 Delivery guarantees](../../../amqp-0-9-1/modules/m9-confirms/README.md#3-delivery-guarantees--what-the-protocol-gives-you-and-what-you-still-owe):** AMQP gives at-least-once and says dedupe is *your* job ("the protocol has no 'exactly once' primitive"). Kafka moves the dedupe for the *producer-to-log* hop into the broker, because the log has something a queue does not: a stable, ordered position per writer per partition to compare against.

Idempotence makes one partition's retries safe. But it introduced a pile of client-side settings that interact — and getting one wrong silently turns idempotence off.

> *"Which producer settings decide durability, retries and ordering — and how do they show up on the wire?"*

## 6. The knobs — durability, retries, ordering and timeouts
**The instinct:** treat these as independent tuning dials. **Why that fails:** most of them are constraints on each other — `acks` decides whether idempotence is allowed, `max.in.flight` must fit the broker's dedupe window, and the client's timeout must exceed the broker's.

The client-side knobs (defaults from `ProducerConfig` on trunk):

| Config | Default | Wire effect |
|---|---|---|
| `acks` | `"all"` (`-1`) | `acksMode` |
| `enable.idempotence` | `true` | `producerId`/`producerEpoch`/`baseSequence` are real, not `-1` |
| `retries` | `Integer.MAX_VALUE` | how many times the same batch may be resent |
| `delivery.timeout.ms` | `120000` | the hard upper bound on the life of a batch, including all retries |
| `request.timeout.ms` | `30000` | must be **greater** than the broker's `replica.lag.time.max.ms`, "to reduce the possibility of message duplication due to unnecessary producer retries" |
| `max.in.flight.requests.per.connection` | `5` | bounds in-flight requests per connection; must be ≤ 5 with idempotence |
| `linger.ms` | `5` (4.0+; was 0) | how long a batch waits to fill |
| `batch.size` | `16384` | the batch cap; **no record larger than this is batched** |
| `max.request.size` | `1048576` | "effectively a cap on the maximum uncompressed record batch size" |
| `compression.type` | `none` | the batch's attributes bits 0–2 |
| `transaction.timeout.ms` | `60000` | `transactionTimeoutMilliseconds` in `InitProducerId` |

- **Ordering is only guaranteed within a partition, and only if you do not let retries overtake each other.** With idempotence on, the broker's sequence check turns out-of-order arrival into `OUT_OF_ORDER_SEQUENCE_NUMBER` rather than silent reordering. With idempotence off and `max.in.flight.requests.per.connection > 1`, "there is a risk of" reordering — the schema's own warning.
  - *the failure in one line:* batch 1 fails, batch 2 succeeds, batch 1's retry succeeds → the partition holds 2 before 1
- **`acks=0` means there is no response at all.** The producer reports every offset as `-1`, `retries` cannot help ("as the client won't generally know of any failures"), and `delivery.timeout.ms` still applies to the buffered batch.
- **A retry with `acks=all` and `min.insync.replicas` below 2 can produce duplicates** unless idempotence is on — the retry arrives after a leader change and the new leader has no producer state.
- **`NotEnoughReplicasException` vs `NotEnoughReplicasAfterAppendException`** are the two distinct outcomes of the `min.insync.replicas` check (19 and 20). The second means the records *may* be there; with idempotence, the retry is safe.

Every write to *one* partition is now durable to a chosen degree, retry-safe, and ordered. But the applications Origins promised — a stream processor that reads `page-views`, writes per-user counts to `view-counts` partition 2 and a fraud signal to `alerts` partition 9, and records that it has consumed input offset 1042 — write to *several* partitions as one logical step.

> *"Two `Produce` requests to two partitions — one succeeds, the producer crashes before the other. How does a group of writes, across partitions and across leaders, land all-or-nothing?"*

## 7. All or nothing across partitions — transactions
**The immediate instinct:** send the two `Produce` requests and hope both succeed.

- **why that fails:** they go to *different leaders* ([M5 §5 Keeping the map fresh](../m5-conversation/README.md#5-keeping-the-map-fresh--caching-refreshing-and-routing)), possibly different brokers; a crash between them leaves `view-counts` updated and `alerts` not — and the input offset either committed (the input is skipped on restart: lost alert) or not committed (the count is reapplied on restart: double count)
- **the second instinct:** have the leaders agree with each other — but partition leaders never talk to each other about producer writes; each owns only its own log
- **so something else must own the transaction's state**: which partitions it touched, and whether it ended in commit or abort — and that state must itself be durable and replicated. The pattern from [M6 §7 The log stores its own bookkeeping](../m6-log-model/README.md#7-the-log-stores-its-own-bookkeeping--the-internal-topics) repeats: put it in a log. That log is `__transaction_state`, and the broker that leads the relevant partition of it is the **transaction coordinator**.

Only the **producer** is transactional in Kafka. "In Kafka, the consumer and producer are separate, and it is only the producer which is transactional. It is however able to make transactional updates to the consumer's position (confusingly called the 'committed offset'), and it is this which gives the overall exactly-once behavior."

**The fix — the full request sequence:**

```
 1. FindCoordinator       key 10, coordinatorKeyType = 1, key = transactionalId
        → the transaction coordinator's broker
 2. InitProducerId        key 22, transactionalId = <id>, transactionTimeoutMs = N
        → producerId, producerEpoch     (fences any previous instance)
 3. AddPartitionsToTxn    key 24, transactionalId, producerId, producerEpoch,
                          topics[partitionIndexes]          ← every partition you will write to
 4. Produce …             key 0, transactionalId = <id>, batches with attributes bit 4 set
                          (and, at Produce v12+/KIP-890, adding a partition can ride this request)
 5. AddOffsetsToTxn       key 25   ← only if the transaction also commits consumer offsets
 6. TxnOffsetCommit       key 28   ← the offsets themselves, sent to the GROUP coordinator
 7. EndTxn                key 26, committed = true | false
        → the coordinator writes a COMMIT or ABORT control batch per partition
```

| API | Fields that matter | Plain names |
|---|---|---|
| `AddPartitionsToTxnRequest` (24) | v0–3: `TransactionalId`, `ProducerId`, `ProducerEpoch`, `Topics[ Name, Partitions[] ]`. **v4+** wraps each transaction in a `Transactions[]` struct with a `VerifyOnly` flag "to check if partitions are already in transaction" | `transactionalId`, `producerId`, `producerEpoch`, `topicPartitionsToAdd` |
| `AddOffsetsToTxnRequest` (25) | `TransactionalId`, `ProducerId`, `ProducerEpoch`, `GroupId` | `transactionalId`, `producerId`, `producerEpoch`, `consumerGroupId` |
| `TxnOffsetCommitRequest` (28) | `TransactionalId`, `GroupId`, `ProducerId`, `ProducerEpoch`, `GenerationId`, `MemberId`, `GroupInstanceId`, `Topics[Name, Partitions[PartitionIndex, CommittedOffset, CommittedLeaderEpoch, CommittedMetadata]]` | as named |
| `EndTxnRequest` (26) | `TransactionalId`, `ProducerId`, `ProducerEpoch`, `Committed` (bool) | `transactionalId`, `producerId`, `producerEpoch`, `commitFlag` |
| `WriteTxnMarkersRequest` (27) | **broker-to-broker only.** The coordinator sends it to each affected partition leader, which appends the control batch | — |

- **why step 3 exists:** the coordinator must know *every* partition touched, so that at `EndTxn` it can write a marker into each — a partition it never heard of would keep the transaction's records undecided forever
- **why step 5/6 exist:** committing the *input* offset inside the same transaction is what closes the "lost alert / double count" gap above — the consumed position and the produced output commit or abort together
- **`EndTxn` is asynchronous**: the coordinator answers before every marker is written. That is why `CONCURRENT_TRANSACTIONS` (51) exists, and why KIP-890 Part 2 introduced a server-side retry for `AddPartitionsToTxn` rather than a client one.
- **`committed = true` writes a COMMIT control batch to every partition; `false` writes an ABORT batch.** Both are ordinary record batches with `isControlBatch` set ([M7 §8 Records that are not data](../m7-record-batch/README.md#8-records-that-are-not-data--control-batches-and-transaction-markers)).
- **KIP-890 "Transactions Server Side Defense" (Kafka 4.0, `transaction.version=2`)** "bumps the producer epoch on every transaction to ensure every transaction includes the intended messages and duplicates are not written as part of the next transaction", and collapses the client-side add-then-verify round trip into one server-side call. Configured by the `add.partitions.to.txn.retry.backoff.ms` family.
- **`transactionalId` is what makes recovery possible.** On restart the producer calls `InitProducerId` with the same `transactionalId`; the coordinator aborts any still-open transaction of the previous instance. That is why `transactionalId` must be stable per logical producer.
- **A transactional produce must carry `transactionalId` in the request *and* a real `producerId` in the batch**, and its batch attributes bit 4 must be set. A producer that forgets the `transactionalId` field gets `INVALID_TXN_STATE` (48) or an authorisation failure.

<details>
<summary>Trace: the stream processor's one step, as a transaction</summary>

- `FindCoordinator(keyType=1, key="view-counter-0")` → broker 5 is the transaction coordinator
- `InitProducerId("view-counter-0")` → `producerId 7300`, `producerEpoch 4` (the previous instance had 3 and is now fenced)
- `AddPartitionsToTxn` → `view-counts/2`, `alerts/9`
- `Produce` to the leader of `view-counts/2`, and `Produce` to the leader of `alerts/9` — both batches with attributes bit 4 set, `producerId 7300`
- `AddOffsetsToTxn(groupId = "view-counter")`, then `TxnOffsetCommit` to the **group** coordinator: `page-views/3 → 1043`
- `EndTxn(committed = true)` → broker 5 sends `WriteTxnMarkers` to both leaders and to the `__consumer_offsets` leader; each appends a COMMIT control batch
- **if the process dies before `EndTxn`**: the next instance's `InitProducerId` makes the coordinator write ABORT markers instead — or `transaction.timeout.ms` does it for an instance that never comes back

</details>

A transaction can now end in abort. But look at what an abort *is*: the aborted batches were already appended to `view-counts/2` and `alerts/9` — the log is append-only, so they are still there, at real offsets, and a COMMIT or ABORT marker sits after them.

> *"Aborted records are physically in the log. How does a reader avoid seeing them — and avoid seeing records whose transaction has not decided yet?"*

## 8. Hiding aborted records from readers — isolation levels
**The immediate instinct:** have the broker delete or skip aborted records when serving a read.

- **why that fails:** deleting from the middle of a log breaks the offset model ([M6 §1 The address of a record](../m6-log-model/README.md#1-the-address-of-a-record--topic-partition-offset)); skipping would force the broker to decode every batch on the read path, which it deliberately never does ([M7 §5 What exactly gets compressed](../m7-record-batch/README.md#5-what-exactly-gets-compressed), [M7 §9 Where batches sit in a Produce and a Fetch](../m7-record-batch/README.md#9-where-batches-sit-in-a-produce-and-a-fetch--and-how-a-reader-walks-them))
- and a follower must copy aborted records too (they are part of the log), so the log itself cannot change
- **so the broker draws a line and hands over a list**, and the *reader* does the filtering:
  - the line is the **last stable offset** ([M6 §4 What may a reader see](../m6-log-model/README.md#4-what-may-a-reader-see--three-offsets)) — below it, every transaction is decided
  - the list is the aborted transactions in the range served: `(producerId, firstOffset)` pairs

**The fix — an `isolationLevel` on the read.** The **`isolationLevel`** field appears in `Fetch` (v4+) and `ListOffsets` (v2+), `int8`:
- `0` = `READ_UNCOMMITTED`: "makes all records visible" — including records from transactions that later abort, and records from transactions that have not ended.
- `1` = `READ_COMMITTED`: "non-transactional and COMMITTED transactional records are visible. To be more concrete, READ_COMMITTED returns all data from offsets smaller than the current LSO (last stable offset), and enables the inclusion of the list of aborted transactions in the result, which allows consumers to discard ABORTED transactional records."

- **A `read_committed` consumer must do the filtering itself.** The broker's contract is: truncate the response at `lastStableOffset`, and give the consumer `aborted_transactions[] = [{producer_id, first_offset}]` so it can drop any batch whose `producerId` matches an aborted entry at or after `first_offset`. Until a subsequent `Fetch` shows the transaction resolved, the consumer must buffer rather than emit.
- **`ListOffsets` takes an isolation level too**, so that "the latest offset" means "the latest *readable* offset" for a `read_committed` consumer. The Java client enforces this: `forConsumer(isolationLevel)` raises the minimum `ListOffsets` version to 2 when the isolation level is `READ_COMMITTED`.
- **`read_committed` and `enable.auto.commit=false` are both required for exactly-once from a client.** The design doc: "The consumer configuration must include `isolation.level=read_committed` and `enable.auto.commit=false`."
- **The consumer does not rewind itself after an abort.** "the application's state and in particular the current position of the consumer must be reset explicitly so that it can reprocess the records processed by the aborted transaction."
- control batches themselves are never handed to the application ([M7 §8 Records that are not data](../m7-record-batch/README.md#8-records-that-are-not-data--control-batches-and-transaction-markers))

**Example — a `read_committed` read of `alerts/9`:**
- log: offsets 200–204 non-transactional; 205–207 from producer 7300 (aborted, ABORT marker at 208); 209–210 from producer 7400 (transaction still open)
- `lastStableOffset = 209` — the reader is served up to 208 and nothing beyond, even though the high watermark is 211
- `aborted_transactions = [{producerId: 7300, firstOffset: 205}]` → the reader drops 205–207, skips the control record at 208, and emits 200–204
- once 7400 commits, the LSO moves past 210 and the next `Fetch` delivers 209–210

Every piece the producer touches has now been derived on its own. One thing left: assembling a batch the way a real producer does, so that the CRC, the deltas and the attributes all come out right.

> *"In what order does the producer append records, compress, checksum and frame a batch — so that [M7 The record batch](../m7-record-batch/README.md)'s byte layout comes out exactly?"*

## 9. Putting it together — how the producer assembles and seals a batch
```
function appendRecordToBatch(batch, timestampMilliseconds, keyBytes, valueBytes, headerList):
    offsetDelta  = batch.recordCount
    timestampDelta = timestampMilliseconds - batch.baseTimestamp
    recordBytes  = encodeRecord(offsetDelta, timestampDelta, keyBytes, valueBytes, headerList)
    batch.recordsRegion = batch.recordsRegion + recordBytes
    batch.recordCount   = batch.recordCount + 1
    batch.lastOffsetDelta = offsetDelta
    batch.maxTimestamp  = max(batch.maxTimestamp, timestampMilliseconds)

function sealBatch(batch, compressionCodec) -> recordBatchBytes:
    recordsRegion = batch.recordsRegion
    if compressionCodec != NONE:
        recordsRegion = compress(compressionCodec, recordsRegion)
    attributes = compressionCodec                     # bits 0-2
               | (batch.timestampType == LOG_APPEND_TIME ? 0x0008 : 0)
               | (batch.transactional ? 0x0010 : 0)
               | (batch.controlBatch  ? 0x0020 : 0)
    tail = int16(attributes)
         + int32(batch.lastOffsetDelta)
         + int64(batch.baseTimestamp)
         + int64(batch.maxTimestamp)
         + int64(batch.producerId)
         + int16(batch.producerEpoch)
         + int32(batch.baseSequence)
         + int32(batch.recordCount)
         + recordsRegion
    crc  = crc32c(tail)                              # covers attributes .. end
    afterLength = int32(batch.partitionLeaderEpoch)
                + int8(2)                            # magic
                + uint32(crc)
                + tail
    return int64(batch.baseOffset) + int32(length(afterLength)) + afterLength
```

Three things that this pseudocode makes explicit and that the prose does not:

- **The CRC is computed over `tail` only**, and `tail` starts at `attributes`. Everything before it — `baseOffset`, `batchLength`, `partitionLeaderEpoch`, `magic`, `crc` — is outside the checksum.
- **Compression happens before the CRC**, because the CRC covers the compressed bytes.
- **`batchLength` is derived from `afterLength`**, and `afterLength` starts at `partitionLeaderEpoch`. So `batchLength = length(tail) + 9` (4 for the epoch, 1 for the magic, 4 for the CRC). Check against [M13 §11 Annotated byte samples](../m13-implementation/README.md#11-annotated-byte-samples): `tail` is 53 bytes, so `batchLength = 62`. ✓

**The full producer path, end to end:**
1. `partitionForKey` ([§4 Which partition](#4-which-partition--the-producer-chooses)) → pick the batch for (topic, partition)
2. `appendRecordToBatch` until `batch.size` is reached or `linger.ms` expires ([§6 The knobs](#6-the-knobs--durability-retries-ordering-and-timeouts))
3. stamp `producerId`/`producerEpoch`/`baseSequence` from `InitProducerId` and the per-partition counter ([§5 A retry that must not duplicate](#5-a-retry-that-must-not-duplicate--idempotence)); leave `baseOffset` and `partitionLeaderEpoch` at `-1` ([M7 §2 Make the batch the unit](../m7-record-batch/README.md#2-make-the-batch-the-unit--the-record-batch-header-byte-by-byte))
4. `sealBatch`
5. group sealed batches by leader, build one `Produce` per leader ([§1 The append request](#1-the-append-request--produce)), send with a fresh `correlationId`
6. read `baseOffset` per partition ([§2 The leader's answer](#2-the-leaders-answer--the-produce-response)), or classify the error and retry ([§3 When the answer is an error](#3-when-the-answer-is-an-error--which-to-retry))

A record is now appended at a known offset, replicated to the ISR, committed below the high watermark, retry-safe, and — when it must be — atomic with writes to other partitions. Everything up to here has been about the *writing* side of the log.

> *"The record is in the log. How does a reader ask for it — without spinning on an empty partition — and how do ten instances of the same application share a topic's partitions and remember how far they got?"*

---

## Sources
- [Apache Kafka, "Protocol" guide](https://kafka.apache.org/protocol.html) — owns the wire protocol: framing, headers, types and versioning.
- [Kafka message schemas (`clients/src/main/resources/common/message`)](https://github.com/apache/kafka/tree/trunk/clients/src/main/resources/common/message) — owns the per-API request and response layouts.
- [Apache Kafka, "Design"](https://raw.githubusercontent.com/apache/kafka/trunk/docs/design/design.md) — owns idempotence and transactions.
- [Apache Kafka, "Transaction Protocol"](https://raw.githubusercontent.com/apache/kafka/trunk/docs/operations/transaction-protocol.md) — owns KIP-890.

**Verification note:** Split from `system-design/deep-applications/archive/kafka.md`. Claims are sourced inline and in [M18 §2 References](../m18-appendix/README.md#2-references); the limits of certainty are in [M18 §3 Notes on certainty](../m18-appendix/README.md#3-notes-on-certainty). Errors already found in this module are marked in red where they occur.
