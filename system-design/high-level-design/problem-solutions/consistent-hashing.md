# Consistent Hashing & Sharding Layer — Thought Tree (with HLD-tool retrieval)

🔙 [Back to Problem Solutions & Thought Trees](./README.md) · [Back to HLD master](../README.md) · [Tool catalog](./tool-catalog.md) · [Tool levels](./tool-levels.md)

> **Problem (verbatim, thin)**: "Design a consistent hashing & sharding layer."

That is the whole brief. No node count, no hash function, no scale. Here is the thinking, from nothing.

---

## Seed

> "Before a single box, what *is* this thing? It is the function that maps every key to the one node that owns it — and the entire problem is hidden in a single property that the naive `hash(key) % N` violates outright: when a node is added or removed, only a **fraction** of the keys (about K/N of them) may be remapped, never all of them — which is exactly what a **hash ring + virtual nodes** delivers, where `modulo hashing` remaps everything."

Two things to hold: **placement is computed, not looked up** (no directory, no single point of failure); and the only property that matters is **fractional remapping** — `modulo hashing` remaps ~all keys on a membership change, a `hash ring` + `virtual nodes` remaps ~K/N.

---

## The thought stream (with tool retrieval)

### Thought 1 — "map key → node" is a placement decision on every request

> "Look at the verb. Every read and every write first asks *which node?* — so this mapping sits on the hot path of every single request, and it must be computed without a directory (a directory is an extra hop *and* a single point of failure). The very first answer anyone reaches for is the one-line formula `node = hash(key) % N`: hash the key, take the remainder. Uniform, one arithmetic step, and — for a *fixed* N — flawless."

**Clarifying question #1 — "Is the set of nodes fixed, or does it grow and shrink?"**

*Observation that birthed it:* the naive `% N` formula *depends on N*, so its correctness is held hostage to whether N ever changes.

**The fork:**
- **Fixed N** → modulo is fine; you will never add a node, so the mapping never breaks.
- **Dynamic N** → N changes, so modulo must be thrown away — the property you actually need is that a change remaps *few* keys, not that the formula is one line.

🧰 **Retrieve: `modulo hashing` [L3]** (alias `Mod-N hashing (hash(key) % N)`) — the naive placement whose mapping depends on N. It is the *baseline* this whole problem exists to fix: uniform and O(1), but a single membership change rewrites the home of nearly every key.

### Thought 2 — the failure of modulo is "everything moves at once"

> "Run the experiment. Ten nodes; a key hashes to node 3. Add an eleventh: `% 10` becomes `% 11`, and that same hash now lands on a different node. It is not that modulo is *wrong* — it is that a change in N invalidates the *entire* mapping, so adding one node rewrites the home of ~K keys at once, and every one of those keys is a cache miss or a data migration happening *simultaneously*."

**Clarifying question #2 — "When a node joins or leaves, how many keys may move — all of them, or only a fraction?"**

*Observation that birthed it:* `% N` changes the divisor for every key, so the blast radius of a membership change is the whole keyspace.

**The fork:**
- **Remap everything (modulo)** → one node change = a keyspace-wide stampede; the sharding layer defeats itself at exactly the moment you scale.
- **Remap a fraction (~K/N)** → only the keys that actually *belong* to the changed node move; everything else stays put.

🧰 **Retrieve: `consistent hashing` [L3] + `hash ring` [L2]** — hash the nodes and the keys onto the same circle and map each key to the next clockwise node. A joining node inherits keys only from its immediate clockwise successor; a leaving node hands only its own keys to the next node. That is the ~K/N property: the `hash ring` [L2] is the circular data structure, and `consistent hashing` [L3] is the deterministic placement rule that runs on it.

### Thought 3 — the ring alone is lopsided

> "The ring fixes the *blast radius*, but it quietly assumes every node sits at one fair point on the circle. It does not: hash a node once, and by luck it can own a huge arc or a sliver — so two nodes can hold wildly different numbers of keys even though the keys themselves are spread evenly."

**Clarifying question #3 — "One ring position per node, or many?"**

*Observation that birthed it:* `hash(node)` is itself a random draw, so one point per node produces uneven ownership — balance is not automatic just because the ring is round.

**The fork:**
- **One point per node** → simple, but a node with a lucky hash owns a disproportionate arc; load skews and the "even distribution" promise is false.
- **Many points per node (virtual nodes)** → each node owns many ring positions; the arcs average out, so ownership converges to roughly proportional.

