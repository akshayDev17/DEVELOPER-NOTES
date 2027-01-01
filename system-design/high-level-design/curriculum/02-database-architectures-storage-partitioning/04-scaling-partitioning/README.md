# Database Scaling & Partitioning (Replication, Sharding, Consistent Hashing)

> **Objective**: Master how databases scale past a single node — replicating data for reads and availability, sharding (partitioning) for write and storage scale, and consistent hashing so nodes can join/leave without reshuffling everything.

🔙 [Back to Phase 2](../README.md)

---

## Why Scale

- **A single node has hard ceilings**: CPU, RAM, disk IOPS, network bandwidth, and the `WAL`/`binlog` write path. A single database node typically handles only ~1k–10k writes/sec and a few TB of data — past that, reads *or* writes break.
- **Two independent scaling problems**:
  - **Read scaling** — solved by *replicas* (read-only copies) and *caches* (Redis/Memcached). Reads are idempotent, so copies are safe. Most workloads are read-heavy (e.g., 90% reads), so this is usually the first bottleneck and the cheapest fix.
  - **Write scaling** — *cannot* be solved with replicas or caches: every write must be durably stored somewhere, so the write path is inherently single-node until you **shard**. Writes are the harder problem — they force partitioning, consistency trade-offs, and cross-node coordination.
- **Vertical scaling (scale up)**: buy a bigger machine (more cores/RAM/NVMe). Trivial operationally (no code changes, no data movement), but hits hard limits (biggest box available), is non-linearly expensive, and keeps a single point of failure.
- **Horizontal scaling (scale out)**: add more machines. Near-linear capacity on commodity hardware, but every node adds distributed complexity: replication, partitioning, consistency, rebalancing, and failure handling.
- **When each kicks in** (typical progression):
  1. Single node → add replicas + cache once reads saturate.
  2. Add an async write path / batch / queue once writes lag.
  3. **Shard** once a single node's write throughput *or* storage capacity is the ceiling (the ~10k writes/sec or ~TB-scale wall).
  4. Consistent hashing / rebalancing machinery becomes mandatory the moment shards are added/removed.
- **Rule of thumb**: scale vertically until it stops being cheap, add read copies next, and only then split writes — sharding is the most expensive option (data movement, hot spots, cross-shard queries), so it should be the last lever you pull.
### Analogy
  - A single cashier (one DB node) can serve a small shop. As the queue grows you first add *more tills that only read the same ledger* (read replicas), then a *faster cashier* (scale up), and only when the ledger itself is too big to hold or write fast enough do you split customers across separate registers by rule (sharding) and hire a floor manager to keep the split fair (rebalancing / consistent hashing).

---

## Replication

- **Replication** = keeping copies of the same data on multiple nodes. Goals: **availability** (survive node failure), **read scalability** (serve reads from many nodes), **latency** (serve from a nearby replica), **durability** (multiple copies survive disk loss).
- The core design question for every scheme: *how do changes on one node reach the others, and what happens when nodes are down or slow?* The three classic answers: **single-leader**, **multi-leader**, **leaderless**.

### Single-Leader (Master–Slave) Replication

- **One leader** accepts all writes; followers (replicas/slaves) apply the *same operations in the same order*; reads may go to any node. Simple mental model: "one source of truth for writes, copies for reads."
- **How the change stream is implemented** — three styles of replication log:
  - **Statement-based**: forward the SQL/statement itself. Breaks on non-determinism (`NOW()`, `RAND()`), auto-increment, triggers, and stored procedures.
  - **WAL shipping**: ship the storage engine's write-ahead log bytes (PostgreSQL, MySQL/InnoDB). Tightly coupled to the storage format — replicas must run the same engine version.
  - **Logical (row-based) log**: ship logical change records — "inserted row with these values" (MySQL binlog row format). Decoupled from storage internals → replicas can run different versions, and the stream can feed other systems (CDC, data warehouses).
- **Async vs sync replication**:
  - **Synchronous**: leader blocks the commit until a follower acks → zero data loss if that follower survives, but a slow follower slows every write; common compromise is **semi-sync** (one sync follower, rest async).
  - **Asynchronous**: leader commits locally and lets followers catch up → low write latency, but followers lag → stale reads, and a leader crash before propagation can **lose acknowledged writes**.
