# Proximity Service (Yelp nearby places) — Thought Tree (with tool retrieval)

🔙 [Back to Problem Solutions & Thought Trees](./README.md) · [Back to the tool catalog](./tool-catalog.md) · [Back to HLD master](../../README.md)

> **Problem (verbatim, thin)**: "Design a proximity service (Yelp nearby places)."

---

## Contents

1. [Seed — observe, don't abstract](#seed--observe-dont-abstract)
2. [The thought stream (with tool retrieval)](#the-thought-stream-with-tool-retrieval)
   - [Thought 1 — "nearby" is a geometric containment, not a key or term lookup](#thought-1--nearby-is-a-geometric-containment-not-a-key-or-term-lookup)
   - [Thought 2 — reads dwarf writes (the businesses are mostly static)](#thought-2--reads-dwarf-writes-the-businesses-are-mostly-static)
   - [Thought 3 — "nearby" is rarely bare: it is "nearby AND 'ramen', ranked"](#thought-3--nearby-is-rarely-bare-it-is-nearby-and-ramen-ranked)
   - [Thought 4 — static business profile + skewed hot spots → cache at the edge](#thought-4--static-business-profile--skewed-hot-spots--cache-at-the-edge)
   - [Thought 5 — writes are rare but must reach the index → rebuild off the read path](#thought-5--writes-are-rare-but-must-reach-the-index--rebuild-off-the-read-path)
   - [Thought 6 — the same hot cells are queried over and over → cache the result](#thought-6--the-same-hot-cells-are-queried-over-and-over--cache-the-result)
   - [Thought 7 — a circle never aligns to a grid cell → approximate at the index, exact at the service](#thought-7--a-circle-never-aligns-to-a-grid-cell--approximate-at-the-index-exact-at-the-service)
3. [The collapse: tree → diagram](#the-collapse-tree--diagram)
4. [Tool-composition summary](#tool-composition-summary)
5. [Rote traps to avoid](#rote-traps-to-avoid)

---

## Seed — observe, don't abstract

> "Before a single box, what *is* this thing? I open the app at some location, and it hands me every business within a few kilometres — the pizza place two blocks over, the café around the corner — ranked nearest first. So the verb is **nearby**: *give me all businesses within radius R of (lat, lng)*. And notice what that query is over: a set of businesses that is essentially **static** — a shop opens, moves, or edits its hours once in a blue moon, while 'nearby' searches fire continuously, all day, from everywhere. **Read-heavy, write-rare.** So the core of this design is the **spatial index** that answers 'who is near this point' in sub-linear time, and the **read replicas** that let a firehose of those reads scale. The write path is a rounding error — the design must not be built around it."

Two things load-bear: the query is a **geometric containment** (a circle, not a key or a term), and the data is **mostly static** (so reads dominate writes by orders of magnitude).

---

## The thought stream (with tool retrieval)

### Thought 1 — "nearby" is a geometric containment, not a key or term lookup

> "Watch what the query literally is: 'give me every business inside a circle of radius R around (lat, lng)'. That is a *geometric containment* test over two coordinates — not 'find this exact key', not 'match this name'. A normal index orders values on one axis; it cannot answer 'who is inside this circle' without touching every row. So the first thing the design needs is an index that *partitions space*, not values."

**Clarifying question #1 — "Is the query 'which businesses fall inside a radius' (a spatial predicate), or 'match this name/category' (a key/text predicate)?"**

*Observation that birthed it:* the query is "inside this circle", which no value-ordered index (a B-tree on business_id or on name) can prune.

**The fork:**
- **Key/text index** → a B-tree on id or name answers exact/keyword lookups, but "within R km" degenerates to a full scan.
- **Spatial index** → partition 2D space (geohash cells, quadtree nodes, or a PostGIS GiST/R-tree) so a circle overlaps only a few cells and the scan is pruned to a sliver of the data.

🧰 **Retrieve: `spatial index` — geohash / quadtree / PostGIS (GiST/R-tree) [L4]** — a space-partitioning index chosen among alternatives, so a radius query prunes to the cells that overlap the circle instead of scanning every business.

### Thought 2 — reads dwarf writes (the businesses are mostly static)

> "Now look at how the data *moves*. A business is created once, then edits its name or hours maybe once a month — while 'nearby' searches fire all day, every day, from everywhere. This is not a balanced workload; the write path is a rounding error and the read path is everything. So the system must scale *reads* to the ceiling and treat writes as the slow, rare, almost-free path."

**Clarifying question #2 — "Is the workload read-heavy or write-heavy — do businesses change often, or are they mostly static?"**

*Observation that birthed it:* businesses are near-static while searches are continuous, so read and write volumes differ by orders of magnitude.

**The fork:**
- **Symmetric scale** → build reads and writes to the same bar; wasted effort, since writes are trivial anyway.
- **Read-optimized** → one leader accepts the rare writes; a pool of read replicas absorbs the flood of reads.

🧰 **Retrieve: `Read replicas (read-only copies)` [L4]** via **`Single-leader replication` (async) [L4]** — one primary takes the rare business writes, and replicas serve the continuous radius reads, so read capacity scales horizontally while the write path stays a single cheap stream.

### Thought 3 — "nearby" is rarely bare: it is "nearby AND 'ramen', ranked"

> "A user almost never asks for literally everything nearby — they ask for 'ramen near me', 'open now near me', 'highest-rated coffee near me'. So the query is a *conjunction*: a geo filter AND a text/category filter AND a relevance ranking. The spatial index answers only the first half ('who is near'); it is blind to 'ramen' and to rating. That second half is a different query shape entirely — full-text search with a geo filter."

**Clarifying question #3 — "Is 'nearby' a bare radius query, or a radius combined with text/category filters and a relevance ranking?"**

*Observation that birthed it:* real Yelp queries are "nearby + keyword + ranking", which is a search-engine shape, not a pure geo shape.

**The fork:**
- **Bare radius only** → the spatial index alone suffices, but the product cannot answer "ramen near me".
- **Search + geo** → add a search engine that does an inverted-index match *and* a geo_distance filter *and* scoring, in one call.

🧰 **Retrieve: `Elasticsearch` (geo-queries) [L5]** — the concrete deployable; its abstract family is the **`Search engine` [L4]** (inverted index [L2] + scoring). It filters by geo_distance and ranks by relevance/rating in one call, complementing the pure spatial index.

### Thought 4 — static business profile + skewed hot spots → cache at the edge

> "Follow the data that comes back. A business record is mostly *static profile* — name, address, photos, menu, description — identical for every viewer, fetched on every one of those millions of searches. And the requests are geographically skewed: the same downtown core is queried thousands of times an hour, a rural strip once a day. Static + hot is the exact fingerprint of 'cache it at the edge'."

**Clarifying question #4 — "Is the returned business data static (cacheable at the edge), or per-user/dynamic?"**

*Observation that birthed it:* profile bytes are identical for every viewer and the same popular areas are re-requested constantly — the classic CDN workload.

**The fork:**
- **Serve from origin every time** → every search re-fetches the same photos and description from the backend; wasted bandwidth and latency.
- **CDN-cache the static profile** → photos, description, and address live at the edge, keyed by business id; the search returns ids and the client pulls the heavy static bytes from the nearest point of presence.

🧰 **Retrieve: `CDN (content delivery network)` [L5] + `cache-aside` / `pull caching` [L4]** — the static, hot, identical-for-everyone bytes (photos, menu, description) are cached at the edge and served from the nearest PoP, offloading the origin.

### Thought 5 — writes are rare but must reach the index → rebuild off the read path

> "'Mostly static' is not 'never changes'. A business updates its hours, moves, or a new one opens — and when it does, both the spatial index and the search index must reflect it, or 'nearby' returns a ghost. But the index is read-optimized precisely *because* it is written rarely; mutating a live geohash/quadtree in place on every update would make writers and readers fight over the same nodes. So the update must be folded in *off the read path*."

**Clarifying question #5 — "When a business updates, is the spatial/search index mutated in place, or updated asynchronously?"**

*Observation that birthed it:* updates are rare but must eventually reach the read-side index, and touching a live index mid-read tears answers.

**The fork:**
- **Mutate in place** → a reader can observe a half-updated index, and the write load lands on the hot read path.
- **Async re-index** → the write commits to the primary; a background/CDC job updates (or rebuilds) the spatial and search index, decoupled from reads.

🧰 **Retrieve: `index rebuild on business updates` [L4]** — via **`Change Data Capture (CDC)` [L4]** (or a background re-index job): the rare business write propagates to the spatial + search index asynchronously, so the read path is never blocked by a write.

### Thought 6 — the same hot cells are queried over and over → cache the result

> "Look at the read pattern's shape. Queries cluster in space: thousands of users in one neighbourhood all ask 'what's near me' from nearly the same point, producing the *same* list of nearby businesses, recomputed thousands of times. That repeated, identical work is what a cache is for — key the answer by the location (a geohash prefix), and the thousandth query never touches the spatial index."

**Clarifying question #6 — "Do we cache the result for hot locations (keyed by geohash prefix), or re-run every radius query against the index?"**

*Observation that birthed it:* nearby queries are spatially skewed, so the same radius around the same cell is recomputed repeatedly.

**The fork:**
- **Always query the index** → every search pays the full spatial-index descent, even for the thousandth identical request.
- **Cache hot results** → store the business-list for a geohash prefix; hit = return instantly, miss = query and populate.

🧰 **Retrieve: `Redis` [L5] + `cache-aside` [L4]** — an in-memory cache in front of the spatial index, keyed by geohash prefix, that short-circuits the dominant repeated radius queries. (Distinct from the CDN: the CDN caches *profile bytes* per business; Redis caches the *query result* per location.)

### Thought 7 — a circle never aligns to a grid cell → approximate at the index, exact at the service

> "One last look at the geometry. A geohash/quadtree cell is a square; the query is a circle of radius R, and R never lines up with cell boundaries. So the index cannot return the exact answer cheaply — it returns a *superset*: every cell that overlaps the circle, including businesses just outside it. The honest split is: the index *prunes* the space to candidates, and the service computes the exact distance to drop the false positives and sort nearest-first."

**Clarifying question #7 — "Does the index guarantee exact containment, or does it return approximate candidates that the service refines?"**

*Observation that birthed it:* a square cell and a circle of arbitrary radius never coincide, so "exact" is the wrong promise to extract from the index.

**The fork:**
- **Exact at the index** → impossible for arbitrary R without testing every candidate anyway; you would fight the data structure.
- **Approximate at the index, exact at the service** → the index returns the candidate cells (a superset), and the service computes exact distance, trims, and sorts.

🧰 **Retrieve: `approximate index + exact refine` [L4]** — the spatial index prunes space to candidate cells; the service computes exact distance to drop false positives and rank nearest-first. This is why the spatial index is *pruning*, not *answering*, and why a service layer sits in front of it at all.

---

## The collapse: tree → diagram

```mermaid
flowchart LR
    C["Client<br/>(lat, lng, R)"] -->|"nearby / nearby + text"| Q["Query Service"]

    Q -->|"hot cell?"| RC{"Redis<br/>hot-result cache"}
    RC -->|"hit"| C
    RC -->|"miss"| SI["Spatial Index<br/>(geohash / quadtree / PostGIS)"]
    SI -->|"candidate cells → exact distance"| Q

    Q -->|"filter + rank (text/category/geo)"| ES["Elasticsearch<br/>(geo-queries)"]
    SI --> RR[("Read Replicas<br/>(business store)")]
    ES --> RR

    Q -->|"static profile"| CDN["CDN<br/>(static business data)"]
    CDN --> C

    BU["Business update<br/>(rare)"] -->|"write"| P[("Primary / leader")]
    P -->|"CDC → async"| RB["Index Rebuild<br/>(off the read path)"]
    RB --> SI
    RB --> ES
```

Every box exists because a branch required it: the spatial index because the query is a circle over 2D space; the read replicas because reads dwarf writes; Elasticsearch because "nearby" is a keyword + geo + ranking conjunction; the CDN because static profile bytes are identical and hot; the primary + CDC → rebuild because rare writes must reach the index without touching the read path; Redis because the same cells are queried repeatedly; and the Query Service because the index prunes while the service computes exact distance and sorts.

---

## Tool-composition summary

| Fork | Tool retrieved | Level | Why *this* tool |
|---|---|---|---|
| query is a circle containment | `spatial index` (geohash / quadtree / PostGIS) | L4 | partition space so a radius prunes instead of scanning |
| reads dwarf writes | `Read replicas` + `Single-leader` (async) replication | L4 / L4 | scale the read firehose; keep the rare writes on one leader |
| nearby + text/category + rank | `Elasticsearch` geo-queries (`Search engine`) | L5 / L4 | inverted index + geo filter + scoring in one call |
| static, hot profile bytes | `CDN` + `cache-aside` (pull) | L5 / L4 | identical bytes served from the edge |
| rare writes must reach the index | `index rebuild on business updates` (CDC) | L4 | fold updates in off the read path |
| same cell queried repeatedly | `Redis` + `cache-aside` | L5 / L4 | short-circuit the dominant repeated radius queries |
| circle vs square cell | `approximate index + exact refine` | L4 | index prunes to a superset; the service computes exact distance |

---

## Rote traps to avoid

- ❌ Opening with "we'll use a quadtree + Redis + Elasticsearch" before observing that the query is a *geometric containment* over a mostly-static set.
- ❌ Building a write path as if businesses change often — the write path is a rounding error; the design lives on the read replicas + index, not the writer.
- ❌ Treating "nearby" as a pure geo query — real queries are "ramen near me", which needs a search engine, not just a spatial index.
- ❌ Caching dynamic fields ("open now", live rating) in the CDN — only static, identical-for-everyone profile bytes belong at the edge.
- ❌ Mutating the live geohash/quadtree in place on every business update — re-index off the read path so a read never sees a half-updated index.
- ❌ Assuming the spatial index returns the exact circle — it returns a candidate superset; the exact distance is computed in the service.
