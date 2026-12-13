# Consistent Hashing & Sharding Layer — Thought Tree (with HLD-tool retrieval)

🔙 [Back to Problem Solutions & Thought Trees](./README.md) · [Back to HLD master](../README.md) · [Tool catalog](./tool-catalog.md) · [Tool levels](./tool-levels.md)

> **Problem (verbatim, thin)**: "Design a consistent hashing & sharding layer."

That is the whole brief. No node count, no hash function, no scale. Here is the thinking, from nothing.

---

## Contents

1. [Seed](#seed)
2. [The thought stream (with tool retrieval)](#the-thought-stream-with-tool-retrieval)
   - [Thought 1 — map key → node is a placement decision](#thought-1--map-key--node-is-a-placement-decision-on-every-request)
   - [Thought 2 — everything moves at once](#thought-2--the-failure-of-modulo-is-everything-moves-at-once)
   - [Thought 3 — the ring alone is lopsided](#thought-3--the-ring-alone-is-lopsided)
   - [Thought 4 — even keys ≠ even load](#thought-4--even-keys--even-load)
   - [Thought 5 — a simpler function than the ring?](#thought-5--is-there-a-simpler-function-than-the-ring)
   - [Thought 6 — hash the key, with what?](#thought-6--hash-the-key-begs-the-question-with-what)
   - [Thought 7 — a new node is not a single instant](#thought-7--a-new-node-is-not-a-single-instant)
3. [The collapse: tree → diagram](#the-collapse-tree--diagram)
4. [Tool-composition summary](#tool-composition-summary)
5. [Rote traps](#rote-traps)

---

## Seed

> "Before a single box, what *is* this thing? It is the function that maps every key to the one node that owns it — and the entire problem is hidden in a single property that the naive `hash(key) % N` violates outright: when a node is added or removed, only a **fraction** of the keys (about K/N of them) may be remapped, never all of them — which is exactly what a **hash ring + virtual nodes** delivers, where `modulo hashing` remaps everything."

Two things to hold: **placement is computed, not looked up** (no directory, no single point of failure); and the only property that matters is **fractional remapping** — `modulo hashing` remaps ~all keys on a membership change, a `hash ring` + `virtual nodes` remaps ~K/N.

YT refresher: https://www.youtube.com/shorts/AIuZExZFHNU

---

## The thought stream (with tool retrieval)

### Thought 1 — "map key → node" is a placement decision on every request

> "Look at the verb. Every read and every write first asks *which node?* — so this mapping sits on the hot path of every single request, and it must be computed without a directory (a directory is an extra hop *and* a single point of failure). The very first answer anyone reaches for is the one-line formula `node = hash(key) % N`: hash the key, take the remainder. Uniform, one arithmetic step, and — for a *fixed* N — flawless."

**Clarifying question #1 — "Is the set of nodes fixed, or does it grow and shrink?"**

*Observation that birthed it:* the naive `% N` formula *depends on N*, so its correctness is held hostage to whether N ever changes.

**The fork:**
- **Fixed N** → modulo is fine; you will never add a node, so the mapping never breaks.
- **Dynamic N** → N changes, so modulo must be thrown away — the property you actually need is that a change remaps *few* keys, not that the formula is one line.

🧰 **Retrieve: [`modulo hashing`](../database-architectures-storage-partitioning/scaling-partitioning/README.md#modulo_hashing) [L3]** (alias `Mod-N hashing (hash(key) % N)`) — the naive placement whose mapping depends on N. It is the *baseline* this whole problem exists to fix: uniform and O(1), but a single membership change rewrites the home of nearly every key.

### Thought 2 — the failure of modulo is "everything moves at once"

> "Run the experiment. Ten nodes; a key hashes to node 3. Add an eleventh: `% 10` becomes `% 11`, and that same hash now lands on a different node. It is not that modulo is *wrong* — it is that a change in N invalidates the *entire* mapping, so adding one node rewrites the home of ~K keys at once, and every one of those keys is a cache miss or a data migration happening *simultaneously*."

**Clarifying question #2 — "When a node joins or leaves, how many keys may move — all of them, or only a fraction?"**

*Observation that birthed it:* `% N` changes the divisor for every key, so the blast radius of a membership change is the whole keyspace.

**The fork:**
- **Remap everything (modulo)** → one node change = a keyspace-wide stampede; the sharding layer defeats itself at exactly the moment you scale.
- **Remap a fraction (~K/N)** → only the keys that actually *belong* to the changed node move; everything else stays put.

The second branch is the goal, but it is not yet a design. So build it from the one thing modulo got wrong — a key's home is a function of N — and see what falls out.

**Working it out — a placement that does not depend on N:**

1. **Drop the `% N`.** `hash(key)` on its own is a fixed number in `[0, 2³²)`. Lay that range out as a horizontal number line: every key has a position, and that position never changes when nodes come or go. But a position is not an owner — something still has to claim stretches of the line.
2. **Put the nodes on the same line.** Give each node a position too, `hash(node_id)`. Take N = 3: three points, `N_L`, `N_C`, `N_R`. A node's position depends only on *its own identity*, never on how many other nodes exist — so adding a node moves nobody else's point.
3. **Pick a rule that turns positions into owners.** The simplest: a key walks right along the line and belongs to the first node it meets. So each node owns the stretch from the previous node up to itself. (Walking left works identically — it is the mirror image; we walk right to match "clockwise" below.)
4. **Count the regions.** Three points cut a line into **four** regions: left of `N_L`, between `N_L`–`N_C`, between `N_C`–`N_R`, and right of `N_R`. The first three each have a node to their right, so they are owned. The fourth — keys past the last node — walks right and meets *nothing*. N points cut a line into N+1 pieces but there are only N owners, so one region is orphaned.
5. **Close the gap.** A placement rule must answer for *every* key, so the orphan needs an owner. One option is a special case ("leftover keys go to a default node") — a second rule to maintain. The other is to let the walk **continue past the end and re-enter at the start**, so the leftover keys land on `N_L`. That adds no new rule — and a number line whose two ends are joined is a **circle**. N points cut a circle into exactly N arcs, one per owner. That circle is the ring.
6. **Check the property we came for.** Insert a new node between `N_C` and `N_R`. Only keys in the stretch between `N_C` and the new point used to walk on to `N_R` and now stop at the new node; every other key still meets the same first node. Remove a node and only *its* keys walk on to its successor. A change touches one arc — ~K/N keys — not the keyspace.

*Observation that closes it:* modulo's boundaries were a function of N, so any change in N moved all of them. On the ring each boundary is a node's own position, so a boundary only moves if that node moves. **Anchor ownership to the nodes, not to the node count.**

🧰 **Retrieve: [`consistent hashing`](../database-architectures-storage-partitioning/scaling-partitioning/README.md#consistent-hashing) [L3] + [`hash ring`](../database-architectures-storage-partitioning/scaling-partitioning/README.md#the-hash-ring) [L2]** — the circle from step 5 is the `hash ring` [L2], the circular data structure (in code: a sorted list of node positions, a binary search for the first position ≥ the key's hash, and a wrap to index 0 past the end). `consistent hashing` [L3] is the deterministic placement rule that runs on it: a joining node inherits keys only from its immediate clockwise successor, and a leaving node hands only its own keys to the next node. That is the ~K/N property.

🔎 **Proof in code:** [`buildRing`](../database-architectures-storage-partitioning/scaling-partitioning/code/consistent-hashing/main.go#L44-L51) and [`owner`](../database-architectures-storage-partitioning/scaling-partitioning/code/consistent-hashing/main.go#L53-L61) (the last line, `return ns[0]`, is the wrap from step 5); run it in the [ring demo](../database-architectures-storage-partitioning/scaling-partitioning/code/consistent-hashing/main.go#L167-L190) — adding a 6th node moves 140/1000 keys vs 832/1000 for [mod-N](../database-architectures-storage-partitioning/scaling-partitioning/code/consistent-hashing/main.go#L158-L165).

### Thought 3 — the ring alone is lopsided

> "The ring fixes the *blast radius*, but it quietly assumes every node sits at one fair point on the circle. It does not: hash a node once, and by luck it can own a huge arc or a sliver — so two nodes can hold wildly different numbers of keys even though the keys themselves are spread evenly."

**Clarifying question #3 — "One ring position per node, or many?"**

*Observation that birthed it:* `hash(node)` is itself a random draw, so one point per node produces uneven ownership — balance is not automatic just because the ring is round.

**The fork:**
- **One point per node** → simple, but a node with a lucky hash owns a disproportionate arc; load skews and the "even distribution" promise is false.
- **Many points per node (virtual nodes)** → each node owns many ring positions; the arcs average out, so ownership converges to roughly proportional.

🧰 **Retrieve: [`virtual nodes`](../database-architectures-storage-partitioning/scaling-partitioning/README.md#virtual-nodes-vnodes) [L2]** — several ring positions per physical node. They make the arcs statistically even — and they also make rebalancing *gradual*: a new node takes a little from many predecessors instead of one giant arc from a single neighbor (the seed of Thought 7).

🔎 **Proof in code:** [`vnodeRing`](../database-architectures-storage-partitioning/scaling-partitioning/code/consistent-hashing/main.go#L71-L80) is a loop that hashes `node-2-v000…v099` as 100 separate ring points; [demo](../database-architectures-storage-partitioning/scaling-partitioning/code/consistent-hashing/main.go#L192-L209): max/min key ratio 2.04 → 1.32, stddev 57.4 → 19.6.

### Thought 4 — even keys ≠ even load

> "Balance of keys is not balance of load. One key can be a celebrity — a hot user, a viral object — and no amount of ring fairness helps: that one key pins a torrent of traffic onto whatever node it hashes to, while the other nodes idle."

**Clarifying question #4 — "Is load uniform per key, or are there hot keys that concentrate traffic?"**

*Observation that birthed it:* the ring equalizes *keys*, but a sharding layer is built for *requests* — and one hot key funnels all of its requests into one shard.

**The fork:**
- **Ignore hot keys** → the hot shard melts while the rest sit idle; the sharding achieved nothing for the one key that matters.
- **Defuse the hot shard** → apply a hot-key mitigation (cache, replicate, salt, or split) to the keys that need it — the choice and its trade-offs live in the concept module; here we only decide *that* we need one.

🧰 **Retrieve: [`Salting`](../database-architectures-storage-partitioning/scaling-partitioning/README.md#hot_shards) [L4]** (+ **[`Cache the hot key`](../database-architectures-storage-partitioning/scaling-partitioning/README.md#hot_shards) [L4]**, and [`Split the hot shard`](../database-architectures-storage-partitioning/scaling-partitioning/README.md#hot_shards) [L4] for range shards) — hot-shard avoidance. The full treatment (salting, caching, replicating, splitting, how to *detect* hot keys, and which fix suits read-heavy vs write-heavy vs range-hot keys) is in [Hot Shards & Mitigations](../database-architectures-storage-partitioning/scaling-partitioning/README.md#hot_shards); applied examples: [ecommerce-platform](./ecommerce-platform.md) (hot SKU), [twitter-news-feed](./twitter-news-feed.md) (celebrity), [tiktok-feed](./tiktok-feed.md) (viral video). These are L4 *strategies* layered *on top of* placement, not part of the placement rule — so this branch is **conditional**: ask whether traffic is skewed, and say out loud that placement alone does not solve it (true of the ring and of jump hash alike).

### Thought 5 — is there a simpler function than the ring?

> "The ring got us the remap property, but look at what it costs: a sorted array of node positions that every client must hold and keep in sync, vnodes (100 points per node) just to make it fair, and a binary search per lookup. All of that machinery exists to give each *named* node an identity on the circle. If my shards are just slots numbered 0..N-1, do I need any of it — or can the remap property come from a plain function `f(key, N)`?"

**Clarifying question #5 — "Do you need the ring's generality (arbitrary named nodes, weights, removing any node), or just 'which of N numbered buckets' with minimal remap?"**

*Observation that birthed it:* the ring's state (positions, vnodes) is the price of node *identity*. Strip identity away and ask what the remap property alone requires.

**The fork:**
- **Ring + vnodes** → general: arbitrary named nodes, weights for heterogeneous hardware, any node can leave. Worth it when you need those.
- **A stateless function of `(key, N)`** → no stored ring, no vnodes. But it can only speak in numbered buckets `0..N-1`. Worth it if the question is just "which of my N shards?"

The second branch is only worth taking if such a function *exists*. So derive it, the same way as the ring.

**Working it out — a function `f(key, N)` with the remap property and no state:**

1. **Write down requirements it must satisfy.** 
    1. *Balanced:* each bucket gets ~1/N of keys. 
    2. *Minimal movement:* going N → N+1, a key either **stays** or **moves to the new bucket N** — never between two old buckets (inspired from `hash ring`), because any such shuffle is a wasted move. 
      1.  The total moved is then exactly 1/(N+1) of keys, the theoretical minimum.
2. **Build it by growing one bucket at a time.** 
    1. With 1 bucket, every key is in bucket 0. 
    2. Add bucket (index) 1 (i.e. 2nd bucket): to stay balanced, half the keys must move into it — so each key moves with probability 1/2. 
    3. Add bucket 2: each key moves into it with probability 1/3. In general, at step j → j+1 each key moves into the new bucket j with probability **1/(j+1)**. 
    4. That gives the new bucket exactly its fair share, drawn evenly from every old bucket, so balance is preserved at every step.
3. **Make the coin flips belong to the key.** Each "does it move?" decision comes from a pseudo-random generator seeded by the key (key is its own random num gen seed, hence determinism), so a given key always gets the same flip at step j. 
    1. Now the flips *at step `j`* depend on `(key, step)` and **never on the final N**: `f(key, N+1)` is just `f(key, N)` plus one more flip. 
    2. It changes only if that last flip says "move" — probability 1/(N+1), and when it does the key lands in the new bucket. 
    3. *minimal movement* requirement falls out for free, with nothing stored. 
        - It holds *because* the flips for steps 1…N−1 are replayed identically whatever N is, so the only flip that can change a key's answer is the new one — and that flip can only send the key into the new bucket N, never into another old bucket.
4. **Fix the cost.** Replaying all N−1 flips is O(N) per lookup. 
    1. But almost every flip says "stay," so skip them: instead of flipping at each step, *sample directly the step where the key next moves*. 
    2. From bucket `b`, the probability the key is still there after steps up to `j` telescopes to `(b+1)/j`, so drawing a uniform `r ∈ (0,1]` and setting `j = ⌊(b+1)/r⌋` gives the next bucket the key jumps to ([lines 91–92 of the code](../database-architectures-storage-partitioning/scaling-partitioning/code/consistent-hashing/main.go#L91-L92)). 
        1. at step `b+1`, prob to stay = `b+1/b+2`,
        2. at step `b+2`, prob to stay = `b+2/b+3`...
        3. at step `j`, prob to stay = `j-1/j`,
        4. therefore, from `b+1` to `j`, the net prob to stay = `b+1/b+2 . b+2/b+3 . b+3/b+4 .... j-1/j` = `b+1/j`
    3. Repeat until `j ≥ N`; the last bucket landed on is the answer. 
        - <details>
          <summary>Why <code>j</code> only ever increases (so the loop always ends)</summary>

          - `r` is in `(0, 1]`, so dividing by it never shrinks a number: `1/r ≥ 1`.
          - Therefore `(b+1)/r ≥ b+1`, and `j = ⌊(b+1)/r⌋ ≥ b+1 > b`. Each pass sets `b = j`, so `b` rises by **at least 1** every time.
          - Worst case: it climbs one bucket per pass and finishes in ≤ N passes (needs `r` ≈ 1 every time, which is vanishingly unlikely).
          - Typical case: one pass turns `b+1` into about `(b+1)/r`, i.e. `ln(b+1)` grows by `−ln r`, whose average over uniform `r` is exactly **1**. So reaching N takes about **ln N** passes → expected **O(log N)**.
          - It does *not* cross N in one pass — it needs several (e.g. N = 5: `j` = 2, 4, 5).

          </details>
        - <details>
          <summary>Why the math in the code works (<code>key*a + 1</code>, <code>key>>33</code>, <code>2³¹</code>)</summary>

          Goal: a repeatable random `r ∈ (0, 1]` per key per pass, then `j = ⌊(b+1)/r⌋`.

          1. **Scramble the key:** `key = key*a + 1`, with `a = 2862933555777941757`. Multiplying by a big, well-mixed odd constant and letting the `uint64` wrap around (= mod 2⁶⁴) makes the output look unrelated to the input. This is a linear congruential generator (LCG), a simple pseudo-random number generator.
          2. **Why `+ 1`:** without it `0` would stay `0` forever. The odd increment keeps the sequence moving (together with `a ≡ 1 mod 4` it visits all 2⁶⁴ states).
          3. **Feed the output back in:** the new `key` is the input for the next pass, so each pass gets a new number, yet the whole stream depends only on the original key — same key, same jumps, independent of N.
          4. **Read the top bits:** multiplication only pushes information *upward*, so the low bits are the least mixed (bit 0 just alternates 0,1,0,1…). `key>>33` keeps the top `64 − 33 = 31` bits: an integer `x ∈ [0, 2³¹−1]` (needs `key` unsigned, or the shift would copy a sign bit).
          5. **Make it a fraction:** `r = (x+1)/2³¹ ∈ (0, 1]`. The `+1` avoids `r = 0` (divide by zero); the top value gives exactly `r = 1`, never above.
          6. **Assemble:** `1/r = 2³¹/(x+1)`, so `j = (b+1) · 2³¹/(x+1)`, computed in floats (so the division doesn't round early) and floored by `int64(...)`. The divisor `2³¹` must match the shift: `64 − 33 = 31`.

          </details>
    4. Expected ~ln N jumps → **O(log N) time, O(1) memory**.
5. **See what was given up.** The ring attached positions to node *identities*; this function only has bucket *numbers*, and its trick relies on "the new bucket is always the last one." So buckets can only be added or removed **at the end** — no weights, and no deleting bucket 3 of 10 without renumbering everything after it. The practical escape is to separate *bucket* from *machine*: keep a small table `bucket → machine`, and when a machine dies, put a replacement in that bucket's slot without changing the bucket number.

🧰 **Retrieve: [`Jump consistent hash`](../database-architectures-storage-partitioning/scaling-partitioning/README.md#jump-consistent-hash) [L3]** — the function from steps 2–4 has a name: Lamping & Veach (2014). Memoryless, O(log n) time, O(1) memory, buckets numbered 0..N-1. It is the "no ring, no vnodes" alternative: the same fractional-remap guarantee, none of the sorted structure.

🔎 **Proof in code:** [`jump`](../database-architectures-storage-partitioning/scaling-partitioning/code/consistent-hashing/main.go#L86-L95), [demo](../database-architectures-storage-partitioning/scaling-partitioning/code/consistent-hashing/main.go#L211-L220) — 178/1000 keys move on 5→6 buckets, with no stored ring.

### Thought 6 — "hash the key" begs the question: with what?

> "The entire scheme leans on one assumption never stated out loud: that `hash(key)` spreads keys *uniformly*. Not every function does. A crypto hash is uniform but far too slow to run on every request; a hand-rolled hash can cluster keys onto a few nodes and quietly re-introduce the skew the vnodes were bought to remove."

**Clarifying question #6 — "Which hash function produces the placement — and is it both uniform and fast?"**

*Observation that birthed it:* the ring and the vnodes only redistribute an *already-uniform* spread; the hash function is where uniformity is actually born.

**The fork:**
- **Any hash, or a crypto hash** → clustered keys (re-introduces skew) or a slow hot path (a cryptographic hash on every request).
- **A fast, uniform, non-crypto hash (Murmur3)** → even spread at microsecond cost, which is what Cassandra runs under its ring.

🧰 **Retrieve: `Murmur3 partitioner` [L3]** — Cassandra's hash partitioner, the fast non-crypto hash that actually feeds the ring. Contrast with `CRC16 (16,384 slots)` [L3], Redis Cluster's *fixed* slot count: Redis hashes keys into 16,384 slots (not a continuous ring), then assigns slots to nodes — the same "map key to node with bounded remap" idea, done at a coarser, fixed granularity.

<details>
<summary>🧰 Murmur3 partitioner + CRC16 — what they are (no catalog home)</summary>

- **Murmur3** `[L3]` — a fast, non-cryptographic hash with good uniformity at microsecond cost. It is what Cassandra runs under its ring: `hash(key)` → a 64-bit token placed on the ring. A crypto hash (SHA-256) would be uniform but far too slow on every request; a hand-rolled hash can cluster keys and quietly re-introduce the skew vnodes were bought to remove.
- **CRC16 → 16,384 slots** `[L3]` — Redis Cluster's alternative: instead of a continuous ring, Redis hashes keys into a *fixed* 16,384 slots (CRC16), then assigns slot *ranges* to nodes. Same "map key to node with bounded remap", at a coarser, fixed granularity — no ring, no vnodes, just 16,384 pre-numbered buckets.

</details>

### Thought 7 — a new node is not a single instant

> "Deciding *where* keys go is the easy half. The hard half is the moment of change itself: when a node joins, ~K/N keys must physically move onto it, but the cluster cannot freeze while they do — and a key that is migrated *while* it is being written is silently lost."

**Clarifying question #7 — "Can a rebalance take the store down, or must it happen live, under traffic?"**

*Observation that birthed it:* fractional remapping is a *correctness* property, but a real node addition is a *migration* — and a migration has a duration, not a timestamp.

**The fork:**
- **Stop-the-world rebalance** → halt the store, move keys, resume. Simple, but "adding a node" becomes an outage.
- **Live resharding** → drain the source shard, migrate keys key-by-key, and flip ownership atomically per key while reads and writes keep flowing.

🧰 **Retrieve: [`graceful draining`](../database-architectures-storage-partitioning/scaling-partitioning/README.md#resharding) [L4]** (+ **[`virtual nodes`](../database-architectures-storage-partitioning/scaling-partitioning/README.md#virtual-nodes-vnodes) [L2]** for gradual rebalancing, and `Automatic sharding` [L4] as the managed version) — stop routing *new* requests to the shard being emptied while *in-flight* work finishes, then move ownership. The `virtual nodes` [L2] already retrieved are what make this tractable: a new node takes a thin slice from many predecessors, a little at a time, instead of one big arc from a single neighbor.

<details>
<summary>🧰 Automatic sharding — what it is (no catalog home)</summary>

- **Automatic sharding** `[L4]` — the store rebalances itself. It keeps watching each shard's size and load, and when one gets too big or too hot it splits or moves data on its own, using the same steps you would run by hand (`graceful draining` + `virtual nodes`). You never have to schedule a rebalance, but you also don't control when it runs (e.g. MongoDB's balancer, DynamoDB on-demand).

</details>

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
- ❌ Saying "put the nodes on a ring" with no derivation — the ring is not a chosen shape; it is what a number line becomes when the keys past the last node need an owner (N points cut a line into N+1 pieces, a circle into N).
- ❌ "Just use `hash(key) % N`" because it's one line — the formula depends on N, so every scale event rewrites the keyspace.
- ❌ Assuming the ring balances by itself — one point per node is a random draw that skews; virtual nodes are what make the arcs even.
- ❌ Treating key-balance as load-balance — one hot key pins all traffic to one shard regardless of ring fairness; salt it or cache it.
- ❌ Naming "jump consistent hash" as a black box — it is just "grow one bucket at a time, each key moves into the new bucket with probability 1/(j+1), with the coin flips seeded by the key", then skipping the flips that say "stay." If you can't derive it, say "a stateless function over numbered buckets" instead.
- ❌ Reaching for the ring's machinery when only the minimal remap property is needed — `jump consistent hash` gives ~1/N remap with no sorted structure; pick it when you don't need weights.
- ❌ Forgetting that "node joins" is a *migration under traffic*, not an instant — resharding needs `graceful draining`, not a stop-the-world flip.
- ❌ Confusing the grain of the pieces: `consistent hashing` (L3 algorithm) runs *on* the `hash ring` (L2 data structure) and is *smoothed by* `virtual nodes` (L2); salting/caching (L4) are strategies layered *on top of* placement, not part of it.
