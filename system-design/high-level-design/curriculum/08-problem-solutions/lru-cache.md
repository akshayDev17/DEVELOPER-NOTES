# LRU Cache — Thought Tree

🔙 [Back to Problem Solutions & Thought Trees](./README.md) · [Back to HLD master](../../README.md)

> **Problem (verbatim)**: "Design an LRU (Least Recently Used) cache."

That is the whole brief. No capacity, no size, no topology, no concurrency model. And — unlike a "complete app" — this is a *component*, not a product. So the tree below will grow *from* the component's concrete behaviour and only reach outward to the other modules where the component genuinely touches them. Here is the thinking, from nothing.

---

## Contents

1. [The thought stream](#the-thought-stream)
   - [Seed — observe, don't abstract](#seed--observe-dont-abstract)
   - [Thought 1 — "used" must be tracked on every touch → the O(1) demand → first clarifying question](#thought-1--used-must-be-tracked-on-every-touch--the-o1-demand--first-clarifying-question)
   - [Thought 2 — the value is a copy → who owns the truth? → second clarifying question](#thought-2--the-value-is-a-copy--who-owns-the-truth--second-clarifying-question)
   - [Thought 3 — a cache is a place, and places have addresses → third clarifying question](#thought-3--a-cache-is-a-place-and-places-have-addresses--third-clarifying-question)
   - [Thought 4 — two things at once → the mutable structure → fourth clarifying question](#thought-4--two-things-at-once--the-mutable-structure--fourth-clarifying-question)
   - [Thought 5 — "full" is not the only way a value goes bad → a second clock → fifth clarifying question](#thought-5--full-is-not-the-only-way-a-value-goes-bad--a-second-clock--fifth-clarifying-question)
   - [Thought 6 — what breaks under load, and does anyone watch? → resiliency and observability](#thought-6--what-breaks-under-load-and-does-anyone-watch--resiliency-and-observability)
2. [The tree](#the-tree)
3. [Branch → module cross-map](#branch--module-cross-map)
4. [The collapse: tree → diagram](#the-collapse-tree--diagram)
5. [Rote traps to avoid (the anti-checklist)](#rote-traps-to-avoid-the-anti-checklist)

---

## The thought stream

*Written in first person, in the order the thoughts actually arrive — not the order they'll appear in the final answer.*

### Seed — observe, don't abstract

> "Before I draw a single box, what *is* this thing? A cache is a **faster memory placed in front of a slower store** — a database, a file, another service. Its whole reason to exist is *speed*: if a cache is not faster than the store behind it, it is dead weight and should not exist. And 'LRU' is not a data structure, it is a **claim about what to throw away when the box is full** — the item nobody has touched for the longest time. So this component is two verbs, **get** and **put**, each of which must stay *fast*, plus one recurring decision — **which item dies when it's full**. Nothing else is given."

That sentence is the seed. Everything below grows from poking at it. Note what is *not* here: no hash map, no linked list, no Redis. Those are conclusions, and they come later.

### Thought 1 — "used" must be tracked on every touch → the O(1) demand → first clarifying question

> "Look at the verbs. `get(key)` finds the value or says 'miss'. `put(key, value)` inserts or overwrites. But 'least recently used' is a claim about an **order** — of *every* key, by how recently it was touched. So every touch must move that key to the front of the recency order, and when the box is full and a new key arrives, the key at the **back** must be found and removed. Three operations — find-by-key, move-to-front, evict-the-back — and each must be O(1), because if `put` degrades to 'scan for the oldest key', the cache is now *slower* than the store it fronts, and the whole thing is pointless."

That O(1) demand is the *reason* a specific data structure is forced (a hash map for find-by-key, a doubly-linked list for the recency order). But I must not name it yet — first there is an ambiguity the verbs hide:

**Clarifying question #1 — "What does 'used' mean — does a put refresh recency, or only a get?"**

*Observation that birthed it:* both `get` and `put` reach for a key, but "used" only tells me to track *recency*, not *which verb counts as a use*.

**The fork:**
- **Both verbs count** → the "move to front" fires on `get` *and* `put`. A key you keep writing stays "hot" even if it is never read. This is the canonical LRU (LeetCode's answer, Redis's behaviour).
- **Only `get` counts** → a `put` does not promote; a key written once but never read is the *first* thing evicted. This matters when writes are a *buffering* path and you want to protect read-hot data from being flushed by write traffic.

> Note the birth: *"look at the verb"* (rule 1) turned "two verbs" into "what counts as a touch", and the answer changes where the "move to front" is wired. The question was never "should I use a linked list?" — the list is the *answer* that falls out after I know what a use is.

### Thought 2 — the value is a *copy* → who owns the truth? → second clarifying question

> "Now follow the value. `put` hands the cache a value — but that value already lives in the slower store behind it. So the cache is holding a **copy**. That raises the question the verbs hide: when I evict an item, am I throwing away a disposable copy, or the *only up-to-date copy in the system*?"

**Clarifying question #2 — "Is this a read cache (the backing store is always the source of truth), or a write-back cache (the cache holds the newest write)?"**

*Observation that birthed it:* eviction *destroys* a value, and whether that is harmless depends on whether the slower store still has the newest one.

**The fork:**
- **Read cache (cache-aside)** → every value also lives in the backing store; eviction is *free* — just drop the node. Simple, safe, and the classic default.
- **Write-back** → the cache may hold the *only* copy of a recent write. Eviction must **flush to the backing store first**, and if the box dies between write and flush, that write is **gone** (→ durability → **resiliency** / **database**). "Evict" is no longer an O(1) drop; it is a durability decision.

<details>
<summary>How a write-back cache stays O(1) while evicting</summary>

- Flush the evicted item **synchronously** → simple, but a slow store makes `put` block, which violates the speed requirement from the seed.
- Flush **asynchronously** (write-behind): the evicted item goes to a background drain queue and the store is written later. `put` stays fast, but a crash now loses *everything still in the queue* — the durability/performance trade is explicit.

</details>

### Thought 3 — a cache is a *place*, and places have addresses → third clarifying question

> "A cache lives *somewhere*. If I build it inside one process, only that process sees it — another process on the same box, or another box entirely, has its own empty cache and its own recency order. 'The LRU item' is then a *local* notion, not a fleet-wide one. But the moment I want *every* request — from any machine — to hit the same hot key without each machine warming its own copy, the cache stops being a variable inside my program and becomes a **service** I talk to over the network."

**Clarifying question #3 — "One cache per process/box, or one shared cache the whole fleet talks to?"**

*Observation that birthed it:* a cache is located *somewhere*; whether it is per-box or shared changes what "full" and "the LRU item" even mean.

**The fork:**
- **Per-box / in-process** → zero network, the hash map + linked list lives inside the app, simplest correct thing; but each box warms its own cache, so the hit ratio is per-box.
- **Shared (e.g. Redis / Memcached)** → one cache for the fleet. Now there is a **client ↔ cache wire protocol** (→ **networking**), the key space is **sharded across nodes** (→ **scalability** / **partitioning**), and "which node owns key K" plus "what is the fleet-wide LRU order" become **coordination** questions (→ **distributed-theory**).

### Thought 4 — two things at once → the mutable structure → fourth clarifying question

> "Now poke the structure I was forced toward in Thought 1 — a hash map plus a doubly-linked list. It is **mutable, pointer-chasing shared state**. Two `put`s arriving at once both try to re-wire the list (move their node to the head, maybe evict the tail). Interleave them and the pointers cross and the list is silently corrupted. So *before* I worry about many machines, I have to worry about **two threads on one box**."

**Clarifying question #4 — "Is this single-threaded, or can two requests hit it concurrently?"**

*Observation that birthed it:* the recency order is a mutable list re-wired on *every* access; two concurrent re-wirings can corrupt it.

**The fork:**
- **Single-threaded** → no lock; one thing at a time; the LeetCode answer is safe because nothing interleaves.
- **Concurrent** → need mutual exclusion: one coarse lock (simple, but the whole cache serializes into a bottleneck), or **stripe the cache into shards** each with its own lock — a hash of the key picks the shard, so unrelated keys rarely collide. This is the **distributed-systems-theory** muscle (contention + coordination), just at thread scale.

> Note: if Thought 3 already answered "shared", then "concurrent" is *guaranteed* — many apps talk to one cache — and the coordination question climbs from threads to machines.

### Thought 5 — "full" is not the only way a value goes bad → a second clock → fifth clarifying question

> "LRU answers *what to evict when full*. But two other things can make a cached value bad that have nothing to do with capacity. First, the value can go **stale** — the profile changes, the price changes; my copy is now wrong even though the box is not full. Second, the box can **die** and take every cached value with it. LRU is silent about both."

**Clarifying question #5 — "Is recency the only eviction trigger, or does a value also expire (TTL)?"**

*Observation that birthed it:* LRU evicts only on *capacity*, but a cached value is a copy that can go *stale*, so "evict" has a second trigger — age — that the recency order does not capture.

**The fork:**
- **Recency only** → one clock: the recency order. Simplest, but stale data persists until capacity forces it out.
- **Recency + TTL** → two clocks: capacity (LRU) and freshness (TTL). A TTL'd item is dropped on read (lazy) or by a background sweeper (eager) even if it is the most-recently-used. The two mechanisms must not fight (a stale item should not "look hot").

### Thought 6 — what breaks under load, and does anyone watch? → resiliency and observability

> "Two consequences fall out of 'what if it breaks' (rule 5), no new fork needed:
> - **Eviction under load → thundering herd.** Evict a hot key and a hundred concurrent readers all miss at once, all fetch from the backing store, and the store is stampeded by the very traffic the cache was supposed to absorb. The fix — *single-flight* (coalesce the N misses into one fetch, everyone else waits on it) — is a **resiliency** building block.
> - **Does anyone observe this?** A cache whose hit ratio, miss ratio, and eviction rate are invisible is undebuggable. 'Did my cache help?' is an **observability** question — the third word in the resiliency module — and it is *not* free; it rides on the same hot path that must stay O(1)."

---

## The tree

*Every leaf is tagged with the module it lands in. The diamond nodes are the clarifying questions — the forks.*

```mermaid
flowchart TD
    Seed["<b>Design an LRU cache</b><br/>a faster store in front of a slower one<br/>two verbs (get, put) + 'which item dies when full'"]

    Seed --> V1["verb: get / put<br/>recency tracked on every touch<br/>find / move-to-front / evict-back must be O(1)"]
    Seed --> V2["it holds a <b>copy</b> — who owns the truth?"]
    Seed --> V3["it lives <b>somewhere</b> — per box or shared?"]
    Seed --> V4["two at once — the list is mutable shared state"]
    Seed --> V5["full is not the only way a value goes bad"]
    Seed --> V6["what breaks under load? does anyone watch?"]

    V1 --> Q1{"Q1: does a put<br/>count as a use?"}
    Q1 -->|"both verbs"| S1["hash map + doubly-linked list<br/>get/put/evict all O(1)<br/>[scalability]"]
    Q1 -->|"get only"| S1b["put doesn't promote<br/>write-then-never-read evicted first<br/>[scalability]"]

    V2 --> Q2{"Q2: read cache or<br/>write-back?"}
    Q2 -->|"read cache"| S2["eviction is free — just drop the node<br/>[scalability]"]
    Q2 -->|"write-back"| DB2["evict must flush to store first<br/>crash between write &amp; flush = data loss<br/>[resiliency] × [database]"]
    DB2 --> A2["flush synchronously, or write-behind in background?<br/>[async] × [resiliency]"]

    V3 --> Q3{"Q3: per-box or<br/>one shared cache?"}
    Q3 -->|"per-box / in-process"| S3["hash map + DLL inside the app<br/>zero network, per-box hit ratio<br/>[scalability]"]
    Q3 -->|"shared (Redis/Memcached)"| N3["client ↔ cache over the wire<br/>[networking]"]
    N3 --> S3b["key space sharded across nodes<br/>consistent hashing<br/>[scalability] × [database]"]
    N3 --> D3["which node owns key K?<br/>fleet-wide LRU order + invalidation<br/>[distributed-theory]"]

    V4 --> Q4{"Q4: single-threaded<br/>or concurrent?"}
    Q4 -->|"single"| S4["no lock — one thing at a time<br/>[scalability]"]
    Q4 -->|"concurrent"| D4["coarse lock, or stripe into shards<br/>contention → coordination<br/>[distributed-theory]"]

    V5 --> Q5{"Q5: recency only,<br/>or recency + TTL?"}
    Q5 -->|"recency only"| S5["one clock: the recency order<br/>[scalability]"]
    Q5 -->|"recency + TTL"| R5["two clocks: capacity + freshness<br/>lazy expiry on read / background sweeper<br/>[scalability] × [resiliency]"]

    V6 --> R6["evict a hot key → N readers miss at once<br/>thundering herd → single-flight coalescing<br/>[resiliency]"]
    V6 --> O6["hit ratio / miss ratio / eviction rate<br/>observability on the hot path<br/>[resiliency]"]
```

---

## Branch → module cross-map

| HLD module | Where the tree touched it |
|---|---|
| **scalability-building-blocks** | The home module — this *is* a scalability building block: the O(1) hash map + doubly-linked list, capacity-as-eviction, sharding a shared key space (Thoughts 1, 2, 3, 5) |
| **distributed-systems-theory** | Concurrency (coarse lock vs striping), which-node-owns-key-K, fleet-wide LRU order, cross-node invalidation (Thoughts 3, 4) |
| **resiliency-reliability-observability** | Write-back data loss on crash, thundering herd → single-flight, hit/miss/eviction observability (Thoughts 2, 5, 6) |
| **database-architectures-storage-partitioning** | The *partitioning* half is real (sharding the key space); the *storage-engine* half is thin — it appears only as the durable store behind a write-back cache (Thoughts 2, 3) |
| **networking-foundations** | Thin and conditional — only if the cache is *shared* does a client↔cache wire protocol appear (Thought 3) |
| **asynchronous-processing** | Thin and conditional — only the write-behind drain of a write-back cache is genuinely async (Thought 2) |

Honest tally: **four modules reached with weight** (scalability, distributed-theory, resiliency, database-partitioning), **two reached thinly and only conditionally** (networking, async). That is *not* a gap to paper over — it is the truth about a component: an LRU cache is a **scalability building block** first, and it only touches the wire or a queue if you choose "shared" or "write-back". None of the six is fabricated into existence.

---

## The collapse: tree → diagram

The whole trick is that the *diagram is the conclusion of the tree, not its start*. The tree reaches two collapses, because the answer splits at **Q3** (per-box vs shared):

**Collapse A — the data structure (the core, reached by Thought 1).** Assume: both verbs count as a use, read cache, concurrent-but-striped. The three O(1) demands collapse into a hash map (find-by-key) plus a doubly-linked list (recency order):

```mermaid
flowchart LR
    Get["get(k) → O(1)"] --> Cache
    Put["put(k,v) → O(1)"] --> Cache

    subgraph Cache["LRU cache = hash map + doubly-linked list"]
        direction LR
        HM["hash map (key → node)"] -.-> N1["k1:v1"]
        HM -.-> N2["k2:v2"]
        HM -.-> N3["k3:v3"]
        N1 -->|"next"| N2 -->|"next"| N3
        N3 -->|"prev"| N2 -->|"prev"| N1
    end

    N1 --> Head["MRU (head)"]
    N3 --> Tail["LRU (tail) → evicted when full"]
```

The dotted edges are O(1) lookup; the horizontal chain is the recency order; the head is the most-recently-used and the tail is the next to die.

*Reality note: real systems such as Redis don't always keep a strict O(1) list — Redis's LRU is an **approximation** that samples a few candidate keys on eviction, trading exactness for simplicity. That is a **choice**, visible only because the strict structure was the conclusion first.*

**Collapse B — the topology (reached by Thought 3, only if "shared").** If Q3 forks to "shared", the collapse is a distributed box diagram instead:

```mermaid
flowchart LR
    Apps["App servers (the fleet)"] -->|"get/put over the wire"| Cache
    subgraph Cache["shared LRU cache (sharded key space)"]
        direction LR
        A["node A<br/>owns its slice<br/>local LRU order"]
        B["node B"]
        C["node C"]
    end
    Cache -->|"write-back: async drain"| Store[("backing store")]
```

Every box in both diagrams exists *because* a branch of the tree required it. Collapse A is what you draw when the interviewer asks "design an LRU cache" and means the *component*; Collapse B is what you draw when the follow-up is "now make it survive a fleet". The tree already grew both — no new thinking was needed at the diagram step.

---

## Rote traps to avoid (the anti-checklist)

- ❌ Opening with "We'll use a hash map + doubly-linked list" before observing *why* — the O(1) demand born from "a cache must be faster than the store behind it". The data structure is the *conclusion*, not the opener.
- ❌ "We'll use Redis" before asking whether the cache is per-box or shared — you cannot pick a distributed cache until you know it is distributed.
- ❌ "What's the hit ratio?" as a clarifying question — ask "what does 'used' mean?" and "does a put count?", and the hit/miss behaviour *falls out* of the answers.
- ❌ Reciting the "LRU vs LFU vs FIFO" menu before noticing that LRU's whole point is a single recency clock maintained on every touch (LFU needs a frequency counter — a *different* clock entirely).
- ❌ Treating eviction as free ("just drop the node") before asking read-cache vs write-back — eviction is a durability decision if the cache owns unflushed writes.
