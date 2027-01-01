# Fundamental Theorems (CAP & PACELC)

> **Objective**: Understand why no distributed system can have it all — and how to state the exact trade-off you are making, both during a network partition (CAP) and in normal operation (PACELC).

🔙 [Back to Distributed Systems Theory](../README.md)

---

## CAP Theorem

- **`Consistency` (C)**: every read returns the most recent write — the system behaves like a single copy of the data (`single-copy semantics`); all nodes see the same value at the same time.
- **`Availability` (A)**: every request received by a non-failed node gets a non-error response — the system keeps answering even if some nodes are unreachable.
- **`Partition Tolerance` (P)**: a **partition** is a network failure that splits the nodes into groups that cannot talk to each other — messages are dropped, delayed indefinitely, or a link/switch/datacenter connection dies. The nodes on each side of the split are alive and working; they just can't reach each other (unreachable ≠ dead). **Partition tolerance** is the system's ability to *keep functioning in that situation*:
    - the system continues to operate despite arbitrary message loss / network failure between nodes — it does not require a reliable network to make progress.
- **Why "CA is impossible" on a physical network**: partitions are *not optional* in an asynchronous network — messages can always be delayed or dropped, so you must design for `P`. When a partition actually happens, the nodes on one side of the split cannot talk to the other side, so a node holding a write must pick one of two behaviors:
  - **Answer the request anyway** → it may return data the other side never saw → violates `C` (this is the `A` choice), or
  - **Refuse to answer / refuse the write** until it can coordinate → it stays consistent but the request fails → violates `A` (this is the `C` choice).
  - You cannot do both at the same instant, so during a partition the system is either `CP` or `AP` — never `CA`.
- **The common misreading**: CAP is *not* "pick 2 of 3 always". When there is **no partition**, `C` and `A` coexist happily — the trade-off only bites **during/after a partition**. So the real question a designer answers is: *"when the network splits, do I fail requests or serve possibly-stale data?"*
- **`CP` systems** (e.g., `HBase`, `ZooKeeper`, `Raft`/`Paxos`-based stores): **reject writes when a quorum is lost** — they prefer consistency and pay with temporary unavailability. Example: a leader-elected store refuses writes until it can confirm a majority.
  - **What a quorum is**: the minimum number of nodes that must agree before an operation is considered valid — almost always a **strict majority** (more than half): `2` of `3`, `3` of `5`, `4` of `7`.
  - **Why *majority* specifically (and not "all nodes" or "any one node")**: any two majorities **overlap in at least one node** — e.g., two different `2`-node majorities of a 3-node cluster always share a node. This intersection is what prevents **split-brain**: two conflicting decisions can never both "win", because each needs its own majority, and the two majorities would have to disagree on the overlapping node. A majority is also the *smallest* such set, which is exactly what makes the system fault-tolerant — it survives up to `N/2` failed/unreachable nodes, so a 3-node cluster tolerates 1 failure, a 5-node cluster tolerates 2.
  - **What "quorum loss" means**: during a partition, the nodes on one side of the split may hold **fewer than a majority** (e.g., a 3-node cluster splits `2 + 1` — the lone node, or any side with `1` node, is below the `2/3` quorum). That side **cannot gather enough acks to confirm anything**, so it rejects writes — this is the "temporary unavailability" a `CP` system pays, and it's the `C` choice from the bullet above (refuse to answer rather than answer inconsistently).
  - **What "confirm a majority" means**: in a leader-based store, the leader counts **its own acknowledgment plus acks from enough peers** before declaring a write committed/durable — e.g., in 3-node Raft, the leader needs its own ack + 1 follower (`2/3`), not both followers. A write is only "confirmed" once a majority has durably stored it.
  - **Why this guarantees safety (not just orderliness)**: a committed write has been durably stored on a majority of nodes, and any *future* majority must intersect that first one — so whatever becomes the next leader (or any new decision) is guaranteed to have seen the committed write. This is how a `CP` store can promise that **a committed write is never lost or silently overwritten**, even across leader changes and partitions.
  - **Reads on the majority side still work**: "rejects writes" does not mean the whole system is down — the side holding the majority (with the leader) keeps serving **reads and consistent writes**; only the minority side is frozen. Availability is reduced, not destroyed.
