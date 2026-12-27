# M9 · How does a consumer read the log back — and how do many readers share it?

> **Module question:** How does a consumer read the log back, and how do many readers share it?
> **Domain spine:** `page-views` events (200,000 per second at peak) $\rightarrow$ a partitioned, replicated Kafka topic $\rightarrow$ consumer groups (feed builder, abuse detector, search indexer, log store, and later an ML team).

---

## Table of contents

- [1. Asking for records without spinning — the `Fetch` request](#1-asking-for-records-without-spinning--the-fetch-request)
- [2. What comes back — the `Fetch` response](#2-what-comes-back--the-fetch-response)
- [3. Not repeating yourself — fetch sessions (KIP-227)](#3-not-repeating-yourself--fetch-sessions-kip-227)
- [4. Where to start — `ListOffsets`](#4-where-to-start--listoffsets)
- [5. Sharing partitions in a group — the classic group protocol](#5-sharing-partitions-in-a-group--the-classic-group-protocol)
- [6. What the coordinator does between requests — the classic group state machine](#6-what-the-coordinator-does-between-requests--the-classic-group-state-machine)
- [7. Inside the opaque blobs — the assignment bytes](#7-inside-the-opaque-blobs--the-assignment-bytes)
- [8. Remembering how far the group got — `OffsetCommit` and `OffsetFetch`](#8-remembering-how-far-the-group-got--offsetcommit-and-offsetfetch)
- [9. Rebalances without stopping the world — static membership, cooperative assignment, KIP-848](#9-rebalances-without-stopping-the-world--static-membership-cooperative-assignment-kip-848)
- [10. A follower is a reader too — the three differences](#10-a-follower-is-a-reader-too--the-three-differences)
- [11. Falling behind — lag, retention and out-of-range offsets](#11-falling-behind--lag-retention-and-out-of-range-offsets)

---

We know where every record lives ([M6 The log model](../m6-log-model/README.md)): a partition leader, at a permanent offset, committed below the high watermark, decided below the last stable offset. \
We know what the producer wrote ([M7 The record batch](../m7-record-batch/README.md), [M8 Producing](../m8-producing/README.md)): whole record batches, possibly compressed, possibly transactional. \
Origins chose how reading works in principle: [the reader **pulls**, with a long poll instead of a spin](../m1-origins/README.md#problem-pull-spin); the reader's progress is **one offset per partition**, not a per-message ack (contrast [AMQP 0-9-1 M8 §2 Settling the delivery](../../../amqp-0-9-1/modules/m8-consuming/README.md#2-settling-the-delivery--basicack-basicnack-basicreject)'s delivery tags); [readers of one application **share by owning whole partitions**](../m1-origins/README.md#problem-sharing-reads); and their offsets are kept by the broker, in a log. \
The first question in actually reading:

> *"A reader wants `page-views` partition 3 from offset 1043 onwards. Most of the time there is nothing new yet. How does it ask — without hammering the leader in a tight loop?"*

## 1. Asking for records without spinning — the `Fetch` request
**The immediate instinct:** ask the leader "anything after 1043?" — and when the answer is "no", ask again.

- **why that fails — the polling dilemma, again:** it is exactly AMQP 0-9-1 Origins' Doubt 2 — poll fast and you burn the leader's CPU on empty answers all night; poll slowly and every record waits up to one interval. The design doc names it: "The deficiency of a naive pull-based system is that if the broker has no data the consumer may end up polling in a tight loop…"
- **the fix is to let the broker hold the question open:** "To avoid this we have parameters in our pull request that allow the consumer request to block in a 'long poll' waiting until data arrives (and optionally waiting until a given number of bytes is available to ensure large transfer sizes)."
- So: block up to `maxWaitMs`, returning early as soon as `minBytesToWaitFor` bytes are available.

**`FetchRequest` (key 1)** — `validVersions: "4-19"` on 4.x/trunk; **`flexibleVersions: "12+"`** (Fetch went flexible late, at v12); header v1 for 0–11, v2 for 12+.

| Field | Type | Versions | Plain name | Meaning |
|---|---|---|---|---|
| `ClusterId` | `NULLABLE_STRING`, **tag 0** | 12+ | `clusterId` | "used to validate metadata fetches prior to broker registration" |
| `ReplicaId` | `INT32` | **0–14** | `replicaBrokerId` | "The broker ID of the follower, **or -1 if this request is from a consumer**" |
| `ReplicaState` **tag 1** | `{ReplicaId, ReplicaEpoch}` | **15+** | `replicaBrokerId`, `replicaEpoch` | KIP-903: replaces the plain `ReplicaId` with a tagged struct |
| `MaxWaitMs` | `INT32` | 0+ | `maxWaitMilliseconds` | how long the broker may block waiting for `minBytes` |
| `MinBytes` | `INT32` | 0+ | `minBytesToWaitFor` | "The minimum bytes to accumulate in the response" |
| `MaxBytes` | `INT32` | 3+, default `0x7fffffff` | `maxResponseBytes` | "See KIP-74 for cases where this limit may not be honored" |
| `IsolationLevel` | `INT8` | 4+, default 0 | `isolationLevel` | 0 uncommitted, 1 committed |
| `SessionId` | `INT32` | 7+, default 0 | `fetchSessionId` | 0 = not part of a session |
| `SessionEpoch` | `INT32` | 7+, default `-1` | `fetchSessionEpoch` | orders requests within a session |
| `Topics` | `[]FetchTopic` | 0+ | `topicsToFetch` | |
| → `Topic` | `STRING` | **0–12** | `topicName` | |
| → `TopicId` | `UUID` | **13+** | `topicId` | |
| → `Partitions` | `[]FetchPartition` | 0+ | `partitionsToFetch` | **order is significant from v3** |
| →→ `Partition` | `INT32` | 0+ | `partitionIndex` | |
| →→ `CurrentLeaderEpoch` | `INT32` | 9+, default `-1` | `currentLeaderEpoch` | echo the epoch from `Metadata` |
| →→ `FetchOffset` | `INT64` | 0+ | `fetchOffset` | "The message offset" — where to start |
| →→ `LastFetchedEpoch` | `INT32` | 12+, default `-1` | `lastFetchedEpoch` | "The epoch of the last fetched record or -1 if there is none" |
| →→ `LogStartOffset` | `INT64` | 5+, default `-1` | `logStartOffset` | "only used when the request is sent by the follower" |
| →→ `PartitionMaxBytes` | `INT32` | 0+ | `partitionMaxBytes` | per-partition cap |
| →→ `ReplicaDirectoryId` **tag 0** | `UUID` | 17+ | `replicaDirectoryId` | KIP-853 |
| →→ `HighWatermark` **tag 1** | `INT64` | 18+ | `replicaHighWatermark` | KIP-1166 |
| `ForgottenTopicsData` | `[]ForgottenTopic` | 7+ | `forgottenTopicPartitions` | incremental fetch: partitions to drop |
| → `Topic` (0–12) / `TopicId` (13+) | | 7+ | | |
| → `Partitions` | `[]INT32` | 7+ | `forgottenPartitionIndexes` | |
| `RackId` | `STRING` | 11+, default `""` | `consumerRackId` | "Rack ID of the consumer making this request" |

- **`MaxWaitMs` + `MinBytes` is the long poll.** `MinBytes = 1` means "answer as soon as anything exists"; a batch-oriented reader sets it larger to get fewer, bigger responses.
- **`ReplicaId = -1` means "I am a consumer"**, and that single value is the entire consumer/follower distinction. Any other value means "I am broker N, this is replication" ([M6 §2 Keeping copies identical](../m6-log-model/README.md#2-keeping-copies-identical--leader-followers-isr-and-the-fetch-that-replicates), [§10 A follower is a reader too](#10-a-follower-is-a-reader-too--the-three-differences)).
- **`ReplicaId` changed shape at v15 and that is a real hazard for a v14 client** — a client that sends `ReplicaId` at v15 is sending a *tagged struct*, not an `int32`, and the field is not in the mandatory schema any more.
- **`Fetch` is a *pull* with a per-partition cap and a global cap.** `maxResponseBytes` caps the whole response; `partitionMaxBytes` caps one partition; the answer may exceed either by up to one batch ([M7 §9 Where batches sit in a Produce and a Fetch](../m7-record-batch/README.md#9-where-batches-sit-in-a-produce-and-a-fetch--and-how-a-reader-walks-them)).
- **Partition order is a priority list from v3**: "Starting in version 3, the partition ordering in the request is now relevant. Partitions will be processed in the order they appear in the request."
- **`CurrentLeaderEpoch` is the fence from [M6 §3 Stopping a stale leader](../m6-log-model/README.md#3-stopping-a-stale-leader--the-leader-epoch)** — a stale leader answers `FENCED_LEADER_EPOCH` instead of serving.
- **From v12 the response can tell you about a leadership change**, through the tagged `DivergingEpoch`/`CurrentLeader` fields, so a consumer can re-route without a `Metadata` round trip.
- **no ack is anywhere in this request** — the next `Fetch`'s `fetchOffset` *is* the reader's progress, exactly as a follower's next fetch is its acknowledgement ([M6 §2 Keeping copies identical](../m6-log-model/README.md#2-keeping-copies-identical--leader-followers-isr-and-the-fetch-that-replicates))

**Example — a feed-builder instance reading two partitions:**
- `Fetch(replicaId=-1, maxWait=500, minBytes=1, isolation=1, topics=[page-views: [(3, epoch 12, offset 1043, max 1 MiB), (7, epoch 9, offset 880, max 1 MiB)]])`
- nothing new on either → the leader holds the request; 120 ms later a producer appends to partition 7 → the leader answers immediately with partition 7's new batch and an empty partition 3

The request is held, and eventually answered. The answer has to carry more than records — the reader also needs to know where the readable boundary is, and whether anything under it was deleted or aborted.

> *"What exactly comes back for each partition — and which fields must a reader actually look at?"*

## 2. What comes back — the `Fetch` response
**`FetchResponse` (key 1)** — `validVersions: "4-19"`, `flexibleVersions: "12+"`, header v0 for 0–11, v1 for 12+.

| Field | Type | Versions | Plain name | Meaning |
|---|---|---|---|---|
| `ThrottleTimeMs` | `INT32` | **1+** | `throttleTimeMilliseconds` | |
| `ErrorCode` | `INT16` | **7+** | `requestErrorCode` | a **top-level** error (session problems land here) |
| `SessionId` | `INT32` | 7+, default 0 | `fetchSessionId` | "the fetch session ID, or 0 if this is not part of a fetch session" |
| `Responses` | `[]FetchableTopicResponse` | 0+ | `topicResponses` | |
| → `Topic` / `TopicId` | `STRING` (0–12) / `UUID` (13+) | | | |
| → `Partitions` | `[]PartitionData` | 0+ | `partitionResponses` | |
| →→ `PartitionIndex` | `INT32` | 0+ | `partitionIndex` | |
| →→ `ErrorCode` | `INT16` | 0+ | `errorCode` | per-partition error |
| →→ `HighWatermark` | `INT64` | 0+ | `highWatermark` | committed boundary |
| →→ `LastStableOffset` | `INT64` | **4+**, default `-1` | `lastStableOffset` | the `read_committed` boundary |
| →→ `LogStartOffset` | `INT64` | **5+**, default `-1` | `logStartOffset` | detect a retention sweep |
| →→ `DivergingEpoch` (**tag 0**) | `{Epoch, EndOffset}` | 12+ | `divergingEpoch`, `divergingEndOffset` | leader tells the follower where its log diverges |
| →→ `CurrentLeader` (**tag 1**) | `{LeaderId, LeaderEpoch}` | 12+ | `currentLeaderBrokerId`, `currentLeaderEpoch` | re-route hint |
| →→ `SnapshotId` (**tag 2**) | `{EndOffset, Epoch}` | 12+ | `snapshotEndOffset`, `snapshotEpoch` | for `FetchSnapshot` when below `logStartOffset` |
| →→ `AbortedTransactions` | `[]AbortedTransaction`, **nullable** | 4+ | `abortedTransactionList` | |
| →→→ `ProducerId` | `INT64` | 4+ | `producerId` | |
| →→→ `FirstOffset` | `INT64` | 4+ | `abortedTransactionFirstOffset` | |
| →→ `PreferredReadReplica` | `INT32` | **11+**, default `-1` | `preferredReadReplicaBrokerId` | "for the consumer to use on its next fetch request" |
| →→ `Records` | `RECORDS` (nullable) | 0+ | `recordBatchBytes` | whole batches, or null |
| `NodeEndpoints` (**tag 0**) | `[]NodeEndpoint` | **16+** | `nodeEndpointList` | "Endpoints for all current-leaders enumerated in PartitionData, with errors `NOT_LEADER_OR_FOLLOWER` & `FENCED_LEADER_EPOCH`" |

- **The four fields a consumer must actually read** are `errorCode`, `highWatermark`, `lastStableOffset` and `records`. Everything else is optimisation or diagnostics.
- **`records` is walked batch by batch** ([M7 §9 Where batches sit in a Produce and a Fetch](../m7-record-batch/README.md#9-where-batches-sit-in-a-produce-and-a-fetch--and-how-a-reader-walks-them)), and the reader's next `fetchOffset` is `baseOffset + lastOffsetDelta + 1` of the last batch it received — never "previous + 1", because compaction leaves gaps ([M6 §1 The address of a record](../m6-log-model/README.md#1-the-address-of-a-record--topic-partition-offset)).
- **`abortedTransactions` is nullable.** "How to tell no aborted transactions" (null / length -1) differs from "the empty list", and a broker that sends the wrong one makes a `read_committed` consumer buffer forever. Null means "the list is not being maintained for this partition"; an empty list means "maintained, and there are none". ([M8 §8 Hiding aborted records from readers](../m8-producing/README.md#8-hiding-aborted-records-from-readers--isolation-levels) is how the list is used.)
- **`preferredReadReplica` at `-1` means "read from the leader"**. A consumer that wants follower fetching sets its own `client.rack` — it does not do so unilaterally; the broker proposes ([M6 §8 Who holds which copy](../m6-log-model/README.md#8-who-holds-which-copy--placement)).
- **`records = null` for a partition means "nothing new"**, not an error.
- **`ErrorCode` at the top level is a session-level error.** If it is `FETCH_SESSION_ID_NOT_FOUND` (70) or `INVALID_FETCH_SESSION_EPOCH` (71), the consumer drops its session and starts a full fetch ([§3 Not repeating yourself](#3-not-repeating-yourself--fetch-sessions-kip-227)).

The response is self-contained. But look at the request again: a consumer that owns 500 partitions repeats all 500 `(topic, partition, epoch, offset, maxBytes)` entries in every single `Fetch`, even when 490 of them returned nothing last time.

> *"The leader already saw the full partition list on the previous request. Must the reader really resend all of it every time?"*

## 3. Not repeating yourself — fetch sessions (KIP-227)
**The problem.** A consumer fetching 500 partitions sends all 500 on every request — 500 × ~30 bytes of partition metadata per round trip, plus a `Fetch` per leader. The broker already knows what the consumer is fetching from the previous request.

**The immediate instinct:** let the broker remember the list, and send only changes. **The doubt:** how does the broker know which request a "change" is relative to — what if one is lost or reordered? So the remembered state needs an **id** and an **epoch** that advances by exactly one per request.

**The solution.** A server-side **fetch session** keyed by `sessionId`, with an epoch:

```
First request   : sessionId = 0,  sessionEpoch = 0      (sessionEpoch 0 means "create")
                     topics     = everything you want to fetch
Full request    : sessionId = N,  sessionEpoch = -1     (INVALID_SESSION_EPOCH_FALLBACK: replace the whole set)
Incremental     : sessionId = N,  sessionEpoch = previousEpoch + 1
                     topics     = only partitions whose fetch state CHANGED
                     forgottenTopicsData = partitions to drop from the session
```

The rules, from the schema and the Kafka client behaviour:

- **`sessionId = 0` and `sessionEpoch = 0` opens a session.** The broker allocates an id and returns it as `sessionId` in the response.
- **`sessionEpoch = -1` (the default) means "ignore the epoch"**: the broker treats the request as a full fetch and replaces the session's state, then answers with `sessionEpoch = 0`. Older clients send `sessionEpoch = -1` always and effectively never use sessions.
- **An incremental request must carry `sessionEpoch = previous + 1`.** A request whose epoch is not the next one is rejected with `INVALID_FETCH_SESSION_EPOCH` (71).
- **An unknown id is `FETCH_SESSION_ID_NOT_FOUND` (70).** Both 70 and 71 are **retriable** and the recovery is the same: drop the session, send a full fetch with `sessionId = 0`.
- **Only what changed is sent.** Even the *same* partition must be re-sent if its `fetchOffset` moved — which it does on every successful fetch — so the traffic saving is on the partitions that returned nothing.
- **The broker caches one entry per partition in the session**, and a session has a size limit (as of Kafka's defaults, a client's session state; exceeding it makes the broker return the whole thing and evict). A client that fetches a very large number of partitions must handle the broker refusing to add more, by falling back to full fetches.
- **A session belongs to a connection.** Reconnect, and it is gone.

For a minimal implementation, **skip fetch sessions entirely**: send `sessionId = 0`, `sessionEpoch = -1` and the full partition list on every `Fetch`. Everything else is unchanged, and you lose only metadata overhead.

Every `Fetch` so far has assumed the reader already *had* an offset — 1043, 880. A brand-new reader has none.

> *"A new reader joins with no history. Where does it start — the oldest record still kept, the next one to be written, or 'everything since 9 a.m.'?"*

## 4. Where to start — `ListOffsets`
**The immediate instinct:** start at offset 0.

- **why that fails:** retention moves the log start forward ([M6 §6 If reading deletes nothing, what does](../m6-log-model/README.md#6-if-reading-deletes-nothing-what-does--retention-compaction-tombstones-deleterecords)) — offset 0 is long gone on a week-old `page-views`, and a fetch below `logStartOffset` is `OFFSET_OUT_OF_RANGE` ([§11 Falling behind](#11-falling-behind--lag-retention-and-out-of-range-offsets))
- and "now" is not a number the reader can guess either — the log end moves with every append
- **so the reader asks the leader to translate a position-in-time into an offset.**

**`ListOffsetsRequest` (key 2)** — `validVersions: "1-12"`; `flexibleVersions: "6+"`; header v1 for 0–5, v2 for 6+.

| Field | Type | Versions | Plain name | Meaning |
|---|---|---|---|---|
| `ReplicaId` | `INT32` | 0+ | `replicaBrokerId` | "the broker ID of the requester, or -1 if this request is being made by a normal consumer" |
| `IsolationLevel` | `INT8` | 2+ | `isolationLevel` | affects what "latest" means |
| `Topics` | `[]ListOffsetsTopic` | 0+ | `topicsToQuery` | |
| → `Name` | `STRING` | 0+ | `topicName` | |
| → `Partitions` | `[]ListOffsetsPartition` | 0+ | `partitionsToQuery` | |
| →→ `PartitionIndex` | `INT32` | 0+ | `partitionIndex` | |
| →→ `CurrentLeaderEpoch` | `INT32` | 4+, default `-1` | `currentLeaderEpoch` | fencing |
| →→ `Timestamp` | `INT64` | 0+ | `targetTimestamp` | the magic value below |
| `TimeoutMs` | `INT32` | 10+ | `remoteStorageTimeoutMilliseconds` | only for tiered storage |

**The `targetTimestamp` magic values** (from `ListOffsetsRequest.java`):

| Value | Constant | Ask for |
|---|---|---|
| `-1` | `LATEST_TIMESTAMP` | the offset of the next record to be written (the log end, or the LSO under `read_committed`) |
| `-2` | `EARLIEST_TIMESTAMP` | the `logStartOffset` — the oldest offset still in the log |
| `-3` | `MAX_TIMESTAMP` | "the offset of the record with the largest timestamp" (KIP-734, v7+) |
| `-4` | `EARLIEST_LOCAL_TIMESTAMP` | "the earliest message stored in the local log which is also called the local-log-start-offset" (KIP-405, v8+) |
| `-5` | `LATEST_TIERED_TIMESTAMP` | the last offset moved to tiered storage (KIP-1005, v9+) |
| `-6` | `EARLIEST_PENDING_UPLOAD_TIMESTAMP` | the earliest offset not yet uploaded to tiered storage (KIP-1023, v11+) |
| anything ≥ 0 | — | the earliest offset whose record timestamp is ≥ the value |

**`ListOffsetsResponse`**: `ThrottleTimeMs` (2+), `Topics[Name, Partitions[PartitionIndex, ErrorCode, Timestamp, Offset, LeaderEpoch(4+)]]`. Version 1 "removes the offsets array in favor of returning a single offset" and adds the timestamp of the record found; v4 adds the `leaderEpoch` for fencing.

- **`ListOffsets` goes to the partition leader**, like `Fetch` and `Produce`, and carries `currentLeaderEpoch` for the same reason.
- **The response `Offset` is `-1` when nothing matched** — and the `ErrorCode` is the diagnosis: `OFFSET_OUT_OF_RANGE` (1), `OFFSET_NOT_AVAILABLE` (78, while the leader's high watermark catches up after an election), `UNKNOWN_TIMESTAMP` inside the Java API.
- **`ListOffsets` with `replicaBrokerId = -1` and `isolationLevel = 1` is what "latest readable offset" means for a `read_committed` consumer.** The Java client will not send a v1 request for a `READ_COMMITTED` consumer: "if isolationLevel == READ_COMMITTED then minVersion = 2".
- **To start a group consumer from the beginning**, the sequence is `ListOffsets(-2)` for each assigned partition, then `Fetch` from those offsets. To start from now, `ListOffsets(-1)`.

**Example — a new ML job wants "the last 7 days of `page-views`" to train on:** `ListOffsets(timestamp = now − 7 days)` on each partition → the earliest offset per partition whose timestamp is ≥ that moment → `Fetch` from each. Exactly the replay Origins promised, and impossible in a queue where consumed messages are gone. The same job can then switch to a live `Fetch` from the log end for real-time scoring: it is one reader that does both, from one stored copy.

One reader can now find a starting point and read any partition at its own pace. But `feed-builder` is not one reader — it is ten instances behind a deploy, and `page-views` has twelve partitions.

> *"Ten instances of `feed-builder` — who reads which partition, who decides, and what happens when one dies or an eleventh starts?"*

## 5. Sharing partitions in a group — the classic group protocol
**The immediate instinct:** do what AMQP does — every instance reads from every partition and claims records one at a time (competing consumers, [AMQP 0-9-1 M8 §5 Sharing one queue across a worker pool](../../../amqp-0-9-1/modules/m8-consuming/README.md#5-sharing-one-queue-across-a-worker-pool)).

- **why that fails here:** a per-record claim is per-record broker state — the exact bookkeeping Origins removed to get a log in the first place; and two instances interleaving one partition would destroy its order
- **the fix Origins already chose:** [a partition is owned by exactly one member of the group at a time](../m1-origins/README.md#problem-sharing-reads) — progress stays one offset per partition, and order within a partition is preserved
- **the doubt that follows:** ownership has to be *decided* and *changed* — when instance 4 crashes, its partitions must move; when instance 11 starts, some must move to it. Someone must know who is alive, and everyone must agree on one assignment at a time.
- **so a group needs a coordinator** — a broker that tracks membership, detects death by missing heartbeats, and runs an agreement round (a **rebalance**) whenever membership changes. Six APIs, one per membership event. The **group coordinator** is a broker, discovered by `FindCoordinator`.

**Step 1 — find the coordinator.** A group's coordinator is the leader of the group's partition of `__consumer_offsets` ([M6 §7 The log stores its own bookkeeping](../m6-log-model/README.md#7-the-log-stores-its-own-bookkeeping--the-internal-topics)), so it is not something `Metadata` tells you ([M5 §6 What the map does not show](../m5-conversation/README.md#6-what-the-map-does-not-show)).

**`FindCoordinatorRequest` (key 10)** — `validVersions: "0-7"`, `flexibleVersions: "3+"`, header v1 for 0–2, v2 for 3+.

| Field | Type | Versions | Plain name | Meaning |
|---|---|---|---|---|
| `Key` | `STRING` | **0–3** | `coordinatorKey` | one key |
| `KeyType` | `INT8` | 1+, default 0 | `coordinatorKeyType` | `0` group, `1` transaction, `2` share group |
| `CoordinatorKeys` | `[]STRING` | 4+ | `coordinatorKeys` | KIP-699 batching: several keys in one request |

**`FindCoordinatorResponse`**: `ThrottleTimeMs` (1+), then at **v0–3** `ErrorCode`, `ErrorMessage`, `NodeId`, `Host`, `Port`, and at **v4+** a `Coordinators[]` array of `{Key, NodeId, Host, Port, ErrorCode, ErrorMessage}`.

- **`coordinatorKeyType` is essential.** `0` finds a group coordinator, `1` a transaction coordinator ([M8 §7 All or nothing across partitions](../m8-producing/README.md#7-all-or-nothing-across-partitions--transactions)). Sending `1` for a group is a classic bug: you will find a broker that answers but is not the group's coordinator, and get `NOT_COORDINATOR` (16).
- **Any broker can answer `FindCoordinator`**, even one that is not the coordinator. "A consumer can look up its coordinator by issuing a FindCoordinatorRequest to any Kafka broker."

**Step 2 — join.** Every member announces itself and what it can do; the coordinator waits for everyone, then picks one member to compute the assignment.

**`JoinGroupRequest` (key 11)** — `validVersions: "0-9"`, `flexibleVersions: "6+"`, header v1 for 0–5, v2 for 6+.

| Field | Type | Versions | Plain name | Meaning |
|---|---|---|---|---|
| `GroupId` | `STRING` | 0+ | `consumerGroupId` | |
| `SessionTimeoutMs` | `INT32` | 0+ | `sessionTimeoutMilliseconds` | "the coordinator considers the consumer dead if it receives no heartbeat after this timeout" |
| `RebalanceTimeoutMs` | `INT32` | 1+, default `-1` | `rebalanceTimeoutMilliseconds` | "the maximum time in milliseconds that the coordinator will wait for each member to rejoin" |
| `MemberId` | `STRING` | 0+ | `memberId` | empty on the first join |
| `GroupInstanceId` | `NULLABLE_STRING` | 5+ | `groupInstanceId` | static membership: a stable per-process identity |
| `ProtocolType` | `STRING` | 0+ | `groupProtocolType` | `"consumer"` for consumers |
| `Protocols` | `[]JoinGroupRequestProtocol` | 0+ | `protocolCandidates` | |
| → `Name` | `STRING` | 0+ | `assignorName` | e.g. `"cooperative-sticky"`, `"range"`, `"roundrobin"` |
| → `Metadata` | `BYTES` | 0+ | `subscriptionMetadataBytes` | **opaque to the broker**; a serialized `ConsumerProtocolSubscription` |
| `Reason` | `NULLABLE_STRING` | 8+ | `rejoinReason` | KIP-800, for logs |

**`JoinGroupResponse`**: `ThrottleTimeMs` (2+), `ErrorCode`, `GenerationId`, `ProtocolType` (7+), `ProtocolName`, `Leader`, `SkipAssignment` (9+), `MemberId`, `Members[MemberId, GroupInstanceId(5+), Metadata]`.

- **The two-round join.** "Starting from version 4, the client needs to issue a second request to join group with assigned id." A member that arrives with `memberId = ""` and a join version ≥ 4 is answered with `MEMBER_ID_REQUIRED` (79) and a suggested id in `MemberId`; it must rejoin with that id. Version 3 and below assign the id in one round.
- **The broker does not assign partitions.** It picks a protocol, picks a **leader** that is one of the members, and returns the **full member list with everyone's metadata to that leader only** (`Members` is non-empty only in the leader's response). "In the classic protocol assignment is done client side."
  - *why client-side:* the assignment strategy (range, round-robin, sticky, a Streams-specific one) is application policy; keeping it in the client means the broker never has to understand it — the same "dumb broker, smart client" split as the partitioner ([M8 §4 Which partition](../m8-producing/README.md#4-which-partition--the-producer-chooses))
- **`Metadata` is opaque bytes to the broker.** So the broker cannot validate it, and an assignor with custom metadata cannot interoperate with the new protocol — [§9 Rebalances without stopping the world](#9-rebalances-without-stopping-the-world--static-membership-cooperative-assignment-kip-848).
- **`ProtocolName` in the response is the assignor the coordinator chose** — the first candidate that every member supports.
- **`Leader` is a `memberId`**, not a broker id. The leader runs the assignor locally and then sends `SyncGroup` with everyone's assignments.
- **`GenerationId`** is the counter for this round; every later request quotes it, and a stale one is rejected.

**Step 3 — sync.** The leader hands its result to the coordinator, which fans it out.

**`SyncGroupRequest` (key 14)** — `validVersions: "0-5"`, `flexibleVersions: "4+"`.

| Field | Type | Versions | Plain name | Meaning |
|---|---|---|---|---|
| `GroupId` | `STRING` | 0+ | `consumerGroupId` | |
| `GenerationId` | `INT32` | 0+ | `generationId` | from the `JoinGroup` response |
| `MemberId` | `STRING` | 0+ | `memberId` | |
| `GroupInstanceId` | `NULLABLE_STRING` | 3+ | `groupInstanceId` | |
| `ProtocolType` | `NULLABLE_STRING` | 5+ | `groupProtocolType` | KIP-559: coordinator checks consistency |
| `ProtocolName` | `NULLABLE_STRING` | 5+ | `chosenProtocolName` | KIP-559 |
| `Assignments` | `[]SyncGroupRequestAssignment` | 0+ | `assignmentList` | **sent only by the leader**; empty for followers |
| → `MemberId` | `STRING` | 0+ | `targetMemberId` | |
| → `Assignment` | `BYTES` | 0+ | `assignmentBytes` | opaque to the broker |

**`SyncGroupResponse`**: `ThrottleTimeMs` (1+), `ErrorCode`, `ProtocolType`/`ProtocolName` (5+), `Assignment`.

- **Followers send an empty `Assignments` array and block** until the leader's `SyncGroup` arrives; the coordinator then fans the leader's per-member bytes out to each member. This is the barrier that ends a rebalance.
- **`ILLEGAL_GENERATION` (22)** means the member's `generationId` is stale; it must rejoin. **`REBALANCE_IN_PROGRESS` (27)** means a rebalance started while the member was syncing.
- **`Assignment` is opaque to the broker**, exactly like `Metadata`. The client that receives it deserializes its own assignor's format.

**Step 4 — stay alive.** The coordinator needs a way to notice a dead member, and a member needs a way to learn that a new rebalance has begun.

**`HeartbeatRequest` (key 12)** — `validVersions: "0-4"`, `flexibleVersions: "4+"`. Fields: `GroupId`, `GenerationId`, `MemberId`, `GroupInstanceId` (3+). **Response:** `ThrottleTimeMs`, `ErrorCode`.

- **The heartbeat is the liveness signal, not the liveness check.** "the coordinator considers the consumer dead if it receives no heartbeat after this timeout" — `sessionTimeoutMilliseconds`, chosen by the *client* in `JoinGroup` and validated against `group.min.session.timeout.ms`/`group.max.session.timeout.ms` (out of range is `INVALID_SESSION_TIMEOUT`, 26).
- **The heartbeat carries the generation.** `ILLEGAL_GENERATION` (22) or `REBALANCE_IN_PROGRESS` (27) in a heartbeat response is the signal that the member must rejoin, and it is the *only* way it learns that a rebalance has begun — the broker never pushes ([M2 §3 Matching answers to questions](../m2-framing/README.md#3-matching-answers-to-questions--the-correlation-id-and-the-client-id)).
- **A member that stops heartbeating is removed** after the session timeout, which triggers a rebalance.
- contrast AMQP 0-9-1 Origins' consumer-lifecycle problem: there the broker could stop pushing instantly on `basic.cancel`; here the reader pulls, so "stop giving me work" is simply "stop fetching" — what needs signalling is *membership*, so partitions can move

**Step 5 — leave cleanly.**

**`LeaveGroupRequest` (key 13)** — `validVersions: "0-5"`, `flexibleVersions: "4+"`.

| Field | Type | Versions | Plain name |
|---|---|---|---|
| `GroupId` | `STRING` | 0+ | `consumerGroupId` |
| `MemberId` | `STRING` | **0–2** | `memberId` |
| `Members` | `[]MemberIdentity` | **3+** | `leavingMembers` |
| → `MemberId` | `STRING` | 3+ | `leavingMemberId` |
| → `GroupInstanceId` | `NULLABLE_STRING` | 3+ | `leavingGroupInstanceId` |
| → `Reason` | `NULLABLE_STRING` | 5+ | `leaveReason` |

**Response:** `ThrottleTimeMs`, `ErrorCode`, `Members[MemberId, GroupInstanceId, ErrorCode]` (v3+).

- **Version 3 changed from "one member" to "a list"**, so that an admin can evict a static member. A client that wants to leave cleanly sends its own id.
- **Not sending `LeaveGroup` costs a session timeout of delay**; the group cannot rebalance until the dead member's session expires. That is why every client sends it on shutdown.
- **`UNKNOWN_MEMBER_ID` (25)** is a benign answer to a leave: you were already evicted.

<details>
<summary>Trace: `feed-builder` goes from 2 instances to 3</summary>

- **Stable, generation 7:** instance A owns `page-views` 0–5, instance B owns 6–11; both heartbeat every few seconds
- **C starts:** `FindCoordinator("feed-builder")` → broker 3; `JoinGroup(memberId="")` → `MEMBER_ID_REQUIRED` (79) with id `C-…`; `JoinGroup(memberId="C-…")` — the coordinator **parks** it and moves the group to `PreparingRebalance`
- **A's and B's next heartbeats** get `REBALANCE_IN_PROGRESS` (27) → both send `JoinGroup` again
- **all three joined:** the coordinator answers all three `JoinGroup`s with `generationId = 8`; A is chosen leader, and only A's response lists all three members' subscription bytes
- **A runs the assignor** locally → {A: 0–3, B: 4–7, C: 8–11} → `SyncGroup` with three assignments; B and C send `SyncGroup` with an empty list and block
- **the coordinator** returns each member's bytes → group `Stable` at generation 8; each instance fetches its committed offsets ([§8 Remembering how far the group got](#8-remembering-how-far-the-group-got--offsetcommit-and-offsetfetch)) and starts `Fetch`ing

</details>

The six requests make sense one at a time. But between them the coordinator is *holding* requests, *rejecting* others, and *changing state* — and an implementer of either side needs the exact rules.

> *"What state is the group in at each moment, and what must the coordinator answer to each request in that state?"*

## 6. What the coordinator does between requests — the classic group state machine
From `ClassicGroupState.java`, verbatim in its state names and transitions. Every state's `action` block is the broker's contract for that state, and it is the best short specification of the classic protocol that exists.

| State | Brokers must… | Transitions to |
|---|---|---|
| **`Empty`** | "respond normally to join group from new members; respond to sync/heartbeat/leave/offset commit with `UNKNOWN_MEMBER_ID`; allow offset fetch requests" | `PreparingRebalance` on a join; `Dead` when its offsets expire |
| **`PreparingRebalance`** | "respond to heartbeats with `REBALANCE_IN_PROGRESS`; respond to sync group with `REBALANCE_IN_PROGRESS`; remove member on leave group request; **park join group requests from new or existing members until all expected members have joined**; allow offset commits from previous generation; allow offset fetch requests" | `CompletingRebalance` when the rebalance timeout expires or all members have joined; `Empty` when all have left |
| **`CompletingRebalance`** | "respond to heartbeats with `REBALANCE_IN_PROGRESS`; **respond to offset commits with `REBALANCE_IN_PROGRESS`**; **park sync group requests from followers until transition to `Stable`**; allow offset fetch requests" | `Stable` when the leader's `SyncGroup` arrives; back to `PreparingRebalance` on a join/leave/failure |
| **`Stable`** | "respond to member heartbeats normally; respond to sync group from any member with current assignment; respond to join group from followers with matching metadata with current group metadata; allow offset commits from member of current generation; allow offset fetch requests" | `PreparingRebalance` on a member failure, a leave, a leader rejoin, or a follower with new metadata |
| **`Dead`** | "respond to join/sync/heartbeat/leave/offset commit with `UNKNOWN_MEMBER_ID`; allow offset fetch requests" | (final; metadata about to be removed) |

Valid-previous-state sets, which are how a coordinator rejects an illegal transition:

```
Empty              ← PreparingRebalance
PreparingRebalance ← Stable, CompletingRebalance, Empty
CompletingRebalance← PreparingRebalance
Stable             ← CompletingRebalance
Dead               ← Stable, PreparingRebalance, CompletingRebalance, Empty, Dead
```

Two consequences worth designing for:

- **A rebalance is a global barrier.** During `PreparingRebalance` every heartbeat gets `REBALANCE_IN_PROGRESS`, and no member can commit offsets. This is exactly the cost KIP-848 removes ([§9 Rebalances without stopping the world](#9-rebalances-without-stopping-the-world--static-membership-cooperative-assignment-kip-848)).
- **A member that a rebalance has parked** is holding a `JoinGroup` request the coordinator has not answered. The coordinator answers it when the rebalance timeout expires, or when the last expected member joins — which is why `rebalanceTimeoutMilliseconds` must exceed any plausible consumer processing time.

The coordinator's behaviour is now exact. What travels through it, though, is two blobs it never opens — the subscription in `JoinGroup` and the assignment in `SyncGroup`. Two clients from different vendors in the same group must still agree on their contents.

> *"What is inside the opaque `Metadata` and `Assignment` bytes — and why can't the broker look?"*

## 7. Inside the opaque blobs — the assignment bytes
The broker sees only opaque blobs. The **client** defines their contents. The Java consumer's `ConsumerProtocol` format, which you must match to interoperate:

```
Subscription (the JoinGroup Metadata bytes):
  version            : INT16           (0)
  topics             : [STRING]        subscribed topic names
  userData           : NULLABLE_BYTES
  ownedPartitions    : [TopicPartition]        (from version 1, cooperative assignors)
  generationId       : INT32                   (from version 2)
  rackId             : NULLABLE_STRING         (from version 3)

Assignment (the SyncGroup Assignment bytes):
  version            : INT16           (0)
  assignedPartitions : [Topic(STRING), PartitionIndexes([INT32])]
  userData           : NULLABLE_BYTES
```

- Both are `BYTES` fields from the broker's point of view: "The protocol metadata" / "The member assignment". The broker stores them, hands them to the leader (subscriptions) and fans them out (assignments), and never looks inside.
- **This is why a broker cannot re-assign partitions for a classic group.** It does not know which topics a member asked for.
- **`userData` is the assignor's private scratch space** — the sticky assignor puts its previous assignment there.
- the encodings inside are the ordinary non-compact types of [M3 Encoding](../m3-encoding/README.md) — a blob is just a nested message the broker doesn't parse

Every member now knows which partitions it owns. The next thing a member does with a partition is decide where to start reading it — and for a partition that *moved*, the answer must be "exactly where the previous owner stopped".

> *"Instance A crashes after processing `page-views/3` up to offset 1042. Instance C now owns partition 3. Where does it resume — and who remembered 1042?"*

## 8. Remembering how far the group got — `OffsetCommit` and `OffsetFetch`
**The immediate instinct:** each instance remembers its own offsets, in memory or on its own disk.

- **why that fails:** the position must outlive the *owner* — A is dead, and C is a different process on a different machine
- **the second instinct:** an external database keyed by (group, topic, partition)
  - it works, but it is a second system with its own availability; and ([M8 §7 All or nothing across partitions](../m8-producing/README.md#7-all-or-nothing-across-partitions--transactions)) a transaction could not atomically include it
- **the fix Origins pointed at:** the coordinator stores the group's positions — and it stores them the way Kafka stores everything durable: **as records in a log**, `__consumer_offsets` ([M6 §7 The log stores its own bookkeeping](../m6-log-model/README.md#7-the-log-stores-its-own-bookkeeping--the-internal-topics)). "When the group coordinator receives an OffsetCommitRequest, it appends the request to a special compacted Kafka topic named `__consumer_offsets`." Compaction keeps only the latest position per (group, topic, partition) key.

**`OffsetCommitRequest` (key 8)** — `validVersions: "2-10"`; `flexibleVersions: "8+"`; header v1 for 0–7, v2 for 8+.

| Field | Type | Versions | Plain name | Meaning |
|---|---|---|---|---|
| `GroupId` | `STRING` | 0+ | `consumerGroupId` | |
| `GenerationIdOrMemberEpoch` | `INT32` | 1+, default `-1` | `generationId` | "the generation of the group **if using the classic group protocol** or the member epoch if using the consumer protocol" |
| `MemberId` | `STRING` | 1+ | `memberId` | |
| `GroupInstanceId` | `NULLABLE_STRING` | 7+ | `groupInstanceId` | |
| `RetentionTimeMs` | `INT64` | **2–4 only** | `offsetRetentionMilliseconds` | removed in v5: "which is now controlled only by a broker configuration" |
| `Topics` | `[]OffsetCommitRequestTopic` | 0+ | `topicsToCommit` | |
| → `Name` (0–9) / `TopicId` (10+) | | | | |
| → `Partitions` | `[]OffsetCommitRequestPartition` | 0+ | `partitionsToCommit` | |
| →→ `PartitionIndex` | `INT32` | 0+ | `partitionIndex` | |
| →→ `CommittedOffset` | `INT64` | 0+ | `committedOffset` | the offset of the **next record to read** |
| →→ `CommittedLeaderEpoch` | `INT32` | 6+, default `-1` | `committedLeaderEpoch` | fencing |
| →→ `CommittedMetadata` | `NULLABLE_STRING` | 0+ | `committedMetadataBytes` | "any associated metadata the client wants to keep" |

**`OffsetCommitResponse`**: `ThrottleTimeMs` (3+), `Topics[Name/TopicId, Partitions[PartitionIndex, ErrorCode]]`.

- **`CommittedOffset` is the next offset to consume, not the last consumed.** Committing `1` after reading offset `0` means "I am done with 0". In the example, A commits `1043`, not `1042`.
- **The generation/member is validated.** `ILLEGAL_GENERATION` (22) for a classic group, `UNKNOWN_MEMBER_ID` (25) for an unknown member, `FENCED_MEMBER_EPOCH` (110) and `STALE_MEMBER_EPOCH` (113) for the new protocol, `REBALANCE_IN_PROGRESS` (27) while a rebalance is on. A commit from a zombie member must be rejected or the group's position goes backwards.
  - *the zombie, concretely:* A was only paused (a long GC), not dead; partition 3 moved to C, which committed 1100; A wakes and commits 1043 — without the generation check, the group would reread 1043–1099
- **`CommittedMetadata` is a free-form string per partition.** It is what makes "commit the offsets *and* my dead-letter pointer" possible in one atomic commit (see [M16 §10 Retry and dead-letter handling](../m16-patterns/README.md#10-retry-and-dead-letter-handling-kafka-has-no-built-in-dlq) for the retry/DLQ pattern built on it).
- **durability:** "The broker sends a successful offset commit response to the consumer only after all the replicas of the offsets topic receive the offsets." — a commit is as safe as any other committed record ([M6 §5 When is a write safe](../m6-log-model/README.md#5-when-is-a-write-safe--acks-mininsyncreplicas-and-committed))
- **when to commit is the delivery guarantee:** commit *after* processing → at-least-once (a crash between processing and commit replays); commit *before* → at-most-once; commit *inside* the producer's transaction (`TxnOffsetCommit`, [M8 §7 All or nothing across partitions](../m8-producing/README.md#7-all-or-nothing-across-partitions--transactions)) → exactly-once within Kafka. This is the Kafka form of [AMQP 0-9-1 M9 §3 Delivery guarantees](../../../amqp-0-9-1/modules/m9-confirms/README.md#3-delivery-guarantees--what-the-protocol-gives-you-and-what-you-still-owe)'s table — with the "ack" being a single offset per partition, not a delivery tag per message.

The new owner reads the position back:

**`OffsetFetchRequest` (key 9)** — `validVersions: "1-10"`; `flexibleVersions: "6+"`; header v1 for 0–5, v2 for 6+.

| Field | Type | Versions | Plain name | Meaning |
|---|---|---|---|---|
| `GroupId` | `STRING` | **0–7** | `consumerGroupId` | |
| `Topics` | `[]OffsetFetchRequestTopic`, **nullable 2–7** | 0–7 | `topicsToFetch` | null = all topics with committed offsets |
| → `Name`, `PartitionIndexes` | | 0–7 | | |
| `Groups` | `[]OffsetFetchRequestGroup` | **8+** | `groupsToFetch` | KIP-709: several groups in one request |
| → `GroupId`, `MemberId` (9+), `MemberEpoch` (9+), `Topics` (nullable, 8+) | | | | |
| `RequireStable` | `BOOLEAN` | **7+** | `requireStableOffsetsFlag` | "whether broker should hold on returning unstable offsets but set a retriable error code for the partitions" |

**`OffsetFetchResponse`**: `ThrottleTimeMs` (3+), then at **v0–7** `Topics[Name, Partitions[PartitionIndex, CommittedOffset, CommittedLeaderEpoch(5+), Metadata, ErrorCode]]` plus a top-level `ErrorCode` (2–7); at **v8+** a `Groups[]` array of `{GroupId, Topics[…], ErrorCode}`.

- **Version 7's `RequireStable` is the pending-transaction barrier**: a committed offset that is part of an ongoing transaction is *unstable*; with the flag set, the broker answers `UNSTABLE_OFFSET_COMMIT` (88) rather than a value that might still be rolled back.
- **`GROUP_ID_NOT_FOUND` (69) at v9+** — an `OffsetFetch` for a group that never existed is an error in the new protocol, not an empty answer.
- **The coordinator may not have loaded its shard yet.** `COORDINATOR_LOAD_IN_PROGRESS` (14) is the retriable answer: "the offset fetch will fail with a CoordinatorLoadInProgressException and the consumer may retry the OffsetFetchRequest after backing off."
- **Offset fetch is not offset commit's mirror in version support**: `OffsetFetch` went flexible at v6 while `OffsetCommit` went flexible at v8. A client that picks one version for both will be wrong for one of them.
- **no committed offset** (a brand-new group) → the client falls back to `ListOffsets` ([§4 Where to start](#4-where-to-start--listoffsets)) per its reset policy (earliest or latest)

**Example — C takes over partition 3:** `OffsetFetch("feed-builder", page-views:[3])` → `committedOffset = 1043` → `Fetch(page-views/3, offset 1043)`. Anything A processed after its last commit and before it died is read again — at-least-once.

Groups now share partitions and survive the death of any member. But look at what the state machine does on *every* membership change: [§6 What the coordinator does between requests](#6-what-the-coordinator-does-between-requests--the-classic-group-state-machine)'s `PreparingRebalance` stops every member's heartbeats and commits, and an eager assignor makes every member drop every partition. A rolling deploy of ten instances is ten membership changes.

> *"Every deploy restarts each instance once — and every restart stops the whole group. How can membership change without stopping the world?"*

## 9. Rebalances without stopping the world — static membership, cooperative assignment, KIP-848
Three fixes, each removing one cause.

**Cause 1 — a restart looks like a death plus a birth. Fix: static membership (KIP-345, v5+ of `JoinGroup`).** A consumer sets `group.instance.id`; the coordinator keys the member's identity on that id rather than on an ephemeral `memberId`. "Group membership remains unchanged based on those ids, thus no rebalance will be triggered" across a restart. Two errors police it: `FENCED_INSTANCE_ID` (82) — "another consumer with the same `group.instance.id` has registered with a different `member.id`" — and `UNRELEASED_INSTANCE_ID` (111), meaning the id is still held by a member that must leave first. The gain is that a rolling restart of a Streams app does not rebalance the world.

**Cause 2 — every member drops everything during a rebalance. Fix: cooperative sticky assignment (KIP-429).** This is *entirely client-side* in the classic protocol: the assignor is chosen by `protocolCandidates` in `JoinGroup`, and the broker only checks that every member offers the same protocol. The difference is in what the member does with its assignment: instead of revoking everything and taking a new set (eager), it *keeps* what it still owns and revokes only the partitions that moved, then rejoins a second time to pick up the new ones. The `ownedPartitions` field in the subscription metadata (v1+) is how a member reports what it holds ([§7 Inside the opaque blobs](#7-inside-the-opaque-blobs--the-assignment-bytes)). The broker changes nothing; the assignment bytes change.

**Cause 3 — the protocol itself is a global barrier. Fix: the new consumer group protocol (KIP-848) — `ConsumerGroupHeartbeat` (68) and `ConsumerGroupDescribe` (69).** Generally available since **Kafka 4.0**, off by default in the client (`group.protocol=consumer`).

What changed, on the wire:

| | Classic (11/14/12/13) | KIP-848 (68) |
|---|---|---|
| membership | `JoinGroup` → `SyncGroup` barrier, `Heartbeat` to stay alive | **one** long-lived `ConsumerGroupHeartbeat` that carries state both ways |
| who assigns | a member (the leader), client-side, opaque bytes | **the server**, from `group.consumer.assignors` (`uniform`, `range`, or a custom server-side class) |
| membership identity | coordinator-assigned `memberId` | **client-generated** `memberId` ("The member id generated by the consumer. The member id must be kept during the entire lifetime of the consumer process") |
| the counter | `generationId`, incremented per rebalance | `memberEpoch`: `0` = join, `-1` = leave, `-2` = static rejoin; incremented per state change |
| scope | a global rebalance of the whole group | incremental: only moved partitions are revoked and assigned |
| timeouts | client chooses; sent in `JoinGroup` | **server** chooses: `group.consumer.heartbeat.interval.ms`, `group.consumer.session.timeout.ms` |
| protocol metadata | opaque `ConsumerProtocolSubscription` | structured fields on the request: `SubscribedTopicNames`, `SubscribedTopicRegex`, `TopicPartitions` (owned), `RackId`, `ServerAssignor` |

- **The client sends its own assignment state and gets the delta back.** "null if it didn't change since the last heartbeat" is the schema's wording for `InstanceId`, `RackId`, `RebalanceTimeoutMs`, `SubscribedTopicNames`, `ServerAssignor` and `TopicPartitions` — a delta protocol, not a barrier.
- **The member id is a UUID the consumer generates**, and Kafka's own docs recommend a specific format: "Use a base64-encoded UUID … Encode the UUID using URL-safe base64 … Omit hyphens". It is a recommendation, not a requirement: "the protocol does not reject member IDs that deviate from this format."
- **why the server can assign now:** the subscription is structured fields instead of opaque bytes ([§7 Inside the opaque blobs](#7-inside-the-opaque-blobs--the-assignment-bytes)), so the coordinator finally knows what each member asked for
- **Migration is designed and documented.** Offline: "Consumer groups are automatically converted from `Classic` to `Consumer` and vice versa when they are empty." Online: "When the first consumer using the new Consumer rebalance protocol joins the group, the group is converted from `Classic` to `Consumer` … **This is only possible when the classic group uses an assignor that does not embed custom metadata.**" That is the sentence to remember: custom `userData` blocks a live upgrade.
- **The evolution timeline is published**: 3.7 early access, 4.0 GA, 5.0 default, 6.0 classic removed from the client (KIP-1274). A broker you build should implement `ConsumerGroupHeartbeat` before it considers classic "done".
- **The classic APIs are still how every one of the errors in this chapter is produced**, and are still the default in clients as of Kafka 4.x. Implement classic first.

Groups are solved. One kind of reader has been in the background the whole time without a group, an offset commit, or an isolation level: the follower replicating a partition ([M6 §2 Keeping copies identical](../m6-log-model/README.md#2-keeping-copies-identical--leader-followers-isr-and-the-fetch-that-replicates)), which reads with the same `Fetch`.

> *"If a follower is just a reader, what exactly is different about its `Fetch` — and why can't a `read_committed` consumer simply be a follower?"*

## 10. A follower is a reader too — the three differences
| Difference | Consumer fetch | Follower fetch |
|---|---|---|
| identity | `replicaBrokerId = -1` (v14 and below) or `ReplicaState.replicaId = -1` (v15+) | `replicaBrokerId = <this broker's id>` |
| start point | the consumer's own `fetchOffset` | its log end offset |
| `LogStartOffset` | `-1` (ignored) | its own `logStartOffset`, "only used when the request is sent by the follower" |
| low watermark | `highWatermark` bounds the read | the follower reads past the high watermark to the leader's log end, because replicating **is** the act of advancing the high watermark |
| `isolationLevel` | may be 1 | always 0 — replication copies committed *and* uncommitted records |
| `clusterId` (tag 0, v12+) | sent when known | mandatory in spirit: "used to validate metadata fetches prior to broker registration" |

- the three that matter most: **who is asking** (`replicaId`), **how far it may read** (past the high watermark), and **what it may skip** (nothing — isolation 0)
- **A follower must copy the aborted transaction's records too**, which is why a `read_committed` consumer cannot simply be a follower fetch: the filtering is the *consumer's* job ([M8 §8 Hiding aborted records from readers](../m8-producing/README.md#8-hiding-aborted-records-from-readers--isolation-levels)).
- **The leader's answer carries `DivergingEpoch` (tag 0, v12+)** when the follower's `lastFetchedEpoch`/`fetchOffset` disagree with the leader's log: "the largest epoch and its end offset such that subsequent records are known to diverge". That is how a follower knows to truncate ([M6 §3 Stopping a stale leader](../m6-log-model/README.md#3-stopping-a-stale-leader--the-leader-epoch)).
- **`FetchResponse` v10 tells the follower the coordinator can send zstd.** A broker acting as a follower must not send zstd to an older leader.

Every reader — consumer or follower — now reads correctly *while it keeps up*. The last case is the one the log model makes unavoidable: retention deletes by time and size, not by whether anyone has read ([M6 §6 If reading deletes nothing, what does](../m6-log-model/README.md#6-if-reading-deletes-nothing-what-does--retention-compaction-tombstones-deleterecords)). A slow reader can fall off the back of the log.

> *"A reader falls so far behind that retention deleted the records it was about to read. What does the broker say — and how does the reader even know how far behind it is?"*

## 11. Falling behind — lag, retention and out-of-range offsets
- **Lag = `highWatermark − committedOffset`** (or `logEndOffset − position` in the Java client's own accounting). The broker does not compute it for you; there is no "get lag" API.
- **A `fetchOffset` below `logStartOffset` is `OFFSET_OUT_OF_RANGE` (1).** The consumer must choose: reset to earliest (`ListOffsets(-2)`), reset to latest (`-1`), or fail. This is the case where records were deleted before you got to them.
- **A `fetchOffset` above the log end is not an error.** The broker simply waits and returns nothing, up to `maxWaitMs`. `OFFSET_OUT_OF_RANGE` is only for *below* the start.
- **A `fetchOffset` past the last stable offset under `read_committed`** returns nothing until the transaction resolves — which is why a consumer can appear healthy and stuck at once.
- **`OFFSET_NOT_AVAILABLE` (78)** is the transient variant: "The leader high watermark has not caught up from a recent leader election so the offsets cannot be guaranteed to be monotonically increasing." Retry.
- **`logStartOffset` in the response is the sweep detector.** A consumer that sees it advance past its position knows records were deleted under it and must decide before asking for them again.
- **`OFFSET_MOVED_TO_TIERED_STORAGE` (109)** is the tiered-storage equivalent: the offset is not in the local log but is in remote storage.

**Example — the nightly warehouse loader:**
- `page-views` retention is 7 days; the loader's group last committed partition 3 at offset 2,000,000 nine days ago (its job was disabled)
- retention has since moved `logStartOffset` to 2,450,000 → `Fetch(offset 2,000,000)` answers `OFFSET_OUT_OF_RANGE` (1)
- with `auto.offset.reset=earliest` the client sends `ListOffsets(-2)` → 2,450,000, and resumes there — 450,000 views were never loaded; that loss is the price of retention by time, which Origins accepted so that a slow reader costs only disk, never the broker

> **Every sub-problem of "append a record to a replicated log and let any number of readers consume it at their own pace" now has a concrete, wire-level solution: framing ([M2 Framing](../m2-framing/README.md)), encoding ([M3 Encoding](../m3-encoding/README.md)), operation naming and version negotiation ([M4 API keys](../m4-api-keys/README.md)), bootstrapping and discovery ([M5 Conversation and discovery](../m5-conversation/README.md)), the log model ([M6 The log model](../m6-log-model/README.md)), the record batch ([M7 The record batch](../m7-record-batch/README.md)), producing ([M8 Producing](../m8-producing/README.md)), and consuming (M9 Consuming). [M10 Kafka or a queue](../m10-kafka-or-a-queue/README.md) weighs Kafka against a queue. Running a cluster adds administration and quotas ([M11 Administration](../m11-administration/README.md)) and security ([M12 Security](../m12-security/README.md)); [M13 Implementation walkthrough](../m13-implementation/README.md) assembles all of it into a working implementation.**

---

## Sources
- [Apache Kafka, "Protocol" guide](https://kafka.apache.org/protocol.html) — owns the wire protocol: framing, headers, types and versioning.
- [Kafka message schemas (`clients/src/main/resources/common/message`)](https://github.com/apache/kafka/tree/trunk/clients/src/main/resources/common/message) — owns the per-API request and response layouts.
- [Apache Kafka, "Consumer Rebalance Protocol"](https://raw.githubusercontent.com/apache/kafka/trunk/docs/operations/consumer-rebalance-protocol.md) — owns KIP-848.

**Verification note:** Split from `system-design/deep-applications/archive/kafka.md`. Claims are sourced inline and in [M18 §2 References](../m18-appendix/README.md#2-references); the limits of certainty are in [M18 §3 Notes on certainty](../m18-appendix/README.md#3-notes-on-certainty).
