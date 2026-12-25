# Distributed Transactions & Consensus

> **Objective**: Master how distributed systems make a single, consistent decision across many machines — atomic commit (2PC), long-running sagas, consensus (Raft/Paxos), and distributed locking — including the failure modes and trade-offs each one accepts.

🔙 [Back to Distributed Systems Theory](../README.md)

---

## Two-Phase Commit (2PC)

- **What**: an **atomic commit protocol** that guarantees every participant ends on the *same* outcome (all commit or all abort), driven by a single **coordinator** and N **participants** (resource managers such as database shards).
- **Phase 1 — Prepare**: the coordinator asks each participant to **prepare** and **vote YES/NO**. A participant voting YES writes its changes to **durable storage** (e.g., a write-ahead log) but keeps them **uncommitted**, **holding locks** so no other transaction can touch those rows until the outcome is known.
- **Phase 2 — Commit/Abort**: if **ALL vote YES** → the coordinator broadcasts **COMMIT** and every participant commits. If **ANY votes NO or times out** → the coordinator broadcasts **ABORT** and every participant rolls back.
- **Why it's a blocking bottleneck**: if the **coordinator crashes after Prepare** (before broadcasting the decision), participants cannot tell COMMIT from ABORT — they stay **BLOCKED indefinitely**, holding locks and uncommitted state. The only safe recovery is waiting for the coordinator to come back (or manual, out-of-band intervention), so a single crash becomes an availability outage.
- **XA**: the classic industrial implementation — the **X/Open XA** standard (`xa prepare` / `xa commit` / `xa abort`), used by JTA, Atomikos, and most RDBMS to coordinate across multiple resources in one transaction.
- **3PC (brief contrast)**: **Three-Phase Commit** inserts a *pre-commit* phase so participants can abort unilaterally once the coordinator fails → **non-blocking-ish** — but it adds another round trip, needs timeout-based recovery, and misbehaves under network partitions; not covered in depth here.
- **Analogy** — *a group project where the teacher asks "ready?"*: the teacher asks everyone "ready?" and only says "go" if EVERYONE answers yes. Each student who says "ready?" must hold their materials and touch nothing else. If the teacher vanishes right after "ready?", every student freezes holding their materials — they can't start and can't put things away, because nobody knows whether the project is on.

---

## Saga Pattern

