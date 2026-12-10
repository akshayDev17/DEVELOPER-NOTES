# Consistency Models

> **Objective**: Master the consistency spectrum — from **linearizability** (the strongest practical model, and the realistic form of strict consistency) down to **eventual consistency** — and the conflict-resolution techniques (**LWW**, **vector clocks**, **CRDTs**) that let distributed systems trade strict ordering for availability and low latency.

🔙 [Back to Distributed Systems Theory](../README.md)

---

## Linearizability / Strict Consistency

- **Core guarantee**: every read sees the **latest completed write** — the system behaves as if there is a **single global copy** of the data that all operations act on.
- **Atomicity of operations**: each operation appears to take effect **atomically at a single point in time** — its *linearization point* — and that point must lie **between the operation's start and end**.
- **Real-time ordering is preserved**: if operation A completes before operation B *starts*, then B must see A's effect — the single global order respects **real-time boundaries** (a read that overlaps a write may legally see the old or new value, but a read that starts after the write finished must see the new value).
- **Formalized by** **Herlihy & Wing (1990)** as a *correctness condition for concurrent objects*: a concurrent history is **linearizable** if it can be rearranged into a sequential history that (a) preserves the real-time order of non-overlapping operations and (b) is legal under the object's sequential specification.
- **Strict consistency vs linearizability**: *strict consistency* demands a single global order that **equals real time** (a write is visible to *every* subsequent read, period) — effectively requires a global clock, so it is impossible to implement across a network; *linearizability* is the practical relaxation — a single global order that respects real-time **boundaries** — which *is* implementable (with quorums/consensus).
- **Examples**: an **atomic register** (the classic single-writer/multi-reader register in shared-memory theory); a distributed lock's **acquire/release** (an acquire must reflect all prior releases — precisely why locks are built on linearizable stores); **ZooKeeper writes** (znode writes are linearized via Zab, so a read after an acknowledged write sees it).
- **What it costs**: every operation needs **coordination** (quorum or consensus), which adds latency and stops making progress during a partition — the `C` side of the CAP trade-off.
- **Analogy** — *a single shared whiteboard*: everyone writes on one whiteboard with a marker, and each stroke lands at **one exact moment** — you never see a half-written word, and if you look after someone finished writing, you see their words. Each stroke's instant is its *linearization point*; the board's state at any moment is what a linearizable read must return.

---

## Sequential Consistency

- **Core guarantee**: there exists **some single order** of all operations that **every process observes** (one global order), and each process's own operations appear in that order in the order it issued them.
- **The order does NOT have to match real time**: a write may legally appear to take effect **after a read that started later** in real time — the only requirement is that *everyone* agrees on the same order.
- **Defined by** **Lamport (1979)** for multiprocessor memory: an execution is sequentially consistent if it equals some sequential execution of the same operations, with each processor's operations in program order — "the result of any execution is the same as if the operations of all the processors were executed in some sequential order, and the operations of each individual processor appear in this sequence in the order specified by its program."
- **Example**: two processes write `A=1` and `B=1`; a reader may legally observe `B=1, A=0` **even if `A=1` happened earlier in real time** — as long as every reader agrees on the same order (linearizability would forbid this).
- **Where it lives**: the classic memory model of **single-node multi-core CPUs** (e.g., x86 TSO ≈ per-location sequential consistency) — cheap at the hardware level, but hard to enforce across a network because agreeing on one global order requires coordination.
- **Analogy** — *a photocopier queue*: everyone hands papers to one photocopier, and the final stack order is **identical for everyone** who picks up a copy — but the stack order may not match the order you handed your paper in. Sequential consistency guarantees the *same order for all*, not the *real-time order*.

---

## Causal Consistency

