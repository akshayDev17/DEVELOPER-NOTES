# In-Memory Cache — Thought Tree (with LLD-tool retrieval)

🔙 [Back to LLD Problem Solutions](./README.md) · [Back to the tool catalog](../tool-catalog.md)

> **Problem (verbatim, thin)**: "Design an in-memory cache with eviction (LRU / LFU)."

---

## Seed — observe, don't abstract

> "Before a single class, what *does* an in-memory cache do? It remembers a bounded number of `key → value` pairs so a repeated lookup skips the expensive recompute. `get` returns the value — but it must *also* mark that key as recently used, because that mark decides what gets thrown out later. `put` inserts — but when the cache is full it must first evict the *least-useful* entry. So the verbs are **get**, **put**, and **evict**, and all three have to be **O(1)**. Nothing else is given."

Three things to hold: **get**, **put**, and **evict** are the verbs; **every `get` is a write** (it reorders recency); and **capacity** is the hard boundary that forces an eviction.

---

## The thought stream (with tool retrieval)

### Thought 1 — a `get` is also a write, and a full `put` must evict → a map plus an order

> "A `HashMap` finds any key in O(1) and `put`s in O(1) — but it keeps no memory of *when* a key was last touched. 'Least recently used' *is* that memory. So the cache needs two things at once: a map that reaches any entry instantly, and an *order* that ranks entries by recency — and the two must never disagree."

**Clarifying question #1 — "Is the cache bounded, and does every `get` change the recency order?"**

*Observation that birthed it:* a cache is a bounded map, and a `get` that doesn't reorder recency cannot answer "which entry is least useful" the moment the next `put` overflows.

**The fork:** a plain map → O(1) lookup but O(n) to find the victim; a map paired with a recency order → both O(1).

🧰 **Retrieve: `HashMap` [L2] + `doubly-linked list` [L2]** — the `LRU cache` [L2] shape: the map is the key→node index, the list is the recency order, and `get` is a write that moves a node to the front.

### Thought 2 — "least useful" is a family of rules, not one → eviction is a policy

> "'Evict the least-useful entry' is not one rule. It might mean *least recently used*, or *least frequently used*, or *first in, first out*. The cache's job — `get`/`put`/`evict` fast — is identical no matter which rule runs; only the choice of victim changes."

**Clarifying question #2 — "Is the eviction rule fixed, or must it be swappable?"**

*Observation that birthed it:* "which entry do I throw out" is a decision that varies by workload and product, and the caller shouldn't care which one runs.

**The fork:** hardcode `if (mode == LRU)` → the cache edits itself to add LFU; make it swappable → one interface, several implementations.

🧰 **Retrieve: Strategy [L4]** — an `EvictionPolicy` interface with `LRUEvictionPolicy` / `LFUEvictionPolicy` / `FIFOEvictionPolicy`; the cache holds the policy and asks it "who goes?".

### Thought 3 — LRU ranks by position, LFU by count → the two policies don't share a structure

> "LRU's victim is the node at the *tail* of the recency list. LFU's victim is the key with the *smallest access count* — a number no position encodes. So two policies behind the same interface do not share their bookkeeping."

**Clarifying question #3 — "Can LRU and LFU reuse the same internal structure?"**

*Observation that birthed it:* "least recently" is positional, "least frequently" is cardinal — the two orders are not the same dimension.

**The fork:** force both onto one list → LFU is wrong or O(n); give each policy its own bookkeeping → LRU keeps the recency list, LFU keeps frequency buckets + a min-freq pointer (or a Min-Heap keyed by count).

🧰 **Retrieve: `Min-Heap` [L2]** (the `LFU cache` [L2] structure) — frequency buckets + `minFreq`, or a map + Min-Heap. The Strategy seam earns its keep precisely because LRU and LFU share the interface but not the structure.

### Thought 4 — the node must remember its key, and map + list must move as one → hide both behind a Storage

> "Eviction removes from *two* places: the tail of the list *and* the map. The map delete needs the key, so the node must carry its own key — not just its value. And anyone who reorders the list without the map (or vice versa) breaks the cache, so the pair is one invariant that must live behind one door."

**Clarifying question #4 — "Who may touch the map and the list?"**

*Observation that birthed it:* the map's node and the list's node are the *same* object; the two structures are one invariant, not two fields to poke.

**The fork:** expose `map` and `list` as fields → a caller breaks the lockstep; wrap them → a `Storage` owns both and exposes only `get`/`put`/`remove`/`touch`.

🧰 **Retrieve: encapsulation [N] + delegation [L3]** — `Storage` wraps the `HashMap` + `DoublyLinkedList`; the `Cache` delegates the O(1) mechanics to it and never sees a `Node`, while `EvictionPolicy` only *names* the victim.

### Thought 5 — many threads hit the cache, and `get` mutates recency → is a read still a read?

> "The cache is shared: many threads `get` and `put` at once. Reads vastly outnumber writes — but in an LRU cache a `get` reorders the list, so it is *not* a pure read. 'Thread-safe' here means deciding which operations are read-only and which mutate."

**Clarifying question #5 — "Single-threaded, or concurrent — and does `get` count as a read?"**

*Observation that birthed it:* the cache is read-heavy shared state, but the recency reorder makes `get` a writer under strict LRU.

