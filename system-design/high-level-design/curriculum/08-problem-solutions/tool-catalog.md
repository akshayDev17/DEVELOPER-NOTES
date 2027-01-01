# HLD Tool Catalog — the building blocks for tool composition

🔙 [Back to Problem Solutions & Thought Trees](./README.md) · [Back to HLD master](../../README.md)

> **What this is**: the complete inventory of every design building block (**hld-tool**) in the HLD coursework — extracted module-by-module from all 22 module files (6 module READMEs + 16 sub-topic READMEs). **456 tools.**

---

## The mental model: list of tools → tool composition

You do not solve an HLD problem by *remembering a diagram*. You solve it by:

1. **Observe** the concrete thing (its verbs, its data, where it lives).
2. The **tree of thought** surfaces the sub-problems (each clarifying question is a fork).
3. Each sub-problem maps to a **tool** in this catalog.
4. You **compose** the tools into a diagram.

So this catalog is the *parts bin*. The tree-of-thought (in the sibling files) is the *assembly procedure*. You need both: a box of parts with no procedure is inert, and a procedure with no parts is hand-waving.

> **A tool is a *choice*, not a fact.** "Cassandra vs PostgreSQL" is a tool. "Poll vs push" is a tool. "Fan-out on write vs on read" is a tool. Every bullet below is something you pick *among alternatives*, and picking it has a cost and a reason.

**Total: 456 tools** — networking + scalability (195), database + distributed-theory (174), async + resiliency (87).

---

## 1. Networking Foundations

### 01-network-protocols

- **TCP** — Reliable, in-order byte-stream transport that detects loss via sequence numbers and repairs it by retransmission; the default for request/response traffic where loss or reordering is unacceptable.
- **UDP** — Minimal connectionless datagram transport with no delivery/order guarantee; used for single-request exchanges (DNS), media, or building a new transport (QUIC).
- **QUIC** — UDP-carried transport with per-stream reliability, congestion control and a TLS 1.3 handshake; avoids cross-stream head-of-line blocking.
- **HTTP/1.1** — Request/response protocol with persistent connections and optional pipelining; the baseline every client speaks.
- **HTTP/2** — Binary-framed, multiplexed HTTP over a single TCP connection with HPACK; removes the HTTP-layer response-order queue.
- **HTTP/3** — HTTP semantics mapped over QUIC streams; removes transport-layer head-of-line blocking across streams.
- **TLS 1.3** — Security layer between HTTP and TCP (integrated into QUIC) that prevents eavesdropping/tampering; adds a handshake round trip.
- **slow start** — Congestion-control phase that grows cwnd exponentially (one SMSS per ACK) until ssthresh.
- **congestion avoidance** — Congestion-control phase that grows cwnd linearly (~one segment per RTT) after ssthresh.
- **fast retransmit** — Retransmits a lost segment on the third duplicate ACK instead of waiting for the retransmission timer.
- **fast recovery** — Congestion-control behavior following fast retransmit that avoids collapsing to slow start.
- **AIMD (additive increase / multiplicative decrease)** — Linear increase with a multiplicative cut on loss, the stabilizing rule of congestion control.
- **TCP NewReno** — The loss-based congestion controller QUIC's own controller is "similar to"; a named variant.
- **Explicit Congestion Notification (ECN)** — Marks packets to signal congestion instead of relying on loss as the signal.
- **flow control** — Receiver-window (rwnd) mechanism protecting the receiver's buffer from overflow.
- **congestion control** — Sender-window (cwnd) mechanism protecting the network path from collapse.
- **retransmission timer (RTO)** — Timeout-based loss detection with a 1-second floor that decides tail losses.
- **selective acknowledgements (SACK)** — Acknowledge out-of-order segments so only the lost ones are retransmitted.
- **three-way handshake** — SYN / SYN-ACK / ACK connection setup that costs one extra round trip on a fresh connection.
- **TCP Fast Open (TFO)** — Places data in the SYN to save a round trip, but replayable (Experimental).
- **persistent connections (keep-alive)** — Reuse one TCP connection for many requests one-at-a-time.
- **HTTP pipelining** — Send several requests before their responses, but responses return in order (HTTP-layer HOL).
- **parallel connections** — Open several TCP connections per host to get request concurrency under HTTP/1.1.
- **stream multiplexing (HTTP/2 streams)** — Many bidirectional streams interleave frames over one connection.
- **HPACK** — HTTP/2 header compression that assumes a total ordering across streams (HOL-prone).
- **server push** — Optional HTTP/2 mode to push responses a client has not requested (disabled by Chrome by default).
- **priority signalling** — RFC 7540 stream-priority scheme, deprecated in RFC 9113.
- **HTTP/2 flow control** — Stream- and connection-level flow control managing contention over the shared TCP connection.
- **QPACK** — HTTP/3 header compression that avoids HPACK's total-order head-of-line blocking.
- **0-RTT handshake** — Send application data in the first flight; replayable and needs prior contact.
- **1-RTT handshake** — Combined transport + TLS 1.3 handshake with application data in the second flight.
- **connection migration (connection IDs)** — Let a QUIC connection survive IP/port changes such as NAT rebinding.
- **Alt-Svc** — Response header advertising an alternative (HTTP/3) endpoint for the same origin.
- **ALPN** — TLS extension whose `h3` token selects HTTP/3 on the QUIC connection.
- **HTTP/3 fallback to TCP** — Fall back to HTTP/2 over TCP when UDP is blocked (RFC 9114 SHOULD).

### 02-communication-paradigms

