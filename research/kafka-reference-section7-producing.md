# Reference archive — §7 (producing), pre-derivation version

This is the full, previously-written content of §7 (producing) in `kafka.md`, saved here for reference before that chapter was rebuilt using the same first-principles derivation method used in `amqp.md` (Origins → one question per section → each section's last question opens the next).

All facts here remain accurate and sourced from the Kafka protocol guide, the message schemas, the design docs and the KIPs. They are re-derived in the main document rather than stated directly, so the reasoning is visible. Section numbers and cross-references below are the **old** numbering.

---

## 7. The sub-problem: how do I append, and how do I know it is durable — producing

**The problem.** You have a record batch and a target partition. You must get it appended at a known offset, learn that offset, know whether a retry would duplicate it, and be able to say — for a group of writes across partitions — that either all of them happened or none did.

**The solution in one line.** `Produce` names topics and partitions and carries one batch per partition; the response gives an `errorCode`, the `baseOffset` the leader assigned, and (from v2) a `logAppendTimeMs`. Idempotence comes from `InitProducerId` giving you a `producerId`/`producerEpoch` plus a per-partition sequence in each batch. Transactions add `AddPartitionsToTxn`, `EndTxn`, and broker-written control batches.

---

### 7.1 The `Produce` request

**`ProduceRequest` (key 0)** — `validVersions: "3-14"` on 4.x/trunk (versions 0–2 were removed in 4.0); `flexibleVersions: "9+"`; header v1 for 0–8 and v2 for 9+.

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

- **Version 3 is the minimum that matters**: it added `transactionalId` *and* record batch format v2 support: "Version 3 adds the transactional ID… Version 3 also adds support for Kafka Message Format v2."
- **Version 4** adds nothing but a promise: "the requester must be prepared to handle a `KAFKA_STORAGE_ERROR`."
- **Version 7** allows zstd. **Version 8** adds the response's `RecordErrors`/`ErrorMessage` (KIP-467). **Version 9** is flexible. **Version 13** switches to topic ids.
- **`TimeoutMs` is the broker-side wait for replication**, not a network timeout. A client must always set its own request timeout *above* it.
- **`Records = null` is legal and means "no records for this partition"** — a partition entry with no batch is a no-op, and the broker answers it with `errorCode = 0`, `baseOffset = -1`.

---

### 7.2 The `Produce` response

**`ProduceResponse` (key 0)** — `validVersions: "3-14"`, `flexibleVersions: "9+"`, header v0 for 0–8, v1 for 9+.

| Field | Type | Versions | Plain name | Meaning |
|---|---|---|---|---|
| `Responses` | `[]TopicProduceResponse` | 0+ | `topicProduceResponseList` | one per **requested** topic |
| → `Name` / `TopicId` | `STRING` (0–12) / `UUID` (13+) | | `topicName` / `topicId` | |
| → `PartitionResponses` | | 0+ | `partitionProduceResponseList` | |
| →→ `Index` | `INT32` | 0+ | `partitionIndex` | |
| →→ `ErrorCode` | `INT16` | 0+ | `errorCode` | 0 or a produce error (§7.3) |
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

- **`BaseOffset` is the whole point of the response.** A batch of n records starting at `baseOffset` occupies offsets `baseOffset … baseOffset + lastOffsetDelta`. A client that reports per-record offsets computes them from `baseOffset + offsetDelta`.
- **Per-partition errors, not per-request.** One bad partition in a `Produce` does not fail the others; each partition answer carries its own `errorCode`.
- **The response may name a new leader (v10+)**, which is a retry hint that avoids a `Metadata` round trip.
- **`ThrottleTimeMs` is honoured by sleeping**, not by retrying hard (§9.4).

---

### 7.3 The errors a producer actually meets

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

- **The `Retriable` column is from the protocol guide's own error table** — a column headed "Retriable" with `True`/`False` per code. It is the authoritative answer to "should I retry the same request".
- **`NOT_LEADER_OR_FOLLOWER` covers both cases.** "For requests intended only for the leader, this error indicates that the broker is not the current leader. For requests intended for any replica, this error indicates that the broker is not a replica of the topic partition." There is no separate `NOT_LEADER` code.
- **`REPLICA_NOT_AVAILABLE` (9) is a subset:** "Produce/Fetch requests and other requests intended only for the leader or follower return `NOT_LEADER_OR_FOLLOWER` if the broker is not a replica of the topic-partition."

---

### 7.4 Choosing a partition

"The Kafka clients directly control this assignment, the brokers themselves enforce no particular semantics of which messages should be published to a particular partition." There is **no partitioner in the protocol** — `Produce` names partitions; the broker does not hash a key.

What the Java client does, from `BuiltInPartitioner`:

```
function partitionForKey(serializedKeyBytes, partitionCount):
    return positive(murmur2(serializedKeyBytes)) % partitionCount
```

- **The default keyed partitioner is `murmur2` (the 32-bit MurmurHash2 function) with `toPositive`, taken modulo the partition count.** "the default hashing function to choose a partition from the serialized key bytes."
- **`toPositive` is `hash & 0x7fffffff`** — masking the sign bit, *not* `abs()`. Using `abs()` gives different partitions for `Integer.MIN_VALUE` and, more importantly, is a different function than the one everyone else uses. Two clients that want to agree on partitioning must use the identical function.
- **Without a key, Kafka does not round-robin** (since KIP-794 it is *sticky*): a partition is chosen pseudo-randomly, and the producer keeps sending to it until it has produced `batch.size` bytes, then switches. `BuiltInPartitioner.nextPartition` picks `random % availablePartitionCount` where `random = toPositive(ThreadLocalRandom.nextInt())`, and may weight by per-partition queue depth (adaptive partitioning) and by rack.
- **`partitioner.adaptive.partitioning.enable`** (default true) weights partitions by how much data is queued towards them; **`partitioner.availability.timeout.ms`** excludes slow partitions; **`partitioner.rack.aware`** prefers partitions led by a broker in the producer's rack (`client.rack`); **`partitioner.ignore.keys`** ignores keys entirely.
- **A custom partitioner is a client-side function only.** The broker has no idea, which is why "If two clients want to use the same partitioning scheme they must use the same method to compute the mapping of key to partition."
- **The protocol consequence:** the caller must supply a `partitionIndex` per record. A client library that offers "produce by key" must compute the partition itself, then group records by (topic, partition) into batches, then send those partitions in one `Produce`.

---

### 7.5 Idempotence: `InitProducerId`, sequences, and the dedupe window

**The problem the broker solves:** "If a producer attempts to publish a message and experiences a network error, it cannot be sure if this error happened before or after the message was committed." Before 0.11 the only choice was to resend, giving at-least-once.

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

The idempotence mechanism, in the design doc's words:

> "the broker assigns each producer an ID and deduplicates messages using a sequence number that is sent by the producer along with every message."

And the wire enforcement, from *Message Format*:

> "The base sequence number must be preserved for duplicate checking (the broker checks incoming Produce requests for duplicates by verifying that the first and last sequence numbers of the incoming batch match the last from that producer)."

So the rules:

1. **On a fresh producer**, call `InitProducerId` with `transactionalId = null` and get `producerId` and `producerEpoch`.
2. **Per (topic, partition)**, keep a counter `nextSequenceNumber`, starting at 0. A batch's header carries `baseSequence = nextSequenceNumber`; after the batch is built, `nextSequenceNumber += recordCount`.
3. **The broker keeps, per producer and partition, the last `(epoch, firstSequence, lastSequence)` it appended**, and rejects a batch whose sequence is not the next expected one (`OUT_OF_ORDER_SEQUENCE_NUMBER` 45) or which exactly matches the last one (`DUPLICATE_SEQUENCE_NUMBER` 46 — no new append).
4. **The broker retains a bounded window of producer state** — `RecordBatch.NUM_BATCHES_RETAINED_PER_PRODUCER` (5) batches. This is why `max.in.flight.requests.per.connection` must not exceed that when idempotence is on: the Java client throws a `ConfigException` — "To use the idempotent producer, `max.in.flight.requests.per.connection` must be set to at most 5." Beyond the window, a retry could not be recognised.
5. **`producerEpoch` fences a restarted producer.** A new `InitProducerId` for the same `transactionalId` bumps the epoch, so any in-flight batch from the previous instance is rejected with `INVALID_PRODUCER_EPOCH` (47) — the zombie is stopped. "a restarted application causes any in-flight transaction from the previous instance to abort."
6. **`UNKNOWN_PRODUCER_ID` (59) means the broker forgot you** — usually because retention removed the partition's records that carried your producer state: "Once the last records of the producerId are removed, the producer's metadata is removed from the broker, and future appends by the producer will return this exception." Reset the sequence.

**Since Kafka 3.0 the defaults favour idempotence:** `enable.idempotence` defaults to **`true`**, and `acks` defaults to **`all`** (on trunk at least — `ACKS_CONFIG` default is `"all"`). The producer validates the combination: "Note that enabling idempotence requires this config value to be 'all'." and "Must set `retries` to non-zero when using the idempotent producer." If you set `acks=1` or `retries=0` without explicitly asking for idempotence, the client silently **disables** idempotence.

---

### 7.6 Durability, retries, ordering and timeouts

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
- **`acks=0` means there is no response at all.** The producer reports every offset as `-1`, `retries` cannot help ("as the client won't generally know of any failures"), and `delivery.timeout.ms` still applies to the buffered batch.
- **A retry with `acks=all` and `min.insync.replicas` below 2 can produce duplicates** unless idempotence is on — the retry arrives after a leader change and the new leader has no producer state.
- **`NotEnoughReplicasException` vs `NotEnoughReplicasAfterAppendException`** are the two distinct outcomes of the `min.insync.replicas` check (19 and 20). The second means the records *may* be there; with idempotence, the retry is safe.

---

### 7.7 Transactions: the full request sequence

Only the **producer** is transactional in Kafka. "In Kafka, the consumer and producer are separate, and it is only the producer which is transactional. It is however able to make transactional updates to the consumer's position (confusingly called the 'committed offset'), and it is this which gives the overall exactly-once behavior."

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

- **`EndTxn` is asynchronous**: the coordinator answers before every marker is written. That is why `CONCURRENT_TRANSACTIONS` (51) exists, and why KIP-890 Part 2 introduced a server-side retry for `AddPartitionsToTxn` rather than a client one.
- **`committed = true` writes a COMMIT control batch to every partition; `false` writes an ABORT batch.** Both are ordinary record batches with `isControlBatch` set (§6.7).
- **KIP-890 "Transactions Server Side Defense" (Kafka 4.0, `transaction.version=2`)** "bumps the producer epoch on every transaction to ensure every transaction includes the intended messages and duplicates are not written as part of the next transaction", and collapses the client-side add-then-verify round trip into one server-side call. Configured by the `add.partitions.to.txn.retry.backoff.ms` family.
- **`transactionalId` is what makes recovery possible.** On restart the producer calls `InitProducerId` with the same `transactionalId`; the coordinator aborts any still-open transaction of the previous instance. That is why `transactionalId` must be stable per logical producer.
- **A transactional produce must carry `transactionalId` in the request *and* a real `producerId` in the batch**, and its batch attributes bit 4 must be set. A producer that forgets the `transactionalId` field gets `INVALID_TXN_STATE` (48) or an authorisation failure.

---

### 7.8 Isolation levels, and what the consumer is allowed to see

- The **`isolationLevel`** field appears in `Fetch` (v4+) and `ListOffsets` (v2+), `int8`:
  - `0` = `READ_UNCOMMITTED`: "makes all records visible" — including records from transactions that later abort, and records from transactions that have not ended.
  - `1` = `READ_COMMITTED`: "non-transactional and COMMITTED transactional records are visible. To be more concrete, READ_COMMITTED returns all data from offsets smaller than the current LSO (last stable offset), and enables the inclusion of the list of aborted transactions in the result, which allows consumers to discard ABORTED transactional records."
- **A `read_committed` consumer must do the filtering itself.** The broker's contract is: truncate the response at `lastStableOffset`, and give the consumer `aborted_transactions[] = [{producer_id, first_offset}]` so it can drop any batch whose `producerId` matches an aborted entry at or after `first_offset`. Until a subsequent `Fetch` shows the transaction resolved, the consumer must buffer rather than emit.
- **`ListOffsets` takes an isolation level too**, so that "the latest offset" means "the latest *readable* offset" for a `read_committed` consumer. The Java client enforces this: `forConsumer(isolationLevel)` raises the minimum `ListOffsets` version to 2 when the isolation level is `READ_COMMITTED`.
- **`read_committed` and `enable.auto.commit=false` are both required for exactly-once from a client.** The design doc: "The consumer configuration must include `isolation.level=read_committed` and `enable.auto.commit=false`."
- **The consumer does not rewind itself after an abort.** "the application's state and in particular the current position of the consumer must be reset explicitly so that it can reprocess the records processed by the aborted transaction."

---

### 7.9 Compression and batch assembly, as the producer does it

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
- **`batchLength` is derived from `afterLength`**, and `afterLength` starts at `partitionLeaderEpoch`. So `batchLength = length(tail) + 9` (4 for the epoch, 1 for the magic, 4 for the CRC). Check against §11.11: `tail` is 53 bytes, so `batchLength = 62`. ✓

**Where this leaves you.** A record can be appended at a known offset, and a group of appends across partitions can be made atomic. Next: how a consumer reads it back, and how a group of consumers shares the partitions — see §8.
