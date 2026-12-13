# Ticketmaster / Hot-Seat Booking — Thought Tree (with tool retrieval)

🔙 [Back to Problem Solutions & Thought Trees](./README.md) · [Back to the tool catalog](./tool-catalog.md)

> **Problem (verbatim, thin)**: "Design Ticketmaster / a flash-sale hot-seat booking system."

---

## Contents

1. [Seed — observe, don't abstract](#seed--observe-dont-abstract)
2. [The thought stream (with tool retrieval)](#the-thought-stream-with-tool-retrieval)
   - [Thought 1 — 100k people converge on ONE seat → the store is stampeded](#thought-1--100k-people-converge-on-one-seat--the-store-is-stampeded)
   - [Thought 2 — "buy" is really hold → pay → confirm, so a seat needs a held state](#thought-2--buy-is-really-hold--pay--confirm-so-a-seat-needs-a-held-state)
   - [Thought 3 — the hold is a check-then-act race → the claim must be atomic](#thought-3--the-hold-is-a-check-then-act-race--the-claim-must-be-atomic)
   - [Thought 4 — the availability bit and the order are two shapes → split the gate from the ledger](#thought-4--the-availability-bit-and-the-order-are-two-shapes--split-the-gate-from-the-ledger)
   - [Thought 5 — confirm is async and can be retried → idempotency](#thought-5--confirm-is-async-and-can-be-retried--idempotency)
   - [Thought 6 — the hold can expire while the winner is still paying → fencing](#thought-6--the-hold-can-expire-while-the-winner-is-still-paying--fencing)
   - [Thought 7 — half the queue is bots, and the sale shares the site → per-user limits + isolation](#thought-7--half-the-queue-is-bots-and-the-sale-shares-the-site--per-user-limits--isolation)
3. [The collapse: tree → diagram](#the-collapse-tree--diagram)
   - [The tree](#the-tree)
   - [The collapsed diagram](#the-collapsed-diagram)
4. [Tool-composition summary](#tool-composition-summary)
5. [Rote traps to avoid](#rote-traps-to-avoid)

---

## Seed — observe, don't abstract

> "Before a single box, what *is* this thing? A hundred thousand people all hit 'buy' for the *same seat* at 10:00:00, and exactly one of them may get it — so this is not a shop, it is a **race** for a finite, single-item resource, with two verbs — **hold** (grab this seat for me, briefly) and **confirm** (I've paid, make it mine) — where the only rule that may never break is **zero double-booking**."

Two things to hold: **hold** and **confirm** are the verbs, and the **seat** is the finite, contended resource that must cycle `free → held → sold` without ever letting two buyers into the same state.

---

## The thought stream (with tool retrieval)

### Thought 1 — 100k people converge on ONE seat → the store is stampeded

> "Look at where the traffic goes. A normal sale spreads a million requests across a million different products. A hot-seat sale does the opposite: at 10:00:00, one hundred thousand people all request the *same seat* — the same row, the same key. So the first thing that breaks is not the business logic, it is the store: one record asked to absorb 100k near-simultaneous writes, each wanting the resource that only one of them can have."

**Clarifying question #1 — "Do we let all 100k requests reach the ticketing store directly, or gate them before they arrive?"**

*Observation that birthed it:* the crowd does not spread across the catalog — it converges on one record, so the arrival pattern *is* the first sub-problem.

**The fork:**
- **Let them all in** → 100k transactions queue on one row; connection pools exhaust, the lock manager thrashes, and the store tips over before a single seat is fairly sold. A stampede.
- **Gate first** → admit only as many per second as the store can safely process, and hold the rest in a **virtual waiting room** with a position number. The store never sees the full crowd at once.

🧰 **Retrieve: `rate limiting` [L4] + `Queue` [L2] (paced by `Leaky bucket` [L3])** — queue-based admission control. The waiting room is a `Queue` [L2] of admitted-but-not-yet-served users; the door into the store is a `rate limiting` [L4] policy that releases them at a fixed rate (`Leaky bucket` [L3]) instead of all at once.

### Thought 2 — "buy" is really hold → pay → confirm, so a seat needs a held state

> "'Buy' is not one step. I select a seat, then I pay — and payment takes minutes of card entry and 3-D Secure. If the seat is only marked sold when payment finishes, then for those minutes a hundred thousand people all 'have' the same seat, and 99,999 of them discover the truth only at the final click. So the seat needs an intermediate state: **held** — reserved for me, for a bounded time, and released if I don't finish."

**Clarifying question #2 — "Is a seat sold atomically in one step, or held for a bounded time while the buyer completes payment?"**

*Observation that birthed it:* "buy" is secretly a two-phase handshake (reserve now, pay later), so "sold" cannot be a single atomic instant.

**The fork:**
- **Atomic sell** → one winner is decided instantly, but a single slow buyer blocks the seat for the entire payment — and an abandoned cart can never be released.
- **Hold with expiry** → the seat cycles `free → held → sold`, and `held` carries a deadline: abandon or crash, and the seat frees itself.

🧰 **Retrieve: `Distributed locking` [L4] realized on `Redis` [L5] + `TTL / lease` [L1]** — each seat gets a distributed lock with an expiry. `SET seat:123 holder_id NX EX 300`: the hold is a **lease** (`TTL / lease` [L1]) that auto-expires if the buyer crashes or walks away, so no stale hold can pin a seat forever. (`Redlock` [L3] is the variant to reach for when the lock must survive the loss of a single Redis node.)

### Thought 3 — the hold is a check-then-act race → the claim must be atomic

> "One hundred thousand people read 'seat is free' at the same instant, then one hundred thousand people try to write 'held by me'. If the check and the act are two separate steps, two of them will both see 'free' and both succeed — and double-booking is the one thing that is not allowed. The hold is a **check-then-act** race: the read and the write must be one atomic step."

**Clarifying question #3 — "How is the claim made atomic, so exactly one of 100k simultaneous claims wins?"**

*Observation that birthed it:* `check(is-free) → act(mark-mine)` is the classic race shape, and here it must collapse into a single operation.

**The fork:**
- **Read-then-write** → two buyers both pass the check; two holds on one seat. Double-booking — forbidden.
- **Atomic claim** → a **compare-and-set**: "set to held-by-me *only if* it is still free", in one command. Exactly one of the 100k succeeds; the other 99,999 receive "already held".

🧰 **Retrieve: `Compare-and-set (CAS)` [L3]** (and `Single-key atomic ops` [L3] for the MULTI/Lua spelling) — Redis's `SET ... NX` is the CAS: it succeeds for exactly one caller and returns nil to the rest. The SQL spelling is a conditional `UPDATE ... WHERE status='free'` (or `SELECT ... FOR UPDATE` to serialize on the row). Cite `ACID transactions` [N] and `Linearizability` [N] as the *justification*: the claim must take effect at a single instant for all observers — that is the entire game.

### Thought 4 — the availability bit and the order are two shapes → split the gate from the ledger

> "Follow the data. The thing being raced over is one tiny, boolean-sized fact — 'is seat 123 free, held, or sold?' — read and written by 100k people in the same second. The thing being *recorded* after a win is an order: buyer, seat, price, payment reference — a large, append-only record, sharded trivially by order id. Those are two different shapes with two different access patterns, and they do not belong in the same box."

**Clarifying question #4 — "Does the hot availability bit live in the order database, or in a separate fast store?"**

*Observation that birthed it:* the contended thing (one seat's status) and the durable thing (many orders) have opposite access patterns.

**The fork:**
- **Same store** → the hot seat key sits inside a sharded order DB, and one shard melts while the other 99 shards idle. A hot spot by construction.
- **Split** → a fast, single-key-atomic **KV store** owns "free / held / sold" for the racing window; a **relational DB** is the durable system of record for orders.

🧰 **Retrieve: `Key-Value store` [L4] / `In-memory store` [L4] for the gate + `Relational database (SQL)` [L4] for the ledger — `Polyglot persistence` [L4]** — one fast store for the contended status, one ACID store for money/orders, joined by the order id. Redis holds the *transient* truth; Postgres holds the *durable* truth.

### Thought 5 — confirm is async and can be retried → idempotency

> "When I win the hold, I pay. My payment provider will call back — and, because networks retry and users double-click, it may call back twice, or my 'confirm' request may be re-sent. A duplicate confirm must not charge me twice and must not sell the seat to someone else. So 'confirm' is a message that can arrive more than once."

**Clarifying question #5 — "Is confirm delivered at-least-once, and must its effect be exactly-once?"**

*Observation that birthed it:* payment is asynchronous and retried, so the same "confirm this order" can arrive twice.

**The fork:**
- **Naive** → a duplicate confirm double-charges or double-sells — the one rule, broken by a retry.
- **Idempotent** → the confirm carries an order id; the second arrival is recognized as already-done and becomes a no-op.

🧰 **Retrieve: `idempotency key` [L1] + `Atomic transaction (effect + dedup)` [L3]** — store the "this order is confirmed" marker in the *same* transaction as the seat flip to `sold`, so the side effect and its dedup marker commit or abort together. Cite `Exactly-once effect` [N]: at-least-once delivery + an idempotent consumer = exactly-once from the application's view.

### Thought 6 — the hold can expire while the winner is still paying → fencing

> "My hold expires at 10:05. My payment clears at 10:05:01. In the second in between, the waiting room may already have handed seat 123 to the next person. If my late confirm is allowed to write 'sold to me' anyway, it overwrites a newer, legitimate claim. A writer that outlived its lease must not be allowed to act on it."

**Clarifying question #6 — "How do we stop a stale or expired holder from overwriting a newer claim?"**

*Observation that birthed it:* the lease and the confirmation are two clocks, and they can cross.

**The fork:**
- **Trust the client** → a late confirm from an expired holder clobbers the next buyer — a lost update.
- **Fence** → the hold carries a token; every write must present the token, and the seat accepts only the *current* token.

🧰 **Retrieve: `Fencing token` [L1]** (and `Lease / failure detector` [L1] for the expiry edge) — the lock's holder is issued a monotonically increasing token, the confirm must present it, and the seat rejects any write whose token is not the latest. A holder whose lease expired is fenced out even if its request straggles in late.

### Thought 7 — half the queue is bots, and the sale shares the site → per-user limits + isolation

> "A hundred thousand people — but a good fraction of them are bots and ticket scalpers running scripted checkout. And this sale is happening on the same site that serves event listings, account pages, and the band's merch — which must not go down just because one hot seat went on sale."

**Clarifying question #7 — "Who is allowed in, and does the ticketing path share fate with the rest of the site?"**

*Observation that birthed it:* the crowd is not all human, and a hot sale is a load spike that must not become a site-wide outage.

**The fork:**
- **Open door, shared pool** → bots eat the inventory before humans, and the sale's traffic spike exhausts the shared connection pool for everything else.
- **Limit + isolate** → cap requests per user, and give the ticketing path its own bounded resources.

🧰 **Retrieve: `rate limiting` [L4] again (per-user, as a `Distributed rate limiter` [L4] across instances) + `Bulkhead` [L4]** — a per-user cap keeps scripted buyers from monopolizing the queue, and a `Bulkhead` [L4] gives ticketing its own pool so a melted seat store cannot take down account and listing pages. (This is the *second* use of `rate limiting` — once as the global admission door, once as the per-user abuse guard.)

---

## The collapse: tree → diagram

### The tree

```mermaid
flowchart TD
    Seed["<b>Design Ticketmaster / hot-seat booking</b><br/>100k people race for one seat at 10:00<br/>verbs: hold + confirm · one rule: zero double-booking"]

    Seed --> O1["the crowd converges on ONE record<br/>→ the store is stampeded"]
    Seed --> O2["'buy' is really hold → pay → confirm<br/>→ a seat needs a held state"]
    Seed --> O3["the hold is check-then-act<br/>→ 100k read 'free', 100k write 'mine'"]
    Seed --> O4["one hot availability bit vs a shardable order<br/>→ two data shapes"]
    Seed --> O5["confirm is async and retried<br/>→ duplicate confirms"]
    Seed --> O6["the hold can expire mid-confirm<br/>→ a stale writer"]
    Seed --> O7["half the queue is bots, and<br/>the sale shares the site"]

    O1 --> Q1{"Q1: gate before arrival,<br/>or let all 100k in?"}
    Q1 -->|"let all in"| Stampede["store thrashes on one row<br/>connection/lock exhaustion"]
    Q1 -->|"gate (waiting room)"| Waiting["admit in controlled batches,<br/>queue the overflow [scalability × resiliency]"]

    O2 --> Q2{"Q2: atomic sell, or<br/>hold with expiry?"}
    Q2 -->|"atomic sell"| Block["one slow buyer blocks everyone<br/>for the whole payment"]
    Q2 -->|"hold with expiry"| Lock["free → held → sold<br/>held carries a deadline [distributed-theory]"]

    O3 --> Q3{"Q3: how is the claim atomic?"}
    Q3 -->|"read-then-write"| Double["two people both win<br/>double-booking — forbidden"]
    Q3 -->|"compare-and-set"| CAS["'set mine only if free' in one step<br/>exactly one winner [distributed-theory]"]

    O4 --> Q4{"Q4: hot availability bit<br/>in the order DB, or split?"}
    Q4 -->|"same store"| Hotspot["one hot row in a sharded<br/>order DB → hot spot"]
    Q4 -->|"split"| Split["fast KV gate for availability,<br/>relational ledger for orders [database]"]

    O5 --> Q5{"Q5: at-least-once confirm,<br/>or exactly-once effect?"}
    Q5 -->|"naive"| Dup["duplicate confirm → double-charge /<br/>double-sell"]
    Q5 -->|"idempotent"| Idem["dedup on order id<br/>[async × resiliency]"]

    O6 --> Q6{"Q6: trust a stale holder,<br/>or fence it out?"}
    Q6 -->|"trust client"| Lost["expired holder overwrites<br/>a newer claim"]
    Q6 -->|"fencing token"| Fence["confirm carries the lock token;<br/>seat accepts only current [distributed-theory]"]

    O7 --> Q7{"Q7: open door, or<br/>per-user limit + isolation?"}
    Q7 -->|"open"| Abuse["bots eat the inventory;<br/>sale outage cascades site-wide"]
    Q7 -->|"limit + bulkhead"| Guard["per-user rate limit +<br/>isolated ticketing pool [resiliency]"]
```

### The collapsed diagram

```mermaid
flowchart LR
    U["Buyers"] --> LB["Load balancer"]
    LB --> WR["Virtual Waiting Room<br/>(queue · rate limiting)"]
    WR -->|"admit in batches"| BS["Booking Service"]
    BS -->|"hold: SET NX + TTL (CAS)"| R[("Redis<br/>seat locks")]
    BS -->|"confirm: idempotent, fenced"| DB[("Order DB<br/>(relational, system of record)")]
    PS["Payment Gateway"] -->|"callback / retry"| BS
    DB -->|"sold → clear hold"| R
    R -->|"TTL expiry / fencing"| WR
```

Every box exists because a branch required it: the waiting room because the crowd converges on one record; the Redis seat lock because "buy" is a leased hold, not an instant sell; the CAS because the hold is a race; the relational order DB because the durable order is a different shape from the hot availability bit. The seat's three states — `free → held → sold` — are the spine the whole diagram hangs on.

---

## Tool-composition summary

| Fork | Tool retrieved | Level | Why *this* tool |
|---|---|---|---|
| 100k stampede one store | `rate limiting` + `Queue` (virtual waiting room) | L4 / L2 | admit in controlled batches, queue the overflow |
| seat must be held, not sold | `Distributed locking` on `Redis` + `TTL / lease` | L4 / L5 / L1 | a lock that auto-expires on crash or abandon |
| the hold is a race | `Compare-and-set (CAS)` (+ `Single-key atomic ops`) | L3 | exactly one of 100k claims wins |
| hot bit vs order record | `Key-Value store` / `In-memory store` + `Relational database (SQL)` — `Polyglot persistence` | L4 | fast single-key gate, durable sharded ledger |
| confirm is retried | `idempotency key` + `Atomic transaction (effect + dedup)` | L1 / L3 | dedup so a retried confirm is a no-op |
| hold expires mid-confirm | `Fencing token` (+ `Lease / failure detector`) | L1 | reject stale/expired writers |
| bots + site isolation | `rate limiting` (2nd) + `Bulkhead` | L4 | per-user cap + isolate the ticketing pool |

---

## Rote traps to avoid

- ❌ Opening with "we'll use Redis + Kafka + a queue" before observing that 100k people race for *one seat* — the seat is a single contended resource, and it is that fact that forces the lock, the CAS, and the admission queue.
- ❌ Saying "optimistic locking" as a buzzword without naming the primitive — the atomic claim is a **compare-and-set** (`SET NX` / conditional `UPDATE` / `SELECT ... FOR UPDATE`), not a vibe.
- ❌ Treating "buy" as one atomic transaction — it is a **leased hold** then a confirm, and the hold's expiry is what makes abandoning it safe.
- ❌ Modeling a seat as a decrementable inventory count — a seat is one *identified* record, and the race is on *that record*, not on a counter.
- ❌ Putting the availability bit and the order ledger in one store/shard — the hot seat key would melt the order DB.
- ❌ Forgetting the hold can expire while the winner is still paying — without a **fencing token**, a late confirm double-sells the seat to the next buyer.
