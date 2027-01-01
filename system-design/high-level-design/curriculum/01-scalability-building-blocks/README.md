# Phase 1: Core Scalability Building Blocks & Caching

🔙 [Back to High-Level Design master](../../README.md)

> **Objective**: Decouple monolithic bottlenecks using stateless tiers, load distribution, and multi-layered caching.

> **Source phase**: [Phase 1 of the HLD coursework](../../README.md#phase-1-core-scalability-building-blocks--caching)

---

## Why this phase exists

Before any clever architecture, every scalable system answers two boring-but-critical questions: *how do requests get spread across machines* (load balancing) and *how do we stop hammering the database for the same hot data* (caching). These two building blocks — plus the request path in front of them (DNS → CDN → LB → app → cache → DB) — are the skeleton of nearly every system design interview answer.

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

---

## Core Topics (one directory each)

| # | Core Topic | Directory | Notes + Go demos |
|---|------------|-----------|------------------|
| 1 | **Monolith vs Microservices** | [`01-monolith-vs-microservices/`](01-monolith-vs-microservices/README.md) | One deployable unit vs many; deployment, scaling and discovery |
| 2 | **Load Balancing** | [`02-load-balancing/`](02-load-balancing/README.md) | L4 vs L7, Round Robin / Weighted / Least Connections / IP Hash / Consistent Hashing, health checks & graceful draining |
| 3 | **Distributed Caching** | [`03-distributed-caching/`](03-distributed-caching/README.md) | Cache-Aside / Write-Through / Write-Behind / Refresh-Ahead, eviction (LRU/LFU/FIFO/TTL), pitfalls (breakdown, penetration, avalanche) + fixes |

Each core-topic directory contains:
- a `README.md` — dense, exam-ready bullets with analogies for every subtopic in the phase's "Core Topics to Master" list;
- for load balancing and caching, a `code/` directory — runnable **Go** demonstrations (stdlib only), e.g. `cd 02-load-balancing/code && go run ./lb-algorithms`.

---

## Suggested reading order

1. **Monolith vs Microservices** first — what is being deployed and scaled.
2. **Load Balancing** — how requests reach the app tier.
3. **Distributed Caching** — how the app tier stops re-reading the same data from the DB (and the pitfalls that break caches in production).
