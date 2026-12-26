# Reference archive — §4 (starting a conversation and Metadata), pre-derivation version

This is the full, previously-written content of §4 (starting a conversation and Metadata) in `kafka.md`, saved here for reference before that chapter was rebuilt using the same first-principles derivation method used in `amqp.md` (Origins → one question per section → each section's last question opens the next).

All facts here remain accurate and sourced from the Kafka protocol guide, the message schemas, the design docs and the KIPs. They are re-derived in the main document rather than stated directly, so the reasoning is visible. Section numbers and cross-references below are the **old** numbering.

---

## 4. The sub-problem: starting a conversation — versions, identity, and finding the data

**The problem.** You have an address or two of a broker you have never met. You do not know its version, its security requirements, who owns which partition, or even which brokers exist. You cannot send a `Produce` until you know all of that — and the broker that answers you is usually not the broker that holds the data.

**The solution in one line.** Connect to a bootstrap address, send `ApiVersions`, complete whatever security handshake the listener demands, send `Metadata` for the topics you care about, and read back the broker list, the controller id and one `leaderId` per partition. From then on, connect directly to the leader of the partition you want.

---

### 4.1 The order of the first requests

```
TCP connect to a bootstrap address
   │
   ├─ 1. ApiVersions (18)            ← before anything else; safe to send before auth
   │        ... read the range per key; pick versions from here on
   │
   ├─ 2. TLS handshake               ← if the listener is SSL/SASL_SSL, this already happened
   │                                    during step 0 (TLS precedes every Kafka message)
   ├─ 3. SaslHandshake (17)          ← if the listener is SASL_*
   ├─ 4. SaslAuthenticate (36)       ← may repeat; mechanism-dependent
   │
   └─ 5. Metadata (3)                ← now the connection is usable for data APIs
            ... read brokers[], controllerId, topics[].partitions[].leaderId
```

- **TLS comes before `ApiVersions`, SASL comes after it.** The protocol guide: the client sends `ApiVersions` "after connection has been established with the broker. If SSL is enabled, this happens after SSL connection has been established", and the response includes API versions "before SASL authentication on an SASL listener".
- **On a SASL listener, `ApiVersions` is optional** — the guide's SASL sequence says "Kafka `ApiVersionsRequest` **may** be sent by the client… It is optional." In practice every modern client sends it, and a broker that answers it before authentication is behaving as documented.
- **There is no `Connect` or `Hello`.** "No handshake is required on connection or disconnection."
- **Bootstrap is a list, not an address.** "the best practice for a client implementation is to take a list of two or three URLs to bootstrap from" — "Cycle through a list of 'bootstrap' Kafka URLs until we find one we can connect to. Fetch cluster metadata." Once you have metadata you never need the bootstrap list again, unless every known broker goes away and you must re-bootstrap.

---

### 4.2 `Metadata` — the request

**`MetadataRequest` (key 3)** — `validVersions: "0-13"`, `flexibleVersions: "9+"`, header v1 for versions 0–8 and v2 for 9+.

| Field | Type | Versions | Plain name | Meaning |
|---|---|---|---|---|
| `Topics` | `[]MetadataRequestTopic` | 0+, **nullable 1+** | `requestedTopics` | which topics; see the null/empty rule below |
| → `TopicId` | `UUID` | 10+ | `topicId` | |
| → `Name` | `STRING`, **nullable 10+** | 0+ | `topicName` | |
| `AllowAutoTopicCreation` | `BOOLEAN` | 4+, default `true` | `allowAutoTopicCreationFlag` | "the broker may auto-create topics that we requested which do not already exist, if it is configured to do so" |
| `IncludeClusterAuthorizedOperations` | `BOOLEAN` | **8–10 only** | `includeClusterAuthorizedOperationsFlag` | moved to `DescribeCluster` in v11 (KIP-700) |
| `IncludeTopicAuthorizedOperations` | `BOOLEAN` | 8+ | `includeTopicAuthorizedOperationsFlag` | fills `TopicAuthorizedOperations` in the response |

- **The null/empty rule is a version split.** From the schema: "In version 0, an empty array indicates 'request metadata for all topics.' In version 1 and higher, an empty array indicates 'request metadata for no topics,' and a **null** array is used to indicate 'request metadata for all topics.'" So a v0 request with `topics = []` means *all*, and a v1 request with `topics = []` means *none*. Sending the wrong one gives you an empty response and no error.
- **Auto-creation is a side effect of a read.** A `Metadata` request for a name that does not exist, with `allowAutoTopicCreationFlag = true`, will create the topic if `auto.create.topics.enable` is on at the broker. A client that wants to *discover* without creating must set the flag to false.
- **Version 10/11 are broken for topic ids**: "Version 10 adds topicId and allows name field to be null. **However, this functionality was not implemented on the server. Versions 10 and 11 should not use the topicId field or set topic name to null.**" Version 12 made it work. Do not use 10 or 11.

---

### 4.3 `Metadata` — the response

**`MetadataResponse` (key 3)** — `validVersions: "0-13"`, `flexibleVersions: "9+"`, **header v0 for 0–8, v1 for 9+**.

| Field | Type | Versions | Plain name | Meaning |
|---|---|---|---|---|
| `ThrottleTimeMs` | `INT32` | 3+ | `throttleTimeMilliseconds` | |
| `Brokers` | `[]MetadataResponseBroker` | 0+ | `brokerList` | every broker in the cluster, not just the reachable ones |
| → `NodeId` | `INT32` | 0+ | `brokerId` | |
| → `Host` | `STRING` | 0+ | `brokerHostName` | |
| → `Port` | `INT32` | 0+ | `brokerPort` | |
| → `Rack` | `NULLABLE_STRING` | 1+ | `rackId` | null when no rack is assigned |
| `ClusterId` | `NULLABLE_STRING` | 2+ | `clusterId` | |
| `ControllerId` | `INT32` | 1+, default `-1` | `controllerId` | `-1` when unknown |
| `Topics` | `[]MetadataResponseTopic` | 0+ | `topicMetadataList` | one entry per requested topic, **including ones that errored** |
| → `ErrorCode` | `INT16` | 0+ | `errorCode` | topic-level error |
| → `Name` | `STRING`, nullable 12+ | 0+ | `topicName` | null only for a non-existing topic queried by id |
| → `TopicId` | `UUID` | 10+ | `topicId` | zero for a non-existing topic queried by name |
| → `IsInternal` | `BOOLEAN` | 1+ | `internalTopicFlag` | true for `__consumer_offsets` and friends |
| → `Partitions` | `[]MetadataResponsePartition` | 0+ | `partitionMetadataList` | |
| →→ `ErrorCode` | `INT16` | 0+ | `errorCode` | partition-level error |
| →→ `PartitionIndex` | `INT32` | 0+ | `partitionIndex` | |
| →→ `LeaderId` | `INT32` | 0+ | `leaderId` | the broker to send `Produce`/`Fetch` to; `-1` if there is no leader |
| →→ `LeaderEpoch` | `INT32` | 7+, default `-1` | `leaderEpoch` | send this back as `currentLeaderEpoch` to be fenced (§5.3) |
| →→ `ReplicaNodes` | `[]INT32` | 0+ | `replicaBrokerIds` | the full replica set, leader first by convention |
| →→ `IsrNodes` | `[]INT32` | 0+ | `inSyncReplicaIds` | the in-sync subset |
| →→ `OfflineReplicas` | `[]INT32` | 5+ | `offlineReplicaIds` | replicas known to be down |
| → `TopicAuthorizedOperations` | `INT32` | 8+, default `-2147483648` | `topicAuthorizedOperations` | bitfield |
| `ClusterAuthorizedOperations` | `INT32` | **8–10** | `clusterAuthorizedOperations` | bitfield |
| `ErrorCode` | `INT16` | **13+** | `requestErrorCode` | a **top-level** error |

- **`ErrorCode` moved from nowhere to the end.** Versions 0–12 have no top-level error code; a v13 response carries one at the very end. A decoder that loops over `Topics` and then checks "did I consume everything" will mis-read v13.
- **`LeaderId = -1` with `PARTITION_METADATA_ERROR`-free metadata means "no leader right now"**, e.g. during an election. The correct behaviour is to retry `Metadata`, not to fall back to a random broker.
- **Everything you need to route is here**: `LeaderId` → look up `brokerHostName`/`brokerPort` in `brokerList` → connect → send the request. This is the whole of "the client does the routing".
- **The `Topics` list echoes requests.** A topic that does not exist comes back with `UNKNOWN_TOPIC_OR_PARTITION` (3) in its `ErrorCode` — a per-topic error, not a failed request.
- **`IsInternal`** is how a client hides `__consumer_offsets` and `__transaction_state` from "list all topics" output.

---

### 4.4 What a client must do with metadata

Kafka's design doc is explicit that metadata is cached and refreshed on error, not polled:

> "The client does not need to keep polling to see if the cluster has changed; it can fetch metadata once when it is instantiated, cache that metadata until it receives an error indicating that the metadata is out of date. This error can come in two forms: (1) a socket error indicating the client cannot communicate with a particular broker, (2) an error code in the response to a request indicating that this broker no longer hosts the partition for which data was requested."

The loop, in stages:

1. **Bootstrap**: try each bootstrap address in turn, send `Metadata` for the topics of interest (or for all topics, `null` at v1+).
2. **Route**: for each partition you care about, find `LeaderId`, translate it to a host and port through `brokerList`, and open (or reuse) a connection to that broker.
3. **On error, refresh**: an `errorCode` of `NOT_LEADER_OR_FOLLOWER` (6), `LEADER_NOT_AVAILABLE` (5) or `UNKNOWN_TOPIC_OR_PARTITION` (3), or a socket failure, means "throw the metadata away and fetch it again", then retry.
4. **Cache with a bound**: `metadata.max.age.ms` (default 300000 in the Java client) is a background refresh even without an error; `metadata.max.idle.ms` drops metadata for a topic nobody touched.

Two practical rules:

- **The `leaderEpoch` you got must be echoed** in `Fetch` (`currentLeaderEpoch`, v9+) and `ListOffsets` (`currentLeaderEpoch`, v4+) and `Produce` (no per-partition epoch field; the `Produce` version is too old for one, which is why the broker fences produce with `NOT_LEADER_OR_FOLLOWER` plus the leader-epoch check on the batch). Echoing it lets the broker say `FENCED_LEADER_EPOCH` (74) rather than silently accept a request written to a stale leader.
- **One connection per broker, reused for everything.** "it should not generally be necessary to maintain multiple connections to a single broker from a single client instance (i.e. connection pooling)." Every API is multiplexed onto the same socket by `correlationId`.

---

### 4.5 What metadata does *not* tell you

- **Where a consumer group's coordinator is.** That is `FindCoordinator` (key 10), and it is a separate lookup, answered by any broker (§8.5).
- **Which broker is the transaction coordinator.** Same `FindCoordinator` call, with `coordinatorKeyType = 1` and the `transactionalId` as the key (§7.7).
- **Whether you are authorised** to read a topic. That comes back as `TOPIC_AUTHORIZATION_FAILED` (29) on the *data* request, or as an `ErrorCode` on the `Metadata` topic entry.
- **Any offset information.** Earliest, latest and offsets-by-timestamp all come from `ListOffsets` (key 2) — and `ListOffsets` must be sent to the **partition leader**, not to the coordinator and not to a random broker (§8.4).

**Where this leaves you.** A live, authenticated connection, a version map, a cached cluster map, and a way to name any request. Next sub-problem: what the log actually *is* — see §5.