- **request/response** — One client message, one reply; the baseline shape holding no per-client state.
- **push** — Server sends a message the client did not just ask for.
- **pull** — Client asks for data; REST's default, making responses cacheable at web scale.
- **REST** — Resource-oriented HTTP API style built from constraints (stateless, cache, uniform interface); for browsers, third parties and read-heavy public APIs.
- **stateless** — Every request carries everything needed and session state stays on the client, so any instance can serve any request.
- **hypermedia (HATEOAS)** — "Hypermedia as the engine of application state"; the constraint that separates a resource-oriented API from true REST.
- **layered system** — Insert intermediaries (proxies, gateways, shared caches) without changing the interface.
- **gRPC** — Typed RPC framework over HTTP/2 with Protocol Buffers, deadlines and retries; for internal service-to-service calls.
- **Protocol Buffers (Protobuf)** — Compact binary interface-definition and message format with numbered fields; chosen for smaller typed wire payloads.
- **unary call** — One request, one response.
- **server streaming** — One request, a stream of responses.
- **client streaming** — A stream of requests, one response.
- **bidirectional streaming** — Two independent streams in one call.
- **gRPC-Web** — Browser-to-gRPC path through a proxy (e.g. Envoy) supporting only unary and server streaming.
- **WebSocket** — One two-way channel where both sides send at will; for chat/collaborative editing.
- **Server-Sent Events (SSE)** — One-way server push over plain HTTP (`text/event-stream`); for server-to-client feeds.
- **short polling** — Client polls on a timer and gets empty responses when nothing changed; cheapest when data is shared and cacheable.
- **long polling** — Server holds a request open until an event or timeout; ~1 transit average, >3 transits worst case.
- **deadline** — The point in time by which a call must finish.
- **timeout** — The duration from call start to deadline.
- **deadline propagation** — Convert the caller's remaining deadline into a downstream timeout to survive clock skew.
- **retry policy** — Configured `maxAttempts`, backoff and retryable status codes for gRPC retries.
- **exponential backoff** — Multiply the inter-retry delay by a backoff multiplier.
- **jitter** — Random spread (±20%) on retry/reconnect delay to avoid synchronized storms.
- **retry throttling** — Per-server token bucket (`maxTokens`, `tokenRatio`) that pauses retries under sustained failure.
- **transparent retry** — Retry only calls gRPC is certain no server processed.
- **sticky sessions** — Route every request of a session to the process that owns it.
- **client-side load balancing** — The client picks a backend itself, an alternative to sticky or L4 balancing.
- **Redis Pub/Sub** — At-most-once fan-out bus that silently drops messages a subscriber cannot handle.
- **Redis Streams** — Persisted, at-least-once stream alternative that survives disconnects.
- **truncated binary exponential backoff** — Reconnect backoff with a randomized first delay and growing later delays.
- **Last-Event-ID** — Client reports its last event id on SSE reconnect so the server can replay.
- **keep-alive comment** — Periodic SSE comment line to stop legacy proxies from timing out the stream.
- **bounded replay buffer (ring buffer)** — Cap SSE replay at a fixed number of flushes; clients older than it get a snapshot.
- **snapshot-and-gap resync** — Send a cached snapshot when a client's id predates the replay buffer.
- **conditional request (ETag / If-None-Match / 304)** — Revalidate a cached representation without resending the body.
- **Cache-Control: no-cache** — Suppress caching of poll responses so each poll reaches the source.
- **idempotency key** — Client-generated token the server stores so a repeated request returns the original result.
- **SSE down + REST up** — Push updates over SSE while client actions go over ordinary POST requests.
- **small push + cached GET** — Push a "something changed" signal, then fetch the payload through the cacheable path.
- **L4 (transport-level) load balancing** — Copy HTTP/2 frames connection-to-connection, pinning a chatty client's streams on one backend.
- **L7 (application-level) load balancing** — Parse HTTP/2 and spread one client's streams across backends.

### 03-edge-infrastructure

