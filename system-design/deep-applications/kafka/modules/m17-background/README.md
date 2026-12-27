# M17 · Background: versions, KIPs, who speaks what

> **Module question:** Which versions and KIPs shaped the wire, and who speaks what?
> **Domain spine:** `page-views` events (200,000 per second at peak) $\rightarrow$ a partitioned, replicated Kafka topic $\rightarrow$ consumer groups (feed builder, abuse detector, search indexer, log store, and later an ML team).

---

## Table of contents

- [1. The version family](#1-the-version-family)
- [2. The KIPs that shaped the wire](#2-the-kips-that-shaped-the-wire)
- [3. Who speaks what](#3-who-speaks-what)

---

## 1. The version family
- **0.x through 0.10**: message sets (magic 0, then magic 1 with timestamps in 0.10). `ApiVersions` did not exist before 0.10.0.0 — "broker versions older than 0.10.0.0 do not support this API and will either ignore the request or close connection in response to the request."
- **0.11 (KIP-98, KIP-101)**: record batch v2 (magic 2) with CRC-32C, producer ids and sequences (idempotence), transactions with control batches, `SaslAuthenticate` (key 36). This is the single biggest change to the wire in Kafka's history.
- **1.0 / 2.0**: leader epochs (`Metadata` v7), `InitProducerId` (22), fetch sessions (KIP-227, `Fetch` v7), flexible versions (KIP-482, starting 2.4 across a spread of APIs), `ApiVersions` v3 with client software name.
- **2.4 (KIP-482, KIP-511)**: tagged fields and compact encodings become the default for new versions; `ApiVersions` v3; `UNSUPPORTED_VERSION` on `ApiVersions` answered with a v0 body.
- **3.x**: topic ids (KIP-516: `Fetch` v13, `Produce` v13), `DescribeCluster` (KIP-700), `DescribeTopicPartitions` (75), `ConsumerGroupHeartbeat` (68) and `ConsumerGroupDescribe` (69) for KIP-848, `SaslHandshake` frozen at v1.
- **3.9**: the **last bridge release** for ZooKeeper→KRaft migration. "The last bridge release is Kafka 3.9."
- **4.0**: ZooKeeper removed; **old API versions removed** (`Produce` 0–2, `Fetch` 0–3, `ListOffsets` 0, `CreateTopics` 0–1, `DeleteTopics` 0, `OffsetCommit` 0–1, `OffsetFetch` 0, `DescribeConfigs` 0); KIP-848 consumer protocol GA; KIP-890 transactions server-side defense; share groups (KIP-932); `kraft.version=1` dynamic quorum (4.1).
- **trunk (5.0 development)**: request **header v3** (KIP-1313) with a tagged `clientInstanceId`; a **new protocol guide layout** at `kafka.apache.org/<ver>/...` with `{ }` for structs and `( )` for compact arrays, and `NULLABLE_RECORDS`/`COMPACT_NULLABLE_RECORDS` replacing `RECORDS`.

## 2. The KIPs that shaped the wire
| KIP | What it changed on the wire |
|---|---|
| KIP-35 | `ApiVersions` (key 18) and version negotiation |
| KIP-74 | `Fetch` `max_bytes` semantics: never split a batch, may exceed the limit |
| KIP-98 | Transactions and the idempotent producer: `InitProducerId`, `AddPartitionsToTxn`, `EndTxn`, `WriteTxnMarkers`, `TxnOffsetCommit`, `isTransactional`, `isControlBatch` |
| KIP-101 | Record batch v2 (magic 2), CRC-32C, producer id/epoch/base sequence, record headers |
| KIP-110 | zstd compression (`Produce` v7, `Fetch` v10) |
| KIP-227 | Fetch sessions: `session_id`, `session_epoch`, `forgotten_topics_data` |
| KIP-320 | Leader epoch: `current_leader_epoch`, `FENCED_LEADER_EPOCH`, `UNKNOWN_LEADER_EPOCH` |
| KIP-345 | Static membership: `group_instance_id` |
| KIP-360 | `InitProducerId` with `producerId`/`producerEpoch` to resume after fencing |
| KIP-405 | Tiered storage: `ListOffsets` `-4`, `FetchSnapshot`, `OFFSET_MOVED_TO_TIERED_STORAGE` |
| KIP-429 | Cooperative sticky assignor (client-side; changes the assignment bytes) |
| KIP-467 | `Produce` response `RecordErrors` and `ErrorMessage` (`Produce` v8) |
| KIP-482 | Flexible versions: compact encodings and tagged fields |
| KIP-500 | KRaft: the Raft metadata log replacing ZooKeeper |
| KIP-511 | `ApiVersions` v3 with client name/version; the v0-header rule and the `UNSUPPORTED_VERSION` body |
| KIP-516 | Topic ids: `topic_id` at `Produce` v13, `Fetch` v13, `Metadata` v10+, `DeleteTopics` v6 |
| KIP-518 / KIP-848 | `ListGroups` state filter; the new consumer group protocol |
| KIP-559 | `JoinGroup`/`SyncGroup` echo the protocol type and name |
| KIP-584 | Cluster features: `SupportedFeatures`/`FinalizedFeatures` tagged fields, `UpdateFeatures` (57) |
| KIP-699 | `FindCoordinator` batching (`CoordinatorKeys`, `Coordinators[]`) |
| KIP-700 | `DescribeCluster` (60) |
| KIP-734 | `ListOffsets` `-3` (max timestamp) |
| KIP-794 | Sticky partitioning for keyless records |
| KIP-800 | `Reason` on `JoinGroup` and `LeaveGroup` |
| KIP-853 | `controller.quorum.bootstrap.servers`, `AddRaftVoter`/`RemoveRaftVoter`, `ReplicaDirectoryId` |
| KIP-890 | Transactions server-side defense; `TRANSACTION_ABORTABLE` (120) |
| KIP-903 | `Fetch` v15 `ReplicaState` (tag 1) |
| KIP-932 | Share groups (`ShareGroupHeartbeat`, `ShareFetch`, `ShareAcknowledge`) |
| KIP-951 | `NodeEndpoints` and `current_leader` in produce/fetch responses |
| KIP-966 | Eligible leader replicas (`INELIGIBLE_REPLICA`, `ELIGIBLE_LEADERS_NOT_AVAILABLE`) |
| KIP-1005 / KIP-1023 / KIP-1075 | `ListOffsets` `-5`, `-6`, and async remote list offsets (`TimeoutMs`) |
| KIP-1242 | `ApiVersions` v5: `ClusterId`/`NodeId` checking, `REBOOTSTRAP_REQUIRED` |
| KIP-1313 | Request header v3 (trunk only) |
| KIP-1368 | `ApiVersions` v6: client framework fields (tagged) |

## 3. Who speaks what
- **Every official client** speaks this protocol: the Java client, `librdkafka` (C/C++ and the basis of the Python `confluent-kafka`, Go `confluent-kafka-go`, .NET and Node bindings), `sarama` and `kgo` in Go, `kafka-python`, `franz-go`, `rust-rdkafka`. They differ in which versions they support, not in the wire.
- **The broker is the reference implementation** and the source of the message JSONs; every other implementation is checked against it.
- **Brokers and controllers speak it to each other** with the internal keys of [M4 §1 The vocabulary is finite](../m4-api-keys/README.md#1-the-vocabulary-is-finite--discovering-the-api-set), and a **follower's `Fetch` is a client `Fetch`**.
- **Kafka Connect, Kafka Streams and ksqlDB add nothing to the wire** — they are clients that create and consume internal topics.
- **A message broker that is not Kafka does not speak this protocol**, and nothing about it is standardised by an external body: there is no ISO or RFC number for the Kafka protocol, and the only normative document is Apache Kafka's own protocol guide, generated from the source. Contrast AMQP, which has both a spec and an ISO number (ISO/IEC 19464 for AMQP 1.0).

---

## Sources
- [Apache Kafka, "Protocol" guide](https://kafka.apache.org/protocol.html) — owns the wire protocol: framing, headers, types and versioning.
- [Kafka message schemas (`clients/src/main/resources/common/message`)](https://github.com/apache/kafka/tree/trunk/clients/src/main/resources/common/message) — owns the per-API request and response layouts.

**Verification note:** Split from `system-design/deep-applications/archive/kafka.md`. Claims are sourced inline and in [M18 §2 References](../m18-appendix/README.md#2-references); the limits of certainty are in [M18 §3 Notes on certainty](../m18-appendix/README.md#3-notes-on-certainty).
