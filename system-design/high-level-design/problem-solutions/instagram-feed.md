# Instagram / Pinterest Media Feed — Thought Tree

🔙 [Back to Problem Solutions & Thought Trees](./README.md) · [Back to the tool catalog](./tool-catalog.md)

> **Problem (verbatim, thin)**: "Design an Instagram / Pinterest media feed."

That is the whole brief — six words, no scale, no features, no constraints. Here is the thinking, from nothing.

---

## Contents

1. [Seed — observe, don't abstract](#seed--observe-dont-abstract)
2. [The thought stream](#the-thought-stream)
   - [Thought 1 — the bytes are a blob, not a record](#thought-1--the-bytes-are-a-blob-not-a-record)
   - [Thought 2 — the metadata is a record, and the feed traverses it per-user](#thought-2--the-metadata-is-a-record-and-the-feed-traverses-it-per-user)
   - [Thought 3 — one upload, many sizes](#thought-3--one-upload-many-sizes)
   - [Thought 4 — the same hot bytes get read by millions](#thought-4--the-same-hot-bytes-get-read-by-millions)
   - [Thought 5 — "give me my feed" is the hottest read in the system](#thought-5--give-me-my-feed-is-the-hottest-read-in-the-system)
   - [Thought 6 — when does the feed get assembled? (fan-out)](#thought-6--when-does-the-feed-get-assembled-fan-out)
   - [Thought 7 — a feed is ranked, not chronological](#thought-7--a-feed-is-ranked-not-chronological)
3. [The collapse: tree → diagram](#the-collapse-tree--diagram)
4. [Tool-composition summary](#tool-composition-summary)
5. [Rote traps to avoid](#rote-traps-to-avoid)

---

## Seed — observe, don't abstract

> "Before I draw a single box, what *is* this thing? A user points their phone, uploads a photo or a short video, and it appears — resized for every screen, ordered by what people care about — in the feed of everyone who follows them; so the verbs are **upload**, **transform**, and **deliver**, but the load-bearing observation is about the *data*, not the verbs: the **bytes** of the media and the **metadata** about it are two different shapes with two different access patterns — the bytes are huge, immutable, and read whole, while the metadata is small, mutable, and constantly traversed (who posted, who follows whom, how many likes) — and that single asymmetry drives the entire design."

Two things in that seed are load-bearing: the bytes vs the metadata are **different shapes** (blob vs record), and a feed is a **delivery** problem (bytes must reach many followers, fast).

---

## The thought stream

*Written in first person, in the order the thoughts actually arrive — not the order they'll appear in the final answer.*

### Thought 1 — the bytes are a blob, not a record

> "Follow the bytes (rule 3). When a user uploads a photo or video, the thing that actually arrives on my server is a **blob** — a few megabytes to tens of megabytes of immutable bytes that will be read *whole*, never queried into or updated in place. Nobody ever asks 'give me bytes 400–500 of this JPEG'. So stuffing it into a row-oriented database is the wrong shape: I would pay for it on every read, bloat indexes, and break every backup and replication path that was tuned for tiny records."

**Clarifying question #1 — "Do the media bytes live in the metadata database, or in a purpose-built object/blob store?"**

*Observation that birthed it:* the bytes are huge, immutable, and read whole — the exact opposite of a small, mutable, traversed record.

**The fork:**
- **Bytes in the DB** → a row store now carries multi-megabyte values; every read, replication, and backup drags the blobs along. Painful the moment media gets big.
- **Object/blob store (S3)** → the bytes go to a cheap, append-only, content-addressable **object store**, and everything else holds only a *pointer* (an object key / URL). This is the **storage** branch — the single biggest structural decision in the design.

🧰 **Retrieve: Object store (S3) [L4]** — the blob is immutable and read whole, so the bytes belong in a content-keyed object store (S3 is the deployable), not in a relational row. The *choice* — "which storage family fits immutable blobs" — is the L4 decision.

### Thought 2 — the metadata is a record, and the feed traverses it per-user

> "Now follow the *record*. What is left once the bytes are out? Who posted it, the caption, the timestamp, the like count, and — the thing that makes it a *feed* — **who follows whom**. This is small, mutable, and constantly *traversed*: I ask 'who do I follow?', 'show me their recent posts', 'increment the like count'. That is a relational, join-heavy shape — and every one of those queries is keyed by *user*. So the metadata store shards cleanly by **user ID**: one user's follow graph and feed query never need to reach across shards."

**Clarifying question #2 — "Where does the metadata live, and what is its shard key?"**

*Observation that birthed it:* the record is small, mutable, and read per-user (follow graph, feed query, counters) — a relational shape whose access pattern is user-keyed.

**The fork:**
- **One unsharded store** → fine small; collapses when the follow graph and post table outgrow a single node.
- **Sharded metadata DB** → a **relational database**, sharded by user ID (hash-based partitioning over user IDs), so feed and follow queries stay local to one shard. This is the **database** branch, and the shard key is *forced* by the access pattern, not recited.

🧰 **Retrieve: Relational database (SQL) [L4] + Sharding (horizontal partitioning) [L4]** — the metadata is relational and user-keyed, so a SQL store sharded by **user ID** keeps the follow graph and the feed query on one shard.

### Thought 3 — one upload, many sizes

> "A single uploaded photo must render on a phone, a tablet, and a desktop; a video must stream in several bitrates over good and bad connections. Serving the *original* everywhere would waste bandwidth on small screens and stutter on slow ones. So 'upload' secretly means **produce a family of derived copies** — thumbnails, small/medium/large, transcoded video — and that work is expensive, slow, and must not block the user's upload."

**Clarifying question #3 — "Do we serve the original everywhere, or generate multiple sizes — and when?"**

*Observation that birthed it:* the same bytes must render well across many screen sizes and network speeds, so derived small copies must exist.

**The fork:**
- **Original everywhere** → trivial, but heavy bytes on small screens and jittery video on slow links.
- **Generate variants, asynchronously** → on upload, drop a job on a **message queue**; **background workers** (resizers/transcoders) consume it, produce the family of sizes, and write them back to the object store. The upload path returns immediately; the transformation happens off the hot path.

🧰 **Retrieve: Message queue (Kafka) [L5] + background worker (consumer)** — the queue is the shock absorber between "upload finished" and "variants ready"; the workers do the CPU-heavy resize/transcode off the user's critical path. This is the **async** branch.

### Thought 4 — the same hot bytes get read by millions

> "Here is the asymmetry of a feed: one post is written once, but a popular post is read *millions* of times, by followers all over the world. If every one of those reads hits my origin, I am paying for the same immutable bytes a million times and making everyone wait on my servers. But the bytes are *immutable* — once a variant exists it never changes — so they are the ideal thing to cache as far from the origin as possible."

**Clarifying question #4 — "Where do the media bytes get served from — the origin, or the edge?"**

*Observation that birthed it:* media bytes are immutable and read-heavy, so they can be cached close to the reader with no staleness risk.

**The fork:**
- **Serve from origin** → every view is an origin hit; popular posts hammer the storage tier and add latency for distant users.
- **Serve from a CDN** → the immutable variants sit in edge caches near users; the origin sees ~one fetch per object, and followers download from the nearest PoP. This is the **networking** branch, and it offloads the entire storage tier.

🧰 **Retrieve: CDN [L5]** — immutable variants are cached at edge PoPs and served from the lowest-latency location; versioned object keys mean a variant is never invalidated, and pull/on-demand caching keeps the origin to ~one fetch per object.

### Thought 5 — "give me my feed" is the hottest read in the system

> "The single most repeated, most latency-sensitive operation is not uploading — it is *opening the app and seeing your feed*. That read fans out across everyone you follow, joins posts with like counts, and must return in a few hundred milliseconds or people leave. Recomputing it from the sharded DB on every open is exactly the expensive, repeated query a cache exists to absorb."

**Clarifying question #5 — "Is the feed recomputed from scratch on every open, or cached?"**

*Observation that birthed it:* the feed read is repeated millions of times a minute and must be instant, but its inputs (recent posts, like counts) change slowly enough to cache.

**The fork:**
- **Recompute every time** → simple and always fresh, but every open hits the DB with a fan-out join — the load scales with opens, not with posts.
- **Cache the feed** → a **Redis** holds the precomputed (or partially computed) feed per user; reads hit cache, writes invalidate. **cache-aside**: read Redis first, populate on miss, invalidate on a new post. This is the **scalability** branch, trading a little freshness for a lot of latency.

🧰 **Retrieve: cache-aside [L4] + Redis [L5]** — the hot, repeated feed read is served from memory: read Redis first, populate on miss, invalidate on a new post; Redis is the deployable store.

### Thought 6 — when does the feed get assembled? (fan-out)

> "There is a fork hiding inside 'deliver to followers'. When Alice posts, do I *write* her post into every follower's feed right then (fan-out on write), or do I *gather* posts when a follower opens their app (fan-out on read)? The choice is a function of follower count and read frequency — and it is the same fork a news feed faces."

**Clarifying question #6 — "Is a post pushed into every follower's feed at post time, or assembled at read time?"**

*Observation that birthed it:* a post has one writer and N readers, so "deliver" carries a fan-out cost that scales with follower count — and the timing of that multiplication is a real design choice.

**The fork:**
- **Fan-out on write** → at post time, append the post into each follower's feed (or Redis feed cache). Reads are a single cheap lookup; the write multiplies by N. Good for moderate follower counts.
- **Fan-out on read** → write once to the poster's own timeline; each follower pulls from all followees at read time. Writes are cheap; reads fan out across the follow graph. Good for huge accounts (celebrities).
- **Hybrid** → fan out on write for normal users, fan out on read for celebrities — the standard compromise, decided by *follower distribution*, not by habit.

🧰 **Retrieve: Fan-out on write vs on read [L4]** — decide *when* the N-multiplication happens (post time or read time) as a function of follower distribution; the hybrid reuses the Redis feed cache (Thought 5) and the sharded follow graph (Thought 2).

### Thought 7 — a feed is ranked, not chronological

> "Finally, look at what a feed actually *is* when you open it. It is not 'everything my followees posted, in time order'. It is *chosen and ordered*: this post is above that one because of engagement, recency, and how much I interact with the poster. So the feed has a **ranking policy** on top of the storage and delivery — and ranking is the reason the cached feed (Thought 5) is a *precomputed ordered list*, not a raw join."

**Clarifying question #7 — "Is the feed strictly chronological, or ranked?"**

*Observation that birthed it:* the order in which posts appear is a deliberate product choice (engagement, affinity, recency), not a side-effect of timestamps.

**The fork:**
- **Chronological** → simplest; the feed is newest-first. But it buries the posts people actually care about.
- **Ranked** → a scoring/ML policy orders the feed; its signals (likes, follows, interaction history) already live in the metadata DB, and the resulting ordered feed is what gets precomputed and cached. Ranking is a product policy layered *on top of* the storage/cache/delivery machinery, not a separate box.

🧰 **Retrieve: feed ranking — a product/ML policy [N]** — the order is chosen, not appended. There is no single catalog unit for "feed ranking"; it is a policy (the **N** shelf — you cite it to justify the precomputed, cached, *ordered* feed), and its signals live in the metadata DB.

---

## The collapse: tree → diagram

The diagram is the *conclusion* of the tree, not its start. Assuming the branches are decided — object store for the bytes; sharded relational DB for metadata; async resize/transcode on a queue; CDN for media; Redis feed cache; hybrid fan-out; ranked feed — the tree collapses into:

```mermaid
flowchart LR
    Client["Client<br/>(upload / browse feed)"] --> API["Media + Feed API"]
    API -->|"upload bytes"| Object[("Object Store (S3)<br/>original + sized variants")]
    API --> Queue[("Message Queue (Kafka)")]
    Queue --> Worker["Resize / Transcode Worker<br/>[async]"]
    Worker -->|"write variants"| Object
    API -->|"post metadata"| Meta[("Metadata DB<br/>relational, sharded by user ID<br/>posts / follow graph / counters")]
    Meta -->|"hybrid fan-out"| Redis[("Redis<br/>per-user feed cache")]
    Redis -->|"ranked feed"| Client
    Object --> CDN["CDN<br/>(serves immutable variants)"]
    CDN -->|"fetch media bytes"| Client
    Client -->|"like / follow (signals)"| Meta
```

Every box exists *because* a branch required it: the object store because the bytes are blobs (Thought 1); the metadata DB because the record is traversed per-user (Thought 2); the queue + worker because one upload spawns many sizes (Thought 3); the CDN because immutable bytes are read-heavy (Thought 4); Redis because the feed read is hot and repeated (Thought 5); hybrid fan-out because the N-multiplication fork is decided by follower distribution (Thought 6); ranking because the order is a product choice (Thought 7).

---

## Tool-composition summary

| Fork | Tool retrieved | Level | Why *this* tool |
|---|---|---|---|
| bytes are huge / immutable / read whole | **Object store (S3)** | L4 | immutable blobs belong in content-keyed storage, not a relational row |
| record is small / mutable / user-traversed | **Relational database (SQL)** + **Sharding (horizontal partitioning)** | L4 | relational shape; user-ID shard key keeps feed + follow queries single-shard |
| one upload, many sizes | **Message queue (Kafka)** + **background worker** | L5 | decouple upload from slow CPU-heavy resize/transcode |
| immutable, read-heavy bytes | **CDN** | L5 | edge-cache the variants; origin sees ~one fetch per object |
| feed read is hot and repeated | **cache-aside** + **Redis** | L4 / L5 | serve the precomputed feed from memory; invalidate on write |
| one writer, N readers | **Fan-out on write vs on read** | L4 | decide *when* the N-multiplication happens, by follower distribution |
| order is chosen, not appended | **feed ranking (product/ML policy)** | N | ranking justifies the precomputed, cached, ordered feed |

---

## Rote traps to avoid

- ❌ Opening with "we'll use S3 + Redis + Kafka" before observing that the *bytes* and the *metadata* are different shapes — that shape difference is the *reason* for the object store / metadata split.
- ❌ Storing media in the metadata DB because "a post is a row" — the bytes are immutable and read whole, the opposite of a record.
- ❌ Sharding the metadata DB by *post ID* — the access pattern (who do I follow → their recent posts) is user-keyed, so the shard key is user ID.
- ❌ "Fan-out on write" before asking how big follower counts get — the answer *is* a function of the follower distribution (hence hybrid).
- ❌ Serving every view from the origin and "optimizing later" — immutable media is the textbook CDN case, and it offloads the entire storage tier.
- ❌ Treating the feed as a raw chronological join and bolting ranking on at the end — ranking is *why* the cached feed is a precomputed ordered list, not an afterthought.
