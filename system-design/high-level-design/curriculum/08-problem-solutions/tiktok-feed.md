# TikTok Feed (For You stream) — Thought Tree

🔙 [Back to Problem Solutions & Thought Trees](./README.md) · [Back to the catalog](./tool-catalog.md) · [Back to tool levels](./tool-levels.md) · [Back to HLD master](../../README.md)

> **Problem (verbatim, thin)**: "Design a TikTok recommendation stream."

---

## Contents

1. [Seed — observe, don't abstract](#seed--observe-dont-abstract)
2. [The thought stream (with tool retrieval)](#the-thought-stream-with-tool-retrieval)
   - [Thought 1 — the model needs inputs → the feature store](#thought-1--the-model-needs-inputs--the-feature-store)
   - [Thought 2 — you cannot rank a billion videos → candidate generation + ranking](#thought-2--you-cannot-rank-a-billion-videos--candidate-generation--ranking)
   - [Thought 3 — instant playback is prefetch, not fetch → CDN](#thought-3--instant-playback-is-prefetch-not-fetch--cdn)
   - [Thought 4 — every interaction is a signal → the event stream](#thought-4--every-interaction-is-a-signal--the-event-stream)
   - [Thought 5 — the loop has a latency of its own → freshness](#thought-5--the-loop-has-a-latency-of-its-own--freshness)
   - [Thought 6 — the store is read by exact key → sharding](#thought-6--the-store-is-read-by-exact-key--sharding)
   - [Thought 7 — a few hot videos, a long cold tail → cache](#thought-7--a-few-hot-videos-a-long-cold-tail--cache)
3. [The collapse: tree → diagram](#the-collapse-tree--diagram)
4. [Tool-composition summary](#tool-composition-summary)
5. [Rote traps to avoid](#rote-traps-to-avoid)

---

## Seed — observe, don't abstract

> "Before a single box, what *is* this thing? I open the app and a full-screen video plays — one I did not follow, picked *for* me — and the instant I swipe, the next one is already rolling with no spinner; so the feed is **not** a fan-out of who I follow but a **model-ranked 'For You' stream**, where every watch, like, and scroll is a **signal** that feeds straight back into the model, and every video must **start instantly** because its bytes were **prefetched** before I ever asked."

Three things to hold: the feed is **computed, not assembled** (no follower fan-out); every interaction is a **signal** that closes a loop; and playback starts from **already-fetched bytes**.

---

## The thought stream (with tool retrieval)

### Thought 1 — the model needs inputs → the feature store

> "If the feed is ranked *for me*, then something must be doing the ranking — a **model** — and a model does not watch videos, it reads **features**: who I am (watch history, likes, what I scrolled past) and what each video is (category, creator, its embedding). You cannot recompute those features on every swipe; they must be **precomputed** and served fast."

**Clarifying question #1 — "Are model features computed on the request path, or precomputed and served from a low-latency store?"**

*Observation that birthed it:* the ranking model consumes inputs it cannot derive at request time — so features are a precomputed, read-heavy artifact.

**The fork:**
- **Compute on request** → each swipe re-derives history and embeddings — far too slow for a sub-second feed.
- **Precompute** → a **feature store**: a low-latency store of user and video features, updated off the request path.

🧰 **Retrieve: `Key-Value store (KV)` [L4] + `In-memory store (Redis/Memcached)` [L4] (realized by `Redis` [L5]) + `Materialized view / read projection` [L2]** — the **feature store**. User features (watch history, engagement aggregates, embedding) and video features (category, stats, embedding) are precomputed from the signal stream and read at low latency on the serving path; a feature is a *projection* of raw events, held in a KV store rather than the training warehouse.

### Thought 2 — you cannot rank a billion videos → candidate generation + ranking

> "Look at what 'rank' means here. The corpus is enormous — hundreds of millions of videos — but the user sees a handful. Ranking *everything* per request is hopeless; the model only has to be excellent among a small, promising subset. So 'recommend' is secretly two steps: **generate** a small set of plausible candidates, then **rank** just those."

**Clarifying question #2 — "Does the model score the entire corpus, or retrieve a small candidate set first and rank only those?"**

*Observation that birthed it:* the corpus vastly exceeds what one user can see, so scoring must be pruned to a candidate set before the expensive rank.

**The fork:**
- **Score everything** → rank hundreds of millions of videos per request — impossible at feed latency.
- **Retrieve-then-rank** → candidate generation (embedding/ANN lookup, co-engagement graph) yields thousands; ranking scores those down to the handful shown.

🧰 **Retrieve: `Search engine` [L4] (sub-linear retrieval + relevance scoring) + `Graph database` [L4] (`Index-free adjacency` [L2]) + `gRPC` [L3] + `load balancer` [L5] / `scale-out` [L4]** — the **two-stage ML-serving pipeline**. Candidate generation is the sub-linear-retrieval shape the catalog calls a search engine (embedding lookup, optionally over a co-engagement graph); ranking is the relevance-scoring shape. The pipeline is a stateless, horizontally-scaled service whose stages call each other over gRPC.

### Thought 3 — instant playback is prefetch, not fetch → CDN

> "Now the product's hardest verb: the video plays **the instant I swipe**. No spinner, no 'loading'. That is only possible if the *next* video's bytes were already fetched before I swiped — playback is not 'fetch then play', it is **'prefetch, then play'**. And the bytes are huge, so they must sit at the edge, not at a distant origin."

**Clarifying question #3 — "Are video bytes fetched on demand when the user swipes, or prefetched to the edge ahead of the swipe?"**

*Observation that birthed it:* a swipe-to-play with zero latency means the bytes were already local — delivery is prefetch, not on-demand.

**The fork:**
- **Fetch on demand** → a spinner on every swipe, killing the core experience.
- **Prefetch** → push the predicted next videos' bytes to the edge so playback starts from local bytes; a cold or unpredicted video falls back to on-demand pull.

🧰 **Retrieve: `CDN` [L5] + `push / predeployment` [L4] / `pre-warming` [L4] (fallback: `pull (on-demand) caching` [L4])** — prefetch the next video's bytes to the CDN edge so the first frame is already local when the user swipes; anything the model failed to predict is served on-demand.

### Thought 4 — every interaction is a signal → the event stream

> "The loop is the whole point. I watch three seconds and swipe; I like one, share another. Each of those is not a side-effect — it is **training data**. The model that ranks my next feed is shaped by everything I just did. So every interaction must be captured as an event and streamed somewhere the training and feature pipelines can consume it."

**Clarifying question #4 — "Are interaction events (watch/like/share/scroll) collected in batch later, or streamed in real time?"**

*Observation that birthed it:* the recommendation loop closes only if behavior feeds back — so interactions are a high-volume event stream, not a by-product.

**The fork:**
- **Batch later** → signals land late and the model trains on stale behavior; the loop opens.
- **Stream** → every interaction appends to an ordered, replayable event log that training and feature pipelines consume independently.

🧰 **Retrieve: `Apache Kafka` [L5] + `Topic` [L2] + `Partition` [L2] + `Consumer group` [L2] (+ `Event log` [L2])** — watch/like/share/scroll events append to an immutable, ordered log; the training pipeline and the feature pipeline are separate consumer groups reading the same stream, replayable from offsets.

### Thought 5 — the loop has a latency of its own → freshness

> "Follow the data once more: *how fast* does 'I just watched X' change my next feed? If features are rebuilt only nightly, my next session ignores today entirely. The loop has a **latency** of its own, and it is a real product decision — the difference between a feed that learns as you scroll and one that learns overnight."

**Clarifying question #5 — "How fresh must features be — batch-refreshed, or re-projected near-real-time from the stream?"**

*Observation that birthed it:* the signal stream (Thought 4) and the feature store (Thought 1) must be joined by a freshness decision — the online/offline split.

**The fork:**
- **Batch (daily)** → the feed learns overnight; same-day behavior is invisible.
- **Near-real-time** → features are re-projected from the stream continuously, so the just-watched signal reaches the next feed (the big model retrain stays offline/batch).

🧰 **Retrieve: `Materialized view / read projection` [L2] + `Near-real-time (NRT) refresh / segments` [L2]** — the feature store is re-projected from the event log on a near-real-time cadence, so today's signals shape today's feed without a full retrain.

### Thought 6 — the store is read by exact key → sharding

> "Follow the data (rule 3). The feature store holds one entry per user and one per video, and the access patterns are pure point lookups: *this user's* features on the serving path, *this video's* features during candidate generation. Two different keys, two different shard schemes, and never a join across them."

**Clarifying question #6 — "Do the feature store and video corpus live on one node, or shard — and on what key?"**

*Observation that birthed it:* the store is read by exact key (user ID, video ID), never by range — so it shards cleanly by those keys.

**The fork:**
- **Single node** → one store for all users and videos; cannot scale past memory.
- **Shard** → user features shard by **user ID** (a serving request touches one user); video features/metadata shard by **video ID** (candidate retrieval fans out over shards); hash placement because access is point lookups.

🧰 **Retrieve: `Sharding (horizontal partitioning)` [L4] + `Hash-based partitioning` [L4] (placement via `Consistent hashing (hash ring)` [L3])** — two independent shard keys reached by following the access pattern, not by reciting "shard by user ID".

### Thought 7 — a few hot videos, a long cold tail → cache

> "Most videos are cold, but a few are *viral* — a trending video is read by millions in a day, and its features/metadata are fetched on every one of those recommendations. That is a classic hot key: the shard holding the viral video takes the traffic of a million cold videos at once."

**Clarifying question #7 — "Do we always read the viral video's features from the source, or cache the hot keys?"**

*Observation that birthed it:* popularity is power-law (a few hot items, a long cold tail), so a handful of keys dominate reads — the exact shape caching exists for.

**The fork:**
- **Always source** → the viral video's shard is hammered; a hot-spot.
- **Cache** → cache hot video features and a trending candidate pool in front of the feature store, so the viral video is served from cache, not its shard.

🧰 **Retrieve: `cache` [L4] + `cache-aside (lazy loading)` [L4] + `LRU` [L4], realized by `Redis` [L5]** — a cache in front of the feature store (and the CDN in front of the bytes) absorbs the hot reads, a **multi-layered cache** from edge to app.

---

## The collapse: tree → diagram

First the tree of forks — the thought stream as a graph:

```mermaid
flowchart TD
    Seed["<b>Design a TikTok recommendation stream</b><br/>feed is computed, not assembled<br/>every interaction is a signal<br/>videos start instantly"]

    Seed --> O1["the model needs features"]
    Seed --> O2["a huge corpus, a handful shown"]
    Seed --> O3["the video plays the instant I swipe"]
    Seed --> O4["every interaction is training data"]
    Seed --> O5["features must stay fresh"]
    Seed --> O6["the store is read by exact key"]
    Seed --> O7["a few hot videos, a long cold tail"]

    O1 --> Q1{"Q1: features on request,<br/>or precomputed?"}
    Q1 -->|"on request"| Slow["re-derive history per swipe — too slow"]
    Q1 -->|"precomputed"| Feat["feature store: low-latency KV<br/>of user + video features"]

    O2 --> Q2{"Q2: rank everything,<br/>or retrieve-then-rank?"}
    Q2 -->|"rank everything"| All["score hundreds of millions<br/>per request — impossible"]
    Q2 -->|"retrieve-then-rank"| Two["candidate generation → ranking<br/>two-stage ML serving"]

    O3 --> Q3{"Q3: fetch on demand,<br/>or prefetch ahead?"}
    Q3 -->|"on demand"| Spin["spinner on every swipe —<br/>kills the product"]
    Q3 -->|"prefetch"| Pre["CDN prefetch of the next video<br/>first frame already local"]

    O4 --> Q4{"Q4: batch-collect,<br/>or stream in real time?"}
    Q4 -->|"batch"| Batch["signals land late —<br/>model trains on stale behavior"]
    Q4 -->|"stream"| Kaf["Kafka signal stream<br/>watch/like/share events"]

    O5 --> Q5{"Q5: batch-refresh,<br/>or near-real-time?"}
    Q5 -->|"batch"| Night["feed learns overnight —<br/>today is invisible"]
    Q5 -->|"near-real-time"| Fresh["re-project features from the stream<br/>online/offline split"]

    O6 --> Q6{"Q6: one node, or shard?"}
    Q6 -->|"one node"| One["one store for all users/videos<br/>— cannot scale past memory"]
    Q6 -->|"shard"| Shard["user features by user ID<br/>video features by video ID"]

    O7 --> Q7{"Q7: always source,<br/>or cache hot keys?"}
    Q7 -->|"always source"| Cold["viral video's shard is hammered<br/>— hot-spot"]
    Q7 -->|"cache"| Cache["cache hot features + trending pool<br/>edge → app → feature store"]
```

Then the collapse — each surviving branch becomes a box:

```mermaid
flowchart LR
    U["User (phone)"] -->|"swipe / watch / like / share"| Rank["Ranking Service<br/>(ML serving, stateless)"]

    Rank -->|"read user features"| UF[("Feature Store<br/>user features — sharded by user ID")]
    Rank -->|"read video features"| VF[("Feature Store<br/>video features — sharded by video ID")]
    Rank -->|"retrieve candidates"| CG["Candidate Generation<br/>(embedding / co-engagement)"]
    CG -->|"score to a handful"| R2["Ranking"]
    R2 -->|"ordered feed + prefetch hints"| Rank

    Rank -->|"prefetch next videos"| CDN["CDN<br/>(prefetched video)"]
    U -->|"video bytes"| CDN

    U -->|"interaction events"| K["Kafka signal stream<br/>(watch / like / share)"]
    K -->|"consume, replay"| FP["Feature + Training pipelines"]
    FP -->|"re-project near-real-time"| UF
    FP -->|"re-project near-real-time"| VF

    Rank -->|"cache hot features"| R[("Redis cache<br/>hot videos / trending pool")]
```

Every box exists because a branch required it: the feature store because the model needs precomputed inputs; the two-stage pipeline because you cannot rank the corpus; the CDN because playback is prefetch; the Kafka stream because interaction is a signal; the shards and cache because reads are per-key and power-law.

---

## Tool-composition summary

| Fork | Tool retrieved | Level | Why *this* tool |
|---|---|---|---|
| model needs inputs | `Key-Value store (KV)` + `In-memory store` + `Materialized view / read projection` (Redis) | L4 / L4 / L2 / L5 | features served fast, precomputed from events |
| cannot rank the corpus | `Search engine` + `Graph database` (+ `gRPC`, `load balancer`, `scale-out`) | L4 / L2 / L3 / L5 / L4 | sub-linear retrieval + relevance scoring, scaled statelessly |
| instant playback | `CDN` + `push / predeployment` + `pre-warming` | L5 / L4 / L4 | bytes at the edge before the swipe |
| behavior is a signal | `Apache Kafka` + `Topic`/`Partition`/`Consumer group` | L5 / L2 | ordered, replayable event log |
| the loop's freshness | `Materialized view / read projection` + `Near-real-time (NRT) refresh` | L2 / L2 | re-project on the online path |
| store must scale | `Sharding (horizontal partitioning)` + `Hash-based partitioning` + `Consistent hashing` | L4 / L4 / L3 | point-lookup access → per-key shard |
| hot videos hammer the store | `cache` + `cache-aside` + `LRU` (Redis) | L4 / L4 / L4 / L5 | absorb hot reads, protect the shard |

---

## Rote traps to avoid

- ❌ Opening with "we'll use Kafka + Cassandra + a CDN" before observing that the feed is **computed per user** and every interaction is a **signal**.
- ❌ Building a follower-graph fan-out because "feeds are social" — the For You stream is ranked by a model, not assembled from follows.
- ❌ Treating recommendation as a single "rank everything" step — you cannot score the corpus; retrieve-then-rank is the load-bearing split.
- ❌ Forgetting the closed loop — a recommendation system that does not stream interactions back is a static ranking, not a TikTok.
- ❌ "Store features in Postgres and query per request" — features must be precomputed and served from a low-latency store, not computed on the serving path.
- ❌ Prefetching only the *current* video — instant playback means the *next* video is already local before the swipe.
- ❌ "Shard by timestamp / category" for the feature store — the access pattern (read one user's features, read one video's features) is what forces sharding by user ID and video ID.