🧰 **Retrieve: `virtual nodes` [L2]** — several ring positions per physical node. They make the arcs statistically even — and they also make rebalancing *gradual*: a new node takes a little from many predecessors instead of one giant arc from a single neighbor (the seed of Thought 7).

### Thought 4 — even keys ≠ even load

> "Balance of keys is not balance of load. One key can be a celebrity — a hot user, a viral object — and no amount of ring fairness helps: that one key pins a torrent of traffic onto whatever node it hashes to, while the other nodes idle."

**Clarifying question #4 — "Is load uniform per key, or are there hot keys that concentrate traffic?"**

*Observation that birthed it:* the ring equalizes *keys*, but a sharding layer is built for *requests* — and one hot key funnels all of its requests into one shard.

**The fork:**
- **Ignore hot keys** → the hot shard melts while the rest sit idle; the sharding achieved nothing for the one key that matters.
- **Defuse the hot shard** → spread the hot key's load (salt the key) or serve it from a cache so the underlying shard stays cold.

🧰 **Retrieve: `Salting` [L4]** (+ **`Cache the hot key` [L4]**, and `Split the hot shard` [L4] for range shards) — hot-shard avoidance. `Salting` appends a random suffix to a hot key to spread its reads/writes across shards (at the cost of fan-out reads); `Cache the hot key` serves the hot item from a cache so the shard never sees the firehose. These are L4 *strategies* — a choice among alternatives layered *on top of* placement, not part of the placement rule itself.

### Thought 5 — is there a simpler function than the ring?

> "The ring needs a sorted structure, and vnodes to stay fair. Before committing to all of that, ask whether the *only* thing you need is the minimal property — 'pick one of N buckets, and remap ~1/N keys when N changes' — without arbitrary weighting or explicit ring state."

**Clarifying question #5 — "Do you need the ring's generality (weights, arbitrary nodes, vnodes), or just the minimal 'which bucket of N' with minimal remap?"**

*Observation that birthed it:* the ring is powerful but carries machinery; a smaller deterministic function may deliver the same remap property with nothing to maintain.

**The fork:**
- **Ring + vnodes** → general: arbitrary named nodes, weights for heterogeneous hardware, tunable balance. Worth it when you need those.
- **Jump consistent hash** → a closed-form function `ch(key, N)` that picks bucket `j` in O(log n) time with zero stored state, remapping exactly ~1/N keys on a change. But it numbers buckets `0..N-1` and cannot express weights or named nodes directly.

🧰 **Retrieve: `Jump consistent hash` [L3]** — memoryless O(log n) consistent hash with O(1) memory (buckets numbered 0..N-1). It is the "no ring, no vnodes" alternative: the same fractional-remap guarantee, none of the sorted structure.

### Thought 6 — "hash the key" begs the question: with what?

> "The entire scheme leans on one assumption never stated out loud: that `hash(key)` spreads keys *uniformly*. Not every function does. A crypto hash is uniform but far too slow to run on every request; a hand-rolled hash can cluster keys onto a few nodes and quietly re-introduce the skew the vnodes were bought to remove."

**Clarifying question #6 — "Which hash function produces the placement — and is it both uniform and fast?"**

*Observation that birthed it:* the ring and the vnodes only redistribute an *already-uniform* spread; the hash function is where uniformity is actually born.

**The fork:**
- **Any hash, or a crypto hash** → clustered keys (re-introduces skew) or a slow hot path (a cryptographic hash on every request).
- **A fast, uniform, non-crypto hash (Murmur3)** → even spread at microsecond cost, which is what Cassandra runs under its ring.

🧰 **Retrieve: `Murmur3 partitioner` [L3]** — Cassandra's hash partitioner, the fast non-crypto hash that actually feeds the ring. Contrast with `CRC16 (16,384 slots)` [L3], Redis Cluster's *fixed* slot count: Redis hashes keys into 16,384 slots (not a continuous ring), then assigns slots to nodes — the same "map key to node with bounded remap" idea, done at a coarser, fixed granularity.

### Thought 7 — a new node is not a single instant

> "Deciding *where* keys go is the easy half. The hard half is the moment of change itself: when a node joins, ~K/N keys must physically move onto it, but the cluster cannot freeze while they do — and a key that is migrated *while* it is being written is silently lost."

**Clarifying question #7 — "Can a rebalance take the store down, or must it happen live, under traffic?"**

*Observation that birthed it:* fractional remapping is a *correctness* property, but a real node addition is a *migration* — and a migration has a duration, not a timestamp.