- **DNS (Domain Name System)** — Maps names to addresses through a hierarchy of caches with delegation.
- **stub resolver** — The OS/browser resolver that cannot resolve alone and depends on a recursive resolver.
- **recursive resolver** — Walks the delegation chain and caches what it learns.
- **authoritative server** — Answers queries about a zone from local knowledge.
- **delegation (NS records)** — Parent zone hands a child zone to its name servers via NS.
- **A record** — IPv4 host address; the record a failover flips.
- **CNAME** — Canonical-name alias; how a CDN hostname attaches to your name, but cannot sit at the zone apex.
- **negative caching (NXDOMAIN)** — Cache "no such name" answers for a TTL from the SOA MINIMUM field.
- **TTL** — Maximum lifetime of a cached answer; the dial between freshness, load and agility.
- **DNS round-robin** — One name maps to several A values to spread first choice (not a real balancer).
- **simple routing (Route 53)** — Returns all values in random order with no health checks.
- **multivalue answer routing** — Return up to eight health-checked records.
- **Geo-DNS (geolocation routing)** — Authoritative server answers per the query's (resolver's) location.
- **EDNS Client Subnet (ECS)** — Carry a truncated client-address prefix so answers are per user, not per resolver.
- **health checks (DNS failover)** — Probe endpoints and flip records after interval × failure threshold.
- **serve-stale** — Serve an expired record when the authoritative side is unreachable.
- **DDoS scrubbing** — Filter attack traffic before it reaches the origin, using DNS to redirect traffic during an attack.
- **Anycast** — Advertise one address from many nodes so routing delivers each packet to a nearby node.
- **BGP (route advertisement/withdrawal)** — The routing protocol that announces and withdraws anycast routes.
- **CDN (content delivery network)** — Distributed caches near users that serve content from the lowest-latency location.
- **point of presence (PoP / edge location)** — One CDN cache site.
- **pull (on-demand) caching** — Fetch from origin on a miss and cache for next time.
- **push / predeployment** — Pre-populate CDN content as part of the build.
- **regional edge caches (tiering)** — Upper cache tier between POPs and origin with larger caches.
- **Origin Shield** — Single extra cache layer so all requests reach the origin from one location (~one origin request per object).
- **Tiered Cache (Cloudflare)** — Lower/upper cache tiers that concentrate origin connections into few datacenters.
- **parent cluster (Akamai)** — Edge cluster asks a parent cluster rather than the origin.
- **cache hit ratio** — Share of requests a cache answers from its stored copy.
- **cache key** — Request attributes deciding whether two requests share a cached copy.
- **request collapsing (CloudFront)** — Coalesce same-key concurrent misses into one origin fetch.
- **proxy_cache_lock (Nginx)** — Allow only one request at a time to populate a new cache element.
- **invalidation (purge)** — Remove a file from edge caches before it expires.
- **versioned file names** — Serve new content under a new (content-hashed) URL instead of purging.
- **persistent origin connections** — CDN keeps connections to the origin to cut fetch latency.
- **max-age** — Response is fresh while its age is below N seconds.
- **s-maxage** — Shared-cache override of max-age/Expires.
- **no-cache** — Stored response may not be reused without validating with the origin.
- **no-store** — Cache must not store any part of the request/response.
- **private / public** — Restrict storage to a private cache vs allow shared storage.
- **must-revalidate / proxy-revalidate** — Once stale, may not be reused without validation.
- **stale-while-revalidate** — Serve a stale response while revalidating in the background.
- **stale-if-error** — Serve a stale response when the origin errors.
- **CDN-Cache-Control** — Edge-only cache directives separate from other caches.
- **heuristic freshness** — Infer expiry from Last-Modified when no explicit expiry is given.
- **conditional request (If-None-Match / 304)** — Validate a stale response cheaply and reuse it on 304.
- **reverse proxy / gateway** — Intermediary acting as origin for the outbound connection while forwarding inbound.
- **API gateway** — Reverse proxy plus API-level policy (routing, auth, throttling, aggregation).
- **TLS termination** — End client TLS at the gateway, then re-encrypt a separate leg to the backend.
- **authentication at the edge** — Gateway authenticates on behalf of backend services.
- **JWT (JSON Web Token)** — Token the gateway validates (signature, expiry, audience).
- **token bucket** — Throttling algorithm the gateway uses (best-effort, not a hard ceiling).
- **rate limiting** — Cap requests keyed on client identity.
- **routing (path/host)** — Route by longest path prefix or Host header to the right service.
- **round-robin (instance pick)** — Rotate across service instances behind the gateway.
- **request aggregation** — Combine several backend calls into one client call.
- **protocol translation** — Proxy between HTTP and non-HTTP backend protocols.
- **Envoy** — L3/L4 + L7 proxy used at the edge or as a service mesh.
- **Nginx** — Reverse proxy to HTTP and non-HTTP servers.
- **Kong Gateway** — Extensible gateway in front of RESTful APIs.
- **Amazon API Gateway** — Managed service for REST/HTTP/WebSocket APIs.
- **connection draining / graceful shutdown** — Stop new requests and let in-flight finish before removing an instance.
- **read timeout / connect timeout** — Bound how long a stall holds a proxy connection.
- **retry (proxy_next_upstream)** — Pass to the next server on error/timeout; guards non-idempotent methods.
- **connection pooling** — Reuse upstream connections to cut per-request setup.
- **Forwarded header** — Disclose the original client address (untrustworthy, spoofable).
- **Zero Trust** — "Network location alone does not imply trust"; re-verify identity at the service.

---

## 2. Scalability Building Blocks

### load-balancing

- **load balancer** — Distributes requests across a server pool so no single instance is overwhelmed.
- **scale-out** — Add machines to gain capacity behind the balancer.
- **failover** — A dead server is skipped and the rest absorb its load.
- **L4 load balancing** — Route at transport level on IP/port without inspecting content; fast but content-blind.
- **L7 load balancing** — Parse HTTP and route on URL/headers/cookies; enables content-aware routing, SSL termination, sticky sessions.
- **NAT** — L4 technique (dst_ip:dst_port) for packet-level spreading.
- **round robin** — Cycle through servers in order; simple and even but ignores load differences.
- **weighted round robin** — Serve proportional to a per-server weight (e.g. 3:1:1).
- **least connections** — Send to the server with the fewest active connections; best for variable-duration requests.
- **IP hash** — Hash client IP so the same client lands on the same server (affinity without cookies).
- **consistent hashing** — Place servers on a hash ring and map keys to the next clockwise node, so only ~K/N keys remap on change.
- **hash ring** — The circular layout servers occupy in consistent hashing.
- **virtual nodes** — Several ring positions per server so unevenly-hashed nodes still balance.
- **modulo hashing** — Naive hashing where ~all keys remap when the server count changes.
- **least response time** — Send to the fastest responder (fewest connections + lowest latency).
- **health checks** — Periodically probe servers (TCP connect / HTTP GET / app probe) and remove unhealthy ones from rotation.
- **recovery** — A passing probe puts a recovered server back into rotation.
- **graceful draining** — Stop new requests but let in-flight requests finish before removal.
- **SSL termination / TLS offload** — Terminate TLS at the balancer (single entry point).
- **sticky sessions** — Keep a session's requests on the same server (L7 capability).
- **path rewrites** — Rewrite request paths at L7.
- **content-aware routing** — Route by URL path/headers/cookies (L7).
- **canary / rolling deployments** — Shift traffic gradually using the single entry point.
- **NLB / ALB** — AWS Network Load Balancer (L4) vs Application Load Balancer (L7).
- **Nginx / Envoy** — L7 load-balancing proxies.

### distributed-caching

