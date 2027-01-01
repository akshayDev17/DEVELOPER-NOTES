# Comprehensive High-Level Design (HLD) & Distributed Systems Coursework

> A structured, ground-up curriculum designed for software engineering interviews (SDE-2, SDE-3, Staff / Principal Engineers) at top-tier tech companies (FAANG, Uber, Netflix, Stripe, Datadog, etc.).

---

## 📑 Table of Contents

1. [Deconstruction & Self-Inquiry (First Principles)](#1-deconstruction--self-inquiry-first-principles)
2. [Pedagogical Learning Progression](#2-pedagogical-learning-progression)
3. [Coursework Modules](#3-coursework-modules)
   - [Phase 0: Distributed Systems & Networking Foundations](#phase-0-distributed-systems--networking-foundations)
   - [Phase 1: Core Scalability Building Blocks & Caching](#phase-1-core-scalability-building-blocks--caching)
   - [Phase 2: Database Architectures, Storage Engines & Partitioning](#phase-2-database-architectures-storage-engines--partitioning)
   - [Phase 3: Distributed Systems Theory, Consensus & Consistency](#phase-3-distributed-systems-theory-consensus--consistency)
   - [Phase 4: Asynchronous Processing & Event-Driven Architecture](#phase-4-asynchronous-processing--event-driven-architecture)
   - [Phase 5: Resiliency, Reliability & Observability](#phase-5-resiliency-reliability--observability)
   - [Phase 6: Back-of-the-Envelope Estimation Masterclass](#phase-6-back-of-the-envelope-estimation-masterclass)
   - [Phase 7: The 7-Step HLD Interview Execution Blueprint](#phase-7-the-7-step-hld-interview-execution-blueprint)
4. [Master Problem Taxonomy (30+ Tiered Interview Systems)](#4-master-problem-taxonomy-30-tiered-interview-systems)
5. [Master Curated Resource Directory](#5-master-curated-resource-directory)
   - [Top YouTube Channels & Playlists](#top-youtube-channels--playlists)
   - [Authoritative Textbooks](#authoritative-textbooks)
   - [Top GitHub Repositories & Whitepapers](#top-github-repositories--whitepapers)
6. [12-Week Structured Study Schedule & Milestone Tracker](#6-12-week-structured-study-schedule--milestone-tracker)

---

## 1. Deconstruction & Self-Inquiry (First Principles)

```mermaid
flowchart TD
    HLD["<b>What is High-Level Design (HLD)?</b><br/>Distributed Systems Architecture at Scale"]
    
    HLD --> SCAL["<b>1. Scalability & Networking</b><br/>• Load Balancing & Proxies<br/>• CDNs, DNS & Gateways<br/>• Caching Strategies (Redis/Memcached)"]
    HLD --> DATA["<b>2. Data Storage & Partitioning</b><br/>• SQL vs NoSQL vs NewSQL<br/>• B-Trees vs LSM-Trees<br/>• Sharding & Consistent Hashing"]
    HLD --> DIST["<b>3. Distributed Guarantees</b><br/>• CAP & PACELC Theorems<br/>• Consensus (Raft / Paxos)<br/>• 2PC & Saga Transactions"]
    HLD --> ASYNC["<b>4. Asynchronous & Resiliency</b><br/>• Event Streaming (Kafka/RabbitMQ)<br/>• Circuit Breakers & Rate Limiters<br/>• Telemetry & Tracing"]
```

### Q1: What makes High-Level Design (HLD) distinct from Low-Level Design (LLD)?
* **Low-Level Design (LLD)** focuses on the **micro-architecture within a single process**: object hierarchies, design patterns, clean code, polymorphism, and thread safety.
* **High-Level Design (HLD)** focuses on the **macro-architecture across distributed machines**: network boundaries, service decomposition, data storage engines, asynchronous messaging, failure isolation, and high availability at scale (millions of requests per second).

### Q2: What do interviewers evaluate in an HLD round?
1. **Requirements Scoping**: Clarifying functional requirements and non-functional requirements (Availability, Latency, Consistency, Throughput, Durability).
2. **Back-of-the-Envelope Math**: Accurately estimating QPS, bandwidth (Ingress/Egress), storage growth (5-year forecast), and memory/cache sizing.
3. **High-Level Architecture**: Designing clear end-to-end component diagrams with well-defined API contracts.
4. **Data Modeling & Storage Selection**: Choosing SQL vs NoSQL vs Object Storage based on access patterns and read/write characteristics.
5. **Deep Dives on Bottlenecks**: Proactively identifying single points of failure (SPOFs), hot partitions, thundering herd issues, and edge-case race conditions.
6. **Trade-off Articulation**: Explaining *why* you chose strong consistency over eventual consistency, or why you selected a specific caching strategy.

---

## 2. Pedagogical Learning Progression

```mermaid
flowchart TD
    P0["<b>Phase 0</b><br/>Distributed Systems & Networking Foundations"] --> P1["<b>Phase 1</b><br/>Core Scalability Building Blocks & Caching"]
    P1 --> P2["<b>Phase 2</b><br/>Databases, Storage Engines & Partitioning"]
    P2 --> P3["<b>Phase 3</b><br/>Distributed Systems Theory, Consensus & CAP"]
    P3 --> P4["<b>Phase 4</b><br/>Asynchronous Streams & Event-Driven Architecture"]
    P4 --> P5["<b>Phase 5</b><br/>Reliability, Resiliency & Observability"]
    P5 --> P6["<b>Phase 6</b><br/>Back-of-the-Envelope Estimation Masterclass"]
    P6 --> P7["<b>Phase 7</b><br/>The 7-Step HLD Interview Blueprint"]
    P7 --> P8["<b>Phase 8</b><br/>Domain Problem Mastery & Mock Drills"]
```

---

## 3. Coursework Modules

---

### Phase 0: Distributed Systems & Networking Foundations
> **Objective**: Understand how client-server communication, network protocols, and perimeter edge infrastructures operate under high throughput.

#### Core Topics to Master
1. **Network Protocols & Transport**:
   - **OSI Model Layers**: Layer 4 (TCP/UDP) vs Layer 7 (HTTP/gRPC/WebSocket).
   - **TCP vs UDP**: Handshakes, congestion control, head-of-line blocking, when to use UDP (video streaming, gaming, DNS) vs TCP (banking, web requests).
   - **HTTP Evolution**: HTTP/1.1 (Keep-Alive, pipelining) $\rightarrow$ HTTP/2 (Multiplexing, binary framing, header compression) $\rightarrow$ HTTP/3 (QUIC over UDP).
2. **Communication Paradigms**:
   - **REST**: Stateless CRUD over HTTP.
   - **gRPC & Protocol Buffers**: High-performance binary RPCs for inter-service communication.
   - **WebSockets & Server-Sent Events (SSE)**: Full-duplex persistent connections vs unidirectional push for live feeds.
   - **Long Polling vs Short Polling**: Trade-offs in latency and server connection consumption.
3. **Edge & Perimeter Infrastructure**:
   - **DNS (Domain Name System)**: Geo-DNS, Anycast routing, TTL configurations.
   - **CDN (Content Delivery Network)**: Static asset caching, dynamic edge acceleration, Point of Presence (PoP) termination.
   - **API Gateways & Reverse Proxies**: Routing, SSL termination, authentication, request throttling (Nginx, Envoy, Kong).

#### Primary Study Resources
* 📺 **YouTube**: [ByteByteGo (Alex Xu) - Communication Protocols & Network Fundamentals](https://www.youtube.com/@ByteByteGo)
* 📺 **YouTube**: [Hussein Nasser - HTTP/2, HTTP/3, TCP and WebSockets Deep Dive](https://www.youtube.com/@hnasr)
* 📖 **Reading**: *Understanding Distributed Systems* by Roberto Vitillo (Part 1: Communication).

---

### Phase 1: Core Scalability Building Blocks & Caching
> **Objective**: Decouple monolithic bottlenecks using stateless tiers, load distribution, and multi-layered caching.

```mermaid
flowchart LR
    Client["Client / Mobile App"] --> DNS["Geo-DNS / Route53"]
    DNS --> CDN["CDN (Edge Cache)"]
    CDN --> LB["Layer 7 Load Balancer"]
    LB --> App1["App Server 1"]
    LB --> App2["App Server 2"]
    App1 --> Cache["Distributed Cache (Redis Cluster)"]
    App2 --> Cache
    App1 --> DB[(Primary Database)]
    App2 --> DB
```

#### Core Topics to Master
0. **Monolith vs Microservices** ([notes](curriculum/01-scalability-building-blocks/01-monolith-vs-microservices/README.md)):
   - Deployment risk, independent scaling, complexity and service discovery.
1. **Load Balancing**:
   - **Layer 4 vs Layer 7**: Transport-level IP/Port hashing vs Application-level URL/Header inspection.
   - **Algorithms**: Round Robin, Weighted Round Robin, Least Connections, IP Hash, Consistent Hashing.
   - **Health Checks & Graceful Draining**.
2. **Distributed Caching (Redis / Memcached)**:
   - **Caching Patterns**:
     - *Cache-Aside (Lazy Loading)*: App queries cache; on miss, reads DB and populates cache.
     - *Write-Through*: App writes to cache; cache synchronously writes to DB.
     - *Write-Behind (Write-Back)*: App writes to cache; cache asynchronously drains to DB.
     - *Refresh-Ahead*: Cache automatically reloads before TTL expiration.
   - **Cache Eviction Policies**: LRU (Least Recently Used), LFU (Least Frequently Used), FIFO, TTL-based eviction.
   - **Classic Caching Pitfalls**:
     - *Cache Breakdown (Thundering Herd / Dogpiling)*: Hot key expires, massive concurrent requests hit DB. (Fix: Mutex lock / pre-warming).
     - *Cache Penetration*: Queries for non-existent keys bypass cache and hammer DB. (Fix: Cache null values or Bloom Filters).
     - *Cache Avalanche*: Many keys expire simultaneously. (Fix: Add random jitter to TTLs).

#### Primary Study Resources
* 📺 **YouTube**: [Gaurav Sen (GKCS) - System Design: Caching and Load Balancers](https://www.youtube.com/playlist?list=PLMCXHnjXnTnvo6alSjVkgxV-VH6EPyvoX)
* 📺 **YouTube**: [Arpit Bhayani - Advanced Caching & Redis Internals](https://www.youtube.com/@ArpitBhayani)
* 📖 **Reading**: *Designing Data-Intensive Applications* (DDIA) by Martin Kleppmann (Chapter 1 & 2).

---

### Phase 2: Database Architectures, Storage Engines & Partitioning
> **Objective**: Select, model, replicate, and horizontally scale databases to handle petabyte-scale datasets.

```mermaid
flowchart TD
    subgraph StorageEngines["Storage Engine Trade-offs"]
        BTree["<b>B-Tree / B+Tree (RDBMS)</b><br/>Optimized for Fast Reads & Range Queries<br/>PostgreSQL, MySQL"]
        LSM["<b>LSM-Tree / SSTables (NoSQL)</b><br/>Optimized for High-Throughput Append Writes<br/>Cassandra, RocksDB, ScyllaDB"]
    end
    
    subgraph Scaling["Scaling Strategies"]
        Repl["<b>Replication</b><br/>Single-Leader, Multi-Leader, Leaderless"]
        Shard["<b>Horizontal Sharding</b><br/>Range-based, Hash-based, Consistent Hashing"]
    end
```

#### Core Topics to Master
0. **Data Modeling & Transactions** ([notes](curriculum/02-database-architectures-storage-partitioning/01-data-modeling-transactions/README.md)):
   - **Modeling**: Keys, normalization (1NF–3NF), denormalization and keeping copies correct.
   - **Transactions**: ACID, concurrency anomalies, isolation levels, MVCC, optimistic vs pessimistic locking.
1. **Storage Engines Under the Hood**:
   - **B+ Trees vs LSM-Trees (Log-Structured Merge-Tree)**: Append-only write-ahead log (WAL) + Memtable + SSTables vs in-place page updates.
   - Read Amplification, Write Amplification, and Space Amplification.
2. **SQL vs NoSQL vs NewSQL**:
   - **Relational (PostgreSQL, MySQL)**: ACID compliance, structured schemas, complex JOINs.
   - **Key-Value (Redis, DynamoDB)**: Ultra-low latency point lookups.
   - **Document (MongoDB, Couchbase)**: Hierarchical JSON schemas.
   - **Wide-Column (Cassandra, ScyllaDB)**: Petabyte-scale write-heavy time-series and sensor data.
   - **Graph Databases (Neo4j)**: Highly interconnected entity traversals (social networks, fraud detection).
   - **Search Engines (Elasticsearch, OpenSearch)**: Inverted indexes for full-text search.
3. **Database Scaling & Partitioning**:
   - **Replication**: Master-Slave (Read replicas with replication lag), Multi-Master, Leaderless (Quorum read/write: $R + W > N$).
   - **Horizontal Partitioning (Sharding)**: Partition key selection, avoiding hot shards.
   - **Consistent Hashing**: Virtual nodes, minimizing data re-allocation during node churn.
4. **Spatial Indexing** ([notes](curriculum/02-database-architectures-storage-partitioning/05-spatial-indexing/README.md)):
   - **Cells**: Geohash, H3, S2, and the cell-edge problem.
   - **Trees**: Quadtree and R-tree.
   - **Operating**: radius search, moving points, sharding by location.

#### Primary Study Resources
* 📺 **YouTube**: [Jordan has no life - Database Internals & Storage Systems](https://www.youtube.com/@jordanhasnolife5163)
* 📺 **YouTube**: [Hussein Nasser - Database Engines, B-Trees vs LSM Trees](https://www.youtube.com/watch?v=UNpIZr2_3dM)
* 📖 **Reading**: *Designing Data-Intensive Applications* (DDIA) — Chapters 3 (Storage and Retrieval) & 5 (Replication) & 6 (Partitioning).

---

### Phase 3: Distributed Systems Theory, Consensus & Consistency
> **Objective**: Master theoretical trade-offs, consensus protocols, and data correctness models across unreliable networks.

```mermaid
flowchart TD
    subgraph CAP["CAP Theorem Dilemma (Under Network Partition P)"]
        CP["<b>CP System (Consistency + Partition Tolerance)</b><br/>Rejects writes if consensus cannot be reached<br/>e.g., HBase, Zookeeper, Raft/Paxos"]
        AP["<b>AP System (Availability + Partition Tolerance)</b><br/>Accepts writes on all nodes; syncs eventually<br/>e.g., Cassandra, DynamoDB, CouchDB"]
    end
```

#### Core Topics to Master
1. **Fundamental Theorems**:
   - **CAP Theorem**: Consistency, Availability, Partition Tolerance (Why CA is impossible on physical networks).
   - **PACELC Theorem**: If Partition (P) $\rightarrow$ trade-off between Availability (A) and Consistency (C); Else (E) $\rightarrow$ trade-off between Latency (L) and Consistency (C).
2. **Consistency Models**:
   - **Linearizability / Strict Consistency**: Every read receives the latest write.
   - **Sequential Consistency & Causal Consistency**.
   - **Eventual Consistency**: Replicas converge over time; conflict resolution (Last-Write-Wins vs Vector Clocks / CRDTs).
3. **Distributed Transactions & Consensus**:
   - **Two-Phase Commit (2PC)**: Prepare phase and Commit phase (and why it creates blocking bottlenecks).
   - **Saga Pattern**: Orchestrated vs Choreographed sagas with compensating transactions.
   - **Consensus Algorithms**: Raft (Leader election, Log replication) and Paxos.
   - **Distributed Locking**: Redlock algorithm, Zookeeper ephemeral z-nodes.

#### Primary Study Resources
* 📺 **YouTube**: [Martin Kleppmann - Distributed Systems Lecture Series (University of Cambridge)](https://www.youtube.com/playlist?list=PLaMZU4TqmAX0J5EsZ1eIZGZl1T2GhpF2n)
* 📺 **YouTube**: [Gaurav Sen - CAP Theorem & Distributed Consistency](https://www.youtube.com/watch?v=k-Yaq8AHlFA)
* 📖 **Reading**: *Designing Data-Intensive Applications* (DDIA) — Chapters 7 (Transactions), 8 (The Trouble with Distributed Systems) & 9 (Consistency and Consensus).

---

### Phase 4: Asynchronous Processing & Event-Driven Architecture
> **Objective**: Decouple synchronous user requests from background processing using message queues, streams, and pub-sub brokers.

```mermaid
flowchart LR
    Producer["Web / API Tier"] --> Broker["Distributed Message Broker<br/>(Apache Kafka / RabbitMQ)"]
    
    Broker --> ConsumerA["Order Fulfillment Worker"]
    Broker --> ConsumerB["Notification Service Worker"]
    Broker --> ConsumerC["Analytics & Data Lake Stream"]
```

#### Core Topics to Master
1. **Message Broker Architecture**:
   - **Kafka vs RabbitMQ vs AWS SQS**:
     - *RabbitMQ (AMQP)*: Smart broker, dumb consumer; message acknowledgments; transient queues; routing keys.
     - *Apache Kafka*: Dumb broker, smart consumer; append-only distributed commit log; partitioning; consumer groups; message replayability; zero-copy OS transfers.
2. **Event Delivery Semantics**:
   - **At-least-once**: Messages may be duplicated (Requires idempotent consumers with unique deduplication IDs).
   - **At-most-once**: Messages may be lost, never duplicated.
   - **Exactly-once**: End-to-end atomic stream processing (Transactional producer/consumer).
3. **Architectural Patterns**:
   - **CQRS (Command Query Responsibility Segregation)**: Separating write models from read-optimized materialized views.
   - **Event Sourcing**: Storing entity state as an immutable chronological sequence of delta events.
   - **Change Data Capture (CDC)**: Streaming database write-ahead log mutations directly to downstream search indexes or caches (e.g., Debezium).

#### Primary Study Resources
* 📺 **YouTube**: [Confluent - Apache Kafka 101 / Architecture Series](https://www.youtube.com/playlist?list=PLa7VYb04BCf4x7zZ_9C_jEw9Dk4eFq5zZ)
* 📺 **YouTube**: [Arpit Bhayani - Deep Dive into Message Queues & Distributed Logs](https://www.youtube.com/@ArpitBhayani)
* 📖 **Reading**: *Designing Data-Intensive Applications* (DDIA) — Chapters 10 (Batch Processing) & 11 (Stream Processing).

---

### Phase 5: Resiliency, Reliability & Observability
> **Objective**: Build fault-tolerant systems that self-heal, degrade gracefully, and expose end-to-end telemetry.

```mermaid
flowchart TD
    Req["Incoming Request Burst"] --> RateLim["Rate Limiter (Token Bucket)"]
    RateLim --> CB["Circuit Breaker<br/>(Closed / Half-Open / Open)"]
    CB --> Service["Downstream Microservice"]
    Service --> Telemetry["Telemetry: Prometheus (Metrics) + Jaeger (Tracing) + Loki (Logs)"]
```

#### Core Topics to Master
1. **Resilience Patterns**:
   - **Circuit Breaker (Closed, Open, Half-Open)**: Fast-failing calls when a dependency is unhealthy to prevent cascading failures.
   - **Rate Limiting & Throttling**: Token Bucket, Leaky Bucket, Sliding Window Log, Distributed Rate Limiter with Redis Lua scripts.
   - **Retry Strategies**: Exponential backoff with random jitter to avoid thundering herds.
   - **Bulkhead Pattern**: Isolating thread pools / resources so failures in one feature don't consume all system capacity.
   - **Dead Letter Queues (DLQ)**: Storing unprocessable poisoned messages for manual inspection.
2. **Telemetry & Observability (The 3 Pillars)**:
   - **Metrics**: Time-series counters, gauges, histograms (Prometheus, Grafana).
   - **Distributed Tracing**: Trace IDs, Span IDs across RPC boundaries (OpenTelemetry, Jaeger).
   - **Structured Logging**: JSON logging, centralized indexing (ELK Stack: Elasticsearch, Logstash, Kibana).
   - **Service Level Metrics**: SLA (Agreement), SLO (Objective), SLI (Indicator) & Error Budgets.

#### Primary Study Resources
* 📺 **YouTube** (curated to match Core Topics, in topic order):
  * **1. Resilience Patterns**:
    * [ByteMonk - Circuit Breaker Pattern in Microservices](https://www.youtube.com/watch?v=dJI2saoM5_k) *(~66k+ views, 100% Free)* — Circuit Breaker (Closed / Open / Half-Open)
    * [Tech Dummies - Rate Limiting: Token Bucket, Leaky Bucket, Sliding Logs](https://www.youtube.com/watch?v=mhUQe4BKZXs) *(~323k+ views, 100% Free)* — Rate Limiting algorithms
    * [Hello Interview - Design a Distributed Rate Limiter (ex-Meta Staff)](https://www.youtube.com/watch?v=MIJFyUPG4Z4) *(~244k+ views, 100% Free)* — Distributed Rate Limiter
    * [Arpit Bhayani - Thundering Herd Problem and How not to do API retries](https://www.youtube.com/watch?v=8sTuCPh3s0s) *(~19k+ views, 100% Free)* — Retry Strategies (exponential backoff + jitter)
    * [Defog Tech - Bulkhead Pattern - Fault Tolerant Microservices](https://www.youtube.com/watch?v=R2FT5edyKOg) *(~59k+ views, 100% Free)* — Bulkhead Pattern (thread-pool isolation)
    * [Keerti Purswani - Dead Letter Queue! (HLD concept with example)](https://www.youtube.com/watch?v=fh380kNc12U) *(~9k+ views, 100% Free)* — Dead Letter Queues
  * **2. Telemetry & Observability**:
    * [TechWorld with Nana - How Prometheus Monitoring works | Prometheus Architecture explained](https://www.youtube.com/watch?v=h4Sl21AKiDg) *(~1.25M+ views, 100% Free)* — Metrics (Prometheus / Grafana)
    * [ByteMonk - Distributed Tracing in Microservices | System Design](https://www.youtube.com/watch?v=XYvQHjWJJTE) *(~52k+ views, 100% Free)* — Distributed Tracing (OpenTelemetry / Jaeger)
    * [Thetips4you - Logstash + Elasticsearch + Kibana Tutorial (Build Your Pipeline from Scratch)](https://www.youtube.com/watch?v=G2TUmPZ1slw) *(~113k+ views, 100% Free)* — Structured Logging (ELK Stack)
    * [Tech Tutorials with Piyush - SLO vs SLI vs SLA vs Error Budget | Google SRE in Plain English](https://www.youtube.com/watch?v=Akri1BlGp10) *(~4k+ views, 100% Free)* — SLA / SLO / SLI & Error Budgets
* 📖 **Reading**: *Site Reliability Engineering (SRE) Book* by Google (Available Free Online).

---

### Phase 6: Back-of-the-Envelope Estimation Masterclass
> **Objective**: Rapidly perform accurate capacity, throughput, storage, memory, and bandwidth math during the first 5 minutes of an interview.

#### Numbers Every Engineer Must Know

| Level / Unit | Power of 2 | Power of 10 | Exact / Approximate Value |
| :--- | :--- | :--- | :--- |
| **Kilobyte (KB)** | $2^{10}$ | $10^3$ | 1,000 Bytes |
| **Megabyte (MB)** | $2^{20}$ | $10^6$ | 1,000,000 Bytes (1 Million) |
| **Gigabyte (GB)** | $2^{30}$ | $10^9$ | 1,000,000,000 Bytes (1 Billion) |
| **Terabyte (TB)** | $2^{40}$ | $10^{12}$ | 1,000,000,000,000 Bytes (1 Trillion) |
| **Petabyte (PB)** | $2^{50}$ | $10^{15}$ | 1,000,000,000,000,000 Bytes (1 Quadrillion) |

#### Standard Operational Constants
* **Seconds in a Day**: $24 \times 3600 \approx \mathbf{86,400 \text{ seconds}} \approx \mathbf{10^5 \text{ seconds}}$ *(Useful for mental division)*.
* **QPS from Daily Active Users (DAU)**:
  $$\text{Average QPS} = \frac{\text{DAU} \times \text{Requests per User per Day}}{86,400}$$
  $$\text{Peak QPS} \approx 2 \times \text{to } 3 \times \text{Average QPS}$$
* **Memory & Storage Rule of Thumb (The 80/20 Rule)**:
  * 20% of the daily read data generates 80% of the total read traffic.
  * **Cache Size Needed** $\approx 20\% \times \text{Daily Read Data Volume}$.

#### Latency Numbers to Memorize

| Operation | Approximate Latency |
| :--- | :--- |
| L1 Cache Reference | $0.5 \text{ ns}$ |
| L2 Cache Reference | $7 \text{ ns}$ |
| Main Memory (RAM) Reference | $100 \text{ ns}$ |
| Send 1 MB over 1 Gbps Network | $10,000 \text{ ns} = 10 \ \mu\text{s}$ |
| Read 1 MB sequentially from NVMe SSD | $250,000 \text{ ns} = 250 \ \mu\text{s}$ |
| Read 1 MB sequentially from Magnetic HDD | $20,000,000 \text{ ns} = 20 \text{ ms}$ |
| Round trip within same datacenter | $500,000 \text{ ns} = 0.5 \text{ ms}$ |
| Cross-continent round trip (e.g. US to Europe) | $150,000,000 \text{ ns} = 150 \text{ ms}$ |

---

### Phase 7: The 7-Step HLD Interview Execution Blueprint
> **Objective**: A battle-tested 45-minute roadmap to pace and structure your interview without missing key technical depths.

```mermaid
timeline
    title 45-Minute High-Level Design (HLD) Interview Timeline
    00 - 05 min : 1. Scoping & Requirements : Functional vs Non-Functional Requirements (SLAs)
    05 - 10 min : 2. Capacity Estimations : QPS, Read/Write Ratio, Storage, Bandwidth, Memory
    10 - 15 min : 3. API Design & Data Models : REST/gRPC endpoints, Schema, SQL vs NoSQL
    15 - 25 min : 4. High-Level Architecture : Core boxes, LB, API Gateway, Services, DBs
    25 - 35 min : 5. Deep-Dive Core Workflows : Follow the packet, Bottlenecks, Edge cases
    35 - 40 min : 6. Scalability & Resilience : Partitioning, Caching, Circuit breakers, SPOFs
    40 - 45 min : 7. Wrap-up & Trade-offs : Summary, Observability, Future optimizations
```

#### Step-by-Step Execution Guide
1. **Step 1: Scoping & Requirements (00–05 min)**:
   - Ask clarifying questions.
   - List 3–4 core **Functional Requirements** (e.g., Post tweet, View timeline, Follow user).
   - Define **Non-Functional Requirements** (Availability 99.99%, Read latency < 100ms, Eventual consistency vs Strong consistency).
2. **Step 2: Capacity Estimation (05–10 min)**:
   - Calculate Read QPS and Write QPS.
   - Estimate 5-year storage requirements and memory needed for caching.
3. **Step 3: API & Data Model Design (10–15 min)**:
   - Define clean REST/gRPC API signatures with request/response payloads.
   - Select SQL or NoSQL with justification; draw primary entity tables and foreign key / partition key mappings.
4. **Step 4: High-Level Architecture Diagram (15–25 min)**:
   - Draw the major building blocks: Clients $\rightarrow$ CDN/DNS $\rightarrow$ API Gateway / Load Balancers $\rightarrow$ Microservices $\rightarrow$ Storage / Caching / Message Brokers.
5. **Step 5: Deep-Dive Core Workflows (25–35 min)**:
   - Trace the exact path of the critical requests (e.g., "What happens when a user posts a photo?").
   - Solve key technical bottlenecks (e.g., Fanout-on-write vs Fanout-on-read for celebrity users).
6. **Step 6: Scalability, Fault Tolerance & Resiliency (35–40 min)**:
   - Address database sharding, replication lag, cache invalidation, rate limiting, and failure modes.
7. **Step 7: Trade-offs & Wrap-Up (40–45 min)**:
   - Summarize trade-offs made (e.g., AP vs CP), monitoring strategy, and potential future improvements.
8. Additional points to think
  - dont build a design for a happy path, always build keeping in mind the disaster path. for instance, an outtage at 3am of your clients with you being their logs-store provider, you will receive a barrage of error-logs and need to be able to handle that volume so that they then get to know what caused the damn outtage.
---

## 4. Master Problem Taxonomy (30+ Tiered Interview Systems)

```mermaid
mindmap
  root((HLD Problem Taxonomy))
    Social & Feed Systems
      Twitter / X News Feed
      Instagram / Pinterest Media Feed
      Facebook Graph & Friend System
      TikTok Recommendation Stream
    Streaming & Media
      YouTube / Netflix Video Streaming
      Spotify / Apple Music Audio Streaming
      Twitch / YouTube Live Streaming
    Storage & Search
      Google Drive / Dropbox
      Google Search / Web Crawler
      Typeahead / Autocomplete Engine
      Distributed Key-Value Store (DynamoDB)
    Messaging & Collaboration
      WhatsApp / Telegram Chat
      Slack / Discord Channel Messaging
      Google Docs Collaborative Editing
    Geolocation & Rides
      Uber / Lyft Cab Dispatch
      Google Maps / Proximity Search (Yelp)
      Delivery Tracker (DoorDash/Swiggy)
    E-Commerce & High Throughput
      Amazon Flash Sale / Ticketmaster
      Stripe Payment Gateway
      Stock Exchange / Trading
    Infrastructure & Telemetry
      Distributed Logging (Datadog/ELK)
      Metrics Aggregator (Prometheus)
      Distributed Unique ID Generator (Snowflake)
      Distributed Rate Limiter
      Consistent Hashing & Sharding
```

### Problem Deep Dives (31 Classic HLD Interview Systems with Video Evidence)

> Every system below includes the core architectural challenge, key technologies, and verified top-tier YouTube walkthroughs with **>10,000 views** (many with 100,000 to 2,000,000+ views).

---

#### 1. Social, Feed & Recommendation Systems (5 Systems)

* **1. Twitter / X News Feed**:
  * *Core Challenge*: Fanout architecture — Fanout-on-write (precomputed timelines) vs Fanout-on-read (pull at query time) for high-follower celebrity accounts.
  * *Key Tech*: Redis Timeline Cache, Fanout Worker pool, Kafka event pipeline, hybrid fanout for celebrity users.
  * 📺 **YouTube**: [NeetCode - Design Twitter](https://www.youtube.com/watch?v=o5n85GRKuzk) *(~665k+ views, 100% Free)*
  * 📺 **YouTube**: [Hello Interview - Design Twitter Walkthrough](https://www.youtube.com/watch?v=Nfa-uUHuFHg) *(~290k+ views, 100% Free)*

* **2. Instagram / Pinterest Media Feed**:
  * *Core Challenge*: High-throughput photo uploads, metadata storage, async image resizing, CDN delivery, feed ranking.
  * *Key Tech*: S3 blob storage, CDN edge caching, sharded metadata DB, async transcode workers.
  * 📺 **YouTube**: [Gaurav Sen - Designing Instagram: News Feed System Design](https://www.youtube.com/watch?v=QmX2NPkJTKg) *(~751k+ views, 100% Free)*

* **3. Facebook News Feed & Social Graph**:
  * *Core Challenge*: Ranking model on top of fanout, friend-graph traversal, edge storage for likes/comments at billions scale.
  * *Key Tech*: Graph store (TAO-like), ranking service, feed aggregator, denormalized edge caches.
  * 📺 **YouTube**: [Hello Interview - Design FB News Feed (ex-Meta Senior Manager)](https://www.youtube.com/watch?v=Qj4-GruzyDU) *(~124k+ views, 100% Free)*

* **4. TikTok Recommendation Stream**:
  * *Core Challenge*: ML-driven "For You" ranking, video prefetch for instant playback, engagement signal ingestion at massive write volume.
  * *Key Tech*: Feature store, candidate generation + ranking pipeline, CDN prefetch, Kafka signal stream.
  * 📺 **YouTube**: [Gaurav Sen & sudocode - TikTok Architecture](https://www.youtube.com/watch?v=07BVxmVFDGY) *(~956k+ views, 100% Free)*
  * 📺 **YouTube**: [Exponent - Design TikTok Mock Interview (Google TPM)](https://www.youtube.com/watch?v=Z-0g_aJL5Fw) *(~660k+ views, 100% Free)*

* **5. Ad Click Aggregator (Real-Time Analytics)**:
  * *Core Challenge*: Ingesting millions of click events/sec, near-real-time aggregation, exactly-once counting, handling late-arriving events.
  * *Key Tech*: Kafka ingestion, Flink/Spark streaming windows, OLAP store (Druid/ClickHouse), idempotent event IDs.
  * 📺 **YouTube**: [Hello Interview - Design an Ad Click Aggregator (ex-Meta Staff)](https://www.youtube.com/watch?v=Zcv_899yqhI) *(~247k+ views, 100% Free)*

---

#### 2. Streaming, Media & Content Delivery (4 Systems)

* **6. YouTube / Video Sharing Platform**:
  * *Core Challenge*: Upload pipeline, distributed transcoding into multiple bitrates, adaptive bitrate streaming (HLS/DASH), CDN PoP distribution.
  * *Key Tech*: Chunked upload, transcoding worker farm, S3 + CDN, metadata sharding, view-count aggregation.
  * 📺 **YouTube**: [NeetCode - Design YouTube](https://www.youtube.com/watch?v=jPKTo1iGQiE) *(~545k+ views, 100% Free)*

* **7. Netflix Video Processing & Delivery**:
  * *Core Challenge*: Shot-based encoding, per-title bitrate ladders, Open Connect ISP-embedded caches, pre-positioning content at the edge.
  * *Key Tech*: Chunked parallel encoding, S3 storage, Open Connect Appliances, regional pre-warming.
  * 📺 **YouTube**: [Gaurav Sen - How Netflix Onboards New Content: Video Processing at Scale](https://www.youtube.com/watch?v=x9Hrn0oNmJM) *(~448k+ views, 100% Free)*
  * 📺 **YouTube**: [Cloud With Raj - Netflix / Prime Video VOD System Design on AWS](https://www.youtube.com/watch?v=7hZXBrI2TjY) *(~83k+ views, 100% Free)*

* **8. Live Streaming (Twitch / YouTube Live)**:
  * *Core Challenge*: Sub-second glass-to-glass latency, RTMP/WebRTC ingestion, live transcoding, chat sync for 1M+ concurrent viewers.
  * *Key Tech*: RTMP ingest edge, LL-HLS segments, WebSocket chat fanout, viewer-count approximation.
  * 📺 **YouTube**: [ByteByteGo - How Does a Live Streaming Platform Work?](https://www.youtube.com/watch?v=7AMRfNKwuYo) *(~270k+ views, 100% Free)*
  * 📺 **YouTube**: [ByteMonk - How Video Streaming Works](https://www.youtube.com/watch?v=kCAXpAikMVc) *(~133k+ views, 100% Free)*

* **9. Spotify / Audio Streaming**:
  * *Core Challenge*: Low-latency audio delivery, playlist & library storage, offline sync, recommendation pipeline.
  * *Key Tech*: CDN audio chunks, Cassandra playlist store, client-side prefetch cache.
  * 📺 **YouTube**: [IGotAnOffer - Google Interview: Design Spotify (ex-Google EM)](https://www.youtube.com/watch?v=_K-eupuDVEc) *(~1.67M+ views, 100% Free)*

---

#### 3. Storage, File Systems & Search (6 Systems)

* **10. Dropbox / Google Drive**:
  * *Core Challenge*: Chunk-based deduplication, delta sync (only changed blocks), metadata/block service split, multi-device conflict resolution.
  * *Key Tech*: Content-addressed chunk store on S3, metadata DB, sync notification service, Merkle-style file manifests.
  * 📺 **YouTube**: [Hello Interview - Design Dropbox / Google Drive (ex-Meta Staff)](https://www.youtube.com/watch?v=_UZ1ngy-kOI) *(~386k+ views, 100% Free)*
  * 📺 **YouTube**: [Tech Dummies - Dropbox / Google Drive System Design](https://www.youtube.com/watch?v=U0xTu6E2CT8) *(~281k+ views, 100% Free)*

* **11. Web Crawler / Search Engine**:
  * *Core Challenge*: URL Frontier prioritization, politeness delay per domain, DNS caching, duplicate detection via Bloom Filters, inverted index build.
  * *Key Tech*: Distributed frontier queue, Bloom Filter dedup, MapReduce index pipeline, PageRank-style scoring.
  * 📺 **YouTube**: [Interview Pen - Design a Basic Search Engine (Google / Bing)](https://www.youtube.com/watch?v=0LTXCcVRQi0) *(~466k+ views, 100% Free)*
  * 📺 **YouTube**: [ByteByteGo - How Search Really Works](https://www.youtube.com/watch?v=TByRaraQqW4) *(~85k+ views, 100% Free)*

* **12. Typeahead / Autocomplete Suggestion**:
  * *Core Challenge*: Trie serialized in memory, top-$K$ prefix caching, frequency updates without blocking reads, sub-50ms p99.
  * *Key Tech*: Sharded Trie service, top-K precomputed per node, offline MapReduce/Spark frequency aggregation.
  * 📺 **YouTube**: [Tech Dummies - Amazon Interview: Type-ahead / Auto Suggestions](https://www.youtube.com/watch?v=xrYTjaK5QVM) *(~160k+ views, 100% Free)*
  * 📺 **YouTube**: [The Tech Granth - Google Autocomplete / Typeahead with TRIE](https://www.youtube.com/watch?v=jFOR1LBEUgM) *(~19k+ views, 100% Free)*

* **13. Distributed Key-Value Store (DynamoDB / Cassandra)**:
  * *Core Challenge*: Consistent hashing ring, quorum reads/writes ($R + W > N$), vector clocks vs LWW conflict resolution, gossip membership, hinted handoff.
  * *Key Tech*: Virtual nodes, Merkle tree anti-entropy repair, tunable consistency levels.
  * 📺 **YouTube**: [Exponent - Design a Key-Value Store (Microsoft SWE)](https://www.youtube.com/watch?v=6fOoXT1HYxk) *(~92k+ views, 100% Free)*
  * 📺 **YouTube**: [Arpit Bhayani - Amazon DynamoDB Paper Explained](https://www.youtube.com/watch?v=LnqKfLcszEg) *(~93k+ views, 100% Free)*

* **14. URL Shortener (TinyURL / Bitly)**:
  * *Core Challenge*: Base62 encoding vs hash collision handling, ID generation at scale, read-heavy 100:1 ratio, custom alias conflicts, click analytics.
  * *Key Tech*: Counter/Snowflake-based ID → Base62, KV store, aggressive CDN + Redis caching, async analytics pipeline.
  * 📺 **YouTube**: [NeetCodeIO - Design a URL Shortener (Bitly)](https://www.youtube.com/watch?v=qSJAvd5Mgio) *(~139k+ views, 100% Free)*
  * 📺 **YouTube**: [ByteByteGo - How Does a URL Shortener Work?](https://www.youtube.com/watch?v=HHUi8F_qAXM) *(~181k+ views, 100% Free)*

* **15. Object Storage Service (S3-like Blob Store)**:
  * *Core Challenge*: Flat key namespace over a distributed block layer, metadata/data tier separation, multipart upload of large objects, erasure coding for durability, prefix hot-spotting on partitions.
  * *Key Tech*: Content-addressed chunk store, sharded metadata index, erasure coding (Reed-Solomon), presigned URLs, background checksum scrubbing & repair.
  * 📺 **YouTube**: [ShowOffer - Design an S3-like File System (frequently asked at Databricks)](https://www.youtube.com/watch?v=BS_noBr-UlI) *(~130k+ views, 100% Free)*
  * 📺 **YouTube**: [Hello Interview - Object Storage in System Design Interviews (ex-Meta Staff)](https://www.youtube.com/watch?v=RvaMHMxHjp4) *(~87k+ views, 100% Free)*
  * 📺 **YouTube**: [ByteMonk - How Amazon S3 Achieves 11 Nines of Durability](https://www.youtube.com/watch?v=DaHmxRg2GWc) *(~64k+ views, erasure coding & metadata/data split)*

---

#### 4. Messaging & Real-Time Collaboration (4 Systems)

* **16. WhatsApp / Telegram Chat**:
  * *Core Challenge*: Persistent WebSocket connection manager, presence/last-seen, offline message queue, group fanout, E2E encryption key exchange.
  * *Key Tech*: Connection gateway sharded by user ID, message store (Cassandra), push notification bridge (APNs/FCM).
  * 📺 **YouTube**: [Gaurav Sen - WhatsApp System Design: Chat Messaging Systems](https://www.youtube.com/watch?v=vvhC64hQZMk) *(~2.08M+ views, 100% Free)*
  * 📺 **YouTube**: [Hello Interview - Design WhatsApp (ex-Meta Senior Manager)](https://www.youtube.com/watch?v=cr6p0n0N-VA) *(~305k+ views, 100% Free)*

* **17. Google Docs (Collaborative Text Editing)**:
  * *Core Challenge*: Concurrent edit convergence — Operational Transformation (OT) vs CRDTs, cursor presence, offline edit merge.
  * *Key Tech*: OT server-side transform, or CRDT (RGA/LSEQ) peer merge, WebSocket document sessions, periodic snapshotting.
  * 📺 **YouTube**: [NeetCodeIO - Design Google Docs](https://www.youtube.com/watch?v=9JKBlkwg0yM) *(~108k+ views, 100% Free)*
  * 📺 **YouTube**: [Jordan has no life - Design Google Docs / Real-Time Text Editor](https://www.youtube.com/watch?v=YCjVIDv0zQY) *(~60k+ views, 100% Free)*
  * 📺 **YouTube**: [Martin Kleppmann - Distributed Systems 8.1: Collaboration Software](https://www.youtube.com/watch?v=OqqliwwG0SM) *(~29k+ views, academic rigor on OT/CRDT)*

* **18. Distributed Message Queue (Kafka-scale Broker)**:
  * *Core Challenge*: Append-only partitioned commit log, consumer group offset tracking, replication & ISR, exactly-once semantics.
  * *Key Tech*: Leader/follower partition replication, zero-copy transfer, offset commit log, retention policies.
  * 📺 **YouTube**: [System Design Interview - Distributed Message Queue](https://www.youtube.com/watch?v=iJLL-KPqBpM) *(~328k+ views, 100% Free)*
  * 📺 **YouTube**: [Gaurav Sen - What is a Message Queue and Where is it Used?](https://www.youtube.com/watch?v=oUJbuFMyBDk) *(~1.19M+ views, 100% Free)*

* **19. Notification Service (Multi-Channel Push)**:
  * *Core Challenge*: Multi-channel dispatch (Push/SMS/Email), delivery retries with backoff, deduplication, user preference & rate control, priority queues.
  * *Key Tech*: Kafka job queue, per-channel worker pools, DLQ for poison messages, template service, idempotency keys.
  * 📺 **YouTube**: [System Design Interview - Notification Service](https://www.youtube.com/watch?v=bBTPZ9NdSk8) *(~294k+ views, 100% Free)*

---

#### 5. Geolocation, Spatial & Logistics (4 Systems)

* **20. Uber / Lyft Ride Dispatching**:
  * *Core Challenge*: Spatial indexing (H3 / S2 / Geohash / QuadTree), driver location writes every 4s, matching engine, surge pricing, trip state machine.
  * *Key Tech*: Geo-sharded location service, Redis geo-index, WebSocket driver channel, matching worker.
  * 📺 **YouTube**: [Hello Interview - Design Uber (ex-Meta Staff Engineer)](https://www.youtube.com/watch?v=lsKU38RKQSo) *(~532k+ views, 100% Free)*
  * 📺 **YouTube**: [Gaurav Sen - Designing a Location Database: QuadTrees & Hilbert Curves](https://www.youtube.com/watch?v=OcUKFIjhKu0) *(~278k+ views, 100% Free)*

* **21. Proximity Service / Yelp Nearby Places**:
  * *Core Challenge*: QuadTree vs Geohash vs PostGIS indexing trade-offs, read-heavy radius queries, index rebuild on business updates.
  * *Key Tech*: Geohash prefix index, read replicas, Elasticsearch geo-queries, CDN-cached static business data.
  * 📺 **YouTube**: [ByteByteGo - FAANG Interview: Design a Location-Based Service (Yelp, Google Places)](https://www.youtube.com/watch?v=M4lR_Va97cQ) *(~579k+ views, 100% Free)*
  * 📺 **YouTube**: [InterviewWithBunny - Design Proximity Search: QuadTree vs Geohash vs PostGIS](https://www.youtube.com/watch?v=6K6ihHNkO_0) *(~12k+ views, 100% Free)*

* **22. Food Delivery (DoorDash / Swiggy / Zomato)**:
  * *Core Challenge*: Three-sided marketplace (customer/restaurant/courier), live courier tracking over WebSockets, ETA prediction, order state machine.
  * *Key Tech*: Geo-hashing for courier assignment, WebSocket location stream, order saga with compensating transactions.
  * 📺 **YouTube**: [Gaurav Sen - System Design of DoorDash: Geo-Hashing & WebSockets](https://www.youtube.com/watch?v=iRhSAR3ldTw) *(~134k+ views, 100% Free)*
  * 📺 **YouTube**: [The Tech Granth - Zomato / Swiggy System Design](https://www.youtube.com/watch?v=uBn03yKnlT4) *(~69k+ views, 100% Free)*

* **23. Google Maps / Route Planning**:
  * *Core Challenge*: Road graph partitioning, contraction hierarchies for fast shortest-path, live traffic ingestion, ETA recomputation.
  * *Key Tech*: Tiled graph storage, precomputed shortcuts, traffic telemetry stream, tile CDN.
  * 📺 **YouTube**: [ByteByteGo - Design a Location-Based Service (spatial indexing foundation)](https://www.youtube.com/watch?v=M4lR_Va97cQ) *(~579k+ views, 100% Free)*
  * 📺 **YouTube**: [Gaurav Sen - QuadTrees & Hilbert Curves for Spatial Data](https://www.youtube.com/watch?v=OcUKFIjhKu0) *(~278k+ views, 100% Free)*

---

#### 6. E-Commerce, Payments & High-Concurrency (4 Systems)

* **24. Ticketmaster / Flash Sale (Hot Seat Booking)**:
  * *Core Challenge*: Zero double-booking under extreme contention, distributed seat lock with TTL, virtual waiting room, write serialization on hot rows.
  * *Key Tech*: Redis lock with TTL, optimistic concurrency / `SELECT FOR UPDATE`, queue-based admission control.
  * 📺 **YouTube**: [Hello Interview - Design Ticketmaster (ex-Meta Staff Engineer)](https://www.youtube.com/watch?v=fhdPyoO6aXI) *(~887k+ views, 100% Free)*
  * 📺 **YouTube**: [Jordan has no life - Design Ticketmaster / StubHub](https://www.youtube.com/watch?v=sMgxHf9AU_U) *(~36k+ views, 100% Free)*

* **25. Payment Gateway / Stripe-scale Processing**:
  * *Core Challenge*: Exactly-once transaction semantics, idempotency keys, double-entry ledger, PSP failover routing, reconciliation jobs.
  * *Key Tech*: Idempotency key store, append-only ledger, saga orchestration, async settlement reconciliation.
  * 📺 **YouTube**: [Code with Lucian - Design a Payment System](https://www.youtube.com/watch?v=olfaBgJrUBI) *(~708k+ views, 100% Free)*
  * 📺 **YouTube**: [Arpit Bhayani - Build a Robust Payments Service using Idempotency Keys](https://www.youtube.com/watch?v=m6DtqSb1BDM) *(~65k+ views, 100% Free)*

* **26. E-Commerce Platform (Amazon Catalog & Checkout)**:
  * *Core Challenge*: Inventory consistency across warehouses, cart persistence, catalog search, order orchestration across services.
  * *Key Tech*: Elasticsearch catalog index, inventory reservation with TTL, order saga, CDC to search index.
  * 📺 **YouTube**: [ByteMonk - Global Payment Processing / PayPal Architecture](https://www.youtube.com/watch?v=7MXV7RfNtv0) *(~145k+ views, 100% Free)*
  * 📺 **YouTube**: [Think Software - Payment Gateway & Stripe Product Design](https://www.youtube.com/watch?v=_hfPnViI_N8) *(~78k+ views, 100% Free)*

* **27. Stock Exchange / Low-Latency Trading**:
  * *Core Challenge*: Microsecond-latency order matching, price-time priority, deterministic sequencing, market data fanout.
  * *Key Tech*: In-memory order book, single-writer sequencer, kernel bypass networking, event-sourced replay.
  * 📺 **YouTube**: [Jordan has no life - Low Latency Stock Exchange Design Deep Dive](https://www.youtube.com/watch?v=erusCJu6CQY) *(~35k+ views, 100% Free)*

---

#### 7. Infrastructure, Telemetry & Core Primitives (4 Systems)

* **28. Distributed Rate Limiter**:
  * *Core Challenge*: Atomic counter updates across nodes, algorithm choice (Token Bucket / Sliding Window Log / Sliding Window Counter), local vs centralized state sync.
  * *Key Tech*: Redis + Lua atomic scripts, local in-memory bucket with async sync, per-user/per-IP key sharding.
  * 📺 **YouTube**: [System Design Interview - Rate Limiting (Local & Distributed)](https://www.youtube.com/watch?v=FU4WlwfS3G0) *(~341k+ views, 100% Free)*
  * 📺 **YouTube**: [Tech Dummies - Rate Limiting: Token Bucket, Leaky Bucket, Sliding Logs](https://www.youtube.com/watch?v=mhUQe4BKZXs) *(~323k+ views, 100% Free)*
  * 📺 **YouTube**: [Hello Interview - Design a Distributed Rate Limiter (ex-Meta Staff)](https://www.youtube.com/watch?v=MIJFyUPG4Z4) *(~243k+ views, 100% Free)*

* **29. Distributed Unique ID Generator (Twitter Snowflake)**:
  * *Core Challenge*: 64-bit time-sortable globally unique IDs without coordination — Epoch timestamp (41 bits) + Datacenter ID (5 bits) + Machine ID (5 bits) + Sequence (12 bits). Clock skew and NTP rollback handling.
  * *Key Tech*: Snowflake, UUID v4/v7, Ticket Server, multi-master step-increment. Trade-off: sortability vs coordination cost.
  * 📺 **YouTube**: [Nikhil Lohia - Design a Unique ID Generator (4 Methods)](https://www.youtube.com/watch?v=ogOKDhOa_cs) *(~16k+ views, covers UUID, Ticket Server & Snowflake)*
  * 📺 **YouTube**: [Coding World - Unique ID Generator / Twitter Snowflake Design](https://www.youtube.com/watch?v=Oh9-zd0If9U) *(~10k+ views, 100% Free)*

* **30. Consistent Hashing & Sharding Layer**:
  * *Core Challenge*: Minimizing key remapping on node churn, virtual nodes for load balance, hot-shard avoidance, resharding without downtime.
  * *Key Tech*: Hash ring with vnodes, jump consistent hash, shard router / directory service.
  * 📺 **YouTube**: [ByteByteGo - Consistent Hashing | Algorithms You Should Know](https://www.youtube.com/watch?v=UF9Iqmg94tk) *(~424k+ views, 100% Free)*
  * 📺 **YouTube**: [Hello Interview - Sharding in System Design Interviews (Meta Staff)](https://www.youtube.com/watch?v=L521gizea4s) *(~152k+ views, 100% Free)*

* **31. Distributed Logging, Metrics & Observability (Datadog / Prometheus-scale)**:
  * *Core Challenge*: High-cardinality time-series ingestion, downsampling & retention tiers, distributed trace correlation across services, alert evaluation at scale.
  * *Key Tech*: Time-series DB (Prometheus/M3), Kafka ingest buffer, OpenTelemetry trace context propagation, ELK index lifecycle.
  * 📺 **YouTube**: [ByteByteGo - Top 7 Most-Used Distributed System Patterns](https://www.youtube.com/watch?v=nH4qjmP2KEE) *(~364k+ views, 100% Free)*
  * 📺 **YouTube**: [Hello Interview - Design an Ad Click Aggregator (streaming aggregation blueprint)](https://www.youtube.com/watch?v=Zcv_899yqhI) *(~247k+ views, 100% Free)*

---

## 5. Master Curated Resource Directory

### Top YouTube Channels & Playlists

| Channel / Creator | Playlist & Link | Focus & Highlights |
| :--- | :--- | :--- |
| **ByteByteGo (Alex Xu)** | [ByteByteGo Official Channel](https://www.youtube.com/@ByteByteGo) | Visual system design animations, core scalability concepts, architectural breakdowns |
| **Gaurav Sen (GKCS)** | [System Design Interview Playlist](https://www.youtube.com/playlist?list=PLMCXHnjXnTnvo6alSjVkgxV-VH6EPyvoX) | Fundamental distributed systems concepts, microservices, caches, and database trade-offs |
| **Jordan has no life** | [System Design Deep Dives](https://www.youtube.com/@jordanhasnolife5163) | Rigorous engineering analysis of distributed databases, consensus, and storage engines |
| **Arpit Bhayani** | [System Design Masterclass](https://www.youtube.com/@ArpitBhayani) | Asynchronous architecture, Kafka internals, database internals, and real-world case studies |
| **Hussein Nasser** | [Software Engineering & Databases](https://www.youtube.com/@hnasr) | Deep dives on networking (HTTP/2, QUIC), database query engines, and connection pooling |
| **SudoCODE (Keerti Purswani)** | [System Design Series](https://www.youtube.com/@SudoCODE) | Practical interview walkthroughs and framework execution |

### Authoritative Textbooks
1. **Designing Data-Intensive Applications (DDIA)** by Martin Kleppmann — *The definitive bible for distributed systems engineering*.
2. **System Design Interview – An Insider's Guide (Volume 1 & 2)** by Alex Xu & Sahn Lam — *Gold standard practical interview prep*.
3. **Understanding Distributed Systems** by Roberto Vitillo — *Concise, modern guide to distributed patterns and communication*.
4. **Building Microservices** (2nd Edition) by Sam Newman — *Service boundaries, event-driven design, and database decomposition*.
5. **Site Reliability Engineering (SRE) Book** by Google — *Reliability, alerting, SLOs, and incident management*.

### Top GitHub Repositories & Whitepapers
* 🌟 [donnemartin/system-design-primer](https://github.com/donnemartin/system-design-primer) (280k+ stars): Comprehensive open-source guide to system design with interview questions and flashcards.
* 🌟 [karanpratapsingh/system-design](https://github.com/karanpratapsingh/system-design) (25k+ stars): Visual system design roadmap and curated articles.
* 📄 **Canonical Engineering Whitepapers**:
  - *Google File System (GFS)* & *MapReduce* (Google)
  - *Dynamo: Amazon's Highly Available Key-value Store* (Amazon)
  - *Bigtable: A Distributed Storage System for Structured Data* (Google)
  - *Kafka: a Distributed Messaging System for Log Processing* (LinkedIn)
  - *The Raft Consensus Algorithm* (Ongaro & Ousterhout)

---

## 6. 12-Week Structured Study Schedule & Milestone Tracker

```mermaid
gantt
    title 12-Week High-Level Design (HLD) Study Roadmap
    dateFormat  X
    axisFormat Week %s
    section Foundations
    Networking, Protocols & Load Balancers :active, 1, 2
    section Storage & Caching
    Caching Strategies & Database Engines  : 3, 4
    section Distributed Theory
    CAP, PACELC, Consensus & Replication   : 5, 6
    section Async & Resiliency
    Kafka, Streams, Circuit Breakers       : 7, 8
    section Case Studies
    Social, Storage & Streaming Systems    : 9, 10
    section Mock Interviews
    Geo, Payments & 45-Min Mock Drills     : 11, 12
```

### Action Checklist
- [ ] **Week 1-2**: Master TCP vs UDP, HTTP/2 vs HTTP/3, WebSockets, DNS, CDN PoPs, and Layer 4 vs Layer 7 Load Balancing.
- [ ] **Week 3-4**: Deep-dive Caching patterns (Cache-Aside, Write-Through), Redis failure modes, B-Trees vs LSM-Trees, and Horizontal Database Sharding.
- [ ] **Week 5-6**: Understand CAP, PACELC, Leaderless replication ($R + W > N$), Raft Consensus, and 2PC vs Saga transactions.
- [ ] **Week 7-8**: Build event-driven flows with Apache Kafka, implement Rate Limiting algorithms (Token Bucket), and design Circuit Breakers.
- [ ] **Week 9-10**: Complete comprehensive high-level architectures for:
  - [ ] Twitter / X News Feed (Fanout architecture)
  - [ ] YouTube / Netflix Video Streaming (Transcoding & HLS delivery)
  - [ ] Google Drive / Dropbox (Chunking & Delta sync)
  - [ ] WhatsApp Chat System (Connection management & offline queues)
- [ ] **Week 11-12**: Complete advanced real-time systems and 45-minute timed mock drills:
  - [ ] Uber / Lyft Ride Dispatching (QuadTree & Geohashing)
  - [ ] Amazon Flash Sale / Ticketmaster (Distributed locking & Queueing)
  - [ ] Distributed Unique ID Generator (Twitter Snowflake)
  - [ ] Distributed Rate Limiter
