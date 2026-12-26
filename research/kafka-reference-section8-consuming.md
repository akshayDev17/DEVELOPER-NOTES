# Reference archive — §8 (consuming), pre-derivation version

This is the full, previously-written content of §8 (consuming) in `kafka.md`, saved here for reference before that chapter was rebuilt using the same first-principles derivation method used in `amqp.md` (Origins → one question per section → each section's last question opens the next).

All facts here remain accurate and sourced from the Kafka protocol guide, the message schemas, the design docs and the KIPs. They are re-derived in the main document rather than stated directly, so the reasoning is visible. Section numbers and cross-references below are the **old** numbering.

---

## 8. The sub-problem: how do I read it back, and how do many readers share it — consuming

**The problem.** A consumer must name a partition and an offset, wait efficiently when there is nothing new, learn the two watermarks that bound its read, resynchronise when records were deleted under it, and — because there are usually several consumers — agree with its peers on who reads which partition and remember, across restarts, how far each got.

**The solution in one line.** `Fetch` carries a list of (partition, offset) and a `maxWaitMs`; the response carries per-partition `highWatermark`, `lastStableOffset`, `logStartOffset`, `abortedTransactions` and whole record batches. `ListOffsets` resolves earliest/latest/by-timestamp. A group is formed by `FindCoordinator` → `JoinGroup` → `SyncGroup`, kept alive by `Heartbeat`, and its positions live in `__consumer_offsets` behind `OffsetCommit`/`OffsetFetch`.

---

### 8.1 The `Fetch` request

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

- **`ReplicaId = -1` means "I am a consumer"**, and that single value is the entire consumer/follower distinction. Any other value means "I am broker N, this is replication".
- **`MaxWaitMs` is a long poll.** "The deficiency of a naive pull-based system is that if the broker has no data the consumer may end up polling in a tight loop… To avoid this we have parameters in our pull request that allow the consumer request to block in a 'long poll' waiting until data arrives (and optionally waiting until a given number of bytes is available to ensure large transfer sizes)." So: block up to `maxWaitMs`, returning early as soon as `minBytesToWaitFor` bytes are available.
- **`ReplicaId` changed shape at v15 and that is a real hazard for a v14 client** — a client that sends `ReplicaId` at v15 is sending a *tagged struct*, not an `int32`, and the field is not in the mandatory schema any more.
- **`Fetch` is a *pull* with a per-partition cap and a global cap.** `maxResponseBytes` caps the whole response; `partitionMaxBytes` caps one partition; the answer may exceed either by up to one batch (§6.8).
- **From v12 the response can tell you about a leadership change**, through the tagged `DivergingEpoch`/`CurrentLeader` fields, so a consumer can re-route without a `Metadata` round trip.

---

### 8.2 The `Fetch` response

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
- **`abortedTransactions` is nullable.** "How to tell no aborted transactions" (null / length -1) differs from "the empty list", and a broker that sends the wrong one makes a `read_committed` consumer buffer forever. Null means "the list is not being maintained for this partition"; an empty list means "maintained, and there are none".
- **`preferredReadReplica` at `-1` means "read from the leader"**. A consumer that wants follower fetching sets its own `client.rack` — it does not do so unilaterally; the broker proposes.
- **`records = null` for a partition means "nothing new"**, not an error.
- **`ErrorCode` at the top level is a session-level error.** If it is `FETCH_SESSION_ID_NOT_FOUND` (70) or `INVALID_FETCH_SESSION_EPOCH` (71), the consumer drops its session and starts a full fetch (§8.3).

---

### 8.3 Fetch sessions (KIP-227): the incremental fetch

**The problem.** A consumer fetching 500 partitions sends all 500 on every request — 500 × ~30 bytes of partition metadata per round trip, plus a `Fetch` per leader. The broker already knows what the consumer is fetching from the previous request.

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

---

### 8.4 `ListOffsets` — earliest, latest, by timestamp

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

---

### 8.5 The classic consumer group protocol

Six APIs, one per membership event. The **group coordinator** is a broker, discovered by `FindCoordinator`.

**`FindCoordinatorRequest` (key 10)** — `validVersions: "0-7"`, `flexibleVersions: "3+"`, header v1 for 0–2, v2 for 3+.

| Field | Type | Versions | Plain name | Meaning |
|---|---|---|---|---|
| `Key` | `STRING` | **0–3** | `coordinatorKey` | one key |
| `KeyType` | `INT8` | 1+, default 0 | `coordinatorKeyType` | `0` group, `1` transaction, `2` share group |
| `CoordinatorKeys` | `[]STRING` | 4+ | `coordinatorKeys` | KIP-699 batching: several keys in one request |

**`FindCoordinatorResponse`**: `ThrottleTimeMs` (1+), then at **v0–3** `ErrorCode`, `ErrorMessage`, `NodeId`, `Host`, `Port`, and at **v4+** a `Coordinators[]` array of `{Key, NodeId, Host, Port, ErrorCode, ErrorMessage}`.

- **`coordinatorKeyType` is essential.** `0` finds a group coordinator, `1` a transaction coordinator. Sending `1` for a group is a classic bug: you will find a broker that answers but is not the group's coordinator, and get `NOT_COORDINATOR` (16).
- **Any broker can answer `FindCoordinator`**, even one that is not the coordinator. "A consumer can look up its coordinator by issuing a FindCoordinatorRequest to any Kafka broker."

---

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
- **`Metadata` is opaque bytes to the broker.** So the broker cannot validate it, and an assignor with custom metadata cannot interoperate with the new protocol — §8.9.
- **`ProtocolName` in the response is the assignor the coordinator chose** — the first candidate that every member supports.
- **`Leader` is a `memberId`**, not a broker id. The leader runs the assignor locally and then sends `SyncGroup` with everyone's assignments.

---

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

---

**`HeartbeatRequest` (key 12)** — `validVersions: "0-4"`, `flexibleVersions: "4+"`. Fields: `GroupId`, `GenerationId`, `MemberId`, `GroupInstanceId` (3+). **Response:** `ThrottleTimeMs`, `ErrorCode`.

- **The heartbeat is the liveness signal, not the liveness check.** "the coordinator considers the consumer dead if it receives no heartbeat after this timeout" — `sessionTimeoutMilliseconds`, chosen by the *client* in `JoinGroup` and validated against `group.min.session.timeout.ms`/`group.max.session.timeout.ms` (out of range is `INVALID_SESSION_TIMEOUT`, 26).
- **The heartbeat carries the generation.** `ILLEGAL_GENERATION` (22) or `REBALANCE_IN_PROGRESS` (27) in a heartbeat response is the signal that the member must rejoin, and it is the *only* way it learns that a rebalance has begun.
- **A member that stops heartbeating is removed** after the session timeout, which triggers a rebalance.

---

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

---

### 8.6 The classic group state machine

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

- **A rebalance is a global barrier.** During `PreparingRebalance` every heartbeat gets `REBALANCE_IN_PROGRESS`, and no member can commit offsets. This is exactly the cost KIP-848 removes.
- **A member that a rebalance has parked** is holding a `JoinGroup` request the coordinator has not answered. The coordinator answers it when the rebalance timeout expires, or when the last expected member joins — which is why `rebalanceTimeoutMilliseconds` must exceed any plausible consumer processing time.

---

### 8.7 Where the assignment lives, and what its bytes are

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

---

### 8.8 `OffsetCommit` and `OffsetFetch`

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

- **`CommittedOffset` is the next offset to consume, not the last consumed.** Committing `1` after reading offset `0` means "I am done with 0".
- **The generation/member is validated.** `ILLEGAL_GENERATION` (22) for a classic group, `UNKNOWN_MEMBER_ID` (25) for an unknown member, `FENCED_MEMBER_EPOCH` (110) and `STALE_MEMBER_EPOCH` (113) for the new protocol, `REBALANCE_IN_PROGRESS` (27) while a rebalance is on. A commit from a zombie member must be rejected or the group's position goes backwards.
- **`CommittedMetadata` is a free-form string per partition.** It is what makes "commit the offsets *and* my dead-letter pointer" possible in one atomic commit.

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

---

### 8.9 Static membership, cooperative assignment, and KIP-848

**Static membership (KIP-345, v5+ of `JoinGroup`).** A consumer sets `group.instance.id`; the coordinator keys the member's identity on that id rather than on an ephemeral `memberId`. "Group membership remains unchanged based on those ids, thus no rebalance will be triggered" across a restart. Two errors police it: `FENCED_INSTANCE_ID` (82) — "another consumer with the same `group.instance.id` has registered with a different `member.id`" — and `UNRELEASED_INSTANCE_ID` (111), meaning the id is still held by a member that must leave first. The gain is that a rolling restart of a Streams app does not rebalance the world.

**Cooperative sticky assignment (KIP-429).** This is *entirely client-side* in the classic protocol: the assignor is chosen by `protocolCandidates` in `JoinGroup`, and the broker only checks that every member offers the same protocol. The difference is in what the member does with its assignment: instead of revoking everything and taking a new set (eager), it *keeps* what it still owns and revokes only the partitions that moved, then rejoins a second time to pick up the new ones. The `ownedPartitions` field in the subscription metadata (v1+) is how a member reports what it holds. The broker changes nothing; the assignment bytes change.

**The new consumer group protocol (KIP-848) — `ConsumerGroupHeartbeat` (68) and `ConsumerGroupDescribe` (69).** Generally available since **Kafka 4.0**, off by default in the client (`group.protocol=consumer`).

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
- **Migration is designed and documented.** Offline: "Consumer groups are automatically converted from `Classic` to `Consumer` and vice versa when they are empty." Online: "When the first consumer using the new Consumer rebalance protocol joins the group, the group is converted from `Classic` to `Consumer` … **This is only possible when the classic group uses an assignor that does not embed custom metadata.**" That is the sentence to remember: custom `userData` blocks a live upgrade.
- **The evolution timeline is published**: 3.7 early access, 4.0 GA, 5.0 default, 6.0 classic removed from the client (KIP-1274). A broker you build should implement `ConsumerGroupHeartbeat` before it considers classic "done".
- **The classic APIs are still how every one of the errors in this chapter is produced**, and are still the default in clients as of Kafka 4.x. Implement classic first.

---

### 8.10 A follower's fetch is a consumer's fetch — with three differences

| Difference | Consumer fetch | Follower fetch |
|---|---|---|
| identity | `replicaBrokerId = -1` (v14 and below) or `ReplicaState.replicaId = -1` (v15+) | `replicaBrokerId = <this broker's id>` |
| start point | the consumer's own `fetchOffset` | its log end offset |
| `LogStartOffset` | `-1` (ignored) | its own `logStartOffset`, "only used when the request is sent by the follower" |
| low watermark | `highWatermark` bounds the read | the follower reads past the high watermark to the leader's log end, because replicating **is** the act of advancing the high watermark |
| `isolationLevel` | may be 1 | always 0 — replication copies committed *and* uncommitted records |
| `clusterId` (tag 0, v12+) | sent when known | mandatory in spirit: "used to validate metadata fetches prior to broker registration" |

- **A follower must copy the aborted transaction's records too**, which is why a `read_committed` consumer cannot simply be a follower fetch: the filtering is the *consumer's* job.
- **The leader's answer carries `DivergingEpoch` (tag 0, v12+)** when the follower's `lastFetchedEpoch`/`fetchOffset` disagree with the leader's log: "the largest epoch and its end offset such that subsequent records are known to diverge". That is how a follower knows to truncate.
- **`FetchResponse` v10 tells the follower the coordinator can send zstd.** A broker acting as a follower must not send zstd to an older leader.

---

### 8.11 Lag, retention and out-of-range offsets

- **Lag = `highWatermark − committedOffset`** (or `logEndOffset − position` in the Java client's own accounting). The broker does not compute it for you; there is no "get lag" API.
- **A `fetchOffset` below `logStartOffset` is `OFFSET_OUT_OF_RANGE` (1).** The consumer must choose: reset to earliest (`ListOffsets(-2)`), reset to latest (`-1`), or fail. This is the case where records were deleted before you got to them.
- **A `fetchOffset` above the log end is not an error.** The broker simply waits and returns nothing, up to `maxWaitMs`. `OFFSET_OUT_OF_RANGE` is only for *below* the start.
- **A `fetchOffset` past the last stable offset under `read_committed`** returns nothing until the transaction resolves — which is why a consumer can appear healthy and stuck at once.
- **`OFFSET_NOT_AVAILABLE` (78)** is the transient variant: "The leader high watermark has not caught up from a recent leader election so the offsets cannot be guaranteed to be monotonically increasing." Retry.
- **`logStartOffset` in the response is the sweep detector.** A consumer that sees it advance past its position knows records were deleted under it and must decide before asking for them again.
- **`OFFSET_MOVED_TO_TIERED_STORAGE` (109)** is the tiered-storage equivalent: the offset is not in the local log but is in remote storage.

**Where this leaves you.** A record can be produced, replicated and consumed by a group that shares partitions and remembers its position. Next: everything you need to *manage* a cluster — see §9.
