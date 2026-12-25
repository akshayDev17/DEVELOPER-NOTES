# Distributed Caching (Patterns, Eviction, Pitfalls)

> **Objective**: Master **why** caching works (reads ≫ writes, hot data in fast memory), the **four caching patterns** (cache-aside, write-through, write-behind, refresh-ahead), the **eviction policies** (LRU, LFU, FIFO, TTL, random), and the **three classic pitfalls** (breakdown/thundering herd, penetration, avalanche) with their fixes — the exact set interviewers ask about.

🔙 [Back to Core Scalability Building Blocks & Caching](../README.md)

---

## Why Cache

- **Reads ≫ writes** in most systems (a feed, catalog, or profile is read hundreds of times per write) → caching exploits that skew.
<a name="redis"></a>- **Hot data in fast storage** — in-memory stores (**Redis**, **Memcached**) — sits **in front of slow storage** (**DB**, disk) → **lower latency**, **higher throughput**, **DB offload** (fewer queries ever reach the DB).
- **Multi-layered caching**: the cache exists at **every layer** — **CDN** (edge) → **L7/reverse-proxy cache** → **app-level cache** (in-process or Redis) → **DB buffer pool** — each layer absorbs its own share of reads, so a miss at one layer may still hit the next.

### Analogy

- *Workbench vs. toolbox shed*: keep the tools you use constantly on the **workbench** (memory, milliseconds) instead of walking to the **toolbox shed** (disk/DB, tens of milliseconds) on every single use — and keep the most-used tools on the bench nearest your hand (the multiple cache layers).

---

## Caching Patterns

### Cache-Aside (Lazy Loading)

- **Read**: check the cache first; on a **miss**, read the **DB** and **populate the cache** (with its TTL). **Write**: write the **DB** and **invalidate** the cache entry — never update the cache directly; the next read repopulates it.
- **Pros**: **simple**; the cache only holds data that is **actually read** (no wasted memory on cold data).
- **Cons**: **first read is a miss** (cold start — needs pre-warming); **invalidation windows** can serve **stale data** (a read racing between the DB write and the invalidation).

### Write-Through

- **Writes go to the cache first, and the cache synchronously writes to the DB** → the cache is **always consistent** with the DB → **no invalidation needed** (readers never see stale data).
- **Cost**: **every write pays cache + DB latency** (two round-trips on the write path) — poor fit for write-heavy workloads.

### Write-Behind (Write-Back)

- **Writes go to the cache** and are **asynchronously drained to the DB in batches** by a background flusher → **very fast writes**, high write throughput (writes are acknowledged at memory speed).
- **Cost**: **risk of data loss** if the cache dies **before the drain**; a **window of DB staleness** (DB readers see old data until the batch flushes).

### Refresh-Ahead

- The cache **automatically reloads an entry shortly BEFORE its TTL expires** (based on access patterns / predicted usage) → **avoids the miss spike** that cache-aside suffers when a hot key expires (see thundering herd below).
- **Cost**: **background load** (a background refresh thread/system) + **wasted refreshes** for entries nobody actually reads.

**Comparison one-liner**: **cache-aside** = read-optimized but pays misses; **write-through** = strong consistency, slow writes; **write-behind** = fastest writes, riskier; **refresh-ahead** = smooths expiry misses.

### Analogies

- *Cache-aside — the fridge*: check the **fridge** first; on a miss, go to the **store** (DB), and **put the new item in the fridge** when you get home; when an item goes bad (invalidated), you simply buy it again next time.
- *Write-through — shopping list + store inventory*: you update your **shopping list** (cache) **and** the **store's inventory** (DB) at the **same time**, every time — always in sync, but every update costs two writes.
- *Write-behind — sticky note*: jot expenses on a **sticky note** (cache) all day and update the **ledger** (DB) once at the end of the day in a batch — fast, but if you lose the note you lose the day's data.
- *Refresh-ahead — restocking the fridge*: you restock **before** the milk runs out (TTL), so the family never hits an empty fridge at the worst possible moment.

---

## Cache Eviction Policies

