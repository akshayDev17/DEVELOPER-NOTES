# SQL vs NoSQL vs NewSQL

> **Objective**: Build a decision framework for choosing a database family — **relational, key-value, document, wide-column, graph, search-engine, or NewSQL** — by mapping your *access patterns* (point lookup, range scan, traversal, full-text), *schema rigidity*, *transaction/consistency needs*, *query complexity*, and *scale/partitioning model* to each family's native primitive — and know what is running under the hood (hash tables, LSM trees, inverted indexes, index-free adjacency, consensus) so every choice is driven by the workload, not by hype.

🔙 [Back to Phase 2](../README.md)

---

## 1. Decision Framework — Choose by Access Patterns, Not Hype

- **Start with the queries, not the buzzwords**: write down the product's *concrete* access patterns before touching any vendor — point lookup (`GET user:42`), range scan (`latest 50 messages of chat 7`), traversal (`friends-of-friends`), full-text (`docs containing "quick fox"`), analytics (`SUM(revenue) by month`) — with rough rates (QPS, read:write ratio, latency target).
- **Six decision axes**:
  - **Access pattern** — point lookup → **KV**; range within a key → **wide-column / DynamoDB sort keys**; traversal → **graph**; full-text → **search engine**; ad-hoc JOINs/analytics → **relational / columnar**.
  - **Schema rigidity** — rigid + enforced schema with migrations → **relational**; flexible per-document schema → **document**; denormalized schema designed per query pattern → **wide-column**; schema-less opaque values → **KV**.
  - **Transactions & consistency** — multi-key ACID transactions → **relational / NewSQL**; single-key atomic ops suffice → **KV** (Redis `MULTI`, DynamoDB item transactions); eventual consistency tolerated → **wide-column / document**.
  - **Query complexity** — need JOINs and ad-hoc SQL → **relational / NewSQL**; need in-value queries + aggregations → **document aggregation pipeline** or **search aggregations**; queries are fixed and known up front → **wide-column**.
  - **Scale / partitioning model** — modest scale, vertical + read replicas → **relational**; petabyte write-heavy horizontal → **wide-column** (LSM engines); global low-latency SQL at scale → **NewSQL** (automatic sharding + consensus).
  - **Operational cost** — every NoSQL family pushes *joins, schema, and consistency into application code*; NewSQL buys back SQL+ACID at the price of coordination latency; relational is boring, well-understood, and cheap to operate.
- **Read:write ratio matters**: read-heavy with a hot key set → cache on **Redis**; write-heavy append-only → **wide-column** (LSM absorbs writes); mixed with joins → **relational**.
- **Consistency decides a lot**: if two queries must never disagree (balance + ledger, inventory + order), you need ACID/strong consistency; if a like-count can lag 100ms, eventual consistency is fine and dramatically cheaper.
- **One-sentence rule**: *pick the family whose native primitive matches your dominant access pattern — you pay for every mismatch in application code.*

### Analogy

