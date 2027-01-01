# Facebook News Feed — Thought Tree (with HLD-tool retrieval)

🔙 [Back to Problem Solutions & Thought Trees](./README.md) · [Back to HLD master](../../README.md) · [Tool catalog](./tool-catalog.md) · [Tool levels](./tool-levels.md)

> **Problem (verbatim, thin)**: "Design the Facebook news feed and social graph."

That is the whole brief. No scale, no features, no constraints. Here is the thinking, from nothing.

---

## Contents

1. [Seed](#seed)
2. [The thought stream (with tool retrieval)](#the-thought-stream-with-tool-retrieval)
   - [Thought 1 — "who you know" is a graph, not a table](#thought-1--who-you-know-is-a-graph-not-a-table)
   - [Thought 2 — the graph is read far more than it is written](#thought-2--the-graph-is-read-far-more-than-it-is-written)
   - [Thought 3 — one post, many feeds](#thought-3--one-post-many-feeds)
   - [Thought 4 — the feed is ranked, not chronological](#thought-4--the-feed-is-ranked-not-chronological)
   - [Thought 5 — the feed is assembled from many sources](#thought-5--the-feed-is-assembled-from-many-sources)
   - [Thought 6 — follow the data: where does each record live?](#thought-6--follow-the-data-where-does-each-record-live)
   - [Thought 7 — ranking needs signals (does anyone observe?)](#thought-7--ranking-needs-signals-does-anyone-observe)
3. [The collapse: tree → diagram](#the-collapse-tree--diagram)
4. [Tool-composition summary](#tool-composition-summary)
5. [Rote traps](#rote-traps)

---

## Seed

> "Before a single box, what *is* this thing? I open the app and see a vertical list of posts. But they are not just posts — they are posts from my friends, from pages I follow, from groups I joined, and they arrive in an order that is clearly *not* chronological: my sister's photo outranks a page I haven't engaged with in months. So two things are load-bearing from the start. First, the feed is a view over a **social graph** — 'who and what you know' (friends, pages, groups) is a web of connections the system must walk just to decide *whose* posts are even candidates. Second, the feed is **ranked**, not assembled — order is a computation over that graph, not a sort by timestamp. The core is the graph plus the ranking; the fan-out is downstream of both."

Two things to hold: the **social graph** (who you know) and the **ranking** (in what order). Fan-out — the part everyone opens with — is downstream of both.

---

## The thought stream (with tool retrieval)

### Thought 1 — "who you know" is a graph, not a table

> "Look at what the feed actually depends on. A post is only a *candidate* for my feed because I have an edge to its author — I friended them, I liked their page, I joined their group. So before any feed logic exists, there is a **social graph**: people, pages, and groups as nodes; friendship, follow, and membership as edges. And the operation the feed needs is a **traversal** — 'give me everyone I follow', 'is A friends with B', 'which of my friends like this page'. That is a graph-shaped question, not a table-shaped one: a SQL `JOIN` over a friends table degrades the moment you ask anything multi-hop like 'friends of friends' or 'what pages do my friends like'."

**Clarifying question #1 — "Is 'who you know' a flat list, or a graph we must traverse (multi-hop)?"**

*Observation that birthed it:* the feed's *candidates* come from traversing connections (friends, pages, groups) — and traversal, not lookup, is the operation.

**The fork:**
- **Relational + JOINs** → fine for one hop; multi-hop queries explode because each hop is another join over an ever-larger intermediate set.
- **Graph store** → nodes and edges with adjacency stored *with* the node, so a hop costs O(degree), independent of how big the whole graph is.

🧰 **Retrieve: `Graph DB` [L4]** — the social graph as nodes + edges, built on **`index-free adjacency` [L2]** (edges live with their node so a hop is O(degree)) and queried by **`BFS / DFS traversal` [L3]** for multi-hop questions. `Cypher` [L3] is the pattern-matching query language when the interviewer wants the concrete "friends of friends" query.

### Thought 2 — the graph is read far more than it is written

> "Now follow the traffic. My social graph changes rarely — I add a friend occasionally, I follow a page once. But the feed *reads* it constantly: every time I open the app, the system must resolve 'who do I follow' before it can assemble anything. So this is the most lopsided read/write ratio in the whole design — a handful of writes (friend, unfriend, follow, join) against an ocean of reads. Traversing the graph store on every feed open would make the graph DB the hottest thing in the system — and it was already the *core*."

**Clarifying question #2 — "Do we traverse the graph on every feed read, or cache the hot edges?"**

*Observation that birthed it:* the graph is written rarely and read constantly, so its hot edges are the read path's *first* stop, not its last.

**The fork:**
- **Always traverse** → every feed read hits the graph DB; correctness is simple, but the core store becomes the bottleneck.
- **Denormalized edge cache** → keep a denormalized, read-optimized copy of the hot edges ("who I follow", edge weights) in an in-memory cache, so a feed read resolves its candidates without touching the graph DB.

🧰 **Retrieve: `cache-aside` [L4] + `Memcached` / `Redis` [L5]** — the **denormalized edge cache**. The graph DB stays the system of record; the cache holds a denormalized copy of the edges a feed read needs — effectively a **`Materialized view / read projection` [L2]** of the graph's hottest edges, loaded lazily on a miss.

### Thought 3 — one post, many feeds

> "Here is the verb that is easy to skip. When I post, my post must eventually appear in the feed of *everyone who follows me*. That is one write fanning out to many reads. The classic fork is *when* the multiplication happens — the instant I post, or the instant each follower reads."

**Clarifying question #3 — "How does one post reach N followers — fan-out on write, or fan-out on read?"**

*Observation that birthed it:* a post is one write that must land in N feeds, so "publish" has a fan-out cost that scales with follower count.

**The fork:**
- **Fan-out on write** → at post time, write the post into every follower's feed (a per-user feed list). Reads become one cheap fetch; the write multiplies by N. Fine while N is small.
- **Fan-out on read** → write once to the author's post list; each follower assembles their feed by *pulling* the authors they follow. Writes stay cheap; reads get expensive.
- **Hybrid** → fan out on write for ordinary users; fall back to read for celebrities, whose millions of followers would make write-fan-out explode.

🧰 **Retrieve: `fan-out on write vs fan-out on read` [L4]** — the delivery-strategy fork, decided by follower count. It is the same fork the messaging app faced for groups; here the answer is a **hybrid**, because follower counts span six orders of magnitude (ten to a hundred million).

### Thought 4 — the feed is ranked, not chronological

> "Back to the seed. The feed is not a timeline — it is an *ordered* list where my sister's photo outranks a page I ignore. So someone must score every candidate post: how close am I to the author (edge strength from the graph), how recent is it, how much engagement did it draw. That is a **ranking** step, and it is not a sort key — it is a whole computation with its own inputs and its own service."

**Clarifying question #4 — "Is the feed chronological, or ranked?"**

*Observation that birthed it:* the feed visibly ignores strict time order, so order is a *computed* property, not a timestamp sort.

**The fork:**
- **Chronological** → sort by timestamp; trivially simple, but drowns the user in noise (every page update, every distant acquaintance).
- **Ranked** → a **ranking service** scores each candidate by affinity (edge weight), recency, and engagement, then returns the top-K.

🧰 **Retrieve: `ranking service` [L5]** — a deployable service that scores candidates. Its blend/top-K step is an **`Aggregation pipeline` [L4]** over the candidate set, and the top-K itself can live in **`Rich data structures (Redis sorted sets)` [L2]**. Ranking is *why* the graph edges need **weights** (affinity), not just existence — which quietly upgrades Thought 1's graph.

### Thought 5 — the feed is assembled from many sources

> "A real feed is not one source — it blends my friends' posts, my pages' posts, and my groups' posts, each possibly a different store with a different ranking. If the client queries each source itself, the client owns the merge, and the feed can never be assembled, cached, or ranked server-side as one thing."

**Clarifying question #5 — "Does the client query each source, or does one service assemble the feed?"**

*Observation that birthed it:* the feed is a *union* of several distinct sources, so "show me my feed" is secretly a fan-in, not a single read.

**The fork:**
- **Client-side merge** → the phone hits friends, pages, and groups separately and merges locally; slow, chatty, and impossible to rank as a whole.
- **Feed aggregator** → one service fans in to every source, gathers the candidates, and hands them to the ranking service as a single batch.

🧰 **Retrieve: `request aggregation` [L4] → the feed aggregator [L5]** — one backend call fans in to the candidate sources and returns one merged, ranked feed. This is the box the client talks to; the graph, the cache, and the ranker all hang behind it.

### Thought 6 — follow the data: where does each record live?

> "Now follow the data. The access pattern is the whole story: a feed read is 'give me *this one user's* feed', and a graph read is 'give me *this one user's* edges'. Both are keyed by a single user. So every record that belongs to one user — their posts, their feed list, their edge list — can live together, and different users live on different shards. No cross-shard join, because a feed read never touches two users at once."

**Clarifying question #6 — "What is the shard key, given the access pattern?"**

*Observation that birthed it:* the feed and the graph are both read *per user*, so the data's natural home is "with its user".

**The fork:**
- **Shard by time / post ID** → an even spread, but assembling one user's feed now scatter-gathers across every shard.
- **Shard by user** → one user's posts, feed, and edges sit on one shard; reads stay local, and only the fan-out write touches many shards.

🧰 **Retrieve: `Sharding` [L4] by user + `Hash-based partitioning` [L4]** — the graph DB, post store, and per-user feed all shard by user ID (placed via **`consistent hashing` [L3]**). Per-user timelines use **`Compound/prefix keys` [L4]** (`user_id + post_id`) to keep range scans cheap. The one honest wrinkle: a *celebrity* is a hot user, and their posts and follower fan-out concentrate on one shard — which is exactly what **`Split hot shard` [L4]** and **`Cache hot key` [L4]** exist for.

### Thought 7 — ranking needs signals (does anyone observe?)

> "One more thing the seed left open. The ranking service is supposed to weigh 'engagement' — but engagement is not free. Every like, comment, and share is itself a write that must be *counted*, and counted hot: a viral post draws thousands a second. So the ranking loop has a hidden input side — per-post engagement counters that are updated constantly and read by the ranker."

**Clarifying question #7 — "Do we track engagement to feed the ranking, and how do we count it at burst rates?"**

*Observation that birthed it:* the ranker consumes engagement as a signal, but engagement arrives as a hot write stream — so "rank" secretly depends on "count".

**The fork:**
- **No signals** → ranking has only recency + affinity; flat, and it ignores the very thing that makes a feed feel alive.
- **Counters** → per-post like/comment/share counters updated atomically, feeding the ranker's scores.

🧰 **Retrieve: `INCR / EXPIRE (atomic counter + TTL)` [L1] + `Rich data structures (Redis sorted sets)` [L2]** — hot engagement counters held in-memory and drained/aggregated asynchronously, with a sorted set keeping the current "most engaged" posts for the ranker to consult.

---

## The collapse: tree → diagram

The whole trick is that the diagram is the *conclusion* of the tree, not its start. Once the branches above are decided (assume: graph store, denormalized edge cache, hybrid fan-out, ranked, aggregated, shard-by-user, engagement counters), the final architecture is just the tree collapsed into boxes:

```mermaid
flowchart LR
    Client["Client<br/>(feed UI)"] -->|"read my feed"| Agg["Feed Aggregator<br/>request aggregation"]
    Agg --> Rank["Ranking Service<br/>affinity + recency + engagement"]
    Agg --> Feed[("Feed Store<br/>per-user, fan-out-on-write<br/>sharded by user")]
    Agg --> Edge[("Edge Cache<br/>denormalized, cache-aside<br/>Memcached / Redis")]
    Edge --> Graph[("Graph DB<br/>nodes + edges<br/>sharded by user")]
    Agg --> Post[("Post Store<br/>sharded by user")]

    Poster["Poster"] -->|"new post"| Pub["Publish / Fan-out Service"]
    Pub --> Post
    Pub -->|"fan out on write → N followers"| Feed
    Pub -->|"read follower edges"| Edge

    Client -->|"like / comment"| Ctr[("Engagement Counters<br/>INCR + sorted sets")]
    Ctr -->|"engagement scores"| Rank
```

Every box exists *because* a branch required it: the graph DB because "who you know" is a graph; the edge cache because that graph is read far more than written; the feed store because one post fans out to many feeds; the ranker because the feed is ranked; the aggregator because the feed is a union of sources; the shard-by-user key because every read is per-user; the counters because ranking needs signals.

---

## Tool-composition summary

| Fork | Tool retrieved | Level | Why *this* tool |
|---|---|---|---|
| "who you know" is a graph | **Graph DB** (+ index-free adjacency, BFS/DFS) | L4 / L2 / L3 | edges live with nodes, so a hop is O(degree) independent of graph size |
| graph read ≫ graph write | **cache-aside** denormalized edge cache (+ Memcached, Materialized view) | L4 / L5 / L2 | serve hot edge lists without touching the graph DB on every feed read |
| one post → N followers | **fan-out on write vs fan-out on read** | L4 | push to each follower's feed or pull on read — a cost tradeoff on follower count |
| feed is ranked, not a timeline | **ranking service** (+ Aggregation pipeline, sorted sets) | L5 / L4 / L2 | score candidates by affinity + recency + engagement |
| feed is a union of sources | **request aggregation** → feed aggregator | L4 / L5 | one call fans in to friends + pages + groups and merges |
| where does each record live | **Sharding** by user (+ Hash-based partitioning, Compound/prefix keys) | L4 | feed and graph are read per-user, so data lives with its user |
| ranking needs engagement | **INCR / EXPIRE** counter + **Rich data structures** (sorted sets) | L1 / L2 | hot write counters feeding the ranker's scores |

---

## Rote traps

- ❌ Opening with "fan-out on write vs read" before observing that the *candidates* come from a social graph — fan-out is downstream of "who you know".
- ❌ Modeling the feed as a chronological timeline ("sort by timestamp") before noticing it is *ranked* — ranking is what forces the graph edges to carry weights, not just existence.
- ❌ "We'll put it in Postgres" before noticing "friends of friends" is a traversal, not a `JOIN` — the operation shape is what selects a graph store.
- ❌ Reciting "shard by user ID" as a reflex — it falls out of the access pattern (every read is "this one user's feed / edges"), not from habit.
- ❌ Traversing the graph store on every feed read — the graph is the *hottest* thing, so its edges must be denormalized into a cache.
- ❌ Treating ranking as a pure function of the posts — it consumes engagement, which is itself a hot write stream that needs atomic counters.