- **Read replicas scale reads** (read-after-write is NOT guaranteed): put read-only traffic on followers; the write path remains single-node, so the leader is the throughput bottleneck for writes.
- **Replication lag & the three classic problems** (DDIA Chapter 5):
  1. **Read-your-writes**: user writes to the leader, then reads from a lagging follower and doesn't see their own write. *Fix*: route the user's own reads to the leader (read-after-write consistency), or read from a replica that has caught up.
  2. **Monotonic reads**: user reads a *newer* value from one follower, then an *older* value from another — reads "go backwards in time". *Fix*: pin each user to a single replica (sticky sessions / hash on user id).
  3. **Consistent-prefix (causal) reads**: two causally related writes (e.g., question then answer) are observed in the wrong order across replicas/partitions. *Fix*: keep causally related writes on the same partition, or track dependencies with **Lamport clocks / version vectors**.
  - Other fixes: **wait for catch-up** (read with "minimum version" so the replica serves only once it has that version), **version pinning**, or read from the leader (demo-verified below).
### Analogy (single-leader)
  - A bank branch: the *manager* (leader) is the only one allowed to ink transactions into the ledger; *tellers* (followers) photocopy the ledger and answer customers. A teller's copy can be a few hours stale — your deposit is invisible at another teller's desk (read-your-writes), and asking two tellers in a row can show your balance moving backwards (monotonic reads). Reading at the manager's desk always shows the latest.

### Multi-Leader Replication

- **Multiple nodes accept writes**; each leader replicates its writes to the others (leader-to-leader). No single write authority.
- **When it's used**:
  - **Multi-datacenter**: one leader per DC — writes stay local (low latency), replicate async across DCs, and the system survives a whole DC outage.
  - **Offline-first apps**: each device is a leader (local DB that syncs later) — mobile/desktop apps (e.g., notes, calendar).
  - **Collaborative editing**: concurrent edits merged from many clients.
- **The price: write conflicts.** Two leaders can accept concurrent writes to the *same key* and each will consider theirs authoritative. Resolution strategies:
  - **Last-write-wins (LWW)**: keep the write with the newest timestamp/version — simple, but *silently loses data* (an older-timestamped but semantically important write vanishes); only acceptable when losing writes is tolerable.
  - **Merge**: combine values (e.g., union of sets, add for counters); **CRDTs** (conflict-free replicated data types) make merges commutative and convergent by construction.
  - **Explicit conflict handling**: record the conflict and surface it to the app/user (like overlapping calendar invites) instead of auto-resolving.
- Without resolution, conflicts are **lost or leave replicas permanently divergent** — so every multi-leader design needs a conflict-resolution policy at read/write time plus background reconciliation.
### Analogy (multi-leader)
  - Two managers at two branches both ink the same customer's ledger during a network outage — each "knows" their version is right (concurrent write conflict). LWW = keep the later timestamp (may erase an important note); merge/CRDT = combine both entries; explicit = flag the contradiction for the customer to resolve.

### Leaderless (Dynamo-Style) Replication

