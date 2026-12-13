# Google Docs (Collaborative Text Editing) — Thought Tree

🔙 [Back to Problem Solutions & Thought Trees](./README.md) · [Back to the tool catalog](./tool-catalog.md)

> **Problem (verbatim, thin)**: "Design Google Docs (collaborative text editing)."

That is the whole brief — seven words. The trap is to hear "Docs" and start drawing storage boxes. Storage is the easy half; the whole product is the concurrency problem.

---

## Contents

1. [Seed — observe, don't abstract](#seed--observe-dont-abstract)
2. [The thought stream (with tool retrieval)](#the-thought-stream-with-tool-retrieval)
   - [Thought 1 — my keystroke reaches the other editor live → the transport is two-way](#thought-1--my-keystroke-reaches-the-other-editor-live--the-transport-is-two-way)
   - [Thought 2 — many editors mutate the same text at once → the document is a replica, not a lock](#thought-2--many-editors-mutate-the-same-text-at-once--the-document-is-a-replica-not-a-lock)
   - [Thought 3 — two edits to the same position at once must converge → the core](#thought-3--two-edits-to-the-same-position-at-once-must-converge--the-core)
   - [Thought 4 — a colored cursor with a name floats beside the text → presence](#thought-4--a-colored-cursor-with-a-name-floats-beside-the-text--presence)
   - [Thought 5 — I edit on a plane, then reconnect → offline-first merge](#thought-5--i-edit-on-a-plane-then-reconnect--offline-first-merge)
   - [Thought 6 — a document is not replayed from keystroke zero → snapshotting](#thought-6--a-document-is-not-replayed-from-keystroke-zero--snapshotting)
   - [Thought 7 — a fresh editor opens the doc and gets the text now → the read path](#thought-7--a-fresh-editor-opens-the-doc-and-gets-the-text-now--the-read-path)
3. [The collapse: tree → diagram](#the-collapse-tree--diagram)
4. [Tool-composition summary](#tool-composition-summary)
5. [Rote traps to avoid (the anti-checklist)](#rote-traps-to-avoid-the-anti-checklist)

---

## Seed — observe, don't abstract

> "Before a single box, what *is* this thing? I open a document, and two of us type into the **same document** at the **same time**. My keystrokes appear on their screen as I type, theirs appear on mine, and if I shut the laptop on a plane and reopen it later, my offline edits have folded into the exact text they now see. So the verbs are **type** (an edit), **see** (the other editor's edit appearing live), and **converge** (we both end at one identical text). The thing being designed is not 'a document sitting in a database' — it is two people mutating one shared text simultaneously, with **no central lock**, and both copies still agreeing. The core is the concurrency/merge problem, not the storage."

Two things to hold: **type / see / converge** are the verbs; and the hard part is that *converge* must happen **without a lock** while two people type at once.

---

## The thought stream (with tool retrieval)

### Thought 1 — my keystroke reaches the other editor live → the transport is two-way

> "Look at the verb **see**. The other editor's keystroke does not sit somewhere waiting for me to refresh — it *appears* on my screen as they type it. So both sides are sending at will, continuously, in real time. That is not a request/response shape; it is a single two-way channel where either end can fire a tiny event at any moment."

**Clarifying question #1 — "How does one editor's keystroke reach the other — poll, or a persistent two-way channel?"**

*Observation that birthed it:* typing is continuous and latency-sensitive — each keystroke is a small event that must arrive in well under 100 ms, from *either* side.

**The fork:**
- **Poll** → each client asks "anything new?" on a timer. Every keystroke lands late by up to the interval, and two busy editors hammer the server with empty polls.
- **Persistent two-way channel (WebSocket)** → both sides send at will down one open channel; a keystroke arrives the instant it is typed. Now the server holds a long-lived connection per editor — a **networking** and **scalability** cost in its own right.

🧰 **Retrieve: `WebSocket` [L3]** — "one two-way channel where both sides send at will," the catalog's own note says *for collaborative editing*. The transport fell out of the verb **see**; it was never a box I decided to add.

### Thought 2 — many editors mutate the same text at once → the document is a replica, not a lock

> "Two people type at the same time *without waiting for each other*. If I put a single authoritative copy behind a lock, then every keystroke would have to acquire the lock, apply, and release — and one of the two editors would be frozen while the other typed. But the product visibly does not freeze either of them. So the document is not one guarded copy; it is a **value that every editor holds and mutates**, and the copies are kept in agreement after the fact."

**Clarifying question #2 — "Is the document a single authoritative copy behind a lock, or a replicated value every editor owns?"**

*Observation that birthed it:* two live editors never block each other — so there is no serializing lock in the typing path.

**The fork:**
- **Single-leader + lock** → trivial to reason about, but a lock in the keystroke path is exactly the thing the product refuses to do.
- **Multi-leader replication** → every editor's client holds a live replica it can write freely; replicas reconcile in the background. This is the shape the whole design stands on.

🧰 **Retrieve: `Multi-leader replication` [L4]** — "multiple nodes accept writes and replicate leader-to-leader," and the catalog names its home turf as *collaborative editing* (and offline-first). Every editor is a leader over its own replica.

### Thought 3 — two edits to the same position at once must converge → the core

> "Now the hard one, and the reason this problem exists. If I insert 'A' after the word 'the' at the exact moment you insert 'B' after the *same* 'the', we now have two different futures. If I naively apply your op then mine, and you apply mine then yours, we get **two different texts** — the copies diverge, and 'converge' is a lie. So the whole design hangs on one question: how do two concurrent edits to the *same spot* become the same text on every replica, without anyone going through a lock?"

**Clarifying question #3 — "How do concurrent edits to the same position converge — last-writer-wins, operational transformation, or a CRDT?"**

*Observation that birthed it:* two cursors can land on the same character at the same time, and naive apply order produces different text per replica — the "converge" promise collides with concurrency (rule 6).

**The fork:**
- **Last-write-wins** → newest timestamp replaces; one editor's keystroke is silently destroyed. Fatal the moment two live cursors overlap.
- **Operational Transformation (OT)** → an incoming op is *transformed against* the ops already applied, so both sides reach one agreed order. Proven in production (Google Docs' ancestor, Wave), but it leans on a central server (or a careful peer protocol) to sequence.
- **CRDT** → each character (or position) carries a stable identity, and the merge operation is **commutative and convergent by construction** — replicas agree with no server arbitration at all.

🧰 **Retrieve: `Merge / CRDT` [L4] vs Operational Transformation (OT) [L4]** — the fork *is* a tool choice. Open the CRDT box and it is **`State-based CRDT` [L4]** (replicas exchange state and merge over a **`Join semilattice` [N]**) or **`Operation-based CRDT` [L4]** (broadcast commutative ops), built from **`LWW register` [L2]** (value + timestamp) and **`Version vector` [L2]** (per-replica counters that tell "happened-before" from "concurrent"). OT is the sibling strategy — rebase, don't merge.

### Thought 4 — a colored cursor with a name floats beside the text → presence

> "There is more on the screen than text: a colored cursor with your name next to it, moving live. That is not an edit, and it is not durable — it is **presence**: who is here *right now*, and where. A cursor move is a fact that must fan out to every editor instantly, yet it is fine to *lose* one — a missed cursor position self-corrects a hundred milliseconds later."

**Clarifying question #4 — "Do we show who else is in the document and where (presence), or is collaboration invisible?"**

*Observation that birthed it:* the UI shows names and moving colored cursors — a live, ephemeral, per-document fact that is *not* part of the document.

**The fork:**
- **No presence** → editors type blind; collaboration works but feels empty.
- **Presence** → an ephemeral "who is here" register per document, fanned out to every editor. Crucially, it is the **lossy** channel — the *opposite* guarantee from the edit channel in Thought 1.

🧰 **Retrieve: `Redis Pub/Sub` [L4] + `Redis` [L5] + `TTL/lease` [L1]** — `Redis` holds the per-document presence set keyed by doc ID, each entry a **`TTL/lease` [L1]** heartbeat so a crashed editor's cursor expires on its own; `Redis Pub/Sub` (at-most-once fan-out) broadcasts cursor moves, where dropping one is harmless. Edits travel a *durable* channel; cursors travel a *lossy* one — two channels, two guarantees.

### Thought 5 — I edit on a plane, then reconnect → offline-first merge

> "The doc accepts my keystrokes with no connection, and folds them in when I land. So 'type' cannot mean 'send to the server, or fail'. It must mean: apply the edit to my **local replica immediately**, queue the op, and ship it when the network returns. Offline editing is not a feature bolted on later — it is the same multi-leader replica from Thought 2, just with a longer, disconnected gap."

**Clarifying question #5 — "Must editing work offline and merge later, or is a live connection required?"**

*Observation that birthed it:* people edit on planes — the product keeps accepting keystrokes with no server, so the client must apply and buffer locally.

**The fork:**
- **Online-only** → a dropped connection blocks typing; the product's core promise breaks exactly where users need it.
- **Offline-first** → the client holds a local replica (Thought 2), applies ops locally, and **replays** them on reconnect. The buffered ops are a queue, and a redelivered batch must not double-apply.

🧰 **Retrieve: `idempotency key` [L1] + `Event log / message queue` [L4]** — every edit op carries a unique id so a retried batch is deduplicated, and the buffered ops drain through a durable queue. Notice this re-enters the CRDT branch from Thought 3: a **state-based merge needs no central server** to resolve, which is precisely why CRDT is the offline-friendly pick.

### Thought 6 — a document is not replayed from keystroke zero → snapshotting

> "Follow the data (rule 3). What *is* the document, really? It is a sequence of edits — and after a year of collaboration, that sequence is millions of ops. Nobody opens the doc by replaying a million keystrokes. So the edit history must be **checkpointed**: a periodic snapshot of the current text, with only the tail of ops replayed on top."

**Clarifying question #6 — "Is the text rebuilt by replaying every edit from the start, or checkpointed periodically?"**

*Observation that birthed it:* the op history grows without bound, and replay-from-zero is O(history) every time anyone opens the doc.

**The fork:**
- **Replay-from-zero** → simple, but opening a long-lived document gets slower forever.
- **Snapshot + tail** → periodically freeze the current text; load the snapshot and replay only the ops after it.

🧰 **Retrieve: `Snapshot` [L2] + `Event log` [L2] + `Replay` [L3]** — the document's history is an append-only **`Event log` [L2]** of ops; a **`Snapshot` [L2]** is "a periodic state checkpoint that mitigates event-store growth," and **`Replay` [L3]** applies the tail on top. This is the *storage-flavored* tail of the tree — note it arrived only after the concurrency core was settled.

### Thought 7 — a fresh editor opens the doc and gets the text now → the read path

> "A third person clicks the link. They do not join the live session and replay history — they see the *current text immediately*. So there is a read path that serves the latest **snapshot + tail** as a plain document, distinct from the live edit stream. The canonical text is a **document** (self-contained, mutable), while the source of truth behind it is the op log."

**Clarifying question #7 — "What does a fresh editor load — the live op stream, or the canonical document?"**

*Observation that birthed it:* opening an existing doc is instant and shows current text, not a fast-forward of history — so a ready-made document exists to be served.

**The fork:**
- **Serve from the op log** → every open replays from the latest snapshot anyway; slow and needless for a reader who never edits.
- **Serve the canonical document** → the latest snapshot (or a materialized head) is handed over immediately, and the editor joins the live stream only to keep receiving changes.

🧰 **Retrieve: `Document store` [L4]** — a self-contained hierarchical document (the current text + metadata) is the *read* shape, while the op log is the *write* shape. This is the same bytes-vs-record split Google Drive faces, but here it is *downstream* of the concurrency decision — storage never drove this design.

---

## The collapse: tree → diagram

The diagram is the conclusion of the tree, not its start. Once the branches are decided (WebSocket transport, multi-leader replicas, CRDT/OT convergence, lossy presence, offline replay with dedup, snapshot + tail, a document read path), the architecture is just those choices collapsed into boxes:

```mermaid
flowchart LR
    A["Editor A<br/>(local replica, offline-first)"] -->|"WebSocket: edit ops"| G["Collab Gateway<br/>(holds the doc session)"]
    B["Editor B<br/>(local replica)"] -->|"WebSocket"| G
    G --> S["Merge Service<br/>(OT / CRDT convergence)"]
    S --> L[("Op Log<br/>append-only edit stream")]
    L --> Sn[("Snapshot Store<br/>periodic checkpoint")]
    Sn --> D[("Document Store<br/>canonical text, read path")]
    S -->|"rebroadcast merged op"| G
    G -->|"push op"| A
    G -->|"push op"| B
    S --> P[("Presence<br/>Redis Pub/Sub, TTL heartbeat")]
    P -->|"cursor moves (lossy)"| G
```

Every box exists because a branch required it: the gateway because **see** is a live two-way push; the merge service because **converge** without a lock is the whole problem; the op log + snapshot because the document is an edit sequence that must be checkpointed; the document store because readers want current text, not history; the presence store because the floating cursor is a *lossy* fact, not a durable edit.

---

## Tool-composition summary

| Fork | Tool retrieved | Level | Why *this* tool |
|---|---|---|---|
| keystroke reaches the other editor live | **WebSocket** | L3 | one two-way channel, both sides send at will |
| many edit one text, no lock | **Multi-leader replication** | L4 | every editor holds a writable replica |
| two edits at one spot converge | **Merge / CRDT** vs **Operational Transformation (OT)** | L4 | merge-by-construction vs rebase-the-op |
| (CRDT internals) | **State-based / Operation-based CRDT**, **Join semilattice**, **LWW register**, **Version vector** | L4 / L4 / N / L2 / L2 | the pieces a CRDT is built from |
| colored cursors + names | **Redis Pub/Sub** + **Redis** + **TTL/lease** | L4 / L5 / L1 | lossy fan-out, ephemeral store, heartbeat expiry |
| edit offline, merge later | **idempotency key** + **Event log / message queue** | L1 / L4 | dedup redelivered ops; buffer the offline stream |
| doc not replayed from zero | **Snapshot** + **Event log** + **Replay** | L2 / L2 / L3 | checkpoint, then replay only the tail |
| fresh editor reads current text | **Document store** | L4 | serve the canonical head, not the history |

---

## Rote traps to avoid (the anti-checklist)

- ❌ Opening with "we'll store docs in Postgres / S3" — storage is the *easy* half; the product is two people editing one text at once and still agreeing.
- ❌ "WebSocket + Redis Pub/Sub + CRDT" recited before observing that **see** is a live push, **converge** is a no-lock merge, and **presence** is a lossy fact.
- ❌ Modeling the document as one authoritative copy with a lock — a lock in the keystroke path is exactly the freezing the product refuses to do.
- ❌ "Last-writer-wins is fine" — two overlapping cursors mean LWW silently destroys one editor's keystroke.
- ❌ Treating cursor presence and edits on the same channel — an edit must never be dropped; a cursor move may be. Two guarantees, two tools.
- ❌ Forgetting offline editing is the *same* multi-leader replica, not a bolt-on — and that CRDT's server-free merge is what makes offline reconnection clean.
- ❌ Serving a reader by replaying the op history — the read path hands over a snapshot + tail, not a fast-forward.
