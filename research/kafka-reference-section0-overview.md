# Reference archive — §0 (the problem, decomposition, naming conventions, vocabulary), pre-derivation version

This is the full, previously-written content of §0 (the problem, decomposition, naming conventions, vocabulary) in `kafka.md`, saved here for reference before that chapter was rebuilt using the same first-principles derivation method used in `amqp.md` (Origins → one question per section → each section's last question opens the next).

All facts here remain accurate and sourced from the Kafka protocol guide, the message schemas, the design docs and the KIPs. They are re-derived in the main document rather than stated directly, so the reasoning is visible. Section numbers and cross-references below are the **old** numbering.

---

## 0. The problem, and how this document solves it in order

### 0.1 What we are trying to do

- A **producer** has a record — an opaque key, an opaque value, and a few headers — and wants it **appended to a named, ordered log**.
- The log is one **partition** of one **topic**. It is a sequence of records, each at a **monotonic 64-bit position** called its **offset**.
- A **consumer** wants to read the log from some offset forward, and to be able to say "I have processed everything up to offset N" so that it can resume there after a restart.
- What must be true for the problem to count as solved:
  - the record arrives **intact** — the same key, value and header bytes, in the same order;
  - it lands at a **known position** (the broker tells the producer the offset it was given);
  - the record **survives** the death of any one broker (it is on more than one disk before anyone is told it is safe);
  - the consumer reads records **in offset order** within a partition, and knows where to resume;
  - both sides are talking over TCP, and either can die at any moment.

The rest of the document is the chain of sub-problems this forces, in the order you hit them.

### 0.2 What Kafka is, and what "the Kafka protocol" is

- **Apache Kafka** is a distributed event-streaming platform: a cluster of **brokers**, each holding some **partitions**, coordinated so that every partition has one **leader** replica receiving the writes and zero or more **follower** replicas copying them.
- A **topic** is a named event stream; it is split into a fixed number of **partitions**; each partition is an **append-only, ordered log** with one logical **leader** per partition. Ordering is guaranteed **within a partition only** — never across partitions of a topic.
- **The Kafka protocol** is the binary TCP protocol spoken between **clients and brokers**. Every interaction is a **request** message with a matching **response**. The protocol guide documents, for each API, its numeric key, its versioned request and response schemas, and the header versions each message version uses. That is <https://kafka.apache.org/protocol.html>.
- The protocol is **not** a log format alone and **not** an API on top of HTTP. There is no handshake on connect, no framing negotiation, no HTTP, no protobuf. It is a length-prefixed binary protocol whose messages are defined by versioned schemas and whose *records* travel in a shared binary format that the producer, the broker and the consumer all understand — so the broker can hand a batch to a consumer without decoding and re-encoding it.
- **Broker-to-broker replication uses the same protocol.** A follower is literally a consumer: it sends `Fetch` requests to the leader, with a `replica_id` field that says "I am broker 7, not a client". That single field is the difference between a client fetch and a replication fetch.
- **KRaft is the metadata layer, not the client protocol.** In a KRaft cluster the metadata — topics, partitions, ISRs, leaders, configs, quotas, SCRAM credentials — lives in a Raft-replicated log called `__cluster_metadata`, written by a quorum of **controllers**. Brokers and controllers talk to each other over the Kafka protocol too (that is what `Vote`, `BeginQuorumEpoch`, `FetchSnapshot`, `BrokerRegistration`, `AlterPartition` and friends are), and brokers **forward** controller-bound admin requests. But the protocol *to a broker from a client* is Kafka's own request/response protocol, unchanged. ZooKeeper was never on the client wire either; it was the brokers' metadata store, and it was removed in Kafka 4.0.
- **What is not the protocol.** **Kafka Streams**, **Kafka Connect** and **ksqlDB** are libraries and applications that use the protocol; they add their own internal topics (`__transaction_state` bookkeeping, Connect's offset and config topics, Streams' changelog and repartition topics) but they add nothing to the wire. **Exactly-once processing** in Streams is built from the transactional producer plus `read_committed`, both of which are protocol features described in §7 and §8.
- **How it differs from AMQP, in one breath** — that is, the other protocol in this repository's notes. AMQP 0-9-1 is a *broker-routed message queue* protocol: publish to an exchange, bind queues, push to a consumer, acknowledge deliveries. Kafka is a *replicated log* protocol: the producer names a partition and asks for an append; the consumer names an offset and asks for a read; there are no exchanges, no bindings, and no per-message acknowledgement — the consumer's position is a single number per partition. §12 compares the two row by row.

### 0.3 The decomposition — sub-problem → chapter

| # | The sub-problem you hit | Solved in |
|---|---|---|
| 1 | TCP is a byte stream with no messages in it — where does one request begin and end, and how do I know which API it is? | §1 Framing |
| 2 | How do I write a string, a number, a varint, an array, a tag buffer? And why are there two string types? | §2 Encoding |
| 3 | How do I name *which* operation this is, and which version of its schema? | §3 API keys |
| 4 | How do I start a conversation with an unknown broker — versions, security, and *where is the data*? | §4 Conversation |
| 5 | What is the thing I am writing to? Partitions, replicas, ISRs, epochs, watermarks | §5 The log model |
| 6 | What are the actual bytes of "a record"? | §6 Record batches |
| 7 | How do I append, and how do I know it is durable? | §7 Producing |
| 8 | How do I read, and how do a group of readers share the partitions? | §8 Consuming |
| 9 | Topics, configs, groups, quotas — and the error codes every one of those returns | §9 Administration |
| 10 | Who am I, and over what transport? | §10 Security |
| — | Assemble all of it into code | §11 Implementation walkthrough |
| — | Appendices: comparison with AMQP, errata, TODO, practical applications, background, sources | §§12–17 |

**How to use this document.** Read §0–§11 in order the first time — each chapter only calls on the earlier ones. After that, the API key registry (§3.1), the error table (§9.5) and the annotated byte samples (§11.11) are the lookup tools.

---

### 0.4 How to read this document

**Pseudocode conventions.** Every snippet uses long, descriptive variable names instead of protocol abbreviations. The mapping is:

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

**Record batch fields** get their own mapping, in §6.

**Where a schema field name is not self-explanatory, it is decoded in plain words the first time it appears** — e.g. "`leader_epoch` — a counter that the controller increments each time a partition's leader changes, so that a request naming an old leader can be fenced".

**Validity note.** Kafka's wire protocol is documented as *generated output*: the tables on `kafka.apache.org/protocol.html` are generated from the same JSON schemas the Java implementation is generated from, so they cannot drift from the code. Where a version range differs between the docs for released versions and the source on `trunk`, this document says which one it read.

---

### 0.5 Vocabulary, wire name → plain code name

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