- **What**: for **long-lived transactions spanning multiple services** (where 2PC's blocking and locks are unacceptable): split the work into a sequence of **local transactions**, each with a **compensating transaction** that undoes its effects.
- **Failure handling**: if step *k* fails, the saga runs the compensations of steps *k−1 … 0* **in reverse order**, then reports the final outcome (e.g., "order failed") — the system is left consistent, though not atomically.
<a name="state_machine"></a>- **Orchestrated**: a central **orchestrator / state machine** drives each step (call `ReservePayment`, await reply, then call the next…). Easier to reason about and test, but the orchestrator is a **single point of failure** and a coupling point.
- **Choreographed**: services react to **events** (`OrderCreated` → payment service reserves → `PaymentReserved` → inventory service reserves…). No central coordinator and less coupling, but the flow is **harder to trace/debug** and failure handling is spread across services.
- **Example — booking flow**: `CreateOrder → ReservePayment → ReserveInventory → ConfirmShipping`. If `ReserveInventory` fails (out of stock), compensate in reverse: `ReleasePayment` then `CancelOrder` — the state is consistent again.
- **Analogy** — *a road trip with refundable bookings*: you book the flight, then the hotel, then the car. When you find out the hotel is fully booked, you cancel the car and the flight **in reverse order** — everything is refunded and you're back to square one, with no stranded booking.

---

## Consensus Algorithms — Raft

- **What**: a **replicated state machine** consensus algorithm designed explicitly for **understandability** (Ongaro & Ousterhout, 2014; https://raft.github.io/). Each node is always in one of three roles: **Leader**, **Follower**, or **Candidate**.
- **Leader election**: nodes start as **Followers** with **randomized election timeouts** (e.g., 150–350ms). A follower that hears nothing from a leader within its timeout becomes a **Candidate**, increments its **term**, and calls the `RequestVote` RPC on peers; it wins when a **majority** votes for it and becomes Leader for that term. Randomized timeouts make split votes (two candidates at once) rare and self-healing — the loser times out and retries in a higher term.
- **Log replication**: the leader appends a new entry and sends `AppendEntries` RPCs (heartbeats piggyback the entry); followers **append then ack**; the leader **commits** an entry once a **MAJORITY** of nodes has it, then **applies it to the state machine** and tells followers in the next `AppendEntries`.
- **Safety properties**: **election safety** (at most one leader per term), **log matching** (two logs with the same entry at the same index+term agree on all preceding entries), **leader completeness** (any committed entry is present in every future leader's log) — together they guarantee a committed entry is never lost or overwritten.
- **Why majority quorum (not all nodes) is enough**: any two majorities **intersect** (2-of-3 and 2-of-3 share ≥1 node), so a committed entry is guaranteed to survive into the next leader. You don't need all N nodes, only a quorum — which is exactly what makes the system fault-tolerant (3 nodes tolerate 1 failure, 5 tolerate 2).
- **Analogy** — *a meeting electing a chairperson by show of hands*: everyone waits a random moment before raising their hand (randomized backoff), so usually only one person stands. The chairperson reads the minutes out loud, and only when a MAJORITY of attendees nod does the minute become official — if the chairperson vanishes, the group re-elects.

---

## Consensus Algorithms — Paxos

- **What**: Lamport's **single-decree consensus** protocol (1998, *The Part-Time Parliament*; simplified in *Paxos Made Simple*, 2001): a value is **chosen** when a **majority** of acceptors has accepted it.
- **Phase 1 (Prepare/Promise)**: a proposer sends `Prepare(n)` with proposal number *n*; acceptors reply `Promise(n)` and promise to ignore any proposal numbered < *n* (returning any value they have already accepted).
- **Phase 2 (Accept/Accepted)**: once the proposer holds promises from a **majority**, it sends `Accept(n, value)`; acceptors accept it and reply `Accepted(n)` unless they have already promised a higher number — **higher-numbered proposals override** lower ones.
- **Multi-Paxos**: running single-decree Paxos once per **log slot** (a sequence of decisions = a replicated log), with a distinguished **leader** that skips Phase 1 on most rounds — this is what real Paxos-based systems (Google Chubby, Spanner's Paxos groups) implement.
- **Why Raft exists**: Paxos is **notoriously hard to implement correctly** — the protocol is subtle and the original paper is famously opaque (the "Part-Time Parliament" framing). Raft delivers **Paxos-grade safety** with an understandable decomposition: leader election as a **first-class phase**, **log-based replication**, randomized timeouts, and a **stronger leader** that always holds the full committed log.
- **Interview takeaway**: describe **Raft in detail**; treat **Paxos as "the original — Raft is the readable version."** You can add: "Paxos is the theoretical foundation; Raft made it implementable."
- **Analogy** — *a town council passing a resolution*: a proposer shouts "I propose resolution #7" until a majority of councillors promise not to consider anything older, then they vote on it — but the rules are so convoluted that the town eventually wrote a simpler rulebook (Raft) with the same guarantees.

---

## Distributed Locking

- **Requirements of a distributed lock**: **mutual exclusion** (only one client holds the lock at a time), **liveness/fairness** (a waiting client eventually acquires it), and **crash-safety** — a crashed holder must not hold the lock forever, achieved via **TTL / leases** (the lock auto-expires).
- **Redlock** (Salvatore Sanfilippo, *Distributed locks with Redis*): acquire the lock on **N independent Redis nodes** (odd, e.g., 5) with a short TTL (the **validity window**); the lock is held only if the client acquires it on a **majority** (≥ N/2+1) of nodes within the validity window; release by deleting on **all** nodes.
- **Kleppmann critique** (2016, *How to do distributed locking*): Redlock is **not safe under long GC pauses or clock jumps** — a paused holder's lock expires, another client acquires the lock, then the first client resumes and **both believe they hold "the lock."** <a name="fencing_token"></a>The fix is a **fencing token**: the lock service hands out a monotonically increasing token, and the **resource itself** rejects any write whose token is stale — safety must be enforced at the resource, not just by the lock.
- **Debate**: Redlock defenders argue it is better understood as a **lease / failure detector** (a bounded-availability primitive) than as strict mutual exclusion — and even fencing tokens only help if the resource agrees to check them.
<a name="zookeeper"></a>- **ZooKeeper ephemeral znodes** (Hunt et al., 2010): a client creates an **ephemeral znode**; it is **auto-deleted when the session dies** (missed heartbeats) → the lock is released without an explicit unlock, giving built-in crash-safety; **sequential znodes** build fair FIFO queues (each waiter watches the previous node). Contrast: ZooKeeper's lock is safer because sessions carry a real failure detector, but it is a CP system and slower than Redis.
- **Analogy** — *a token in club rooms*: to claim the stage you must hold the token in at least 2 of 3 rooms (majority), so losing one room's token doesn't let anyone else in. But if you fall asleep (a long GC pause) your token expires, someone else takes the stage, and when you wake up you may *think* you still own it — the bouncer at the stage (the resource) must check your ticket number to keep you out.

---

## Code Demos

- **[`code/twopc`](code/twopc/main.go)** — a coordinator + 3 participants simulating **2PC** end to end: Scenario A (all YES → COMMIT, full Prepare/Vote/Commit trace), Scenario B (a NO vote → ABORT broadcast), Scenario C (coordinator "crashes" after Prepare → each participant prints `BLOCKED`, demonstrating the blocking bottleneck).
  - Run: `cd code && go run ./twopc`
- **[`code/saga`](code/saga/main.go)** — an **orchestrated saga** for a booking flow (`CreateOrder → ReservePayment → ReserveInventory → ConfirmShipping`); `ReserveInventory` fails (out of stock) and compensations run in reverse order, ending with `SAGA ROLLED BACK — state consistent`.
  - Run: `cd code && go run ./saga`
- **[`code/raft-simplified`](code/raft-simplified/main.go)** — a minimal **Raft** with 3 goroutine nodes: randomized election timeouts (150–350ms), `RequestVote`/`AppendEntries` over buffered channels, majority-based leader election, and a single entry (`value=42`) committed once a majority acks — prints the full election → replication → commit trace.
  - Run: `cd code && go run ./raft-simplified`
- **[`code/redlock`](code/redlock/main.go)** — **Redlock** over 3 in-memory lock stores with a simulated monotonic clock: majority acquisition (2/3), a competing client that fails, a store "crash" that does not break the lock, and a GC-pause scenario showing why fencing tokens are needed.
  - Run: `cd code && go run ./redlock`

All demos are **stdlib-only**, deterministic (except the intentionally randomized raft election timeouts), and terminate on their own.

---

# Appendix

- **Gray, J.** (1978). *Notes on Database Operating Systems*. IBM Research Report RJ2188 — origin of **2PC**.
- **Garcia-Molina, H., Salem, K.** (1987). *Sagas*. Proceedings of the 1987 ACM SIGMOD International Conference on Management of Data.
- **Ongaro, D., Ousterhout, J.** (2014). *In Search of an Understandable Consensus Algorithm*. USENIX ATC. https://raft.github.io/
- **Lamport, L.** (1998). *The Part-Time Parliament*. ACM Transactions on Computer Systems 16(2):133–169. Also: *Paxos Made Simple*, ACM SIGACT News 32(4), 2001.
- **Sanfilippo, S.** (2016). *Distributed locks with Redis* (Redlock). http://antirez.com/news/77 ; also the Redis docs: https://redis.io/docs/latest/develop/use/patterns/distributed-locks/
- **Kleppmann, M.** (2016). *How to do distributed locking*. https://martin.kleppmann.com/2016/02/08/how-to-do-distributed-locking.html
- **Hunt, P., Konar, M., Junqueira, F. P., Reed, B.** (2010). *ZooKeeper: Wait-free Coordination for Internet-scale Systems*. USENIX ATC.
- **Kleppmann, M.** (2017). *Designing Data-Intensive Applications*. O'Reilly — Chapters 7 (Transactions), 8 (The Trouble with Distributed Systems), 9 (Consistency and Consensus). https://dataintensive.net/
