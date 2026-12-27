# M15 · TODO

> **Module question:** What is planned but not yet written?
> **Domain spine:** `page-views` events (200,000 per second at peak) $\rightarrow$ a partitioned, replicated Kafka topic $\rightarrow$ consumer groups (feed builder, abuse detector, search indexer, log store, and later an ML team).

---

## Table of contents

- [1. KRaft in depth — TODO](#1-kraft-in-depth--todo)
- [2. Replication internals — TODO](#2-replication-internals--todo)
- [3. Transactions in depth — TODO](#3-transactions-in-depth--todo)
- [4. Share groups and the new consumer protocol — TODO](#4-share-groups-and-the-new-consumer-protocol--todo)
- [5. Tiered storage — TODO](#5-tiered-storage--todo)
- [6. Operations and observability — TODO](#6-operations-and-observability--todo)
- [7. Other clients — TODO](#7-other-clients--todo)

---

> **Status: TODO — outline only, not written yet.** These are the Kafka topics that sit *outside* what [M2 Framing](../m2-framing/README.md)–[M13 Implementation walkthrough](../m13-implementation/README.md) cover, or that need more primary-source research than this pass gave them.

## 1. KRaft in depth — TODO
- [ ] the controller quorum's Raft: `Vote`, `BeginQuorumEpoch`, `EndQuorumEpoch` field by field
- [ ] `FetchSnapshot` and snapshot metadata; how a lagging voter catches up
- [ ] `__cluster_metadata` record types (`KRaftVersionRecord`, `VotersRecord`, the broker/topic/partition records)
- [ ] dynamic voter set: `AddRaftVoter` (80), `RemoveRaftVoter` (81), `kraft.version=1` (KIP-853)
- [ ] `DescribeQuorum` (55): what a client can learn, and the `kafka-metadata-quorum.sh` output
- [ ] controller forwarding: how `Envelope` (58) works and which APIs are forwardable

## 2. Replication internals — TODO
- [ ] the exact ISR shrink/grow rules and `replica.lag.time.max.ms`
- [ ] `OffsetForLeaderEpoch` (23) and the truncation protocol after a leader change
- [ ] `LeaderAndIsr` (4) / `UpdateMetadata` (6) / `StopReplica` (5) in 3.x, and `AlterPartition` (56) in 4.x
- [ ] high watermark checkpointing, leader-epoch checkpoint files, recovery on broker start
- [ ] follower-fetch throttling as a replication quota (`replication.quota.*`)
- [ ] eligible leader replicas (KIP-966) and `ELIGIBLE_LEADERS_NOT_AVAILABLE` (83)

## 3. Transactions in depth — TODO
- [ ] the transaction coordinator's `__transaction_state` record schema
- [ ] `WriteTxnMarkers` (27) field by field and the marker-appending path
- [ ] two-phase commit (KIP-939), `Enable2Pc`, `KeepPreparedTxn`
- [ ] the `transaction.version=2` server-side defense (KIP-890) in full
- [ ] what `TRANSACTION_ABORTABLE` (120) does to the abort-after-write intent, and the "abort intent" record

## 4. Share groups and the new consumer protocol — TODO
- [ ] `ShareGroupHeartbeat`, `ShareFetch`, `ShareAcknowledge` and the acquisition lock
- [ ] `ConsumerGroupHeartbeat` (68) field by field, including `SubscribedTopicRegex`
- [ ] server-side assignors: `uniform` and `range` in detail
- [ ] `ConsumerGroupDescribe` (69) and the `group.version` feature flag

## 5. Tiered storage — TODO
- [ ] `FetchSnapshot` (59), remote log metadata, and the six `ListOffsets` magic timestamps
- [ ] `OFFSET_MOVED_TO_TIERED_STORAGE` (109) and the `EARLIEST_LOCAL_TIMESTAMP` (-4) semantics
- [ ] local vs remote log start offset, and how a consumer learns which it got

## 6. Operations and observability — TODO
- [ ] quotas in practice: `AlterClientQuotas` (49), the muting behaviour, `THROTTLING_QUOTA_EXCEEDED`
- [ ] client telemetry: `GetTelemetrySubscriptions` (71), `PushTelemetry` (72) (KIP-714)
- [ ] `DescribeProducers` (61), `DescribeTransactions` (65), `ListTransactions` (66)
- [ ] `ListClientMetricsResources` (74), client metrics (KIP-714 part 2)
- [ ] ACLs: `DescribeAcls`/`CreateAcls`/`DeleteAcls` (29–31) and the resource-pattern model

## 7. Other clients — TODO
- [ ] librdkafka's version negotiation and its KAFKA-18659 workaround (see [M14 §3 `ApiVersions` and the version check, exactly](../m14-errata/README.md#3-apiversions-and-the-version-check-exactly) on `PRODUCE_API_VERSIONS_RESPONSE_MIN_VERSION`)
- [ ] the `Envelope`-forwarded requests from clients through brokers
- [ ] protocol differences in Kafka Streams' internal topics and the `streams` group type

---

## Sources
- [Apache Kafka, "Protocol" guide](https://kafka.apache.org/protocol.html) — owns the wire protocol: framing, headers, types and versioning.
- [Kafka message schemas (`clients/src/main/resources/common/message`)](https://github.com/apache/kafka/tree/trunk/clients/src/main/resources/common/message) — owns the per-API request and response layouts.

**Verification note:** Split from `system-design/deep-applications/archive/kafka.md`. Claims are sourced inline and in [M18 §2 References](../m18-appendix/README.md#2-references); the limits of certainty are in [M18 §3 Notes on certainty](../m18-appendix/README.md#3-notes-on-certainty).