- **Core guarantee**: operations that are **causally related** must be seen **in the same order by every process**; **concurrent** operations may be seen in **different orders by different readers**.
- **Causality is defined by Lamport's happened-before** (`a -> b`, 1978): `a` precedes `b` if they are in the same process, if `b` depends on information from `a` (message passing), or transitively — it captures *information flow*, not wall-clock time.
- **Weaker than sequential consistency** (any sequentially consistent execution is causally consistent, not vice versa), but **much cheaper**: it needs only **causal metadata** (e.g., vector clocks) piggybacked on messages — no global order, no consensus, still available during partitions.
- **Example**: a **social feed** — a comment must appear *after* the post it replies to (causal dependency), but two unrelated posts may appear in *any* order on different readers' timelines.
- **In practice**: **causal consistency in geo-replicated KV stores** (e.g., the COPS system, MongoDB causal-consistency sessions, and the "NoSQL databases and network partition" line of research) — the sweet spot between linearizability and eventual consistency for many apps.
- **Analogy** — *WhatsApp chat sync*: replies always appear under the message they reply to (causal), but two unrelated messages from different friends may appear in **either order on different phones**. Causality is respected everywhere; everything else follows whichever replica you read.

---

## Eventual Consistency

- **Core guarantee**: when writes **stop**, replicas **converge** to the same value; until then, reads may return **stale** data and different replicas may briefly disagree.
- **The classic example**: **DNS** — an updated record propagates to authoritative servers and TTL-cached resolvers over time; until it does, some clients still see the old IP (DNS is so weak it even tolerates lost updates).
- **Why it exists**: it is the **cheapest** model — the write path needs **no coordination** (writes are accepted anywhere, anytime), which is what makes **Cassandra, DynamoDB, and Riak** highly available (the `A` side of CAP).
- **The hard part is conflict resolution**: concurrent writes to the same key can reach replicas in different orders, so the system must *reconcile* them:
  - **Last-Write-Wins (LWW)**: keep the write with the **highest wall-clock timestamp**.
    - **Pros**: trivially simple; converges to exactly one value; no user involvement.
    - **Cons**: **silently loses legitimate concurrent updates** (one write is discarded), and **breaks under clock skew** — a node with a fast clock can permanently "win" and clobber real updates (the DynamoDB/Cassandra clock-skew footgun).
    - **Mental model**: *"who wrote last wins"* — the timestamp is an arbitrary tie-breaker, not a correctness mechanism.
  - **Vector Clocks** (**Mattern 1989**): each replica keeps a vector of **per-node counters** that makes happened-before *explicit*.
    - `Increment` on the local node, `Merge` = **element-wise max** when receiving state, and `Compare` yields `<`, `>`, `==`, or **CONCURRENT** (some entries greater, some less).
    - If one clock **dominates** another (all entries ≤, at least one <), the updates are **causally ordered**; if neither dominates, the updates are **concurrent** — a genuine conflict no timestamp can resolve.
    - **Mental model**: *"detect the conflict, ask the user"* — the system *detects* concurrent writes (unlike LWW) and surfaces them for resolution (how **DynamoDB** used vector clocks on its context attribute).
    - **Cons**: metadata grows with replica count, and a never-retired replica grows the vector without bound (Dynamo's fix: truncate old entries, accepting rare loss of concurrency info).
  - **CRDTs — Conflict-free Replicated Data Types** (**Shapiro et al. 2011**): data types whose **merge function is commutative, associative, and idempotent**, so replicas converge **without coordination** — the merged state is identical regardless of delivery order.
    - **G-Counter** (grow-only counter): per-node counters merged by **element-wise max**; `Value()` = sum of all entries.
    - **LWW-Register**: `(value, timestamp)` pairs merged by **keeping the higher timestamp** — a register whose merge is a total order, so convergence needs no user input.
    - Because merge is a **join/semilattice**, any two replicas that exchange state converge — no rollback, no lost updates, by construction.
    - **Mental model**: *"make merging harmless by construction"* — instead of detecting a conflict and asking someone, design the merge so every replica computes the same answer.
    - **In practice**: **Riak** CRDT buckets, **Redis** (`INCR`-style LWW counters), collaborative editors (automerge/Yjs-style text CRDTs — more complex than counters/registers, but the same idea).
- **Analogy** — *two chefs' recipe card*: two chefs each keep a copy of the same recipe card and mail updates to each other. The cards briefly differ (one says "2 eggs", the other "3 eggs"), but once the mail arrives and each merges the other's copy, both cards are identical. Eventual consistency guarantees the cards **eventually match** — not that they match at every instant, and not that the "2 eggs vs 3 eggs" disagreement was resolved *correctly* (that is exactly what the conflict-resolution strategy decides).

---

## Code Demos

- **`linearizability`** — [`code/linearizability/main.go`](code/linearizability/main.go): two single-register types — a `LinearizableRegister` (mutex-guarded; a write is visible the moment it returns) vs an `EventuallyConsistentRegister` (writes are acked immediately but become visible only after a simulated 150ms propagation delay). A scripted timeline (`write(1)` at t=0, read at t=50ms, read at t=300ms) shows the EC register returning stale `0` *after* the write was acknowledged — a real-time-ordering violation that linearizability forbids.
  - Run: `cd code && go run ./linearizability`
- **`vector-clocks`** — [`code/vector-clocks/main.go`](code/vector-clocks/main.go): a `VectorClock` with `Increment`, `Merge` (element-wise max), and `Compare` (`<`, `>`, `==`, `CONCURRENT`). A scripted R1/R2 scenario first creates two updates that are genuinely **CONCURRENT** (detected and printed), then a causally-related chain (R1 updates → sends to R2 → R2 updates) that is correctly ordered. Prints clocks and verdicts after every event.
  - Run: `cd code && go run ./vector-clocks`
- **`crdt`** — [`code/crdt/main.go`](code/crdt/main.go): a **G-Counter** (per-node counters; `Merge` = element-wise max) and an **LWW-Register** (higher timestamp wins). Three replicas increment concurrently (R1:2, R2:3, R3:1) and merge pairwise in different orders — all converge to the same total; two concurrent LWW sets merge to the higher timestamp. Every merge result is printed with a final `CONVERGED` confirmation.
  - Run: `cd code && go run ./crdt`
- **`eventual-consistency`** — [`code/eventual-consistency/main.go`](code/eventual-consistency/main.go): two replicas with a background async-replication goroutine. `write k=v` on replica A returns immediately; a read on replica B shows **STALE**; after the sync delay the background goroutine propagates the write and B's read is **fresh** — a full `t=0 write accepted on A → t=30ms read B → STALE → t=250ms sync applied → t=260ms read B → fresh` timeline plus a convergence summary.
  - Run: `cd code && go run ./eventual-consistency`

All demos are **stdlib-only**, deterministic, self-terminating (under 10s), and each prints a final summary line.

---

# Appendix

- **Maurice P. Herlihy, Jeannette M. Wing** (1990). *Linearizability: A Correctness Condition for Concurrent Objects*. ACM Transactions on Programming Languages and Systems (TOPLAS) 12(3):463–492. https://doi.org/10.1145/78969.78972
- **Leslie Lamport** (1979). *How to Make a Multiprocessor Computer That Correctly Executes Multiprocess Programs*. IEEE Transactions on Computers C-28(9):690–691. https://doi.org/10.1109/TC.1979.1675439
- **Leslie Lamport** (1978). *Time, Clocks, and the Ordering of Events in a Distributed System*. Communications of the ACM 21(7):558–565. https://doi.org/10.1145/359545.359563
- **Friedemann Mattern** (1989). *Virtual Time and Global States of Distributed Systems*. In: Parallel and Distributed Algorithms (Cosnard et al., eds.), North-Holland, pp. 215–226. http://www.vs.inf.ethz.ch/publ/papers/VirtTimeGlobStates.pdf
- **Marc Shapiro, Nuno Preguiça, Carlos Baquero, Marek Zawirski** (2011). *A Comprehensive Study of Convergent and Commutative Replicated Data Types*. INRIA Research Report RR-7506. https://inria.hal.science/inria-00555588
- **Martin Kleppmann** (2017). *Designing Data-Intensive Applications* — Chapter 9 (Consistency and Consensus). O'Reilly Media. https://dataintensive.net/
