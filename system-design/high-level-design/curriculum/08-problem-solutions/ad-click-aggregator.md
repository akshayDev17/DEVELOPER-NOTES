# Ad Click Aggregator (Real-Time Analytics) — Thought Tree

🔙 [Back to Problem Solutions & Thought Trees](./README.md) · [Back to HLD master](../../README.md)

> **Problem (verbatim, thin)**: "Design an ad click aggregator (real-time analytics)."

That is the whole brief. No scale, no features, no constraints. Seven words. Here is the thinking, from nothing.

---

## Contents

1. [Seed — observe, don't abstract](#seed--observe-dont-abstract)
2. [The thought stream (with tool retrieval)](#the-thought-stream-with-tool-retrieval)
   - [Thought 1 — "millions per second" means the write path is the whole problem → the ingest log](#thought-1--millions-per-second-means-the-write-path-is-the-whole-problem--the-ingest-log)
   - [Thought 2 — "count, near-real-time" means we keep the totals, not the clicks → windowed aggregation](#thought-2--count-near-real-time-means-we-keep-the-totals-not-the-clicks--windowed-aggregation)
   - [Thought 3 — "group by ad over a window" is a column scan, not a row read → the OLAP store](#thought-3--group-by-ad-over-a-window-is-a-column-scan-not-a-row-read--the-olap-store)
   - [Thought 4 — "exactly once" is a delivery-semantics problem, not a nicety](#thought-4--exactly-once-is-a-delivery-semantics-problem-not-a-nicety)
   - [Thought 5 — a duplicate is only recognizable if the event carries an identity → the event ID](#thought-5--a-duplicate-is-only-recognizable-if-the-event-carries-an-identity--the-event-id)
   - [Thought 6 — "skip it" and "increment it" must commit together → atomic dedup](#thought-6--skip-it-and-increment-it-must-commit-together--atomic-dedup)
   - [Thought 7 — millions per second means one counter cannot count alone → shard by ad](#thought-7--millions-per-second-means-one-counter-cannot-count-alone--shard-by-ad)
3. [The collapse: tree → diagram](#the-collapse-tree--diagram)
4. [Tool-composition summary](#tool-composition-summary)
5. [Rote traps to avoid (the anti-checklist)](#rote-traps-to-avoid-the-anti-checklist)

---

## Seed — observe, don't abstract

> "Before a single box, what *is* this thing? An advertiser opens a dashboard and sees 'how many times was my ad clicked in the last minute — the last hour — and how is that trending?' The number is *live*: it moves as people click. So the core object is a **click event** — which ad, which campaign, which region, and *when* — arriving at a firehose rate of **millions per second**, and the product's whole job is to **count** them, grouped by ad and time bucket, almost as fast as they arrive. And buried in the word 'count' is the poison pill: every click must land in the total **exactly once** — even though the network will drop some events, delay others, and hand the aggregator a few duplicates."

Three things to hold: **millions per second** (the write path), **count, grouped, near-real-time** (a windowed aggregate), and **exactly once** (delivery semantics + dedup). Everything below grows from poking at those three.

---

## The thought stream (with tool retrieval)

### Thought 1 — "millions per second" means the write path is the whole problem → the ingest log

> "Look at the verb *count*. Every click is a **write** — an increment to some counter — and they arrive at millions per second, all day, in bursts (a campaign launches, a video goes viral). If the ad server writes each click straight to the database that serves the dashboard, that database is dead before lunch: millions of synchronous writes per second, many of them hammering the *same* 'clicks for ad X this minute' counter."

**Clarifying question #1 — "Do we write each click straight to the serving store, or absorb the firehose into a log first?"**

*Observation that birthed it:* the verb "count" is a write, and it happens at a firehose rate in bursts — a synchronous write path cannot absorb it.

**The fork:**
- **Write-through** → the click hits the store synchronously; the store's write path (and its hot counters) become the bottleneck and the single point of failure.
- **Ingest into a log** → an append-only event log absorbs the burst, decouples the producer (ad server) from the consumer (counter), and lets the counter fall briefly behind without losing a click.

🧰 **Retrieve: `Apache Kafka` [L5]** (+ `Topic` / `Partition` [L2] on deep-dive) — the append-only **commit log** that absorbs the firehose; the ad server only ever *appends*, and the aggregator consumes at its own pace.

> Note the birth: *"where does the data go, and how fast?"* (rule 3) put a message broker in front of any counting logic. The question was never "should we use Kafka?" — Kafka is the answer that fell out.

### Thought 2 — "count, near-real-time" means we keep the totals, not the clicks → windowed aggregation

> "Now what am I actually *storing*? Nobody ever asks 'show me click #8,112,441'. They ask 'how many clicks in the last minute, the last hour, grouped by ad?'. So the raw click is not the read model — the **count over a time window** is. And 'near-real-time' means I cannot wait for an overnight batch; the totals must roll forward *as the clicks stream past*."

**Clarifying question #2 — "Do we aggregate in a streaming window as events arrive, or batch them on a schedule?"**

*Observation that birthed it:* the read is "sum over a window, grouped by ad", and the number is live — so aggregation must be continuous, not nightly.

**The fork:**
- **Batch (nightly MapReduce)** → accurate and simple, but the dashboard lags by hours — "real-time" is dead.
- **Streaming window** → a stream processor rolls events into **tumbling windows** (fixed minute/hour buckets) as they flow; the count is always within one window of live.

🧰 **Retrieve: streaming windowed aggregation [L4]** — the *approach* of rolling an unbounded stream into bounded time buckets; realized by a stream processor (**Flink / Spark [L5]**, the deployable systems).

> Note the dangling branch: a click that arrives *after* its minute-bucket has already closed and been written collides "real-time" with "exactly once" — close the window fast and risk undercounting stragglers, or hold it open and lose freshness. I park it consciously: *assume* a short grace period, let the exactly-once machinery (Thoughts 4–6) keep the *count* right, and treat late *placement* as best-effort. (This is the "late events" tension, left dangling on purpose.)

### Thought 3 — "group by ad over a window" is a column scan, not a row read → the OLAP store

> "Follow the query shape (rule 3). The dashboard asks 'sum clicks where ad = X over the last hour', or 'top 10 ads by clicks today'. That is an **aggregate over one column** (the count), filtered and grouped by **dimensions** (ad, campaign, region). Row-by-row storage — the shape an orders table has — is wrong for this: scanning millions of rows to sum a single column is slow. This read is columnar/OLAP territory."

**Clarifying question #3 — "Where do the aggregated counts live — a row-oriented store, or a columnar OLAP store?"**

*Observation that birthed it:* the read is "full-column scan + aggregate", the exact access pattern columnar storage exists for.

**The fork:**
- **Row store (OLTP)** → every dashboard query scans and joins millions of rows; the dashboard gets slow exactly when traffic is highest.
- **Columnar OLAP** → counts and dimensions are stored by column, so "sum by ad over a window" is a cheap scan, and time-series rollups come for free.

🧰 **Retrieve: `Columnar storage (OLAP)` [L4]** — the *type* decision (columnar vs row-oriented); realized by **Druid / ClickHouse [L5]** (the deployable OLAP systems).

### Thought 4 — "exactly once" is a delivery-semantics problem, not a nicety

> "Now the poison pill. 'Counted exactly once' sounds like bookkeeping, but it is a **distributed-systems** guarantee: between the ad server and the counter sit the network, retries, and crashes — every one of which makes a message arrive **more than once** by default. A retried click that gets counted twice inflates the advertiser's bill and their numbers. So the pipeline's default (at-least-once) must be *upgraded* to exactly-once by the consumer."

**Clarifying question #4 — "What does 'counted once' mean in delivery terms — at-most-once, at-least-once, or exactly-once?"**

*Observation that birthed it:* "exactly once" in the seed is a hard guarantee, and the pipeline is built from parts that are at-least-once by default.

**The fork:**
- **At-most-once** → some clicks are lost; the count is *under* — wrong for billing.
- **At-least-once + idempotent consumer** → nothing is lost, and a redelivered click becomes a no-op instead of a second increment. This is the practical exactly-once.

🧰 **Retrieve: `Exactly-once` [L4] + `Idempotent consumer` [L4]** (→ **Exactly-once effect [N]** — at-least-once delivery + an idempotent consumer + dedup).

### Thought 5 — a duplicate is only recognizable if the event carries an identity → the event ID

> "But 'idempotent consumer' is a promise, not a mechanism. To *skip something already seen*, the consumer must be able to recognize a repeat — and one click looks identical to every other click. So each event must carry its own **identity**, minted at the source, that survives the retry: a unique event ID the aggregator can remember."

**Clarifying question #5 — "How does the aggregator recognize a duplicate click — by a unique event ID minted at the source?"**

*Observation that birthed it:* "skip what I have seen" is impossible without a handle that survives retries — the event must name itself.

**The fork:**
- **No ID** → a retry is indistinguishable from a fresh click; exactly-once is unachievable.
- **Unique event ID** → the source stamps every click with an ID; the aggregator stores the seen IDs and skips repeats.

🧰 **Retrieve: `Deduplication ID` [L1]** — a unique `event_id` minted at the click source (the **idempotency key [L1]** sibling); the knob that makes a retry recognizable.

### Thought 6 — "skip it" and "increment it" must commit together → atomic dedup

> "Recognizing the duplicate is only half of it. The consumer does two things: check 'have I seen this ID?', then increment the count. If a crash lands *between* the check and the increment, the click is either double-counted (I incremented, then replayed the un-acknowledged event) or lost (I marked it seen, then died before incrementing). The two steps must be one atomic step."

**Clarifying question #6 — "Do the dedup marker and the count increment commit atomically, or as two separate writes?"**

*Observation that birthed it:* check-then-increment is the same check-then-act race shape; a crash in the gap corrupts the count.

**The fork:**
- **Two steps** → a crash in the gap over- or under-counts.
- **Atomic** → the "seen" marker and the increment commit together; a replay finds the marker already there and no-ops.

🧰 **Retrieve: `Atomic transaction (effect + dedup)` [L3]** — the increment and the processed marker write in one transaction (often a **single-key atomic op [L3]** in a KV store keyed by `event_id`).

### Thought 7 — millions per second means one counter cannot count alone → shard by ad

> "Finally, back to the firehose. One aggregator worker incrementing one counter cannot keep up with millions per second — and if two workers both count the same click, we double-count. So the stream must be **sharded** so that every click for a given ad lands on exactly one worker, while different ads spread across many workers."

**Clarifying question #7 — "How do we parallelize the count — shard the stream by ad, or let workers share counters?"**

*Observation that birthed it:* the count must scale horizontally, but "everyone increments one shared counter" is both a bottleneck and a double-count hazard.

**The fork:**
- **Shared counters** → contention and locking; and a shared counter contradicts exactly-once (two workers can both increment).
- **Shard by ad (hash)** → each ad's clicks hash to one partition, consumed by one worker; parallelism with no overlap.

🧰 **Retrieve: `Partition` [L2] + `Consumer group` [L2] + `Hash-based partitioning` [L4]** (shard by `ad_id`) — one worker owns each ad's count, so parallel workers cannot double-count.

> Note the parked branch: a single *hot* ad that spikes (a Super Bowl spot) is the "hot key" problem — that shard becomes the bottleneck. That is the **split-the-hot-shard / salting** territory, consciously parked here.

---

## The collapse: tree → diagram

Once the branches above are decided (assume: Kafka ingest, streaming windows, columnar OLAP, exactly-once via dedup, shard by `ad_id`), the final architecture is the tree collapsed into boxes:

```mermaid
flowchart LR
    Ad["Ad Server / SDK<br/>(mints event_id)"] -->|"click event, millions/sec"| K[("Apache Kafka<br/>partitioned by ad_id")]

    K --> W["Streaming Window Aggregator<br/>(Flink / Spark, tumbling windows)"]
    W -->|"dedup: event_id seen? + mark (atomic)"| D[("Dedup State<br/>event_id → seen")]
    W -->|"windowed counts"| O[("OLAP Store<br/>(columnar) Druid / ClickHouse")]

    O -->|"sum clicks by ad, time window"| Q["Real-time Dashboard"]
```

Every box exists because a branch of the tree required it: Kafka because every click is a firehose write; the window aggregator because the read model is a time-bucketed count, not the raw event; the OLAP store because the query is a column scan; and the dedup state + atomic write because "exactly once" is only real when a **Deduplication ID** is committed atomically with its increment.

---

## Tool-composition summary

| Fork | Tool retrieved | Level | Why *this* tool |
|---|---|---|---|
| firehose of writes | **Apache Kafka** | L5 | append-only commit log absorbs the burst, decouples producer from counter |
| count = time-bucketed aggregate | **streaming windowed aggregation** (Flink/Spark) | L4 / L5 | roll the stream into per-ad, per-bucket totals near-real-time |
| read is a column scan | **Columnar storage (OLAP)** (Druid/ClickHouse) | L4 / L5 | full-column scans/aggregates beat row scans |
| "exactly once" | **Exactly-once** + **Idempotent consumer** | L4 | at-least-once + no-op-on-repeat = the exactly-once effect |
| recognize a repeat | **Deduplication ID** | L1 | the unique `event_id` is the handle retries cannot erase |
| dedup + increment race | **Atomic transaction (effect + dedup)** | L3 | the "seen" marker and the count commit as one step |
| parallelize the count | **Partition** + **Consumer group** + **Hash-based partitioning** | L2 / L4 | one worker owns each ad's count → no double-count |

---

## Rote traps to avoid (the anti-checklist)

- ❌ Opening with "we'll use Kafka + Flink + Druid" before observing that the product is a *count* of a firehose that must be near-real-time and exactly-once.
- ❌ Asking "what's the read/write ratio?" — every click is a **write**, and the *write* volume (millions/sec), not the read volume, is the whole problem.
- ❌ Storing raw clicks in a relational DB and aggregating on read — the read model is the *windowed count*, not the event; keep the rollup, not the log, in the serving path.
- ❌ Reciting "exactly-once" as a buzzword — it decomposes into at-least-once + an idempotent consumer + a **Deduplication ID** + an **atomic (effect + dedup)** commit; without all three it is a slogan.
- ❌ Sharding the aggregator by anything other than `ad_id` — that key is what puts one ad's clicks on one worker and prevents double-counting.
- ❌ Confusing a *duplicate* click with a *late* click — a duplicate is a correctness bug (dedup); a late click is a freshness/accuracy tradeoff (window grace), parked as a separate branch.
