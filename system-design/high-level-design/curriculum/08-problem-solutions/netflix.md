# Netflix (video processing & delivery) — Thought Tree (with HLD-tool retrieval)

🔙 [Back to Problem Solutions & Thought Trees](./README.md) · [Back to HLD master](../../README.md)

> **Problem (verbatim, thin)**: "Design Netflix video processing and delivery."

---

## Contents

1. [Seed — observe, don't abstract](#seed--observe-dont-abstract)
2. [The thought stream (with tool retrieval)](#the-thought-stream-with-tool-retrieval)
   - [Thought 1 — "play" reads a file nobody writes → VOD, not live](#thought-1--play-reads-a-file-nobody-writes--vod-not-live)
   - [Thought 2 — one file cannot fit every screen → a ladder of renditions](#thought-2--one-file-cannot-fit-every-screen--a-ladder-of-renditions)
   - [Thought 3 — a movie is a huge blob, not a record → object store](#thought-3--a-movie-is-a-huge-blob-not-a-record--object-store)
   - [Thought 4 — encoding one film is slow → chunk it and fan out](#thought-4--encoding-one-film-is-slow--chunk-it-and-fan-out)
   - [Thought 5 — "closest" beats "central" → CDN at the edge](#thought-5--closest-beats-central--cdn-at-the-edge)
   - [Thought 6 — peak demand would crush the origin → pre-position ahead of time](#thought-6--peak-demand-would-crush-the-origin--pre-position-ahead-of-time)
   - [Thought 7 — "closest" means inside the viewer's ISP → embed the cache there](#thought-7--closest-means-inside-the-viewers-isp--embed-the-cache-there)
   - [Thought 8 — the long tail will miss the edge → tier the caches and shield the origin](#thought-8--the-long-tail-will-miss-the-edge--tier-the-caches-and-shield-the-origin)
3. [The collapse: tree → diagram](#the-collapse-tree--diagram)
4. [Tool-composition summary](#tool-composition-summary)
5. [Rote traps to avoid](#rote-traps-to-avoid)

---

## Seed — observe, don't abstract

> "A subscriber taps play on a movie that already exists as a finished file, and it starts instantly and plays smoothly even on a weak connection — so the challenge is not live broadcast but **video-on-demand at planetary scale**, which collapses to three moves: **encode the file once into many bitrates, place the bytes close to viewers ahead of demand, and serve each viewer from the nearest cache**."

Two things to hold: the movie is **written once and read millions of times** (so it is read-heavy, hence massively cacheable), and the bytes are **pre-positioned at the edge ahead of demand** (so a peak never has to reach the origin).

---

## The thought stream (with tool retrieval)

### Thought 1 — "play" reads a file nobody writes → VOD, not live

> "Look at the verb 'play'. The viewer *reads* a movie that already exists; nobody is writing to it while it plays. A live broadcast is the opposite — the content is being *created* as it streams, one write, one real-time transcode, low reuse. A movie is a **finished artifact read by millions**, which makes this problem read-heavy — and read-heavy is exactly what caches are for."

**Clarifying question #1 — "Is this live broadcast, or video-on-demand?"**

*Observation that birthed it:* "play" is a read of a pre-existing file, never a write — live and VOD diverge the moment you look at the verb.

**The fork:**
- **Live** → ingest and transcode in real time, tight latency budget, little reuse — a different architecture entirely.
- **VOD** → encode once ahead of time, then serve the same bytes to millions — read-heavy, and therefore cacheable at web scale.

🧰 **Retrieve: cache [L4]** — the read-heavy observation licenses caching as the central lever; its naive form is **pull (on-demand) caching [L4]** (fetch from origin on a miss). Everything downstream is "put a cache between the viewer and the file."

### Thought 2 — one file cannot fit every screen → a ladder of renditions

> "A phone on a flaky 500 Kbps connection and a living-room TV on gigabit fiber cannot both play the *same* file — one file is either too heavy for the phone or too ugly for the TV. So the movie must exist in **many versions** (a ladder of bitrates and resolutions), and the player picks the rung that fits its screen and pipe."

**Clarifying question #2 — "Is the encoding ladder fixed for every title, or chosen per title?"**

*Observation that birthed it:* one file fits nobody, so the content must be a *set* of renditions.

**The fork:**
- **One fixed ladder** → every title gets the same set of bitrates; simple, but a grainy action film and a clean cartoon waste bitrate very differently.
- **Per-title ladder** → each title is analyzed and encoded at its *own* optimal ladder of bitrates and resolutions, so quality-per-bit is maximized for that specific content.

🧰 **Retrieve: per-title bitrate ladder [L4]** — a strategy/pattern chosen among alternatives (fixed ladder vs per-title ladder), the textbook L4 shape: *which approach do I pick?* The answer — encode each title at its own optimal ladder — is a choice, not a fact.

### Thought 3 — a movie is a huge blob, not a record → object store

> "Follow the data. A two-hour film encoded into a ladder of renditions is gigabytes of immutable bytes — not a small record to index and query. It is written once, read millions of times, and never updated in place. That is the exact shape of a **blob/object store**: put the bytes once under a key, then read them back by that key forever."

**Clarifying question #3 — "Where do the encoded renditions live?"**

*Observation that birthed it:* encoded content is huge, immutable, write-once/read-many — not a relational row and not a cache entry.

**The fork:**
- **Relational/document store** → the wrong shape; you would pay to index and transact over bytes you only ever read whole.
- **Object/blob store** → the bytes live behind a key; cheap, durable, and built for exactly this read pattern.

🧰 **Retrieve: object store (blob storage) [L4]** — the storage strategy for immutable write-once/read-many blobs; deployed as **S3 [L5]** (the concrete product), the same L4-strategy → L5-system split as *Key-Value store [L4] → Redis [L5]*.

### Thought 4 — encoding one film is slow → chunk it and fan out

> "A 4K film is not one atomic job; encoding it end-to-end is hours of CPU. But a video is naturally a sequence of chunks (segments, groups of pictures) that can be encoded *independently* and stitched back in order. So 'encode' decomposes into many small jobs, and a fleet of workers drains them in parallel."

**Clarifying question #4 — "Encode the film as one monolithic job, or chunk it and fan out to parallel workers?"**

*Observation that birthed it:* encoding is embarrassingly parallel if you split the file — the pipeline is a work-distribution problem, not one long task.

**The fork:**
- **Monolithic** → one worker, wall-clock hours, a single point of failure.
- **Chunked + parallel** → split into chunks, enqueue each, drain with a fleet of workers; a failure retries *a chunk*, not the whole film.

🧰 **Retrieve: Message broker [L5] (e.g. AWS SQS [L5]) + fan-out (pub/sub) [L4] + horizontal scaling (scale out) [L4]** — chunks are jobs on a queue; the worker fleet scales out so throughput is bounded by fleet size, not one CPU.

### Thought 5 — "closest" beats "central" → CDN at the edge

> "A viewer in Mumbai should not pull bytes from a datacenter in Virginia. Latency, throughput, and the origin's own health all say the same thing: the bytes must live **close to the viewer**. So the delivery path is a CDN — caches spread across the planet, so the common case is served from the nearest one, never from the origin."

**Clarifying question #5 — "Serve from a central origin, or from a distributed edge (CDN)?"**

*Observation that birthed it:* "deliver" is dominated by *distance* — the further the bytes travel, the worse the experience and the cost.

**The fork:**
- **Central origin** → one location serves the world; latency and bandwidth collapse at peak.
- **CDN** → caches at many edge locations; each viewer is served from the lowest-latency node, and the origin only ever sees misses.

🧰 **Retrieve: CDN [L5]** — the deployable system for serving from many nearby locations; its building block is the **point of presence (PoP / edge location) [L5]**.

### Thought 6 — peak demand would crush the origin → pre-position ahead of time

> "The whole planet watches the same handful of new releases the weekend they drop. If the CDN had to fetch from the origin for the *first* viewer (cache-on-miss), that weekend would be a stampede on the origin. So the hot titles must be **pushed to the edge before demand arrives**, not pulled on the first miss."

**Clarifying question #6 — "Fill the edge caches on first miss (pull), or pre-position hot titles ahead of demand (push)?"**

*Observation that birthed it:* demand is spiky and predictable (new releases); the origin is the bottleneck, so the bytes must already be at the edge *before* the spike.

**The fork:**
- **Pull (on-demand)** → the first viewer in each region misses and hits the origin; peak becomes an origin stampede.
- **Push / pre-position** → hot titles are placed at the edge ahead of time; peak is served entirely from caches.

🧰 **Retrieve: push / predeployment [L4] + pre-warming [L4]** — pre-populate the CDN with the titles that will be hot, before the viewers arrive.

### Thought 7 — "closest" means inside the viewer's ISP → embed the cache there

> "Even a regional CDN datacenter may sit several network hops away, and the last mile is the most contended part of the path. The truly closest place is *inside the viewer's own ISP* — a box sitting in the ISP's network that serves the video one hop away. So the edge is not just big datacenters; it is also thousands of **appliances embedded in ISPs**, and each viewer is routed to the nearest one by name resolution."

**Clarifying question #7 — "Where does 'edge' actually sit — big datacenters, or appliances embedded inside ISPs?"**

*Observation that birthed it:* the last mile is the bottleneck, so "close" must mean *inside the ISP's network*, not merely *same region*.

**The fork:**
- **Datacenter POPs only** → still several contended hops from the viewer.
- **Embedded appliances (Open Connect at ISPs)** → the cache sits inside the ISP, one hop away; the origin is touched almost never.

🧰 **Retrieve: point of presence (PoP / edge location) [L5] (an embedded CDN appliance) + Geo-DNS (geolocation routing) [L4] / Anycast [L4]** — the appliance is a PoP deployed inside the ISP; DNS/Anycast routes each viewer to the nearest one.

### Thought 8 — the long tail will miss the edge → tier the caches and shield the origin

> "Not everything is a new release. The long tail — years of back-catalog — cannot all be pre-positioned everywhere, so some viewers will miss the local cache. That miss should not fall straight on the origin; it should fall on a *bigger* cache one tier up, so the origin sees at most a trickle."

**Clarifying question #8 — "When the local cache misses, who answers — the origin directly, or a mid-tier cache?"**

*Observation that birthed it:* a global catalog cannot all fit in every local cache, so misses are inevitable and must be absorbed before the origin.

**The fork:**
- **Straight to origin** → every long-tail miss is an origin hit; the origin becomes the bottleneck for the long tail.
- **Tiered caches** → a local miss goes to a regional/mid-tier cache (a far bigger catalog), and only the rare miss above that reaches the origin.

🧰 **Retrieve: regional edge caches (tiering) [L4] + Origin Shield [L5] / Tiered Cache [L5]** — a hierarchy of caches that concentrates origin traffic into a trickle.

---

## The collapse: tree → diagram

```mermaid
flowchart LR
    SRC[("Master file<br/>(source mezzanine)")] -->|"split into chunks"| Q["Encoding queue<br/>(Message broker)"]
    Q -->|"fan out"| W["Encoding workers<br/>(chunked, parallel)"]
    W -->|"per-title ladder → N renditions"| OBJ[("Object store (S3)<br/>(encoded renditions)")]
    OBJ -->|"push / pre-position hot titles"| EDGE["CDN edge — Open Connect<br/>appliances at ISPs"]
    OBJ -->|"long-tail miss"| TIER["Regional edge caches<br/>/ Origin Shield"]
    TIER -->|"fill"| EDGE
    DNS["DNS / Anycast"] -->|"route to nearest edge"| EDGE
    EDGE -->|"serve closest rendition"| VIEWER["Viewer"]
```

Every box here exists because a branch required it: the object store because encoded content is an immutable blob (Thought 3); the queue + worker fleet because encoding decomposes into chunks (Thought 4); the CDN edge because "closest beats central" (Thought 5); the embedded appliances because the last mile is the bottleneck (Thought 7); the pre-positioning arrow because peak must never reach the origin (Thought 6); the mid-tier because the long tail cannot all be pre-positioned (Thought 8); and DNS/Anycast because "closest" still has to be *found* (Thought 7).

---

## Tool-composition summary

| Fork | Tool retrieved | Level | Why *this* tool |
|---|---|---|---|
| live vs VOD | **cache** (naive: pull caching) | L4 | read-heavy ⇒ cacheable at web scale |
| one file vs many renditions | **per-title bitrate ladder** | L4 | a strategy chosen among alternatives (fixed vs per-title) |
| where do the bytes live | **object store** → S3 | L4 / L5 | immutable write-once/read-many blobs |
| encode speed | **Message broker / SQS** + fan-out + horizontal scaling | L5 / L4 | chunks as jobs drained by a scaled-out worker fleet |
| central vs edge delivery | **CDN** | L5 | serve from the lowest-latency location |
| peak crushes origin | **push / predeployment** + pre-warming | L4 | pre-position hot titles ahead of demand |
| how close is "close" | **point of presence** (embedded appliance) + Geo-DNS / Anycast | L5 / L4 | cache inside the ISP, routed by name resolution |
| long-tail misses | **regional edge caches (tiering)** + Origin Shield / Tiered Cache | L4 / L5 | absorb misses one tier up so the origin sees a trickle |

---

## Rote traps to avoid

- ❌ Opening with "we'll use CDN + S3 + Kafka" before observing that a movie is *read-heavy VOD*, not live — "play" is a read, which is what makes caching the whole answer.
- ❌ Treating Netflix as live streaming — a movie is a finished file encoded *once*, so the origin is never on a live-write path.
- ❌ "One CDN with pull caching" and stopping there — peak demand means you *pre-position*, you don't wait for the first viewer to miss.
- ❌ A fixed bitrate ladder for every title — a grainy action film and a clean cartoon need *different* ladders (per-title).
- ❌ Encoding a two-hour film as one monolithic job — it is chunked and fanned out to parallel workers.
- ❌ "Edge = big datacenters" — the last mile is the bottleneck, so the edge is *embedded inside the ISP* (Open Connect appliances).
- ❌ Forgetting the long tail — a local miss must hit a mid-tier cache, not the origin directly.