**The fork:** a blanket `synchronized` → every `get` serialized even when it needn't mutate; a read-write lock → pure reads (`size`, `containsKey`, a non-reordering peek) share the read lock, while `get`/`put`/`evict` take the write lock.

🧰 **Retrieve: `ReentrantReadWriteLock` [L1]** (the readers-writers [L4] primitive) — shared read lock for genuinely read-only paths, exclusive write lock for anything that reorders or evicts.

### Thought 6 — entries should not live forever → expiry is separate from eviction

> "A cached value goes stale: a config value, a user's permissions, a stock price. Capacity-based eviction throws out the least-useful entry; it says nothing about *how long* an entry is allowed to stay. A stale entry is useless no matter how recently or often it was touched."

**Clarifying question #6 — "Do entries expire on their own, or only on eviction?"**

*Observation that birthed it:* freshness and usefulness are two independent axes — one is a clock, the other is an access pattern.

**The fork:** no expiry → a stale entry sits until evicted; add a TTL → each entry carries a deadline and is dropped on the next touch (or swept) even if the cache isn't full.

🧰 **Retrieve: TTL [L3]** — store a deadline with each entry and expire lazily on `get` inside the same lock hold (or a periodic sweep); expiry is a *removal* axis, orthogonal to capacity eviction.

### Thought 7 — FIFO is LRU with the reorder switched off → one structure, one flag

> "FIFO evicts the oldest *insertion*; LRU evicts the least recent *access*. The difference is a single decision: does `get` move the node to the front? Keep the same doubly-linked list, and flip one behavior — FIFO is LRU that declines to reorder on read."

**Clarifying question #7 — "How many distinct order structures do LRU and FIFO need?"**

*Observation that birthed it:* LRU and FIFO differ only in whether `get` rewrites recency — the tail is "least recently used" or "oldest inserted" depending on that one switch.

**The fork:** build two structures → redundant; one `DoublyLinkedList` + a "reorder on get?" flag → LRU and FIFO become two configurations of the same list, leaving only LFU with its own counting structure.

🧰 **Retrieve: `doubly-linked list` [L2]** (again) — the single eviction-order list that LRU and FIFO share, distinguished only by whether `get` calls `touch`. LFU remains the one policy with different internals (Thought 3).

---

## The collapse: tree → class diagram

```mermaid
classDiagram
    class Cache {
        -int capacity
        -Storage storage
        -EvictionPolicy policy
        +get(K) V
        +put(K, V) void
    }

    class Storage {
        -HashMap~K, Node~ index
        -DoublyLinkedList order
        +get(K) V
        +put(K, V) void
        +remove(K) void
        +touch(K) void
        +evictLast() K
    }
    class DoublyLinkedList {
        -Node head
        -Node tail
        +addFirst(Node) void
        +unlink(Node) void
        +removeLast() Node
    }
    class Node {
        -K key
        -V value
        -Node prev
        -Node next
    }
    Storage *-- DoublyLinkedList
    DoublyLinkedList o-- Node
    Storage ..> Node : "index holds the same node"

    class EvictionPolicy {
        <<interface>>
        +recordAccess(K) void
        +evictKey() K
    }
    class LRUEvictionPolicy
    class FIFOEvictionPolicy
    class LFUEvictionPolicy {
        -Map~K, Integer~ freq
        -int minFreq
    }
    EvictionPolicy <|.. LRUEvictionPolicy
    EvictionPolicy <|.. FIFOEvictionPolicy
    EvictionPolicy <|.. LFUEvictionPolicy
    Cache o-- EvictionPolicy
    Cache *-- Storage
```

---

## Tool-composition summary

| Fork | Tool retrieved | Level | Why *this* tool |
|---|---|---|---|
| `get` is a write; a full `put` evicts | `HashMap` + `doubly-linked list` | L2 | map indexes by key, list ranks by recency — both O(1) |
| "least useful" varies | **Strategy** | L4 | swappable `EvictionPolicy` behind one interface |
| LRU positional, LFU cardinal | **Min-Heap** (`LFU cache`) | L2 | frequency buckets + `minFreq`; policies share the interface, not the structure |
| map + list are one invariant | **encapsulation + delegation** | N / L3 | `Storage` owns both; cache and policy never touch a `Node` |
| read-heavy, but `get` mutates | **`ReentrantReadWriteLock`** | L1 | shared read, exclusive write; `get` takes the write lock |
| entries go stale | **TTL** | L3 | expire-on-get, orthogonal to capacity eviction |
| FIFO = LRU minus reorder | `doubly-linked list` (again) | L2 | one list, one "reorder on get?" flag |

---

## Rote traps to avoid

- ❌ Opening with "HashMap + doubly-linked list + Strategy" before observing *why* (`get` is a write, eviction is a policy, eviction must be O(1)).
- ❌ Assuming LRU and LFU share one structure — LRU ranks by position (a list), LFU by count (frequency buckets / a Min-Heap); only the interface is shared.
- ❌ Treating `get` as a pure read under concurrency — in LRU it reorders the list, so it takes the *write* lock; a blanket "read lock for `get`" is wrong.
- ❌ Forgetting the node must carry its own key — eviction removes from both the list and the map, and the map delete is O(1) only because `tail.key` names it.
- ❌ Confusing expiry with eviction — TTL drops a stale entry regardless of usefulness; it is a separate, time-based removal axis.
