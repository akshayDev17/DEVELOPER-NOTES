# M5 · How does a client start a conversation from nothing — and find where the data lives?

> **Module question:** How does a client start a conversation from nothing and find where the data lives?
> **Domain spine:** `page-views` events (200,000 per second at peak) $\rightarrow$ a partitioned, replicated Kafka topic $\rightarrow$ consumer groups (feed builder, abuse detector, search indexer, log store, and later an ML team).

---

## Table of contents

- [1. The very first bytes — no protocol header, ports and listeners](#1-the-very-first-bytes--no-protocol-header-ports-and-listeners)
- [2. Who are you — the order of the first requests, and where authentication fits](#2-who-are-you--the-order-of-the-first-requests-and-where-authentication-fits)
- [3. Where is the data — bootstrap and the Metadata request](#3-where-is-the-data--bootstrap-and-the-metadata-request)
- [4. Reading the map — the Metadata response](#4-reading-the-map--the-metadata-response)
- [5. Keeping the map fresh — caching, refreshing, and routing](#5-keeping-the-map-fresh--caching-refreshing-and-routing)
- [6. What the map does not show](#6-what-the-map-does-not-show)

---

We know how to frame a request ([M2 Framing](../m2-framing/README.md)), encode its fields ([M3 Encoding](../m3-encoding/README.md)), and name its operation and version ([M4 API keys](../m4-api-keys/README.md)). \
In [M4 §3 Agreeing on versions before anything else](../m4-api-keys/README.md#3-agreeing-on-versions-before-anything-else--apiversions) we even built the 26-byte `ApiVersions` request. But a client starting up has none of the context we assumed: a host name like `kafka-1.internal:9092`, a socket that has just connected, no idea what security the listener demands, and no idea which of perhaps hundreds of brokers holds partition 3 of `page-views`. \
Origins chose [client-side routing](../m1-origins/README.md#problem-finding-the-leader): no load balancer or proxy sits in the path, so the client itself must learn the cluster's map and connect straight to each partition's leader. \
The first question in actually starting:

> *"The TCP handshake has just completed. AMQP's client opens with an 8-byte `AMQP 0 0 9 1` protocol header before any frame. Does a Kafka client need one — and what is the very first thing on the wire?"*

## 1. The very first bytes — no protocol header, ports and listeners
The immediate instinct: copy AMQP ([AMQP 0-9-1 M5 §1 The very first bytes](../../../amqp-0-9-1/modules/m5-handshake/README.md#1-the-very-first-bytes--negotiating-the-protocol-itself-the-protocol-header)) — send a raw magic greeting naming the protocol and its version, so the server knows which parser to switch on before any framed message arrives.

- **why AMQP needed it:** the AMQP server could not parse a frame until it knew the protocol version, because 0-9-1 and 1.0 frames have incompatible layouts, and the version was one number for the whole connection
- **why Kafka does not:**
  - there is no connection-wide version to announce — versions are **per request** ([M4 §2 One flat key, one version per key](../m4-api-keys/README.md#2-one-flat-key-one-version-per-key)), and they are carried inside every request header
  - the first four header fields (`requestApiKey`, `requestApiVersion`, `correlationId`, `clientId`) sit in the same place in every request header version ever defined ([M2 §4 The header evolves too](../m2-framing/README.md#4-the-header-evolves-too--request-header-versions)), so the very first request is parseable by any Kafka broker, old or new
  - and the first request is `ApiVersions`, built in [M4 §3 Agreeing on versions before anything else](../m4-api-keys/README.md#3-agreeing-on-versions-before-anything-else--apiversions) to be unbreakable — so **`ApiVersions` is itself the protocol probe**; a magic header would say nothing it does not already say
- **so the protocol has no handshake at all.** Kafka uses a **binary protocol over TCP**. "The client initiates a socket connection and then writes a sequence of request messages and reads back the corresponding response message. **No handshake is required on connection or disconnection.**" (protocol guide, "Preliminaries — Network")
- **There is no protocol-version magic in the first bytes** — unlike AMQP's `AMQP\x00\x00\x09\x01`, Kafka sends nothing special. A Kafka broker receiving garbage closes the connection.
- **Example — the first bytes on a plaintext socket are just the [M4 §3 Agreeing on versions before anything else](../m4-api-keys/README.md#3-agreeing-on-versions-before-anything-else--apiversions) request:**
  ```
  00 00 00 16 00 12 00 00 00 00 00 01 00 0C 6E 6F 74 65 73 2D 63 6C 69 65 6E 74
  └─size 22─┘ └key┘ └ver┘ └─corr 1─┘ └─────── clientId "notes-client" ────────┘
  ```
  - compare [AMQP 0-9-1 M5 §1 The very first bytes](../../../amqp-0-9-1/modules/m5-handshake/README.md#1-the-very-first-bytes--negotiating-the-protocol-itself-the-protocol-header): `41 4D 51 50 00 00 09 01` arrives *before* any frame and is not itself a frame; here the first byte on the wire is already the first byte of a normal length-prefixed request

**Which port do you connect to?** That too is not a protocol fact.

- **Ports are configuration, not protocol constants.** The broker's `listeners` property holds a comma-separated list of `LISTENER_NAME://host:port`. Kafka's own sample KRaft configuration ships:

  ```properties
  listeners=PLAINTEXT://:9092,CONTROLLER://:9093
  listener.security.protocol.map=CONTROLLER:PLAINTEXT,PLAINTEXT:PLAINTEXT,SSL:SSL,SASL_PLAINTEXT:SASL_PLAINTEXT,SASL_SSL:SASL_SSL
  ```

- **Therefore: 9092 is the conventional client port and the default when a broker listener is not declared** (the sample config says: "If the broker listener is not defined, the default listener will use … PLAINTEXT listener name, and port 9092"). **9093 in Kafka's own sample is the CONTROLLER listener, not SSL.**
- The frequently quoted mapping **9092 = PLAINTEXT, 9093 = SSL, 9094 = SASL_PLAINTEXT, 9095 = SASL_SSL** is a *deployment convention* (Confluent's container images and many `docker-compose.yml` files use it). Kafka's documentation does not define it, and a default broker will not be listening on 9094. Read the real host and port out of a `Metadata` response ([§4 Reading the map](#4-reading-the-map--the-metadata-response)) rather than assuming.
- A `Metadata` response may advertise a **different** host and port from the one you connected to (`advertised.listeners`), and that is the address you must use for that broker from then on. See [§5 Keeping the map fresh](#5-keeping-the-map-fresh--caching-refreshing-and-routing).
- **The listener decides the security protocol.** Each listener name maps to one of `PLAINTEXT`, `SSL`, `SASL_PLAINTEXT`, `SASL_SSL` through `listener.security.protocol.map` — so *which port you dialled* already decides whether TLS and SASL are expected. Nothing on the wire announces it; the client must be configured to match.

No greeting, no magic, and the port alone fixes the security mode. But a broker on a `SASL_SSL` listener still has to learn who the client is before it will hand over data.

> *"Where do TLS and authentication fit around `ApiVersions` — and who speaks first, the client or the broker?"*

## 2. Who are you — the order of the first requests, and where authentication fits
The immediate instinct: do it AMQP's way ([AMQP 0-9-1 M5 §2 The first frame and authentication](../../../amqp-0-9-1/modules/m5-handshake/README.md#2-the-first-frame-and-authentication--connectionstart-and-start-ok)) — the **server** speaks first with `connection.start`, offering its auth mechanisms, and the client answers with credentials.

- **why the server cannot speak first in Kafka:** "There is no server-initiated message. Everything is a response to something." ([M2 §3 Matching answers to questions](../m2-framing/README.md#3-matching-answers-to-questions--the-correlation-id-and-the-client-id)) — Origins made every interaction a client request with a broker response. So the *client* must ask what mechanisms are offered, the same way it asked what versions are offered
- **the order, as a sequence:**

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
  - TLS is not a Kafka message at all — it wraps the socket, so on an `SSL`/`SASL_SSL` listener **every** Kafka byte, including the first `ApiVersions`, travels inside it
  - SASL *is* carried in Kafka messages: `SaslHandshake` (17) is the client asking "do you accept mechanism `X`?" (the broker answers with its enabled list), and `SaslAuthenticate` (36) carries the mechanism's opaque token bytes, possibly over several round trips (SCRAM needs two). Mechanisms, byte formats and re-authentication are [M12 Security](../m12-security/README.md)
- **On a SASL listener, `ApiVersions` is optional** — the guide's SASL sequence says "Kafka `ApiVersionsRequest` **may** be sent by the client… It is optional." In practice every modern client sends it, and a broker that answers it before authentication is behaving as documented.
- **There is no `Connect` or `Hello`.** "No handshake is required on connection or disconnection."
- **Contrast with AMQP, summarised:**

  | Step | AMQP 0-9-1 ([AMQP 0-9-1 M5 How do two peers start a conversation from a dead start](../../../amqp-0-9-1/modules/m5-handshake/README.md)) | Kafka |
  |---|---|---|
  | protocol identification | 8-byte raw header | none — the first request is self-identifying |
  | who speaks first | server (`connection.start`) | client (`ApiVersions`) |
  | auth | inside the handshake, on channel 0 | separate requests (17, 36), only on `SASL_*` listeners |
  | limits negotiation | `connection.tune` (`frame_max`, `channel_max`, `heartbeat`) | none — size limits are broker config ([M2 §1 The immediate instinct](../m2-framing/README.md#1-the-immediate-instinct--put-a-length-at-the-front)), no heartbeat on the connection |
  | namespace selection | `connection.open` with a vhost | none — topic names are cluster-wide |

The connection is now version-aware and authenticated. But it is a connection to *one* broker — the bootstrap broker — and the data the client wants almost certainly lives somewhere else.

> *"The client knows one or two addresses. Partitions are spread across many brokers, and their leaders move. How does it learn which broker leads partition 3 of `page-views`?"*

## 3. Where is the data — bootstrap and the Metadata request
The immediate instinct: put a load balancer in front of the cluster and send everything to it, as the AMQP origins did with its QELB (AMQP 0-9-1, Doubt 3).

- **why that is rejected** ([Origins](../m1-origins/README.md#problem-finding-the-leader)): a proxy adds a hop to every `Produce` and `Fetch`, must itself understand which broker leads which partition, and breaks the zero-copy path from the leader's disk to the consumer's socket
- **the solution — ask any broker for the map, then route yourself:**
  - **every broker knows the whole cluster map** (it is replicated to all of them from the controller — [M6 §9 Who decides leaders](../m6-log-model/README.md#9-who-decides-leaders--kraft-the-metadata-log)), so **any** broker can answer "who leads what"
  - **bootstrap is a list, not an address.** "the best practice for a client implementation is to take a list of two or three URLs to bootstrap from" — "Cycle through a list of 'bootstrap' Kafka URLs until we find one we can connect to. Fetch cluster metadata." Once you have metadata you never need the bootstrap list again, unless every known broker goes away and you must re-bootstrap.
  - the question is the **`Metadata`** request (key 3)

**`MetadataRequest` (key 3)** — `validVersions: "0-13"`, `flexibleVersions: "9+"`, header v1 for versions 0–8 and v2 for 9+.

| Field | Type | Versions | Plain name | Meaning |
|---|---|---|---|---|
| `Topics` | `[]MetadataRequestTopic` | 0+, **nullable 1+** | `requestedTopics` | which topics; see the null/empty rule below |
| → `TopicId` | `UUID` | 10+ | `topicId` | |
| → `Name` | `STRING`, **nullable 10+** | 0+ | `topicName` | |
| `AllowAutoTopicCreation` | `BOOLEAN` | 4+, default `true` | `allowAutoTopicCreationFlag` | "the broker may auto-create topics that we requested which do not already exist, if it is configured to do so" |
| `IncludeClusterAuthorizedOperations` | `BOOLEAN` | **8–10 only** | `includeClusterAuthorizedOperationsFlag` | moved to `DescribeCluster` in v11 (KIP-700) |
| `IncludeTopicAuthorizedOperations` | `BOOLEAN` | 8+ | `includeTopicAuthorizedOperationsFlag` | fills `TopicAuthorizedOperations` in the response |

- **Example — `notes-client` asks about `page-views` only, at `Metadata` v4, without auto-creating it (43 bytes on the wire):**
  ```
  00 00 00 27 | 00 03 00 04 00 00 00 02 00 0C 6E 6F 74 65 73 2D 63 6C 69 65 6E 74 | 00 00 00 01 00 0A 70 61 67 65 2D 76 69 65 77 73 | 00
  └─size 39─┘   └──────────── header v1: key 3, version 4, corr 2, clientId ───────┘   └─ Topics: count 1, Name "page-views" ─┘   └ AllowAutoTopicCreation = false
  ```
  - body = 4 (array count) + 2 + 10 (`STRING` name) + 1 (`BOOLEAN`) = 17; header = 22; size = 39 (`0x27`)
  - v4 is non-flexible, so arrays and strings use the fixed-width lengths of [M3 §2 Variable-length text and bytes](../m3-encoding/README.md#2-variable-length-text-and-bytes--string-and-bytes)–[M3 §4 Lists of things](../m3-encoding/README.md#4-lists-of-things--array-null-vs-empty-and-nested-structs); at v9+ the same request would use compact lengths and tag buffers ([M3 §6 Shrinking the lengths themselves](../m3-encoding/README.md#6-shrinking-the-lengths-themselves--compact-strings-bytes-and-arrays)–[M3 §7 Growing a message without a new version](../m3-encoding/README.md#7-growing-a-message-without-a-new-version--tagged-fields-kip-482))
- **The null/empty rule is a version split.** From the schema: "In version 0, an empty array indicates 'request metadata for all topics.' In version 1 and higher, an empty array indicates 'request metadata for no topics,' and a **null** array is used to indicate 'request metadata for all topics.'" So a v0 request with `topics = []` means *all*, and a v1 request with `topics = []` means *none*. Sending the wrong one gives you an empty response and no error. ([M3 §4 Lists of things](../m3-encoding/README.md#4-lists-of-things--array-null-vs-empty-and-nested-structs) introduced this as the canonical null-vs-empty case.)
- **Auto-creation is a side effect of a read.** A `Metadata` request for a name that does not exist, with `allowAutoTopicCreationFlag = true`, will create the topic if `auto.create.topics.enable` is on at the broker. A client that wants to *discover* without creating must set the flag to false — which is why the example sends `00`.
- **Version 10/11 are broken for topic ids**: "Version 10 adds topicId and allows name field to be null. **However, this functionality was not implemented on the server. Versions 10 and 11 should not use the topicId field or set topic name to null.**" Version 12 made it work. Do not use 10 or 11.

The question is on the wire. What comes back is the cluster map — every broker, and for every partition, its leader and its replicas.

> *"What does the map in the `Metadata` response actually contain, and which of its fields does a client need to route a `Produce` or a `Fetch`?"*

## 4. Reading the map — the Metadata response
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
| →→ `LeaderEpoch` | `INT32` | 7+, default `-1` | `leaderEpoch` | send this back as `currentLeaderEpoch` to be fenced ([M6 §3 Stopping a stale leader](../m6-log-model/README.md#3-stopping-a-stale-leader--the-leader-epoch)) |
| →→ `ReplicaNodes` | `[]INT32` | 0+ | `replicaBrokerIds` | the full replica set, leader first by convention |
| →→ `IsrNodes` | `[]INT32` | 0+ | `inSyncReplicaIds` | the in-sync subset |
| →→ `OfflineReplicas` | `[]INT32` | 5+ | `offlineReplicaIds` | replicas known to be down |
| → `TopicAuthorizedOperations` | `INT32` | 8+, default `-2147483648` | `topicAuthorizedOperations` | bitfield |
| `ClusterAuthorizedOperations` | `INT32` | **8–10** | `clusterAuthorizedOperations` | bitfield |
| `ErrorCode` | `INT16` | **13+** | `requestErrorCode` | a **top-level** error |

- **Example — the map for `page-views` (3 brokers, 3 partitions, replication factor 2), decoded:**
  ```
  brokerList:
    brokerId 1 → broker-1:9092   rack "a"
    brokerId 2 → broker-2:9092   rack "b"
    brokerId 3 → broker-3:9092   rack "c"
  controllerId: 1
  topicMetadataList:
    page-views   errorCode 0   internal false
      partition 0  leaderId 1  leaderEpoch 4  replicas [1, 2]  isr [1, 2]
      partition 1  leaderId 2  leaderEpoch 7  replicas [2, 3]  isr [2, 3]
      partition 2  leaderId 3  leaderEpoch 2  replicas [3, 1]  isr [3]       ← broker 1 has fallen out of sync
  ```
  - to write to partition 1: `leaderId = 2` → look up brokerId 2 in `brokerList` → `broker-2:9092` → connect (or reuse) → send `Produce`
  - partition 2's ISR has shrunk to the leader alone — what that means for durability is [M6 §2 Keeping copies identical](../m6-log-model/README.md#2-keeping-copies-identical--leader-followers-isr-and-the-fetch-that-replicates) and [M6 §5 When is a write safe](../m6-log-model/README.md#5-when-is-a-write-safe--acks-mininsyncreplicas-and-committed)
- **Everything you need to route is here**: `LeaderId` → look up `brokerHostName`/`brokerPort` in `brokerList` → connect → send the request. This is the whole of "the client does the routing".
- **`ErrorCode` moved from nowhere to the end.** Versions 0–12 have no top-level error code; a v13 response carries one at the very end. A decoder that loops over `Topics` and then checks "did I consume everything" will mis-read v13.
- **`LeaderId = -1` with `PARTITION_METADATA_ERROR`-free metadata means "no leader right now"**, e.g. during an election. The correct behaviour is to retry `Metadata`, not to fall back to a random broker.
- **The `Topics` list echoes requests.** A topic that does not exist comes back with `UNKNOWN_TOPIC_OR_PARTITION` (3) in its `ErrorCode` — a per-topic error, not a failed request.
- **`IsInternal`** is how a client hides `__consumer_offsets` and `__transaction_state` from "list all topics" output.

The client now has a map. But it is a snapshot: a broker dies, an election moves partition 1's leader from broker 2 to broker 3, and the map in the client's memory is wrong.

> *"Leaders move. Should the client poll `Metadata` constantly — and how does it notice that its map has gone stale?"*

## 5. Keeping the map fresh — caching, refreshing, and routing
The immediate instinct: poll `Metadata` every second so the map is never more than a second old.

- **why that fails:** every client in a fleet of thousands would hammer the brokers with metadata requests that almost always return the same answer — and a second-old map is still stale for that second
- **the solution — cache, and refresh on evidence of staleness.** Kafka's design doc is explicit that metadata is cached and refreshed on error, not polled:

> "The client does not need to keep polling to see if the cluster has changed; it can fetch metadata once when it is instantiated, cache that metadata until it receives an error indicating that the metadata is out of date. This error can come in two forms: (1) a socket error indicating the client cannot communicate with a particular broker, (2) an error code in the response to a request indicating that this broker no longer hosts the partition for which data was requested."

The loop, in stages:

1. **Bootstrap**: try each bootstrap address in turn, send `Metadata` for the topics of interest (or for all topics, `null` at v1+).
2. **Route**: for each partition you care about, find `LeaderId`, translate it to a host and port through `brokerList`, and open (or reuse) a connection to that broker.
3. **On error, refresh**: an `errorCode` of `NOT_LEADER_OR_FOLLOWER` (6), `LEADER_NOT_AVAILABLE` (5) or `UNKNOWN_TOPIC_OR_PARTITION` (3), or a socket failure, means "throw the metadata away and fetch it again", then retry.
4. **Cache with a bound**: `metadata.max.age.ms` (default 300000 in the Java client) is a background refresh even without an error; `metadata.max.idle.ms` drops metadata for a topic nobody touched.

- **Example — the election from above, as the client sees it:**
  ```
  client → broker-2   Produce page-views/1                       (cached: leaderId 2, epoch 7)
  broker-2 → client   errorCode 6 NOT_LEADER_OR_FOLLOWER
  client → broker-1   Metadata [page-views]                      (any broker will do)
  broker-1 → client   partition 1  leaderId 3  leaderEpoch 8
  client → broker-3   Produce page-views/1                       (retry at the new leader)
  ```
  - newer responses can shorten this: `Produce` v10+ and `Fetch` v12+ name the new leader directly in a tagged `CurrentLeader` field, avoiding the `Metadata` round trip ([M8 §2 The leader's answer](../m8-producing/README.md#2-the-leaders-answer--the-produce-response), [M9 §1 Asking for records without spinning](../m9-consuming/README.md#1-asking-for-records-without-spinning--the-fetch-request))

Two practical rules:

- **The `leaderEpoch` you got must be echoed** in `Fetch` (`currentLeaderEpoch`, v9+) and `ListOffsets` (`currentLeaderEpoch`, v4+) and `Produce` (no per-partition epoch field; the `Produce` version is too old for one, which is why the broker fences produce with `NOT_LEADER_OR_FOLLOWER` plus the leader-epoch check on the batch). Echoing it lets the broker say `FENCED_LEADER_EPOCH` (74) rather than silently accept a request written to a stale leader.
- **One connection per broker, reused for everything.** "it should not generally be necessary to maintain multiple connections to a single broker from a single client instance (i.e. connection pooling)." Every API is multiplexed onto the same socket by `correlationId` ([M2 §3 Matching answers to questions](../m2-framing/README.md#3-matching-answers-to-questions--the-correlation-id-and-the-client-id)).

The map says who leads every partition, and the client knows how to keep it honest. But a consumer in a group, or a transactional producer, needs to find brokers that are not partition leaders of *its* topic at all.

> *"What does the `Metadata` map not tell a client — and where does it go for those answers?"*

## 6. What the map does not show
- **Where a consumer group's coordinator is.** That is `FindCoordinator` (key 10), and it is a separate lookup, answered by any broker ([M9 §5 Sharing partitions in a group](../m9-consuming/README.md#5-sharing-partitions-in-a-group--the-classic-group-protocol)).
- **Which broker is the transaction coordinator.** Same `FindCoordinator` call, with `coordinatorKeyType = 1` and the `transactionalId` as the key ([M8 §7 All or nothing across partitions](../m8-producing/README.md#7-all-or-nothing-across-partitions--transactions)).
- **Whether you are authorised** to read a topic. That comes back as `TOPIC_AUTHORIZATION_FAILED` (29) on the *data* request, or as an `ErrorCode` on the `Metadata` topic entry.
- **Any offset information.** Earliest, latest and offsets-by-timestamp all come from `ListOffsets` (key 2) — and `ListOffsets` must be sent to the **partition leader**, not to the coordinator and not to a random broker ([M9 §4 Where to start](../m9-consuming/README.md#4-where-to-start--listoffsets)).
- **The cluster's feature levels.** Those ride on `ApiVersions` ([M4 §3 Agreeing on versions before anything else](../m4-api-keys/README.md#3-agreeing-on-versions-before-anything-else--apiversions)), not on `Metadata`.

The client now holds a live, authenticated connection, a version map, and a cached cluster map — and it can reach the leader of any partition. The `Metadata` response used words we have only sketched in Origins: partitions, leaders, replica sets, in-sync replicas, leader epochs.

> *"Before writing a single byte, what exactly is a partition — what do its leader, ISR and epoch mean precisely, which offsets bound what anyone may read, when does a write count as durable, and what will the broker enforce if the client gets any of it wrong?"*

---

## Sources
- [Apache Kafka, "Protocol" guide](https://kafka.apache.org/protocol.html) — owns the wire protocol: framing, headers, types and versioning.
- [Kafka message schemas (`clients/src/main/resources/common/message`)](https://github.com/apache/kafka/tree/trunk/clients/src/main/resources/common/message) — owns the per-API request and response layouts.

**Verification note:** Split from `system-design/deep-applications/archive/kafka.md`. Claims are sourced inline and in [M18 §2 References](../m18-appendix/README.md#2-references); the limits of certainty are in [M18 §3 Notes on certainty](../m18-appendix/README.md#3-notes-on-certainty).