- **Any replica accepts reads and writes** — no leader at all (DynamoDB's original design, Cassandra, Riak, Voldemort). Writes fan out to all N replicas; the system is available as long as enough respond.
- **Quorum reads/writes**: `R + W > N` — a write is acked when **W** replicas accept it, a read is valid when **R** replicas respond, and `N` is the replica count. The inequality guarantees the **read set and write set must intersect on ≥ 1 replica**, so a read always sees the latest acknowledged write (the overlapping replica holds it).
  - *Why*: with `R + W > N`, two sets of sizes R and W drawn from N elements cannot be disjoint — pigeonhole principle.
  - **N = 3 intuition**: `W = R = 2` (`N/2 + 1` each) tolerates 1 unavailable replica and still reads the latest write.
  - **Tuning**: `W=R=N` → strict but slow (every op needs all replicas); `W=1, R=1` → fastest, but a read can miss the latest write (write ∩ read = ∅); per-operation choice is how DynamoDB offers "eventual vs strong" reads.
- **Repair mechanisms** (what makes it eventually consistent):
  - **Read repair**: a read that sees stale versions writes the newest value back to the stale replicas (fixes on the read path).
  - **Hinted handoff**: when a replica is down, another node temporarily accepts its writes and replays them when it returns — write availability despite failures.
  - **Sloppy quorums**: during a partition, accept writes on *any* N nodes, not the "right" ones — higher availability, but a write may live outside its intended replica set and only be reconciled later.
  - **Anti-entropy**: background process reconciles replicas; **Merkle trees** let each replica compare per-range hashes cheaply so only divergent ranges need the actual data transferred (Cassandra).
### Analogy (leaderless)
  - A group chat where anyone can post and everyone keeps a copy (each member is a replica). You're only told "posted" once **W** members confirm receipt, and you only trust a read once **R** members answered — `R + W > N` means the group you asked (read set) and the group that confirmed the post (write set) necessarily share a member, so you can't miss your own message unless the groups are too small.

---

## Sharding (Horizontal Partitioning)

- **Sharding** = splitting the dataset across nodes so each node (shard/partition) holds a *disjoint subset* — the only way to scale **write throughput and storage** (replicas only scale reads).
- A shard is usually itself a replicated unit (e.g., Cassandra: each partition is replicated across N nodes); the partitioning scheme decides *which* node(s) own a given key.

### Partition Key Selection

- The **partition key (shard key)** decides which shard owns a row. Requirements, in tension:
  - **High cardinality**: many distinct values → the load can actually spread across many shards (sharding on a boolean gives you 2 shards' worth of spread).
  - **Even distribution**: no single value or range dominates (a `user_id` is even if users are equal; `timestamp` is even but time-correlated).
  - **Aligned with access patterns**: the common queries should hit **one shard** (single-shard lookups); secondary access patterns that span shards become scatter-gather.
- **The cardinality-vs-hotspot tension**: a great *distribution* key (like timestamp) can be a terrible *hotspot* key (all recent data lands together); a great *hotspot* key (like celebrity id) has awful cardinality for spreading load. Pick the key that balances both against *your* access pattern — this is the single most important sharding decision.
- Example sketch: shard by `user_id` (hash) for a per-user social feed (each user's data on one shard) vs shard by `created_at` (range) for a time-series (ordered scans, but "today" is always one hot shard).

### Range-Based Partitioning

- Keys are split into **sorted ranges** (e.g., `user:0000..1999 → shard A`, `2000..3999 → shard B`); each shard owns a contiguous range of the key space.
- **Pros**: efficient **range scans** (ordered, one shard), natural locality ("all rows for key prefix X"), and simple "give me everything between X and Y" queries (time series, per-user row scans).
- **Cons**: **hot spots** — monotonically increasing keys (timestamps, auto-increment ids) all land on the *newest* shard; skewed keys (celebrity ids) cluster in one range.
  - Sketch: `ts:2024-06-01T00:00:00Z .. ts:2024-06-01T23:59:59Z → shard "day-06-01"` — yesterday's shard idles while today's burns.
- Used by: HBase / Bigtable (region splits), CockroachDB, MongoDB's (legacy) range sharding.

### Hash-Based Partitioning

- `shard = hash(partition_key) % N` — the hash spreads keys uniformly **regardless of key skew** (celebrity ids and timestamps distribute evenly).
- **Pros**: even distribution by construction; no hot ranges; predictable placement.
- **Cons**: **destroys ordering** — range scans and non-key lookups become **scatter-gather** (query every shard, merge results); the partition key's original sort order is lost.
- Used by: Cassandra (Murmur3 partitioner), DynamoDB (hash key + optional sort key), MongoDB hashed sharding, Redis Cluster (CRC16 → 16,384 slots).

### Directory-Based Partitioning

- A **lookup service** (directory) maps `key → shard` (e.g., a ZooKeeper/etcd-backed table, or a shard-routing table in the app).
- **Pros**: **flexible rebalancing** — move a hot key between shards by updating one directory entry, no global rehash, no data reshuffle for the rest of the keys; great for small key sets or extreme skew.
- **Cons**: **extra hop** per request (directory lookup latency), the directory is a **SPOF** (must be replicated/HA'd), and the directory itself needs capacity and consistency.
- Used by: early eBay/Pinterest-style user-sharding designs (`user_id → shard` mapping table), and as the "escape hatch" when range/hash alone can't fix a hot key.

### Secondary Indexes Across Partitions

- **Local index (document-partitioned)**: the index is stored *with* the data partition → each partition indexes only its own rows. Simple, write-friendly (index write is local), but a query on the indexed column must hit **every shard** (scatter-gather). Used by Cassandra secondary indexes, MongoDB.
- **Global index (term-partitioned)**: the index is itself partitioned by the *indexed value* → a point lookup hits exactly one index shard (fast, no scatter), but **writes now touch two partitions** (data write + index write) and the two are hard to keep transactionally atomic — DynamoDB GSIs are updated asynchronously (eventually consistent). Used by DynamoDB GSI, Elasticsearch.

### Hot Shards & Mitigations <a name="hot_shards"></a>

- **Symptom**: one shard takes disproportionate load (celebrity account, trending topic, today's timestamps) — it saturates CPU/IO while siblings idle; a hot shard defeats the whole point of sharding.
- **Salting**: append a random suffix to the hot key and split it across shards:
  - `celebrity:42` → `celebrity:42:0 .. celebrity:42:9` (10 salted keys spread over shards).
  - Reads **fan out** to all salted parts and merge (scatter-gather); each part carries ~1/10 of the load.
  - Trade-offs: fan-out read cost, more writes, and salting breaks ordered access for that key — salt *only* the keys that need it.
- **Compound / prefix keys**: `user_id:timestamp` — a hot user's rows spread across partitions by the timestamp suffix while per-user range scans stay intact.
- **Split the hot shard**: if a partition is too large/hot, split it into smaller ranges (HBase region split, Cassandra adding tokens) so the load spreads over more nodes.
- **Cache the hot key**: serve the celebrity's profile from a cache so the underlying shard stays cold.
- **Replicate the hot key**: keep extra read copies of just that key on several nodes and read from any of them — no key-rewrite and no fan-out, but it only helps reads and the copies must be kept in sync (writes still hit one primary).
- **Detect first, then mitigate**: none of the above should be applied to every key. Find the hot ones with per-key request counters over a sliding window, or a heavy-hitters sketch (Count-Min Sketch / Space-Saving top-K) when the key space is too large to count exactly; flag keys above a threshold and apply a mitigation to those only.
- **Which fix when**:

  | Hot-key shape | First choice | Fallback |
  |---|---|---|
  | Read-heavy (profile, product page) | **Cache** the key, then **replicate** | Salt (costs fan-out) |
  | Write-heavy (counter, flash-sale stock) | **Salt** + aggregate on read | Split the shard, or isolate the key |
  | A hot *range* (monotonic keys, today's timestamps) | **Split the hot shard** / compound key | Change the shard key |

- **Orthogonal to the placement function**: ring, vnodes, jump hash and mod-N all place a *key* on one node, so none of them spreads *one key's requests*. Mitigations therefore live **above** placement. The one difference: a ring can add or move a node's arcs to shed a hot range, while [jump consistent hash](#jump-consistent-hash) has no weights and can only grow at the end — so with jump hash, hot keys must be handled by caching, replication or salting, never by moving ranges.
- **Not to be confused with** a *hot-key expiry stampede* (a cached hot key expires and many readers miss at once) — that is a cache-coherence problem, covered under [distributed caching](../../01-scalability-building-blocks/02-distributed-caching/README.md).
- **Resharding/rebalancing** (see below) and **consistent hashing** are the systemic answers — the move-cost problem is exactly what consistent hashing was invented to minimize.

### Resharding & Rebalancing<a name="resharding"></a>

- Nodes join/leave and workloads drift → data must **move between shards**; the problem is **move cost** (network + I/O on both ends, and reads/writes during the move).
- `hash(key) % N` makes this catastrophic: adding a node remaps **nearly all keys** (all caches miss at once — thundering herd, mass data movement).
- **Range-based**: split/merge ranges — movement is proportional to the moved range only, and splits can be done incrementally.
- **Directory-based**: movement is "free" for the data (just repoint the directory) but the directory must scale.
- **Consistent hashing** (next section): adds/removes a node while moving only ~1/N of keys — the standard answer for cache clusters and key-value stores.
- Operational notes: rebalance **incrementally** (never stop-the-world), during low load, and keep the replication factor in mind (moves must also re-replicate).
### Analogy (sharding)
  - A library split by author surname: **range** = shelves A–G / H–N / O–Z — finding "M" is one shelf, but the S shelf is overflowing (hot spot). **Hash** = each book goes to shelf `hash(title) % 3` — shelves fill evenly, but finding all books by one author now means checking all three shelves (scatter-gather). **Directory** = a concierge who tells you which floor any book is on — easy to move a book (update the log), but everyone queues at the concierge (extra hop + SPOF), and a celebrity author's fan-club rush still swamps one floor until you split that author across rooms (salting).

---

## Consistent Hashing <a name="anti_entropy"></a>

### The Naive `hash(key) % N` Problem<a name="modulo_hashing"></a>

- `shard = hash(key) % N` is simple and even — but the mapping depends on `N` itself.
- **When `N` changes** (add or remove a node), the modulus changes for *every* key: **nearly all keys move** — only ~1/N stay put (measured: 5→6 nodes moves 832 of 1000 keys, ~5/6 ≈ 833 — [code: mod-N demo](code/consistent-hashing/main.go#L158-L165)).
- Consequences: mass data movement, every cache entry invalidated at once (**thundering herd** — the new node is immediately hammered as all clients refill), and cluster-wide rebalancing cost.
- Fix goal: **make key→node placement independent of N** except for the small fraction of keys that actually need to move.

### The Hash Ring

- **Both nodes and keys are hashed onto a circle** (0..2^64): `node = first node clockwise from hash(key)` (wrap at the end).
- Adding/removing a node changes ownership **only for keys in that node's arc** — roughly `1/N` of keys (measured: adding a 6th node moves 140–178 of 1000, ~1/6 ≈ 167; removing node-2 moves exactly its ~239 owned keys, the other 761 stay put).
- **Implementation** ([`main.go`](code/consistent-hashing/main.go)): [`buildRing`](code/consistent-hashing/main.go#L44-L51) hashes each node name to a position and sorts the slice; [`owner`](code/consistent-hashing/main.go#L53-L61) returns the first node whose position is ≥ the key's hash, and falls through to `ns[0]` when none is — that last line is the wrap-around that makes the line a circle. Measured numbers above come from the [ring demo](code/consistent-hashing/main.go#L167-L190). (The demo scans linearly; production code binary-searches the sorted slice, O(log n).)
- Remaining keys keep their owner → **minimal data movement, caches stay warm** — this is the whole point (Karger et al. 1997, for web-cache hot-spot relief).
- **Lumpiness caveat**: with few nodes (5–10 positions), random ring positions give uneven shares (one node may own 2× another's keys) — which is exactly what vnodes fix.

### Virtual Nodes (Vnodes)

- Each **physical node occupies many ring positions** (e.g., 100–1000 vnodes; Cassandra's `num_tokens` — default 16 in 4.x, 256 in older 2.x releases).
- **Why**: many positions per node average out the lumpiness — balance goes from max/min ratio ~2.0 (5 positions) to ~1.3 (500 positions) in the demo, and stddev drops ~3×.
- Also enables **gradual rebalancing**: a new node takes a small slice from every existing node instead of one big contiguous arc.
- **Implementation**: [`vnodeRing`](code/consistent-hashing/main.go#L71-L80) hashes `"<node>-v000" … "<node>-v099"` as separate ring positions and reuses the same `buildRing`/`owner` — no new structure; [`physical`](code/consistent-hashing/main.go#L63-L69) strips the `-vNNN` suffix to recover the real node. Numbers above come from the [vnode demo](code/consistent-hashing/main.go#L192-L209) (balance stats: [`balanceStats`](code/consistent-hashing/main.go#L113-L136)).
- Used by: **Cassandra** (vnodes by default), **DynamoDB** (internal token ranges), **Memcached clients** (libketama), **Riak**, ScyllaDB.
- Trade-off: more vnodes = smoother balance but a bigger token map in memory and more movement on membership changes.

### Jump Consistent Hash

- **Lamping & Veach (2014)**: the "modern alternative" — a *memoryless* algorithm that maps each key to a bucket with **minimal redistribution**, `O(log n)` time and **O(1) memory** (no ring stored at all).
- Idea: simulate adding buckets one at a time; for each key, "jump" forward to the largest bucket the key lands in — the final bucket is the answer. Adding a bucket moves exactly the ~1/N of keys that fall into it (measured: 178 of 1000, ≈ 1/6).
- **Implementation**: [`jump`](code/consistent-hashing/main.go#L86-L95); measured in the [jump demo](code/consistent-hashing/main.go#L211-L220).
- **Constraint**: buckets are numbered `0..N-1` — it supports adding/removing only at the **end** of the list, no arbitrary node names and no weighted nodes. That's why it's ideal for shard-id / partition-id lists that fit in memory, not for named server clusters.
- Used in: Google's internal systems and open-source ports (e.g., `go-jump-consistent-hash`); a common choice for **shard selection in DB middleware** and for mapping entities to shards when the shard list is small.

### Real-World Usage

- **Cassandra** — Murmur3 hash + vnodes + consistent-hashing-style token rings (plus hinted handoff, read repair, Merkle-tree anti-entropy).
- **DynamoDB** — hash key → internal token ranges (consistent hashing under the hood) with GSIs as global indexes.
- **Memcached** (libketama) — consistent hashing so adding a cache node doesn't flush the whole cluster.
- **Discord** — consistent hashing / jump hashing to map guilds to shards so resharding doesn't reshuffle everything.
- **ScyllaDB** — Cassandra-compatible token ring with improved internals.
### Analogy (consistent hashing)
  - Assigning students to teachers by birthday on a **circular calendar**: each teacher owns the arc after their birthday. A new teacher takes only the students in their small arc (~1/N); `hash % N` would be "seat number = student number mod number of rooms" — adding a room re-seats *everyone*. Vnodes = every teacher has 100 tiny markers so no teacher gets a giant empty or overloaded arc.

---

## Code Demos

- **[`code/replication`](code/replication/main.go)** — two sections in one program:
  - *Section A (single-leader lag)*: a leader + 2 followers with fixed async lag (1 and 2 ticks). The printed timeline shows the user's write invisible on lagging followers (read-your-writes), reads going backwards across two followers (monotonic-reads violation at t=3: `v2` then `v1`), convergence to eventual consistency, and the "read from the leader" fix.
  - *Section B (quorum)*: N=3 with r1 down. With `W=2, R=2` every read's consulted set intersects the write set `{r0,r2}` and sees the latest write; with `W=1, R=1` the intersection is `∅` and reads miss it. Prints the write-set ∩ read-set argument explicitly for every read.
  - Run: `cd code && go run ./replication`
- **[`code/sharding`](code/sharding/main.go)** — the same 2,000-key set (1,000 `user:*` + 1,000 ascending `ts:*`) through 3 shards × 3 strategies, with weighted query counts (10 celebrity users = 80% of traffic; newest 100 timestamps hot):
  - Range: per-shard counts show two hot spots — celebrities (oldest ids) pile onto shard 0 (~8,657 queries) and recent timestamps cluster on the last shard.
  - Hash (FNV-1a % 3): balanced (~3,500 per shard) — "user hash is fine"; directory: same balance, then demonstrates moving individual celebrity keys without a global reshuffle.
  - **Salting**: splits `celebrity:42` into `celebrity:42:0..9`, prints the fan-out read and before/after per-shard load.
  - Run: `cd code && go run ./sharding`
- **[`code/consistent-hashing`](code/consistent-hashing/main.go)** — deterministic FNV-1a over 1,000 keys (`key000..key999`):
  - mod-N: adding a 6th node moves **832/1000** keys (≈ (N-1)/N); hash ring: only **140** move (~1/6), and removing node-2 moves exactly its **239** owned keys.
  - vnodes: per-node balance improves from max/min 2.04 / stddev 57.4 to 1.32 / 19.6 with 100 vnodes per node; vnode-ring add moves 157.
  - jump consistent hash: **178** moved with O(1) memory; a final comparison table summarizes all four.
  - Note: a long constant suffix is appended to hashed names (see package comment) — FNV-1a's weak avalanche on trailing-byte-differing inputs would otherwise cluster `node-0..node-4` into a tiny arc and degenerate the ring.
  - Run: `cd code && go run ./consistent-hashing`

---

# Appendix

- **Martin Kleppmann** (2017). *Designing Data-Intensive Applications* — Chapter 5 "Replication" & Chapter 6 "Partitioning". https://dataintensive.net/
- **Giuseppe DeCandia et al.** (2007). *Dynamo: Amazon's Highly Available Key-value Store* (SOSP '07). https://www.allthingsdistributed.com/files/amazon-dynamo-sosp2007.pdf
- **David Karger et al.** (1997). *Consistent Hashing and Random Trees: Distributed Caching Protocols for Relieving Hot Spots on the World Wide Web* (STOC '97). https://dl.acm.org/doi/10.1145/258533.258660
- **John Lamping, Eric Veach** (2014). *A Fast, Minimal Memory, Consistent Hash Algorithm*. https://arxiv.org/abs/1406.2294
- **ByteByteGo** (2021). *Consistent Hashing | Algorithms You Should Know*. https://www.youtube.com/watch?v=UF9Iqmg94tk
- **Apache Cassandra Documentation**. *Cassandra Architecture Overview* (partitioning, vnodes, replication). https://cassandra.apache.org/doc/latest/cassandra/architecture/overview.html
- **Donne Martin**. *system-design-primer — Sharding*. https://github.com/donnemartin/system-design-primer#sharding