**The fork:**
- **Stop-the-world rebalance** → halt the store, move keys, resume. Simple, but "adding a node" becomes an outage.
- **Live resharding** → drain the source shard, migrate keys key-by-key, and flip ownership atomically per key while reads and writes keep flowing.

🧰 **Retrieve: `graceful draining` [L4]** (+ **`virtual nodes` [L2]** for gradual rebalancing, and `Automatic sharding` [L4] as the managed version) — stop routing *new* requests to the shard being emptied while *in-flight* work finishes, then move ownership. The `virtual nodes` [L2] already retrieved are what make this tractable: a new node takes a thin slice from many predecessors, a little at a time, instead of one big arc from a single neighbor.

---

## The collapse: tree → diagram

Once the branches above are decided (assume: consistent-hashing placement on a ring smoothed by vnodes, hot keys salted or cached, Murmur3 as the hash, live resharding via graceful draining), the final architecture is just the tree collapsed into boxes:

```mermaid
flowchart TD
    Client["Client — read / write a key"] -->|"which node owns it?"| Place["placement function<br/>(computed, no directory)"]

    Place -->|"naive: hash(key) % N"| Modulo["modulo hashing [L3]<br/>remaps ~ALL keys on change<br/>(rejected)"]
    Place -->|"remap only ~K/N keys"| Ring[("hash ring [L2]<br/>+ virtual nodes [L2]<br/>consistent hashing [L3]")]
    Place -.->|"alternative: no ring, no vnodes"| Jump["jump consistent hash [L3]<br/>O(log n), O(1) state"]

    Ring -->|"uniform spread comes from"| HashFn["Murmur3 partitioner [L3]<br/>(vs CRC16 slots [L3])"]
    Ring -->|"one key is hot"| Hot["salting / cache the hot key [L4]<br/>hot-shard avoidance"]
    Ring -->|"node joins / leaves"| Reshard["graceful draining [L4]<br/>live resharding, no downtime"]
```

Every box exists *because* a branch required it: the ring because modulo remaps everything; the vnodes because a single point per node skews; the salting/cache because one hot key defeats fairness; the jump hash because the ring carries machinery some deployments don't need; the Murmur3 partitioner because uniformity is born in the hash, not the ring; and graceful draining because a node join is a migration under live traffic, not an instant.

---

## Tool-composition summary

| Fork | Tool retrieved | Level | Why *this* tool |
|---|---|---|---|
| placement on every request, N changes | **modulo hashing** | L3 | the naive baseline; depends on N, remaps ~all keys |
| remap all vs a fraction | **consistent hashing** + **hash ring** | L3 / L2 | only ~K/N keys move on a membership change |
| ring alone is lopsided | **virtual nodes** | L2 | many positions per node → even arcs + gradual rebalance |
| keys ≠ load | **Salting** (+ **Cache the hot key**, **Split the hot shard**) | L4 | hot-shard avoidance |
| simpler than a ring? | **Jump consistent hash** | L3 | same fractional remap, O(1) state, no ring |
| what feeds the ring | **Murmur3 partitioner** (vs **CRC16**) | L3 | fast, uniform, non-crypto hash |
| membership change is a migration | **graceful draining** (+ vnodes, **Automatic sharding**) | L4 | live resharding, no downtime |

---

## Rote traps

- ❌ Opening with "consistent hashing + vnodes" before observing *why* — modulo remaps ~all keys on a node change, and that stampede is the specific failure this design removes.
- ❌ "Just use `hash(key) % N`" because it's one line — the formula depends on N, so every scale event rewrites the keyspace.
- ❌ Assuming the ring balances by itself — one point per node is a random draw that skews; virtual nodes are what make the arcs even.
- ❌ Treating key-balance as load-balance — one hot key pins all traffic to one shard regardless of ring fairness; salt it or cache it.
- ❌ Reaching for the ring's machinery when only the minimal remap property is needed — `jump consistent hash` gives ~1/N remap with no sorted structure; pick it when you don't need weights.
- ❌ Forgetting that "node joins" is a *migration under traffic*, not an instant — resharding needs `graceful draining`, not a stop-the-world flip.
- ❌ Confusing the grain of the pieces: `consistent hashing` (L3 algorithm) runs *on* the `hash ring` (L2 data structure) and is *smoothed by* `virtual nodes` (L2); salting/caching (L4) are strategies layered *on top of* placement, not part of it.
