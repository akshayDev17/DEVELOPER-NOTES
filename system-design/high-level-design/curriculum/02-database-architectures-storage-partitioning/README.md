# Phase 2: Database Architectures, Storage Engines & Partitioning

🔙 [Back to High-Level Design master](../../README.md)

> **Objective**: Select, model, replicate, and horizontally scale databases to handle petabyte-scale datasets.

> **Source phase**: [Phase 2 of the HLD coursework](../../README.md#phase-2-database-architectures-storage-engines--partitioning)

---

## Why this phase exists

Every HLD interview eventually lands on data: *which store do you pick, how does it store bytes on disk, and how do you make it handle a billion users?* This phase answers those three questions, after first settling how the data is modeled and what a transaction promises — and each answer feeds the next:

0. **Data modeling & transactions** decide what must stay true: one copy of each fact, and which changes must happen together.
1. **Storage engines** explain *why* a write-heavy system picks Cassandra over MySQL (LSM vs B+Tree, and the amplification trade-offs).
2. **SQL vs NoSQL vs NewSQL** maps *workload shape* (point lookups, JOINs, traversals, full-text, time-series) to *store family*.
3. **Scaling & partitioning** explains how any of those stores becomes *horizontal* — replication for reads, sharding for writes, and consistent hashing to keep rebalancing cheap.

```mermaid
flowchart TD
    subgraph Phase2["Phase 2: Database Architectures"]
        T0["0. Data Modeling & Transactions<br/>Normalization • Denormalization<br/>ACID • Isolation levels • MVCC"]
        T1["1. Storage Engines Under the Hood<br/>B+Tree vs LSM-Tree • WAL • Memtable • SSTables<br/>Read / Write / Space Amplification"]
        T2["2. SQL vs NoSQL vs NewSQL<br/>Relational • Key-Value • Document • Wide-Column<br/>Graph • Search • NewSQL"]
        T3["3. Database Scaling & Partitioning<br/>Replication (Single/Multi-Leader, Leaderless)<br/>Sharding (Range / Hash / Directory)<br/>Consistent Hashing (Ring • Vnodes)"]
        T4["4. Spatial Indexing<br/>Geohash • Quadtree • R-tree • H3 • S2<br/>Radius search • Moving points"]
    end
    T0 --> T1 --> T2 --> T3 --> T4
```

---

## Core Topics (one directory each)

| # | Core Topic | Directory | Notes + Go demos |
|---|------------|-----------|------------------|
| 0 | **Data Modeling & Transactions** | [`01-data-modeling-transactions/`](01-data-modeling-transactions/README.md) | Keys, normal forms, denormalization, ACID, anomalies, isolation levels, MVCC (SQL walkthroughs, no Go demos) |
| 1 | **Storage Engines Under the Hood** | [`02-storage-engines/`](02-storage-engines/README.md) | B+Tree vs LSM-Tree, WAL + Memtable + SSTables, Read/Write/Space Amplification |
| 2 | **SQL vs NoSQL vs NewSQL** | [`03-database-types/`](03-database-types/README.md) | Relational, Key-Value, Document, Wide-Column, Graph, Search, NewSQL |
| 3 | **Database Scaling & Partitioning** | [`04-scaling-partitioning/`](04-scaling-partitioning/README.md) | Replication (lag + quorum `R + W > N`), Sharding, Consistent Hashing |
| 4 | **Spatial Indexing** | [`05-spatial-indexing/`](05-spatial-indexing/README.md) | Geohash, quadtree, R-tree, H3, S2, radius search, moving points, sharding by location |

Each core-topic directory contains a `README.md`, and all but data modeling also a `code/` directory:

- a `README.md` — bullets, analogies, and interview-ready takeaways for every subtopic in the phase's "Core Topics to Master" list;
- a `code/` directory — runnable **Go** demonstrations (stdlib only) that make the concepts observable, e.g.:

```bash
cd 02-storage-engines/code        && go run ./btree   # B+Tree: in-place page updates, splits, range scan
cd 02-storage-engines/code        && go run ./lsm     # LSM: memtable -> SSTables -> compaction + amplification counters
cd 02-storage-engines/code        && go run ./wal     # WAL: crash recovery, torn-record detection
cd 03-database-types/code         && go run ./kv      # Redis-like KV store with LRU eviction
cd 03-database-types/code         && go run ./inverted-index  # Elasticsearch-like full-text search
cd 03-database-types/code         && go run ./graph   # Neo4j-like BFS traversal (friends-of-friends)
cd 04-scaling-partitioning/code   && go run ./replication        # replication lag + quorum R+W>N
cd 04-scaling-partitioning/code   && go run ./sharding           # range vs hash vs directory, hot-shard salting
cd 04-scaling-partitioning/code   && go run ./consistent-hashing # mod-N vs ring vs vnodes vs jump hash
cd 05-spatial-indexing/code       && go run ./geohash            # cell-edge case, 3x3 radius search
cd 05-spatial-indexing/code       && go run ./quadtree           # depth follows density
```

---

## Suggested reading order

0. **Data Modeling & Transactions** first — what the database is promising.
1. **Storage Engines** next — the byte-level *why* behind every "SQL vs NoSQL" claim you will make.
2. **SQL vs NoSQL vs NewSQL** — now you can justify the *store choice* in terms of engine behavior and workload.
3. **Scaling & Partitioning** — the *multi-node* layer that turns any single store into a distributed one (replication, sharding, consistent hashing).
4. **Spatial Indexing** last — it builds on sorted indexes and shard keys to answer "what is near me?".

---

# Appendix

- **Martin Kleppmann** (2017). *Designing Data-Intensive Applications* — Chapters 3 (Storage and Retrieval), 5 (Replication), 6 (Partitioning). https://dataintensive.net/
- **HLD coursework master README** — *Phase 2: Database Architectures, Storage Engines & Partitioning* (Core Topics to Master list). [`../README.md#phase-2-database-architectures-storage-engines--partitioning`](../../README.md)
