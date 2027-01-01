# HLD Tool Levels — the grain-size hierarchy

🔙 [Back to Problem Solutions & Thought Trees](./README.md) · [Back to the catalog](./tool-catalog.md) · [Back to HLD master](../../README.md)

> **What this is**: the same tools as [`tool-catalog.md`](tool-catalog.md), re-sorted by **level** (grain size) instead of module. The catalog answers *"what does each tool do?"*; this file answers *"what is each tool made of, and what do I compose with?"*

---

## The levels

A tool's level = where it sits in the **built-from** hierarchy. A CDN *uses* TTL; Kafka *is built from* data structures and protocols; WebSocket *runs on* TCP. So "level" is not a category — it's *what this thing is a part of, and what it is made of.*

| Level | What it is | Question it answers |
|---|---|---|
| **L1 — Primitive** | a knob / field / flag / record | *what do I set or store?* |
| **L2 — Data structure** | a representation / container | *how do I hold this?* |
| **L3 — Protocol & algorithm** | a spec / deterministic procedure | *what are the rules / steps?* |
| **L4 — Strategy & pattern** | a named approach, chosen among alternatives | *which approach do I pick?* |
| **L5 — System & service** | a whole deployable product | *what do I deploy?* |
| **N — Not a tool** | a principle / theorem / metric / phenomenon | *(guides, but you don't "apply" it as a unit)* |

> **Protocols stack one level finer:** within L3, *transport* protocols (TCP, UDP, QUIC) sit *below* *application* protocols (HTTP/2, WebSocket, gRPC, SSE) — WebSocket is "one level above" TCP, the same built-from relation one grain finer.

---

## L1 — Primitive (knob / field / flag / record)

retransmission timer (RTO), Alt-Svc, deadline, timeout, retry policy, Last-Event-ID, Cache-Control: no-cache, idempotency key, delegation (NS records), A record, CNAME, TTL, cache key, proxy_cache_lock, max-age, s-maxage, no-cache, no-store, private/public, must-revalidate/proxy-revalidate, stale-while-revalidate, stale-if-error, CDN-Cache-Control, read/connect timeout, Forwarded header, allkeys-lru, Tombstone, Sort keys (DynamoDB), INCR/EXPIRE, Strongly consistent read (ConsistentRead), sync request (ZooKeeper), Version token, Tombstones (CRDT), Randomized election timeouts, TTL/lease, Fencing token, Lease/failure detector, ZooKeeper ephemeral znode, Sequential znode, Routing key, Binding, Offset, Visibility timeout, Deduplication ID, Trace ID, Span ID

## L2 — Data structure (representation / container)

bounded replay buffer (ring buffer), hash ring, virtual nodes, DB buffer pool, Bloom filter, B-Tree, B+Tree, LSM-Tree, Write-Ahead Log (WAL / redo log), Memtable, SSTable, Skiplist, Red-black tree, Clustered index, Secondary index, Covering index, JSONB, GIN index, GSI/LSI, Rich data structures (Redis), Index-free adjacency, Inverted index, Posting list, NRT segments, Lamport clock, Version vector, Vector clock, Dotted version vector, G-Counter, PN-Counter, LWW register, CRDT Set, Add-wins set, Remove-wins set, Bounded counter, Riak CRDT types, Exchange, Queue, Durable queue, Topic, Partition, Consumer group, Commit log, Standard queue, FIFO queue, Materialized view/read projection, Event log, Projection, Snapshot, Counter, Gauge, Histogram, Summary, Span tree

## L3 — Protocol & algorithm (spec / deterministic procedure)

TCP, UDP, QUIC, HTTP/1.1, HTTP/2, HTTP/3, TLS 1.3, slow start, congestion avoidance, fast retransmit, fast recovery, AIMD, TCP NewReno, ECN, flow control, congestion control, SACK, three-way handshake, TCP Fast Open, persistent connections (keep-alive), HTTP pipelining, stream multiplexing, HPACK, server push, priority signalling, HTTP/2 flow control, QPACK, 0-RTT/1-RTT handshake, connection migration, ALPN, REST, gRPC, Protocol Buffers, gRPC-Web, WebSocket, Server-Sent Events, deadline propagation, exponential backoff, jitter, truncated binary exponential backoff, keep-alive comment, conditional request (ETag / If-None-Match / 304), DNS resolution, EDNS Client Subnet, BGP, request collapsing, heuristic freshness, JWT, token bucket, NAT, consistent hashing, modulo hashing, Compaction (k-way merge), Group commit, fsync, ARIES, Single-key atomic ops, $lookup, Cypher, BFS/DFS, tokenization pipeline, BM25, 2PC, Paxos, Raft, XA, 3PC, Quorum read/write (R+W>N), Read repair, Hinted handoff, Anti-entropy/Merkle tree, Jump consistent hash, Murmur3 partitioner, CRC16, Mod-N hashing, Majority quorum, Compare-and-set (CAS), Multi-Paxos, Leader election (Raft), Log replication (Raft), Redlock, Message acknowledgment (ack), Zero-copy transfer (sendfile), Retry + acks, Atomic transaction (effect + dedup), Replay, Leaky bucket, Sliding window log, Random jitter, Trace context propagation, Trace sampling, Critical path

## L4 — Strategy & pattern (named approach, chosen among alternatives)

parallel connections, HTTP/3 fallback, request/response, push, pull, unary/server/client/bidirectional streaming, short polling, long polling, retry throttling, transparent retry, sticky sessions, client-side load balancing, Redis Pub/Sub, Redis Streams, snapshot-and-gap resync, SSE down + REST up, small push + cached GET, L4/L7 load balancing, negative caching (NXDOMAIN), DNS round-robin, simple routing, multivalue answer routing, Geo-DNS, health checks (DNS failover), serve-stale, DDoS scrubbing, Anycast, pull/push caching, regional edge caches, invalidation (purge), versioned file names, persistent origin connections, TLS termination, authentication at the edge, rate limiting, routing (path/host), round-robin (instance pick), request aggregation, protocol translation, connection draining, retry (proxy_next_upstream), connection pooling, Zero Trust, scale-out, failover, round robin, weighted round robin, least connections, IP hash, least response time, health checks, recovery, graceful draining, SSL termination/TLS offload, path rewrites, content-aware routing, canary/rolling deployments, cache, multi-layered caching, cache-aside, write-through, write-behind, refresh-ahead, pre-warming, invalidation, LRU, LFU, FIFO, TTL-based eviction, random eviction, decay/aging, mutex/single-flight, negative caching (cache the null), TTL jitter, two-level cache, Leveled compaction, Size-tiered compaction, Relational DB (SQL), Key-Value store, Document store, Wide-Column store, Graph DB, Search engine, NewSQL, Row-oriented (OLTP), Columnar (OLAP), MVCC, In-memory store, RDB/AOF, LRU eviction, Aggregation pipeline, Embedding vs referencing, Automatic sharding, Tunable quorum (ONE/QUORUM/ALL), Last-write-wins (LWW), Polyglot persistence, Event log/message queue, Vertical scaling, Horizontal scaling, Replication, Single-leader replication, Multi-leader replication, Leaderless replication, Statement-based replication, WAL shipping, Logical (row-based) replication, Synchronous/Asynchronous/Semi-sync replication, Merge/CRDT, Explicit conflict handling, Sloppy quorum, Sharding, Range/Hash/Directory-based partitioning, Local/Global secondary index, Salting, Compound/prefix keys, Split hot shard, Cache hot key, Read replicas, Async write path, EL/EC choice, Sticky sessions, Siblings (version vectors), CRDT, State-based/Operation-based CRDT, Saga pattern, Orchestrated/Choreographed saga, Compensating transaction, Distributed locking, Dead-lettering, Fan-out (pub/sub), At-most-once, At-least-once, Exactly-once, Idempotent consumer, Kafka transactional producer/consumer, Distributed transaction, CQRS, Event Sourcing, Compensating event, Change Data Capture (CDC), Dual-writes, Circuit breaker, Rate limiting/throttling, Distributed rate limiter, Bulkhead, Dead Letter Queue (DLQ), Dead Letter Exchange/channel, Structured logging

## L5 — System & service (deployable product)

stub resolver, recursive resolver, authoritative server, CDN, point of presence (PoP), Origin Shield, Tiered Cache, parent cluster, reverse proxy/gateway, API gateway, Envoy, Nginx, Kong Gateway, Amazon API Gateway, load balancer, NLB/ALB, Redis, Memcached, Redis Cluster, Message broker, RabbitMQ, Apache Kafka, AWS SQS, Debezium, Prometheus, Grafana, OpenTelemetry, Jaeger, Dapper, Zipkin, ELK Stack

## N — Not a tool (principle / theorem / metric / phenomenon)

stateless, hypermedia (HATEOAS), layered system, cache hit ratio, cache breakdown/thundering herd (dogpile), cache penetration, cache avalanche, Write/Read/Space amplification, ACID transactions, TrueTime, External consistency, Read-your-writes consistency, Monotonic reads, Consistent-prefix (causal) reads, CAP theorem, PACELC theorem, CP/AP systems, Linearizability, Sequential consistency, Causal consistency, Eventual consistency, Causal+ (COPS), Real-time causal, Happened-before relation, Session consistency, Monotonic writes, Writes follow reads, Join semilattice, x86-TSO, Delivery semantics, Exactly-once effect, True exactly-once, Command (write model), Query (read model), Event schema evolution, Thundering herd, Poison message, Metrics, Percentiles (p50/p95/p99), Distributed tracing, SLI, SLO, SLA, Error budget

---

## Reading this with `tool-catalog.md`

- **`tool-catalog.md`** = the *module* view (what a tool does, grouped by the 6 modules that teach it).
- **`tool-levels.md`** (this file) = the *level* view (what a tool is made of / what you compose with).

Some tools appear at more than one level across modules (e.g. `consistent hashing` as an L3 algorithm and `Redis` as an L5 system; `Bloom filter` under storage-engines and distributed-caching). That is not an error — a tool is reachable from multiple angles, and "level" is the *grain at which you invoke it*, not a fixed label.

> **Composition rule of thumb**: you compose at **L4–L5** ("cache-aside with Redis", "shard by consistent hashing"), and open the box down to **L1–L3** only when the interviewer says *"deep-dive that."* The `N` shelf is vocabulary you cite to *justify* a choice, not a thing you apply.
