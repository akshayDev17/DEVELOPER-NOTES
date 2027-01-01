# Google Maps (route planning) — Thought Tree (with HLD-tool retrieval)

🔙 [Back to Problem Solutions & Thought Trees](./README.md) · [Back to HLD master](../../README.md)

> **Problem (verbatim, thin)**: "Design Google Maps / route planning."

---

## Contents

1. [Seed — observe, don't abstract](#seed--observe-dont-abstract)
2. [The thought stream (with tool retrieval)](#the-thought-stream-with-tool-retrieval)
   - [Thought 1 — "a route is a path through a graph" → the road network is a graph](#thought-1--a-route-is-a-path-through-a-graph--the-road-network-is-a-graph)
   - [Thought 2 — the graph is planet-sized → partition it into tiles](#thought-2--the-graph-is-planet-sized--partition-it-into-tiles)
   - [Thought 3 — you can't run Dijkstra on every request → precompute shortcuts](#thought-3--you-cant-run-dijkstra-on-every-request--precompute-shortcuts)
   - [Thought 4 — "best route" depends on live traffic → re-weight the edges](#thought-4--best-route-depends-on-live-traffic--re-weight-the-edges)
   - [Thought 5 — the ETA must track the live weights → recompute it](#thought-5--the-eta-must-track-the-live-weights--recompute-it)
   - [Thought 6 — turn-by-turn means the server re-reaches out → a persistent channel](#thought-6--turn-by-turn-means-the-server-re-reaches-out--a-persistent-channel)
   - [Thought 7 — drawing the map is read-heavy and cacheable → serve tiles from a CDN](#thought-7--drawing-the-map-is-read-heavy-and-cacheable--serve-tiles-from-a-cdn)
   - [Thought 8 — "from where to where" starts as text → geocode it](#thought-8--from-where-to-where-starts-as-text--geocode-it)
3. [The collapse: tree → diagram](#the-collapse-tree--diagram)
4. [Tool-composition summary](#tool-composition-summary)
5. [Rote traps to avoid](#rote-traps-to-avoid)

---

## Seed — observe, don't abstract

> "Before a single box, what *is* this thing? I type an origin and a destination, and Google Maps hands back a path through streets and an arrival time — so 'route planning' is really **shortest path on a planet-sized road graph, re-ranked by live traffic**: the graph is far too big to run Dijkstra on every request, so it is partitioned into **tiles** and preprocessed with **shortcuts**, while a **live traffic stream** keeps re-weighting the edges and 'shortest' really means 'fastest *right now*'."

Three things in that seed are load-bearing: **the graph is the data**, **it is too big to search per request**, and **live traffic keeps re-weighting it**.

---

## The thought stream (with tool retrieval)

### Thought 1 — "a route is a path through a graph" → the road network is a graph

> "What is a route, physically? Intersections joined by road segments, each segment with a length and a speed. That is a **weighted graph**: intersections are nodes, roads are edges, and the edge weight is the cost of traversing it. 'Find the best route' is therefore a shortest-path query over that graph — so the road network *is* the data, and it is a graph, not a list of places."

**Clarifying question #1 — "What is the core data structure — a graph of roads, or a flat catalog of places?"**

*Observation that birthed it:* a route is a path through connected segments, and "best" means "lowest total edge cost" — pathfinding is a graph operation.

**The fork:**
- **Flat catalog** → you can look up a road but never compute a path through many roads. Broken for routing.
- **Graph (nodes + edges + weights)** → store the road network as a graph; route planning becomes a shortest-path traversal over it.

🧰 **Retrieve: Graph database [L4] + index-free adjacency [L2]** — nodes/edges/properties with edges stored beside nodes, so a hop costs O(degree) independent of graph size. (The catalog itself names *routing* as a graph use-case.)

### Thought 2 — the graph is planet-sized → partition it into tiles

> "Now follow the data (rule 3): hundreds of millions of roads, billions of edges. No single machine holds that in memory — and a query from A to B only ever touches the roads *near* A and B. So the graph must be cut into geographic **tiles**, each a self-contained subgraph, with the few roads that cross tile borders stitched at the seam. A route crossing many tiles hops tile-to-tile."

**Clarifying question #2 — "Do we hold the whole graph on one machine, or partition it?"**

*Observation that birthed it:* the graph is planet-sized yet queries are *local* (spatial locality) — the same tension that forces any large dataset to shard.

**The fork:**
- **One machine** → runs out of memory, and every query scans a planet.
- **Partition into tiles** → spatial sharding; a query touches only the tiles along its corridor. This is the **database**/**scalability** branch, with tiles as the spatial shard key.

🧰 **Retrieve: Sharding (horizontal partitioning) [L4] (spatial → Range-based partitioning [L4])** — split the road graph into contiguous geographic tiles; each tile lives on a shard, and cross-tile edges are the only inter-shard links.

### Thought 3 — you can't run Dijkstra on every request → precompute shortcuts

> "Even *within* a tile, running a shortest-path search from scratch per request is too slow at this request rate — and the road graph is mostly **static** (streets change rarely). So do the expensive work once, offline, and make the *query* cheap: precompute **shortcut edges** that skip long chains of intersections, so a live query needs far fewer hops to answer."

**Clarifying question #3 — "Do we search the raw graph on every request, or precompute a routing structure?"**

*Observation that birthed it:* the graph changes slowly but is queried constantly, so the compute is spent in the wrong place unless you front-load it.

**The fork:**
- **Search per request** → accurate but too slow at planet scale.
- **Precompute (offline) + fast query** → build a shortcut-augmented graph once; each query is a cheap traversal over it.

🧰 **Retrieve: BFS/DFS traversal [L3]** — the deterministic graph-search procedure, specialized here as **contraction hierarchies**: an offline pass "contracts" unimportant nodes and inserts precomputed shortest-path shortcuts, so the online query is a much shallower search.

### Thought 4 — "best route" depends on live traffic → re-weight the edges

> "But 'fastest' is not 'shortest'. A freeway is fastest at midnight and a parking lot at 8 am. So the edge weights are not static numbers — they are a **function of current traffic**, and traffic is reported continuously by the phones already on the road. That is a **stream** of telemetry flowing in every second, and the routing graph must be re-weighted by it."

**Clarifying question #4 — "Is the graph static, or does it change with live traffic?"**

*Observation that birthed it:* a static graph gives a shortest path, but users want the *fastest* path, and traffic is live, continuous, high-volume data.

**The fork:**
- **Static weights** → routes are wrong the moment rush hour hits.
- **Live re-weighting** → a continuous telemetry stream updates edge weights, so "best" is re-ranked by current road state. This is the **asynchronous**/**scalability** branch.

🧰 **Retrieve: Apache Kafka [L5]** (with **Event log / message queue (Kafka + consumer) [L4]**) — ingest the phone-telemetry stream as an append-only log; consumers re-weight graph edges from it.

### Thought 5 — the ETA must track the live weights → recompute it

> "The user sees an ETA, and it changes while they plan. The ETA is not a stored fact — it is a **derived value**: the sum of the (re-weighted) edge costs along the chosen route. When traffic re-weights an edge, the stored ETA is now wrong and must be recomputed; when a faster path opens, the route itself must be re-ranked too."

**Clarifying question #5 — "Is the ETA computed once, or recomputed as traffic changes?"**

*Observation that birthed it:* the ETA is a read-side projection over live edge weights — so it is only as fresh as the weights it was derived from.

**The fork:**
- **Compute once, freeze** → the ETA is stale within minutes of planning.
- **Recompute on re-weight** → a traffic update invalidates the derived ETA (and the route), and it is recomputed from the new weights.

🧰 **Retrieve: Materialized view / read projection [L2] + invalidation [L4]** — the ETA is a read projection over the weighted graph; a re-weight invalidates it and the next read recomputes it. (The same "a derived value must be refreshed" shape as cache invalidation.)

### Thought 6 — turn-by-turn means the server re-reaches out → a persistent channel

> "Once I start driving, the map *follows* me: it reroutes when I miss a turn, without me asking. Same tell as a chat message arriving unrequested — the client did not ask, so the server must hold a line open and **push** a reroute the moment my position leaves the planned path."

**Clarifying question #6 — "Is navigation one-shot, or does the client keep receiving updates while driving?"**

*Observation that birthed it:* "receive without asking" is the same verb that forced the messaging app's persistent connection.

**The fork:**
- **One-shot** → the client gets a static route and goes silent; a missed turn is never corrected.
- **Persistent + push** → the client streams its position, the server pushes reroutes. This is the **networking** branch.

🧰 **Retrieve: WebSocket [L3] + push [L4]** — a persistent connection so the server can push a reroute the instant the driver deviates.

### Thought 7 — drawing the map is read-heavy and cacheable → serve tiles from a CDN

> "The route is only a few pixels. The *map* under it — the streets, the labels, the terrain — is the same for every user looking at the same place. So the map is not computed per request; it is **pre-rendered** into fixed tiles at each zoom level, and the same tile is served to millions of users. That is the classic read-heavy, write-once, cacheable shape."

**Clarifying question #7 — "Is the map rendered per request, or served as pre-rendered tiles?"**

*Observation that birthed it:* the map is shared, immutable-per-version, and read vastly more than written — exactly what an edge cache exists for.

**The fork:**
- **Render per request** → duplicates a planet of work for every user.
- **Pre-rendered tiles + CDN** → render each zoom-level tile once, serve from the edge. This is the **networking**/**scalability** branch.

🧰 **Retrieve: CDN [L5] + pull (on-demand) caching [L4]** — pre-rendered map tiles served from the edge; the client fetches tiles on pan/zoom, and the CDN caches them near the user.

### Thought 8 — "from where to where" starts as text → geocode it

> "Routing cannot begin until '1600 Amphitheatre Pkwy' becomes a coordinate. Addresses are messy, near-duplicate strings that many people type many times and nobody changes — so address → coordinate is a read-heavy, write-few **lookup over a normalized index**, not a computation."

**Clarifying question #8 — "How is an address resolved to a coordinate before routing?"**

*Observation that birthed it:* the entry point of route planning is a text → coordinate resolution, a lookup-shaped problem distinct from pathfinding.

**The fork:**
- **Resolve naively** → misspellings and variants ("Pkwy" vs "Parkway") break every lookup.
- **Normalized index** → tokenize and normalize the address, index it once, and serve lookups from the index.

🧰 **Retrieve: Search engine [L4] + Inverted index [L2]** — a normalized address → posting-list index that turns a typed address into a coordinate in sub-linear time.

---

## The collapse: tree → diagram

```mermaid
flowchart LR
    C["Client"] -->|"address text"| GEO["Geocoding<br/>normalized-address index"]
    GEO -->|"origin / destination coords"| RT["Routing Service"]
    RT -->|"cheap shortest-path query"| CH["Contraction Hierarchy<br/>precomputed shortcuts"]
    CH -->|"reads"| TG[("Tiled Road Graph<br/>spatially sharded")]
    TR["Traffic Telemetry Stream<br/>Apache Kafka"] -->|"re-weight edges"| TG
    TR -->|"invalidate + recompute"| ETA["ETA / re-rank"]
    ETA --> RT
    RT -->|"route + ETA"| C
    RT -->|"position stream"| NAV["Navigation<br/>WebSocket push"]
    NAV -->|"reroute on deviation"| C
    TG -->|"pre-rendered tiles"| CDN["Tile CDN"]
    CDN -->|"serve map"| C
```

Every box exists because a thought required it: the graph because a route is a path; the tiles because the graph is planet-sized; the contraction hierarchy because you can't search per request; the traffic stream because "best" is re-ranked live; the ETA projection because arrival time is derived, not stored; the CDN because the map is read-heavy and shared; the geocoder because routing starts from text.

---

## Tool-composition summary

| Fork | Tool retrieved | Level | Why *this* tool |
|---|---|---|---|
| a route is a path | **Graph database** (+ index-free adjacency) | L4 / L2 | nodes/edges with edge weights; pathfinding is a graph traversal |
| graph is planet-sized | **Sharding (horizontal partitioning)** (spatial → range) | L4 | cut the graph into geographic tiles; local queries touch few tiles |
| can't search per request | **BFS/DFS traversal** → contraction hierarchies | L3 | precompute shortest-path shortcuts so the query is shallow |
| "best" depends on traffic | **Apache Kafka** (event log / message queue) | L5 / L4 | a live telemetry stream re-weights edges continuously |
| ETA must track live weights | **Materialized view / read projection** + invalidation | L2 / L4 | ETA is a derived value, recomputed when weights change |
| server re-reaches out | **WebSocket** + push | L3 / L4 | persistent channel to push reroutes while driving |
| map is read-heavy & shared | **CDN** + pull caching | L5 / L4 | pre-rendered tiles served from the edge |
| address → coordinate | **Search engine** + inverted index | L4 / L2 | normalized-address lookup before routing |

---

## Rote traps to avoid

- ❌ Opening with "we'll use a graph database + CDN" before observing that route planning is *shortest path on a planet-sized graph re-ranked live*.
- ❌ Reciting "Dijkstra / A\* per request" as if a planet-sized graph were searchable at request time — the whole point is to *precompute* (contraction hierarchies) so the query is cheap.
- ❌ Treating the road graph as static — "fastest" is a function of live traffic, so the edge weights are a stream-driven, mutable thing.
- ❌ "Shard by user ID" or some arbitrary key — the road graph partitions by *geography* (tiles), because queries are spatially local.
- ❌ Storing the ETA as a fact instead of a derived value — it is a projection over live weights, and must be recomputed, not looked up.
- ❌ Rendering the map per request — the map is shared and immutable-per-version; it is pre-rendered tiles on a CDN, not a computation.
