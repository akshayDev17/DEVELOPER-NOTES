# E-Commerce Platform (Amazon Catalog & Checkout) — Thought Tree (with HLD-tool retrieval)

🔙 [Back to Problem Solutions & Thought Trees](./README.md) · [Back to HLD master](../../README.md) · [Tool catalog](./tool-catalog.md) · [Tool levels](./tool-levels.md)

> **Problem (verbatim, thin)**: "Design an e-commerce platform (Amazon catalog & checkout)."

---

## Contents

1. [Seed — observe, don't abstract](#seed--observe-dont-abstract)
2. [The thought stream (with tool retrieval)](#the-thought-stream-with-tool-retrieval)
   - [Thought 1 — "search a catalog of millions" is a search, not a scan](#thought-1--search-a-catalog-of-millions-is-a-search-not-a-scan)
   - [Thought 2 — the catalog changes, so the index must not drift](#thought-2--the-catalog-changes-so-the-index-must-not-drift)
   - [Thought 3 — inventory is contended at checkout → reserve with a TTL](#thought-3--inventory-is-contended-at-checkout--reserve-with-a-ttl)
   - [Thought 4 — one hot SKU's stock is a hot key → shard the inventory store](#thought-4--one-hot-skus-stock-is-a-hot-key--shard-the-inventory-store)
   - [Thought 5 — an order spans services that can partially fail → saga](#thought-5--an-order-spans-services-that-can-partially-fail--saga)
   - [Thought 6 — a retried or double-clicked checkout must not double-charge → idempotency](#thought-6--a-retried-or-double-clicked-checkout-must-not-double-charge--idempotency)
   - [Thought 7 — "order placed" fans out to email, shipping, analytics → a message queue](#thought-7--order-placed-fans-out-to-email-shipping-analytics--a-message-queue)
3. [The collapse: tree → diagram](#the-collapse-tree--diagram)
4. [Tool-composition summary](#tool-composition-summary)
5. [Rote traps to avoid](#rote-traps-to-avoid)

---

## Seed — observe, don't abstract

> "Before a single box, what *does* this platform do? A shopper **searches** a catalog of millions of products — so 'find a product' is not a point lookup but a ranked full-text search over an index — then at **checkout** **reserves** stock that thousands of other shoppers are grabbing at the same instant (so inventory is a contended counter, and a reservation must release itself if the shopper walks away), and finally **places an order** that fans out across payment, inventory and fulfillment services that can each fail partway (so 'place order' is secretly a multi-step transaction) — while that search index must silently keep pace with every catalog change without the two drifting apart."

Four things to hold: **search** (an index, not a table scan), **reserve** (contended stock with an expiry), **order** (a multi-step transaction that can partially fail), and **freshness** (the index must track the catalog).

---

## The thought stream (with tool retrieval)

### Thought 1 — "search a catalog of millions" is a search, not a scan

> "Look at the verb 'search'. A shopper types 'wireless earbuds' and gets ranked results in tens of milliseconds from millions of products. That is *not* a `SELECT … WHERE name LIKE '%earbuds%'` over a product table — a substring scan is linear over the catalog and gives no relevance ranking. 'Search' means an **inverted index**: terms map to posting lists, ranked by relevance."

**Clarifying question #1 — "Does the catalog need full-text, relevance-ranked search, or is a point lookup by ID enough?"**

*Observation that birthed it:* millions of products are found by free-text query, not by primary key — so "find a product" is a search-engine problem, not a relational lookup.

**The fork:**
- **Relational `LIKE` / full scan** → linear over the catalog, no ranking, and it collapses once the catalog is large.
- **Search index** → an inverted index over the catalog gives sub-linear full-text lookup with relevance scoring. The catalog's *read* path is now a dedicated search system, separate from its *write* path.

🧰 **Retrieve: Elasticsearch [L5]** (instantiating the **Search engine [L4]** pattern) — the catalog is indexed into an **Inverted index [L2]** and ranked with **BM25 [L3]**, so "search millions of products" becomes an index lookup, not a scan. The product table stays the system of record; Elasticsearch is a derived, query-optimized view of it.

### Thought 2 — the catalog changes, so the index must not drift

> "But the catalog is not static: sellers add products, prices change, titles get edited, items are delisted. If the search index is a *copy* of the catalog, then every write to the catalog must also reach the index — or search returns stale prices and ghost products. Two stores written by the application is the classic **dual-write** hazard: one write succeeds, the other fails, and they silently diverge."

**Clarifying question #2 — "How does a catalog change reach the search index — application dual-writes, or tail the database's own log?"**

*Observation that birthed it:* the index is a derived copy, so it must track the catalog's writes without drifting — and "write to both stores" is exactly the path that drifts.

**The fork:**
- **Dual-writes (app writes to DB *and* index)** → a crash between the two writes leaves them inconsistent, forever, until someone reconciles by hand.
- **CDC (tail the WAL)** → the database's own append-only log is the single source of truth; a connector reads it and republishes each committed change to the index. There is no second write path to fail.

🧰 **Retrieve: Change Data Capture (CDC) [L4]** (+ **Debezium [L5]** tailing the catalog's **Write-Ahead Log [L2]**) — the index is refreshed by reading committed changes off the WAL, so the index and the catalog share *one* source of truth and drift is impossible by construction.

### Thought 3 — inventory is contended at checkout → reserve with a TTL

> "Now the *write* path. When a shopper clicks 'buy', the system must decrement stock. But stock is **shared, contended state**: ten thousand people can click 'buy' on the same last item at the same moment. 'Is it in stock?' followed by 'take one' is a **check-then-act** race — two shoppers both see '1 left', both succeed, and you oversell."

**Clarifying question #3 — "Is the stock decrement an atomic conditional operation, or a read-then-write?"**

*Observation that birthed it:* inventory is a hot, shared counter at checkout, so a check-then-act can oversell.

**The fork:**
- **Read-then-write (`if stock > 0: stock -= 1`)** → two concurrent reads both pass the check; oversell.
- **Atomic conditional decrement** → the check and the decrement are one operation; only one shopper wins the last item.

And a second, subtler requirement: the shopper may **abandon** the cart. If the decrement is permanent, abandoned carts hold stock hostage forever — so the reservation must **expire**.

🧰 **Retrieve: Single-key atomic ops [L3]** + **TTL [L1]** — atomically "decrement only if `stock > 0`" on the SKU's counter (the **Compare-and-set (CAS) [L3]** shape), and stamp the reservation with a **TTL/lease [L1]** so an abandoned checkout releases the stock automatically. The reserved-then-expired cycle is what turns "decrement" into "reserve".

### Thought 4 — one hot SKU's stock is a hot key → shard the inventory store

> "Follow the data. Stock is keyed by `product_id` (or `sku`), and it shards cleanly — one product's stock is read and written together, different products live on different shards. But a flash sale makes *one* SKU absurdly hot: every checkout for that product hits the *same* counter on the *same* shard, and that shard melts while the rest sit idle. 'Shard by product' is right in the general case and wrong for the hot one."

**Clarifying question #4 — "How does the inventory store scale — and what happens to a single hot SKU?"**

*Observation that birthed it:* inventory is naturally shardable by product, but popularity is skewed, so one shard can become the bottleneck.

**The fork:**
- **Unsharded single store** → one hot SKU's traffic saturates the one node that owns it.
- **Sharded by product + hot-key handling** → shard inventory by product ID; then **cache the hot key** or **split the hot shard** so a flash sale spreads across the fleet instead of hammering one node.

🧰 **Retrieve: Sharding [L4]** (shard the inventory store by **product/sku**, hashed) + **Cache the hot key [L4]** / **Split the hot shard [L4]** for the one SKU under a flash sale. The shard key is chosen by the access pattern; the hot-key treatment is chosen by the *skew*.

### Thought 5 — an order spans services that can partially fail → saga

> "Look at what 'place an order' actually *does*. It reserves stock, charges the card, creates a shipment, writes the order row, notifies the buyer. Each of those is a *different service* with its *own* database. A single ACID transaction cannot span them — and even if it could, it would hold locks across a network call to a payment gateway for seconds. Yet the steps must end up *consistent*: if the card is charged but the shipment fails, the shopper has paid for nothing."

**Clarifying question #5 — "How does a multi-service order stay consistent when any step can fail partway?"**

*Observation that birthed it:* an order is one logical transaction spread across services with independent databases, and failure mid-way is the *normal* case, not the exception.

**The fork:**
- **One distributed transaction (2PC across services)** → atomic, but it locks participants for the duration and blocks if any participant stalls — unacceptable at checkout scale and across third parties.
- **Saga** → break the order into a sequence of local transactions, each with a **compensating transaction** to undo it if a later step fails. No locks held across the network; eventual consistency with a defined rollback path.

🧰 **Retrieve: Saga pattern [L4]** — an **Orchestrated saga [L4]** (a central order orchestrator drives *reserve inventory → charge payment → create shipment*, in order) with a **Compensating transaction [L4]** per step (*release reservation → refund → cancel shipment*). If "charge payment" fails, the orchestrator runs the compensations in reverse.

### Thought 6 — a retried or double-clicked checkout must not double-charge → idempotency

> "Networks retry. The shopper double-clicks 'Place order'. The payment gateway times out and the client retries. If 'place order' runs twice, the card is charged twice and stock is reserved twice. So the order step must be **idempotent**: the same logical request, however many times it arrives, takes effect exactly once."

**Clarifying question #6 — "Can 'place order' be safely repeated, or must it be made so?"**

*Observation that birthed it:* checkout crosses the network and is retried, so duplicate requests are guaranteed to happen — the system must turn them into one effect.

**The fork:**
- **Assume no retries** → a duplicated charge the first time a timeout is retried.
- **Idempotency key** → the client sends a unique order token; the server stores it and returns the already-known result on a duplicate, so a retry is a no-op.

🧰 **Retrieve: idempotency key [L1]** (plus an **Idempotent consumer [L4]** on the receiving side) — the checkout request carries a client-generated key; the order service persists "key → result" so the second, third, and Nth arrival all return the first result instead of charging again.

### Thought 7 — "order placed" fans out to email, shipping, analytics → a message queue

> "An order is not just a row. Placing it must *notify* other systems: send a confirmation email, tell the warehouse to pick, feed the analytics pipeline. The buyer must not wait for any of that, and a slow analytics job must not block the checkout. So the order's side-effects are **asynchronous** — the order service writes the fact, and everyone else consumes it at their own pace."

**Clarifying question #7 — "Does the buyer wait for every order side-effect, or are they decoupled?"**

*Observation that birthed it:* the side-effects of an order (email, warehouse, analytics) are slow and independent of the buyer's "success" response.

**The fork:**
- **Synchronous fan-out** → the checkout blocks on email + warehouse + analytics; the slowest consumer sets the checkout latency.
- **Event log / message queue** → the order service publishes an `order_placed` event; each consumer subscribes independently and reads at its own rate.

🧰 **Retrieve: Event log / message queue [L4]** (e.g. **Apache Kafka [L5]**) — the order writes one append-only event; downstream services subscribe via **Consumer group [L2]** and process independently, so a slow analytics job never holds up a checkout.

---

## The collapse: tree → diagram

First the tree — every clarifying question hangs off the observation that birthed it, and every accepted branch names its tool.

```mermaid
flowchart TD
    Seed["<b>Design an e-commerce platform</b><br/>search millions · reserve contended stock ·<br/>place a multi-service order · keep the index fresh"]

    Seed --> V1["verb: <b>search</b><br/>(ranked full-text over millions)"]
    Seed --> V2["data: <b>inventory</b><br/>(contended counter at checkout)"]
    Seed --> V3["verb: <b>place order</b><br/>(spans services, can partially fail)"]
    Seed --> V4["data: <b>catalog</b> changes<br/>(index must not drift)"]

    V1 --> Q1{"Q1: full-text search<br/>or point lookup?"}
    Q1 -->|"SQL LIKE / scan"| Scan["linear, no ranking<br/>fails at millions"]
    Q1 -->|"search index"| Idx["Elasticsearch catalog index [L5]<br/>inverted index + BM25"]

    V4 --> Q2{"Q2: dual-writes,<br/>or tail the WAL?"}
    Q2 -->|"app dual-writes"| Dual["DB and index diverge<br/>on a partial failure"]
    Q2 -->|"CDC"| CDC["Change Data Capture [L4]<br/>index follows the WAL"]

    V2 --> Q3{"Q3: read-then-write,<br/>or atomic conditional?"}
    Q3 -->|"check then act"| Race["two shoppers pass the check<br/>— oversell"]
    Q3 -->|"atomic reserve + TTL"| Res["Single-key atomic ops [L3]<br/>+ TTL [L1] — expire abandoned"]

    V2 --> Q4{"Q4: one hot SKU?"}
    Q4 -->|"single store"| Melt["hot counter melts one shard"]
    Q4 -->|"shard + hot-key handling"| Shard["Sharding [L4]<br/>cache / split the hot key"]

    V3 --> Q5{"Q5: 2PC, or saga?"}
    Q5 -->|"2PC across services"| Locks["locks held across network<br/>blocks on any stall"]
    Q5 -->|"saga"| Saga["Saga pattern [L4]<br/>local steps + compensations"]

    V3 --> Q6{"Q6: retries / double-click?"}
    Q6 -->|"assume no retries"| Dup["double charge"]
    Q6 -->|"idempotency key"| Idem["idempotency key [L1]<br/>duplicate → no-op"]

    V3 --> Q7{"Q7: synchronous fan-out?"}
    Q7 -->|"call all consumers"| Block["slowest consumer = checkout latency"]
    Q7 -->|"event log"| Queue["Event log / message queue [L4]<br/>consumers read at own pace"]
```

Now the collapse — every accepted branch lands as a box on the diagram, and every box exists because a fork required it.

```mermaid
flowchart LR
    Client["Shopper"] -->|"HTTPS"| GW["API Gateway /<br/>Load Balancer"]

    GW -->|"search"| Search["Search Service<br/>(Elasticsearch index [L5])"]
    GW -->|"browse product"| Catalog["Catalog Service"]
    GW -->|"place order"| Order["Order Service<br/>(orchestrated saga [L4])"]

    Catalog -->|"writes"| CatDB[("Catalog DB<br/>(system of record)")]
    CatDB -->|"CDC / Debezium tails WAL"| Kafka["Event Log<br/>(Kafka [L5])"]
    Kafka -->|"index updates"| Search

    Order -->|"reserve (atomic + TTL)"| Inv[("Inventory Store<br/>(sharded [L4], reserve + TTL)")]
    Order -->|"charge"| Pay["Payment Service"]
    Order -->|"ship"| Ship["Fulfillment Service"]
    Order -.->|"on failure: release · refund · cancel"| Comp["Compensating transactions [L4]"]

    Order -->|"order_placed event"| Kafka
    Kafka --> Email["Email Service"]
    Kafka --> Ship
    Kafka --> Analytics["Analytics"]
```

The search path and the order path split at the gateway and share only the event log: the index is fed by CDC from the catalog's own log, and the order fans out through the queue, while the saga holds the order's steps consistent and the inventory shards absorb the checkout's contention.

---

## Tool-composition summary

| Fork | Tool retrieved | Level | Why *this* tool |
|---|---|---|---|
| catalog searched by free text | **Elasticsearch** (a **Search engine**) | L5 / L4 | inverted index + BM25 → sub-linear ranked search |
| catalog changes must reach the index | **Change Data Capture (CDC)** (+ **Debezium**) | L4 / L5 | tail the WAL → one source of truth, no dual-write drift |
| inventory contended at checkout | **Single-key atomic ops** + **TTL** | L3 / L1 | atomic conditional reserve + auto-expire on abandon |
| one hot SKU | **Sharding** (+ **Cache the hot key** / **Split the hot shard**) | L4 | spread stock, then treat the hot key specially |
| order spans partially-failing services | **Saga pattern** (**Orchestrated saga** + **Compensating transaction**) | L4 | local steps + compensations, no cross-service locks |
| retried / double-clicked checkout | **idempotency key** | L1 | duplicate request → same result, no double charge |
| order side-effects are slow & independent | **Event log / message queue** (Kafka) | L4 / L5 | decouple checkout from email / warehouse / analytics |

---

## Rote traps to avoid

- ❌ Opening with "we'll use Elasticsearch + Kafka + a saga" before observing *why* — search is free-text over millions, an order is partial failure across services, and the index is a derived copy that must not drift.
- ❌ Treating the search index as "just another read replica" — it is a *derived, re-ranked* view built from an inverted index, and it drifts unless a CDC pipeline feeds it.
- ❌ `if (stock > 0) stock--` for inventory — a read-then-write oversells under contention; it must be an atomic conditional decrement *plus* a TTL so abandoned carts release stock.
- ❌ Reaching for 2PC across the order's services — it holds locks over a network to third parties; the honest tool for a long multi-service order is a saga with compensations.
- ❌ Sharding inventory "by product" and stopping there — a flash-sale SKU is a hot key; the shard key is right, but the hot key still needs caching or splitting.
- ❌ Forgetting that checkout is retried — an order without an idempotency key double-charges on the first timeout retry.
