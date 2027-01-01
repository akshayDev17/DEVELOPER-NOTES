# HLD 10 · Consistency Models

**Status:** 🟡 written, not fully verified (see the Verification note)

> **Module question:** When replicas can disagree, what does a read promise about the value it returns, what does each promise cost, and how does a system reconcile writes that nobody ordered?
> **Cross-cutting threads:** Failure modes · Tradeoff ledger
> **Domain spine:** the concert-ticketing platform: **seat inventory** and **orders** are the stars here; the **event page**, **search** and **notifications** supply the weaker cases. Its sizes and traffic are our own assumptions, labelled where used.
> **Prerequisites:** [HLD 9 · Fundamental Theorems](../01-fundamental-theorems/README.md) (CAP) and [HLD 8 · Scaling and Partitioning](../../02-database-architectures-storage-partitioning/04-scaling-partitioning/README.md) (replication and the quorum rule `R + W > N`). This module uses both and does not re-derive them.
> **Runnable code:** four Go demos in [code/](code/), standard library only. From this module's folder: `cd code && go run ./linearizability`, `go run ./vector-clocks`, `go run ./crdt`, `go run ./eventual-consistency`.

🔙 [Back to Distributed Systems Theory](../README.md)

---

## Contents

1. [Opening scene](#opening-scene--two-regions-one-seat)
2. [What a consistency model is](#1-what-a-consistency-model-is)
3. [Linearizability](#2-linearizability)
4. [Sequential consistency](#3-sequential-consistency)
5. [Happened-before and vector clocks](#4-happened-before-and-vector-clocks)
6. [Causal consistency and session guarantees](#5-causal-consistency-and-session-guarantees)
7. [Eventual consistency](#6-eventual-consistency)
8. [Resolving concurrent writes: LWW, siblings, CRDTs](#7-resolving-concurrent-writes-lww-siblings-crdts)
9. [Choosing a model per component](#8-choosing-a-model-per-component)
10. [Failure modes](#failure-modes)
11. [Worked example: the on-sale partition](#worked-example-the-on-sale-partition)
12. [Design exercise](#design-exercise)
13. [Where the literature disagrees](#where-the-literature-disagrees)
14. [Sources](#sources)

---

## Opening scene — two regions, one seat

Saturday 10:00. A 20,000-seat show goes on sale. Seat inventory runs in two regions, US and EU, and both accept writes, so that losing one region does not stop sales. At 10:00:41 the link between them degrades. For 90 seconds the regions cannot replicate to each other.

In that window Asha, served by the US region, and Bruno, served by the EU region, both press **Buy** on seat B7. Each region reads its own copy, sees B7 free, writes a hold for its buyer (`B7 = held(Asha)` in the US, `B7 = held(Bruno)` in the EU), and shows a confirmation. Bruno's hold is written 50 ms after Asha's.

The link heals and the regions exchange state. They must now keep one value for B7. The store resolves conflicts by **last write wins** on a wall-clock timestamp. The EU clock runs 300 ms behind, so Bruno's later write carries the smaller timestamp and is thrown away on both sides. Asha keeps B7. Bruno's confirmation email has already gone out.

While the link is still down, a second fault. The payment service declines Asha's card 100 ms after her hold, and the orders service releases B7 in the EU region, as an unconditional write that names no hold. That release is stamped by the same slow EU clock, so its timestamp is *earlier* than the hold it is meant to undo. Last write wins keeps the hold. B7 stays held for good: nobody can buy it, and nothing alarms. The right outcome, which this module does not model end to end, is one paid buyer with B7, the other refunded, and no hold left stuck. The store delivered none of these.

No node crashed and no call returned an error. Every replica ran the merge it was configured to run. The scene describes the store as it is configured today. The numbers in this scene are assumptions (ours): the 20,000 seats are context only, and the timings (90 s, 50 ms, 100 ms, 300 ms) are the ones the worked example uses.

> **Failure mode (the module in one line):** assuming "the replicas will converge" means "the replicas will keep the write that mattered".

---

## 1. What a consistency model is

A **consistency model** is a contract about *which histories a reader may observe*. A history is the list of operations, each with its invocation and response events and its result. Where a model refers to real time, it means the order of those events, not clock readings. A stronger model allows fewer histories among the safety models here, so it is easier to program against and costs more to implement.

Two kinds of order appear in the definitions below, and the word **concurrent** means a different thing for each. §7 uses the causal sense for writes.

| Order | Defined by | "Concurrent" means |
| :--- | :--- | :--- |
| **Real-time order** | operation A *returned* before operation B was *invoked* | the two operations overlap in real time (`herlihy1990linearizability`) |
| **Causal order** (happened-before, defined in [§4](#4-happened-before-and-vector-clocks)) | same process, or a message from one event to the other, or a chain of those | neither event happened-before the other, whatever the clocks said (`lamport1978clocks`) |

**Assumptions used in this section.** Write values are unique per key, so a read identifies the write it returns (this makes "read-from" well defined). Each key starts from an agreed initial value; the register examples use 0. Histories are legal: every read returns the latest write that precedes it in the order.

Four models. The first three are safety properties, ordered by strength. Eventual consistency is a liveness property ("if no new updates are made", eventually all reads return the last value), so it ends the chain as a different kind of guarantee. The survey `viotti2015consistency` covers more than 50 consistency notions; this module uses four of them.

```mermaid
flowchart TB
    L["Linearizable<br/>one total order that respects real time"] --> S["Sequential<br/>one total order that respects each process's order"]
    S --> C["Causal<br/>causes are seen before effects"]
    C -. "causal+: causal plus convergent conflict handling" .-> E["Eventual<br/>replicas converge once writes stop"]
```

An arrow reads "is stronger than". Linearizability implies sequential consistency (`herlihy1990linearizability` §3.3). Sequential implies causal: a total order that respects every process's own order and every read-from (a read returning the value of a write) also respects their transitive closure, which is causality, taking causal order as the transitive closure of process order and read-from (derived by us). Plain causal consistency does not promise convergence; COPS adds "convergent conflict handling" and names the result **causal+** (`lloyd2011cops`). The dashed arrow is therefore conditional: causal consistency alone does not imply eventual convergence, but causal+ does.

| Model | One-line guarantee | Real-time order across clients | Single total order | Available during a partition |
| :--- | :--- | :-: | :-: | :--- |
| Linearizable | each operation takes effect atomically between its invocation and its response | yes | yes | no: "some or all nodes will be unable to make progress" (`jepsen2026linearizable`) |
| Sequential | some total order that respects every process's own order | no | yes | no: "cannot be totally or sticky available" (`jepsen2026sequential`) |
| Causal | causally related operations appear in the same order everywhere | no | no | sticky available: clients must keep talking to the same server (`jepsen2026causal`); its durable form waits on a majority (§5) |
| Eventual | if updates stop, all reads eventually return the last value (`vogels2009eventually`) | no | no | yes: writes need not wait for other replicas (our reading of `decandia2007dynamo` §1) |

**Scope.** "Consistency" here means what a *read* returns from replicated data: the `C` of CAP, whose theorem and common misreadings are surveyed in [HLD 9](../01-fundamental-theorems/README.md) (`gilbert2002cap`). It is not the `C` of ACID and it is not transaction isolation; multi-object atomicity is the subject of [HLD 11](../03-distributed-transactions-consensus/README.md).

> **Tradeoff (the ledger entry):** picking a weaker model for a component costs the programmer a set of anomalies they must now handle; accepted because the stronger model costs availability and a cross-replica round trip on the operation.

---

## 2. Linearizability

**Definition.** Linearizability "provides the illusion that each operation applied by concurrent processes takes effect instantaneously at some point between its invocation and its response" (`herlihy1990linearizability`, abstract). Two rules follow:

* every operation appears to occur at one instant inside its own start-to-end interval (the instant is usually called its **linearization point**)
* if operation A returned before B was invoked, B must appear to take effect after A

A read that *overlaps* a write may return the old or the new value. A read that *starts after* the write returned, with no other write to the key concurrent with it, must return the new one. The next diagram is the violation.

```mermaid
sequenceDiagram
    participant W as Writer
    participant A as Replica A
    participant B as Replica B
    participant R as Reader
    W->>A: write(x = 1)
    A-->>W: ack
    Note over A,B: replication still in flight
    R->>B: read(x), invoked after the ack
    B-->>R: 0 (stale)
    A->>B: replicate x = 1
```

The read was invoked after the write returned, yet it returned `0`. Linearizability forbids that history. Eventual consistency allows it.

**Properties that matter in design.** Linearizability is **local**: a system is linearizable if each object in it is. It is also **nonblocking** for a total operation: processes invoking totally-defined operations are never forced to wait (`herlihy1990linearizability` §3, §3.1). Nonblocking is a property of the specification: an implementation that must coordinate with a majority can still block in a partition (see the cost paragraph below). Locality is why, in our reading, a lock service or a seat table can offer the guarantee per key without a global order.

**Where it shows up.**

<a name="cas"></a>* **Single-key compare-and-set.** Cassandra's lightweight transactions use the Paxos protocol, which "implements lightweight transactions that are able to handle concurrent operations using linearizable consistency", described in the same documentation as "sequential consistency with real-time constraints" (`cassandradocs2026guarantees`). That phrase is the linearizable behaviour; it is not Lamport's sequential consistency, which has no real-time clause ([§3](#3-sequential-consistency)).
* **A leader per partition.** In DynamoDB each partition's replication group "uses Multi-Paxos ... for leader election and consensus", and "only the leader replica can serve write and strongly consistent read requests" (`elhemali2022dynamodb` §3). Reads are opt-in strongly consistent via a `ConsistentRead` parameter; the default read is eventually consistent (`dynamodbdocs2026readconsistency`). The DynamoDB pages do not use the word linearizable; this module reads strongly consistent reads served by a leader as linearizable (our reading).
* **ZooKeeper writes.** Writes are linearizable; the paper's term is A-linearizable, and each client's requests execute in FIFO order (`hunt2010zookeeper` §2.3). **Reads are not.** ZooKeeper serves reads locally at each replica, so "a read operation may return a stale value, even though a more recent update to the same znode has been committed" (`hunt2010zookeeper` §4.4). A client that needs the latest value issues a `sync` request before the read (`hunt2010zookeeper` §2.3).

Consensus itself (Raft, Paxos) is surveyed in [HLD 11](../03-distributed-transactions-consensus/README.md).

**What it costs.** Each operation needs coordination with a majority or a leader. A process on the majority side can often do that locally; a process on the minority side pays a round trip to reach a majority when one is reachable, and during a partition it cannot make progress (`jepsen2026linearizable`). This is the `C` side of CAP ([HLD 9](../01-fundamental-theorems/README.md), `gilbert2002cap`). The seat key is also a hot spot (failure mode F2, below): every claim for a popular event goes through the same key range (our assumption: one range per event).

**Demo.** [`code/linearizability`](code/linearizability/main.go) runs a scripted timeline of the diagram above: one mutex-guarded register, and one register whose visibility is delayed by a timer, rather than two replicas exchanging messages. A `write(1)` is acknowledged on both registers at t = 0. The mutex-guarded register returns `1` at every later read. The eventually consistent register, whose value becomes visible only after a simulated 150 ms delay, returns the stale `0` on a read at about 50 ms and `1` at about 300 ms. The demo prints the measured times (50 ms and 301 ms in the run used for this final text); expect a few milliseconds of jitter.

### Rules people get wrong: linearizability

* **"Linearizable means every read sees the latest write, instantly."** It means the real-time order of *non-overlapping* operations is respected. Overlapping operations may be ordered either way.
* **"Linearizable means serializable, or ACID."** It constrains each object on its own: a system is linearizable when each object is (locality), but an atomic change across several objects is a different property. "When you need linearizability across multiple objects, try strict serializability" (`jepsen2026linearizable`). Transactions: [HLD 11](../03-distributed-transactions-consensus/README.md).
* **"`R + W > N` gives linearizability."** The overlap rule ([HLD 8](../../02-database-architectures-storage-partitioning/04-scaling-partitioning/README.md)) guarantees that a read set and a *completed* write set share a replica. It does not order reads against a write that is still in flight. Derived counterexample, with `N = 3` replicas per key, `W = 2` write acknowledgements and `R = 2` replicas read (so `R + W = 4 > 3`, and by pigeonhole any read set and any completed write set share a replica). Assumptions (ours): versions of one key are totally ordered by a version number; a read returns the highest version it sees; and a write that a completed read has observed is linearized before that read returns:
  1. a write of `v1` has reached replica A only; its second acknowledgement is still pending, so the write has not returned
  2. reader 1 reads A and B, sees `v1` on A (the newer version) and returns `v1`
  3. reader 1 returns; then reader 2 is invoked and reads B and C, both still holding `v0`, and returns `v0`
  4. reader 2 started after reader 1 returned, yet saw an older value: the history is not linearizable

  Quorum systems recover linearizability by making a read write back what it saw, or by routing through a leader or consensus (our inference from the counterexample; Cassandra's documentation uses Paxos for its linearizable path, `cassandradocs2026guarantees`).
* **"Reads from ZooKeeper are linearizable because writes are."** They are not; see above.

> **Tradeoff (the ledger entry):** making the seat-claim operation linearizable costs availability under partition and a cross-replica round trip on every claim; accepted because a double-sold seat is an irreversible, customer-visible loss.

---

## 3. Sequential consistency

**Definition.** Lamport (1979), for memory shared by several processors: "the result of any execution is the same as if the operations of all the processors were executed in some sequential order, and the operations of each individual processor appear in this sequence in the order specified by its program" (`lamport1979sequential`).

There is no real-time clause. Everyone agrees on one order, but that order need not match the clock.

**Example (precise).** Process P1 writes `x = 1` and the write returns at time 10. At time 11, process P2 starts a read of `x` and gets `0`. This is sequentially consistent if the single agreed order places P2's read before P1's write, because each process's own operations stay in order. It is not linearizable: the write returned before the read was invoked. Herlihy and Wing give a queue history, H7, that is sequentially consistent but not linearizable for the same reason (`herlihy1990linearizability` §3.3). The register example above is the same kind of violation; its construction is ours.

**Sequential consistency is not local.** Herlihy and Wing show a history over two queues `p` and `q` in which each queue's sub-history is sequentially consistent and the whole is not (`herlihy1990linearizability` §3.3). Per-object guarantees therefore do not compose; linearizability's do. (We do not reproduce the history here.)

**Hardware.** Multiprocessor memory is where the term comes from (`lamport1979sequential`). Real x86 machines are **not** sequentially consistent. The *store-buffering* test: processors 0 and 1 write `1` to `x` and `y` respectively, then read `y` and `x`; "it is possible for both to read 0 in the same execution", which "cannot arise from any interleaving", so "modern x86 multiprocessors do not have a sequentially consistent semantics" (`sewell2010x86tso` §1). The x86-TSO model explains this with a FIFO store buffer per processor; "an MFENCE instruction flushes the store buffer of that thread" (`sewell2010x86tso` §3.1). In the store-buffer model a load can overtake an earlier store to a different address. The paper says "apart from store buffering, all processors share the same view of memory" (`sewell2010x86tso` §2.3); that the store buffer is the only relaxation is our reading, not a claim the paper makes.

**In distributed storage** sequential consistency is rare as a product label (our inference from the sources below). It still requires a single global order; Jepsen classifies it as unavailable under partition (`jepsen2026sequential`), and it permits arbitrarily stale reads (`jepsen2026sequential`). Linearizability costs the same availability and adds the real-time guarantee, which is usually what applications actually want (our judgement).

**No demo covers this section.**

### Rules people get wrong

* **"x86 TSO is sequential consistency per location."** A misreading (our observation). The source says x86 has no sequentially consistent semantics, and TSO differs from sequential consistency by the store-buffer reordering above. See [Where the literature disagrees](#where-the-literature-disagrees).
* **"Sequential and linearizable are the same thing with different names."** They differ by the real-time clause, and the difference is observable (the P1/P2 example above).
* **"ZooKeeper offers sequential consistency."** Its documentation uses the word for a weaker, different guarantee: "Updates from a client will be applied in the order that they were sent" (`zookeeperdocs2026programmers`), which is per-client order of updates, not Lamport's single total order of all operations.

> **Tradeoff (the ledger entry):** choosing sequential over linearizable consistency gives up the real-time guarantee (a late reader may see an old value) while keeping a single total order; accepted only when clients never coordinate through a side channel, which is rare for our seat and order data.

---

## 4. Happened-before and vector clocks

Causal consistency and conflict detection both rest on one relation.

**Happened-before** (`lamport1978clocks`): `a → b` is the smallest relation such that (1) `a` before `b` in one process gives `a → b`, (2) sending a message happens before receiving it, and (3) it is closed under transitivity. Two events are **concurrent** if neither happened before the other. For the read-from relation used in §1, a read that returns a value counts as receiving a message from the write that stored it. Lamport defined it "without using physical clocks", because clocks "are not perfectly accurate and do not keep precise physical time".

**Lamport clocks** assign each event a number `C` with the *clock condition*: if `a → b` then `C(a) < C(b)`. The converse does not hold: "that would imply that any two concurrent events must occur at the same time" (`lamport1978clocks`). A scalar cannot represent concurrency: it gives each event one number, and nothing in the numbers says whether two events were concurrent. Mattern's critique is that mapping a partial order onto integers loses information: with Lamport timestamps "it is not possible to assert that some event could not influence some other event" (`mattern1989vector` §6).

**Vector clocks** keep one counter per process (`mattern1989vector` §7). In this section `C` denotes a clock; the replica letters `A`, `B`, `C` in [§2](#2-linearizability) are unrelated.

* a process ticks by incrementing its own entry: `C_i[i] := C_i[i] + 1`
* every event, including a receive, ticks first; a receive then takes the componentwise maximum with the message's vector, `C_i := sup(C_i, t)`
* `u ≤ v` iff `u[i] ≤ v[i]` for all `i`; `u < v` iff `u ≤ v` and `u ≠ v`; `u ∥ v` iff `u ≠ v` and neither `u < v` nor `v < u`
* **Theorem 10** (`mattern1989vector` §8): `e → e'` iff `C(e) < C(e')`, and `e ∥ e'` iff `C(e) ∥ C(e')`. This is the isomorphism Lamport clocks lack: the map `C` preserves and reflects the order, so `→` is decided by comparing vectors.

Mattern also credits Fidge with independently suggesting vectors of logical clocks (`mattern1989vector` §10).

```mermaid
flowchart TD
    X["compare clocks u and v"] --> Q0{"u equals v?"}
    Q0 -- yes --> SAME["same version"]
    Q0 -- no --> Q1{"every u[i] <= v[i]?"}
    Q1 -- yes --> A["u happened before v: keep v, drop u"]
    Q1 -- no --> Q2{"every v[i] <= u[i]?"}
    Q2 -- yes --> B["v happened before u: keep u, drop v"]
    Q2 -- no --> C["concurrent: keep both, report a conflict"]
```

<a name="version_token"></a>**Version vectors for replicas.** The same idea applied to *replicas of one object*, rather than to events, comes from Parker et al. (1983), as Mattern describes it (`mattern1989vector` §10): each copy of a file carries a vector whose `i`th entry counts updates made at site `i`; if two vectors are concurrent (`u ∥ v`, `u ≠ v`) "a version conflict is signalled", otherwise the copies "may be reconciled without any further action" and the reconciled vector is `sup(u, v)`. Dynamo does the same and calls it a vector clock.

**Dynamo's use** (`decandia2007dynamo` §4.4):

* "A vector clock is effectively a list of (node, counter) pairs", one per version of every object; a pair that is absent counts as 0. If every counter in the first clock is less than or equal to the matching counter in the second, "the first is an ancestor of the second and can be forgotten". Otherwise "the two changes are considered to be in conflict and require reconciliation". The paper states only this direction; the reverse comparison (the second clock is the ancestor) is what the flowchart above checks.
* A client updates by passing back the `context` from its read, which carries the clock. An update made with a context covering several conflicting branches "is considered to have reconciled the divergent versions".
* **Growth.** Vectors grow when many servers coordinate writes. Dynamo stores a timestamp with each pair and, "when the number of (node, counter) pairs in the vector clock reaches a threshold (say 10), the oldest pair is removed". The paper concedes truncation "can lead to inefficiencies in reconciliation as the descendant relationships cannot be derived accurately" and reports that this "has not surfaced in production".
* **How rare conflicts were.** Over a 24-hour period, the number of versions returned to the shopping-cart service was profiled: "99.94% of requests saw exactly one version; 0.00057% of requests saw 2 versions; 0.00047% of requests saw 3 versions and 0.00009% of requests saw 4 versions" (`decandia2007dynamo` §6.3). Those four buckets sum to 99.94113%; the paper's list does not cover the remaining 0.05887% of requests, so it is not a complete distribution. The paper attributes the growth in divergent versions to concurrent writers, "usually triggered by busy robots", and not to failures (paraphrase of §6.3).

**Demo.** [`code/vector-clocks`](code/vector-clocks/main.go) uses the replica-level form: a replica increments its own entry on a local update and merges (componentwise maximum) when it receives another replica's state. Unlike Mattern's per-event clock, it does not tick on receive. Each part starts from fresh clocks. Part A: R1 updates (`{R1:1, R2:0}`) and R2 updates (`{R1:0, R2:1}`) with no communication; `Compare` prints `CONCURRENT`. Part B: R1 updates, sends its state to R2, R2 merges (`{R1:1, R2:0}`) and then updates (`{R1:1, R2:1}`); `Compare(R1, R2)` prints `<`.

### Rules people get wrong

* **Vector clocks detect conflicts; they do not resolve them.** Resolution is the application's job (Dynamo's cart merge) or a fallback policy such as last write wins. Dynamo describes both: "business logic specific reconciliation" and "timestamp based reconciliation" (`decandia2007dynamo` §6).
* **"DynamoDB uses vector clocks."** Vector clocks belong to the **Dynamo paper** (2007, an internal Amazon system), not to the DynamoDB service. The DynamoDB architecture paper says its origins "derive from the original Dynamo system" (§2), and then describes a Multi-Paxos leader per partition (`elhemali2022dynamodb` §3). DynamoDB global tables resolve concurrent multi-Region writes by "last writer wins" on "the latest internal timestamp" (`dynamodbdocs2026globaltables`). Cassandra's documentation states the contrast outright: "Unlike in the original Dynamo paper where deterministic versions and vector clocks were used", Cassandra uses last-write-wins (`cassandradocs2026versioning`). The three DynamoDB pages read for this module (the 2022 paper and two documentation pages) do not mention vector clocks; that is evidence of absence within those pages only.
* **A Lamport timestamp cannot tell "before" from "concurrent".** A scalar cannot represent the concurrent pairs; a vector can (`mattern1989vector` §6, §7).
* **Metadata is free.** The vector has one entry per coordinating node (Dynamo's `node`); Dynamo needed a truncation rule for it (above).

> **Tradeoff (the ledger entry):** vector clocks cost metadata that grows with the number of coordinating nodes and an application merge path for every conflict; accepted because they detect concurrent writes and hand them to the application, where last write wins silently picks a winner.

---

## 5. Causal consistency and session guarantees

**Definition.** Causally related operations appear in the same order on all processes; processes may disagree about the order of causally independent operations (`jepsen2026causal`). Jepsen's example is a chat: "no participant ever observes 'yes' or 'no' prior to the question 'lunch?'", but two people may see "yes" and "no" in different orders.

**Cost and availability.** Causal consistency is **sticky available**: "even in the presence of network partitions, every client connected to a non-faulty node can make progress. However, clients must stick to the same server" (`jepsen2026causal`). A slightly stronger variant, real-time causal, "is proven to be the strongest consistency model in an always-available, one-way convergent system", and "most 'causally consistent' systems actually provide these stronger properties, such as RTC or causal+" (`jepsen2026causal`). Our reading: the durable form (majority acknowledgement, below) waits on a majority, so its minority side is not available in a partition; the sticky classification covers the session form. Whether a design needs consensus or a global order is a separate question: our inference is that the metadata needed is the causal dependencies, carried as vectors or dependency lists, and COPS tracks dependencies between keys across a cluster (`lloyd2011cops`).

**COPS.** The COPS system (Lloyd et al. 2011) defines causal+ as causal consistency plus "convergent conflict handling", so that "replicas never permanently diverge and that conflicting updates to the same key are dealt with identically at all sites" (`lloyd2011cops`). Its example: a picture upload and the album entry that refers to it; under causal+ "programmers never have to deal with the situation where they can get the reference to the picture but not the picture itself" (`lloyd2011cops`).

**Session guarantees** are the per-client forms of causal consistency; our reading is that Vogels presents them as such, since he calls read-your-writes "a special case of the causal consistency model". Vogels lists them (`vogels2009eventually`):

<a name="read_your_writes"></a>* **read-your-writes:** after a process updates an item it never sees an older value; "a special case of the causal consistency model"
* **session consistency:** read-your-writes for as long as the session lasts
* **monotonic reads:** once a value has been seen, later reads never return an earlier one
* **monotonic writes:** writes by one process are serialised

Whether they hold "depends in general on the 'stickiness' of clients to the server that executes the distributed protocol for them". A client can also enforce them itself: "by adding versions on writes, the client discards reads of values with versions that precede the last-seen version" (`vogels2009eventually`).

**A product example.** MongoDB's causally consistent sessions provide four guarantees: read own writes, monotonic reads, monotonic writes, writes follow reads. Only the combination of `"majority"` read concern and `"majority"` write concern guarantees all four durably, including when two members briefly both believe they are primary. With write concern `{ w: 1 }` causal consistency can hold "without data durability (meaning that writes may be rolled back)" (`mongodbdocs2026causal`).

### Rules people get wrong

* **"Causal consistency means no stale reads."** It means no out-of-order reads and no effect before its cause. Causal consistency gives no recency bound (our reading of `jepsen2026causal`). Jepsen's "far ahead of, or behind" is a sequential-consistency example (`jepsen2026sequential`).
* **"Causal consistency stays available through any partition."** Only for a client that keeps the same server (`jepsen2026causal`).
* **"Causal consistency needs consensus."** Our inference, not a claim of the fetched sources: the metadata it needs is dependency information (`lloyd2011cops`). Durable causal writes do wait on a majority, but for durability, not for causal order.
* **"Causal order equals timestamp order."** A timestamp order is a total order; causal order is partial. Sorting by wall-clock time can put an effect before its cause when clocks disagree ([§7](#7-resolving-concurrent-writes-lww-siblings-crdts) defines the timestamp rules).

> **Tradeoff (the ledger entry):** causal or session guarantees on the order history and notifications cost dependency metadata and, for a durable guarantee, majority acknowledgements on writes; accepted because "my order is missing" and "refund shown before the order" are anomalies we expect customers to report (our judgement, not sourced), and, in our judgement, they are cheaper to prevent than linearizability.

---

## 6. Eventual consistency

**Definition.** "The storage system guarantees that if no new updates are made to the object, eventually all accesses will return the last updated value." The period between an update and the moment every observer is guaranteed to see it is the **inconsistency window** (`vogels2009eventually`).

The definition presupposes one order of updates, so with concurrent writes it needs the conflict rule of [§7](#7-resolving-concurrent-writes-lww-siblings-crdts). It also assumes partitions heal and updates are eventually delivered (assumption, ours). What it leaves open: it says nothing about what a read returns *during* the window, it does not say *which* value wins when writes conflict, and it gives no time bound on its own. Vogels notes the window's maximum size can be determined only "if no failures occur", from factors such as communication delays and replica load.

**Why systems choose it.** Writes are accepted at a replica without waiting for other replicas. Dynamo's shopping-cart service "requires that it can always write to and read from its data store" (`decandia2007dynamo` §1). That is the availability requirement; reading it as the reason Dynamo chose eventual consistency is our interpretation.

**Where you meet it by default.**

* **DynamoDB reads:** eventual is the default for tables; "eventually consistent reads are half the cost of strongly consistent reads" (`dynamodbdocs2026readconsistency`); the same page lists eventually consistent reads as supported on tables, local secondary indexes and global secondary indexes, and states that all reads from a DynamoDB stream are eventually consistent.
* **DynamoDB global tables** default to multi-Region eventual consistency, replicating "typically within a second or less"; a multi-Region strong consistency mode exists as an alternative (`dynamodbdocs2026globaltables`).
* **Asynchronous primary-backup replication.** "If the primary fails before the logs are shipped, reading from the promoted backup will produce old, inconsistent values" (`vogels2009eventually`). Redis replicates asynchronously by default; even `WAIT` "does not turn a set of Redis instances into a CP system with strong consistency: acknowledged writes can still be lost during a failover" (`redisdocs2026replication`).
* **DNS caches** are time-bounded stale copies: the TTL "is a time limit on how long an RR can be kept in a cache", and "if a change can be anticipated, the TTL can be reduced prior to the change to minimize inconsistency during the change" (`rfc1034dns`). Calling this eventual consistency is our inference from that text.

**Demo.** [`code/eventual-consistency`](code/eventual-consistency/main.go) has two replicas and a background replication goroutine. `write k=v` on replica A is accepted and returns at t = 0. A read of `k` on replica B at about 30 ms prints `STALE`; the sync is applied at about 200 ms; a read at about 260 ms returns `"v"`. The demo prints the measured times (31, 201 and 262 ms in the run used for this final text; they vary by a few milliseconds between runs) and ends with a convergence summary.

### Rules people get wrong

* **"Eventual means soon."** It means *if writes stop*. Under continuous writes a reader may never observe a quiescent state; the guarantee is about convergence, not freshness.
* **"Eventually consistent systems are inconsistent."** Within the window they are stale; the promise is that they converge. Whether they converge to the *right* value is the conflict rule's job.
* **"Stale reads are rare, so ignore them."** For seat claims, a read of a stale cache followed by an unconditional write is a double sale; the claim path therefore uses a compare-and-set on the linearizable seat key, not a cache. Use the model per operation, not per database ([§8](#8-choosing-a-model-per-component)).

> **Tradeoff (the ledger entry):** serving the event page and search from eventually consistent replicas costs stale seat counts for as long as replication lags; accepted because those reads are cacheable, 100× more frequent than seat claims (assumption (ours)), and the claim path re-checks the real inventory. The cache TTL bounds how long a cached banner can lag the replica it reads from. Replication lag under that replica has no bound in this design, so the banner's total staleness is unbounded; that is tolerable only because the claim path does not read the banner.

---

## 7. Resolving concurrent writes: LWW, siblings, CRDTs

When two replicas accept writes to one key without talking, the system must pick, keep both, or merge. Three families (the columns are not exclusive: a CRDT can also be a last-write-wins register, as Cassandra's data type shows below):

| | Last write wins (LWW) | Siblings via version vectors | CRDT (merge by construction) |
| :--- | :--- | :--- | :--- |
| **Mechanism** | keep the write with the highest timestamp | keep every concurrent version; hand the set to the reader or application | the data type defines a merge every replica computes identically |
| **Concurrent write fate** | one is silently dropped | both survive until merged | both contribute, as the type specifies |
| **Needs** | a total order on timestamps | a vector per version | a merge with the right algebraic properties |
| **Main cost** | lost updates; depends on clocks | metadata growth; app merge code | limited to types that have such a merge |
| **Products** | Dynamo (paper, timestamp mode), Cassandra, DynamoDB global tables, Redis strings (non-counter) in Active-Active | Dynamo (paper), Riak with `allow_mult` | Riak data types, Redis Software Active-Active |

### Last write wins

* **Cassandra:** "every mutation is timestamped (including deletes) and then the latest version of data is the 'winning' value". The timestamp comes "either from a client clock or, absent a client-provided timestamp, from the coordinator node's clock", and "Cassandra's correctness does depend on these clocks, so make sure a proper time synchronization process is running such as NTP" (`cassandradocs2026versioning`). Resolution is per column: "each column in a row resolves concurrent mutations according to last-write-wins conflict resolution", so updates to different columns of a row do not conflict.
* **DynamoDB global tables:** if the same item is modified in several Regions at once, DynamoDB uses "the modification with the latest internal timestamp on a per-item basis", and the item converges to the version created by the last write (`dynamodbdocs2026globaltables`). Whether that internal timestamp is a total order in the sense used here is not stated by the source; we treat it as one.
* **Dynamo (paper):** its "timestamp based reconciliation" mode is "last write wins"; "i.e., the object with the largest physical timestamp value is chosen as the correct version". The paper names "the service that maintains customer's session information" as a user of this mode (`decandia2007dynamo` §6).

**Where LWW breaks.** An LWW register assumes timestamps: "we assume the timestamps generated are totally ordered and compatible with the happens-before relation" (`preguica2018crdt` §4.1). Wall clocks with skew violate the second half: a write that causally follows another can carry the smaller timestamp. Derived (here "later" means later in true time): let the earlier write be stamped by a clock with offset `a`, and the later write (true gap `g` after it) by a clock with offset `b`. The later write's stamp is `t + g + b` and the earlier's is `t + a`, so the later write loses exactly when `a − b > g`. The condition is one-sided: the later write survives while its clock is not behind the earlier clock by more than `g`. The derivation assumes unique timestamps; ties need the tie-break noted under the building blocks below.

### Siblings

Riak, with `allow_mult` set to `true`, creates sibling values for concurrent writes; with `false` it relies on "simple timestamp resolution" (`riakdocs2026causalcontext`). Its causal context comes "in two forms in Riak: vector clocks and dotted version vectors", and "In Riak versions 2.0 and later, we recommend using dotted version vectors instead" (`riakdocs2026causalcontext`).

### CRDTs

A **conflict-free replicated data type** is "an abstract data type, with a well defined interface, designed to be replicated at multiple nodes", where (i) any replica can be modified without coordinating with others and (ii) "when any two replicas have received the same set of updates, they reach the same state, deterministically" (`preguica2018crdt` §1). The overview credits Shapiro et al. with the theoretical foundations (`preguica2018crdt` §1, citing its reference [65]). Two styles:

* **State-based.** Replicas exchange state and merge. All replicas converge if (i) the states form a join semilattice (a partial order in which every pair of states has a least upper bound), (ii) every update is an inflation (`s ≤ u(s)`), and (iii) merge is the join (least upper bound). The join is commutative, associative and idempotent, so merge order and duplicate delivery do not matter. It is enough that the synchronisation graph is connected (`preguica2018crdt` §3.1.1).
* **Operation-based.** Replicas broadcast updates. They converge if effector operations delivered in causal order commute; if delivery may be out of causal order all effectors must commute; if delivery may repeat, they must also be idempotent. "Most operation-based CRDT designs require exactly-once and causal delivery" (`preguica2018crdt` §3.1.2). That is a delivery guarantee someone must provide: see [HLD 13](../../04-asynchronous-processing/02-delivery-semantics/README.md).

**Building blocks** (`preguica2018crdt` §2.1.1, §2.1.3, §4.1, §4.1.1):

* **Counter, state-based** (§4.1): per-replica partial values aggregated into the global value. Supporting decrements needs two arrays, one for positive and one for negative additions; the paper keeps them separate "to guarantee that the Counter respects the properties for being a state-based CRDT", and the merge takes the maximum per entry. The grow-only form with only increments is commonly called a G-Counter; the two-array form a PN-Counter (naming is our usage, not read in a fetched page).
* **LWW register** (§2.1.1, §4.1): a value and a timestamp; merge keeps the larger timestamp. Equal timestamps need a deterministic tie-break, such as a replica id, for the merge to be a function of the state alone (our note; the paper does not discuss ties).
* **Sets** (§2.1.3): the concurrent add-and-remove outcome is a *design choice*: add-wins, remove-wins or last-writer-wins are three different types.
* **Space** (§4.1.1): CRDT designs "typically store metadata that grows linearly with the number of replicas for tracking concurrency and causal predecessors", and older designs also kept tombstones (markers that a value was deleted).

**Products.**

* **Riak** data types are "based on convergent replicated data types (CRDTs)", and include flags, registers, counters, sets, maps (and hyperloglogs) (`riakdocs2026datatypes`).
* **Redis Software Active-Active** (the commercial product; its documentation says geo-distribution "is based on CRDT technology") "only use[s] conflict-free replicated data types" and calls its model strong eventual consistency (`redisdocs2026activeactive`). The same product's string type uses last write wins (below), so that blanket statement is narrower than it reads.
* **Cassandra's own description:** it "uses a Last-Write-Wins Element-Set conflict-free replicated data type for each CQL row" (`cassandradocs2026versioning`). So its LWW is also a CRDT: the element set is a set CRDT whose conflict rule is last write wins, and an LWW register is its single-value case. The documentation gives per-column resolution (above) and this row-level description side by side; we read them as one mechanism at two granularities (our reading). The cost is not the merge algebra; it is that the winner is chosen by clock.

**Redis counters.** In open-source Redis, `INCR` is an atomic operation on the copy it runs against, which "increment[s] the number stored at key by one" and is "limited to 64 bit signed integers" (`redisdocs2026incr`). Replication is asynchronous (`redisdocs2026replication`), and the open-source command is not a CRDT. Redis Software Active-Active is different. Plain strings use last write wins on a wall-clock timestamp, but "when you're using a string as counter (for instance, with the INCR or INCRBY commands), then conflicts will be resolved semantically", and "counters accumulate the total counter operations across all member Active-Active databases" (`redisdocs2026strings`). Here the merge adds the operations rather than choosing one.

**What a CRDT cannot do.** Convergence is not invariant preservation. Two replicas that each start from a shared counter of one seat left can each apply one local decrement. Counting the shared base once, the merged counter is `1 − 1 − 1 = −1` (derived, under an encoding where the base is a single positive contribution). The problem of enforcing numeric invariants over eventually consistent counters motivated the bounded counter (`balegas2015bounded`). The seat claim stays a linearizable single-key operation ([§2](#2-linearizability)); a CRDT is for counts with no invariant to enforce: views, likes, per-region sales tallies.

**Demo.** [`code/crdt`](code/crdt/main.go). *G-Counter:* three replicas increment concurrently, R1 twice, R2 three times, R3 once (`{R1:2}`, `{R2:3}`, `{R3:1}`), then merge in three different orders (A merges R2 then R3; B merges R3 then R1; C merges R1 then R2). Every replica ends at `{R1:2, R2:3, R3:1}` with value 6, and the demo prints `CONVERGED`. *LWW register:* A sets `"value-from-A"` at timestamp 10, B sets `"value-from-B"` at timestamp 20, concurrently; after merging both ways each holds `"value-from-B"` at 20. The demo's own caveat: the winner is decided by the clock, not by correctness.

### Rules people get wrong

* **"LWW is a safe default."** It silently drops one of two concurrent writes, and with skewed clocks it can drop the causally later one ([derivation above](#last-write-wins)).
* **"NTP makes LWW correct."** Cassandra's documentation says its correctness *depends on* synchronised clocks (`cassandradocs2026versioning`). Synchronisation narrows the skew `a − b`; it does not make it zero (our inference).
* **"A CRDT resolves the conflict."** It makes every replica compute the *same* answer. Whether that answer is the one the business wants is a design question (add-wins versus remove-wins).
* **"CRDTs need no delivery guarantees."** State-based ones need only a connected synchronisation graph (`preguica2018crdt` §3.1.1); that they also tolerate reordering and duplicate delivery follows from the join properties (our inference). Operation-based ones need reliable, usually causal, delivery (`preguica2018crdt` §3.1.2).

> **Tradeoff (the ledger entry):** using a CRDT counter for event-page views costs the ability to enforce a bound on the count; accepted because a view count has no invariant to violate, and merging needs no coordination between regions.

---

## 8. Choosing a model per component

Choose per **operation**, not per database. Two questions decide it: the rule for concurrent writes (the flowchart), and whether a read may be stale. A stale-tolerant read takes eventual consistency with a written-down staleness budget, whatever the write rule. A cache TTL bounds the cache, not replica lag. The flowchart's questions, in order:

```mermaid
flowchart TD
    Q1{"Would two concurrent writes cause an<br/>irreversible loss, such as a double sale?"}
    Q1 -- yes --> LIN["Linearizable on that one key<br/>compare-and-set via leader or consensus"]
    Q1 -- no --> Q2{"Must a reader never see an effect<br/>before its cause?"}
    Q2 -- yes --> CAU["Causal, or session guarantees<br/>read-your-writes, monotonic reads"]
    Q2 -- no --> Q3{"Must the merged value keep an invariant,<br/>such as a count never below zero?"}
    Q3 -- yes --> LIN2["Linearizable compare-and-set on that key,<br/>or a bounded counter"]
    Q3 -- no --> Q4{"Can concurrent writes be merged by a rule<br/>that ignores their order?"}
    Q4 -- yes --> CRDT["CRDT: counter, set"]
    Q4 -- no --> Q5{"Is dropping one of two concurrent<br/>writes acceptable?"}
    Q5 -- yes --> LWW["LWW, with the clock-skew budget written down"]
    Q5 -- no --> SIB["Siblings via version vectors,<br/>application merge"]
```

Applied to the spine. These are our design choices, not measurements:

| Component | Operation | Model and conflict rule | Reason |
| :--- | :--- | :--- | :--- |
| Seat inventory | claim seat B7 | linearizable compare-and-set on the seat key | a double sale is irreversible |
| Seat inventory | release a declined hold | compare-and-set against the hold's version | a late release must not overwrite a newer hold |
| Orders | "my orders" page after purchase | read-your-writes (sticky session or version token) | the customer just paid and must see it |
| Orders | order status history | causal | "refunded" must not appear before "cancelled" |
| Event page | seats-left banner | eventual; the cache TTL bounds the cache, not replica lag (accepted, since the claim re-reads the key) | cacheable, re-checked on claim |
| Event page | cumulative views | CRDT counter (grow-only) | no invariant; merges without coordination |
| Cart (multi-device) | add and remove items | CRDT set (add-wins) or siblings with merge | losing an added item is worse than a stray one (assumption (ours)) |
| Search | index of events | eventual, staleness unbounded (accepted) | rebuilt from the source of truth |
| Notifications | order-event ordering | causal, per order | effect never before cause |

> **Tradeoff (the ledger entry):** choosing the model per operation costs a documented consistency map and a different code path per component; accepted because one model for the whole platform is either too weak for seat claims or too slow for the event page.

---

## Failure modes

Codes are this course's own list; see [Sources](#sources), Unsupported. This module uses F1, F2 and F5 to F10; F3 and F4 cover failures this module does not treat.

| Code | How it appears here | Which section |
| :--- | :--- | :--- |
| **F1** single point of failure | the leader of a linearizable partition; while it is gone or its lease (a time-limited leadership grant) has not expired, claims on that partition stop (a new leader "won't serve any writes or consistent reads until the previous leader's lease expires", `elhemali2022dynamodb` §3) | §2 |
| **F2** hot spot | every seat claim for one popular event hits the same linearizable key range (derived, no measurement) | §2, §8 |
| **F5** split brain or divergence under partition | two regions each accept `B7 = held`; the replicas diverge until merge | opening scene, §7 |
| **F6** stale or lost write | a stale read after an acknowledged write; an LWW merge dropping a write; a `w: 1` write rolled back | §2, §5, §6, §7 |
| **F7** duplicate or lost message | most operation-based CRDTs need exactly-once, causal delivery | §7 |
| **F8** unbounded growth | vector-clock entries, CRDT metadata and tombstones, sibling sets | §4, §7 |
| **F9** time and clock assumptions | LWW timestamps compared across skewed clocks | opening scene, §7 |
| **F10** silent failure | an LWW merge raises no error when it discards a write | opening scene, §7 |

---

## Worked example: the on-sale partition

**Assumptions (ours), used throughout:** two regions, US and EU; 20,000 seats; the inter-region link is down for 90 s; the EU clock is 300 ms behind the US clock; the clock offsets are constant, and an offset is clock reading minus true time (so the EU offset is −300 ms); the scene has one replica of the seat key per region, so region, replica and node are the same there; Bruno's write follows Asha's by 50 ms; a payment decline arrives 100 ms after the hold, and the release reaches the EU region; the seat claim touches only the seat key; no call errors or retries; inter-region round trip 80 ms; seat B7 starts free; holds never expire. For F the seat key has three replicas, two in the US and one in the EU, so the EU side is the minority. None of these is measured; they are chosen to make the arithmetic visible. The numbers show what these parameters imply; they do not validate the design.

**A. LWW on the seat key, replaying the opening scene.** Here `a` is the US offset (0) and `b` the EU offset (−300 ms).

| Step | True time | Region | Write | Timestamp stamped | Notes |
| :-: | :-: | :-: | :--- | :-: | :--- |
| 1 | `t0` | US | `B7 = held(Asha)` | `t0` | US clock exact (assumption) |
| 2 | `t0 + 50 ms` | EU | `B7 = held(Bruno)` | `t0 + 50 − 300 = t0 − 250` | written during the partition |
| 3 | `t0 + 100 ms` | EU | `B7 = released` (payment declined) | `t0 + 100 − 300 = t0 − 200` | EU clock 300 ms behind (assumption) |

Merge keeps the largest timestamp: `t0` for the hold, against `t0 − 250` and `t0 − 200`, so `held(Asha)` wins. By the derivation in [§7](#last-write-wins), a later write loses when `a − b > g`, where `a` and `b` are the offsets of the earlier and later writers. Bruno's write (`g = 50` after the hold): `0 − (−300) = 300 > 50`, so it loses. The release (`g = 100`): `300 > 100`, so it also loses. To keep the release, the EU clock may run behind the US clock by at most 100 ms: the condition is `b ≥ a − g = −100 ms`. A clock ahead of the US clock makes the release win, so the condition is one-sided. For Bruno's hold to lose, b < −50 ms (its stamp is t0 + 50 + b, which must not be later than t0; at −50 ms the stamps tie). So the scene's two losses both happen when b < −100 ms (at −100 ms the stamps tie, and the tie-break decides), and the release is kept for b > −100 ms (at −100 ms it is a tie, and only the tie-break decides). Nothing in the system reports a violation (F10). These numbers are assumptions; the table shows what they imply, not what the system does.

**B. Version vectors on the same key.** Both regions start from the empty clock `{}`; an entry that is absent counts as 0.

1. US writes: `{US:1}`. EU writes concurrently: `{EU:1}`.
2. Compare: `{US:1}` is not `≤ {EU:1}` (US entry 1 > 0) and `{EU:1}` is not `≤ {US:1}`. They are concurrent: two siblings, both returned to the caller.
3. The application resolves (a business rule, our example: the earlier authorised payment keeps the seat, the other is refunded) and writes back with the merged context, coordinated at US: `{US:2, EU:1}`. That clock dominates both siblings, so both are superseded.

Cost: 2 entries here; one per coordinating node in general (`decandia2007dynamo` §4.4), truncated at a threshold (the paper's example: 10).

**C. G-Counter for event-page views** (given: the output of `code/crdt`): R1 = 2, R2 = 3, R3 = 1; any merge order ends at `{R1:2, R2:3, R3:1}`, value `2 + 3 + 1 = 6`.

**D. Seats left, as a PN-counter** (derived; the grow-only counter in C cannot decrement, so D needs the two-array form): the shared initial 1 seat is counted once; each region applies one local decrement; merged value `1 − 1 − 1 = −1`. One more ticket was sold than existed. A CRDT converges to −1 faithfully. The fix is not a better merge but moving the claim to a linearizable single-key compare-and-set ([§2](#2-linearizability)), or a bounded counter (`balegas2015bounded`).

**E. Quorum overlap is not enough** (derived), `N = 3`, `W = 2`, `R = 2`, `R + W = 4 > N = 3`. Replica contents at the moment of the counterexample in [§2](#2-linearizability): A holds `v1`, B and C hold `v0`. Reader 1 reads {A, B}: highest version `v1`. Reader 2, invoked after reader 1 returned, reads {B, C}: highest version `v0`. The read set always overlaps the *completed* write set, but this write was not complete.

**F. What linearizability would cost on the claim path** (a counterfactual: the scene's store uses LWW, not this; derived from the assumed 80 ms round trip and the replica placement above). A claim from the US can reach a quorum of two inside the US and pays no inter-region round trip. A claim from the EU must reach a US replica: one 80 ms round trip. During the 90 s partition the EU side (one replica of three) is the minority and cannot make progress (`jepsen2026linearizable`): its buyers would be refused rather than double-sold. The US side holds two of three replicas and keeps selling. The cost depends on where a claim originates, not only on the model.

---

## Design exercise

> *Paper-based. Think, then write.*

**Task.** The platform adds a third region, `AP`. Five requirements arrive:

* **(a)** claiming a seat must never sell it twice, even during a region partition
* **(b)** after paying, a customer must see the new order on "my orders" on their next page load, which may be served by a different node
* **(c)** each region shows a live "people viewing this event" count
* **(d)** a customer edits their cart on a phone and a laptop at the same moment; both edits must survive
* **(e)** payments writes "declined" and the orders service writes "released" for the same seat; they can land on different replicas

1. For each of (a) to (e), name **one model and conflict rule** and **one alternative you rejected, with the reason**. Answer before you reread the [decision flowchart](#8-choosing-a-model-per-component) in §8.
2. For (a): what happens to buyers whose region cannot reach a majority during a partition? Is that acceptable? State who decides.
3. For (e): suppose the seat key is last-write-wins and the payment decline arrives 100 ms after the hold. Write the inequality for the **largest amount the EU clock can run behind the US clock** and still keep the release, and compute it.
4. For (d): the cart is a CRDT set. Which concurrent-remove behaviour do you pick, add-wins or remove-wins, and what does each cost the customer?
5. For (b): name two ways to deliver read-your-writes without a linearizable read. State what each requires of the client or the router.

<details>
<summary>Check your answers after writing them</summary>

* (a) model: linearizable compare-and-set on the seat key (leader or consensus). Rejected: a CRDT counter of seats left, because it converges to a negative count ([worked example D](#worked-example-the-on-sale-partition)). Minority-side buyers are refused during the partition; that is the CAP trade, and the product owner decides it, not the engineer. With three regions, a partition that isolates one region leaves two with a majority, so only that region's buyers wait
* (b) model: read-your-writes; conflict rule: none for one session, and a version token (the client's last write version) for a second device, which is a version check rather than a merge. Mechanism: routing the session to the same replica (stickiness) or by having the client keep the version of its last write and discard older reads (`vogels2009eventually`). Rejected: linearizable reads for the whole page, which pays the quorum cost on every page view. Stickiness requires the router to pin the session and to handle failover of the pinned replica; version tokens require the client to store the version returned by its write, send it with the read, and the replica to wait until it has that version
* (c) model: a PN-counter per region (increment on join, decrement on leave), summed at read time. The count is exact for the leaves it has seen and stale under partition; a client that crashes without reporting a leave leaves its count in place, and the design accepts that. Rejected: a single linearizable counter, which makes the busiest key in the system a coordination point for a number nobody audits. A grow-only counter, as used for cumulative views in [§8](#8-choosing-a-model-per-component), cannot show viewers leaving
* (d) model: add-wins set. Requirement (d) as written cannot hold for the same item under set semantics: a concurrent remove and add of one item cannot both take effect. Add-wins keeps the item and absorbs the remove; remove-wins keeps it removed and absorbs the add. Either way one edit is lost, so (d) as written fails for the same item under any set rule. So either narrow (d) to different items, or model each quantity as a PN-counter, where both edits add up. Rejected: remove-wins, because it loses an item the customer just added, which is worse for a cart (assumption (ours)). Add-wins has the reverse cost: a removal on the phone can be undone by a re-add on the laptop.
* (e) model: linearizable compare-and-set on the seat key, the same as (a). The orders service writes "released" only if the seat is still held by that order's hold, so a late release cannot overwrite a newer hold. Rejected: LWW on the seat key, where the release survives only while the EU clock is at most 100 ms behind the US clock (`b ≥ a − g`, from `a − b > g` in [§7](#last-write-wins))

</details>

**Why this exercise matters.** Naming a consistency model is the easy half. The marks in a design interview are in saying what happens at the *edge*: what the minority side sees during a partition, which clock the system trusts, and what the merge does to the second write. A candidate who can compute the clock-skew tolerance of their own design has seen the failure, not just named the model.

---

## Where the literature disagrees

Each item names a belief that is common among practitioners and the source that settles it.

* **x86-TSO as "per-location sequential consistency".** Sources: "modern x86 multiprocessors do not have a sequentially consistent semantics" (`sewell2010x86tso` §1); the store-buffering result "cannot arise from any interleaving" of the two processors' operations. Our reading: x86-TSO is weaker than sequential consistency by one reordering (a load may overtake an earlier store to a different location). No fetched source describes it as "per-location sequential consistency".
* **"A read after an acknowledged write sees it" for ZooKeeper.** Source: "a read operation may return a stale value, even though a more recent update to the same znode has been committed" (`hunt2010zookeeper` §4.4). The ZooKeeper documentation lists "Sequential Consistency: Updates from a client will be applied in the order that they were sent" and states that it does not guarantee "Simultaneously Consistent Cross-Client Views" (`zookeeperdocs2026programmers`). Writes are linearizable, reads are served locally and may be stale until `sync`; ZooKeeper's "sequential consistency" is per-client update order, not Lamport's definition (`lamport1979sequential`).
* **Redis `INCR` as a CRDT or as last-write-wins.** Sources: Active-Active strings use "last write wins", "except in the case of string counters", where "counters accumulate the total counter operations across all member Active-Active databases" (`redisdocs2026strings`); open-source `INCR` is an atomic command on one copy (`redisdocs2026incr`) with asynchronous replication (`redisdocs2026replication`). The CRDT counter is Redis Software Active-Active only, and it accumulates; it is not last-write-wins.
* **DynamoDB and vector clocks.** Sources: the vector clock description is in the 2007 Dynamo paper (`decandia2007dynamo` §4.4); the DynamoDB service paper says its design derives from Dynamo and describes a Multi-Paxos leader per partition (`elhemali2022dynamodb` §2, §3); global tables use "last writer wins" (`dynamodbdocs2026globaltables`); Cassandra's documentation contrasts itself with "the original Dynamo paper where deterministic versions and vector clocks were used" (`cassandradocs2026versioning`). The vector-clock description this module uses for Dynamo is the 2007 paper's; Riak documentation also uses vector clocks, alongside dotted version vectors.
* **Quorum overlap and "strong consistency".** Source: "If W+R > N, then the write set and the read set always overlap and one can guarantee strong consistency" (`vogels2009eventually`), where strong consistency is defined as "After the update completes, any subsequent access (by A, B, or C) will return the updated value". The definition covers completed updates. Linearizability additionally constrains reads concurrent with an in-flight write ([§2 counterexample](#rules-people-get-wrong-linearizability)), and Cassandra routes its linearizable path through Paxos (`cassandradocs2026guarantees`). Quorum overlap gives read-after-completed-write; linearizability needs more.
* **Causal consistency "available during partitions".** Source: "sticky available ... clients must stick to the same server" (`jepsen2026causal`). Available only for clients that keep their server.
* **"Linearizability needs a global clock."** Herlihy and Wing define linearizability by invocation and response, with a real-time precedence relation between operations (`herlihy1990linearizability`); their definition is stated over invocation and response events, not clock readings (our reading). No fetched source defines "strict consistency" (every read returns the latest write in absolute time), so the module does not use it as a model; see Unsupported below.

---

## Sources

All pages were fetched or checked on the access date shown (2026-12-10). Where a publisher blocked automated fetching, the entry says which copy the text was read from.

### (a) Papers, RFCs and specifications

- [Linearizability: A Correctness Condition for Concurrent Objects](https://doi.org/10.1145/78969.78972) — Maurice P. Herlihy, Jeannette M. Wing. ACM Transactions on Programming Languages and Systems 12(3):463–492, 1990. `herlihy1990linearizability` · accessed: 2026-12-10 · owns the definition of linearizability, locality and nonblocking, and the sequential-versus-linearizable comparison. The DOI page is not readable by automated clients; quotations were checked against a saved copy of the paper, and the metadata against the Crossref record
- [How to Make a Multiprocessor Computer That Correctly Executes Multiprocess Programs](https://doi.org/10.1109/TC.1979.1675439) — Leslie Lamport. IEEE Transactions on Computers C-28(9):690–691, 1979. `lamport1979sequential` · accessed: 2026-12-10 · owns the definition of sequential consistency. Quotation checked against the two-page PDF copy saved for this module (accessed 2026-12-10); the Crossref record gives the same title, author, volume and pages
- [Time, Clocks, and the Ordering of Events in a Distributed System](https://doi.org/10.1145/359545.359563) — Leslie Lamport. Communications of the ACM 21(7):558–565, 1978. `lamport1978clocks` · accessed: 2026-12-10 · owns happened-before, concurrency and the clock condition. The ACM page was blocked; quotations were checked against a saved copy, and the metadata against the Crossref record
- Virtual Time and Global States of Distributed Systems — Friedemann Mattern. The copy is the author's PDF, marked "edited version, with minor alterations" on its first page, of a paper for the International Workshop on Parallel and Distributed Algorithms (Château de Bonas, October 1988), published in *Parallel and Distributed Algorithms* (North-Holland, 1989). `mattern1989vector` · accessed: 2026-12-10 · owns vector time, its comparison rules and Theorem 10 (section numbers refer to this copy and may differ from the published paper); also reports Fidge's independent work and Parker et al.'s version vectors. No landing page or DOI was located (the Crossref search found no record for this chapter), so no URL is given for the copy whose text is quoted here; the title and author come from its title page. A hosted copy, https://courses.csail.mit.edu/6.895/fall02/papers/Mattern/VirtTime_GlobState.pdf (MIT 6.895 course site), was found by search, but its text was not compared with the copy read
- [Conflict-free Replicated Data Types: An Overview](https://arxiv.org/abs/1806.10254) — Nuno Preguiça. arXiv:1806.10254 [cs.DC], 2018. `preguica2018crdt` · accessed: 2026-12-10 · owns the CRDT definition, the state-based and operation-based convergence conditions, and the counter, register and set designs as used here. Quotations were checked against the arXiv PDF fetched in this run
- [Eventually consistent](https://doi.org/10.1145/1435417.1435432) — Werner Vogels. Communications of the ACM 52(1):40–44, 2009. `vogels2009eventually` · accessed: 2026-12-10 · owns the working definition of eventual consistency, the inconsistency window and the session-guarantee variants. The ACM page was blocked; the quotations were read from the author's posting "Eventually Consistent – Revisited" (December 23, 2008) on allthingsdistributed.com, which covers the same definitions, and were not compared with the CACM article's text
- [Dynamo: Amazon's Highly Available Key-value Store](https://doi.org/10.1145/1294261.1294281) — Giuseppe DeCandia, Deniz Hastorun, Madan Jampani, Gunavardhan Kakulapati, Avinash Lakshman, Alex Pilchin, Swaminathan Sivasubramanian, Peter Vosshall, Werner Vogels. SOSP 2007, pp. 205–220. `decandia2007dynamo` · accessed: 2026-12-10 · owns vector clocks in Dynamo, clock truncation, reconciliation strategies and the divergent-version statistics. The ACM page was blocked; quotations were read from the authors' copy at allthingsdistributed.com/files/amazon-dynamo-sosp2007.pdf, and the authors and venue from Crossref
- [x86-TSO: A Rigorous and Usable Programmer's Model for x86 Multiprocessors](https://doi.org/10.1145/1785414.1785443) — Peter Sewell, Susmit Sarkar, Scott Owens, Francesco Zappa Nardelli, Magnus O. Myreen. Communications of the ACM 53(7):89–97, 2010. `sewell2010x86tso` · accessed: 2026-12-10 · owns the statement that x86 is not sequentially consistent and the store-buffer model. The ACM page was blocked; quotations were read from the authors' copy at cl.cam.ac.uk ("Final version of CACM Research Highlights paper, May 17, 2010")
- [ZooKeeper: Wait-free Coordination for Internet-scale Systems](https://www.usenix.org/conference/usenix-atc-10/zookeeper-wait-free-coordination-internet-scale-systems) — Patrick Hunt, Mahadev Konar, Flavio P. Junqueira, Benjamin Reed. USENIX ATC 2010. `hunt2010zookeeper` · accessed: 2026-12-10 · owns A-linearizable writes, FIFO client order, local reads and `sync`
- [Don't Settle for Eventual: Scalable Causal Consistency for Wide-Area Storage with COPS](https://doi.org/10.1145/2043556.2043593) — Wyatt Lloyd, Michael J. Freedman, Michael Kaminsky, David G. Andersen. SOSP 2011, pp. 401–416. `lloyd2011cops` · accessed: 2026-12-10 · owns causal+ consistency. The ACM page was blocked; quotations were read from the authors' copy at cs.cmu.edu/~dga, and the metadata from Crossref
- [Consistency in Non-Transactional Distributed Storage Systems](https://arxiv.org/abs/1512.00168) — Paolo Viotti, Marko Vukolić. arXiv:1512.00168 [cs.DC], 2015 (v4, 2016). `viotti2015consistency` · accessed: 2026-12-10 · owns the survey and partial order of more than 50 consistency notions
- [Extending Eventually Consistent Cloud Databases for Enforcing Numeric Invariants](https://arxiv.org/abs/1503.09052) — Valter Balegas, Diogo Serra, Sérgio Duarte, Carla Ferreira, Rodrigo Rodrigues, Nuno Preguiça, Marc Shapiro, Mahsa Najafzadeh. arXiv:1503.09052, 2015. `balegas2015bounded` · accessed: 2026-12-10 · owns the observation that eventually consistent stores cannot enforce numeric invariants across replicas and the bounded counter that addresses it. Only the abstract was read
- [Amazon DynamoDB: A Scalable, Predictably Performant, and Fully Managed NoSQL Database Service](https://www.usenix.org/conference/atc22/presentation/elhemali) — Mostafa Elhemali, Niall Gallagher, Nicholas Gordon, Joseph Idziorek, Richard Krog, Colin Lazier, Erben Mo, Akhilesh Mritunjai, Somu Perianayagam, Tim Rath, Swami Sivasubramanian, James Christopher Sorenson III, Sroaj Sosothikul, Doug Terry, Akshat Vig. USENIX ATC 2022. `elhemali2022dynamodb` · accessed: 2026-12-10 · owns the DynamoDB service's replication design (Multi-Paxos leader per partition) and its relation to Dynamo
- [RFC 1034: Domain Names — Concepts and Facilities](https://www.rfc-editor.org/rfc/rfc1034) — P. Mockapetris. Network Working Group, November 1987. `rfc1034dns` · accessed: 2026-12-10 · owns the meaning of the DNS TTL as a cache time limit and the advice to reduce it before a change

### (b) Official product documentation

- [Dynamo (Cassandra architecture)](https://cassandra.apache.org/doc/latest/cassandra/architecture/dynamo.html) — Apache Cassandra project documentation. `cassandradocs2026versioning` · accessed: 2026-12-10 · owns Cassandra's timestamp versioning, last-write-wins, its dependence on clocks and the contrast with Dynamo
- [Guarantees (Cassandra architecture)](https://cassandra.apache.org/doc/latest/cassandra/architecture/guarantees.html) — Apache Cassandra project documentation. `cassandradocs2026guarantees` · accessed: 2026-12-10 · owns Cassandra's Paxos-based linearizable lightweight transactions
- [DynamoDB read consistency](https://docs.aws.amazon.com/amazondynamodb/latest/developerguide/HowItWorks.ReadConsistency.html) — Amazon Web Services. `dynamodbdocs2026readconsistency` · accessed: 2026-12-10 · owns eventually and strongly consistent reads in DynamoDB
- [DynamoDB global tables: how they work](https://docs.aws.amazon.com/amazondynamodb/latest/developerguide/V2globaltables_HowItWorks.html) — Amazon Web Services. `dynamodbdocs2026globaltables` · accessed: 2026-12-10 · owns multi-Region eventual and strong consistency modes and last-writer-wins conflict resolution
- [Active-Active geo-distributed Redis](https://redis.io/docs/latest/operate/rs/databases/active-active/) — Redis. `redisdocs2026activeactive` · accessed: 2026-12-10 · owns Redis Software's CRDT-based Active-Active model
- [Develop applications with Active-Active databases: strings](https://redis.io/docs/latest/operate/rs/databases/active-active/develop/data-types/strings/) — Redis. `redisdocs2026strings` · accessed: 2026-12-10 · owns last-write-wins for strings and accumulating counters in Active-Active
- [Redis replication](https://redis.io/docs/latest/operate/oss_and_stack/management/replication/) — Redis. `redisdocs2026replication` · accessed: 2026-12-10 · owns asynchronous replication and the limits of `WAIT`
- [INCR](https://redis.io/docs/latest/commands/incr/) — Redis command reference. `redisdocs2026incr` · accessed: 2026-12-10 · owns the semantics of `INCR`
- [Developing with Riak KV Data Types](https://docs.riak.com/riak/kv/2.2.3/developing/data-types/index.html) — Riak documentation, Riak KV 2.2.3 (this module did not check whether that is the current release). `riakdocs2026datatypes` · accessed: 2026-12-10 · owns Riak's CRDT-based data types
- [Riak KV causal context](https://docs.riak.com/riak/kv/2.2.3/learn/concepts/causal-context/index.html) — Riak documentation, Riak KV 2.2.3 (this module did not check whether that is the current release). `riakdocs2026causalcontext` · accessed: 2026-12-10 · owns Riak's siblings, timestamp resolution, vector clocks and dotted version vectors
- [Causal Consistency and Read and Write Concerns](https://www.mongodb.com/docs/manual/core/causal-consistency-read-write-concerns/) — MongoDB Manual. `mongodbdocs2026causal` · accessed: 2026-12-10 · owns MongoDB's causal-consistency guarantees and the concerns that provide them
- [ZooKeeper Programmer's Guide](https://zookeeper.apache.org/doc/r3.9.3/zookeeperProgrammers.html) — Apache ZooKeeper documentation, 3.9 release line. `zookeeperdocs2026programmers` · accessed: 2026-12-10 · owns ZooKeeper's stated guarantees

### (c) Engineering write-ups

These are third-party analyses, not write-ups by the systems' builders. Each is cited for a model's definition or availability classification, which the papers above do not state in these words.

- [Linearizability](https://jepsen.io/consistency/models/linearizable) — Jepsen (Kyle Kingsbury). `jepsen2026linearizable` · accessed: 2026-12-10 · owns the availability classification and single-object scope of linearizability. Author line as published on the site; no further author list is given on the page
- [Sequential Consistency](https://jepsen.io/consistency/models/sequential) — Jepsen. `jepsen2026sequential` · accessed: 2026-12-10 · owns the availability classification and staleness note for sequential consistency
- [Causal Consistency](https://jepsen.io/consistency/models/causal) — Jepsen. `jepsen2026causal` · accessed: 2026-12-10 · owns the sticky-available classification of causal consistency and the chat example

### Surveyed in other modules (cited by key, not re-surveyed here)

- `gilbert2002cap` — CAP: owned by [HLD 9 · Fundamental Theorems](../01-fundamental-theorems/README.md).

### Unsupported — this module's own synthesis (no located source)

* **Failure codes F1 to F10.** This course's own taxonomy, used in [Failure modes](#failure-modes).
* **"Sequential implies causal."** Derived in [§1](#1-what-a-consistency-model-is) from the definitions. The survey's partial-order figure (`viotti2015consistency`, Figure 1) is a drawing whose edges we did not read as text.
* **The quorum counterexample** ([§2](#rules-people-get-wrong-linearizability)) and **"quorums recover linearizability by read write-back or a leader"**: derived by us; the Paxos route for Cassandra is sourced, the write-back remark is not.
* **The LWW skew inequality** `a − b > g`: derived by us from the definition of timestamp comparison.
* **The seat-count example** (worked example D) and **the clock-skew, gap, region and round-trip numbers**: assumptions (ours).
* **The mapping of models to ticketing components** (§8 table) and **the 100× read-to-claim ratio**: our design choices and assumption.
* **"Linearization point"** as a name for the instant in the definition: common shorthand; the fetched paper says "takes effect instantaneously at some point between its invocation and its response".
* **"DNS caching is eventual consistency"**: our inference from `rfc1034dns`.
* **"G-Counter" and "PN-Counter" as names** for the two counter forms: our usage; `preguica2018crdt` describes the constructions without those names in the passages read.
* **"Strict consistency"** (every read returns the latest write in absolute time, which would need a global clock): textbook folklore; no fetched source defines it, so the module does not use it as a model.
* **"Causal consistency makes no stronger recency promise than out-of-order protection"**: our reading of `jepsen2026causal`.
* **"Sequential consistency is rare as a product label" and "causal consistency needs no consensus"**: our inferences from the sources in §3 and §5.
* **"Locality is why a lock service or a seat table can offer linearizability per key"**: our inference from `herlihy1990linearizability` §3.1.
* **"Causal consistency and the state-based CRDT tolerance of reordering and duplicate delivery"**: our inferences from `jepsen2026causal` and the join properties in `preguica2018crdt` §3.1.1.
* **"Session guarantees are per-client forms of causal consistency"**: our reading of `vogels2009eventually`.
* **Partitions heal and updates are eventually delivered** (§6), and **customers report the anomalies §5 names**: our assumptions, not sourced.
* **CAP's `C` as this module uses it** is HLD 9's definition; `gilbert2002cap` was not fetched by this module.

---

## Verification note

**Status: 🟡 written, not fully verified.** This note records exactly which gates ran.

**Sources.** Each quotation in this module was checked against a saved copy of its source text, with whitespace normalised, in the final pass. Those copies came from the fetch runs listed in the Sources section. Not read in full, or not read at all:

* the ACM and DOI pages for Herlihy and Wing, Lamport 1978, Vogels's CACM article, Dynamo, Sewell et al. and COPS were blocked to automated clients. Quotations came from saved author or repository copies, and metadata from Crossref
* Mattern: the saved copy has no recorded URL. A hosted copy (MIT 6.895) was found by search, but the web-fetch tool could not decode its PDF, so it was not compared with the copy read. Section numbers are those of the saved copy
* Balegas et al.: abstract only. The bounded counter is described from the abstract
* Viotti et al.: the survey text was read; its partial-order figure was not
* Vogels: the blog posting was read, not the CACM text
* `gilbert2002cap`: not fetched by this module; CAP's `C` is as HLD 9 defines it
* Riak: the cited documentation is version 2.2.3. Whether that is the current release was not checked

**Verifier rounds.** Five memory-less rounds ran, all on Haiku, each with the same prompt on the same file. Round 1 raised 21 unstated assumptions and about 38 inconsistencies. Round 2 raised 24 inconsistencies, including the scene and worked-example mismatch and the seat-key model conflict. Round 3 raised the flowchart and clock-skew points. Round 4 caught a flowchart error introduced by round 3's fix, plus a counter-type error in worked example D. Round 5 raised assumptions about the scene's outcome, the tie boundary and the Redis material. Most findings were fixed. Round 5's residuals below were not fixed.

**Residuals (not fixed).** The write-completion policy (`W = 1`) is implied, not stated. The tie-break at equal timestamps is never named. The scene's intended outcome (one paid buyer, a refund, no stuck hold) is not modelled end to end. The Mattern Theorem 10 proof is not given. The Herlihy and Wing histories H7 and the two-queue example are not reproduced. The contrapositive for Lamport's converse is not shown. Linked sibling modules (HLD 8, 9, 11, 13) may not exist yet.

**Demos.** All four ran with exit 0 in this pass: linearizability prints 50 ms and 301 ms; vector clocks print `CONCURRENT` and `<`; CRDT prints `CONVERGED` for the G-Counter and the LWW register; eventual consistency prints 31, 201 and 262 ms. The timings in the text match these runs, and they vary by a few milliseconds between runs. `go vet` passes. `gofmt -l` flags `code/crdt/main.go` and `code/vector-clocks/main.go`; they were not reformatted, because demo edits were limited to matching the text.

---

**Previous module:** [HLD 9 · Fundamental Theorems](../01-fundamental-theorems/README.md) · **Next module:** [HLD 11 · Distributed Transactions and Consensus](../03-distributed-transactions-consensus/README.md)
