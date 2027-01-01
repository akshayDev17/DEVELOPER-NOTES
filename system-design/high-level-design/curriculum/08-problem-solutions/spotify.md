# Spotify / Audio Streaming — Thought Tree (with HLD-tool retrieval)

🔙 [Back to Problem Solutions & Thought Trees](./README.md) · [Back to HLD master](../../README.md) · [Tool catalog](./tool-catalog.md) · [Tool levels](./tool-levels.md)

> **Problem (verbatim, thin)**: "Design a Spotify / audio streaming service."

---

## Contents

1. [Seed](#seed)
2. [The thought stream (with tool retrieval)](#the-thought-stream-with-tool-retrieval)
   - [Thought 1 — "start playing in under 200 ms" means the track cannot arrive whole](#thought-1--start-playing-in-under-200-ms-means-the-track-cannot-arrive-whole)
   - [Thought 2 — playback must survive a hiccup → read ahead](#thought-2--playback-must-survive-a-hiccup--read-ahead)
   - [Thought 3 — my library is mine, and it must be the same on every device](#thought-3--my-library-is-mine-and-it-must-be-the-same-on-every-device)
   - [Thought 4 — "find me this song" is full-text search](#thought-4--find-me-this-song-is-full-text-search)
   - [Thought 5 — "Made for You" is computed, not stored](#thought-5--made-for-you-is-computed-not-stored)
   - [Thought 6 — three different data shapes → polyglot persistence](#thought-6--three-different-data-shapes--polyglot-persistence)
   - [Thought 7 — two devices edit the same library → conflict](#thought-7--two-devices-edit-the-same-library--conflict)
3. [The collapse: tree → diagram](#the-collapse-tree--diagram)
4. [Tool-composition summary](#tool-composition-summary)
5. [Rote traps](#rote-traps)

---

## Seed

> "Before a single box, what *is* this thing? I search for a song, hit play, and sound comes out in under 200 ms — even though the full track is a few megabytes I have not downloaded. So a track is **much smaller than video but still too big to arrive whole**, and the only way to satisfy 'instant start' is to break it into **small chunks, cache them ahead, and deliver them from the edge**. Meanwhile my library and playlists are **my** state — I add a song on my phone and expect it on my laptop — so per-user state is written and read everywhere and must **sync across devices**, which means it lives in a **separate store** from the immutable audio."

Two things to hold: **audio = small chunks, cached ahead, served from the edge**; and **library/playlists = per-user state, stored and synced separately**.

---

## The thought stream (with tool retrieval)

### Thought 1 — "start playing in under 200 ms" means the track cannot arrive whole

> "I hit play and sound comes out almost immediately, yet the full track is a few megabytes I clearly have not finished downloading. So a track is not delivered as one file; it is delivered as a **sequence of small chunks**, fetched just ahead of the playhead. The question is not 'where do I store audio' but 'how does the next chunk reach a listener fast enough.'"

**Clarifying question #1 — "Is a track delivered as one file, or streamed as small chunks fetched on demand?"**

*Observation that birthed it:* the under-200 ms start-to-sound constraint contradicts a whole-file download, so delivery must be chunked and progressive.

**The fork:**
- **Whole file** → simple, but first sound waits for the entire download, and every seek re-fetches from scratch.
- **Chunked streaming** → the track is cut into small segments; playback fetches chunk *i* while still playing chunk *i−1*.

🧰 **Retrieve: `CDN` [L5]** — the chunks are immutable, read-heavy, and requested by millions of listeners, so they are served from the **edge**, not the origin. The edge is populated by **`pull caching` [L4]** on first request.

### Thought 2 — playback must survive a hiccup → read ahead

> "A phone on a train drops a bar of signal. Playback must not stutter. So the client cannot fetch 'just in time'; it must fetch **ahead** — holding the next few chunks locally so a transient stall never reaches the listener's ear."

**Clarifying question #2 — "Does the client fetch each chunk just in time, or prefetch a small buffer ahead of the playhead?"**

*Observation that birthed it:* the network is bursty, and gapless playback requires a local buffer that stays a few chunks ahead.

**The fork:**
- **Just-in-time** → every hiccup is audible; one stalled request stops the music.
- **Prefetch** → a bounded client-side buffer absorbs jitter; the listener never meets the network.

🧰 **Retrieve: `cache` [L4] + `LRU` [L4]** — a small client-side cache holding the next few chunks, evicted oldest-first once played. This is one layer of **`multi-layered caching` [L4]**: the edge absorbs the popular/cold boundary, the client cache absorbs the last mile.

### Thought 3 — my library is mine, and it must be the same on every device

> "My library and playlists are not the catalog. They are **per-user, mutable state**: I add a track on my phone and expect it on my laptop. That state is written every time I like or add something and read every time I open the app — and it must be **the same everywhere**. So it is a store of its own, shaped by the access pattern 'give me *this user's* library.'"

**Clarifying question #3 — "Is the library a global catalog, or per-user state that must sync across devices?"**

*Observation that birthed it:* a library is read and written *per user* and must reconcile across devices — a different shape from the immutable audio.

**The fork:**
- **Fold into the catalog** → wrong: the catalog is global and read-mostly, the library is private and write-heavy.
- **A per-user store** → shard by user, accept a write on every add/remove, and read one user's slice in one place.

🧰 **Retrieve: `Wide-Column store` [L4]** (Cassandra) — partition key `user_id`, clustering by `playlist_id`/`track_id`, so "this user's library" is one partition read, and multi-device writes land on the same replica set.

### Thought 4 — "find me this song" is full-text search

> "I type a fragment and get the song, the album, the artist. That is not a key lookup — it is **search over the catalog**: by name, artist, album, even lyrics. The catalog is read far more than it is written, and the query is fuzzy text, not an exact key."

**Clarifying question #4 — "Is catalog lookup an exact-key read, or full-text search across many fields?"**

*Observation that birthed it:* the lookup surface is free-text across several fields, which an exact-match key/value or relational path serves poorly.

**The fork:**
- **Exact key** → cannot answer a partial or fuzzy query across name/artist/album.
- **Full-text** → an inverted index with relevance ranking makes the lookup sub-linear and ranked.

🧰 **Retrieve: `Search engine` [L4]** (e.g. Elasticsearch), built on **`Inverted index` [L2]** + **`BM25` [L3]** relevance scoring — term → posting-list lookup and ranking over the catalog.

### Thought 5 — "Made for You" is computed, not stored

> "'Discover Weekly' and 'Made for You' are not in the catalog — nobody wrote them. They are **derived** from what I (and people like me) played, skipped, and liked. So there is a second data flow: every play, skip, and like is an **event**, and a pipeline turns that stream into a per-user recommendation list, **offline**, ahead of when I open the app."

**Clarifying question #5 — "Are recommendations computed on the request path, or derived offline from listening events?"**

*Observation that birthed it:* recommendations depend on the accumulated history of many users and change slowly — a classic offline-compute-then-serve shape, not a synchronous read.

**The fork:**
- **On-demand** → too slow and too expensive to recompute per request.
- **Offline** → listen to an event stream, batch-compute, and store a per-user read model served on request.

🧰 **Retrieve: `Event log / message queue (Kafka + consumer)` [L4]** — play/skip/like events stream into Kafka; an offline consumer builds the "listeners of X also listen to Y" similarity (**`Graph database` [L4]**) and writes precomputed recommendations the app reads.

### Thought 6 — three different data shapes → polyglot persistence

> "Step back and count the stores the tree has grown. Audio chunks are **immutable content**, read-heavy, served from the edge. The library is **mutable per-user state**, written often, sharded by user. The catalog is **searched**, not keyed. One database cannot be all three at once without paying someone else's cost."

**Clarifying question #6 — "Does one store serve every access pattern, or does each pattern get the store that fits it?"**

*Observation that birthed it:* the tree produced three irreducible access patterns — immutable blobs, per-user writes, full-text search — each with a different cost profile.

**The fork:**
- **One database** → one shape wins and the other two pay its cost.
- **Polyglot** → three stores joined by track/user IDs, each chosen for its own pattern.

🧰 **Retrieve: `Polyglot persistence` [L4]** — audio in the CDN/object path, library in the wide-column store, catalog in the search engine, joined by IDs.

### Thought 7 — two devices edit the same library → conflict

> "I add a track on my phone while my laptop is offline; the laptop later adds the same track and removes another. Both edits must **converge**, not clobber each other. So the per-user store needs a **conflict story** that the immutable audio never needed."

**Clarifying question #7 — "How do concurrent edits from multiple devices to one user's library resolve?"**

*Observation that birthed it:* per-user state is written from many devices that may be offline and re-order, so writes can conflict.

**The fork:**
- **Ignore** → one device silently clobbers another; the library visibly disagrees across devices.
- **Resolve** → define a merge, accepting that library adds/removes are near-idempotent.

🧰 **Retrieve: `Last-write-wins (LWW)` [L4]** — each add/remove is timestamped and the newest wins, so devices converge. (Caveat: playlist *order* is not idempotent under LWW — reordering needs versioning, which is exactly the follow-up an interviewer pries open.)

---

## The collapse: tree → diagram

```mermaid
flowchart LR
    Client["Client (player)<br/>local prefetch cache"]
    Client -->|"fetch chunk (on demand)"| CDN["CDN (edge)<br/>audio chunks"]
    CDN -->|"miss → pull from origin"| Origin[("Object store<br/>immutable track chunks")]

    Client -->|"add / remove / read"| Lib[("Wide-Column store<br/>library & playlists<br/>sharded by user_id")]
    Lib -->|"sync (LWW)"| Client

    Client -->|"search (name/artist/album)"| Search[("Search engine<br/>catalog index")]

    Client -->|"play / skip / like events"| Kafka["Kafka<br/>event log"]
    Kafka -->|"consume"| Pipeline["Offline recommendation pipeline"]
    Pipeline -->|"also-listened graph"| Graph[("Graph database<br/>similarity graph")]
    Pipeline -->|"precomputed recs"| Rec[("Recommendation read model")]
    Rec --> Client
```

Every box exists because a branch required it: the CDN because a track must start in under 200 ms without arriving whole; the client cache because playback must survive a hiccup; the wide-column store because the library is per-user and write-heavy; the search engine because the catalog is *searched*, not keyed; the Kafka pipeline because recommendations are *derived* offline, not stored.

---

## Tool-composition summary

| Fork | Tool retrieved | Level | Why *this* tool |
|---|---|---|---|
| track too big to arrive whole, must start <200 ms | **CDN** | L5 | immutable, read-heavy chunks served from the edge |
| playback must survive a hiccup | **cache** (+ **LRU**) | L4 | bounded client-side read-ahead buffer |
| library/playlists are per-user mutable state | **Wide-Column store** (Cassandra) | L4 | one partition per user, write-heavy per-user reads |
| find by name/artist/album | **Search engine** (+ inverted index, BM25) | L4 / L2 / L3 | sub-linear, ranked full-text lookup |
| "Made for You" is derived | **Event log / message queue (Kafka + consumer)** (+ Graph database) | L4 | offline pipeline from listening events |
| three data shapes | **Polyglot persistence** | L4 | each pattern gets its fitting store |
| two devices edit one library | **Last-write-wins (LWW)** | L4 | converge concurrent per-user edits |

---

## Rote traps

- ❌ Opening with "CDN + Cassandra + Elasticsearch" before observing that a track must start in under 200 ms but is too big to arrive whole.
- ❌ Storing audio in the same store as the library — immutable chunks and mutable per-user state have opposite read/write profiles.
- ❌ "Shard by track ID" for the library — the access pattern is "this user's library", so the partition key is `user_id`.
- ❌ Treating recommendations as a synchronous read — they are derived offline from an event stream, then served.
- ❌ Serving audio from the origin to every listener — the edge CDN is what makes under-200 ms possible at scale.
- ❌ One database for everything — the tree produced three irreducible shapes; polyglot persistence, joined by IDs.
