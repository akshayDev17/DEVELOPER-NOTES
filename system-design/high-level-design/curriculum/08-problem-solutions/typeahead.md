# Typeahead / Autocomplete — Thought Tree (with tool retrieval)

🔙 [Back to Problem Solutions & Thought Trees](./README.md) · [Back to the tool catalog](./tool-catalog.md) · [Back to HLD master](../../README.md)

> **Problem (verbatim, thin)**: "Design a typeahead / autocomplete suggestion engine."

---

## Contents

1. [Seed — observe, don't abstract](#seed--observe-dont-abstract)
2. [The thought stream (with tool retrieval)](#the-thought-stream-with-tool-retrieval)
   - [Thought 1 — "every keystroke is a prefix lookup"](#thought-1--every-keystroke-is-a-prefix-lookup)
   - [Thought 2 — "under 50ms" means RAM, and RAM means it won't fit on one box](#thought-2--under-50ms-means-ram-and-ram-means-it-wont-fit-on-one-box)
   - [Thought 3 — "top-K" means the ranking must be precomputed, not computed per query](#thought-3--top-k-means-the-ranking-must-be-precomputed-not-computed-per-query)
   - [Thought 4 — "top-K" is learned from what people type → a write stream](#thought-4--top-k-is-learned-from-what-people-type--a-write-stream)
   - [Thought 5 — frequencies update WITHOUT blocking reads → aggregate offline, not inline](#thought-5--frequencies-update-without-blocking-reads--aggregate-offline-not-inline)
   - [Thought 6 — the rebuild must swap in atomically → read-isolation](#thought-6--the-rebuild-must-swap-in-atomically--read-isolation)
   - [Thought 7 — a handful of prefixes are absurdly hot → cache them](#thought-7--a-handful-of-prefixes-are-absurdly-hot--cache-them)
3. [The collapse: tree → diagram](#the-collapse-tree--diagram)
4. [Tool-composition summary](#tool-composition-summary)
5. [Rote traps to avoid](#rote-traps-to-avoid)

---

## Seed — observe, don't abstract

> "Before a single box, what *is* this thing? I type 'hel' and — in the beat before the next letter — the top completions ('hello', 'help', 'hell') are already under the box. So the verb is **complete**: every keystroke turns a **prefix** into its **top-K strings**, and it has to do it in under 50ms or the box feels broken. But 'top-K' is not handed to us — it is *learned* from what people actually type, which makes the ranking a second, moving input that must refresh without ever pausing that instant lookup."

Three things load-bear: the **in-memory prefix index**, the **offline frequency rebuild**, and **read-isolation** (a reader never sees the index change halfway through a query).

---

## The thought stream (with tool retrieval)

### Thought 1 — "every keystroke is a prefix lookup"

> "Watch what the query actually is. Each keystroke changes the prefix, and the completions are exactly *all strings that share that prefix*, ranked. So this is not 'find the exact key' and not 'full-text search for a word' — it is 'give me everything under this node'. The query shape is a prefix, and the data structure must answer a prefix query in one descent."

**Clarifying question #1 — "Is a keystroke a prefix lookup (all strings sharing the prefix), or an exact/full-text match?"**

*Observation that birthed it:* completions are, by definition, the strings that *extend* the prefix — the query is "everything under this node", not "this exact key".

**The fork:**
- **Exact key-value store** → answers "does this exact string exist?", but cannot enumerate everything under a prefix.
- **Inverted index (full-text)** → built for term matching and relevance scoring; the wrong shape and far too heavy for a keystroke.
- **Prefix tree (Trie)** → a node's subtree *is* its set of completions; descending one edge per keystroke is O(length-of-prefix).

🧰 **Retrieve: `Trie` (prefix tree) [L2]** — an in-memory data structure where the path spells the string and a node's subtree holds every completion of that prefix. A keystroke advances one edge; the node you land on owns the answer.

### Thought 2 — "under 50ms" means RAM, and RAM means it won't fit on one box

> "50ms is the whole budget — round trip, lookup, ranking, render. That rules out any disk seek per keystroke, so the index must be **RAM-resident**. But the set of everything people type is huge and RAM is finite: one machine's memory will not hold the whole trie, and one machine's CPU will not absorb every keystroke on the planet."

**Clarifying question #2 — "Is the index RAM-resident, and does it fit on one machine?"**

*Observation that birthed it:* the latency budget excludes disk, while the corpus size and the global query rate both exceed one machine.

**The fork:**
- **Disk-backed index** → survives any size, but a disk read per keystroke blows the 50ms budget.
- **One in-memory box** → fast, but cannot hold the corpus or the read load.
- **Sharded in-memory service** → split the trie across many RAM-resident shards; each keystroke touches exactly one shard.

🧰 **Retrieve: `Sharding (horizontal partitioning)` [L4] + `consistent hashing` [L3]** — split the trie across N in-memory shards and route each prefix to its shard, so a keystroke touches one shard and adding a shard moves only a fraction of the keys. The result is a **sharded Trie service** [L4].

### Thought 3 — "top-K" means the ranking must be precomputed, not computed per query

> "'Top-K' says the completions come back *in order*. But ranking on the fly — gather every completion under the node, score each by frequency, sort, take K — is work proportional to the subtree size, done on every keystroke. That is exactly the work you must push out of the 50ms path. So the ranking has to be computed when the index is *built*, not when it is *read*."

**Clarifying question #3 — "Is the ranking computed at read time (per keystroke), or precomputed at write/index time?"**

*Observation that birthed it:* "top-K" implies a sort over the subtree, and a per-keystroke sort is the one thing the latency budget cannot afford.

**The fork:**
- **Rank on read** → descend, collect, score, sort, truncate — O(subtree) per keystroke; blows the budget on common prefixes.
- **Precompute top-K per node** → at index-build time, store the top-K list *inside each node*; a read is "descend to the node, return the list".

🧰 **Retrieve: `top-K precomputed per node` [L4]** — a read-optimized denormalization: do the expensive work once at write time and store the answer at the node, so the read path is a pure descent with no per-query sort.

### Thought 4 — "top-K" is learned from what people type → a write stream

> "Where does the ranking come from? From real usage: what people type, and what they then *pick* or *keep typing*. Every keystroke and every selection is a fact about frequency. So the system has a second, hidden verb — **learn** — and that verb produces a continuous stream of events that must be captured without slowing the read."

**Clarifying question #4 — "Where do the frequencies come from, and how do they reach the index builder?"**

*Observation that birthed it:* "top-K" is a popularity ranking, and popularity is measured by observing real usage — a write/event stream that runs alongside the read path.

**The fork:**
- **No usage signal** → a static, hand-tuned ranking that goes stale and never reflects what people actually type.
- **Capture a usage event stream** → log each keystroke/selection to an ordered log; the index builder consumes it asynchronously.

🧰 **Retrieve: `Event log / message queue` (Kafka) [L4]** — search and selection events append to an ordered log (Kafka is the concrete **L5** system); the offline builder consumes the stream, fully decoupled from the read path.

### Thought 5 — frequencies update WITHOUT blocking reads → aggregate offline, not inline

> "The frequencies change continuously, but the read must never pause. If I update the trie in place on every event, readers and writers fight over the same nodes — and a reader can see a half-updated ranking. So the frequency work must move *off the read path*: accumulate the events, aggregate them in a batch, and produce a *new* index."

**Clarifying question #5 — "Are frequencies folded in online (per event) or offline (periodic batch)?"**

*Observation that birthed it:* the read is latency-critical and the ranking changes gradually, so the two can — and must — be decoupled in time.

**The fork:**
- **Online / per-event update** → writes interleave with reads on the live index; readers risk torn state and the write load lands on the hot path.
- **Offline batch aggregation** → a periodic job recomputes frequencies from the event log and rebuilds the index, leaving the live index untouched.

🧰 **Retrieve: `MapReduce` [L4]** (Spark) — an offline frequency aggregation job that consumes the event log, recomputes per-node top-K, and emits a fresh index; this is the "frequency rebuild" half of the core.

### Thought 6 — the rebuild must swap in atomically → read-isolation

> "If the offline job rebuilds the trie and the service flips to it node-by-node, a reader descending the tree can cross from the old version into the new one and see an inconsistent mix. So the rebuild must produce a *complete, immutable* new index, and the serving layer must switch to it in one atomic step. Readers hold the version they started with."

**Clarifying question #6 — "Does the new index swap in atomically, or mutate in place?"**

*Observation that birthed it:* a trie is read top-down in a single descent, so a mid-descent version change produces torn answers — read-isolation is a correctness requirement, not a nice-to-have.

**The fork:**
- **Mutate in place** → no version boundary; readers can observe a half-rebuilt trie.
- **Build-new-and-swap** → build a full new snapshot offline, then flip a single reference; readers finish on the old snapshot, new readers get the new one.

🧰 **Retrieve: `Snapshot` [L2]** — the offline job emits a complete, immutable snapshot of the index; the serving layer flips an atomic reference to it. Read-isolation falls out of "read a whole snapshot, never a torn one".

### Thought 7 — a handful of prefixes are absurdly hot → cache them

> "Most prefixes are rare, but a few ('ne', 'th', 'the') receive an enormous share of keystrokes, and every one of them re-descends the same path to the same node. That repeated, identical work is exactly what a cache is for — and it short-circuits the descent for the queries that dominate the load."

**Clarifying question #7 — "Do we cache the hottest prefixes' results, or always descend the trie?"**

*Observation that birthed it:* the access pattern is heavily skewed — a tiny set of prefixes carries most of the read load.

**The fork:**
- **Always descend** → every keystroke pays the full descent, even for the top few prefixes everyone types.
- **Cache hot prefixes** → store the top-K results for the hottest prefixes in a fast in-memory cache; hit = return instantly, miss = descend and backfill.

🧰 **Retrieve: `Redis` [L5]** (`cache-aside` [L4]) — an in-memory cache in front of the sharded trie for the hottest prefixes; on hit it serves the result without touching the trie, on miss it descends and populates the cache.

---

## The collapse: tree → diagram

```mermaid
flowchart LR
    U["User (typing)"] -->|"keystroke (prefix)"| C{"Cache<br/>hot prefixes (Redis)"}
    C -->|"hit"| R["top-K completions"]
    C -->|"miss"| T["Sharded Trie Service<br/>(in-memory, top-K per node)"]
    T --> R
    R --> U
    U -->|"search / select events"| K["Event Log (Kafka)"]
    K --> M["MapReduce<br/>(offline frequency aggregation)"]
    M -->|"rebuild full snapshot"| S["Snapshot<br/>(immutable new index)"]
    S -->|"atomic swap"| T
```

Every box exists because a branch required it: the trie because the query is a prefix; the shards because it is RAM-resident and too big for one box; the top-K-in-node because ranking must be precomputed; the event log + MapReduce because frequency is learned and updated offline; the snapshot because the swap must be atomic; the cache because the hottest prefixes dominate the reads.

---

## Tool-composition summary

| Fork | Tool retrieved | Level | Why *this* tool |
|---|---|---|---|
| keystroke = prefix lookup | `Trie` (prefix tree) | L2 | a node's subtree is its completions; one descent answers |
| RAM + too big for one box | `Sharding (horizontal partitioning)` + `consistent hashing` | L4 / L3 | split the in-memory trie; route each prefix to one shard |
| "top-K" ranking | `top-K precomputed per node` | L4 | compute at write time, read in O(1) |
| where frequencies come from | `Event log / message queue` (Kafka) | L4 / L5 | usage events stream off the read path |
| update without blocking reads | `MapReduce` (Spark) | L4 | offline batch frequency rebuild |
| torn reads during rebuild | `Snapshot` (atomic swap) | L2 | read a whole version, never a half |
| hot prefixes dominate | `Redis` + `cache-aside` | L5 / L4 | short-circuit the hottest descents |

---

## Rote traps to avoid

- ❌ Opening with "we'll use a Trie + Redis + Kafka" before observing that every keystroke is a *prefix lookup* under a 50ms budget.
- ❌ Ranking top-K on every read — the sort is the one thing the latency budget cannot afford; precompute at the node.
- ❌ Updating the live trie in place on every event — readers and writers fight, and a reader sees a half-updated ranking.
- ❌ Assuming one in-memory box holds the whole corpus — RAM is finite; the trie must shard.
- ❌ Reaching for a search engine / inverted index for a keystroke — full-text relevance is the wrong shape for a prefix query.
