# Uber / Lyft Ride Dispatch — Thought Tree (with tool retrieval)

🔙 [Back to Problem Solutions & Thought Trees](./README.md) · [Back to the tool catalog](./tool-catalog.md)

> **Problem (verbatim, thin)**: "Design an Uber / Lyft ride dispatch system."

---

## Contents

1. [Seed — observe, don't abstract](#seed--observe-dont-abstract)
2. [The thought stream (with tool retrieval)](#the-thought-stream-with-tool-retrieval)
   - [Thought 1 — "nearest" is a spatial query, not a list scan](#thought-1--nearest-is-a-spatial-query-not-a-list-scan)
   - [Thought 2 — the location stream is hot, high-frequency, and ephemeral → the geo-index in Redis](#thought-2--the-location-stream-is-hot-high-frequency-and-ephemeral--the-geo-index-in-redis)
   - [Thought 3 — "every few seconds" is a live two-way stream → WebSocket](#thought-3--every-few-seconds-is-a-live-two-way-stream--websocket)
   - [Thought 4 — matching is a decision that outlives the request → a worker](#thought-4--matching-is-a-decision-that-outlives-the-request--a-worker)
   - [Thought 5 — price moves with demand → surge pricing, a swappable policy](#thought-5--price-moves-with-demand--surge-pricing-a-swappable-policy)
   - [Thought 6 — a trip has a life, not a flag → state machine](#thought-6--a-trip-has-a-life-not-a-flag--state-machine)
3. [The collapse: tree → diagram](#the-collapse-tree--diagram)
4. [Tool-composition summary](#tool-composition-summary)
5. [Rote traps](#rote-traps)

---

## Seed — observe, don't abstract

> "Before a single box, what *does* a ride-dispatch system do? A rider taps **request**, and moments later a driver is on the way. The rider did not pick that driver — the system did, and it picked the *nearest* one, not just any one. Meanwhile, every driver's phone is pouring its position into the system every few seconds, so "nearest" is a fact that is true for only an instant and must be recomputed against a live, fast-moving field. So the verbs are **request** and **match** — and "match" is the interesting one: it means *"given a point and a moment, return the closest available driver among thousands, now."* That is a **spatial** problem and a **streaming** problem before it is anything else — payment is a detail bolted on at the end."

Two things to hold: **match** means "nearest available, now", and the **driver-location stream** is the fast-moving field that the match reads.

---

## The thought stream (with tool retrieval)

### Thought 1 — "nearest" is a spatial query, not a list scan

> ""Nearest available driver" is a spatial question. The rider's position is a `(lat, lng)` point, and the answer is "the closest driver to that point". A naive scan — *check every driver and keep the minimum distance* — is O(N) per request. With millions of drivers and thousands of requests a second, that scan alone is the system's entire cost. So "near me" cannot mean "scan everyone"; it must mean "ask a structure that already knows what is nearby"."

**Clarifying question #1 — "How do we answer 'drivers near me' without scanning every driver?"**

*Observation that birthed it:* "nearest" is a proximity query over a changing set of points — a linear scan is O(N) and does not survive ride-hail scale.

**The fork:**
- **Linear scan** → simple and correct, but O(N) per request: the scan becomes the whole system at scale.
- **Spatial index** → partition the map into cells (geohash / quadtree / H3) so "near me" reads only the cells around the rider, fanning out to neighbouring cells only when a cell is empty.

🧰 **Retrieve: Spatial index (geohash / quadtree / H3) [L4]** — a named approach, chosen among alternatives, for neighbourhood queries over points: encode `(lat, lng)` into a cell, so "near me" becomes "read my cell, then my neighbours" instead of "scan everyone". Reached *because* "nearest" is a proximity query, not a full scan.

### Thought 2 — the location stream is hot, high-frequency, and ephemeral → the geo-index in Redis

> "Driver locations are not a slowly-changing table — they flood in every few seconds, thousands of writes a second, and each position only matters for the next few minutes. A durable relational store is the wrong home for that: it pays for ACID and disk on a value nobody will ever query again once the driver moves. This data is hot, short-lived, and read as a spatial query — so it belongs in an in-memory store that can both absorb the write stream and serve 'near me' through a geo-index."

**Clarifying question #2 — "Where does live driver location live — a durable database, or an in-memory geo-index?"**

*Observation that birthed it:* the location write-stream is high-frequency and short-lived — durability is a cost, not a benefit, for a value that is stale within seconds.

**The fork:**
- **Durable relational DB** → pays ACID + disk on transient data; every per-second position write is durability nobody will ever read back.
- **In-memory geo-index** → Redis holds each driver's position in a geo-index (geohash-encoded, backed by a sorted set), absorbing the write stream and answering "drivers within radius, nearest first" as one index lookup. Only the *current* position matters.

🧰 **Retrieve: Geo-index in Redis [L5]** — Redis, the deployable in-memory system, with its GEO commands: positions are geohash-encoded into a sorted set, so "drivers near me" is a single index read. The right home for hot, ephemeral, spatially-queried state.

### Thought 3 — "every few seconds" is a live two-way stream → WebSocket

> "The driver's phone sends its position every few seconds — continuously, for the whole shift. And the driver is not only *sending*: the system must also *reach out* to the driver the instant a match is offered, and to the rider the instant a driver is assigned. So the connection is not request/response — it is a persistent, two-way channel that stays open for the whole session, carrying location *up* and matches *down*."

**Clarifying question #3 — "How does the driver stream location and receive a match — poll, or a persistent two-way channel?"**

*Observation that birthed it:* the location feed is continuous and the match is pushed *at* the driver, so the connection must be open in both directions.

**The fork:**
- **Poll (request/response)** → the phone asks "any match?" on a timer; location is late by the poll interval, and the constant round-trips burn battery and server.
- **Persistent channel (WebSocket)** → one open socket per driver streams location up every few seconds and receives the match offer down instantly.

🧰 **Retrieve: WebSocket [L3]** — the application-layer protocol for a single full-duplex channel; the driver's live-location stream and the pushed match both ride this one connection.

### Thought 4 — matching is a decision that outlives the request → a worker

> "Matching is not 'answer in the request and return'. A rider requests; the system proposes the nearest driver; that driver must *accept or decline* (they may be at a red light, or offline a moment later); and if they decline, the system must try the next-nearest. That is a sequence of offers and replies that outlives the rider's request — it must be decoupled from the request path and worked through asynchronously, retrying across candidates."

**Clarifying question #4 — "Is matching a synchronous step in the request path, or an asynchronous worker?"**

*Observation that birthed it:* a match is an offer/accept/decline dialogue across candidates — it cannot complete inside one request/response.

**The fork:**
- **Synchronous match** → the rider's request blocks while the system waits on a driver's accept; brittle, and a decline leaves the request in limbo.
- **Matching worker** → the request is queued; a worker reads the geo-index, proposes to candidates in order, and reassigns on decline — decoupled, retryable, and able to wait out a slow driver.

🧰 **Retrieve: Matching worker [L4]** — an asynchronous worker (a consumer over a queue of ride requests) that runs the offer/accept/decline loop and reassigns on decline. Matching is a *process*, not a function call.

### Thought 5 — price moves with demand → surge pricing, a swappable policy

> "The fare is not a constant. When it rains, or at rush hour, demand spikes against a fixed number of drivers, and the price should rise to lure drivers in and ration demand. That rule — *how the price is computed from current supply and demand* — is a policy, and it changes (a per-zone multiplier, a per-minute surge, a cap) independently of how a driver is matched."

**Clarifying question #5 — "Is the fare fixed, or does it vary with supply and demand?"**

*Observation that birthed it:* price is a function of live demand, so it is a policy that must swap without touching matching.

**The fork:**
- **Fixed fare** → simplest, but ignores the supply/demand imbalance the whole product is built on.
- **Surge pricing (swappable policy)** → a pricing policy keyed on live demand (zone × multiplier) that can be swapped or tuned without changing dispatch.

🧰 **Retrieve: Surge pricing — a swappable policy [L4]** — a named approach chosen among alternatives (fixed / per-zone multiplier / capped surge), held behind one interface so the pricing rule varies independently of the match.

### Thought 6 — a trip has a life, not a flag → state machine

> "A trip is not 'done or not done'. It is `requested → matched → driver en route → arrived → in progress → completed`, with `cancelled` reachable from several of those — and each phase permits different actions and fires different side-effects (charge the rider, free the driver, re-open the match). A single status field cannot express 'you may cancel before pickup but not after', or 'the driver becomes available again only after completion'."

**Clarifying question #6 — "Is a trip a status flag, or a sequence of phases with phase-specific rules?"**

*Observation that birthed it:* the trip has a lifecycle, and the legal transitions (cancel-before-pickup, charge-on-complete) are per-phase rules.

**The fork:**
- **Status flag** → cannot express phase-specific rules; every field becomes a special case.
- **Trip state machine** → explicit states and legal transitions; each transition is the one place where the side-effects (free the driver, charge the rider, notify both) fire.

🧰 **Retrieve: Trip state machine [L4]** — the trip modeled as an explicit set of states and legal transitions; the transition is where driver-availability and payment side-effects live.

---

## The collapse: tree → diagram

```mermaid
flowchart LR
    Rider["Rider (app)"] -->|"request"| Dispatch["Dispatch Service"]
    Driver["Driver (app)"] -->|"location stream (WebSocket)"| Geo[("Geo-index in Redis<br/>(driver positions)")]
    Dispatch -->|"nearest available"| Geo
    Dispatch --> Match["Matching Worker<br/>[async]"]
    Match -->|"offer / accept / decline (WebSocket)"| Driver
    Match --> Trip["Trip State Machine<br/>requested → matched → … → completed"]
    Trip -->|"price on completion"| Price["Surge Pricing<br/>(swappable policy)"]
```

Every box here exists because a branch required it: the geo-index because "nearest" is a spatial query over a hot write-stream; the WebSocket because location and match flow in both directions; the worker because a match is an offer/accept/decline dialogue; the state machine because a trip has phases; the pricing policy because the fare varies with demand.

---

## Tool-composition summary

| Fork | Tool retrieved | Level | Why *this* tool |
|---|---|---|---|
| "nearest driver" is a spatial query | Spatial index (geohash / quadtree / H3) | L4 | proximity query over a changing point set, not a scan |
| location stream is hot + ephemeral | Geo-index in Redis | L5 | in-memory system that absorbs high-frequency writes and serves geo queries |
| continuous two-way connection | WebSocket | L3 | full-duplex channel for location up + match down |
| matching is offer/accept/decline | Matching worker | L4 | async process decoupled from the request path |
| price moves with demand | Surge pricing (swappable policy) | L4 | pricing rule varies independently of dispatch |
| trip has a lifecycle | Trip state machine | L4 | per-phase rules and side-effects live on transitions |

---

## Rote traps

- ❌ Opening with "we'll use Redis GEO + WebSocket + a state machine" before observing that "match" means "nearest available, now" and locations are flooding in.
- ❌ "Find nearest driver" as a linear scan over all drivers — it's O(N); a spatial index exists *because* "near me" is a proximity query.
- ❌ Storing driver positions in a durable relational DB — the location stream is hot and ephemeral; durability is a cost, not a benefit.
- ❌ Matching as a synchronous step in the request path — a match is an offer/accept/decline dialogue that outlives the request.
- ❌ A trip as a single status flag — "cancel before pickup, not after" is a per-phase rule only a state machine can express.
- ❌ Hardcoding the fare — price is a policy that must swap with demand without touching dispatch.
- ❌ Treating payment as the core — the problem is the spatial index + the location write-stream + the match; payment is a bolted-on detail.