- **LRU** — evict the **least-recently-used** entry; a **good default** that handles **recency** (works for most real workloads).
- **LFU** — evict the **least-frequently-used** entry; good for **stable popularity**, but a **stale popular item can pin the cache** (an old hit-count champion never leaves) → **needs decay/aging** of counts.
- **FIFO** — evict the **oldest inserted** entry; **naive** — ignores usage entirely (a hot entry inserted long ago gets evicted).
- **TTL-based** — evict when the entry's **time-to-live expires**; not an "eviction policy" per se but how caches **enforce freshness** — pairs with any policy above.
- **Random** — evict an arbitrary entry; **surprisingly decent** when hit patterns are uniform.
- **Redis default**: `allkeys-lru` (any key, LRU).

### Analogy

- *Library shelf*: **LRU** tosses the book you **haven't opened the longest**; **LFU** tosses the book you've **opened least often** — but the encyclopedia you read once in 2019 can sit there forever (the stale-popularity pin, needing decay); **FIFO** just removes whatever was shelved first regardless of who reads it.

---

## Classic Caching Pitfalls (memorize — interview staples)

### Cache Breakdown / Thundering Herd (Dogpile)

- A **hot key expires**, and a burst of concurrent requests **ALL miss** → they all **hammer the DB at once** (a herd of identical lookups).
- **Fix 1 — mutex / single-flight**: only **one request refreshes the cache**; the others **wait for it** (or serve the stale value) — DB sees one query, not N.
- **Fix 2 — pre-warming**: refresh the hot key **before it expires** — refresh-ahead applied to that specific key.

### Cache Penetration

- Queries for keys that **don't exist** can never hit the cache (nothing to store) → a **miss every time**, hammering the **DB** with useless lookups (e.g., a user-id that was never created; attacks with random ids).
- **Fix 1 — cache the null/empty result** (negative caching) with a **short TTL**.
- **Fix 2 — Bloom Filter in front**: a fast "**definitely not in set**" check — **false positives possible, false negatives impossible** — a key the filter rejects never touches the DB.

### Cache Avalanche

- **Many keys expire at the same time** (e.g., all written with the **same TTL**, or a **cache service restart**) → a **wall of simultaneous misses** → DB overload.
- **Fix — TTL jitter**: add **random jitter** (`TTL + rand(0..N)`) so expirations **spread out**; also stagger the initial population, or use a **two-level** (local + shared) cache to survive a shared-cache restart.

### Analogies

- *Breakdown — vending machine*: the **ONE popular item** runs out at **lunchtime** and a huge queue forms — everyone asks the stockroom at once instead of one person restocking for all.
- *Penetration — the stockroom*: customers keep asking for items the store **never sold**; every query still goes to the stockroom, and there is never anything to shelve.
- *Avalanche — warehouse shelf-tags*: all the **shelf-tags expire at midnight**, so everything is restocked **at once** — one giant restocking surge instead of a steady trickle.

---

## Code Demos

- **`caching-patterns`** — [`code/caching-patterns/main.go`](code/caching-patterns/main.go): runs a scripted read/write workload under Cache-Aside, Write-Through, Write-Behind (async drain), and Refresh-Ahead — comparing hit rate, DB load, and write behavior.
- **`eviction-policies`** — [`code/eviction-policies/main.go`](code/eviction-policies/main.go): runs the same access sequence through LRU, LFU, FIFO, and TTL-based caches — showing which entries each policy evicts and the resulting hits.
- **`cache-pitfalls`** — [`code/cache-pitfalls/main.go`](code/cache-pitfalls/main.go): simulates the three pitfalls with fixes — breakdown (single-flight mutex), penetration (caching nulls), avalanche (TTL jitter) — quantifying DB load before/after each fix.
- Run: `cd code && go run ./caching-patterns`, `go run ./eviction-policies`, `go run ./cache-pitfalls`.

---

# Appendix

- **Microsoft Azure Architecture Center** (n.d.). *Cache-Aside pattern*. https://learn.microsoft.com/en-us/azure/patterns/cache-aside
- **Redis documentation** (n.d.). *Key eviction* (LRU/LFU policies). https://redis.io/docs/latest/develop/reference/eviction/
- **Memcached wiki** (n.d.). https://github.com/memcached/memcached/wiki
- **Burton H. Bloom** (1970). *Space/Time Trade-offs in Hash Coding with Allowable Errors*. Communications of the ACM. https://dl.acm.org/doi/10.1145/362686.362692
- **Martin Kleppmann** (2017). *Designing Data-Intensive Applications* — Chapter 12 (derived data; caches) and the caching discussion in Chapters 1-2. O'Reilly Media.
