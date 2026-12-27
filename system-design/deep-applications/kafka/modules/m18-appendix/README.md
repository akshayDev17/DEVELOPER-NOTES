# M18 · Appendix

> **Module question:** Where are the naming conventions, the vocabulary, the references and the limits of certainty?
> **Domain spine:** `page-views` events (200,000 per second at peak) $\rightarrow$ a partitioned, replicated Kafka topic $\rightarrow$ consumer groups (feed builder, abuse detector, search indexer, log store, and later an ML team).

---

## Table of contents

- [1. Naming conventions and vocabulary](#1-naming-conventions-and-vocabulary)
- [2. References](#2-references)
- [3. Notes on certainty](#3-notes-on-certainty)

---

## 1. Naming conventions and vocabulary
These two tables came from the pre-rewrite overview. They are lookup material, not part of the derivation: the first maps every wire field name to the plain variable name used in this document's prose and in [M13 Implementation walkthrough](../m13-implementation/README.md)'s code; the second is a one-line glossary.

### Pseudocode naming conventions

Every snippet uses long, descriptive variable names instead of protocol abbreviations. The mapping is:

| Wire field name in the schema | Variable name used in this doc's code |
|---|---|
| `api_key`, `request_api_key` | `requestApiKey` |
| `api_version`, `request_api_version` | `requestApiVersion` |
| `correlation_id` | `correlationId` |
| `client_id` | `clientId` |
| `message_size`, `size` | `requestSizeBytes` (or `responseSizeBytes`) |
| `node_id`, broker id | `brokerId` |
| `host` | `brokerHostName` |
| `port` | `brokerPort` |
| `rack` | `rackId` |
| `cluster_id` | `clusterId` |
| `controller_id` | `controllerId` |
| `topic`, `name` | `topicName` |
| `topic_id` | `topicId` |
| `partition`, `index`, `partition_index` | `partitionIndex` |
| `leader`, `leader_id` | `leaderId` |
| `leader_epoch` | `leaderEpoch` |
| `current_leader_epoch` | `currentLeaderEpoch` |
| `replica_nodes`, `replicas` | `replicaBrokerIds` |
| `isr_nodes`, `isr` | `inSyncReplicaIds` |
| `offline_replicas` | `offlineReplicaIds` |
| `records` | `recordBatchBytes` |
| `base_offset` | `baseOffset` |
| `log_append_time_ms` | `logAppendTimeMilliseconds` |
| `log_start_offset` | `logStartOffset` |
| `high_watermark` | `highWatermark` |
| `last_stable_offset` | `lastStableOffset` |
| `aborted_transactions` | `abortedTransactionList` |
| `producer_id` | `producerId` |
| `producer_epoch` | `producerEpoch` |
| `base_sequence` | `baseSequence` |
| `transactional_id` | `transactionalId` |
| `acks` | `acksMode` |
| `timeout_ms` | `requestTimeoutMilliseconds` |
| `max_wait_ms` | `maxWaitMilliseconds` |
| `min_bytes` | `minBytesToWaitFor` |
| `max_bytes` | `maxResponseBytes` |
| `isolation_level` | `isolationLevel` |
| `session_id` | `fetchSessionId` |
| `session_epoch` | `fetchSessionEpoch` |
| `fetch_offset` | `fetchOffset` |
| `partition_max_bytes` | `partitionMaxBytes` |
| `last_fetched_epoch` | `lastFetchedEpoch` |
| `forgotten_topics_data` | `forgottenTopicPartitions` |
| `rack_id` (Fetch) | `consumerRackId` |
| `group_id` | `consumerGroupId` |
| `group_instance_id` | `groupInstanceId` |
| `generation_id` | `generationId` |
| `generation_id_or_member_epoch` | `generationIdOrMemberEpoch` |
| `member_id` | `memberId` |
| `member_epoch` | `memberEpoch` |
| `protocol_type` | `groupProtocolType` |
| `protocols` | `protocolCandidates` |
| `protocol_name` | `chosenProtocolName` |
| `assignment` | `assignmentBytes` |
| `session_timeout_ms` | `sessionTimeoutMilliseconds` |
| `rebalance_timeout_ms` | `rebalanceTimeoutMilliseconds` |
| `coordinator` (`node_id`/`host`/`port`) | `coordinatorBrokerId`, `coordinatorHostName`, `coordinatorPort` |
| `key`, `key_type` | `coordinatorKey`, `coordinatorKeyType` |
| `committed_offset` | `committedOffset` |
| `committed_leader_epoch` | `committedLeaderEpoch` |
| `committed_metadata` | `committedMetadataBytes` |
| `retention_time_ms` | `offsetRetentionMilliseconds` |
| `require_stable` | `requireStableOffsetsFlag` |
| `throttle_time_ms` | `throttleTimeMilliseconds` |
| `error_code` | `errorCode` |
| `error_message` | `errorMessage` |
| `record_errors` | `recordErrorList` |
| `batch_index` | `failingBatchIndex` |
| `batch_index_error_message` | `failingBatchErrorMessage` |
| `mechanism` | `securityMechanism` |
| `auth_bytes` | `authenticationTokenBytes` |
| `session_lifetime_ms` | `reauthenticationSessionLifetimeMilliseconds` |
| `num_partitions` | `partitionCount` |
| `replication_factor` | `replicationFactorCount` |
| `assignments` (CreateTopics) | `manualReplicaAssignments` |
| `configs` | `topicConfigOverrides` |
| `validate_only` | `validateOnlyFlag` |
| `topic_names`, `topics` (DeleteTopics) | `topicNamesToDelete` |
| `resource_type` | `configResourceType` |
| `resource_name` | `configResourceName` |
| `configuration_keys` | `requestedConfigKeys` |
| `include_synonyms` | `includeSynonymsFlag` |
| `include_documentation` | `includeDocumentationFlag` |
| `include_cluster_authorized_operations` | `includeClusterAuthorizedOperationsFlag` |
| `include_topic_authorized_operations` | `includeTopicAuthorizedOperationsFlag` |
| `allow_auto_topic_creation` | `allowAutoTopicCreationFlag` |
| `timestamp` (ListOffsets) | `targetTimestamp` |
| `offset` (ListOffsets response) | `resolvedOffset` |

**Record batch fields** get their own mapping, in [M7 The record batch](../m7-record-batch/README.md).

**Where a schema field name is not self-explanatory, it is decoded in plain words the first time it appears** — e.g. "`leader_epoch` — a counter that the controller increments each time a partition's leader changes, so that a request naming an old leader can be fenced".

**Validity note.** Kafka's wire protocol is documented as *generated output*: the tables on `kafka.apache.org/protocol.html` are generated from the same JSON schemas the Java implementation is generated from, so they cannot drift from the code. Where a version range differs between the docs for released versions and the source on `trunk`, this document says which one it read.

### Vocabulary, wire name → plain code name

| Term | Wire name(s) | Plain name in this doc | Meaning in one sentence |
|---|---|---|---|
| Broker | `node_id`, `broker_id` | `brokerId` | One Kafka server process holding some replicas; identified by an integer. |
| Cluster | `cluster_id` | `clusterId` | A cluster-wide identifier, a 22-character URL-safe base64 string. |
| Topic | `name` | `topicName` | A named stream of events, split into partitions. |
| Topic id | `topic_id` | `topicId` | A 16-byte UUID minted when the topic is created; newer API versions address topics by this instead of by name. |
| Partition | `partition`, `index` | `partitionIndex` | One ordered log; the unit of ordering, retention and replication. |
| Offset | `base_offset`, `fetch_offset` | `baseOffset`, `fetchOffset` | A 64-bit monotonically increasing position in a partition's log. |
| Record | — | `record` | A key, a value, a timestamp, and headers. |
| Record batch | `records` | `recordBatchBytes` | The container a record batch travels in; the unit of compression and of the broker's append. |
| Leader | `leader_id` | `leaderId` | The one replica that accepts writes for a partition. |
| Follower | `replica_nodes` | `replicaBrokerIds` | A replica that copies the leader's log by fetching from it. |
| ISR | `isr_nodes` | `inSyncReplicaIds` | The replicas caught up to the leader; only these are eligible to become leader. |
| Leader epoch | `leader_epoch` | `leaderEpoch` | A counter incremented on every leadership change, used to fence stale requests. |
| High watermark | `high_watermark` | `highWatermark` | The offset below which every ISR replica has the record — the boundary of what consumers may read. |
| Log start offset | `log_start_offset` | `logStartOffset` | The lowest offset still in the log; everything below has been deleted by retention. |
| Last stable offset | `last_stable_offset` | `lastStableOffset` | The highest offset below which every transaction has been committed or aborted; the read boundary for `read_committed`. |
| Producer id | `producer_id` | `producerId` | A broker-assigned id that makes retries deduplicable. |
| Producer epoch | `producer_epoch` | `producerEpoch` | A counter fenced per producer id, so a restarted producer invalidates the old one. |
| Base sequence | `base_sequence` | `baseSequence` | The sequence number of the first record in a batch, for deduplication. |
| acks | `acks` | `acksMode` | How many replicas must have the record before the produce is acknowledged: 0, 1, or -1/all. |
| Transactional id | `transactional_id` | `transactionalId` | The user-chosen name that makes a producer's transactions recoverable across restarts. |
| Consumer group | `group_id` | `consumerGroupId` | The name under which a set of consumers share the partitions of their subscribed topics, and under which offsets are committed. |
| Group coordinator | `coordinator` | `coordinatorBrokerId` | The broker that owns a group's state and its offsets. |
| Generation | `generation_id` | `generationId` | A counter incremented on each rebalance of a classic group; stale members are rejected. |
| Member id | `member_id` | `memberId` | An identifier the coordinator assigns to one consumer in a group. |
| Member epoch | `member_epoch` | `memberEpoch` | The generation-counter's equivalent in the new (KIP-848) consumer group protocol, chosen by the consumer. |
| Fetch session | `session_id`, `session_epoch` | `fetchSessionId`, `fetchSessionEpoch` | A server-side cache of the set of partitions a consumer is fetching, so incremental fetches can name only what changed. |
| Throttle time | `throttle_time_ms` | `throttleTimeMilliseconds` | How long the broker is asking the client to back off, in milliseconds. |
| Flexible version | — | — | A message version that uses compact encodings and carries a tagged-fields buffer at the end of every struct. |
| Tagged field | `_tagged_fields` | `taggedFieldList` | An optional, tag-numbered field that a receiver may ignore. |
| Controller | `controller_id` | `controllerId` | The one broker (in a KRaft cluster, the active controller) that maintains cluster metadata. |
| KRaft | — | — | Kafka's own Raft implementation for the metadata log, replacing ZooKeeper. |
| Raft voter | — | `controllerVoterId` | One member of the controller quorum. |

## 2. References
Primary sources actually fetched and used while writing this document. Where a claim rests on a specific paragraph or field, the section above says which.

**The protocol guide and its generated pages**

- Apache Kafka, "Protocol" guide (landing page; the per-release copy is what is generated): <https://kafka.apache.org/protocol.html>
- Generated message schemas, headers and per-version field tables (Kafka 3.9): <https://kafka.apache.org/39/generated/protocol_messages.html>
- Generated message schemas (Kafka 4.4, the shipped layout with `{ }` / `( )` grammars and `NULLABLE_RECORDS`): <https://kafka.apache.org/44/generated/protocol_messages.html>
- Generated API key table (Kafka 3.9): <https://kafka.apache.org/39/generated/protocol_api_keys.html>
- Generated API key table (Kafka 4.0 — shows the versions removed and the KRaft keys that stopped being public): <https://kafka.apache.org/40/generated/protocol_api_keys.html>
- Generated error code table (Kafka 3.9, the release whose page prints the complete list to 127): <https://kafka.apache.org/39/generated/protocol_errors.html>
- Generated primitive type table (Kafka 3.9): <https://kafka.apache.org/39/generated/protocol_types.html>
- The protocol guide's own source, fetched to read the prose that the generated HTML embeds (headers, negotiation, SASL sequence, member-id recommendation): <https://raw.githubusercontent.com/apache/kafka/trunk/docs/design/protocol.md>

**Record format and the older message sets**

- "Message Format" (current, magic 2, records, headers, control batches): <https://raw.githubusercontent.com/apache/kafka/trunk/docs/implementation/message-format.md>
- "Message Format" as rendered (Kafka 4.3): <https://kafka.apache.org/43/implementation/message-format/>
- "Implementation" (Kafka 2.8), for the **legacy message set** v0/v1 grammar and the statement that its CRC is CRC32 and not CRC-32C: <https://raw.githubusercontent.com/apache/kafka/2.8/docs/implementation.html>
- "Messages": <https://raw.githubusercontent.com/apache/kafka/trunk/docs/implementation/messages.md>

**Design and implementation pages**

- "Design" (persistence, producer, consumer, offsets, delivery semantics, transactions, replication, ISR, compaction, quotas): <https://raw.githubusercontent.com/apache/kafka/trunk/docs/design/design.md>
- "Distribution" (offset tracking, the group coordinator, `__consumer_offsets`): <https://raw.githubusercontent.com/apache/kafka/trunk/docs/implementation/distribution.md>
- "Consumer Rebalance Protocol" (KIP-848 timeline, classic→consumer conversion, assignor mapping): <https://raw.githubusercontent.com/apache/kafka/trunk/docs/operations/consumer-rebalance-protocol.md>
- "Transaction Protocol" (KIP-890, `transaction.version`): <https://raw.githubusercontent.com/apache/kafka/trunk/docs/operations/transaction-protocol.md>
- "KRaft" (roles, quorums, formatting, membership changes, debugging): <https://raw.githubusercontent.com/apache/kafka/trunk/docs/operations/kraft.md>

**Security**

- "Listener Configuration" (security protocol options, inter-broker and controller listeners): <https://raw.githubusercontent.com/apache/kafka/trunk/docs/security/listener-configuration.md>
- "Authentication using SASL" (the five mechanisms, JAAS, PLAIN/SCRAM/OAUTHBEARER configuration, delegation tokens): <https://raw.githubusercontent.com/apache/kafka/trunk/docs/security/authentication-using-sasl.md>

**Versioned message schemas — the authoritative per-API definitions**

All under `clients/src/main/resources/common/message/` on `trunk`. The ones read directly for this document:

- `ProduceRequest.json`, `FetchRequest.json`, `FetchResponse.json`, `MetadataRequest.json`, `MetadataResponse.json`
- `ListOffsetsRequest.json`, `ListOffsetsResponse.json`
- `JoinGroupRequest.json`, `JoinGroupResponse.json`, `SyncGroupRequest.json`, `SyncGroupResponse.json`
- `HeartbeatRequest.json`, `LeaveGroupRequest.json`
- `OffsetCommitRequest.json`, `OffsetCommitResponse.json`, `OffsetFetchRequest.json`, `OffsetFetchResponse.json`
- `FindCoordinatorRequest.json`, `FindCoordinatorResponse.json`
- `ApiVersionsRequest.json`, `ApiVersionsResponse.json`
- `SaslHandshakeRequest.json`, `SaslAuthenticateRequest.json`, `SaslAuthenticateResponse.json`
- `InitProducerIdRequest.json`, `EndTxnRequest.json`, `AddPartitionsToTxnRequest.json`
- `CreateTopicsRequest.json`, `DeleteTopicsRequest.json`, `DescribeConfigsRequest.json`, `DescribeGroupsRequest.json`, `ListGroupsRequest.json`, `DeleteGroupsRequest.json`
- `ConsumerGroupHeartbeatRequest.json`, `DescribeTopicPartitionsRequest.json`

Base URL pattern, e.g.: <https://raw.githubusercontent.com/apache/kafka/trunk/clients/src/main/resources/common/message/ProduceRequest.json> — the directory listing is <https://github.com/apache/kafka/tree/trunk/clients/src/main/resources/common/message>

**Source code read for behaviour the docs do not state**

- `clients/src/main/java/org/apache/kafka/common/requests/RequestContext.java` — the unsupported-version handling, the `ApiVersions` fallback version, `responseHeader()`:
  <https://raw.githubusercontent.com/apache/kafka/trunk/clients/src/main/java/org/apache/kafka/common/requests/RequestContext.java>
- `clients/src/main/java/org/apache/kafka/common/requests/RequestHeader.java` — the tolerant header parse, the null-client-id normalisation, header v3's tagged `clientInstanceId`:
  <https://raw.githubusercontent.com/apache/kafka/trunk/clients/src/main/java/org/apache/kafka/common/requests/RequestHeader.java>
- `clients/src/main/java/org/apache/kafka/common/requests/ListOffsetsRequest.java` — the six magic timestamps and `CONSUMER_REPLICA_ID = -1`:
  <https://raw.githubusercontent.com/apache/kafka/trunk/clients/src/main/java/org/apache/kafka/common/requests/ListOffsetsRequest.java>
- `clients/src/main/java/org/apache/kafka/clients/producer/internals/BuiltInPartitioner.java` — `partitionForKey` = `toPositive(murmur2(key)) % partitions`, and adaptive sticky partitioning:
  <https://raw.githubusercontent.com/apache/kafka/trunk/clients/src/main/java/org/apache/kafka/clients/producer/internals/BuiltInPartitioner.java>
- `clients/src/main/java/org/apache/kafka/clients/producer/ProducerConfig.java` — the defaults quoted in [M8 §6 The knobs](../m8-producing/README.md#6-the-knobs--durability-retries-ordering-and-timeouts) (`acks=all`, `enable.idempotence=true`, `linger.ms=5`, `max.in.flight=5`, `delivery.timeout.ms=120000`) and the idempotence validation messages:
  <https://raw.githubusercontent.com/apache/kafka/trunk/clients/src/main/java/org/apache/kafka/clients/producer/ProducerConfig.java>
- `group-coordinator/src/main/java/org/apache/kafka/coordinator/group/classic/ClassicGroupState.java` — the five group states, their contracts and their valid-previous-state sets:
  <https://raw.githubusercontent.com/apache/kafka/trunk/group-coordinator/src/main/java/org/apache/kafka/coordinator/group/classic/ClassicGroupState.java>
- `group-coordinator/src/main/java/org/apache/kafka/coordinator/group/Group.java` — the group *types* (`consumer`, `classic`, `share`, `streams`) behind `ListGroups` v5's type filter:
  <https://raw.githubusercontent.com/apache/kafka/trunk/group-coordinator/src/main/java/org/apache/kafka/coordinator/group/Group.java>
- `config/server.properties` — the sample KRaft configuration, the default PLAINTEXT listener on 9092, the CONTROLLER listener on 9093, `socket.request.max.bytes=104857600`, segment and retention defaults:
  <https://raw.githubusercontent.com/apache/kafka/trunk/config/server.properties>

**KIPs referenced**

Each KIP below is cited in [M17 §2 The KIPs that shaped the wire](../m17-background/README.md#2-the-kips-that-shaped-the-wire) for the wire element it introduced. The two read in full while writing this pass were:

- KIP-482, "The Kafka Protocol should Support Optional Tagged Fields": <https://cwiki.apache.org/confluence/spaces/flyingpdf/pdfpageexport.action?pageId=125308998>
- KIP-511, "Collect and Expose Client's Name and Version in the Brokers" (the `ApiVersions` v0-header rule and the `UNSUPPORTED_VERSION` body), cited through the protocol guide and the schema comments rather than fetched as a page.

The others (KIP-35, 74, 98, 101, 110, 227, 320, 345, 360, 405, 429, 467, 500, 516, 518, 559, 584, 699, 700, 734, 794, 800, 848, 853, 890, 903, 932, 951, 966, 1005, 1023, 1075, 1242, 1313, 1368) are cited through the **schema comments and generated timestamp** in the Kafka source, which name the KIP at the exact version it landed. That is a stronger citation than the wiki page for a wire-layout claim.

**Configuration and pattern references cited in [M16 Practical patterns](../m16-patterns/README.md)**

- Apache Kafka documentation — Configuration (defaults used above: `log.retention.hours`, `auto.offset.reset`, `enable.auto.commit`, `auto.create.topics.enable`, `max.poll.interval.ms`, `message.max.bytes`, `min.insync.replicas`): <https://kafka.apache.org/documentation/#configuration>
- Apache Kafka documentation — Design (log compaction, replication, producer/consumer semantics): <https://kafka.apache.org/documentation/#design>
- KIP-932, "Queues for Kafka" (share groups, queue-style per-record acknowledgement): <https://cwiki.apache.org/confluence/display/KAFKA/KIP-932:+Queues+for+Kafka>
- Kafka Connect error handling / dead-letter queues: <https://kafka.apache.org/documentation/#connect>
- Debezium (CDC connectors on Kafka Connect): <https://debezium.io/documentation/>

**Standards referenced (for [M10 §2 The other protocol](../m10-kafka-or-a-queue/README.md#2-the-other-protocol--kafka-against-amqp-side-by-side)'s AMQP column)**

- AMQP 0-9-1 specification and RabbitMQ's errata, as documented in this repository's `system-design/deep-applications/archive/amqp.md`
- IETF RFC 4616 (SASL PLAIN), RFC 5802 (SCRAM), RFC 7628 (OAUTHBEARER) — the three SASL mechanisms whose token formats a Kafka SASL implementation must speak
- ISO/IEC 19464:2014 (AMQP 1.0), for the contrast that Kafka's protocol has no external standard

## 3. Notes on certainty
- **Every byte sample in [M13 §5 A produce trace, with annotated bytes](../m13-implementation/README.md#5-a-produce-trace-with-annotated-bytes), [M13 §6 A consume trace, with the group handshake](../m13-implementation/README.md#6-a-consume-trace-with-the-group-handshake) and [M13 §11 Annotated byte samples](../m13-implementation/README.md#11-annotated-byte-samples) was generated, not hand-written.** An independent encoder for the Kafka types (fixed-width, zig-zag varint, both string conventions, both array conventions, tag buffers, the record and the record batch) produced them from the field lists in [M3 Encoding](../m3-encoding/README.md), [M4 API keys](../m4-api-keys/README.md), [M8 Producing](../m8-producing/README.md) and [M9 Consuming](../m9-consuming/README.md), and the batch CRC was computed with a CRC-32C implementation first validated against the standard check value `0xE3069283`. The values are illustrative; the encodings are exact.
- **`batchLength` and the byte offsets in [M7 §2 Make the batch the unit](../m7-record-batch/README.md#2-make-the-batch-the-unit--the-record-batch-header-byte-by-byte) are derived, not quoted.** The specification states `batchLength + 12` for the total; the per-field offsets (`crc` at 21, `records` at 61) follow from the field sizes and were confirmed against the generated sample. A future release that adds a batch-header field would change them — check the `RecordBatch` grammar, not this table, if it does. <span style="color:red">**Error:** `crc` is at offset 17, not 21 (21 is where the CRC coverage starts). `records` at 61 is correct. Fix: `crc` at 17, `records` at 61.</span>
- **Where the protocol guide and the source disagree, the source is authoritative and the doc says so.** The clearest case is the header-version table: the guide's generated tables give a `request header version` / `response header version` per message version, while the *rule* (`ApiVersionsResponse` always uses v0) lives in a Java comment in the message JSON. [M2 §5 The answer's header](../m2-framing/README.md#5-the-answers-header--response-header-versions-and-the-apiversions-trap) and [M14 §1 Where the documentation is easy to misread](../m14-errata/README.md#1-where-the-documentation-is-easy-to-misread) call that out.
- **The header tables changed between releases.** The 3.9 and 4.0 protocol guides show Request Header v0, v1 and v2; the 4.4 guide shows only v1 and v2 because the APIs that used v0 (and those that would have used it for responses) were removed. Trunk adds a v3 that no released guide documents. [M2 §4 The header evolves too](../m2-framing/README.md#4-the-header-evolves-too--request-header-versions) dates all of this.
- **API version ranges are the ones on `trunk` at the time of writing**, with the released-document differences noted where they matter (for example `ProduceRequest` is `"3-14"` on trunk; a 3.9 broker supports 0–13). Always read the range from the broker's `ApiVersions` response rather than from this document.
- **The 9092/9093/9094/9095 port mapping is a convention, not a Kafka default.** Kafka's own sample KRaft configuration puts **CONTROLLER** on 9093, not SSL. The only port Kafka's documentation calls a default is 9092 for the PLAINTEXT broker listener. [M5 §1 The very first bytes](../m5-conversation/README.md#1-the-very-first-bytes--no-protocol-header-ports-and-listeners) states the sources for both.
- **The error table in [M11 §5 The error code table](../m11-administration/README.md#5-the-error-code-table) is the 3.9 table verbatim**, including the codes above 97 that the task brief did not list (98–127) and the `Retriable` column the brief did not mention. Codes 1–97 in that table match the brief's list exactly; the brief's list omitted 98+, which exist. Nothing in the table was inferred or guessed.
- **The API key registry's "not public" markings are inferred from the difference between the 3.9 and 4.0 generated key tables plus the `apiKey` field of the message JSONs.** The protocol guide does not publish a list of internal APIs; the `leader`/`broker`-internal keys were identified as "present in the 3.9 table but absent in 4.0" or "absent from both tables but present in the source". [M4 §1 The vocabulary is finite](../m4-api-keys/README.md#1-the-vocabulary-is-finite--discovering-the-api-set) marks each with † or ‡ so the basis is visible.
- **`RecordBatch.NUM_BATCHES_RETAINED_PER_PRODUCER` (5) is quoted from `ProducerConfig.java`'s use of it**, which is where the `max.in.flight.requests.per.connection <= 5` rule comes from. The constant itself was not read; its value 5 follows from the error message the code produces.
- **KRaft's Raft message details ([M6 §9 Who decides leaders](../m6-log-model/README.md#9-who-decides-leaders--kraft-the-metadata-log), [M15 §1 KRaft in depth](../m15-todo/README.md#1-kraft-in-depth--todo)) are deliberately left at the level of "which keys exist and what they are for".** This pass did not read the KRaft Raft implementation, and no field-level claim is made about `Vote`, `BeginQuorumEpoch`, or the snapshot messages beyond their names, keys and purposes as the protocol guide presents them.
- **The AMQP column of [M10 §2 The other protocol](../m10-kafka-or-a-queue/README.md#2-the-other-protocol--kafka-against-amqp-side-by-side) comes from this repository's `system-design/deep-applications/archive/amqp.md`**, which is itself sourced to the 0-9-1 specification and RabbitMQ's documentation. It was not re-verified against those sources for this pass, so treat [M10 §2 The other protocol](../m10-kafka-or-a-queue/README.md#2-the-other-protocol--kafka-against-amqp-side-by-side)'s right-hand column as a pointer rather than a fresh citation.
- **The KIP list in [M17 §2 The KIPs that shaped the wire](../m17-background/README.md#2-the-kips-that-shaped-the-wire) is the set of KIPs named in the message-schema comments of the APIs this document covers**, plus the two that were read in full. It is not a complete history of Kafka's protocol changes: there are KIPs that changed broker behaviour without changing a schema, and those are not listed.
- **The connection teardown on an unsupported non-`ApiVersions` request ([M13 §10 Minimal broker loop](../m13-implementation/README.md#10-minimal-broker-loop), [M14 §3 `ApiVersions` and the version check, exactly](../m14-errata/README.md#3-apiversions-and-the-version-check-exactly)) is stated at the level of observed behaviour, not from the socket-teardown code.** `RequestContext.parseRequest` deciding to *throw* is verified from the source; the exact place that turns that throw into a closed socket was not read. What is certain is that no error response is produced — there is no safe layout to write — and every client treats it as a lost connection.
- **`ApiVersions`' unsupported-version answer leaves the connection open.** The protocol guide's "It is then up to the client to retry, making another `ApiVersionsRequest` using the highest version supported by the client and broker" is the basis for that; the retry is assumed to be on the same socket, which is what a client that has just been told the supported range would naturally do.

---

## Sources
- The full reference list is section 2 above.

**Verification note:** Split from `system-design/deep-applications/archive/kafka.md`. Claims are sourced inline and in [M18 §2 References](#2-references); the limits of certainty are in [M18 §3 Notes on certainty](#3-notes-on-certainty). Errors already found in this module are marked in red where they occur.
