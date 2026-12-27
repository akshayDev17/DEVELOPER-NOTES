# M11 · The sub-problem: everything else a cluster needs — administration, quotas, and errors

> **Module question:** What else does a running cluster need: administration, quotas and error handling?
> **Domain spine:** `page-views` events (200,000 per second at peak) $\rightarrow$ a partitioned, replicated Kafka topic $\rightarrow$ consumer groups (feed builder, abuse detector, search indexer, log store, and later an ML team).

---

## Table of contents

- [1. `CreateTopics`, `DeleteTopics`, `CreatePartitions`, `DeleteRecords`](#1-createtopics-deletetopics-createpartitions-deleterecords)
- [2. `DescribeConfigs`, `AlterConfigs`, `IncrementalAlterConfigs`](#2-describeconfigs-alterconfigs-incrementalalterconfigs)
- [3. `DescribeCluster`, `DescribeTopicPartitions`, `ListGroups`, `DescribeGroups`, `DeleteGroups`](#3-describecluster-describetopicpartitions-listgroups-describegroups-deletegroups)
- [4. Throttling and quotas](#4-throttling-and-quotas)
- [5. The error code table](#5-the-error-code-table)

---

**The problem.** Partitions and offsets are not enough to run a cluster: topics must be created and deleted, configs read and changed, groups listed and cleaned up, and clients must be stopped from monopolising the broker. And every one of those APIs — plus every data API — reports failure with a **16-bit error code** that a client must map to an action.

**The solution in one line.** A handful of ordinary request/response pairs (`CreateTopics`, `DeleteTopics`, `CreatePartitions`, `DescribeConfigs`/`AlterConfigs`, `DescribeCluster`, `DescribeTopicPartitions`, `ListGroups`/`DescribeGroups`/`DeleteGroups`, `DeleteRecords`), a `throttle_time_ms` field in most responses that doubles as the quota signal, and one error table.

## 1. `CreateTopics`, `DeleteTopics`, `CreatePartitions`, `DeleteRecords`
**`CreateTopicsRequest` (key 19)** — `validVersions: "2-8"` on 4.x/trunk; `flexibleVersions: "5+"`; header v1 for 0–4, v2 for 5–7, v3 for 8+ (trunk).

| Field | Type | Versions | Plain name | Meaning |
|---|---|---|---|---|
| `Topics` | `[]CreatableTopic` | 0+ | `topicsToCreate` | |
| → `Name` | `STRING` | 0+ | `topicName` | |
| → `NumPartitions` | `INT32` | 0+ | `partitionCount` | "**or -1** if we are either specifying a manual partition assignment or using the default partitions" |
| → `ReplicationFactor` | `INT16` | 0+ | `replicationFactorCount` | "**or -1**…" |
| → `Assignments` | `[]CreatableReplicaAssignment` | 0+ | `manualReplicaAssignments` | "the manual partition assignment, or the empty array if we are using automatic assignment" |
| →→ `PartitionIndex` | `INT32` | 0+ | `partitionIndex` | |
| →→ `BrokerIds` | `[]INT32` | 0+ | `replicaBrokerIds` | **first entry is the preferred leader** |
| → `Configs` | `[]CreatableTopicConfig` | 0+ | `topicConfigOverrides` | per-topic config overrides |
| →→ `Name`, `Value` | `STRING`, `NULLABLE_STRING` | 0+ | `configName`, `configValue` | |
| `timeoutMs` | `INT32` | 0+, default `60000` | `requestTimeoutMilliseconds` | |
| `validateOnly` | `BOOLEAN` | 1+, default false | `validateOnlyFlag` | "check that the topics can be created as specified, but don't create anything" |

**Response:** `ThrottleTimeMs` (2+), `Topics[Name, TopicId(7+), ErrorCode, ErrorMessage(1+), NumPartitions(5+), ReplicationFactor(5+), Configs(5+) with ConfigName/ConfigValue/ReadOnly/ConfigSource/IsSensitive/ConfigSynonyms]`.

- **`-1` is the "use the default" sentinel**, defined at v4 (KIP-464): "Version 4 makes partitions/replicationFactor optional even when assignments are not present."
- **Per-topic errors, not per-request.** A `CreateTopics` with three topics can succeed for two and fail for one with `TOPIC_ALREADY_EXISTS` (36), `INVALID_PARTITIONS` (37), `INVALID_REPLICATION_FACTOR` (38) or `INVALID_REPLICA_ASSIGNMENT` (39).
- **`CreateTopics` and `DeleteTopics` are forwarded to the controller** if you send them to a non-controller broker; `NOT_CONTROLLER` (41) at a version that does not forward is retriable against the controller.

**`DeleteTopicsRequest` (key 20)** — `validVersions: "1-6"`; `flexibleVersions: "4+"`.

| Field | Type | Versions | Plain name |
|---|---|---|---|
| `Topics` | `[]DeleteTopicState` | **6+** | `topicsToDelete` |
| → `Name` | `NULLABLE_STRING` | 6+ | `topicName` |
| → `TopicId` | `UUID` | 6+ | `topicId` |
| `TopicNames` | `[]STRING` | **0–5** | `topicNamesToDelete` |
| `TimeoutMs` | `INT32` | 0+ | `requestTimeoutMilliseconds` |

**Response:** `ThrottleTimeMs` (1+), `Responses[Name, TopicId(6+), ErrorCode, ErrorMessage(5+)]`.

- **Two shapes, one field name.** At v0–5 the only way to name a topic was `TopicNames[]`; at v6 it is a `Topics[]` of `{Name or TopicId}`. A client that writes `TopicNames` at v6 has produced a request the broker cannot parse.
- **`TOPIC_DELETION_DISABLED` (73)** is what `delete.topic.enable=false` returns.

**`CreatePartitionsRequest` (key 37)** — fields: `Topics[Name, Count, Assignments[BrokerIds[]]]`, `timeoutMs`, `validateOnly`. It **only adds partitions**; there is no shrink, and increasing the count changes the key→partition mapping for keys whose hash lands differently in the new range — which is why the default partitioner's compatibility with old data is a design decision, not a protocol one.

**`DeleteRecordsRequest` (key 21)** — fields: `Topics[Name, Partitions[PartitionIndex, Offset]]`, `timeoutMs`. It moves `logStartOffset` forward to `Offset` (or, with `Offset = -1`, to the high watermark). Response: `ThrottleTimeMs`, `Topics[Name, Partitions[PartitionIndex, LowWatermark, ErrorCode]]`. **`LowWatermark` is the new `logStartOffset`** — the field name is the one surprise here.

## 2. `DescribeConfigs`, `AlterConfigs`, `IncrementalAlterConfigs`
**`DescribeConfigsRequest` (key 32)** — `validVersions: "1-4"`, `flexibleVersions: "4+"`.

| Field | Type | Versions | Plain name | Meaning |
|---|---|---|---|---|
| `Resources` | `[]DescribeConfigsResource` | 0+ | `configResources` | |
| → `ResourceType` | `INT8` | 0+ | `configResourceType` | `2` topic, `4` broker, `8` broker logger, … (`ConfigResource.Type` in the Java API) |
| → `ResourceName` | `STRING` | 0+ | `configResourceName` | a topic name, or a broker id as a string |
| → `ConfigurationKeys` | `[]STRING`, **nullable** | 0+ | `requestedConfigKeys` | "or null to list all configuration keys" |
| `IncludeSynonyms` | `BOOLEAN` | 1+ | `includeSynonymsFlag` | "True if we should include all synonyms" |
| `IncludeDocumentation` | `BOOLEAN` | 3+ | `includeDocumentationFlag` | |

**`AlterConfigsRequest` (key 33)** takes `Resources[ResourceType, ResourceName, Configs[Name, Value]]` and replaces the **entire** config set for the resource with what you name — the reason `IncrementalAlterConfigs` (44) exists, where each entry carries an operation (`0` SET, `1` DELETE, `2` APPEND, `3` SUBTRACT). A config change made with `AlterConfigs` and a partial list **deletes everything you did not mention**.

- **`ConfigSource` in the response** is how you tell an override from a default: `1` dynamic topic config, `2` dynamic broker config, `4` static broker config, `5` default, `6` dynamic broker logger.
- **`INVALID_CONFIG` (40)** is the error for a bad name or value; **`INVALID_REQUEST` (42)** for a malformed resource.

## 3. `DescribeCluster`, `DescribeTopicPartitions`, `ListGroups`, `DescribeGroups`, `DeleteGroups`
**`DescribeClusterRequest` (key 60)** — fields: `IncludeClusterAuthorizedOperations` (bool), `EndpointType` (newer). Response: `ThrottleTimeMs`, `ErrorCode`, `ErrorMessage`, `EndpointType`, `ClusterId`, `ControllerId`, `Brokers[NodeId, Host, Port, Rack]`, `ClusterAuthorizedOperations`. It is the KIP-700 replacement for `Metadata`'s cluster-level authorized-operations bitfield, and the cheapest way to ask "who is the controller".

**`DescribeTopicPartitionsRequest` (key 75)** — `validVersions: "0"`, `flexibleVersions: "0+"`, header v2. Fields: `Topics[Name]`, `ResponsePartitionLimit` (default **2000**), `Cursor[TopicName, PartitionIndex]` (nullable). The response carries the partition list plus a `NextCursor` so that a large topic can be paged — it is the "list partitions of these topics with bounded response size" API.

**`ListGroupsRequest` (key 16)** — `validVersions: "0-6"`, `flexibleVersions: "3+"`.

| Field | Type | Versions | Plain name |
|---|---|---|---|
| `StatesFilter` | `[]STRING` | 4+ | `groupStateFilter` |
| `TypesFilter` | `[]STRING` | 5+ | `groupTypeFilter` |
| `RequireCommittedOffsets` | `BOOLEAN` | 6+ | `requireCommittedOffsetsFlag` |

**Response:** `ThrottleTimeMs`, `ErrorCode`, `Groups[GroupId, ProtocolType, GroupState(4+), GroupType(5+)]`. The state strings are the lower-cased names from [M9 §6 What the coordinator does between requests](../m9-consuming/README.md#6-what-the-coordinator-does-between-requests--the-classic-group-state-machine): `"empty"`, `"preparingrebalance"`, `"completingrebalance"`, `"stable"`, `"dead"`.

**`DescribeGroupsRequest` (key 15)** — `validVersions: "0-6"`, `flexibleVersions: "5+"`. Fields: `Groups[]` (a list of group ids), `IncludeAuthorizedOperations` (3+). **Response**, per group: `ErrorCode`, `GroupId`, `GroupState`, `ProtocolType`, `ProtocolData`, `Members[MemberId, GroupInstanceId(4+), ClientId, ClientHost, MemberMetadata, MemberAssignment]`, `AuthorizedOperations` — plus, at v6, `GROUP_ID_NOT_FOUND` (69) instead of a successful-but-empty answer.

- **`DescribeGroups` returns the opaque `MemberMetadata` and `MemberAssignment` blobs.** That is how an admin tool can show what a group *subscribed* to: it must deserialize `ConsumerProtocolSubscription` itself.
- **`DeleteGroupsRequest` (key 42)** — `validVersions: "0-3"`, `flexibleVersions: "2+"`, header v1 for 0–1 and v2 for 2+. One field: `GroupsNames` (`[]string`, plain name `groupIdsToDelete`), "the group names to delete". The response is `ThrottleTimeMs` plus a per-group result array carrying `GroupId` and `ErrorCode`, with an `ErrorMessage` added per result at v3 ("populated when the broker needs to surface a cause to the caller"). **The request body shape did not change at v3** — only the response grew.
- **`DeleteGroups` refuses a group that still has members**: `NON_EMPTY_GROUP` (68). And **a group that never existed is not an error here** in the older versions — check `GROUP_ID_NOT_FOUND` (69) semantics per version against the schema, because `OffsetFetch` and `DescribeGroups` both gained that code at v9/v6 while `DeleteGroups` kept its v0 contract.

## 4. Throttling and quotas
- **Almost every response that can be delayed carries `throttle_time_ms`** (an `INT32`): "The duration in milliseconds for which the request was throttled due to a quota violation, or zero if the request did not violate any quota." It first appeared at **Produce v1**, **Fetch v1**, **Metadata v3**, **ListOffsets v2**, **OffsetCommit v3**, **OffsetFetch v3**, **FindCoordinator v1**, **JoinGroup v2**, **SyncGroup v1**.
- **The wire contract is: read the field, and wait that long before sending again.** "Upon receiving a response with a non-zero delay duration, the Kafka client will also refrain from sending further requests to the broker during the delay. Therefore, requests from a throttled client are effectively blocked from both sides."
- **The broker enforces it even against a client that ignores the field**: "the broker mutes the channel to the client, not to process requests from the client anymore, until the delay is over… Those clients who sent further requests to the throttled channel will receive responses only after the delay is over."
- **From version 6 of `Metadata`, version 2 of `ApiVersions` and version 8 of `Fetch`, the broker sends the response *before* throttling** ("Starting in version 6, on quota violation, brokers send out responses before throttling") — so a throttled fetch returns its data first and holds the *next* request.
- **Two quota kinds**, both configured per `(user, clientId)`, per `user`, or per `clientId`, and both broker-wide per client group:
  - **network bandwidth quotas** — "byte-rate thresholds (since 0.9)", in bytes/sec per broker;
  - **request rate quotas** — "CPU utilization thresholds as a percentage of network and I/O threads (since 0.11)", where "A quota of `n%` represents `n%` of one thread, so the quota is out of a total capacity of `((num.io.threads + num.network.threads) * 100)%`".
- **`THROTTLING_QUOTA_EXCEEDED` (89)** is the hard error; the `throttle_time_ms` field is the soft one.
- **Precedence of quota matching** (design doc): (user, client-id) → (user, default client-id) → user → (default user, client-id) → (default user, default client-id) → default user → client-id → default client-id.
- **Quotas are set with `AlterClientQuotas` (49)** and read with `DescribeClientQuotas` (48); they are stored in the metadata log.

## 5. The error code table
Verified against the protocol guide's generated `protocol_errors` table (Kafka 3.9, the release whose page printed the complete list). The **Retriable** column is the guide's own.

| Code | Name | Retriable |
|---|---|---|
| `-1` | `UNKNOWN_SERVER_ERROR` | false |
| `0` | `NONE` | false |
| `1` | `OFFSET_OUT_OF_RANGE` | false |
| `2` | `CORRUPT_MESSAGE` | true |
| `3` | `UNKNOWN_TOPIC_OR_PARTITION` | true |
| `4` | `INVALID_FETCH_SIZE` | false |
| `5` | `LEADER_NOT_AVAILABLE` | true |
| `6` | `NOT_LEADER_OR_FOLLOWER` | true |
| `7` | `REQUEST_TIMED_OUT` | true |
| `8` | `BROKER_NOT_AVAILABLE` | false |
| `9` | `REPLICA_NOT_AVAILABLE` | true |
| `10` | `MESSAGE_TOO_LARGE` | false |
| `11` | `STALE_CONTROLLER_EPOCH` | false |
| `12` | `OFFSET_METADATA_TOO_LARGE` | false |
| `13` | `NETWORK_EXCEPTION` | true |
| `14` | `COORDINATOR_LOAD_IN_PROGRESS` | true |
| `15` | `COORDINATOR_NOT_AVAILABLE` | true |
| `16` | `NOT_COORDINATOR` | true |
| `17` | `INVALID_TOPIC_EXCEPTION` | false |
| `18` | `RECORD_LIST_TOO_LARGE` | false |
| `19` | `NOT_ENOUGH_REPLICAS` | true |
| `20` | `NOT_ENOUGH_REPLICAS_AFTER_APPEND` | true |
| `21` | `INVALID_REQUIRED_ACKS` | false |
| `22` | `ILLEGAL_GENERATION` | false |
| `23` | `INCONSISTENT_GROUP_PROTOCOL` | false |
| `24` | `INVALID_GROUP_ID` | false |
| `25` | `UNKNOWN_MEMBER_ID` | false |
| `26` | `INVALID_SESSION_TIMEOUT` | false |
| `27` | `REBALANCE_IN_PROGRESS` | false |
| `28` | `INVALID_COMMIT_OFFSET_SIZE` | false |
| `29` | `TOPIC_AUTHORIZATION_FAILED` | false |
| `30` | `GROUP_AUTHORIZATION_FAILED` | false |
| `31` | `CLUSTER_AUTHORIZATION_FAILED` | false |
| `32` | `INVALID_TIMESTAMP` | false |
| `33` | `UNSUPPORTED_SASL_MECHANISM` | false |
| `34` | `ILLEGAL_SASL_STATE` | false |
| `35` | `UNSUPPORTED_VERSION` | false |
| `36` | `TOPIC_ALREADY_EXISTS` | false |
| `37` | `INVALID_PARTITIONS` | false |
| `38` | `INVALID_REPLICATION_FACTOR` | false |
| `39` | `INVALID_REPLICA_ASSIGNMENT` | false |
| `40` | `INVALID_CONFIG` | false |
| `41` | `NOT_CONTROLLER` | true |
| `42` | `INVALID_REQUEST` | false |
| `43` | `UNSUPPORTED_FOR_MESSAGE_FORMAT` | false |
| `44` | `POLICY_VIOLATION` | false |
| `45` | `OUT_OF_ORDER_SEQUENCE_NUMBER` | false |
| `46` | `DUPLICATE_SEQUENCE_NUMBER` | false |
| `47` | `INVALID_PRODUCER_EPOCH` | false |
| `48` | `INVALID_TXN_STATE` | false |
| `49` | `INVALID_PRODUCER_ID_MAPPING` | false |
| `50` | `INVALID_TRANSACTION_TIMEOUT` | false |
| `51` | `CONCURRENT_TRANSACTIONS` | true |
| `52` | `TRANSACTION_COORDINATOR_FENCED` | false |
| `53` | `TRANSACTIONAL_ID_AUTHORIZATION_FAILED` | false |
| `54` | `SECURITY_DISABLED` | false |
| `55` | `OPERATION_NOT_ATTEMPTED` | false |
| `56` | `KAFKA_STORAGE_ERROR` | true |
| `57` | `LOG_DIR_NOT_FOUND` | false |
| `58` | `SASL_AUTHENTICATION_FAILED` | false |
| `59` | `UNKNOWN_PRODUCER_ID` | false |
| `60` | `REASSIGNMENT_IN_PROGRESS` | false |
| `61` | `DELEGATION_TOKEN_AUTH_DISABLED` | false |
| `62` | `DELEGATION_TOKEN_NOT_FOUND` | false |
| `63` | `DELEGATION_TOKEN_OWNER_MISMATCH` | false |
| `64` | `DELEGATION_TOKEN_REQUEST_NOT_ALLOWED` | false |
| `65` | `DELEGATION_TOKEN_AUTHORIZATION_FAILED` | false |
| `66` | `DELEGATION_TOKEN_EXPIRED` | false |
| `67` | `INVALID_PRINCIPAL_TYPE` | false |
| `68` | `NON_EMPTY_GROUP` | false |
| `69` | `GROUP_ID_NOT_FOUND` | false |
| `70` | `FETCH_SESSION_ID_NOT_FOUND` | **true** |
| `71` | `INVALID_FETCH_SESSION_EPOCH` | **true** |
| `72` | `LISTENER_NOT_FOUND` | true |
| `73` | `TOPIC_DELETION_DISABLED` | false |
| `74` | `FENCED_LEADER_EPOCH` | true |
| `75` | `UNKNOWN_LEADER_EPOCH` | true |
| `76` | `UNSUPPORTED_COMPRESSION_TYPE` | false |
| `77` | `STALE_BROKER_EPOCH` | false |
| `78` | `OFFSET_NOT_AVAILABLE` | true |
| `79` | `MEMBER_ID_REQUIRED` | false |
| `80` | `PREFERRED_LEADER_NOT_AVAILABLE` | true |
| `81` | `GROUP_MAX_SIZE_REACHED` | false |
| `82` | `FENCED_INSTANCE_ID` | false |
| `83` | `ELIGIBLE_LEADERS_NOT_AVAILABLE` | true |
| `84` | `ELECTION_NOT_NEEDED` | true |
| `85` | `NO_REASSIGNMENT_IN_PROGRESS` | false |
| `86` | `GROUP_SUBSCRIBED_TO_TOPIC` | false |
| `87` | `INVALID_RECORD` | false |
| `88` | `UNSTABLE_OFFSET_COMMIT` | true |
| `89` | `THROTTLING_QUOTA_EXCEEDED` | true |
| `90` | `PRODUCER_FENCED` | false |
| `91` | `RESOURCE_NOT_FOUND` | false |
| `92` | `DUPLICATE_RESOURCE` | false |
| `93` | `UNACCEPTABLE_CREDENTIAL` | false |
| `94` | `INCONSISTENT_VOTER_SET` | false |
| `95` | `INVALID_UPDATE_VERSION` | false |
| `96` | `FEATURE_UPDATE_FAILED` | false |
| `97` | `PRINCIPAL_DESERIALIZATION_FAILURE` | false |
| `98` | `SNAPSHOT_NOT_FOUND` | false |
| `99` | `POSITION_OUT_OF_RANGE` | false |
| `100` | `UNKNOWN_TOPIC_ID` | true |
| `101` | `DUPLICATE_BROKER_REGISTRATION` | false |
| `102` | `BROKER_ID_NOT_REGISTERED` | false |
| `103` | `INCONSISTENT_TOPIC_ID` | true |
| `104` | `INCONSISTENT_CLUSTER_ID` | false |
| `105` | `TRANSACTIONAL_ID_NOT_FOUND` | false |
| `106` | `FETCH_SESSION_TOPIC_ID_ERROR` | true |
| `107` | `INELIGIBLE_REPLICA` | false |
| `108` | `NEW_LEADER_ELECTED` | false |
| `109` | `OFFSET_MOVED_TO_TIERED_STORAGE` | false |
| `110` | `FENCED_MEMBER_EPOCH` | false |
| `111` | `UNRELEASED_INSTANCE_ID` | false |
| `112` | `UNSUPPORTED_ASSIGNOR` | false |
| `113` | `STALE_MEMBER_EPOCH` | false |
| `114` | `MISMATCHED_ENDPOINT_TYPE` | false |
| `115` | `UNSUPPORTED_ENDPOINT_TYPE` | false |
| `116` | `UNKNOWN_CONTROLLER_ID` | false |
| `117` | `UNKNOWN_SUBSCRIPTION_ID` | false |
| `118` | `TELEMETRY_TOO_LARGE` | false |
| `119` | `INVALID_REGISTRATION` | false |
| `120` | `TRANSACTION_ABORTABLE` | false |
| `121` | `INVALID_RECORD_STATE` | false |
| `122` | `SHARE_SESSION_NOT_FOUND` | true |
| `123` | `INVALID_SHARE_SESSION_EPOCH` | true |
| `124` | `FENCED_STATE_EPOCH` | false |
| `125` | `INVALID_VOTER_KEY` | false |
| `126` | `DUPLICATE_VOTER` | false |
| `127` | `VOTER_NOT_FOUND` | false |

**Notes on reading this table:**

- **`-1` is not a valid opcode, it is the "we have no idea" value.** A broker that throws something unrecognised must return `UNKNOWN_SERVER_ERROR` rather than closing the connection.
- **Error codes live in *two* places simultaneously.** Every response has per-item `error_code` fields (per partition, per topic, per resource), and a few have a **top-level** one. `Fetch` gained a top-level `ErrorCode` at v7, `OffsetFetch` at v2, `Metadata` only at **v13**. A client must check both levels or it will miss errors entirely.
- **`DUPLICATE_SEQUENCE_NUMBER` (46) is not a failure.** It means "I already have this batch"; an idempotent producer treats it as success for the batch's records.
- **`RETRIABLE` in this table is a hint, not a policy.** `REQUEST_TIMED_OUT` is retriable, but retrying a produce without idempotence can duplicate. `NOT_ENOUGH_REPLICAS` is retriable, but retrying forever while the ISR is down is a livelock. The correct policy is the combination of the code, the API, and whether idempotence is on.
- **`FENCED_LEADER_EPOCH` (74) and `UNKNOWN_LEADER_EPOCH` (75) come in a pair** and mean you sent an epoch the broker does not have as current. Both are answered by refreshing metadata.
- **The share-group codes (122–127) and telemetry codes (117–118)** exist because Kafka 4.0 added share groups (KIP-932) and client telemetry (KIP-714); a minimal implementation can return them but never needs to generate them.

**Where this leaves you.** You can run a cluster, and you know what every failure means. Next: who you are and over what transport — see [M12 Security](../m12-security/README.md).

---

## Sources
- [Apache Kafka, "Protocol" guide](https://kafka.apache.org/protocol.html) — owns the wire protocol: framing, headers, types and versioning.
- [Kafka message schemas (`clients/src/main/resources/common/message`)](https://github.com/apache/kafka/tree/trunk/clients/src/main/resources/common/message) — owns the per-API request and response layouts.

**Verification note:** Split from `system-design/deep-applications/archive/kafka.md`. Claims are sourced inline and in [M18 §2 References](../m18-appendix/README.md#2-references); the limits of certainty are in [M18 §3 Notes on certainty](../m18-appendix/README.md#3-notes-on-certainty).