- *A warehouse with specialized zones*: point-lookup items go in **numbered lockers** (KV — open locker #42 in O(1)); time-stamped shipments go on **long shelves sorted by date** (wide-column — cheap to append, contiguous to scan); narrative records go in **self-contained folders** (document — query inside each folder); routes live on a **wall map** (graph — follow the lines); and a **librarian's subject index** finds things by keyword (search). You wouldn't file a folder in a locker and then try to browse it — and you wouldn't search the whole warehouse for a word that the index already points to.

---

## 2. Relational (PostgreSQL, MySQL)

- **ACID transactions**: atomicity, consistency, isolation (MVCC in Postgres), durability — the gold standard for money, orders, inventory, and any state where two operations must never tear. Full treatment: [Data Modeling & Transactions](../01-data-modeling-transactions/README.md).
- **Structured schema via DDL + migrations**: columns, types, constraints, FKs are enforced by the engine; schema evolution is explicit (ALTER TABLE, migration tools) — painful to change, but that rigidity is what makes the data trustworthy.
- **Complex JOINs + secondary indexes**: the engine can combine any tables at query time (`JOIN orders ON users`), and any column can get an index (B-tree) to serve an access path — the "I don't know my queries yet" database.
- **Row-oriented storage**: rows stored contiguously → great for OLTP (many small reads/writes touching a few rows); **columnar storage (OLAP)** stores each column contiguously → great for compression + full-column scans/aggregates. One engine doesn't do both well — analytics workloads belong in warehouses (or Postgres with columnar extensions).
- **Scaling model**: primarily **vertical** (bigger machine) + **read replicas** (async replication for read scaling); **horizontal sharding is manual** (app-level or middleware), and cross-shard JOINs/transactions get painful — this is exactly the gap NewSQL fills.
- **When to choose**: money/orders/ledgers, strong consistency required, ad-hoc queries and JOINs, moderate write scale, a team that wants boring and safe.
- **PostgreSQL JSONB as a hybrid escape hatch**: a `jsonb` column gives you a **document store inside a relational DB** — schema-flexible payloads (`jsonb_path_ops` GIN indexes, `->>` queries) while keeping ACID, SQL, and JOINs around them. Use it for "mostly relational with one flexible blob", not as a reason to skip MongoDB when you need document-native semantics at scale.
- **Snippet**:
  ```sql
  CREATE TABLE orders (
    id         BIGSERIAL PRIMARY KEY,
    user_id    BIGINT NOT NULL,
    amount     NUMERIC(12,2) NOT NULL,
    status     TEXT NOT NULL DEFAULT 'pending',
    created_at TIMESTAMPTZ NOT NULL DEFAULT now()
  );
  CREATE INDEX idx_orders_user ON orders (user_id);      -- secondary index

  SELECT o.id, u.name
  FROM orders o JOIN users u ON u.id = o.user_id         -- JOIN across tables
  WHERE u.region = 'US' AND o.status = 'paid';
  ```

### Analogy

- *A spreadsheet with enforced columns*: every row must fill the same columns; you cannot add a column without altering the whole sheet (a migration). It is powerful because you can look up and combine across sheets by key — but rigid, and it gets slow when one sheet grows huge (that's when you need sharding).

---

## 3. Key-Value (Redis, Memcached, DynamoDB)

- **O(1) point lookups**: a hash table answers `GET`/`SET` by key in constant time regardless of store size — the defining superpower. No indexes to tune, no query planner.
<a name="object_store"></a>- **Schema-less values**: the value is an opaque blob (string, JSON, binary) — the *application* interprets it; the store never does.
- **No JOINs, no range by default**: you can only fetch by exact key; **DynamoDB adds sort keys** (range within a partition) and secondary indexes (GSI/LSI), which is why it is "KV+" — but the primary model is still one-key-at-a-time.
- **In-memory (Redis, Memcached) vs disk-backed (DynamoDB)**: Redis/Memcached are in-RAM → sub-millisecond but capacity-limited and volatile (Redis persists via RDB/AOF); DynamoDB is disk-backed with SSDs → slower single-digit-ms but effectively unbounded and durable.
- **Rich data structures in Redis**: strings, hashes, lists, sets, **sorted sets** (leaderboards), bitmaps, streams — `INCR` gives atomic counters, `EXPIRE` gives TTLs (session semantics for free).
- **Use cases**: cache (hot reads), sessions, leaderboards (sorted sets), feature flags, rate limiting (counter + TTL), distributed locks, message queues.
- **Trade-off**: *you give up query expressiveness for speed* — "give me all users in city X" requires a **full scan** (see the `kv` demo), which is why real systems put KV in front of a query-capable store, not instead of it.
- **Snippet**:
  ```text
  > SET session:user:42 token-abc     # O(1) write
  > GET session:user:42               # O(1) read
  > INCR page:views:home              # atomic counter (rate limiting)
  > ZADD leaderboard 1500 alice       # sorted set (leaderboard)
  > EXPIRE session:user:42 3600       # TTL (session expiry)
  ```

### Analogy

- *Numbered lockers*: open locker #42 in one step (O(1)), put anything inside, close it. You can never ask "which lockers contain a red bag" without opening every locker one by one. Great when you always know the locker number; useless when you need to search by content.

---

## 4. Document (MongoDB, Couchbase)

- **Hierarchical JSON/BSON documents**: a document is a self-contained nested structure — subdocuments, arrays, mixed types — stored and retrieved as a unit, mapped 1:1 to an object in your app (no ORM impedance mismatch).
- **Flexible schema per document**: no DDL; two documents in one collection may have different fields — evolution is a non-event (add a field, old docs just lack it).
- **Secondary indexes + rich queries**: index any field or array element; query *inside* the value (`addresses.city`), `$regex`, geospatial, text indexes.
- **Aggregation pipeline**: `$match → $group → $sort → $project` — map-reduce-style analytics over documents in the DB, covering many "GROUP BY" needs without SQL.
- **Embedding vs referencing** (the central modeling decision):
  - **Embed** subdocuments/arrays when data is read together and bounded (order lines, addresses, tags) → one read, no joins.
  - **Reference** (`_id` links) when data is shared, unbounded, or independently updated (users in many orders) → multiple reads or `$lookup`.
  - Rule: *embed by default, reference when the child is shared or unbounded* — embedding wrongly causes document bloat and update amplification.
- **Use cases**: product catalogs, user profiles, content/CMS, session/activity feeds — JSON-shaped data with varying fields and read-together hierarchies.
- **Map to the KV family**: *a document store = a key-value store where you can query inside the value* — the `_id` is the key; the difference from Redis is the ability to index and filter the document's internals.
- **Snippet**:
  ```json
  {
    "_id": "user:42",
    "name": "Alice",
    "addresses": [
      { "city": "Bengaluru", "type": "home" },
      { "city": "Pune", "type": "work" }
    ],
    "tags": ["beta", "vip"]
  }
  ```
  ```js
  db.users.find({ "addresses.city": "Bengaluru" })          // query INSIDE the value
  db.orders.aggregate([                                     // analytics pipeline
    { $match: { status: "paid" } },
    { $group: { _id: "$region", total: { $sum: "$amount" } } }
  ])
  ```

### Analogy

- *A filing cabinet of self-contained folders*: every folder holds a nested form that can have different sections per folder (flexible schema), and you can search *inside* folders ("which folders mention Bengaluru?") via an index — which is exactly what a pure locker (KV) cannot do.

---

## 5. Wide-Column (Cassandra, ScyllaDB, HBase, Bigtable)

- **Data model**: a table is a sorted map — **partition key** decides which node owns the row; **clustering columns** define sort order *within* the partition; **column families** group related columns. Reads are point lookups or range scans *within one partition key*.
- **Write-optimized LSM engines under the hood** (link: [storage-engines topic](../02-storage-engines/README.md)): writes go to an in-memory memtable and are flushed as immutable SSTables, compacted in the background → **sequential appends, no in-place updates**, so write throughput stays high on spinning disks and SSDs alike. This is the opposite of a B-tree's read-optimized in-place updates.
- **Denormalized "one table per query pattern" modeling**: you design a table for *each* read pattern (`messages_by_chat(chat_id, msg_id)`, `messages_by_user(user_id, time)`), duplicating data across tables — there are **no JOINs and no secondary indexes on arbitrary columns** in classic Cassandra; you model your way around them.
- **Scale**: horizontal from day one (consistent hashing, virtual nodes), **petabyte-scale write-heavy** workloads — the default choice for time-series, sensor/IoT, event/telemetry ingestion, chat message stores.
- **Consistency**: **quorum-based replication** (tunable `ONE`/`QUORUM`/`ALL`) with a Dynamo-style ring — writes are cheap (no leader), reads may be eventually consistent unless you demand quorum; conflict resolution is LWW (timestamp-based).
- **Snippet**:
  ```sql
  CREATE TABLE messages (
    chat_id UUID,        -- partition key: which node owns the row
    msg_id  TIMEUUID,    -- clustering column: sort order within the partition
    sender  TEXT,
    body    TEXT,
    PRIMARY KEY (chat_id, msg_id)
  ) WITH CLUSTERING ORDER BY (msg_id DESC);
  -- "latest 50 messages of chat X" = ONE partition, contiguous scan:
  SELECT * FROM messages WHERE chat_id = ? LIMIT 50;
  ```

### Analogy

- *A hotel ledger sorted by (room, time)*: every entry is appended in order, so finding "everything for room 7 after 3pm" is a contiguous slice of one page — fast and cheap to append. But "all rooms checked in by Alice" means flipping through the whole ledger, because the ledger is sorted by room, not by guest.

---

## 6. Graph (Neo4j, Amazon Neptune)

- **Model**: **nodes** (entities), **edges/relationships** (typed, with direction), **properties** on both. Relationships are first-class citizens — you query the *connections*, not the entities.
- **Index-free adjacency**: edges are stored *with* their nodes (as pointers/adjacency), so a hop from a node costs **O(degree of that node)** — **independent of total graph size**. A 2-hop query on a 10-node graph costs the same as on a 10-billion-node graph; this is the defining property (see the `graph` demo).
- **Cypher queries**: pattern matching over paths — `MATCH (a)-[:FRIEND*2]->(b)` means "who is 2 hops from a"; variable-length patterns (`*1..3`) do multi-hop traversal natively:
  ```cypher
  MATCH (a:User {name: "Alice"})-[:FRIEND*2]->(b:User)
  RETURN b.name;                        -- friends-of-friends in one pattern

  MATCH (a:User {name: "Alice"})-[:FRIEND*1..3]->(b:User)
  RETURN DISTINCT b.name;               -- 1..3 hops (breadth-first under the hood)
  ```
- **Use cases**: social networks (friends-of-friends, feed graph), **fraud detection** (fraud rings, shared devices/emails, money laundering paths), **recommendation** (co-purchase/person graphs), **routing** (shortest paths, logistics), knowledge graphs, permission/access graphs.
- **When NOT to use**: global scans and aggregates ("average age of all users", "top 10 regions by revenue") — graphs are bad at whole-graph analytics; relational/columnar/analytics engines are built for those. Also avoid graphs if your queries never traverse more than 1–2 hops (a couple of JOINs in SQL suffice).

### Analogy

- *A subway map*: to plan a route you follow the tracks from station to station — the cost depends on how many lines meet at each station (degree), not on how big the whole city map is. A relational "route planner" would instead re-derive the map's connections from a giant table of station pairs on every trip.

---

<a name="inverted_index"></a><a name="bm25"></a>## 7. Search Engines (Elasticsearch, OpenSearch)

- **Inverted index**: the core structure maps every **term → posting list** (docIDs + positions). Query = hash the term, jump to its posting list, intersect/rank only the matching docs → **sub-linear**: cost scales with the *matches*, not the *corpus* (see the `inverted-index` demo):
  ```text
  "quick" -> [(d0, pos 1), (d1, pos 1), (d3, pos 0,4), (d4, pos 6)]
  "fox"   -> [(d0, pos 3), (d4, pos 7)]
  AND     -> [d0, d4]                    # docs containing both terms
  ```
- **Analysis/tokenization pipeline**: text is *analyzed* at index time — lowercase, stop-word removal, stemming/lemmatization, synonyms, n-grams for autocomplete — so queries match on *linguistic* tokens, not raw substrings.
- **Relevance scoring**: **BM25** (successor to tf-idf) scores a doc by term frequency (saturated), inverse document frequency (rare terms weigh more), and document-length normalization — the "best match first" ranking that plain SQL can't express.
- **Near-real-time (NRT)**: docs are buffered and committed to **segments** on a **refresh interval** (default ~1s); segments are immutable and merged in the background — writes are cheap, reads see a slightly lagging snapshot. This is a deliberate consistency/latency trade (search does not need linearizable writes).
- **Aggregations**: `terms`, `date_histogram`, `percentiles` — run analytics *over the inverted index* (log analytics: error rates by service by hour).
- **Use cases**: full-text search (products, docs, chat), **log analytics** (the ELK stack), autocomplete/suggest, faceted navigation, alerting.
- **Why `LIKE '%x%'` can't scale but an inverted index can**: `LIKE '%quick%'` forces the engine to **scan every row and substring-test every value** — O(total rows) per query with no index help (a btree index is useless for a leading-wildcard pattern). An inverted index precomputes "which docs contain term X" at write time, so the read is O(postings of X) — the indexing cost is paid once, up front.

### Analogy

- *The index at the back of a book*: to find every page mentioning "fox" you flip to the index and read "fox → pp. 12, 87" — you never read the whole book. `LIKE '%fox%'` is reading the whole book on every query.

---

## 8. NewSQL (Google Spanner, CockroachDB, TiDB, VoltDB)

- **The pitch**: *SQL + ACID transactions + horizontal scale* — the query model of a relational DB with the scalability story of NoSQL; the answer to "I want Postgres semantics at Cassandra scale".
- **Distributed transactions**: multi-shard/multi-region transactions via **2PC** (prepare/commit across participants) built on a **consensus protocol (Paxos/Raft)** that replicates every write synchronously — so the commit is durable and consistent across replicas before it is acknowledged.
- **Automatic sharding**: data is split into ranges (Spanner splits, CockroachDB ranges, TiDB regions) that **split/merge and rebalance automatically**; the SQL layer routes queries to the right shards, so JOINs and transactions span shards transparently — no manual sharding like classic relational.
- **Spanner TrueTime**: Google Spanner exposes **external consistency** using **TrueTime** — GPS + atomic-clock hardware gives a bounded clock uncertainty (ε), and commit waits out the uncertainty so transaction timestamps order *real-time* correctly even across continents. This is how it offers "linearizable" transactions globally without a single global lock.
- **Trade-offs**: **complexity and latency vs NoSQL** — every transaction pays consensus (multiple round trips), so single-key hot paths are slower than a tuned KV/wide-column store; operational expertise (and sometimes specialized hardware, e.g. Spanner's clock infrastructure) is heavier; you don't get it for free.
- **When**: global strong-consistency SQL at scale — cross-region finance/inventory/ledgers, multi-tenant SaaS that needs ACID and unbounded scale, "Postgres but sharded" without the app-level sharding pain.
- **Snippet** (CockroachDB/TiDB/Spanner all speak SQL):
  ```sql
  BEGIN;                                     -- distributed ACID transaction
  UPDATE inventory SET qty = qty - 1
   WHERE sku = 'A1' AND warehouse = 'BLR';
  INSERT INTO orders (sku, qty, region) VALUES ('A1', 1, 'BLR');
  COMMIT;                                    -- atomic across shards AND regions
  ```

### Analogy

- *A bank that learned to shard*: all the rigor of a single ledger (ACID), but the ledger is automatically split across many branches (shards), and every transaction is synced through a consensus protocol so *any* branch's read agrees with *all* others — with a global clock (TrueTime) guaranteeing that a transaction committed at 2:00:00 is visible to every read at 2:00:01, even across oceans. You pay for that guarantee in every transaction's latency.

---

## 9. Choosing Summary

### Comparison table

| Family (examples) | Schema | Consistency | Scale / partitioning | Native query | Best-fit use cases |
|---|---|---|---|---|---|
| **Relational** (PostgreSQL, MySQL) | Rigid, enforced (DDL + migrations) | ACID, strong | Vertical + read replicas; manual sharding | SQL: JOINs, secondary indexes, ad-hoc | Money/orders, strong consistency, complex queries |
| **Key-Value** (Redis, Memcached, DynamoDB) | Schema-less values | Single-key atomic (Redis); eventual across nodes (Dynamo) | Horizontal hash partitioning (Dynamo); single-node in-memory (Redis) | O(1) point lookup; range via sort keys (DynamoDB) | Cache, sessions, leaderboards, rate limiting |
| **Document** (MongoDB, Couchbase) | Flexible per document | Per-doc atomic; multi-doc transactions (MongoDB ≥ 4.0); eventual in clusters | Horizontal via shard key | Query inside values + aggregation pipeline | Catalogs, profiles, CMS, JSON-shaped data |
| **Wide-Column** (Cassandra, ScyllaDB, HBase, Bigtable) | Denormalized per query (partition + clustering keys) | Tunable (quorum; eventual by default, LWW) | Horizontal, petabytes, write-optimized (LSM) | Point + range scan within a partition key | Time series, IoT/sensor, write-heavy events |
| **Graph** (Neo4j, Amazon Neptune) | Nodes, edges, properties | ACID (Neo4j) | Horizontal via partitioning; traversal stays local | Traversal (Cypher, BFS/DFS) | Social, fraud, recommendation, routing |
| **Search** (Elasticsearch, OpenSearch) | Loose documents + inverted index | Near-real-time (eventual-ish, refresh interval) | Horizontal shards + replicas | Full-text, BM25 ranking, aggregations | Full-text search, log analytics, autocomplete |
| **NewSQL** (Spanner, CockroachDB, TiDB) | SQL schema | ACID, globally strong (consensus + TrueTime) | Automatic horizontal sharding | Full SQL + distributed transactions | Global strong-consistency SQL at scale |

### Worked decision example — a chat app (WhatsApp-style)

- **Conversations (chat rooms)** — low volume, membership + last-message metadata must never tear, and you need transactions → **relational (PostgreSQL)** (small table, vertical scale is fine) *or* one document per conversation. Joins with user profiles are ad-hoc and cheap here.
- **Messages** — the write-heavy hot path (millions/day, append-only), read pattern is "recent messages of a conversation, paginated by time" → **wide-column (Cassandra)**: `PRIMARY KEY (conversation_id, msg_id)` gives one-partition range scans; the LSM engine absorbs the write rate; quorum reads keep it fast. (A time-series/event store or Kafka + consumer is the sibling alternative.)
- **Full-text chat search** ("find the message about the flight") → **Elasticsearch**: index every message as a document, BM25 ranking, aggregations for "mentions by person"; NRT freshness (~1s) is fine for search.
- **Presence / typing indicators** → **Redis** (KV): `SET presence:user:42 online EX 60` — ephemeral, O(1), TTL cleanup, zero schema.
- **Why not one store for everything?** Each access pattern maps to a different native primitive: messages in Postgres would bottleneck the write path and pagination; search in Postgres means `LIKE '%x%'` full scans; presence in Cassandra means a table with nothing but writes and TTLs. Polyglot persistence is the point — pick per pattern, integrate via IDs.

### Interview cheat sheet

- Need **JOINs / ad-hoc SQL / strong consistency** → **relational (PostgreSQL)**.
- Need **1M writes/s of time-series / IoT / events** → **wide-column (Cassandra)**.
- Need **full-text search / ranking** → **Elasticsearch / OpenSearch**.
- Need **traversals** (friends-of-friends, fraud rings, routing) → **graph (Neo4j)**.
- Need **cache / session / leaderboard / rate limiting** → **Redis**.
- Need **flexible JSON with query-inside-value + aggregation** → **MongoDB**.
- Need **global strong-consistency SQL at scale** → **NewSQL (Spanner / CockroachDB / TiDB)**.
- Quick heuristic: if you can name the *exact key* you want → KV; if you can name the *exact query* you want → wide-column; if you *don't know the queries yet* → relational (schema + indexes) or search (for text); if the queries *connect entities* → graph.

---

## Code Demos

- **`kv`** — [`code/kv/main.go`](code/kv/main.go): a Redis-like bounded key-value store (`map[string]string` + a hash-map-indexed doubly-linked list for **LRU eviction**). Seeds 12 session keys into a capacity-10 store, forces evictions, touches two hot keys, and shows the eviction order (`1, 2, 4, 5, 6`) — the touched keys survive, untouched ones go first (the Phase-1 caching pitfall: unbounded caches thrash; naive eviction kills hot keys). Also runs a 100k-iteration point-lookup loop (count-based, deterministic) and prints why "all users in city X" forces a full scan.
  - Run: `cd code && go run ./kv`
- **`inverted-index`** — [`code/inverted-index/main.go`](code/inverted-index/main.go): tokenizes 6 fixed documents (lowercase + strip punctuation), builds an inverted index `term → []posting{docID, positions}`. Prints the full index, a two-term `And` query (posting-list intersection), and a **BM25-flavored ranked** query (tf, idf, doc-length normalization), plus the sub-linear-vs-`LIKE '%x%'` full-scan commentary.
  - Run: `cd code && go run ./inverted-index`
- **`graph`** — [`code/graph/main.go`](code/graph/main.go): an 11-user social graph with BFS `degreesOfSeparation` and `friendsOfFriends(user, depth)`. Prints shortest paths (`Alice → Diana in 2 hops via [Alice Bob Diana]`), an unreachable pair, depth-2 friends-of-friends, and the relational contrast — a depth-3 traversal needs **3 self-JOINs** in SQL, while index-free adjacency costs **O(degree) per hop**, independent of graph size.
  - Run: `cd code && go run ./graph`

All demos are **stdlib-only** (zero external dependencies), deterministic (fixed seed data, sorted output, no map-iteration-order or time dependence), and self-terminating.

---

# Appendix

- **Martin Kleppmann** (2017). *Designing Data-Intensive Applications* — Chapters 1–3 (data models and storage engines). O'Reilly Media. https://dataintensive.net/
- **Avinash Lakshman, Prashant Malik** (2009). *Cassandra — A Decentralized Structured Storage System*. LADIS 2009. https://www.cs.cornell.edu/projects/ladis2009/papers/lakshman-ladis2009.pdf
- **Fay Chang et al.** (2006). *Bigtable: A Distributed Storage System for Structured Data*. OSDI 2006. https://research.google/pubs/pub27898/
- **Giuseppe DeCandia et al.** (2007). *Dynamo: Amazon's Highly Available Key-value Store*. SOSP 2007. https://www.allthingsdistributed.com/files/amazon-dynamo-sosp2007.pdf
- **James C. Corbett et al.** (2012). *Spanner: Google's Globally-Distributed Database*. ACM Transactions on Computer Systems 30(3). https://research.google/pubs/pub39966/
- **MongoDB** (n.d.). *MongoDB Documentation*. https://www.mongodb.com/docs/
- **Redis** (n.d.). *Redis Documentation*. https://redis.io/docs/latest/
- **Apache Cassandra** (n.d.). *Apache Cassandra Documentation*. https://cassandra.apache.org/doc/latest/
- **Neo4j** (n.d.). *Getting Started — Graph Database Concepts*. https://neo4j.com/docs/getting-started/
- **Elastic** (n.d.). *How Full-Text Search Works*. https://www.elastic.co/docs/solutions/search/full-text/how-full-text-works
- **Cockroach Labs** (n.d.). *CockroachDB Documentation*. https://www.cockroachlabs.com/docs/
- **PingCAP** (n.d.). *TiDB Documentation*. https://docs.pingcap.com/tidb/stable
