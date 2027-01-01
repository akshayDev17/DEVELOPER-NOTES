# Spatial Indexing (Geohash, Quadtree, R-tree, H3, S2)

**Status:** 🟡 written, not verified (see the [Verification note](#verification-note))

> **Module question:** How do you find what is *near* a point without looking at everything?
> **Cross-cutting threads:** Failure modes · Tradeoff ledger
> **Domain spine:** food delivery: couriers who move, restaurants that do not. Traffic numbers are our own assumptions.

🔙 [Back to Phase 2](../README.md)

---

## Contents

1. [Opening scene](#opening-scene--the-nearest-courier)
2. [Why a normal index struggles](#1-why-a-normal-index-struggles)
3. [The core move: cells](#2-the-core-move-cells)
4. [Geohash](#3-geohash)
5. [Radius search](#4-radius-search-cells-first-distance-second)
6. [Quadtree](#5-quadtree)
7. [R-tree](#6-r-tree)
8. [H3 and S2](#7-h3-and-s2-cells-on-a-sphere)
9. [Choosing](#8-choosing)
10. [Moving points](#9-moving-points)
11. [Partitioning by location](#10-partitioning-by-location)
12. [Failure modes](#failure-modes)
13. [Worked example](#worked-example-assign-a-courier)
14. [Design exercise](#design-exercise)

---

## Opening scene — the nearest courier

- An order arrives. Dispatch needs a courier near the restaurant.
- The first version:
  - reads **every** courier
  - computes each distance
  - sorts
- It works with 50 couriers.
- With 100,000 couriers, every order costs 100,000 distance calculations.

> **Failure mode (the module in one line):** treating "near me" as a filter on two columns, not as a question about space.

---

## 1. Why a normal index struggles

- **A B+tree sorts keys along one line.**
  - Great for: equality, ranges, prefixes.
- **A location has two dimensions:** latitude and longitude.
- **Attempt: composite index `(lat, lng)`**
  - Entries are sorted by `lat` first, then `lng` within equal `lat`.
  - The query is a range on both.
  - The leading range limits the scan (`postgres-multicolumn`):
    - the index walks a whole **latitude band**, all the way round the Earth
    - `lng` is only checked entry by entry
  - PostgreSQL can sometimes "skip scan", mainly when the leading column has few distinct values (`postgres-multicolumn`).
    - Raw latitudes have many.
- **Attempt: two separate indexes**
  - Each returns a long strip.
  - The database must intersect two large sets.
- **Hash indexes** answer only equality. Useless for "near".
- **The literature's view:** classical one-dimensional index structures are "not appropriate to multi-dimensional spatial searching" (`guttman1984rtrees`).
- **So there are two ways out**

  ```mermaid
  flowchart TD
      Q["index 2D data"] --> A["turn 2D into 1D<br/>then use an ordinary B-tree"]
      Q --> B["build a tree<br/>that is 2D itself"]
      A --> A1["geohash · S2 · H3"]
      B --> B1["quadtree · R-tree"]
  ```

---

## 2. The core move: cells

- **Cell:** a small patch of the map with an ID.
- **Index by cell ID.**
- **Query** = "which cells does my circle touch?" → read only those.
- **Cell size is the main dial**

| Cells | Good | Bad |
| :-- | :-- | :-- |
| large | few to read | many useless points in each |
| small | few useless points | many cells to read |

---

## 3. Geohash

- **What it is:** a short string that names a rectangle on the map.
- **How it is built**
  - Start with all longitudes `[-180, 180]` and all latitudes `[-90, 90]`.
  - Halve the longitude range.
    - Point in the upper half → bit `1`, else `0`.
  - Halve the latitude range the same way.
  - Keep alternating.
  - Every 5 bits → one character from a 32-letter alphabet.
- **The prefix property**
  - A longer string = a smaller rectangle **inside** the shorter one.
  - Bengaluru point `12.9756, 77.6050`:
    - `tdr1` ⊃ `tdr1v` ⊃ `tdr1vf` ⊃ `tdr1vfn`
  - So "everything in this cell" = one **prefix range** on a B-tree.
- **Cell sizes at the equator** (`elastic-geohash`)

| Length | Width × height |
| :-: | :-- |
| 1 | 5,009 km × 4,993 km |
| 2 | 1,252 km × 624 km |
| 3 | 157 km × 156 km |
| 4 | 39 km × 20 km |
| 5 | 4.9 km × 4.9 km |
| 6 | 1.2 km × 609 m |
| 7 | 153 m × 152 m |

- **Away from the equator**, cells get narrower in km (lines of longitude converge).
- **The cell-edge problem**
  - Near points can have very different hashes.
  - Two points **14 m apart**, either side of Greenwich:
    - `gcpuzz`
    - `u10hbp`
    - not even the first character matches
  - The rule only works one way:
    - shared prefix → same cell, so close
    - close → shared prefix ❌
- **The fix:** search the point's cell **and its 8 neighbours**.

  ```mermaid
  flowchart TB
      subgraph block["3 × 3 block"]
          direction TB
          r1["NW | N | NE"]
          r2["W | me | E"]
          r3["SW | S | SE"]
      end
  ```

> **Tradeoff (the ledger entry):** geohash reuses the B-tree you already have; you pay with rectangular cells, edge cases and reading more area than the circle.

---

## 4. Radius search: cells first, distance second

- **Step 1: pick the length.**
  - Take the **longest** geohash whose cell is at least `R` wide **and** high.
  - Then the 3 × 3 block must contain the whole circle:
    - you are somewhere in the middle cell
    - every side of it is at least one `R` of neighbour away
- **Step 2: read 9 prefix ranges.**
- **Step 3: compute the exact distance** and drop the rest.
  - The cells return a **superset**, never the answer.
- **Measured** by [the geohash demo](code/geohash/main.go): 100,000 random couriers in a 0.4° × 0.4° box, `R` = 1 km

| Quantity | Value |
| :-- | :-- |
| length chosen | 5 (length 6 is only 609 m high) |
| entries read | 10,865 |
| entries within 1 km | 152 |
| full scan finds | 152 |

- **Read the numbers**
  - ✅ 9× less work than a full scan, same answer.
  - ❌ Still reads about 70 entries per hit: 9 cells of 4.9 km is far bigger than a 1 km circle.
  - **Tighter option:** compute exactly which smaller cells the circle touches; read more ranges, fewer entries.
- **"Nearest k"** instead of "within R":
  - start with a small block
  - fewer than `k` hits → widen (one character shorter)
  - stop only when the block is guaranteed to cover the k-th distance

---

## 5. Quadtree

- **What it is:** a tree where each square splits into **4** children (`finkel1974quadtrees`).
- **Rule (the version used here):** a square splits only when it holds more than `capacity` points.
- **So depth follows density.**

  ```mermaid
  flowchart TD
      root["city square"] --> a["NW: 12 points<br/>leaf"]
      root --> b["NE: 40 points<br/>leaf"]
      root --> c["SW: 9 points<br/>leaf"]
      root --> d["SE: busy centre<br/>split again"]
      d --> d1["..."]
  ```

- **Search:** walk down; skip every square the circle does not touch.
- **Measured** by [the quadtree demo](code/quadtree/main.go): 90,000 points in a 4 km centre, 10,000 over 64 km, capacity 64

| 1 km search | Leaf depth | Points read | Points found |
| :-- | :-: | --: | --: |
| dense centre | 10 | 19,119 | 17,820 |
| outskirts | 4 | 165 | 5 |

- **Geohash vs quadtree**

| | Geohash | Quadtree |
| :-- | :-- | :-- |
| cell size | fixed per length | adapts to density |
| lives in | any sorted index or database | usually an in-memory structure you write |
| update | change one key | may split or merge nodes |
| best for | simple, stored, sharded | very uneven density |

---

## 6. R-tree

- **What it is:** a height-balanced tree of **bounding rectangles** (`guttman1984rtrees`).
  - A leaf entry: a rectangle around one object.
  - A parent: a rectangle around all its children.
- **Search:** descend into every child whose rectangle overlaps the query.
- **Why it exists:** objects with **size**: roads, delivery zones, city boundaries (`guttman1984rtrees`).
- **Catch:** sibling rectangles can overlap, so one search may follow several branches.
- **Two-pass query**
  - index pass: compare bounding boxes (`postgis-indexing`)
  - exact pass: test the real shape (`postgis-indexing`)
  - Example: is this address inside the delivery zone polygon?
- **Where you meet it**
  - PostGIS spatial indexes are R-trees (`postgis-indexing`).
  - PostgreSQL builds them on **GiST**, a balanced tree template that can express B-trees, R-trees and more (`postgres-gist`).

---

## 7. H3 and S2: cells on a sphere

- **Problem with lat/lng rectangles:** their real size and shape change with latitude.
- **S2** (`s2-cells`)
  - Projects the 6 faces of a **cube** onto the sphere.
  - Each cell splits into **4**.
  - Levels 0 to 30; the smallest cells are about 1 cm across.
  - Numbers cells along a **Hilbert curve**, a single line that winds through the square.
    - Result: 2D cells become 1D integer keys.
- **H3** (`h3-overview`)
  - Hexagons on an **icosahedron** (a 20-faced solid).
  - Each step finer divides a cell's area by about 7.
  - Resolutions 0 to 15; the finest is under 1 m².
  - Every resolution has exactly **12 pentagons**; they cannot be avoided.
- **Why hexagons** (`h3-aggregation`)
  - All 6 neighbours are the same distance away.
  - A square has 8 neighbours at 2 different distances.
  - Rings of hexagons look close to circles.
- **The price of hexagons** (`h3-indexing`)
  - 7 small hexagons do **not** fit exactly inside a big one.
  - Parent-child containment on the map is only approximate.

---

## 8. Choosing

| Need | Pick | Why |
| :-- | :-- | :-- |
| points, existing database or Redis | geohash | ordinary sorted index |
| points with very uneven density, in memory | quadtree | splits where the crowd is |
| polygons, "is it inside?", road shapes | R-tree (PostGIS) | indexes objects with size |
| demand heat maps, surge, movement between cells | H3 | equidistant neighbours |
| global coverage of regions with integer keys | S2 | cube cells on a Hilbert curve |

- **Ready-made options**
  - **Redis** (`redis-geoadd`)
    - stores points in a **sorted set**
    - score = 52-bit integer made by interleaving the coordinate bits (a geohash as a number)
    - radius or box search checks the 1 + 8 areas, then discards what is outside
    - `GEOADD` is O(log N) per item
    - positions very near the poles cannot be indexed
  - **Redis `GEOSEARCH`** cost: O(N + log M) (`redis-geosearch`)
    - N = entries in the grid-aligned area read
    - M = entries inside the shape
  - **Elasticsearch:** groups points into geohash cells, lengths 1 to 12 (`elastic-geohash`).
  - **PostGIS:** R-tree on geometry (`postgis-indexing`).

---

## 9. Moving points

- **Restaurants:** move almost never.
  - Index once; cache hard.
- **Couriers:** move constantly.
  - Assumption: 100,000 online, one update every 4 s → **25,000 writes per second**.
- **What that rules out**
  - a disk-backed index rewritten on every ping
  - rebuilding a tree per update
- **What works**
  - keep positions **in memory**
  - overwrite in place: one sorted-set entry per courier
  - cell changed? only then move the courier between cell lists
  - expire couriers who stop reporting
- **Keep history elsewhere**
  - live position → in-memory index
  - trail for audits → append-only log

> **Tradeoff (the ledger entry):** an in-memory position index can lose recent data on a crash; accepted because the next ping replaces it within seconds.

---

## 10. Partitioning by location

- **Shard key = a cell prefix** (for example 4 characters of geohash).
  - ✅ Nearby data sits together.
- **Costs**
  - **Border queries:** a 3 × 3 block can cross shards → fan out and merge.
  - **Hot shards:** a city centre gets far more traffic than a desert.
    - split busy cells to a longer prefix
    - map cells to shards through a lookup table you can change
  - **Events:** a stadium fills one cell at once.
- **Hashing the cell ID** spreads load evenly, but neighbours scatter.
  - You then read 9 cells from up to 9 shards.

---

## Failure modes

| Failure mode | What it looks like | Guard |
| :-- | :-- | :-- |
| **Single cell only** | courier 20 m away is never found | search 8 neighbours |
| **Cell smaller than radius** | results missing at the rim | cell ≥ R in width and height |
| **No distance filter** | far points returned | exact distance after cells |
| **Flat-Earth distance** | wrong at large scale or high latitude | great-circle distance |
| **Edges of the world** | misses at ±180° longitude or the poles | wrap longitude; handle poles |
| **Stale positions** | offline courier assigned | expiry on every position |
| **Hot cell** | one shard saturated | finer split, remappable cells |
| **Straight-line "nearest"** | courier across a river | rank the short list by road travel time |

---

## Worked example: assign a courier

- **Stores**
  - restaurants → database, geohash column with a B-tree index
  - courier positions → Redis geo set
  - delivery zones → polygons in PostGIS
- **A courier pings**

  ```
  GEOADD couriers 77.6050 12.9756 courier:42      # longitude first
  ```

- **An order arrives**

  ```
  GEOSEARCH couriers FROMLONLAT 77.6050 12.9756 BYRADIUS 2 km ASC COUNT 20 WITHDIST
  ```

- **Then, in order**
  1. drop busy or expired couriers
  2. fewer than 5 left → widen the radius
  3. rank the rest by **road** travel time
  4. offer the order with an atomic claim, so two orders cannot take one courier

---

## Run the demos

```bash
cd code && go run ./geohash    # encoding, the cell-edge case, 3x3 radius search
cd code && go run ./quadtree   # depth and work in dense vs sparse areas
```

---

## Design exercise

> *Paper-based. Think, then write.*

**Task.** Build "restaurants open now within 3 km" for 500,000 restaurants, plus "couriers near this restaurant".

1. Choose one index for each. Say why they differ.
2. Choose the cell size or radius. State how many cells one query reads.
3. Choose the shard key. Say what happens to the busiest city at dinner time.

**Why this exercise matters.** The same "nearby" question gets two designs, because one set of points stands still and the other moves.

---

## Where the literature disagrees

- **"Hexagons are the better cell."**
  - For: equidistant neighbours, rings close to circles (`h3-aggregation`).
  - Against: containment across resolutions is only approximate (`h3-indexing`).
  - Squares split into exactly 4 children (`s2-cells`).
  - So: pick by the query. Movement and density → hexagons. Exact nesting → squares.

---

## Sources

- [R-Trees: A Dynamic Index Structure for Spatial Searching](http://www-db.deis.unibo.it/courses/SI-LS/papers/Gut84.pdf) — Antonin Guttman. SIGMOD 1984. `guttman1984rtrees` · accessed: 2027-01-01 · owns the R-tree
- [Quad Trees: A Data Structure for Retrieval on Composite Keys](https://doi.org/10.1007/BF00288933) — R. A. Finkel, J. L. Bentley. Acta Informatica 4(1):1–9, 1974. `finkel1974quadtrees` · accessed: 2027-01-01 · owns the quadtree. Only the publisher's metadata record was fetched
- [PostgreSQL: Multicolumn Indexes](https://www.postgresql.org/docs/current/indexes-multicolumn.html) — `postgres-multicolumn` · accessed: 2027-01-01 · owns the leading-column rule and skip scan
- [PostgreSQL: GiST Indexes](https://www.postgresql.org/docs/current/gist.html) — `postgres-gist` · accessed: 2027-01-01 · owns the GiST description
- [Introduction to PostGIS: Spatial Indexing](https://postgis.net/workshops/postgis-intro/indexing.html) — `postgis-indexing` · accessed: 2027-01-01 · owns the R-tree and bounding-box behaviour in PostGIS
- [Redis: GEOADD](https://redis.io/docs/latest/commands/geoadd/) — `redis-geoadd` · accessed: 2027-01-01 · owns the sorted-set and 52-bit geohash design
- [Redis: GEOSEARCH](https://redis.io/docs/latest/commands/geosearch/) — `redis-geosearch` · accessed: 2027-01-01 · owns the search shapes and complexity
- [Elasticsearch: Geohash grid aggregation](https://www.elastic.co/docs/reference/aggregations/search-aggregations-bucket-geohashgrid-aggregation) — `elastic-geohash` · accessed: 2027-01-01 · owns the cell-size table
- [H3: Overview](https://h3geo.org/docs/core-library/overview/) — `h3-overview` · accessed: 2027-01-01 · owns the H3 grid, resolutions and pentagons
- [H3: Aggregation](https://h3geo.org/docs/highlights/aggregation/) — `h3-aggregation` · accessed: 2027-01-01 · owns the neighbour-distance comparison
- [H3: Indexing](https://h3geo.org/docs/highlights/indexing/) — `h3-indexing` · accessed: 2027-01-01 · owns approximate containment
- [S2: Cell Hierarchy](https://s2geometry.io/devguide/s2cell_hierarchy.html) — `s2-cells` · accessed: 2027-01-01 · owns the S2 cube, levels and Hilbert numbering

### Unsupported — this module's own synthesis (no located source)

- The geohash bit-by-bit construction as described (no primary source located; the demo matches the widely used test values `u4pruydqqvj` and `ezs42`).
- The prefix and cell-edge explanations, and the "cell at least R" rule.
- The quadtree split-on-capacity rule as used here, and the comparison and choosing tables.
- The moving-points design, the sharding advice, the failure modes and the worked example.

---

## Verification note

- **Sources:** all fetched on 2027-01-01; `finkel1974quadtrees` is metadata only.
- **Run:** both Go demos; the encoder against two known values.
- **Not run:** the Redis commands, PostGIS, H3 and S2.
- **Not done:** no independent memory-less review, so the module is not marked verified.

---

**Next phase:** [Distributed Systems Theory](../../03-distributed-systems-theory/) — what a read promises once data is copied across machines.