- **`AP` systems** (e.g., `Cassandra`, `DynamoDB`, `CouchDB`): **accept writes everywhere** and sync later — they prefer availability and pay with eventual, sometimes divergent, data. Example: a write accepted on one node propagates to the rest once connectivity returns.
- **Brewer's 2012 nuance — "CAP Twelve Years Later"**: the partition itself is just the trigger; what matters is **recovery** — how long the system stays in the partition state and how gracefully it reconciles (e.g., how fast nodes resync and merge conflicts after the link heals). The theorem is best read as *"during a partition, choose C or A; and design the recovery so the damage window is small."*
- **Analogy** — *two engineers, one crackly walkie-talkie*: two engineers keep a shared project notebook, but can only talk over a walkie-talkie that dies during storms. When the storm hits (**partition**), they must choose: keep working independently and let the notebooks diverge (`AP`), or refuse to record anything new until they can agree (`CP`). When the weather clears, they pick a sync cadence — syncing constantly is slower but never divergent, syncing rarely is fast but risks stale notes.

---

## PACELC Theorem

- **Full form**: **If Partition (P) → trade-off between Availability (A) and Consistency (C); Else (E) → trade-off between Latency (L) and Consistency (C).**
- **Why PACELC extends CAP**: CAP only covers the *partitioned* case — it says nothing about what a system should do when the network is healthy, which is where systems actually spend ~99.9% of their time. PACELC **forces you to state the non-partitioned trade-off explicitly** too, so the full answer for any store is two declarations: "AP" (what I do under partition) **and** "EL/EC" (what I do normally).
- **`DynamoDB`**: `AP` + `EL` — under partition it favors availability; in normal operation it favors low-latency **eventually-consistent reads** (with strongly-consistent reads available as a slower opt-in).
- **`Cassandra` tunable consistency**: the `QUORUM` vs `ONE` knob is literally a `C`-vs-`L` knob — `QUORUM` reads/writes wait for a majority (consistent, slower), `ONE` answers from a single replica (fast, possibly stale).
- **`MySQL` synchronous vs asynchronous replication**: synchronous replication blocks the commit until the replica acks (consistent, higher latency); asynchronous replication commits locally and lets the replica catch up (fast, but reads on the replica can be stale).
- **Analogy** — *the same two engineers, clear weather*: with the walkie-talkie working (no partition, the "E" branch), the engineers decide **how often to sync** — syncing before every note keeps both notebooks identical but slows every task (low latency is sacrificed for consistency, `EC`); syncing once a day is fast but one engineer may act on outdated info (`EL`). PACELC is the reminder that they must make *this* choice even when nothing is broken.

---

## Code Demos

- **[`code/cap`](code/cap/main.go)** — a deterministic 2-node replicated key-value store (`node A` ↔ `node B` over a `linkUp` flag). It runs the same writes in **CP mode** (write needs a quorum of both nodes → **REJECTED** when the link is down) and **AP mode** (write **ACCEPTED locally**, queued, then synced on `[heal]`). The trace shows reads diverging during the partition and converging after recovery.
  - Run: `cd code && go run ./cap`
- **[`code/pacelc`](code/pacelc/main.go)** — simulates the non-partitioned ("Else") trade-off: 20 seeded-random writes to 2 replicas under **STRONG** (wait for both acks: higher latency, always consistent) vs **ASYNC** (local ack only: lower latency, replica catches up later, reads may be stale). Prints a latency / stale-read comparison table and a concluding line mapping the numbers to PACELC's `E → L-vs-C`.
  - Run: `cd code && go run ./pacelc`

---

# Appendix

- **Eric A. Brewer** (2000). *Towards Robust Distributed Systems* (PODC keynote, original CAP talk). https://people.eecs.berkeley.edu/~brewer/PODC2000.pdf
- **Seth Gilbert, Nancy Lynch** (2002). *Brewer's Conjecture and the Feasibility of Consistent, Available, Partition-Tolerant Web Services* (ACM PODC). https://dl.acm.org/doi/10.1145/564585.564601
- **Eric A. Brewer** (2012). *CAP Twelve Years Later: How the "Rules" Have Changed* (IEEE Computer). https://ieeexplore.ieee.org/document/6133253
- **Daniel Abadi** (2012). *Consistency Tradeoffs in Modern Distributed Database System Design* (IEEE Computer; PACELC introduced). https://www.computer.org/csdl/magazine/co/2012/02/mco2012020037/13rRUx0DQxp
- **Martin Kleppmann** (2017). *Designing Data-Intensive Applications* — Chapter 9 (Consistency and Consensus). https://dataintensive.net/
