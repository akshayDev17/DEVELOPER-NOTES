# Reference archive — §3 (API keys and ApiVersions), pre-derivation version

This is the full, previously-written content of §3 (API keys and ApiVersions) in `kafka.md`, saved here for reference before that chapter was rebuilt using the same first-principles derivation method used in `amqp.md` (Origins → one question per section → each section's last question opens the next).

All facts here remain accurate and sourced from the Kafka protocol guide, the message schemas, the design docs and the KIPs. They are re-derived in the main document rather than stated directly, so the reasoning is visible. Section numbers and cross-references below are the **old** numbering.

---

## 3. The sub-problem: saying which operation you mean — API keys

**The problem.** There is no verb in a Kafka message, no method name, no URL. The receiver must learn *what* the sender wants from the first two 16-bit numbers, and then must know which *schema* — which fields, in which order, at which message version — describes the rest of the bytes. And the two sides must agree on that version even though neither knows the other's software.

**The solution in one line.** A 16-bit **API key** names the operation and a 16-bit **API version** names the schema; every message version declares which request and response header versions it uses; and the client opens every connection with `ApiVersions` (key 18) to learn the broker's supported `[minVersion, maxVersion]` range for every key, then uses the highest version both support.

---

### 3.1 The API key registry

The full registry as the protocol guide prints it (verified against the 3.9 and 4.0 generated `protocol_api_keys` pages, and against the `apiKey` field of every message JSON on `trunk`):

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
- **The version ranges are per API, and the widely supported range is not 0..max.** Kafka 4.0 *removed* the oldest versions of several APIs: `ProduceRequest` is `validVersions: "3-14"`, `FetchRequest` `"4-19"`, `ListOffsetsRequest` `"1-12"`, `CreateTopicsRequest` `"2-8"`, `OffsetCommitRequest` `"2-10"`, `OffsetFetchRequest` `"1-10"`, `DeleteTopicsRequest` `"1-6"`, `DescribeConfigsRequest` `"1-4"`. A client that hardcodes "start at version 0" against a 4.x broker gets an `UNSUPPORTED_VERSION` (or a disconnect — §13.3).

---

### 3.2 Which keys a client must implement

| Tier | Keys | Why |
|---|---|---|
| **Always** | 18 `ApiVersions`, 3 `Metadata` | You cannot find anything without knowing versions, and you cannot find any partition without `Metadata`. |
| **To produce** | 0 `Produce`; 22 `InitProducerId` if idempotent or transactional; 10 `FindCoordinator` for a transactional id | §7 |
| **To consume outside a group** | 1 `Fetch`, 2 `ListOffsets` | §8.1–§8.4 |
| **To consume in a group** | 10 `FindCoordinator`, 11 `JoinGroup`, 14 `SyncGroup`, 12 `Heartbeat`, 13 `LeaveGroup`, 8 `OffsetCommit`, 9 `OffsetFetch` | §8.5–§8.8 |
| **To administer** | 19 `CreateTopics`, 20 `DeleteTopics`, 32 `DescribeConfigs`, 15 `DescribeGroups`, 16 `ListGroups`, 42 `DeleteGroups`, 60 `DescribeCluster`, 75 `DescribeTopicPartitions`, 21 `DeleteRecords`, 37 `CreatePartitions` | §9 |
| **To authenticate** | 17 `SaslHandshake`, 36 `SaslAuthenticate` | §10 |
| **To transact** | 22, 24 `AddPartitionsToTxn`, 25 `AddOffsetsToTxn`, 26 `EndTxn`, 28 `TxnOffsetCommit` | §7.7 |
| **Never from a client** | 4–7, 27, 52–54, 56, 58, 59, 62, 63, 67, 70, 73 | broker/controller internal |

---

### 3.3 `ApiVersions` — the negotiation that comes first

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

Versions 0, 1 and 2 of the request are identical: **an empty body.** That is deliberate — the smallest possible message, so that a client which has negotiated nothing yet can still send something valid.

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

- **The intersection is `[max(both minimums), min(both maximums)]`, and you take its top.** Any version inside it works, and negotiating down is allowed. The design doc: "The intention is that clients will support a range of API versions. When communicating with a particular broker, a given client should use the highest API version supported by both."
- **Pinning.** Kafka clients let you pin a range per API (`<api>.version.lower`), which is implemented as restricting `clientMinimum`/`clientMaximum` before the intersection. The wire effect is only that you send a lower `requestApiVersion`.
- **Don't cache `ApiVersions` across connections.** See rule 4 above.
- **`ApiVersions` is the one API whose unsupported-version case is survivable**, and §13.3 spells out how: broker ≥ 2.4 replies with a **v0** `ApiVersionsResponse` whose `errorCode` is `UNSUPPORTED_VERSION` and whose `supportedApiList` contains the *supported `ApiVersions` versions*, so the client can retry at a version it knows the broker has. "It is then up to the client to retry, making another `ApiVersionsRequest` using the highest version supported by the client and broker." (protocol guide, citing KIP-511).
- **A broker must answer `ApiVersions` before authentication.** It is listed as acceptable pre-SASL: "returns its full list of supported ApiKeys and versions regardless of current authentication state". That is a documented information leak with a documented mitigation ("use SSL with client authentication").

**Where this leaves you.** You can name any operation, at a version both sides support, and you know the header shape for it. Next: how two peers start talking at all — see §4.
