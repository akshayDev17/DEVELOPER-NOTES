# Stock Exchange (Low-Latency Trading Engine) — Thought Tree

🔙 [Back to Problem Solutions & Thought Trees](./README.md) · [Back to HLD master](../../README.md)

> **Problem (verbatim, thin)**: "Design a stock exchange / low-latency trading engine."

---

## Contents

1. [Seed — observe, don't abstract](#seed--observe-dont-abstract)
2. [The thought stream (with tool retrieval)](#the-thought-stream-with-tool-retrieval)
   - [Thought 1 — "exchange" means buy meets sell → a matching engine, and the engine is an order book](#thought-1--exchange-means-buy-meets-sell--a-matching-engine-and-the-engine-is-an-order-book)
   - [Thought 2 — "microsecond" latency → the book lives in RAM, not on disk](#thought-2--microsecond-latency--the-book-lives-in-ram-not-on-disk)
   - [Thought 3 — everyone must agree on the sequence → one writer stamps the order](#thought-3--everyone-must-agree-on-the-sequence--one-writer-stamps-the-order)
   - [Thought 4 — "priority" is a rule, not a given → price-time priority matching](#thought-4--priority-is-a-rule-not-a-given--price-time-priority-matching)
   - [Thought 5 — a microsecond match can't afford the kernel → bypass the network stack](#thought-5--a-microsecond-match-cant-afford-the-kernel--bypass-the-network-stack)
   - [Thought 6 — the day must replay identically → the events are the truth, the book is derived](#thought-6--the-day-must-replay-identically--the-events-are-the-truth-the-book-is-derived)
   - [Thought 7 — determinism must survive a crash → durability, batched so it doesn't kill latency](#thought-7--determinism-must-survive-a-crash--durability-batched-so-it-doesnt-kill-latency)
3. [The collapse: tree → diagram](#the-collapse-tree--diagram)
4. [Tool-composition summary](#tool-composition-summary)
5. [Rote traps to avoid](#rote-traps-to-avoid)

---

## Seed — observe, don't abstract

> "Before a single box, what *is* this thing? A trader submits 'buy', another submits 'sell', and the exchange must **pair** them into a trade in **microseconds** — under a **strict total order** (best price first, earliest first) that is **fully deterministic**, so the whole day can be replayed bit-for-bit. That means the core is a **matching engine** built from an **in-memory order book**, a **single-writer sequencer**, and **event-sourced determinism** — and it is *not* scale: the hard case is one hot instrument, not ten thousand."

Three things to hold: the verb **pair** (buy meets sell), the **strict total order** (price-time priority), and **determinism** (replay). Notice what is *absent*: this is not a "shard across thousands of users" problem — it is one hot instrument that must be matched in microseconds with an order everyone agrees on.

---

## The thought stream (with tool retrieval)

### Thought 1 — "exchange" means buy meets sell → a matching engine, and the engine *is* an order book

> "Look at the verb. An exchange does not just record trades that happened somewhere else — it *makes* them happen. A buy order and a sell order are two opposite streams, and the moment they can agree on a price, they must be paired. So there is a point where resting orders — the ones that have not matched yet — have to *live*, arranged so that 'find the best counterparty' is a constant-time peek, not a scan."

**Clarifying question #1 — "Is the core a matching engine that pairs orders, or a ledger that records trades after the fact?"**

*Observation that birthed it:* two opposite flows (buy / sell) must be joined, which only happens if resting orders are held and searched.

**The fork:**
- **Passive ledger** → you'd record trades someone else matched — but there *is* no one else; the exchange is the point of execution, so this is an empty branch.
- **Matching engine** → resting buy and sell orders are held in a **book** and paired by price.

🧰 **Retrieve: in-memory order book [L2]** — two sorted price levels (bids descending, asks ascending) held by a **Skiplist [L2]** / **B+Tree [L2]**; the container that turns "find the best counterparty" into a peek at the top of each side.

### Thought 2 — "microsecond" latency → the book lives in RAM, not on disk

> "'Low-latency' is the whole constraint, and it is brutal. A single disk seek or a general-purpose database round-trip is measured in *milliseconds* — three orders of magnitude too slow. The order book has to be in the machine's memory, in the same process that matches, so a match is a few CPU cycles, not an I/O."

**Clarifying question #2 — "Where does the order book live — in memory, or in durable storage?"**

*Observation that birthed it:* the microsecond budget rules out any seek, any DB, any general network hop on the match path.

**The fork:**
- **Durable store (DB / disk)** → correct on crash, but millisecond latency — it fails the one hard requirement.
- **In memory** → sub-microsecond access; durability moves *off* the match path (see Thought 7).

🧰 **Retrieve: In-memory store [L4]** — RAM-resident storage for sub-ms latency; this is the *why* behind "in-memory" in the order book's name, and it composes with the [L2] book.

### Thought 3 — everyone must agree on the sequence → one writer stamps the order

> "Price-time priority means *order is load-bearing*. Two orders that 'arrive at the same time' still have to occupy two distinct positions in one canonical sequence, and every downstream observer — the matcher, the replay, the audit — must see the *same* sequence. If two threads or two machines write to the book concurrently, 'who was first' becomes a race with no true answer. So there must be exactly one place where an order is given its position in the sequence."

**Clarifying question #3 — "Do many writers race to update the book, or does one writer serialize every order first?"**

*Observation that birthed it:* a strict total order cannot be *reconstructed* from concurrent writers — it must be *imposed* by one writer before anything else reads the order.

**The fork:**
- **Concurrent writers** → the arrival order is a race, so the total order is not deterministic — replay and audit diverge.
- **Single-writer sequencer** → one process assigns every order a global, monotonically increasing sequence number before matching; the book is updated by that one writer.

🧰 **Retrieve: single-writer sequencer [L3]** — a deterministic procedure that stamps a global sequence number per order (the guarantee it buys is **Sequential consistency [N]**; it is the same "one writer" shape as **Single-leader replication [L4]**, but at the in-process grain).

### Thought 4 — "priority" is a rule, not a given → price-time priority matching

> "'Priority' has to be *defined*. The exchange's contract is: the best price wins, and among orders at the same price, the earliest one wins. That is a deterministic rule — but only if 'earliest' means the sequencer's number from Thought 3. Without a time tie-breaker, two orders at the same price could fill in any order, and the day would no longer replay."

**Clarifying question #4 — "What decides which resting order fills first — price, time, or both?"**

*Observation that birthed it:* "priority" is unspecified in the thin problem, and it is exactly the rule that makes matching deterministic.

**The fork:**
- **Undefined / price-only** → two orders at the same price fill nondeterministically — breaks replay.
- **Price, then time** → sort by price; tie-break by the sequencer's arrival number, so the same input always fills the same way.

🧰 **Retrieve: price-time priority matching [L3]** — a deterministic procedure: best price first, then FIFO by arrival sequence (**FIFO queue [L2]** / **Queue [L2]** per price level), with the sequencer's number as the tie-breaker.

### Thought 5 — a microsecond match can't afford the kernel → bypass the network stack

> "The engine is fast, but orders still have to *reach* it. A general-purpose kernel network stack pays for every packet with a syscall, an interrupt, and a copy into user space — overhead that eats a microsecond budget whole. So the ingest path has to go *around* the kernel, not through it."

**Clarifying question #5 — "How do orders reach the engine fast enough — through the OS network stack, or around it?"**

*Observation that birthed it:* the same microsecond constraint that forced RAM now forbids the kernel's per-packet cost on ingest.

**The fork:**
- **Kernel stack (TCP [L3])** → reliable and general, but its syscall/interrupt/copy path is too slow for the hot path.
- **Kernel-bypass** → user-space packet processing (or RDMA / `io_uring`) polls the NIC directly, avoiding interrupts and copies.

🧰 **Retrieve: kernel-bypass networking [L3]** — user-space processing of packets at the transport grain (it *replaces* the kernel's **TCP [L3]**/**UDP [L3]** path for the ingest leg), so the network does not become the latency floor.

### Thought 6 — the day must replay identically → the events are the truth, the book is derived

> "'Full determinism so the day can be replayed' is the quietest clause and the most expensive one. It means the current order book is *not* the source of truth — it is a *derived* state. The source of truth is the ordered sequence of order events, because only that sequence can be re-run to rebuild any moment of the day. If the truth were the book, a crash would lose the history; if it were events *and* a separate book, they could disagree."

**Clarifying question #6 — "Is the current book the source of truth, or the ordered sequence of events that built it?"**

*Observation that birthed it:* replay is only possible if the history is kept as a re-runnable stream, so the book must be a projection of that stream.

**The fork:**
- **Store the state (the book)** → simple, but the history is gone the moment the book changes — no replay, no audit.
- **Store the events** → the append-only sequence is authoritative; the book is rebuilt by replaying it.

🧰 **Retrieve: Event Sourcing [L4] + Replay [L3]** — the ordered **Event log [L2]** (a **Commit log [L2]** / **WAL [L2]**) is the source of truth; the in-memory book is a **Projection [L2]** rebuilt by re-running events.

### Thought 7 — determinism must survive a crash → durability, batched so it doesn't kill latency

> "Replay only works if the event log is actually *durable and ordered* — otherwise a crash loses or reorders the sequence and the 'determinism' was an illusion. But durability is the enemy of microseconds: an `fsync` per order would add a disk latency to every single match. So durability has to be real *and* amortized."

**Clarifying question #7 — "When is an order considered committed — before or after it is durable, and how do we pay for that durability?"**

*Observation that birthed it:* the event log is the truth, so it must survive a crash — yet per-order durability would reintroduce the millisecond latency Thought 2 just removed.

**The fork:**
- **fsync every order** → fully durable, but a disk sync per match destroys the microsecond budget.
- **Batch the sync** → many orders share one disk sync, so durability is real but amortized.

🧰 **Retrieve: Group commit [L3] + fsync [L3]** — batch N orders into one `fsync` to pay one disk sync per batch instead of per order; **Snapshot [L2]** later bounds replay length once the event log grows.

---

## The collapse: tree → diagram

```mermaid
flowchart LR
    T["Trader"] -->|"order"| GW["Ingest / Gateway<br/>(kernel-bypass networking)"]
    GW --> SQ["Sequencer<br/>(single writer — global sequence #)"]
    SQ --> ME["Matching Engine<br/>(price-time priority)"]
    ME --> OB[("In-Memory Order Book<br/>(sorted bid / ask levels)")]
    SQ --> LOG[("Event Log / WAL<br/>(ordered, durable)")]
    LOG -->|"replay rebuilds"| OB
    LOG -->|"group commit + fsync"| D[("Journal on disk")]
```

Every box exists because a branch required it: the **sequencer** because the total order must be imposed by one writer; the **matching engine** because "exchange" means pair, not record; the **in-memory book** because the pair happens in microseconds; the **event log** because the day must replay; and the **group-commit journal** because that replay has to survive a crash without paying a sync per order. Kernel-bypass on ingest keeps the network from becoming the floor.

---

## Tool-composition summary

| Fork | Tool retrieved | Level | Why *this* tool |
|---|---|---|---|
| buy must meet sell | in-memory order book (Skiplist / B+Tree price levels) | L2 | container that pairs a buy with the best sell |
| microsecond latency | In-memory store | L4 | RAM-resident, sub-ms access on the match path |
| who decides the sequence | single-writer sequencer | L3 | one writer imposes the global, deterministic order |
| which order fills first | price-time priority matching (FIFO queue per level) | L3 / L2 | deterministic: best price, then earliest arrival |
| the microsecond ingest path | kernel-bypass networking | L3 | skip the kernel's interrupt/copy cost |
| the day must replay | Event Sourcing + Replay (Event log / Commit log / WAL) | L4 / L3 | events are the source of truth; the book is a Projection [L2] |
| durability without killing latency | Group commit + fsync (Snapshot to bound replay) | L3 / L2 | one sync per batch, not per order |

---

## Rote traps to avoid

- ❌ Opening with "we'll shard by symbol and scale out" — the hard case is **one hot instrument**; scale is a distraction, the single-writer total order is the problem.
- ❌ Modeling the book as a flat hash map of orders and "sorting when needed" — the book is **two sorted price levels**; price-time priority needs the sort *inside* the container, not a scan per match.
- ❌ Letting concurrent writers update the book and "resolve conflicts later" — the total order must be **imposed** by one sequencer before matching, never reconciled after the fact.
- ❌ Confusing "matching" with "a trade happened" — the exchange *executes* by pairing resting orders; it is not a ledger that records trades made elsewhere.
- ❌ Treating replay as an optional audit feature — **determinism is what makes the day replayable**; the event log is the source of truth and the book a derived projection.
- ❌ `fsync` per order (milliseconds creep back in) or never `fsync` (replay is an illusion) — **group commit** amortizes the sync so durability is real without destroying the latency budget.
