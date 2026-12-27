# M4 · How do you say which operation you want — and which version of its layout?

> **Module question:** How does a request name its operation and the version of its layout?
> **Domain spine:** `page-views` events (200,000 per second at peak) $\rightarrow$ a partitioned, replicated Kafka topic $\rightarrow$ consumer groups (feed builder, abuse detector, search indexer, log store, and later an ML team).

---

## Table of contents

- [1. The vocabulary is finite — discovering the API set](#1-the-vocabulary-is-finite--discovering-the-api-set)
- [2. One flat key, one version per key](#2-one-flat-key-one-version-per-key)
- [3. Agreeing on versions before anything else — ApiVersions](#3-agreeing-on-versions-before-anything-else--apiversions)

---

We know how to cut a request out of the byte stream ([M2 Framing](../m2-framing/README.md)), and how to write every value inside it: integers, strings, nulls, arrays, varints, compact lengths and tagged fields ([M3 Encoding](../m3-encoding/README.md)). \
In [M2 §2 Naming the request](../m2-framing/README.md#2-naming-the-request--an-api-key-and-a-version-at-the-front-of-a-header) we put two `int16`s at the very front of every request header — `requestApiKey` and `requestApiVersion` — and promised to say what they name. \
In [M3 Encoding](../m3-encoding/README.md) we saw that a field list only decodes if the receiver already knows the schema: which fields, in which order, of which type. Nothing in the bytes says so. \
The first question in actually naming operations:

> *"There is no verb in a Kafka request — no method name, no URL. How does the receiver learn, from a fixed number of bytes at the front, which operation this is AND which exact field list describes the bytes that follow?"*

## 1. The vocabulary is finite — discovering the API set
The immediate instinct: send the operation's name as a string — `"Produce"`, `"Fetch"` — the way an HTTP API puts a verb and a path in front of the body.

- **why a string is the wrong tool here** (the same argument as [AMQP 0-9-1 M4 §1 The vocabulary is finite](../../../amqp-0-9-1/modules/m4-methods/README.md#1-the-vocabulary-is-finite--discovering-the-command-set)):
  - it costs bytes on every request, and a `Fetch` is sent thousands of times a second per consumer
  - it needs string comparison in every language on every request
  - most importantly, it is unnecessary: a broker is **infrastructure**, not application logic — clients do not invent operations; they only ever do the handful of things Origins said a log system must do
- **the operations fall straight out of Origins.** Every need derived there becomes one or more request/response pairs:
  1. **Find** — *what versions do you speak, and which broker leads which partition?* ([client-side routing](../m1-origins/README.md#problem-finding-the-leader)) → `ApiVersions` (18), `Metadata` (3)
  2. **Append** — *add this batch to the end of partition P* ([the log](../m1-origins/README.md#conclusion-doubt-2)) → `Produce` (0)
  3. **Read** — *give me records from offset X; and where are the ends of the log?* (pull + long poll) → `Fetch` (1), `ListOffsets` (2)
  4. **Share** — *ten instances of one application split the partitions between them* ([consumer groups](../m1-origins/README.md#problem-sharing-reads)) → `FindCoordinator` (10), `JoinGroup` (11), `SyncGroup` (14), `Heartbeat` (12), `LeaveGroup` (13)
  5. **Remember** — *a replacement instance must resume where the dead one stopped* → `OffsetCommit` (8), `OffsetFetch` (9)
  6. **Exactly once** — *a retried append must not duplicate, and writes to several partitions must be all-or-nothing* ([retries](../m1-origins/README.md#problem-retry-duplicates), [atomic writes](../m1-origins/README.md#problem-atomic-writes)) → `InitProducerId` (22), `AddPartitionsToTxn` (24), `AddOffsetsToTxn` (25), `EndTxn` (26), `TxnOffsetCommit` (28)
  7. **Administer** — create and delete topics, read and change configs, list groups → `CreateTopics` (19), `DeleteTopics` (20), `DescribeConfigs` (32), … ([M11 Administration](../m11-administration/README.md))
  8. **Authenticate** — *who is this client?* → `SaslHandshake` (17), `SaslAuthenticate` (36) ([M12 Security](../m12-security/README.md))
  9. **Broker-internal** — replication and the controller ([machine death](../m1-origins/README.md#problem-machine-death)): followers fetch with the same `Fetch`; leadership, ISR changes and the Raft quorum use their own keys (`AlterPartition`, `Vote`, `BrokerHeartbeat`, …) that a client never sends
- because this whole vocabulary is fixed in the protocol and known to both sides ahead of time, the operation can be **a number** — and the field list can be looked up from that number

**The full registry**, as the protocol guide prints it (verified against the 3.9 and 4.0 generated `protocol_api_keys` pages, and against the `apiKey` field of every message JSON on `trunk`):

| Key | API | Key | API | Key | API |
|---|---|---|---|---|---|
| 0 | `Produce` | 24 | `AddPartitionsToTxn` | 48 | `DescribeClientQuotas` |
| 1 | `Fetch` | 25 | `AddOffsetsToTxn` | 49 | `AlterClientQuotas` |
| 2 | `ListOffsets` | 26 | `EndTxn` | 50 | `DescribeUserScramCredentials` |
| 3 | `Metadata` | 27 | `WriteTxnMarkers` | 51 | `AlterUserScramCredentials` |
| 4 | `LeaderAndIsr` ‡ | 28 | `TxnOffsetCommit` | 52 | `Vote` † |
| 5 | `StopReplica` ‡ | 29 | `DescribeAcls` | 53 | `BeginQuorumEpoch` † |
| 6 | `UpdateMetadata` ‡ | 30 | `CreateAcls` | 54 | `EndQuorumEpoch` † |
| 7 | `ControlledShutdown` ‡ | 31 | `DeleteAcls` | 55 | `DescribeQuorum` |
| 8 | `OffsetCommit` | 32 | `DescribeConfigs` | 56 | `AlterPartition` ‡ |
| 9 | `OffsetFetch` | 33 | `AlterConfigs` | 57 | `UpdateFeatures` |
| 10 | `FindCoordinator` | 34 | `AlterReplicaLogDirs` | 58 | `Envelope` ‡ |
| 11 | `JoinGroup` | 35 | `DescribeLogDirs` | 59 | `FetchSnapshot` † |
| 12 | `Heartbeat` | 36 | `SaslAuthenticate` | 60 | `DescribeCluster` |
| 13 | `LeaveGroup` | 37 | `CreatePartitions` | 61 | `DescribeProducers` |
| 14 | `SyncGroup` | 38 | `CreateDelegationToken` | 62 | `BrokerRegistration` † |
| 15 | `DescribeGroups` | 39 | `RenewDelegationToken` | 63 | `BrokerHeartbeat` † |
| 16 | `ListGroups` | 40 | `ExpireDelegationToken` | 64 | `UnregisterBroker` |
| 17 | `SaslHandshake` | 41 | `DescribeDelegationToken` | 65 | `DescribeTransactions` |
| 18 | `ApiVersions` | 42 | `DeleteGroups` | 66 | `ListTransactions` |
| 19 | `CreateTopics` | 43 | `ElectLeaders` | 67 | `AllocateProducerIds` ‡ |
| 20 | `DeleteTopics` | 44 | `IncrementalAlterConfigs` | 68 | `ConsumerGroupHeartbeat` |
| 21 | `DeleteRecords` | 45 | `AlterPartitionReassignments` | 69 | `ConsumerGroupDescribe` |
| 22 | `InitProducerId` | 46 | `ListPartitionReassignments` | 70 | `ControllerRegistration` † |
| 23 | `OffsetForLeaderEpoch` | 47 | `OffsetDelete` | 71 | `GetTelemetrySubscriptions` |
| | | | | 72 | `PushTelemetry` |
| | | | | 73 | `AssignReplicasToDirs` † |
| | | | | 74 | `ListClientMetricsResources` |
| | | | | 75 | `DescribeTopicPartitions` |
| | | | | 80 | `AddRaftVoter` |
| | | | | 81 | `RemoveRaftVoter` |

† = **absent from the generated key table of *both* Kafka 3.9 and Kafka 4.0**: 52 `Vote`, 53 `BeginQuorumEpoch`, 54 `EndQuorumEpoch`, 59 `FetchSnapshot`, 62 `BrokerRegistration`, 63 `BrokerHeartbeat`, 70 `ControllerRegistration`, 73 `AssignReplicasToDirs`. These are KRaft-internal or broker-internal APIs. They exist in the source, they are spoken over the same framing, and they are *not* documented as versioned public messages — which is exactly why they are worth knowing about when you see one arrive at your broker.

‡ = **present in the 3.9 generated table but absent from the 4.0 one**: 4 `LeaderAndIsr`, 5 `StopReplica`, 6 `UpdateMetadata`, 7 `ControlledShutdown`, 56 `AlterPartition`, 58 `Envelope`, 67 `AllocateProducerIds`. These became internal or were superseded when the last ZooKeeper code paths went away in 4.0 (`AlterPartition` replaced the `LeaderAndIsr`/`UpdateMetadata`/`StopReplica` trio). `DescribeQuorum` (55), `UpdateFeatures` (57), `DescribeCluster` (60), `DescribeProducers` (61) and `UnregisterBroker` (64) stayed public in both. `AddRaftVoter`/`RemoveRaftVoter` (80/81) arrived with KIP-853's dynamic controller quorum and appear in both.

**Keys that are reserved but do not appear at all:** 76, 77, 78, 79 are unassigned in both the 3.9 and 4.0 tables. Do not invent meanings for them.

- **The key space is dense and ordered by when the API was added**, which is why read-modify-write APIs sit next to each other (`AddPartitionsToTxn` 24, `AddOffsetsToTxn` 25, `EndTxn` 26, `WriteTxnMarkers` 27, `TxnOffsetCommit` 28) and the ACL trio is contiguous (29–31).

The operations can be numbers. But AMQP, facing the same choice, did not use one flat number — it used two (`classId`, `methodId`). And a number alone names an operation, not a *layout*: `Produce` has had fifteen different field lists over the years.

> *"Should the operation be one flat number or a two-level address like AMQP's — and once it is named, how does the receiver know which of that operation's many historical field lists the sender used?"*

## 2. One flat key, one version per key
**Part A — one flat number, not a class/method pair.**

- **why AMQP needed two levels** ([AMQP 0-9-1 M4 §2 Two-level numeric addressing](../../../amqp-0-9-1/modules/m4-methods/README.md#2-two-level-numeric-addressing--classid-and-methodid)): its methods were grouped around stateful entities living *inside* a channel — Connection, Channel, Exchange, Queue, Basic — and errors were scoped by those entities (a failed `queue.declare` closes the channel; a bad `connection.tune` closes the connection). The class number told the receiver which state machine and which error scope a method belonged to.
- **why Kafka gains nothing from that grouping:**
  - there is no per-connection entity state to scope: each request is **independent** and self-contained — it names its topics and partitions in its own body
  - errors are **per item**, not per entity: a `Produce` for three partitions gets three `errorCode`s back, one per partition ([M8 §2 The leader's answer](../m8-producing/README.md#2-the-leaders-answer--the-produce-response)); nothing is "closed" because one item failed
  - so a class level would be a label with no behaviour attached
- **the solution — `requestApiKey`, one `int16`.** It is the very first field of every request header ([M2 §2 Naming the request](../m2-framing/README.md#2-naming-the-request--an-api-key-and-a-version-at-the-front-of-a-header)), and the registry above is the whole namespace.

**Part B — a version per key, not a version for the whole protocol.**

- **the instinct:** do what AMQP does — one protocol version, announced once (`AMQP 0 0 9 1` in [AMQP 0-9-1 M5 §1 The very first bytes](../../../amqp-0-9-1/modules/m5-handshake/README.md#1-the-very-first-bytes--negotiating-the-protocol-itself-the-protocol-header)), and every method's layout follows from it
- **why that fails for Kafka:** Kafka's APIs evolve **independently and constantly**. `Produce` gained a transactional id at v3, a promise about storage errors at v4, zstd at v7, per-record errors at v8, flexible encoding at v9, topic ids at v13. `Fetch` went flexible at v12, `Metadata` at v9, `OffsetFetch` at v6, `OffsetCommit` at v8. A single protocol-wide version would have to bump for every one of those changes, and every client and broker would have to implement every API's newest layout at once to claim the new number.
- **the solution — `requestApiVersion`, one `int16` per request**, naming the schema of *that* API:
  - `(requestApiKey, requestApiVersion)` together pick exactly one field list — and, as [M2 §4 The header evolves too](../m2-framing/README.md#4-the-header-evolves-too--request-header-versions)–[M2 §5 The answer's header](../m2-framing/README.md#5-the-answers-header--response-header-versions-and-the-apiversions-trap) showed, the request and response header versions too
  - `apiVersion` is per message, not per connection: a client may send `Metadata` at v12 and `Produce` at v9 on the same connection
  - a client supports a *range* per API; a broker supports a range per API; old and new software interoperate on the overlap ([§3 Agreeing on versions before anything else](#3-agreeing-on-versions-before-anything-else--apiversions))
- **Example — the four bytes that name the operation:**
  ```
  00 03 00 0C
  └───┘ └───┘
    │     requestApiVersion = 12
  requestApiKey = 3 (Metadata)
  ```
  - the broker reads these 4 bytes, looks up `Metadata` v12 in its table of schemas, learns "flexible, header v2, these fields in this order", and decodes the rest with the rules of [M3 Encoding](../m3-encoding/README.md)

- **The version ranges are per API, and the widely supported range is not 0..max.** Kafka 4.0 *removed* the oldest versions of several APIs: `ProduceRequest` is `validVersions: "3-14"`, `FetchRequest` `"4-19"`, `ListOffsetsRequest` `"1-12"`, `CreateTopicsRequest` `"2-8"`, `OffsetCommitRequest` `"2-10"`, `OffsetFetchRequest` `"1-10"`, `DeleteTopicsRequest` `"1-6"`, `DescribeConfigsRequest` `"1-4"`. A client that hardcodes "start at version 0" against a 4.x broker gets an `UNSUPPORTED_VERSION` (or a disconnect — [M14 §3 `ApiVersions` and the version check, exactly](../m14-errata/README.md#3-apiversions-and-the-version-check-exactly)).

**Part C — is there a synchronous/asynchronous split, like AMQP's `-ok` methods?**

- in AMQP ([AMQP 0-9-1 M4 §3 Synchronous RPCs vs. Asynchronous streaming, and content-bearing methods](../../../amqp-0-9-1/modules/m4-methods/README.md#3-synchronous-rpcs-vs-asynchronous-streaming-and-content-bearing-methods)), some methods block for a `-ok` reply and others (`basic.publish`, `basic.ack`) are fire-and-forget, so that streaming throughput is not capped by round trips
- in Kafka **every request gets exactly one response**, matched by `correlationId` ([M2 §3 Matching answers to questions](../m2-framing/README.md#3-matching-answers-to-questions--the-correlation-id-and-the-client-id)) — there is no `-ok` naming convention because the response to key 3 is simply "the `Metadata` response". Throughput comes from **pipelining** (many requests outstanding on one socket) and from **batching** (one `Produce` carries whole record batches), not from dropping replies
- **the one exception:** `Produce` with `acksMode = 0` gets **no response at all** ([M2 §3 Matching answers to questions](../m2-framing/README.md#3-matching-answers-to-questions--the-correlation-id-and-the-client-id), [M6 §5 When is a write safe](../m6-log-model/README.md#5-when-is-a-write-safe--acks-mininsyncreplicas-and-committed)) — the only fire-and-forget request in the protocol
- and the broker **never** sends a request of its own: there is no `basic.deliver` equivalent; a consumer pulls with `Fetch`

**Which keys a client must actually implement** — the registry is large, but a client only needs the tiers its job uses:

| Tier | Keys | Why |
|---|---|---|
| **Always** | 18 `ApiVersions`, 3 `Metadata` | You cannot find anything without knowing versions, and you cannot find any partition without `Metadata`. |
| **To produce** | 0 `Produce`; 22 `InitProducerId` if idempotent or transactional; 10 `FindCoordinator` for a transactional id | [M8 Producing](../m8-producing/README.md) |
| **To consume outside a group** | 1 `Fetch`, 2 `ListOffsets` | [M9 §1 Asking for records without spinning](../m9-consuming/README.md#1-asking-for-records-without-spinning--the-fetch-request)–[M9 §4 Where to start](../m9-consuming/README.md#4-where-to-start--listoffsets) |
| **To consume in a group** | 10 `FindCoordinator`, 11 `JoinGroup`, 14 `SyncGroup`, 12 `Heartbeat`, 13 `LeaveGroup`, 8 `OffsetCommit`, 9 `OffsetFetch` | [M9 §5 Sharing partitions in a group](../m9-consuming/README.md#5-sharing-partitions-in-a-group--the-classic-group-protocol)–[M9 §8 Remembering how far the group got](../m9-consuming/README.md#8-remembering-how-far-the-group-got--offsetcommit-and-offsetfetch) |
| **To administer** | 19 `CreateTopics`, 20 `DeleteTopics`, 32 `DescribeConfigs`, 15 `DescribeGroups`, 16 `ListGroups`, 42 `DeleteGroups`, 60 `DescribeCluster`, 75 `DescribeTopicPartitions`, 21 `DeleteRecords`, 37 `CreatePartitions` | [M11 Administration](../m11-administration/README.md) |
| **To authenticate** | 17 `SaslHandshake`, 36 `SaslAuthenticate` | [M12 Security](../m12-security/README.md) |
| **To transact** | 22, 24 `AddPartitionsToTxn`, 25 `AddOffsetsToTxn`, 26 `EndTxn`, 28 `TxnOffsetCommit` | [M8 §7 All or nothing across partitions](../m8-producing/README.md#7-all-or-nothing-across-partitions--transactions) |
| **Never from a client** | 4–7, 27, 52–54, 56, 58, 59, 62, 63, 67, 70, 73 | broker/controller internal |

Every request now names its operation and its layout in 4 bytes. But a version number is only useful if the receiver *has* that version. A 2026 client might want `Fetch` v18; the broker in front of it might be from 2021 and stop at v12 — or be a 4.x broker that no longer accepts the v3 a very old client sends.

> *"Each side supports a range of versions per API, and neither knows the other's software. How do they agree on a version before sending anything whose layout depends on it — when even the agreement itself has to be a versioned request?"*

## 3. Agreeing on versions before anything else — ApiVersions
The immediate instinct: have the client ask "which versions do you support?" as its first request, and pick the highest version both sides know.

- **the chicken-and-egg trap** (the same shape as [AMQP 0-9-1 M5 §1 The very first bytes](../../../amqp-0-9-1/modules/m5-handshake/README.md#1-the-very-first-bytes--negotiating-the-protocol-itself-the-protocol-header)'s "you cannot send a frame to negotiate the protocol until the server can parse your frame"):
  - the question is itself a request, with an `apiKey`, an `apiVersion` and a body
  - if the client sends it at a version the broker does not know, the broker cannot parse the body — and the client cannot parse a response whose header shape it has not negotiated yet
- **the solution — make the question unbreakable by construction (`ApiVersions`, key 18):**
  1. **an empty body.** Versions 0, 1 and 2 of the request are identical: **an empty body.** That is deliberate — the smallest possible message, so that a client which has negotiated nothing yet can still send something valid
  2. **a frozen response header.** `ApiVersionsResponse` uses **header v0 at every version** — a bare 4-byte `correlationId`, no tag buffer — "`// ApiVersionsResponse always includes a v0 header. See KIP-511 for details.`" ([M2 §5 The answer's header](../m2-framing/README.md#5-the-answers-header--response-header-versions-and-the-apiversions-trap)). A client that has not negotiated anything can always find where the body starts
  3. **a survivable mismatch.** If the client asks at a version newer than the broker knows, broker ≥ 2.4 replies with a **v0** `ApiVersionsResponse` whose `errorCode` is `UNSUPPORTED_VERSION` (35) and whose `supportedApiList` contains the *supported `ApiVersions` versions*, so the client can retry at a version it knows the broker has. "It is then up to the client to retry, making another `ApiVersionsRequest` using the highest version supported by the client and broker." (protocol guide, citing KIP-511). [M14 §3 `ApiVersions` and the version check, exactly](../m14-errata/README.md#3-apiversions-and-the-version-check-exactly) has the exact rules
  4. **parseable header fields that never move.** `requestApiKey`, `requestApiVersion`, `correlationId`, `clientId` are the four fields common to every request header version ([M2 §4 The header evolves too](../m2-framing/README.md#4-the-header-evolves-too--request-header-versions)), so a broker can always read *which* request this was, even when it cannot read the body

The protocol guide's sequence, verbatim in substance:

1. "Client sends `ApiVersionsRequest` to a broker **after connection has been established** with the broker. If SSL is enabled, this happens **after SSL connection has been established**."
2. "On receiving `ApiVersionsRequest`, a broker returns its full list of supported ApiKeys and versions **regardless of current authentication state** (e.g., before SASL authentication on an SASL listener…)."
3. "If multiple versions of an API are supported by broker and client, clients are recommended to use **the latest version supported by the broker and itself**."
4. "Supported API versions obtained from a broker are **only valid for the connection on which that information is obtained.** In the event of disconnection, the client should obtain the information from the broker again, as the broker might have been upgraded/downgraded in the meantime."

**`ApiVersionsRequest` (key 18)** — versions `0-6` on trunk; `flexibleVersions: "3+"`.

| Field | Type | Versions | Plain name | Meaning |
|---|---|---|---|---|
| `ClientSoftwareName` | `STRING`/`COMPACT_STRING` | 3+ | `clientSoftwareName` | e.g. `"apache-kafka-java"`. KIP-511. |
| `ClientSoftwareVersion` | `STRING`/`COMPACT_STRING` | 3+ | `clientSoftwareVersion` | e.g. `"4.0.0"`. |
| `ClusterId` | `NULLABLE_STRING` | 5+ | `clusterId` | the cluster the client intends to reach (KIP-1242). |
| `NodeId` | `INT32` | 5+ | `expectedBrokerId` | the broker the client intends to reach; `-1` if unknown. |
| `ClientFrameworkName` / `…Version` / `…Id` | `NULLABLE_STRING`, **tagged 0/1/2** | 6+ (trunk) | `clientFrameworkName`, … | KIP-1368; tagged, so a v6 receiver that does not know them ignores them. |

**`ApiVersionsResponse` (key 18)** — versions `0-6`; `flexibleVersions: "3+"`; **header v0 at every version** (KIP-511).

| Field | Type | Versions | Plain name | Meaning |
|---|---|---|---|---|
| `ErrorCode` | `INT16` | 0+ | `errorCode` | `0`, or `UNSUPPORTED_VERSION` (35) |
| `ApiKeys` | `[]ApiVersion` | 0+ | `supportedApiList` | one entry per key the broker speaks |
| → `ApiKey` | `INT16` | 0+ | `requestApiKey` | |
| → `MinVersion` | `INT16` | 0+ | `minimumSupportedVersion` | inclusive |
| → `MaxVersion` | `INT16` | 0+ | `maximumSupportedVersion` | inclusive |
| `ThrottleTimeMs` | `INT32` | 1+ | `throttleTimeMilliseconds` | v1 added throttle |
| `SupportedFeatures` | `[]SupportedFeatureKey`, **tag 0** | 3+ | `supportedFeatureList` | cluster features (KIP-584) |
| `FinalizedFeaturesEpoch` | `INT64`, **tag 1** | 3+ | `finalizedFeaturesEpoch` | `-1` = unknown |
| `FinalizedFeatures` | `[]FinalizedFeatureKey`, **tag 2** | 3+ | `finalizedFeatureList` | |
| `ZkMigrationReady` | `BOOLEAN`, **tag 3** | 3+ | `zkMigrationReadyFlag` | |

- **Example — the first request `notes-client` ever sends (`ApiVersions` v0, 26 bytes on the wire):**
  ```
  00 00 00 16 | 00 12 | 00 00 | 00 00 00 01 | 00 0C 6E 6F 74 65 73 2D 63 6C 69 65 6E 74
  └─────────┘   └───┘   └───┘   └─────────┘   └───┘ └─────────────────────────────────┘
      (1)        (2)     (3)       (4)         (5)               (6)
  ```
  | # | Field | Bytes | Value |
  |---|---|---|---|
  | (1) | `requestSizeBytes` | `00 00 00 16` | 22 bytes follow ([M2 §1 The immediate instinct](../m2-framing/README.md#1-the-immediate-instinct--put-a-length-at-the-front)) |
  | (2) | `requestApiKey` | `00 12` | 18 = `ApiVersions` |
  | (3) | `requestApiVersion` | `00 00` | v0 |
  | (4) | `correlationId` | `00 00 00 01` | 1 — the first request on this connection ([M2 §3 Matching answers to questions](../m2-framing/README.md#3-matching-answers-to-questions--the-correlation-id-and-the-client-id)) |
  | (5) | `clientId` length | `00 0C` | 12, a non-compact `NULLABLE_STRING` ([M2 §4 The header evolves too](../m2-framing/README.md#4-the-header-evolves-too--request-header-versions)) |
  | (6) | `clientId` bytes | `6E 6F … 74` | `notes-client` |
  | — | body | *(nothing)* | the body is empty at v0, v1 and v2 |

  - header v1 = 2 + 2 + 4 + (2 + 12) = 22 bytes; body = 0; total on the wire = 4 + 22 = 26
- **Example — the broker's answer (`ApiVersions` response v0, 26 bytes; a shortened two-entry list for illustration — a real broker lists every key it speaks):**
  ```
  00 00 00 16 | 00 00 00 01 | 00 00 | 00 00 00 02 | 00 12 00 00 00 03 | 00 03 00 00 00 0C
  └─────────┘   └─────────┘   └───┘   └─────────┘   └───────────────┘   └───────────────┘
      (1)           (2)        (3)        (4)              (5)                 (6)
  ```
  | # | Field | Bytes | Value |
  |---|---|---|---|
  | (1) | `responseSizeBytes` | `00 00 00 16` | 22 |
  | (2) | `correlationId` | `00 00 00 01` | 1 — matches the request; **this is the whole v0 response header** |
  | (3) | `errorCode` | `00 00` | 0 = none |
  | (4) | `supportedApiList` count | `00 00 00 02` | 2 entries (a non-compact `ARRAY`, [M3 §4 Lists of things](../m3-encoding/README.md#4-lists-of-things--array-null-vs-empty-and-nested-structs)) |
  | (5) | entry 1 | `00 12 00 00 00 03` | `ApiVersions`, versions 0–3 |
  | (6) | entry 2 | `00 03 00 00 00 0C` | `Metadata`, versions 0–12 |

  - the flexible (v3+) form of this same response — compact arrays and a tag buffer in the body, but still the 4-byte v0 header — is the trap annotated byte by byte in [M13 §11 Annotated byte samples](../m13-implementation/README.md#11-annotated-byte-samples)

**The negotiation algorithm, in code:**

```
function negotiateVersion(broker, requestApiKey) -> chosenVersion or fail:
    brokerRange = broker.supportedApiList[requestApiKey]
    if brokerRange is absent: fail("broker does not implement this API")
    clientMinimum, clientMaximum = ourSupportedVersions(requestApiKey)
    chosenVersion = min(clientMaximum, brokerRange.maximumSupportedVersion)
    if chosenVersion < max(clientMinimum, brokerRange.minimumSupportedVersion):
        fail("no mutually supported version")
    return chosenVersion
```

- **Example — `notes-client` supports `Metadata` 4–13; the broker above says 0–12:** intersection `[max(4, 0), min(13, 12)] = [4, 12]` → send `Metadata` at **v12**
- **The intersection is `[max(both minimums), min(both maximums)]`, and you take its top.** Any version inside it works, and negotiating down is allowed. The design doc: "The intention is that clients will support a range of API versions. When communicating with a particular broker, a given client should use the highest API version supported by both."
- **Pinning.** Kafka clients let you pin a range per API (`<api>.version.lower`), which is implemented as restricting `clientMinimum`/`clientMaximum` before the intersection. The wire effect is only that you send a lower `requestApiVersion`.
- **Don't cache `ApiVersions` across connections.** See rule 4 above.
- **`ApiVersions` is the one API whose unsupported-version case is survivable** — point 3 of the solution above; [M14 §3 `ApiVersions` and the version check, exactly](../m14-errata/README.md#3-apiversions-and-the-version-check-exactly) spells out the exact broker behaviour.
- **A broker must answer `ApiVersions` before authentication.** It is listed as acceptable pre-SASL: "returns its full list of supported ApiKeys and versions regardless of current authentication state". That is a documented information leak with a documented mitigation ("use SSL with client authentication").
- **Feature levels ride on this response too.** The tagged `SupportedFeatures` / `FinalizedFeatures` fields expose cluster-wide feature levels such as `metadata.version` (KIP-584) — [M6 §9 Who decides leaders](../m6-log-model/README.md#9-who-decides-leaders--kraft-the-metadata-log).

Every operation now has a number, every layout a version, and both sides have a way to agree on versions with a request that cannot fail to parse. But in the example above we simply *had* a connected socket to a broker. In reality the client starts with a hostname or two and nothing else: it does not know whether the listener wants TLS, whether it must log in, or which of the cluster's brokers actually holds the partition it wants to write.

> *"A client holds a bootstrap address and a fresh TCP socket. What bytes go first, where do TLS and authentication fit, and how does it discover which broker leads the partition it wants?"*

---

## Sources
- [Apache Kafka, "Protocol" guide](https://kafka.apache.org/protocol.html) — owns the wire protocol: framing, headers, types and versioning.
- [Kafka message schemas (`clients/src/main/resources/common/message`)](https://github.com/apache/kafka/tree/trunk/clients/src/main/resources/common/message) — owns the per-API request and response layouts.

**Verification note:** Split from `system-design/deep-applications/archive/kafka.md`. Claims are sourced inline and in [M18 §2 References](../m18-appendix/README.md#2-references); the limits of certainty are in [M18 §3 Notes on certainty](../m18-appendix/README.md#3-notes-on-certainty).
