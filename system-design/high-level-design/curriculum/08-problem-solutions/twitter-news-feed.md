# Twitter News Feed — Thought Tree (with HLD-tool retrieval)

🔙 [Back to Problem Solutions & Thought Trees](./README.md) · [Back to the tool catalog](./tool-catalog.md)

> **Problem (verbatim, thin)**: "Design a Twitter / X news feed."

---

## Contents

1. [Seed — observe, don't abstract](#seed--observe-dont-abstract)
2. [The thought stream (with tool retrieval)](#the-thought-stream-with-tool-retrieval)
   - [Thought 1 — one post, N timelines: the fan-out fork](#thought-1--one-post-n-timelines-the-fan-out-fork)
   - [Thought 2 — the post must not wait for N writes → decouple with a queue](#thought-2--the-post-must-not-wait-for-n-writes--decouple-with-a-queue)
   - [Thought 3 — someone must perform the N writes → the fan-out worker](#thought-3--someone-must-perform-the-n-writes--the-fan-out-worker)
   - [Thought 4 — a timeline is a pre-materialized copy, not a live join → the read projection](#thought-4--a-timeline-is-a-pre-materialized-copy-not-a-live-join--the-read-projection)
   - [Thought 5 — a timeline belongs to one user → shard by user ID](#thought-5--a-timeline-belongs-to-one-user--shard-by-user-id)
   - [Thought 6 — opening the app is a hot, repeated read → cache the timeline](#thought-6--opening-the-app-is-a-hot-repeated-read--cache-the-timeline)
   - [Thought 7 — I must see my own tweet instantly → read-your-writes](#thought-7--i-must-see-my-own-tweet-instantly--read-your-writes)
   - [Thought 8 — a tweet carries media, and media is immutable → CDN](#thought-8--a-tweet-carries-media-and-media-is-immutable--cdn)
3. [The collapse: tree → diagram](#the-collapse-tree--diagram)
4. [Tool-composition summary](#tool-composition-summary)
5. [Rote traps to avoid](#rote-traps-to-avoid)

---

## Seed — observe, don't abstract

> "Before a single box, what *is* this thing? A user writes a few hundred characters, taps 'post', and everyone who follows them sees it inside *their own* timeline the next time they scroll. So there are two verbs — **post** (one write) and **read the timeline** (one read) — but they are joined by a hidden multiplication: one post fans out to N followers, and each of those N followers sees the tweet inside a *personal* list. So the interesting object is not the tweet — it is the **timeline**, a per-user list that is secretly a *copy* of other people's tweets. The entire design hangs on one question: **when** do those N copies get materialized — when the tweet is posted, or when a follower reads?"

Two things in that seed are load-bearing: the **timeline is a per-user copy**, and the **fan-out fork** (write time vs read time) decides everything downstream.

---

## The thought stream (with tool retrieval)

### Thought 1 — one post, N timelines: the fan-out fork

> "One tweet must appear in N different timelines. 'Post' is one write, but its *effect* is N copies. The question is *when* those N copies are materialized — at the moment of posting, or lazily, when each follower reads."

**Clarifying question #1 — "When do the N timeline copies get written: at write time (fan-out on write) or at read time (fan-out on read)?"**

*Observation that birthed it:* one post fans out to N followers, and each follower sees it inside a personal timeline — so "post" is secretly N writes.

**The fork:**
- **Fan-out on write** → at post time, push the tweet into every follower's timeline. Reads become one cheap lookup; the write is multiplied by N. For a user with a million followers, one post is a million timeline writes.
- **Fan-out on read** → write the tweet once (to the author's own store); each follower assembles their timeline by pulling the recent tweets of everyone they follow. Writes are cheap; every read becomes a scatter-gather join across followed accounts.
- **Hybrid** → fan out on write for ordinary accounts; for celebrities (huge follower counts, many of whom rarely open the app), do *not* materialize — merge the celebrity's recent tweets into the follower's timeline at read time.

🧰 **Retrieve: `fan-out on write vs fan-out on read` [L4]** — the hybrid, because follower counts follow a power law: the median user has a handful of followers (fan-out on write is cheap and makes reads instant), while a few accounts have millions (fan-out on write would be a million-write storm per post for followers who may never read it).

> Note the birth: *"look at the verb 'post' — its effect is N copies"* forced the whole fan-out architecture. The question was never "should we use a queue?" — that falls out next.

### Thought 2 — the post must not wait for N writes → decouple with a queue

> "If 'post' synchronously writes to every follower's timeline before returning 'posted', a celebrity post blocks for millions of writes — and the author waits, or worse, a viral storm thrashes the write path. So the ack of 'your tweet is posted' must be fast and independent of the fan-out."

**Clarifying question #2 — "Does the post return only after all N timelines are updated, or does it ack fast and fan out asynchronously?"**

*Observation that birthed it:* fan-out on write puts the multiplication on the hot post path — a synchronous million-write post is seconds of latency for a celebrity.

**The fork:**
- **Synchronous fan-out** → simple, but the post path now carries the full N× cost and backpressures into the author (a viral post freezes the API).
- **Asynchronous** → the tweet is written durably to the author's store and acknowledged; a durable event is queued, and fan-out happens off the hot path.

🧰 **Retrieve: `Apache Kafka` [L5]** — the tweet becomes a message on a durable, append-only queue; the post API writes the tweet, publishes an event, and acks. The queue absorbs bursts and can replay, so a fan-out storm never touches the post path.

### Thought 3 — someone must perform the N writes → the fan-out worker

> "The queue holds a 'tweet posted' event, but the event is not the fan-out — *something* must read it, resolve the author's follower list, and write the tweet into each follower's timeline. That is a consumer with real, retryable work to do."

**Clarifying question #3 — "Who performs the fan-out — the post API itself, or a dedicated consumer of the queue?"**

*Observation that birthed it:* fan-out is a bounded, retryable unit of work (resolve followers → write N timeline entries), so it belongs behind a consumer, not inside the request.

**The fork:**
- **Inline (post API does it)** → couples the write path to the fan-out cost; a celebrity post hangs the API.
- **Dedicated worker** → a fan-out worker (a consumer group on the queue) resolves followers and writes timeline entries, retrying failed followers and scaling with the partition count.

🧰 **Retrieve: `fan-out worker` [L4]** — a consumer group on the queue that performs the N timeline writes; it scales horizontally with the queue's partitions and retries per-follower without ever blocking the author.

### Thought 4 — a timeline is a pre-materialized copy, not a live join → the read projection

> "Follow the data. What *is* a timeline? It is not computed fresh by joining 'every tweet from everyone I follow'. It is a list of tweet references, assembled ahead of time. The fan-out worker's whole job is to pre-join — to write a copy of the tweet into each follower's list so a read is one lookup, not a join."

**Clarifying question #4 — "Is the timeline a live join over followed accounts, or a pre-materialized list?"**

*Observation that birthed it:* fan-out on write only makes sense if the timeline is a denormalized copy — otherwise "write into each follower's timeline" has no place to write.

**The fork:**
- **Live join** → every read joins the tweet store for every followed account; reads cost O(followed accounts), which is exactly the scatter-gather problem fan-out-on-read was avoiding.
- **Pre-materialized projection** → the timeline is a stored list of tweet references, rebuilt incrementally by the fan-out worker.

🧰 **Retrieve: `materialized view / read projection` [L2]** — the timeline is a denormalized, pre-joined read projection; the fan-out worker maintains it incrementally, the CQRS shape where the tweet is the write model and the timeline is the read model.

### Thought 5 — a timeline belongs to one user → shard by user ID

> "Follow the data further. Every timeline read is 'give me *this user's* timeline, newest first'. Every tweet read is 'give me *this tweet*'. Both keys are per-user, and no read spans two users at once. So the natural shard key is the user ID."

**Clarifying question #5 — "How does the store shard — by tweet ID, by time, or by user?"**

*Observation that birthed it:* the access pattern is per-user (a timeline is one user's list; a tweet is read through its author's audience), so partitioning must co-locate each user's data.

**The fork:**
- **Shard by tweet/time** → a timeline read scatter-gathers across shards, because one timeline spans many authors.
- **Shard by user ID** → a user's timeline and their tweets live together on one shard; a timeline read is a single-shard hit. (The fan-out worker writes across N follower shards — that is the accepted cost of fan-out on write.)

🧰 **Retrieve: `sharding by user ID` [L4]** — hash the user ID to a shard so a timeline read is a single-shard lookup; the fan-out write is naturally distributed across the followers' shards.

### Thought 6 — opening the app is a hot, repeated read → cache the timeline

> "The read path is where the user feels the product. Scrolling a timeline hits the same hot data again and again — the top of my timeline barely changes between my posts. Hitting the store on every scroll is wasted work for data that was just read."

**Clarifying question #6 — "Does every timeline read hit the store, or is the hot timeline cached in memory?"**

*Observation that birthed it:* timeline reads are frequent and skewed to the recent top of the list, and the same user re-reads the same timeline — a textbook cache-shaped access pattern.

**The fork:**
- **No cache** → every scroll hits the store; read latency and store load grow with engagement.
- **Cache-aside** → the recent slice of each timeline is held in memory; reads hit the cache, miss → store, and the fan-out worker updates (or invalidates) the cached slice on write.

🧰 **Retrieve: `Redis (timeline cache)` [L5]** — cache-aside: serve the timeline's hot recent slice from Redis, populate on miss, and update on fan-out, so the read path is sub-millisecond and the store is offloaded.

### Thought 7 — I must see my own tweet instantly → read-your-writes

> "I post a tweet and look at my own timeline. It must be there, immediately — but my tweet took the async path (queue → fan-out worker) and my read may hit a cache that lags. So the poster's own view is a special case: it must not be served stale."

**Clarifying question #7 — "Does the poster read their own timeline through the same async/cached path, or is their own write made immediately visible to them?"**

*Observation that birthed it:* the async fan-out plus the cache introduce a window where the author's own tweet could be missing from their own view — visibly wrong.

**The fork:**
- **Same path** → the author may not see their tweet for the whole fan-out lag; broken for the poster.
- **Read-your-writes** → the author's own tweet is injected into their own timeline/cache synchronously, so their next read includes it while the fan-out to followers is still in flight.

🧰 **Retrieve: `read-your-writes consistency` [N]** — a session guarantee: write the author's own tweet through to their own timeline/cache synchronously so their next read includes it, even while fan-out to followers is still async.

### Thought 8 — a tweet carries media, and media is immutable → CDN

> "A tweet is not only text — it can carry an image or a video. Those bytes are immutable the moment they are posted, and a viral image is read by millions of users across the globe. Pushing those bytes through the timeline/API servers on every scroll is waste."

**Clarifying question #8 — "Where do tweet media bytes live, and where are they served from?"**

*Observation that birthed it:* media is a large, immutable blob read by many — distinct from the small mutable timeline record — the same blob-vs-record split as any feed.

**The fork:**
- **Serve from origin** → the origin and API absorb millions of identical media downloads; latency scales with distance.
- **Blob store + CDN** → media is uploaded once to an object store and served from the edge, nearest each user; the timeline record carries only the reference.

🧰 **Retrieve: `CDN` [L5]** — media blobs are immutable, so they cache perfectly at the edge; the tweet/timeline stores only a media ID/URL, and the CDN absorbs the read storm of a viral image.

---

## The collapse: tree → diagram

```mermaid
flowchart LR
    A["Author"] -->|"post"| TS["Tweet Service"]
    TS --> Store[("Tweet Store<br/>(sharded by user ID)")]
    TS -->|"tweet event"| K["Kafka<br/>(message queue)"]
    TS -->|"read-your-writes:<br/>own tweet, sync"| RC[("Redis<br/>timeline cache")]

    K --> FW["Fan-out Worker<br/>(consumer group)"]
    FW -->|"write into N follower timelines<br/>(fan-out on write)"| TL[("Timeline Store<br/>(sharded by user ID)")]
    FW -->|"update hot slice"| RC

    R["Reader"] -->|"read timeline"| TSR["Timeline Service"]
    TSR --> RC
    RC -->|"cache-aside miss"| TL
    TSR -->|"celebrity: merge recent tweets<br/>(fan-out on read)"| Store
    TL --> RC

    TS -->|"upload once"| Blob[("Object Store<br/>(media blobs)")]
    Blob --> CDN["CDN"]
    CDN -->|"serve immutable bytes"| R
```

Every box here exists because a branch required it: the queue and the worker because "post" must ack before the N fan-out writes; the timeline store because a timeline is a pre-materialized read projection; the user-ID shard key because a timeline is read per-user; the Redis cache because the read path is hot and repeated; the celebrity merge edge because fan-out-on-read is the hybrid's other half; the blob store and CDN because media is an immutable blob, not a record. The diagram is the tree with its forks resolved — write time for ordinary accounts, read time for celebrities, and a cached, per-user read path in front of both.

---

## Tool-composition summary

| Fork | Tool retrieved | Level | Why *this* tool |
|---|---|---|---|
| when to materialize the N copies | `fan-out on write vs fan-out on read` | L4 | follower counts are a power law, so the answer is a hybrid, not one branch |
| post must ack before N writes | `Apache Kafka` | L5 | durable queue absorbs the fan-out storm off the hot post path |
| who performs the N writes | `fan-out worker` | L4 | consumer group scales with partitions and retries per-follower |
| timeline = live join or pre-joined list | `materialized view / read projection` | L2 | the timeline is a denormalized copy, maintained incrementally |
| how the store partitions | `sharding by user ID` | L4 | per-user access pattern → single-shard timeline read |
| hot, repeated read path | `Redis (timeline cache)` | L5 | cache-aside serves the recent slice sub-millisecond |
| author must see their own tweet | `read-your-writes consistency` | N | session guarantee overrides the async/cached lag for the poster |
| media is an immutable blob | `CDN` | L5 | immutable bytes cache at the edge, offloading a viral read storm |

---

## Rote traps to avoid

- ❌ Opening with "we'll use Redis + Kafka + Cassandra" before observing that a timeline is a *copy* and the whole problem is *when to materialize* those copies.
- ❌ "Fan-out on write" (or "on read") stated as a blanket answer before asking how follower counts distribute — the answer *is* the hybrid, forced by the celebrity tail.
- ❌ Treating the timeline as "a query over tweets" — it is a pre-materialized read projection; a live join is exactly the scatter-gather you were avoiding.
- ❌ "Shard by tweet ID or timestamp" — the access pattern (a per-user timeline) is what forces sharding by user ID.
- ❌ Letting the poster read their own timeline through the same async fan-out + cache path, where their own tweet can lag — read-your-writes is the fix, not an afterthought.
