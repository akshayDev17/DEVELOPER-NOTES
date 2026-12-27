# M6 · What exactly am I writing to — the log the broker enforces

> **Module question:** What exactly is the log the broker enforces: its address, its copies, its epochs, what a reader may see, when a write is safe, and what gets deleted?
> **Domain spine:** `page-views` events (200,000 per second at peak) $\rightarrow$ a partitioned, replicated Kafka topic $\rightarrow$ consumer groups (feed builder, abuse detector, search indexer, log store, and later an ML team).

---

## Table of contents

- [1. The address of a record — topic, partition, offset](#1-the-address-of-a-record--topic-partition-offset)
- [2. Keeping copies identical — leader, followers, ISR, and the fetch that replicates](#2-keeping-copies-identical--leader-followers-isr-and-the-fetch-that-replicates)
- [3. Stopping a stale leader — the leader epoch](#3-stopping-a-stale-leader--the-leader-epoch)
- [4. What may a reader see — three offsets](#4-what-may-a-reader-see--three-offsets)
- [5. When is a write safe — acks, min.insync.replicas, and "committed"](#5-when-is-a-write-safe--acks-mininsyncreplicas-and-committed)
- [6. If reading deletes nothing, what does — retention, compaction, tombstones, DeleteRecords](#6-if-reading-deletes-nothing-what-does--retention-compaction-tombstones-deleterecords)
- [7. The log stores its own bookkeeping — the internal topics](#7-the-log-stores-its-own-bookkeeping--the-internal-topics)
- [8. Who holds which copy — placement](#8-who-holds-which-copy--placement)
- [9. Who decides leaders — KRaft, the metadata log](#9-who-decides-leaders--kraft-the-metadata-log)

---

We know how to reach the right broker: [M5 Conversation and discovery](../m5-conversation/README.md)'s `Metadata` response named, for every partition of `page-views`, a `leaderId`, a `leaderEpoch`, a list of `replicaBrokerIds` and a list of `inSyncReplicaIds`. \
Origins derived each of those things in principle — [an append-only log with offsets](../m1-origins/README.md#conclusion-doubt-2), [partitions because one log is too hot](../m1-origins/README.md#problem-hot-log), [a leader with followers that are just readers of the leader](../m1-origins/README.md#problem-machine-death), "safe once the in-sync followers have it", retention by time instead of deletion on read, a controller that decides leaders. \
But "in principle" is not enough to send a `Produce` or a `Fetch`. Every request in [M8 Producing](../m8-producing/README.md), [M9 Consuming](../m9-consuming/README.md) and [M11 Administration](../m11-administration/README.md) names a partition, and the broker does not merely *carry* these concepts — it *enforces* them, and a client that ignores them gets back specific error codes. \
The first question in turning the principle into fields:

> *"When a producer says 'append this to `page-views`', what exactly is the address of the record it creates — and who chooses each part of that address?"*

## 1. The address of a record — topic, partition, offset
The immediate instinct, carried over from a queue: a record lives "in the topic", and the topic hands it to whoever asks next.

- **why that is not enough here:** Origins split one hot log into [several partitions](../m1-origins/README.md#problem-hot-log), and gave up global order to do it. So "in the topic" is not an address. A record's address has three parts, and each part has exactly one owner:
  - **topic** — a named stream, chosen by whoever created it (`CreateTopics`, [M11 §1 `CreateTopics`, `DeleteTopics`, `CreatePartitions`, `DeleteRecords`](../m11-administration/README.md#1-createtopics-deletetopics-createpartitions-deleterecords))
  - **partition** — one ordered log inside the topic, chosen by the **producer** ([M8 §4 Which partition](../m8-producing/README.md#4-which-partition--the-producer-chooses)) — the broker never hashes a key
  - **offset** — a position inside that partition, chosen by the **leader** at append time — the producer never chooses it
- **the topic:**
  - has a **fixed** number of partitions at creation; `CreatePartitions` can only add more — there is no shrink API
  - can also be addressed by its **`topicId`**, a 16-byte UUID assigned at creation; `Metadata` v10+, `Fetch` v13+, `Produce` v13+ and `DeleteTopics` v6+ can use it, and it survives a rename
- **the partition — the unit of *everything*:** ordering, replication, leader election, retention, cancellation
  - "Ordering of messages is always maintained" **within a partition**; there is no cross-partition order and the protocol gives you no way to ask for one
- **the offset — a position, not an identity:** "the offset for a message never changes. It is the permanent identifier for a position in the log." It is a 64-bit integer, **assigned by the leader at append time**
- **offsets are dense at the head, and may be gapped in the compacted tail:**
  - after compaction ([§6 If reading deletes nothing, what does](#6-if-reading-deletes-nothing-what-does--retention-compaction-tombstones-deleterecords)), "all offsets remain valid positions in the log, even if the message with that offset has been compacted away"
  - so a read at offset 36 may return a batch starting at 38 (the design doc's own example)
  - **consequence for every consumer:** always advance your position to `baseOffset + lastOffsetDelta + 1` of the batch you actually received ([M7 §2 Make the batch the unit](../m7-record-batch/README.md#2-make-the-batch-the-unit--the-record-batch-header-byte-by-byte)), never to `previousOffset + 1`
- **the log is files on disk, and the on-disk bytes are the wire bytes:** "The message log maintained by the broker is itself just a directory of files, each populated by a sequence of message sets that have been written to disk in the same format used by the producer and consumer." — this is Origins' "one stored format" made literal, and it is why [M7 The record batch](../m7-record-batch/README.md) exists as a chapter of its own
- **Example — the full address of one page view:**
  ```
  page-views / partition 3 / offset 1,041,577
  └─topic──┘   └──producer──┘ └──leader of p3──┘
     (created)   (chooses)        (assigns)
  ```
  - contrast with AMQP: a message's "address" there was `exchange + routing key`, and the **broker** decided which queue(s) it ended up in ([AMQP 0-9-1 M6 §4 The Mechanism of Routing](../../../amqp-0-9-1/modules/m6-routing/README.md#4-the-mechanism-of-routing--how-a-message-moves-from-exchange-to-queue)); here the client names the partition and the broker only assigns the position

The address is settled. But Origins put **copies** of every partition on several brokers so that a [machine death](../m1-origins/README.md#problem-machine-death) does not lose it. Three copies of one log are only useful if they are the *same* log.

> *"Partition 3 lives on three brokers. Who is allowed to accept writes for it, and how do the other two end up with exactly the same records at exactly the same offsets?"*

## 2. Keeping copies identical — leader, followers, ISR, and the fetch that replicates
The immediate instinct: let the producer write to all three brokers.

- **why that fails:** three independent appenders assign three independent sequences of offsets; the moment two producers race, the copies disagree on which record is offset 41 — the same split-brain AMQP's Origins found for a queue with two writers (AMQP 0-9-1, Doubt 3: one authoritative master must own the tail)
- **the fix — exactly one writer per partition, and everyone else copies it.** The design doc's model, which the wire reflects exactly:
  - "Under non-failure conditions, each partition in Kafka has a **single leader and zero or more followers**. The total number of replicas including the leader constitute the replication factor. **All writes go to the leader** of the partition, and reads can go to the leader or the followers of the partition."
  - "**Followers consume messages from the leader just as a normal Kafka consumer would** and apply them to their own log."
  - "The logs on the followers are identical to the leader's log — all have the same offsets and messages in the same order (though, of course, at any given time the leader may have a few as-yet-unreplicated messages at the end of its log)."
- **how a follower copies — it does not need a new protocol.** Origins already invented a "read from offset X" request for consumers. A follower *is* a reader:
  - it sends `Fetch` with `replica_id` set to **its own broker id** instead of `-1`
  - everything else — the batching, the offsets, the compressed bytes copied byte-for-byte — is identical to a client fetch ([M9 §10 A follower is a reader too](../m9-consuming/README.md#10-a-follower-is-a-reader-too--the-three-differences) lists the few differences)

So the replication mechanism, as messages:

| Step | What happens | On the wire |
|---|---|---|
| 1 | Follower sends a fetch for the records after its log end | `Fetch` with `replica_state.replica_id = <follower brokerId>`, `fetch_offset = follower end`, `log_start_offset = follower's` (v5+) |
| 2 | Leader reads at that offset and sends batches | `Fetch` response `records` — the same bytes, uncompressed or not, no re-encoding |
| 3 | Follower appends at the *same* offsets | no acknowledgement message; the next fetch's `fetch_offset` **is** the acknowledgement |
| 4 | Leader computes the new high watermark as the minimum log end across the ISR | exposed as `high_watermark` in every `Fetch` response |
| 5 | Leader's `Produce` waits for `acksMode` replicas | `Produce` response, or a timeout |

- **note what does not exist in the replication protocol:** there is no `Ack`, no `AppendEntries`, no `Heartbeat` between leader and follower. A follower's catch-up state is entirely inferred from where it asks to fetch next.
  - (KRaft's controller quorum *does* use Raft with explicit vote/heartbeat messages — that is the `Vote`/`BeginQuorumEpoch` keys, [§9 Who decides leaders](#9-who-decides-leaders--kraft-the-metadata-log), a different protocol layered on the same framing)
- **the doubt this immediately raises:** a follower that has been unplugged for an hour is still "a follower". Should the leader wait for it before calling a write safe? No — so the leader tracks which followers are actually keeping up: the **in-sync replica set (ISR)**.
  - **two conditions make a replica "in sync":** "1. Brokers must maintain an active session with the controller… 2. Brokers acting as followers must replicate the writes from the leader and not fall 'too far' behind." The second is bounded by `replica.lag.time.max.ms`.
  - **if either fails, the controller (or the leader) removes the broker from the ISR:** "Replicas that cannot catch up to the end of the log on the leader within the max time set by this configuration are removed from the ISR."
  - **only ISR members are eligible to be elected leader**, and "A write to a Kafka partition is not considered committed until *all* in-sync replicas have received the write."
- **Example — partition 3 of `page-views`, replicas `[1, 2, 3]`, leader 1:**
  ```
  broker 1 (leader)   log end = 1,041,580
  broker 2 (follower) next Fetch asks fetch_offset = 1,041,580   → caught up, in ISR
  broker 3 (follower) next Fetch asks fetch_offset = 1,039,002   → behind; if it stays behind
                                                                   longer than replica.lag.time.max.ms,
                                                                   it is dropped from the ISR
  ```
  - broker 3's lag is visible to the leader with zero extra messages: it is just the number in broker 3's last `Fetch`

The leader is the single writer. But the leader is a machine, and machines die. When broker 1 dies, the controller picks broker 2 as the new leader of partition 3. Somewhere, a producer (or a half-dead broker 1 that does not yet know it was replaced) still believes broker 1 leads.

> *"Leadership moves. How is a client — or a broker — that still believes in the old leader stopped from reading or writing through it?"*

## 3. Stopping a stale leader — the leader epoch
The immediate instinct: when the leader changes, the new leader just takes over, and everyone refreshes their metadata eventually.

- **why "eventually" is dangerous:** in the window before everyone refreshes, an old leader that has not noticed it was replaced can still serve a `Fetch` (stale data) or accept an append that will later be thrown away
- **the fix — number every leadership.** Each partition has a **`leaderEpoch`**, an integer the controller increments on every leadership change
  - `MetadataResponse` v7+ returns it; a `Metadata` v7+ client should send it as `currentLeaderEpoch` on `Fetch` (v9+) and `ListOffsets` (v4+)
  - its purpose is **fencing**: if a broker thinks it is the leader at epoch 5 and the cluster has moved to epoch 6, a request that says `currentLeaderEpoch = 6` lets that broker answer `FENCED_LEADER_EPOCH` (74) instead of serving stale data
  - <span style="color:red">**Error:** this bullet says a broker at epoch 5 answers `FENCED_LEADER_EPOCH` (74) to a request carrying epoch 6. That is wrong. The request is newer than the broker, so the broker answers `UNKNOWN_LEADER_EPOCH` (75). `FENCED_LEADER_EPOCH` is the answer when the *request* is older than the broker's epoch. The example below and the next bullet already say this correctly.</span>
  - the mirror error is `UNKNOWN_LEADER_EPOCH` (75) — the request's epoch is *newer* than the broker's (the broker has not heard of the change yet)
- **the epoch is also stamped into the data itself:** inside every record batch there is a separate `partitionLeaderEpoch` field, written by the leader when it appends, and **deliberately outside the CRC** ([M7 §7 Catching corruption](../m7-record-batch/README.md#7-catching-corruption--crc-32c-and-why-the-leader-epoch-sits-outside-it)). A follower or consumer can therefore see which epoch wrote each batch
- **the restoration problem the epoch solves** — subtle enough to state precisely:
  - a follower may be acked by a leader, then crash before flushing; on return it may have "lost" records that were acked
  - the design doc: "Our protocol for allowing a replica to rejoin the ISR ensures that before rejoining, it must fully re-sync again even if it lost unflushed data in its crash."
  - the **`OffsetForLeaderEpoch` API (key 23)** is the query that makes this precise: a follower asks "what was the end offset of epoch E?", and truncates its log to that ([§9 Who decides leaders](#9-who-decides-leaders--kraft-the-metadata-log) lists it among the internal APIs; `Fetch` v12+ carries the same answer as `DivergingEpoch`, [M9 §10 A follower is a reader too](../m9-consuming/README.md#10-a-follower-is-a-reader-too--the-three-differences))
- **Example — the fence in action:**
  ```
  t0  controller: partition 3 leader = broker 1, epoch 5
  t1  broker 1 stalls (long GC pause); controller elects broker 2, epoch 6
  t2  consumer refreshes Metadata → leader 2, epoch 6
  t3  consumer's old connection still reaches broker 1:
        Fetch(partition 3, currentLeaderEpoch = 6)
        broker 1 knows only epoch 5 → UNKNOWN_LEADER_EPOCH (75)    ← rejected, no stale read
  t4  broker 1 wakes, learns epoch 6, a request carrying epoch 5 → FENCED_LEADER_EPOCH (74)
  ```

The right broker answers, and only the right one. But "the leader has the record" and "the record is safe" are not the same moment — Origins said a write is only safe once the in-sync followers have it.

> *"The leader's log contains records the followers have not copied yet, and records from transactions that have not finished. Which part of the log is a reader actually allowed to see?"*

## 4. What may a reader see — three offsets
The immediate instinct: a reader sees everything up to the leader's log end.

- **why that fails:** a record at the leader's tail may be on the leader only. If the leader dies before a follower copies it, the new leader never had it — a reader who already saw it has seen something that, as far as the cluster is concerned, never happened
- **the fix — the log carries boundaries, and each boundary is exposed in every `Fetch` response:**

| Name | Field | What it is | Who cares |
|---|---|---|---|
| **Log start offset** | `log_start_offset` | the lowest offset still in the log. Everything below was deleted by time/size retention or `DeleteRecords`. | a consumer that asks for an offset below it gets `OFFSET_OUT_OF_RANGE` (1) and must reset; a follower that lags past it can be forced to truncate |
| **High watermark** | `high_watermark` | `min(logEndOffset over ISR)` — the boundary of what is *committed* and therefore what may be read | **every** consumer: a `read_uncommitted` consumer is handed records only up to here |
| **Last stable offset** | `last_stable_offset` | "the last offset such that the state of all transactional records prior to this offset have been decided (ABORTED or COMMITTED)" | a `read_committed` consumer: it reads only below **this**, and receives the `aborted_transactions` list to filter with |

- **`lastStableOffset` equals `highWatermark` when no transaction is open.** It is `-1` from brokers older than Fetch response v4, so a v4+ client can rely on it.
- **the high watermark is what makes "committed" observable:** "Only committed messages are ever given out to the consumer. This means that the consumer need not worry about potentially seeing a message that could be lost if the leader fails."
- **a consumer's position (`fetchOffset`) is its own**; it is not the same as any of the three, and the broker does not track it unless the consumer commits ([M9 §8 Remembering how far the group got](../m9-consuming/README.md#8-remembering-how-far-the-group-got--offsetcommit-and-offsetfetch)) — Origins' "reader-owned position", unchanged
- **Example — one partition at one moment:**
  ```
  offset:  100 ............ 1,039,002 ......... 1,041,000 ..... 1,041,580
           │                │                   │               │
     logStartOffset    highWatermark        (leader's log end, followers still copying)
                       = min log end over ISR
           └──── readable ──┘└────── not yet visible to anyone ─┘
  ```
  - with an open transaction starting at 1,038,500, `lastStableOffset = 1,038,500`, and a `read_committed` consumer stops there even though the high watermark is further on ([M8 §8 Hiding aborted records from readers](../m8-producing/README.md#8-hiding-aborted-records-from-readers--isolation-levels))

The reader's boundary depends on how far the followers have copied. The *producer* has the mirror question: it wants to be told "your record is safe" — but safe by which measure?

> *"When does the leader answer a `Produce` — after its own append, after the followers copy, or never? And what exactly has been promised when it does?"*

## 5. When is a write safe — acks, min.insync.replicas, and "committed"
The immediate instinct: one setting, "durable on" — the AMQP answer, where survival meant a durable exchange + durable queue + persistent message, and a publisher confirm after the disk write ([AMQP 0-9-1 M6 §5 The Durability Matrix and On-Disk Recovery Sequence](../../../amqp-0-9-1/modules/m6-routing/README.md#5-the-durability-matrix-and-on-disk-recovery-sequence), [AMQP 0-9-1 M9 §1 Publisher confirms](../../../amqp-0-9-1/modules/m9-confirms/README.md#1-publisher-confirms--an-asynchronous-acknowledgement-channel)).

- **why one switch is not enough here:** in Kafka the record is not "on disk or not" — it is on 1, 2 or 3 machines, and the useful promise is about *how many copies* exist when the producer is told. So the producer chooses, per request, how long the leader waits.
- **the fix — `acksMode` in `Produce`**, a **signed 16-bit** field with exactly three meaningful values:

| `acksMode` | Broker behaviour | Failure mode |
|---|---|---|
| `0` | append and answer **nothing**. "the record will be immediately added to the socket buffer and considered sent. No guarantee can be made that the server has received the record." The producer's offset for each record is `-1`. | silent loss |
| `1` | wait for the leader's local append only | loss if the leader dies before replicas copy |
| `-1` (written `all`) | "wait for the full set of in-sync replicas to acknowledge the record" | see below |

- **the doubt: "does `all` mean all three replicas?" — no.** "Note that 'acknowledgement by all replicas' does not guarantee that the full set of assigned replicas have received the message. By default, when acks=all, acknowledgement happens as soon as all the current in-sync replicas have received the message."
  - with replication factor 2 and one replica down, `acks=all` succeeds with only the leader — the documented example
  - the ISR can shrink to one, and then "all of the ISR" is one machine
- **the fix for that — a floor: `min.insync.replicas`**, the durability knob, which only applies to `acks=all`:
  - "This setting only takes effect if the producer uses acks=all and guarantees that the message will be acknowledged by at least this many in-sync replicas."
  - below it, the produce fails with `NOT_ENOUGH_REPLICAS` (19) — or `NOT_ENOUGH_REPLICAS_AFTER_APPEND` (20) if the append happened and then the ISR shrank
- **the visibility rule is not the same as the ack rule.** "Regardless of the `acks` setting, the messages will not be visible to the consumers until all the following conditions are met: 1. The messages are replicated to all the in-sync replicas. 2. The number of the in-sync replicas is no less than the effective minimum in-sync replica count, `min(min.insync.replicas, replica count)`."
  - so `acks=1` makes the *producer* faster, not the *consumer*: the record still becomes readable only at the high watermark
- **the guarantee Kafka actually offers:** "a committed message will not be lost, as long as there is at least one in sync replica alive, at all times." And: "Kafka will remain available in the presence of node failures after a short fail-over period, but may not remain available in the presence of network partitions."
- **`unclean.leader.election.enable`** trades that guarantee for availability — it lets an out-of-sync replica become leader. "By default from version 0.11.0.0, Kafka chooses the first strategy [wait for an in-sync replica] and favor waiting for a consistent replica."
- **a wrong `acksMode` is `INVALID_REQUIRED_ACKS` (21).** Anything other than 0, 1, -1 is rejected. Note *how* the value is written: `-1` on the wire, `all` only in configuration files.
- **Example — replication factor 3, `min.insync.replicas = 2`, `acks = -1`:**

  | ISR | Produce outcome | Why |
  |---|---|---|
  | `[1, 2, 3]` | success after brokers 1, 2, 3 have it | all of the ISR |
  | `[1, 2]` | success after brokers 1, 2 have it | ISR size 2 ≥ 2 |
  | `[1]` | `NOT_ENOUGH_REPLICAS` (19) | ISR size 1 < 2 — refused *before* append |
  | `[1, 2]` → shrinks to `[1]` mid-request | `NOT_ENOUGH_REPLICAS_AFTER_APPEND` (20) | appended, but promise not met; retry is safe only with idempotence ([M8 §5 A retry that must not duplicate](../m8-producing/README.md#5-a-retry-that-must-not-duplicate--idempotence)) |

  - this table is Kafka's answer to AMQP's durability matrix ([AMQP 0-9-1 M6 §5 The Durability Matrix and On-Disk Recovery Sequence](../../../amqp-0-9-1/modules/m6-routing/README.md#5-the-durability-matrix-and-on-disk-recovery-sequence)): AMQP asks "did it reach disk on one broker?"; Kafka asks "how many in-sync machines hold it?"

Writes are safe and readers see only committed records. In a queue, that would also be where records start to disappear — a consumer acks, the broker deletes. Origins removed exactly that: reading deletes nothing.

> *"If reading never deletes a record, what does — and what does deletion look like to a reader who was still behind?"*

## 6. If reading deletes nothing, what does — retention, compaction, tombstones, DeleteRecords
The immediate instinct from AMQP: delete each record when the last reader is done with it.

- **why that cannot work:** the broker does not know who the readers are or where they are — positions are reader-owned ([§4 What may a reader see](#4-what-may-a-reader-see--three-offsets)), and a reader that does not exist yet (Origins' "new team next month") may want the record later
- **the fix — deletion is a property of the log, never of a read.** Three mechanisms, each visible on the wire in a different way:
- **1. Delete-based retention (time or size):**
  - removes whole log segments once the segment's largest timestamp is older than the retention time, or the partition exceeds the size bound
  - "A segment will be deleted whenever *either* of these criteria are met. Deletion always happens from the end of the log." (sample broker config)
  - the effect visible on the wire is that **`logStartOffset` moves forward** — a reader behind it gets `OFFSET_OUT_OF_RANGE` ([M9 §11 Falling behind](../m9-consuming/README.md#11-falling-behind--lag-retention-and-out-of-range-offsets))
- **2. Compaction (`cleanup.policy=compact`) — keep the latest per key:**
  - "Log compaction ensures that Kafka will always retain at least the last known value for each message key within the log of data for a single topic partition."
  - it removes records, never reorders them, and never changes any offset — which is why offsets can be gapped ([§1 The address of a record](#1-the-address-of-a-record--topic-partition-offset))
  - **how do you delete a key on a log that only keeps "the latest value"? — write a tombstone.** A tombstone is a record with a key and a null value: "A message with a key and a null payload will be treated as a delete from the log."
  - the tombstone itself is retained for a while so that consumers that lag see the deletion; the window is `delete.retention.ms`, default 24 hours, after which "it is possible for a consumer to miss delete markers if it lags by more than `delete.retention.ms`."
  - **a compacted topic can contain empty batches:** "it is possible to have empty batches in the log when all the records in the batch are cleaned but batch is still retained in order to preserve a producer's last sequence number." Your decoder must handle a batch with `recordCount = 0` without allocating or dividing by it ([M7 §2 Make the batch the unit](../m7-record-batch/README.md#2-make-the-batch-the-unit--the-record-batch-header-byte-by-byte))
  - **`baseTimestamp` is not preserved by compaction** and can be rewritten to a delete-horizon timestamp, in which case attribute **bit 6 (`hasDeleteHorizonMs`)** is set ([M7 §4 The attributes bit field, all sixteen bits](../m7-record-batch/README.md#4-the-attributes-bit-field-all-sixteen-bits)). "Compaction may also modify the baseTimestamp if the record batch contains records with a null payload or aborted transaction markers."
- **3. `DeleteRecords` (key 21) — delete on demand:**
  - moves `logStartOffset` forward on demand: it asks the leader to delete all records before a given offset
  - it is how "mark everything consumed as deleted" is expressed in the protocol, and it is what `log_start_offset` changes for
- **and to find out where the log now starts — or any other position — a reader asks `ListOffsets`**, which can be asked for any of six positions: latest (-1), earliest (-2), the max-timestamp offset (-3, KIP-734), the earliest *local* offset (-4, KIP-405 tiered storage), the latest tiered offset (-5, KIP-1005) and the earliest pending upload offset (-6, KIP-1023). [M9 §4 Where to start](../m9-consuming/README.md#4-where-to-start--listoffsets) has the table.
- **Example — `page-views` (delete) vs `user-profiles` (compact):**
  ```
  page-views, retention.ms = 7 days:
    segment 0 [0 … 999,999]    max ts = 8 days ago   → deleted whole; logStartOffset 0 → 1,000,000
    segment 1 [1,000,000 … ]   max ts = 6 days ago   → kept
  user-profiles, cleanup.policy = compact:
    off 10  key=u42 value={city:Pune}
    off 11  key=u7  value={city:Oslo}
    off 12  key=u42 value={city:Delhi}     → after compaction: off 10 removed, 11 and 12 kept,
    off 13  key=u7  value=null (tombstone)                      offsets 11, 12, 13 unchanged;
                                                                13 removed after delete.retention.ms
  ```
  - contrast with AMQP: a poison message there had a home — the dead-letter exchange ([AMQP 0-9-1 M6 §7 The Default Exchange and the Dead Letter Lifecycle](../../../amqp-0-9-1/modules/m6-routing/README.md#7-the-default-exchange-and-the-dead-letter-lifecycle)). Kafka has no per-record failure path at all, because no record is ever "settled"; retry and dead-letter topics are application patterns ([M16 §10 Retry and dead-letter handling](../m16-patterns/README.md#10-retry-and-dead-letter-handling-kafka-has-no-built-in-dlq))

Records, deletions and positions all live in partition logs. But the cluster also has state of its own: how far every consumer group has committed, which transactions are open. That state needs durability, replication and leader failover too.

> *"Where do committed consumer positions and transaction state live — does the broker need a second storage engine for its own bookkeeping?"*

## 7. The log stores its own bookkeeping — the internal topics
The immediate instinct: give the broker a small database for groups and transactions.

- **why that is a step backwards:** that database would need its own replication, its own failover, its own leader election — everything [§2 Keeping copies identical](#2-keeping-copies-identical--leader-followers-isr-and-the-fetch-that-replicates)–[§5 When is a write safe](#5-when-is-a-write-safe--acks-mininsyncreplicas-and-committed) just built for partitions
- **the fix — store bookkeeping in ordinary partitions.** The broker reuses its own log:

| Topic | Created by | Purpose | Visible how |
|---|---|---|---|
| `__consumer_offsets` | the first group offset commit, or `offsets.topic.replication.factor` config | one compacted log holding every group's committed offsets | `Metadata` shows it with `IsInternal = true` |
| `__transaction_state` | the first transactional producer, or `transaction.state.log.replication.factor` | the transaction coordinator's log: transaction state, partition list, timer | `IsInternal = true` |
| `__cluster_metadata` | KRaft formatting (`kafka-storage.sh format`) | the Raft log of all cluster metadata | **not a normal topic**; it lives in `metadata.log.dir` and is read with `kafka-metadata-shell.sh` |
| `__share_group_state` | first share group use (Kafka 4.0+) | the share-group coordinator's state | `IsInternal = true` |
| `__remote_log_metadata` | tiered storage | the upload state of tiered segments | internal |

- **`__consumer_offsets` is a compacted *Kafka topic*, which is the elegant part:** "When the group coordinator receives an OffsetCommitRequest, it appends the request to a special compacted Kafka topic named `__consumer_offsets`. The broker sends a successful offset commit response to the consumer only after all the replicas of the offsets topic receive the offsets."
  - the offsets are then replicated, compacted and leader-elected by the *same* machinery as user data — compaction ([§6 If reading deletes nothing, what does](#6-if-reading-deletes-nothing-what-does--retention-compaction-tombstones-deleterecords)) is exactly "keep the latest committed offset per (group, topic, partition) key"
  - its partition count is fixed at creation and cannot be changed — which is why a cluster with too few offset-topic partitions hits a group-coordination ceiling
- **which broker answers for a group? — the leader of that group's partition of the offsets topic:**
  - a group's coordinator is "the leader of [its] partition of the offsets topic", and "Consumer groups are assigned to coordinators based on their group names"
  - that is what `FindCoordinator` computes ([M9 §5 Sharing partitions in a group](../m9-consuming/README.md#5-sharing-partitions-in-a-group--the-classic-group-protocol)), and why `COORDINATOR_LOAD_IN_PROGRESS` (14) exists: a coordinator that has just become leader of an offsets partition must replay it into an in-memory cache before it can answer
- **the transaction coordinator** is the same idea for `__transaction_state`; `FindCoordinator` with `coordinatorKeyType = 1` finds it ([M8 §7 All or nothing across partitions](../m8-producing/README.md#7-all-or-nothing-across-partitions--transactions))
- **Example — where `page-views-indexer`'s committed offsets live:**
  ```
  hash("page-views-indexer") mod 50 partitions of __consumer_offsets = 17
  leader of __consumer_offsets/17 = broker 2      → broker 2 is this group's coordinator
  ```
  - (illustrative arithmetic; the default offsets-topic partition count and the exact hash are broker configuration and implementation detail)

Partitions — user and internal — are spread across brokers, each with a leader and followers.

> *"Who decided that broker 1 holds replicas of partition 3, and how are partitions spread so one broker is not the leader of everything?"*

## 8. Who holds which copy — placement
- **a partition has a replica set** — `replicaBrokerIds` in `Metadata` — fixed at topic creation or by `CreateTopics`' `manualReplicaAssignments`
  - the leader is one of them; `leaderEpoch` changes; the set does not (until `AlterPartitionReassignments`)
- **broker-side balancing is round-robin by design:** "We attempt to balance partitions within a cluster in a round-robin fashion to avoid clustering all partitions for high-volume topics on a small number of nodes. Likewise we try to balance leadership so that each node is the leader for a proportional share of its partitions." A client does not do this and should not try.
- **rack awareness** is a client- and broker-side optimisation, not a protocol rule:
  - on the broker: replica assignment can be rack-aware, so a leader's followers are spread across racks
  - on the client: `Fetch` carries a `rack_id` (v11+, `consumerRackId`) so the broker can prefer a replica in the consumer's rack, and the response can name a `preferred_read_replica` (a field in older Fetch responses)
  - a **consumer fetching from a follower** is legal for `read_uncommitted` and bounded by the high watermark; the broker advertises which replica it would prefer
- **offline replicas** are exposed as `offlineReplicaIds` (Metadata v5+); they are not in the ISR
- **`AlterPartitionReassignments` (45)** and `ListPartitionReassignments` (46) move replicas between brokers; while one is in flight, a produce may fail with `REASSIGNMENT_IN_PROGRESS` (60)
- **Example — `page-views`, 3 partitions, replication factor 3, brokers 1–3:**
  ```
  partition 0: replicas [1, 2, 3]  leader 1
  partition 1: replicas [2, 3, 1]  leader 2     ← leadership rotated so each broker leads one
  partition 2: replicas [3, 1, 2]  leader 3
  ```

Placement says *where* copies live; the ISR says which are caught up; the epoch says which leadership is current. Every one of those facts changes at runtime, and every broker must agree on them.

> *"Who decides which replica becomes leader and who is in the ISR — and where does that decision live so that every broker agrees on it, even after the decider itself dies?"*

## 9. Who decides leaders — KRaft, the metadata log
This is context for the API key table ([M4 §1 The vocabulary is finite](../m4-api-keys/README.md#1-the-vocabulary-is-finite--discovering-the-api-set)), not a client-protocol chapter — a client never talks to a controller.

- **the immediate instinct:** one special broker decides. **Why that fails:** it is a single point of failure for every decision in the cluster
- **the fix — Origins' answer applied to itself: make the decisions a replicated log.**
  - **controllers** are Kafka servers with the `controller` role in `process.roles`, configured with `controller.quorum.bootstrap.servers` (dynamic quorum, KIP-853) or `controller.quorum.voters` (static quorum)
  - "A majority of the controllers must be alive in order to maintain availability. With 3 controllers, the cluster can tolerate 1 controller failure; with 5 controllers, the cluster can tolerate 2 controller failures."
  - **the metadata is a log**, `__cluster_metadata`, replicated among the voters by Kafka's own Raft implementation, plus periodic snapshots. You can read it directly: `kafka-dump-log.sh --cluster-metadata-decoder`, or interactively with `kafka-metadata-shell.sh`
- **brokers register with the controller and heartbeat it:** `BrokerRegistration` (62), `BrokerHeartbeat` (63), `UnregisterBroker` (64) and `ControllerRegistration` (70). A broker that misses `broker.session.timeout.ms` of heartbeats is considered offline — which is the "active session" condition in [§2 Keeping copies identical](#2-keeping-copies-identical--leader-followers-isr-and-the-fetch-that-replicates)
- **leadership and ISR changes** flow through `AlterPartition` (56, from the broker to the controller) — in 3.x this was the `LeaderAndIsr` (4) / `UpdateMetadata` (6) / `StopReplica` (5) trio; 4.0 keeps `AlterPartition` as the internal API
- **the Raft messages themselves** are `Vote` (52), `BeginQuorumEpoch` (53), `EndQuorumEpoch` (54), `FetchSnapshot` (59), `DescribeQuorum` (55, readable), `AddRaftVoter` (80) and `RemoveRaftVoter` (81)
- **`Envelope` (58)** is how a broker forwards a controller-bound admin request to the controller — it wraps a serialized request. It exists because a client cannot (and must not) connect to the controller listener
- **metadata versioning** rides on `ApiVersions`: the `SupportedFeatures` / `FinalizedFeatures` tagged fields in `ApiVersionsResponse` ([M4 §3 Agreeing on versions before anything else](../m4-api-keys/README.md#3-agreeing-on-versions-before-anything-else--apiversions)) expose the `metadata.version` feature level, which is how a client learns which features the cluster has finalized (KIP-584)
- **controller and broker share one wire protocol but different listeners:** "the inter-broker listener is used exclusively for requests between brokers. Controllers, on the other hand, must use a separate listener which is defined by the `controller.listener.names` configuration. This cannot be set to the same value as the inter-broker listener." A client that gets `LISTENER_NOT_FOUND` (72) has sent a request on a listener that cannot serve it
- **Example — broker 1 dies:**
  ```
  broker 1 misses BrokerHeartbeat for broker.session.timeout.ms
    → active controller appends to __cluster_metadata:
         partition page-views/0: leader 1 → 2, leaderEpoch 5 → 6, ISR [1,2,3] → [2,3]
    → majority of controllers acknowledge (Raft)
    → brokers 2 and 3 apply the record; broker 2 starts accepting Produce for p0
    → a client still sending to broker 1 gets a socket error or NOT_LEADER_OR_FOLLOWER,
      refreshes Metadata (M5 §5), and sees leader 2, epoch 6
  ```

The log model is now precise: a record's address is (topic, partition, offset); one leader per partition writes and followers copy by fetching; the epoch fences stale leaders; three offsets bound every read; `acks` and `min.insync.replicas` define "safe"; retention, compaction and `DeleteRecords` define deletion; and the cluster's own decisions live in logs too. \
But every one of those rules talks about "records" and "batches" as if their bytes were already known. A producer cannot send an append until it can build one.

> *"What bytes does a producer actually put into an append — what, byte for byte, is 'a record'?"*

---

## Sources
- [Apache Kafka, "Protocol" guide](https://kafka.apache.org/protocol.html) — owns the wire protocol: framing, headers, types and versioning.
- [Kafka message schemas (`clients/src/main/resources/common/message`)](https://github.com/apache/kafka/tree/trunk/clients/src/main/resources/common/message) — owns the per-API request and response layouts.
- [Apache Kafka, "Design"](https://raw.githubusercontent.com/apache/kafka/trunk/docs/design/design.md) — owns replication, the ISR and retention.
- [Apache Kafka, "KRaft"](https://raw.githubusercontent.com/apache/kafka/trunk/docs/operations/kraft.md) — owns the controller quorum.

**Verification note:** Split from `system-design/deep-applications/archive/kafka.md`. Claims are sourced inline and in [M18 §2 References](../m18-appendix/README.md#2-references); the limits of certainty are in [M18 §3 Notes on certainty](../m18-appendix/README.md#3-notes-on-certainty). Errors already found in this module are marked in red where they occur.