- **cache** — Store hot data in fast storage in front of slow storage to cut latency and offload the DB.
- **Redis** — In-memory store used as a distributed cache.
- **Memcached** — In-memory key-value store used as a cache.
- **Redis Cluster** — Redis deployed in cluster mode for sharded caching.
- **multi-layered caching** — Cache at every layer (CDN → L7 → app → DB buffer pool), each absorbing its share.
- **DB buffer pool** — The database's own in-memory cache layer.
- **cache-aside (lazy loading)** — Read cache first, populate on miss, invalidate on write; simple and only stores what is read.
- **write-through** — Write cache then synchronously write DB; always consistent but slow writes.
- **write-behind (write-back)** — Write cache and asynchronously drain to DB in batches; fast writes but risk of loss.
- **refresh-ahead** — Reload an entry shortly before TTL expiry to avoid the miss spike.
- **pre-warming** — Refresh a hot key before it expires (refresh-ahead applied to one key).
- **invalidation** — Remove/expire a cache entry on write (cache-aside's write path).
- **LRU** — Evict the least-recently-used entry; the good default for recency.
- **LFU** — Evict the least-frequently-used entry; good for stable popularity but can pin stale items.
- **FIFO** — Evict the oldest-inserted entry; naive, ignores usage.
- **TTL-based eviction** — Evict when the entry's time-to-live expires; enforces freshness alongside any policy.
- **random eviction** — Evict an arbitrary entry; decent under uniform access.
- **decay / aging** — Age LFU counts so stale popular items can eventually leave.
- **allkeys-lru** — Redis default eviction policy (LRU over any key).
- **cache breakdown / thundering herd (dogpile)** — A hot key expires and concurrent requests all miss and hammer the DB.
- **mutex / single-flight** — Only one request refreshes the cache while others wait or serve stale.
- **cache penetration** — Requests for nonexistent keys miss every time and hit the DB.
- **negative caching (cache the null)** — Cache an empty/null result with a short TTL.
- **Bloom Filter** — Fast "definitely not in set" check in front of the cache; false positives possible, false negatives impossible.
- **cache avalanche** — Many keys expire at once, producing a wall of simultaneous misses.
- **TTL jitter** — Add random jitter (TTL + rand) so expirations spread out.
- **two-level cache (local + shared)** — Local plus shared cache to survive a shared-cache restart.

---

## 3. Database Architectures, Storage & Partitioning

### storage-engines

- **B-Tree** — Page-based index with sorted keys and in-place updates, read-optimized for point lookups and range scans.
- **B+Tree** — B-Tree variant that stores data only in leaf pages (chained into a sorted linked list) to maximize fanout. (Alt: B-Tree)
- **LSM-Tree (Log-Structured Merge-Tree)** — Append-only, write-optimized engine that buffers writes in a memtable, flushes immutable SSTables, and compacts in the background.
- **Write-Ahead Log (WAL / redo log)** — Append-only log fsynced before any mutation so committed changes survive a crash.
- **Memtable** — In-memory sorted write buffer flushed to disk as an SSTable when full.
- **SSTable (Sorted String Table)** — Immutable, sorted, segmented on-disk file (data blocks + index block + Bloom filter + footer) that is always consistent.
- **Skiplist** — In-memory sorted structure used to hold the LSM memtable. (Alt: red-black tree)
- **Red-black tree** — In-memory sorted tree alternative for the memtable. (Alt: skiplist)
- **Tombstone** — A delete marker written as a newer version that shadows older values until compaction reclaims them.
- **Bloom filter** — Probabilistic membership filter (false positives allowed, never false negatives) that skips SSTable reads for absent keys.
- **Compaction (k-way merge)** — Background merge of sorted runs that keeps the newest version of each key and drops superseded versions and tombstones.
- **Leveled compaction** — Fixed-size levels growing ~10× per level merged upward for low write amp / better reads (RocksDB/LevelDB). (Alt: size-tiered)
- **Size-tiered compaction** — Merges similar-sized SSTables when a tier fills, favoring write bursts at higher write amp (Cassandra default). (Alt: leveled)
- **Clustered index** — Table rows stored in the primary-key B+Tree leaves so a PK lookup is one descent (InnoDB).
- **Secondary index** — Index leaf pages store (key → PK), costing a second descent to reach the row.
- **Covering index** — Index that holds every column a query needs so reads never touch the table heap.
- **Group commit** — Batch N commits into one fsync to pay one disk sync per batch instead of per transaction.
- **fsync** — Force the OS page cache to disk; the durability-vs-throughput knob behind WAL ordering.
- **ARIES** — Write-ahead-log recovery scheme with LSNs that redoes committed and undoes uncommitted transactions after a crash.
- **Write / Read / Space Amplification** — The three trade-off metrics (bytes written, storage reads, extra space) every engine pays and cannot minimize all at once.

### database-types

- **Relational database (SQL)** — Rigid DDL-enforced schema with ACID, JOINs and secondary indexes, chosen for money/orders/ad-hoc queries.
- **Key-Value store (KV)** — O(1) exact-key lookups over schema-less opaque values, chosen for cache/sessions/leaderboards/rate limiting/locks.
- **Document store** — Self-contained hierarchical JSON/BSON documents with flexible per-document schema and query-inside-value.
- **Wide-Column store** — A sorted map of partition key + clustering columns modeled one-table-per-query, write-optimized (LSM) for petabyte write-heavy workloads.
- **Graph database** — Nodes/edges/properties with index-free adjacency for O(degree) traversals (social, fraud, recommendation, routing).
- **Search engine** — Inverted index + relevance scoring for sub-linear full-text search and log analytics.
- **NewSQL** — SQL + ACID + horizontal scale via automatic sharding and consensus (2PC over Paxos/Raft).
- **Row-oriented storage (OLTP)** — Rows stored contiguously for many small reads/writes touching a few rows. (Alt: columnar)
- **Columnar storage (OLAP)** — Columns stored contiguously for compression + full-column scans/aggregates (warehouses). (Alt: row-oriented)
- **ACID transactions** — Atomicity/consistency/isolation/durability guarantee for money, orders and inventory.
- **MVCC (Multi-Version Concurrency Control)** — Postgres isolation mechanism for concurrent readers/writers.
- **JSONB** — A document store inside a relational DB for "mostly relational with one flexible blob".
- **GIN index (jsonb_path_ops)** — Index type enabling queries into JSONB columns.
- **Sort keys (DynamoDB)** — Range-within-partition key that adds ordered scans to a KV store ("KV+").
- **GSI / LSI (secondary indexes)** — DynamoDB global/local secondary indexes for alternate access paths.
- **In-memory store (Redis/Memcached)** — RAM-resident for sub-ms latency at limited, volatile capacity. (Alt: disk-backed DynamoDB)
- **RDB / AOF** — Redis persistence modes (snapshot / append-only file).
- **Rich data structures (Redis: strings, hashes, lists, sets, sorted sets, bitmaps, streams)** — In-value primitives (leaderboards, feeds) that replace a query engine.
- **INCR / EXPIRE (atomic counter + TTL)** — Atomic increment and time-to-live primitives for rate limiting and session expiry.
- **LRU eviction** — Least-recently-used cache eviction policy for a bounded KV store.
- **Single-key atomic ops (Redis MULTI / DynamoDB item transactions)** — Atomic multi-command on one key when multi-key ACID is overkill.
- **Aggregation pipeline (MongoDB)** — $match→$group→$sort→$project map-reduce-style analytics over documents.
- **Embedding vs referencing** — Document modeling choice: embed bounded read-together data, reference shared/unbounded data (via $lookup).
- **$lookup** — Join across referenced documents.
- **Index-free adjacency** — Graph storage where edges live with nodes so a hop costs O(degree), independent of graph size.
- **Cypher** — Graph pattern-matching query language for path/traversal queries.
- **BFS / DFS traversal** — Breadth/depth-first graph traversal used under multi-hop queries.
- **Inverted index** — Term → posting-list mapping that makes full-text lookup sub-linear.
- **Posting list** — DocIDs + positions stored per term for intersection and ranking.
- **Analysis / tokenization pipeline** — Lowercase, stop-word removal, stemming/lemmatization, synonyms, n-grams applied at index time.
- **BM25** — Relevance scoring via saturated term frequency, inverse document frequency and doc-length normalization. (Alt: tf-idf)
- **Near-real-time (NRT) refresh / segments** — Immutable segments committed on a ~1s refresh interval and merged in the background.
- **Aggregations (terms, date_histogram, percentiles)** — Analytics run over the inverted index.
- **2PC (Two-Phase Commit)** — Prepare/commit protocol for multi-shard distributed transactions in NewSQL.
- **Paxos / Raft consensus** — Synchronous replication of every write so commits are durable across replicas in NewSQL.
- **Automatic sharding (Spanner splits / CockroachDB ranges / TiDB regions)** — Ranges that split/merge/rebalance automatically.
- **TrueTime** — GPS + atomic-clock bounded clock uncertainty Spanner uses for external consistency.
- **External consistency** — Spanner's linearizable global-transaction guarantee.
- **Tunable quorum consistency (ONE / QUORUM / ALL)** — Per-operation consistency knob for wide-column stores.
- **Last-write-wins (LWW)** — Timestamp-based conflict resolution for wide-column stores.
- **Consistent hashing + virtual nodes** — Ring-based placement for wide-column horizontal scale.
- **Polyglot persistence** — Choose a different store family per access pattern, integrated via IDs.
- **Event log / message queue (Kafka + consumer)** — Sibling alternative for append-only message streams.

### scaling-partitioning

- **Vertical scaling (scale up)** — Buy a bigger machine; trivial but bounded, non-linearly expensive, single point of failure.
- **Horizontal scaling (scale out)** — Add machines for near-linear capacity at the cost of distributed complexity.
- **Replication** — Keep copies on multiple nodes for availability, read scaling, latency and durability.
- **Single-leader (master-slave) replication** — One leader accepts writes and followers apply the same operations in order. (Alt: multi-leader / leaderless)
- **Multi-leader replication** — Multiple nodes accept writes and replicate leader-to-leader (multi-DC, offline-first, collaborative editing).
- **Leaderless (Dynamo-style) replication** — Any replica accepts reads/writes with no leader (Dynamo/Cassandra/Riak).
- **Statement-based replication** — Forward the SQL statement itself; breaks on non-determinism. (Alt: WAL shipping / logical log)
- **WAL shipping** — Ship the storage-engine's write-ahead-log bytes; tightly coupled to storage format.
- **Logical (row-based) replication** — Ship logical change records (MySQL binlog row format), decoupled for CDC/warehouses.
- **Synchronous replication** — Leader blocks the commit until a follower acks, for zero data loss. (Alt: async / semi-sync)
- **Asynchronous replication** — Leader commits locally and followers catch up; low latency but stale reads / possible lost acks.
- **Semi-sync replication** — One synchronous follower, the rest async.
- **Read-your-writes consistency** — Route a user's own reads to the leader (or a caught-up replica) so they see their writes.
- **Monotonic reads** — Pin each user to a single replica (sticky session / hash on user id) so reads never go backwards.
- **Consistent-prefix (causal) reads** — Keep causally related writes on one partition or track dependencies with Lamport clocks / version vectors.
- **Lamport clock** — Scalar logical clock for causal dependency tracking.
- **Version vector** — Per-replica counter vector for causal dependency tracking. (Alt: Lamport clock)
- **Last-write-wins (LWW)** — Resolve write conflicts by newest timestamp, silently dropping the older write.
- **Merge / CRDT** — Resolve conflicts by combining values so merges are commutative and convergent.
- **Explicit conflict handling** — Record the conflict and surface it to the application/user.
- **Quorum read/write (R + W > N)** — Write acked by W replicas and read valid by R replicas so the two sets intersect on ≥1 replica.
- **Read repair** — A read writes the newest value back to stale replicas.
- **Hinted handoff** — Another node temporarily accepts a down replica's writes and replays them on return.
- **Sloppy quorum** — Accept writes on any N nodes during a partition for higher availability.
- **Anti-entropy / Merkle tree** — Background reconciliation using per-range hashes to transfer only divergent ranges.
- **Sharding (horizontal partitioning)** — Split the dataset across nodes so each holds a disjoint subset, scaling writes and storage.
- **Range-based partitioning** — Split keys into sorted contiguous ranges; cheap range scans but hot spots. (Alt: hash / directory)
- **Hash-based partitioning** — Shard = hash(key) % N for even distribution, destroying ordering (scatter-gather scans).
- **Directory-based partitioning** — A lookup service maps key → shard for flexible rebalancing (extra hop + SPOF).
- **Local (document-partitioned) secondary index** — Index stored with the data partition; writes local but reads scatter-gather.
- **Global (term-partitioned) secondary index** — Index partitioned by indexed value; fast point lookup but two-partition writes (DynamoDB GSI).
- **Salting** — Append a random suffix to a hot key and spread it across shards (fan-out reads).
- **Compound / prefix keys** — user_id:timestamp to spread a hot user while keeping per-user range scans.
- **Split the hot shard** — Divide an over-hot partition into smaller ranges to spread load.
- **Cache the hot key** — Serve the hot item from a cache to keep the underlying shard cold.
- **Consistent hashing (hash ring)** — Hash nodes and keys onto a circle so membership changes move only ~1/N keys.
- **Virtual nodes (vnodes)** — Many ring positions per physical node to smooth balance and enable gradual rebalancing.
- **Jump consistent hash** — Memoryless O(log n) consistent hash with O(1) memory (buckets numbered 0..N-1).
- **Murmur3 partitioner** — Cassandra's hash partitioner.
- **CRC16 (16,384 slots)** — Redis Cluster's hash-based slot assignment.
- **Mod-N hashing (hash(key) % N)** — The naive placement whose mapping depends on N, remapping nearly all keys on membership change.
- **Cache (Redis/Memcached)** — Read-scaling lever for hot reads.
- **Read replicas (read-only copies)** — Read-scaling lever via async replication.
- **Async write path / batching / queue** — Absorb writes asynchronously before sharding becomes necessary.

---

## 4. Distributed Systems Theory

### fundamental-theorems

- **CAP theorem** — During a network partition a system can be consistent or available, never both at the same instant.
- **PACELC theorem** — Extends CAP: under Partition choose A/C; Else choose Latency/Consistency.
- **CP systems** — Reject writes when quorum is lost, preferring consistency (HBase, ZooKeeper, Raft/Paxos stores).
- **AP systems** — Accept writes everywhere and sync later, preferring availability (Cassandra, DynamoDB, CouchDB).
- **Majority quorum (strict majority)** — Any two majorities overlap on ≥1 node to prevent split-brain, tolerating up to N/2 failures.
- **EL (else-latency) choice** — Favor low-latency eventually-consistent reads in normal operation (DynamoDB default, async replication).
- **EC (else-consistency) choice** — Favor consistent reads at higher latency in normal operation (synchronous replication, QUORUM).
- **Tunable consistency (QUORUM vs ONE)** — Per-operation C-vs-L knob (Cassandra).

### 02-consistency-models

- **Linearizability** — Each operation takes effect atomically at a point between its invocation and response, respecting real-time order.
- **Sequential consistency** — A single total order respecting each process's program order, without a real-time clause (Lamport).
- **Causal consistency** — Causally related operations appear in the same order everywhere; concurrent ops may differ.
- **Eventual consistency** — If updates stop, all replicas eventually return the last value (a liveness property).
- **Causal+ (COPS)** — Causal consistency plus convergent conflict handling.
- **Real-time causal (RTC)** — Stronger causal variant with a real-time clause.
- **Happened-before relation** — The causal order built from process order, message send/receive, and transitivity.
- **Lamport clock** — Scalar logical clock with the clock condition (a→b ⇒ C(a)<C(b)) that cannot distinguish concurrency.
- **Vector clock** — Per-process counter vector whose comparison decides happened-before vs concurrent (the isomorphism Lamport clocks lack).
- **Version vector** — Vector clock applied per-object across replicas to detect write conflicts.
- **Dotted version vector** — Riak's recommended sibling-detection form.
- **Compare-and-set (CAS)** — Single-key linearizable primitive via leader or consensus.
- **Multi-Paxos** — Leader election + consensus per partition (DynamoDB replication).
- **Paxos** — Consensus protocol used for Cassandra's linearizable lightweight transactions.
- **Strongly consistent read (ConsistentRead)** — DynamoDB's opt-in linearizable read vs its default eventual read.
- **sync request (ZooKeeper)** — Force a client to read the latest committed value before a read.
- **Read-your-writes** — Session guarantee that a client never sees a value older than its own write.
- **Session consistency** — Read-your-writes held for the session's duration.
- **Monotonic reads** — Once a value is seen, later reads never return an earlier one.
- **Monotonic writes** — A process's writes are serialized.
- **Writes follow reads** — MongoDB causal-session guarantee.
- **Sticky sessions (stickiness)** — Pin a client to the same server so session guarantees hold through partitions.
- **Version token** — Client keeps its last-write version and discards older reads (read-your-writes without a linearizable read).
- **Last write wins (LWW)** — Keep the write with the highest timestamp, silently dropping the other.
- **Siblings (via version vectors)** — Keep all concurrent versions and hand them to the application to merge.
- **CRDT (conflict-free replicated data type)** — Data type whose merge is deterministic so replicas converge by construction.
- **State-based CRDT** — Replicas exchange state and merge via a join semilattice.
- **Operation-based CRDT** — Replicas broadcast effector operations (causal/commutative/idempotent delivery).
- **Join semilattice** — Partial order where every pair has a least upper bound, the convergence basis for state-based CRDTs.
- **G-Counter (grow-only counter)** — State-based CRDT counter supporting only increments.
- **PN-Counter (positive-negative counter)** — Two-array CRDT counter supporting decrements.
- **LWW register** — CRDT register (value + timestamp) where the larger timestamp wins.
- **CRDT Set (add-wins / remove-wins / last-writer-wins)** — Set CRDT whose concurrent add/remove outcome is a design choice.
- **Add-wins set** — Concurrent add beats remove.
- **Remove-wins set** — Concurrent remove beats add.
- **Bounded counter** — Eventually-consistent counter that enforces numeric invariants.
- **Tombstones (CRDT)** — Deletion markers CRDTs keep, growing metadata linearly.
- **Riak CRDT data types (flags, registers, counters, sets, maps, hyperloglogs)** — Convergent data types offered by Riak.
- **x86-TSO (Total Store Order)** — x86 memory model with a per-processor store buffer, weaker than sequential consistency.

### distributed-transactions-consensus

- **2PC (Two-Phase Commit)** — Atomic commit protocol (Prepare/vote, Commit/Abort) guaranteeing every participant ends on the same outcome.
- **XA (X/Open XA)** — Industrial 2PC standard (xa prepare / xa commit / xa abort).
- **3PC (Three-Phase Commit)** — Adds a pre-commit phase so participants can abort unilaterally (non-blocking-ish).
- **Saga pattern** — Long-lived transaction as a sequence of local transactions, each with a compensating transaction.
- **Orchestrated saga** — Central orchestrator/state machine drives each step (SPOF, easier to reason).
- **Choreographed saga** — Services react to events with no central coordinator (harder to trace).
- **Compensating transaction** — A transaction that undoes a prior step's effects.
- **Raft** — Replicated-state-machine consensus (Leader/Follower/Candidate) designed for understandability.
- **Leader election (Raft)** — Randomized election timeouts + RequestVote + term to pick a leader.
- **Log replication (Raft)** — AppendEntries RPCs; an entry commits once a majority acks.
- **Randomized election timeouts** — Backoff that makes split votes rare and self-healing.
- **Paxos** — Single-decree consensus (Prepare/Promise, Accept/Accepted); higher-numbered proposals win.
- **Multi-Paxos** — Paxos run per log slot with a distinguished leader skipping Phase 1.
- **Distributed locking** — Mutual exclusion across nodes with liveness/fairness and crash-safety.
- **TTL / lease** — Auto-expiry on a lock so a crashed holder cannot hold it forever.
- **Redlock** — Acquire a lock on a majority of N independent Redis nodes within a validity window.
- **Fencing token** — Monotonically increasing token the resource checks to reject stale writers.
- **Lease / failure detector** — Redlock reinterpreted as a bounded-availability lease rather than strict mutual exclusion.
- **ZooKeeper ephemeral znode** — Auto-deleted on session death for crash-safe locks.
- **Sequential znode** — FIFO ordering for fair lock queues (each waiter watches the previous node).

---

## 5. Asynchronous Processing

### message-brokers

- **Message broker** — A "shock absorber" that sits between producers and consumers to decouple them, buffer bursts, and absorb backpressure.
- **RabbitMQ (AMQP)** — A "smart broker, dumb consumer" that does the routing and per-message delivery with acks; choose for task distribution, work queues, and RPC-style request-response with complex routing.
- **Apache Kafka** — A "dumb broker, smart consumer" append-only distributed commit log with replay and consumer groups; choose for stream processing, event buses, audit logs, and data pipelines.
- **AWS SQS** — A fully managed, zero-ops queue with at-least-once delivery; choose as the default for AWS-native decoupling.
- **Exchange** — Routes a published message to queues according to its type. (Alt: direct / fanout / topic)
- **Routing key** — The address the exchange uses to match a message to bindings.
- **Binding** — Connects an exchange to a queue with a routing pattern.
- **Queue** — Holds messages until a consumer fetches and acknowledges them.
- **Message acknowledgment (ack)** — Lets the broker redeliver a message if the consumer crashes before acking. (Alt: nack / reject)
- **Dead-lettering** — A nacked/rejected message is sent to a dead-letter queue instead of being redelivered indefinitely.
- **Durable queue** — Survives a broker restart when paired with persistent messages. (Alt: transient queue)
- **Topic** — A named stream that splits into partitions for parallelism.
- **Partition** — An ordered log within a topic, giving strict per-partition ordering.
- **Consumer group** — Assigns each partition to exactly one consumer so a group scales up to the partition count, while independent groups each read the full stream.
- **Offset** — The consumer-owned bookmark that enables replay from any point in the retained log.
- **Commit log** — The append-only, ordered, immutable record Kafka retains by time/size instead of deleting on consumption.
- **Zero-copy transfer (sendfile)** — Serves data straight from the page cache with no userspace copies, a key source of Kafka's high throughput.
- **Visibility timeout** — The SQS window during which a fetched message stays hidden before becoming visible again if not deleted.
- **Standard queue** — Best-effort ordering, very high throughput, at-least-once delivery. (Alt: FIFO queue)
- **FIFO queue** — Strict ordering and exactly-once processing via a dedup window, at capped throughput.
- **Fan-out (pub/sub, SNS → SQS)** — Broadcasts one message to many consumers/queues.

### delivery-semantics

- **Delivery semantics** — The guarantee of how many times a message can be delivered/processed between producer and consumer.
- **At-most-once** — Message may be lost but never duplicated; the cheapest guarantee for loss-tolerant data.
- **At-least-once** — Message may be duplicated but never lost; the most common default in real systems.
- **Exactly-once** — Each message takes effect exactly once end-to-end; the hardest guarantee.
- **Exactly-once effect** — The practical reading: at-least-once delivery + idempotent consumer + dedup = exactly-once from the application's viewpoint.
- **True exactly-once** — Cross-system atomicity of the side effect and the "already processed" marker.
- **Retry + acks** — Producer retries sends and broker redelivers unacked messages to achieve at-least-once.
- **Idempotent consumer** — Turns a redelivery into a no-op instead of a second side effect.
- **Deduplication ID** — A unique key (order_id / event_id) the consumer stores to skip anything already seen.
- **Atomic transaction (effect + dedup)** — Writes the side effect and the processed marker in one transaction so both commit or neither.
- **Kafka transactional producer/consumer** — `enable.idempotence` gives per-partition dedup, transactions span partitions for atomic consume-process-produce, and read-committed consumers see only committed records.
- **Distributed transaction** — The expensive coordination (Kafka transactions or DB-level atomicity) behind true cross-system exactly-once.

### event-driven-patterns

- **CQRS** — Splits the write model (commands) from the read model (queries) so each scales and optimizes independently.
- **Command (write model)** — Normalized, transaction-friendly side that validates and enforces invariants.
- **Query (read model)** — Denormalized, pre-joined, cached projections optimized for reads.
- **Materialized view / read projection** — The read-side shape (e.g., an order-summary dashboard) rebuilt from events.
- **Event Sourcing** — Stores the immutable, chronological sequence of events instead of the current state.
- **Event log** — The append-only stream of facts that is the source of truth.
- **Replay** — Re-runs events to rebuild an entity's current state or correct derived state after a bug.
- **Projection** — The derived current state rebuilt by replaying events.
- **Compensating event** — Corrects an error by appending a new event rather than editing history.
- **Event schema evolution** — The discipline of keeping old events replayable against new code.
- **Snapshot** — A periodic state checkpoint that mitigates event-store growth.
- **Change Data Capture (CDC)** — Streams database mutations (inserts/updates/deletes) outward by reading the write-ahead log.
- **Write-ahead log (WAL)** — The DB's own ordered, authoritative record that CDC tails with no polling and no dual-writes.
- **Debezium** — Tails the MySQL binlog / Postgres WAL and publishes change events to Kafka.
- **Dual-writes** — The application-level writes CDC avoids because they can diverge.

---

## 6. Resiliency, Reliability & Observability

### resilience-patterns

- **Circuit breaker** — Fast-fails calls to an unhealthy dependency so its outage does not cascade; a three-state machine. (Alt: CLOSED / OPEN / HALF-OPEN)
- **Rate limiting / throttling** — Protects a service from overuse by capping requests.
- **Token bucket** — A bucket of capacity B refilled at r tokens/sec bounds burst size and caps steady-state rate.
- **Leaky bucket** — Fixed-rate outflow through a queue/buffer that smooths bursts for perfectly even pacing.
- **Sliding window log** — Admits a request only if fewer than `limit` timestamps fall in the last window (exact but memory-heavy).
- **Distributed rate limiter** — Shares counters across server instances (typically Redis + Lua scripts for an atomic check-and-increment) so the global rate can't be exceeded N×.
- **Exponential backoff** — Grows the retry delay exponentially (`delay = base * 2^attempt`).
- **Random jitter** — Randomizes each retry delay (full jitter: uniform in `[0, delay]`) so clients don't retry in lockstep.
- **Thundering herd** — The simultaneous retry burst caused by identical delays across N clients, which jitter spreads out.
- **Idempotency key** — A unique per-operation key that lets the server deduplicate retried requests.
- **Bulkhead** — Isolates per-dependency resources (thread/connection/queue pools) so a failing feature exhausts only its own pool. (Alt: shared pool / per-dependency pools)
- **Dead letter queue (DLQ)** — Holds messages that fail after a bounded number of retries for inspection, fixing, and replay.
- **Poison message** — A malformed or repeatedly failing message routed to the DLQ.
- **Dead Letter Exchange / channel** — The broker feature that routes failures (RabbitMQ DLX, AWS SQS DLQ, Kafka dead-letter topics); the EIP "Dead Letter Channel".

### telemetry-observability

- **Metrics** — Aggregated time-series measurements `(value, timestamp)` that can be graphed and alerted on.
- **Counter** — A monotonically increasing total where only the rate between scrapes matters.
- **Gauge** — The current value of something that can go up and down (queue depth, memory usage).
- **Histogram** — The distribution of observations in pre-defined buckets, from which percentiles are derived.
- **Summary** — A metric type (named alongside Counter/Gauge/Histogram) for quantiles.
- **Percentiles (p50/p95/p99)** — Latency quantiles derived from histogram buckets.
- **Prometheus** — A pull-based scraper with time-series storage and the PromQL query language.
- **Grafana** — Dashboards and alerting on top of Prometheus.
- **Distributed tracing** — Follows one request across every service boundary, recording one span per unit of work.
- **Trace ID** — Identifies the whole request and is shared by all its spans.
- **Span ID** — Identifies one unit of work in one service.
- **Span tree (parent-child relationships)** — Spans linked by `parentSpanID` assemble into a tree.
- **Trace context propagation (traceparent)** — Trace/span IDs travel across RPC boundaries in headers (W3C).
- **Trace sampling** — Dapper's technique of recording a subset of traces to bound overhead.
- **OpenTelemetry** — The vendor-neutral instrumentation standard with context propagation.
- **Jaeger** — UI + storage for querying, visualizing, and comparing traces.
- **Dapper** — Google's seminal tracing paper introducing trace IDs, span IDs, sampling, and the span tree.
- **Zipkin** — A Dapper-derived distributed tracing system.
- **Critical path** — The longest root-to-leaf span chain where the request's latency is spent.
- **Structured logging** — Machine-readable (JSON) log events instead of free-form text, so they can be centrally indexed and queried.
- **ELK Stack** — Elasticsearch (index/store) + Logstash (ingest/transform) + Kibana (search/visualize).
- **SLI** — The measured indicator (e.g., availability = successful requests / total requests).
- **SLO** — The internal target you commit to (e.g., 99.9% availability over 30 days).
- **SLA** — The contract with customers, often with penalties.
- **Error budget** — 100% − SLO, the amount of unreliability you are allowed to spend.

---

## Note on cross-cutting tools

Some tools appear under **more than one module** — intentionally. A tool is reachable from multiple angles, and the catalog keeps each occurrence under the module that *teaches* it:

- **consistent hashing** — under load-balancing, database-types, and scaling-partitioning.
- **Bloom filter** — under storage-engines and distributed-caching.
- **token bucket** — under edge-infrastructure and resilience-patterns.
- **exponential backoff + jitter** — under communication-paradigms and resilience-patterns.
- **last-write-wins** — under database-types, scaling-partitioning, and consistency-models.
- **read-your-writes** — under scaling-partitioning and consistency-models.
- **idempotency key** — under communication-paradigms and resilience-patterns.

This is the whole point of "tool composition": the *same* tool shows up in different designs, but each design reaches it through a different branch of its tree.
