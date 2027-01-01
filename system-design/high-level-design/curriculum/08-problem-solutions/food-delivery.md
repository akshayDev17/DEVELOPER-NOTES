# Food Delivery System (DoorDash / Swiggy / Zomato) — Thought Tree (with tool retrieval)

🔙 [Back to Problem Solutions & Thought Trees](./README.md) · [Back to HLD master](../../README.md)

> **Problem (verbatim, thin)**: "Design a food delivery system (DoorDash / Swiggy / Zomato)."

---

## Contents

1. [Seed](#seed)
2. [The thought stream (with tool retrieval)](#the-thought-stream-with-tool-retrieval)
   - [Thought 1 — three parties act on one order → the order is money](#thought-1--three-parties-act-on-one-order--the-order-is-money)
   - [Thought 2 — "find a courier near the restaurant" → spatial matching](#thought-2--find-a-courier-near-the-restaurant--spatial-matching)
   - [Thought 3 — "the customer watches the dot move" → live location must be pushed](#thought-3--the-customer-watches-the-dot-move--live-location-must-be-pushed)
   - [Thought 4 — every GPS ping is ephemeral → don't persist it in the order DB](#thought-4--every-gps-ping-is-ephemeral--dont-persist-it-in-the-order-db)
   - [Thought 5 — "arriving in 25 min" is a prediction that drifts → ETA is computed off the hot path and pushed](#thought-5--arriving-in-25-min-is-a-prediction-that-drifts--eta-is-computed-off-the-hot-path-and-pushed)
   - [Thought 6 — the order has phases, not a flag → a state machine drives the steps](#thought-6--the-order-has-phases-not-a-flag--a-state-machine-drives-the-steps)
   - [Thought 7 — a phase can fail after earlier ones committed → compensate, don't abort](#thought-7--a-phase-can-fail-after-earlier-ones-committed--compensate-dont-abort)
   - [Thought 8 — two taps, two couriers, one order → exactly-once](#thought-8--two-taps-two-couriers-one-order--exactly-once)
3. [The collapse: tree → diagram](#the-collapse-tree--diagram)
4. [Tool-composition summary](#tool-composition-summary)
5. [Rote traps](#rote-traps)

---

## Seed

> "Before a single box, what *is* this thing? A customer taps 'order' and waits; a restaurant accepts it and cooks; a courier picks it up and carries it to the door — three separate parties, each with its own clock and its own way of failing, coordinated by one order that advances through phases and can break partway (a closed restaurant, a cancelling courier, a refunded customer) — and the whole time the customer watches a live dot, the courier's location, stream toward them."

Two things to hold: **three parties** (a three-sided marketplace, not a two-peer exchange) and the **live location stream** — the core is a saga across the three parties, plus the location stream.

---

## The thought stream (with tool retrieval)

### Thought 1 — three parties act on one order → the order is money

> "Three actors — customer, restaurant, courier — touch one order at different moments. That is a **three-sided marketplace**: the platform sits between demand (a hungry customer) and two kinds of supply (a kitchen, a courier), and its job is to match and coordinate them. The one object all three sides meet on is the order — and the order is money: an amount, a payment, a refund."

**Clarifying question #1 — "Where does the order live, and does it need ACID?"**

*Observation that birthed it:* the order is a financial record shared by three parties, so a torn write (paid but not recorded, refunded but still "delivered") is a real bug, not a cosmetic one.

**The fork:** a loose, eventually-consistent store → a half-applied refund or a double charge is possible; a **relational** store → ACID transactions keep the order, the payment and the refund consistent.

🧰 **Retrieve: Relational database (SQL) [L4]** — the order, payment and refund are rows under ACID; money/orders is the textbook relational case. (The three parties each *read* a different projection, but there is one authoritative order record.)

### Thought 2 — "find a courier near the restaurant" → spatial matching

> "When the order is ready, someone must assign a courier. The courier should be *near the restaurant* — food goes cold, and a distant courier means a long, unpredictable trip. 'Near' is a spatial query over a huge population of *moving* points, and it runs once per order, all day."

**Clarifying question #2 — "How do we find the nearest available courier, at scale?"**

*Observation that birthed it:* courier assignment is a *proximity* query over points that are constantly moving — not a keyed lookup.

**The fork:** scan the whole courier population per order → O(every courier) every time, unusable at scale; a **spatial index** → ask only the couriers in the cells around the restaurant, widening the radius until enough candidates are found.

🧰 **Retrieve: Geohashing [L4]** — encode each courier's position into a spatial cell (the spatial sibling of range/hash/directory partitioning); assignment reads the couriers in the restaurant's cell and its neighbors, then widens if too few. The same index serves the reverse query: "which orders are near this courier?"

### Thought 3 — "the customer watches the dot move" → live location must be pushed

> "The customer doesn't refresh a page to see the courier; the dot just *moves*. So the courier's position is not something the customer pulls — it is something the server **pushes**, continuously, for the whole trip. Location is high-frequency and short-lived: a ping from ten seconds ago is already stale."

**Clarifying question #3 — "Does the customer poll for the courier's position, or does the server push it live?"**

*Observation that birthed it:* the live map updates without the customer asking, so "tracking" is a push problem, not a pull problem.

**The fork:** poll → the dot jumps by up to N seconds and hammers both sides; a **persistent connection** → the courier's device streams position in, the server fans it out to the one customer watching that order, instantly.

🧰 **Retrieve: WebSocket [L3]** — a two-way persistent channel; the courier's app sends position updates up it, and the server pushes them down to the customer. (The courier's device is a *client-streaming* source; the customer is a *server-streaming* sink over the same channel family.)

### Thought 4 — every GPS ping is ephemeral → don't persist it in the order DB

> "The courier sends a ping every few seconds. That is a firehose of ephemeral data: once the trip is over, nobody reads the old pings. Writing that stream into the order database would drown a store built for money. Live location is *current state*, not a durable record."

**Clarifying question #4 — "Is the live location durable history, or ephemeral current state?"**

*Observation that birthed it:* location is read only as "where is the courier *right now*", and it changes every few seconds — so durability is pure cost.

**The fork:** persist every ping → the order DB absorbs a write storm for data nobody replays; keep only **current state** in a fast in-memory store → reads are O(1) on the latest position, writes overwrite in place.

🧰 **Retrieve: Key-Value store (KV) [L4]** (as **Redis [L5]**, with **TTL [L1]**) — `courier_id → {lat, lng, ts}` overwritten on every ping, with a TTL so a courier who goes silent drops out of the map. Only the *derived* trip summary is ever persisted; the raw pings are not.

### Thought 5 — "arriving in 25 min" is a prediction that drifts → ETA is computed off the hot path and pushed

> "The customer sees 'arriving in ~25 min'. That number is not measured — it is **predicted** from the courier's live position, the restaurant's prep time, traffic, and history. And it *drifts*: the moment the courier is delayed, the ETA should move. So the ETA is a continuously recomputed value that must be refreshed, not a one-time stamp."

**Clarifying question #5 — "Is the ETA computed once, or continuously recomputed and refreshed?"**

*Observation that birthed it:* the ETA changes as the world changes, and the customer sees the change — so prediction, and delivery of the prediction, are both ongoing.

**The fork:** compute once at order time → wrong the moment traffic or the courier changes; **continuously recompute** off the hot path and push the refresh → an offline model consumes the location stream and republishes ETAs.

🧰 **Retrieve: Event log / message queue (Kafka + consumer) [L4]** (as **Kafka [L5]**) — the location telemetry is also an *event stream*; an ETA model consumes it asynchronously and publishes refreshed ETAs, which reach the customer over the same WebSocket push. Prediction lives off the synchronous order path.

### Thought 6 — the order has phases, not a flag → a state machine drives the steps

> "An order is not done/not-done. It walks `placed → accepted → cooking → ready → picked-up → delivering → delivered`, and each phase has its own owner (the restaurant accepts, the courier picks up) and its own legal next steps (you can't deliver before you pick up). A single status field cannot say *who* must act next, or *what* is allowed."

**Clarifying question #6 — "Is the order a status flag, or a sequence of phases with per-phase owners and transitions?"**

*Observation that birthed it:* the order has a lifecycle, and each phase changes both the allowed actions and the party responsible.

**The fork:** a `status` string → invalid transitions (delivered → cooking?) become possible; a **state machine** → phases, owners and legal transitions are explicit, and the next step is driven, not inferred.

🧰 **Retrieve: Orchestrated saga [L4]** — a central order state machine (the orchestrator) drives each step and owns the transitions — the HLD sibling of the LLD State pattern, but spanning three parties rather than one object.

### Thought 7 — a phase can fail after earlier ones committed → compensate, don't abort

> "The restaurant accepted; the courier picked up; then the customer cancels — or the kitchen runs out of the item after payment. The steps already taken cannot be rolled back: you cannot un-cook a meal or un-drive a courier. But the *money and the assignment* can and must be undone. So a late failure means **compensating**, not aborting."

**Clarifying question #7 — "Is the order one atomic transaction, or a sequence of steps each needing its own undo?"**

*Observation that birthed it:* the parties act at human speed (minutes of cooking), so a distributed all-or-nothing commit would lock everything for the whole trip — and some effects are physically irreversible.

**The fork:** 2PC across parties → blocks a kitchen and a courier for minutes on a transaction, unusable; a **saga** → each step is a local transaction, and each has a **compensating transaction** that undoes its *observable* effect.

🧰 **Retrieve: Saga pattern [L4] + Compensating transaction [L4]** — cancel after payment → *refund*; after dispatch → *reassign the courier (and pay a cancellation fee)*; after cooking → *pay the restaurant for the wasted meal*. Each undo is its own local transaction, driven by the orchestrator.

### Thought 8 — two taps, two couriers, one order → exactly-once

> "The customer double-taps 'pay' (or the network retries), and the same order must not be created or charged twice. Two couriers must not accept the same order. Assignment and payment are **check-then-act** races: the read ('is this order taken?') and the write ('assign me') must not interleave."

**Clarifying question #8 — "Can a retry or a race produce a duplicate order, charge, or assignment?"**

*Observation that birthed it:* every delivery step is triggered by a network message that can be duplicated, and by actors that race.

**The fork:** no guard → double charges and two couriers at one door; **idempotency** → the order id is the dedup key, and redeliveries/retries become no-ops.

🧰 **Retrieve: idempotency key [L1] + Idempotent consumer [L4]** — the client-generated order id is stored and checked so a repeated "place order"/"pay" returns the original result; the courier-assignment consumer skips an order it has already seen. At-least-once delivery plus an idempotent consumer equals exactly-once effect.

---

## The collapse: tree → diagram

```mermaid
flowchart TD
    Seed["<b>Design a food delivery system</b><br/>three parties: customer · restaurant · courier<br/>one order that moves through phases and can fail partway<br/>+ the courier's live location streamed to the customer"]

    Seed --> O1["one order, three parties<br/>→ the order is money"]
    Seed --> O2["a courier must be <b>near</b> the restaurant"]
    Seed --> O3["the customer <b>watches the dot move</b>"]
    Seed --> O4["the order has <b>phases</b>, and a phase<br/>can fail after earlier ones commit"]
    Seed --> O5["retries and races<br/>→ exactly-once"]

    O1 --> Q1{"Q1: does the order<br/>need ACID?"}
    Q1 -->|"loose store"| T1b["half-applied refund,<br/>double charge"]
    Q1 -->|"relational"| T1["Relational database (SQL) [L4]<br/>order + payment + refund in ACID"]

    O2 --> Q2{"Q2: how to find the<br/>nearest courier at scale?"}
    Q2 -->|"scan all couriers"| T2b["O(every courier)<br/>per order"]
    Q2 -->|"spatial index"| T2["Geohashing [L4]<br/>query the cells around the restaurant"]

    O3 --> Q3{"Q3: poll or push<br/>the courier's position?"}
    Q3 -->|"poll"| T3b["stale dot, battery +<br/>server load"]
    Q3 -->|"push"| T3["WebSocket location stream [L3]<br/>courier streams in,<br/>server pushes to the customer"]

    O3 --> Q4{"Q4: is live location<br/>durable or ephemeral?"}
    Q4 -->|"persist every ping"| T4b["order DB drowned<br/>by a write storm"]
    Q4 -->|"current state only"| T4["Key-Value store (Redis) [L4/L5]<br/>courier_id → lat,lng,ts + TTL"]

    O3 --> Q5{"Q5: is the ETA<br/>computed once?"}
    Q5 -->|"once"| T5b["wrong the moment<br/>traffic changes"]
    Q5 -->|"continuously"| T5["Event log / message queue (Kafka) [L4]<br/>offline model recomputes + pushes ETA"]

    O4 --> Q6{"Q6: status flag,<br/>or phases?"}
    Q6 -->|"flag"| T6b["invalid transitions<br/>become possible"]
    Q6 -->|"phases"| T6["Orchestrated saga (state machine) [L4]<br/>phases + owners + legal transitions"]

    O4 --> Q7{"Q7: atomic,<br/>or compensate?"}
    Q7 -->|"2PC across parties"| T7b["locks a kitchen + courier<br/>for minutes"]
    Q7 -->|"saga"| T7["Saga + Compensating transaction [L4]<br/>refund / reassign / pay the kitchen"]

    O5 --> Q8{"Q8: can a retry<br/>duplicate?"}
    Q8 -->|"no guard"| T8b["double charge, two couriers<br/>at one door"]
    Q8 -->|"idempotency"| T8["idempotency key [L1]<br/>+ Idempotent consumer [L4]"]
```

Every box exists because a branch required it: the SQL order store because the order is money; geohashing because "nearest courier" is spatial; the WebSocket and the KV store because location is live and ephemeral; Kafka because the ETA is predicted and drifting; the saga because phases can fail partway; idempotency because retries and races never stop.

---

## Tool-composition summary

| Fork | Tool retrieved | Level | Why *this* tool |
|---|---|---|---|
| three parties, one order that is money | Relational database (SQL) | L4 | ACID keeps order/payment/refund consistent |
| find the nearest courier at scale | Geohashing | L4 | spatial index over moving points (spatial sibling of partitioning) |
| customer watches the dot move | WebSocket | L3 | push live location over a persistent channel |
| live location is ephemeral | Key-Value store (KV) + Redis + TTL | L4 / L5 / L1 | current-state O(1) overwrite, not durable history |
| "arriving in 25 min" drifts | Event log / message queue (Kafka + consumer) | L4 | offline model consumes telemetry, republishes ETA |
| order has phases | Orchestrated saga (state machine) | L4 | phases, owners, legal transitions across three parties |
| a phase fails after earlier ones commit | Saga pattern + Compensating transaction | L4 | undo observable effects (refund/reassign/pay) without 2PC |
| retries and races | idempotency key + Idempotent consumer | L1 / L4 | exactly-once effect from at-least-once delivery |

---

## Rote traps

- ❌ Opening with "we'll use Kafka + Redis + WebSocket" before observing that there are *three parties* and a *live location stream*.
- ❌ Reciting "shard by order ID" before noticing that courier *assignment* is a proximity query — the access pattern "nearest courier to this restaurant" is what forces geohashing.
- ❌ Storing every GPS ping in the order database — location is ephemeral current state, not a durable record.
- ❌ Modeling the order as a `status` string instead of a state machine with per-phase owners and legal transitions.
- ❌ Reaching for 2PC across customer/restaurant/courier — the parties act at human speed and some effects are irreversible, so it is a saga with compensating transactions, not a distributed atomic commit.
- ❌ Computing the ETA once and stamping it — the ETA is a prediction that drifts and must be recomputed and pushed.
- ❌ Treating the marketplace as "a chat with three people" — a chat is two peers with one timeline; a marketplace is one platform matching demand to two kinds of supply, coordinated through one order.
