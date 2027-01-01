# Phase 3: Distributed Systems Theory, Consensus & Consistency

🔙 [Back to High-Level Design master](../../README.md)

> **Objective**: Master theoretical trade-offs, consensus protocols, and data correctness models across unreliable networks.

> **Source phase**: [Phase 3 of the HLD coursework](../../README.md#phase-3-distributed-systems-theory-consensus--consistency)

---

## Why this phase exists

Interviews at SDE-2 and above probe whether you understand *why* systems behave the way they do — not just what to build. This phase is the theoretical foundation under every HLD answer you will give: it explains the trade-offs (CAP/PACELC), the correctness guarantees you can promise (consistency models), and the machinery that makes multi-node systems agree (2PC, Sagas, Raft/Paxos, distributed locks).

```mermaid
flowchart TD
    subgraph Phase3["Phase 3: Distributed Systems Theory"]
        T1["1. Fundamental Theorems<br/>CAP • PACELC"]
        T2["2. Consistency Models<br/>Linearizability • Sequential • Causal • Eventual<br/>(LWW, Vector Clocks, CRDTs)"]
        T3["3. Distributed Transactions & Consensus<br/>2PC • Sagas • Raft/Paxos • Distributed Locking"]
    end
    T1 --> T2 --> T3
```

---

## Core Topics (one directory each)

| # | Core Topic | Directory | Notes + Go demos |
|---|------------|-----------|------------------|
| 1 | **Fundamental Theorems** | [`01-fundamental-theorems/`](01-fundamental-theorems/README.md) | CAP (why CA is impossible), PACELC (the non-partitioned trade-off) |
| 2 | **Consistency Models** | [`02-consistency-models/`](02-consistency-models/README.md) | Linearizability, Sequential, Causal, Eventual + conflict resolution (LWW, Vector Clocks, CRDTs) |
| 3 | **Distributed Transactions & Consensus** | [`03-distributed-transactions-consensus/`](03-distributed-transactions-consensus/README.md) | 2PC, Saga, Raft, Paxos, Redlock, ZooKeeper |

Each core-topic directory contains:
- a `README.md` — bullets, analogies, and interview-ready takeaways for every subtopic in the phase's "Core Topics to Master" list;
- a `code/` directory — runnable **Go** demonstrations (stdlib only) that make the concepts observable, e.g. `cd 01-fundamental-theorems/code && go run ./cap`.

---

## Suggested reading order

1. **Fundamental Theorems** first — they frame *all* trade-off vocabulary used later.
2. **Consistency Models** — now you can say precisely *what* a system guarantees.
3. **Distributed Transactions & Consensus** — the machinery that *implements* those guarantees (2PC/Saga for transactions, Raft/Paxos for replication consensus, distributed locks for mutual exclusion).
