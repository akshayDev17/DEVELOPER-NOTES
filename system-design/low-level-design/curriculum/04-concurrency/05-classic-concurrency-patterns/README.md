# Concurrency 5 · Classic Concurrency Patterns

> **Module question:** Three patterns look like "just add a lock" (bounded buffer, readers-writers, a shared cache). Which one detail in each breaks you if you copy the textbook shape?
> **Cross-cutting threads:** Failure modes · Tradeoff ledger
> **Domain spine:** The parking lot's exit flow: gates → billing queue → workers, the occupancy board, the discount cache. (`Ticket` is the same entity as in the [SOLID spine](../../01-solid-principles/README.md).)
> **Language:** Java 17 for everything. Go, Python and C++ appear only where they genuinely differ ([golang/](golang/), [python/](python/), [cpp/](cpp/)).

This is the extended module behind the **Classic Concurrency Patterns** bullets of [Phase 4](../../../README.md#phase-4-concurrency-thread-safety--state-synchronization). It composes primitives into patterns and does not re-teach them.

* **Assumed, not repeated** (those modules own the mechanics; this one links instead of re-explaining)
  * races, deadlock, starvation: [01 · Thread fundamentals](../01-thread-fundamentals/README.md) ([deadlock](../01-thread-fundamentals/README.md#4-deadlock), [starvation](../01-thread-fundamentals/README.md#6-starvation))
  * `ReentrantReadWriteLock`: [02 §3](../02-synchronization-primitives/README.md#3-reentrantreadwritelock-many-readers-or-one-writer); wait/notify and `Condition`: [02 §6](../02-synchronization-primitives/README.md#6-waitnotify-and-condition-wait-for-state)
  * CAS and atomics: [03 · Lock-free](../03-lock-free-concurrency/README.md)
  * `BlockingQueue` (offer/put policies, capacity): [04 §3](../04-concurrent-data-structures/README.md#3-blockingqueue); `ConcurrentHashMap`: [04](../04-concurrent-data-structures/README.md)
* **OOP/SOLID moves reused:** hold-and-delegate ([composition over inheritance](../../02-composition-over-inheritance/README.md)) for `LoadingCache` over any `Cache`; an injected clock for TTL ([OOP problem 3](../../00-oop-foundations/problems/03_rate_limiter.md)); small role interfaces ([SOLID ISP](../../01-solid-principles/README.md#4-i--interface-segregation-principle-isp)) for `Buffer` and `Cache`, so one stress harness runs against every implementation

**How to read the output.** Races are nondeterministic, so every line the programs print is tagged:

* **[asserted]**: an invariant that must hold on every run (each item consumed once, size never above capacity, ...). The program fails if it breaks.
* **[observed]**: a number from one run on this machine (Apple silicon, 12 cores, JDK 17). Nothing fails if it differs. Read the shape, not the digits.

**Runnable code.** From each folder: `javac -Xlint:all -d out Main.java && java -cp out Main` (the cache folder uses `*.java`; the pipeline needs `-sourcepath ../03_cache`).

| Section | Java | Other languages |
| :--- | :--- | :--- |
| 1 Producer-consumer | [java/01_producer_consumer](java/01_producer_consumer/Main.java) | [Go](golang/01_producer_consumer/main.go) · [Python](python/producer_consumer.py) · [C++](cpp/bounded_buffer.cpp) |
| 2 Readers-writers | [java/02_readers_writers](java/02_readers_writers/Main.java) | [Go RWMutex](golang/03_rwmutex/main.go) |
| 3 Cache | [java/03_cache](java/03_cache/Main.java) (+ [`LinkedHashLru`](java/03_cache/LinkedHashLru.java), [`ListLru`](java/03_cache/ListLru.java), [`ShardedCache`](java/03_cache/ShardedCache.java), [`LoadingCache`](java/03_cache/LoadingCache.java), [`BrokenReadLockCache`](java/03_cache/BrokenReadLockCache.java)) | [Go](golang/02_cache/main.go) · [Python](python/lru_cache_duplicate_calls.py) |
| Worked example | [java/04_parking_lot_pipeline](java/04_parking_lot_pipeline/Main.java) | |

---

## Contents

1. [Opening scene](#opening-scene--the-cache-that-forgot-things)
2. [The three at a glance](#the-three-at-a-glance)
3. [Producer-consumer](#1-producer-consumer-the-bounded-buffer)
4. [Readers-writers](#2-readers-writers)
5. [Thread-safe in-memory cache](#3-thread-safe-in-memory-cache-lru-with-a-lock)
6. [Which pattern for which problem](#4-which-pattern-for-which-problem)
7. [Worked example: the exit flow](#worked-example-the-parking-lot-exit-flow)
8. [Design exercise](#design-exercise)
9. [Sources](#sources)

---

## Opening scene — the cache that forgot things

Billing is slow at the exit gates, so someone caches the loyalty-discount lookups in an LRU. A reviewer notes that `get` dominates `put` 4 to 1 and suggests a `ReadWriteLock`: `get` takes the read lock, `put` the write lock. The single-thread test passes, load tests show better throughput, it ships.

Weeks later the hit rate has sagged. There is no exception and no wrong value. The cache says `size() = 100`, but walking it finds a handful of entries, because `get` quietly re-links the LRU list and eight "readers" were doing it at once.

> **Failure mode (the module in one line):** choosing the concurrency tool from the **name** of an operation (a `get` is a read, a `notify` wakes the right waiter, get-then-put is one step) instead of from what it **does to shared state**.

---

## The three at a glance

| Pattern | Problem | Textbook tool | The detail people miss |
| :--- | :--- | :--- | :--- |
| **Producer-consumer** | Hand work from fast to slow threads | Lock + two `Condition`s, or `BlockingQueue` | The buffer must be **bounded**; shutdown must reach **every** consumer after the **last** item |
| **Readers-writers** | Many consistent reads, rare writes | `ReentrantReadWriteLock` | It is a **bet** on read length and write ratio; upgrade deadlocks; a "read" that writes is not a read |
| **Cache** | Bounded memory for expensive lookups | LRU map + lock | `get()` **mutates** the order; get-then-load is **two steps** |

---

## 1. Producer-consumer: the bounded buffer

**Problem.** Threads that make work (exit gates) and threads that do it (billing) run at different speeds. Hand work over without losing it, and without letting the fast side bury the slow side.

```mermaid
flowchart LR
    G["Exit gates<br/>(producers)"] -->|"put: waits on notFull when full"| B[("Bounded buffer<br/>capacity N")]
    B -->|"take: waits on notEmpty when empty"| W["Billing workers<br/>(consumers)"]
    W -.->|"signal notFull"| G
    G -.->|"signal notEmpty"| W
```

### Non-obvious triggers

* **The queue you did not size.** The producer only has to be faster *at the worst moment*, not on average
  * `Executors.newFixedThreadPool(n)` hides an unbounded queue: its remaining capacity is `Integer.MAX_VALUE` **[asserted]**
  * fast producer, slow consumer, 3,000 tickets: the unbounded queue reached **2,994 to 2,995** deep (3 runs) **[observed]**; a bounded queue of 16 never exceeded 16 **[asserted]**
  * a bounded buffer turns "slow consumer" into **backpressure** (the producer waits) instead of an out-of-memory error; the `offer`/`put`/timeout policies and how to size it are in [04 §3](../04-concurrent-data-structures/README.md#3-blockingqueue)
* **Shutdown.** "Stop" has to arrive *after* the last real item and reach *every* consumer

### Naive version, and why it breaks

A hand-built buffer with `synchronized` + `wait/notify` ([MonitorBuffer](java/01_producer_consumer/Main.java)). Two one-line mistakes (the general rules are in [02 §6](../02-synchronization-primitives/README.md#6-waitnotify-and-condition-wait-for-state)), each run 10 times on the same fixed scenario:

| Mistake | The line | What happened **[observed]** |
| :--- | :--- | :--- |
| `if` instead of `while` | `if (items.isEmpty()) wait();` | Two consumers wake for one ticket; one takes from an empty buffer: **10 of 10** runs (`NoSuchElementException`) |
| `notify()` on one wait set | producers *and* consumers wait on the same monitor | The wake-up is spent on the wrong thread; all 3 threads sit in `WAITING` forever: **9 to 10 of 10** runs across three batches |

The scenario for the second row: 2 consumers waiting, capacity 1, 1 producer sending 2 tickets. It leans on HotSpot waking waiters in arrival order, so the exact count is JVM-dependent; the bug is not.

### The fix

One lock, **two** wait sets, `while` loops:

```java
void put(T item) throws InterruptedException {
    lock.lockInterruptibly();
    try {
        while (items.size() == capacity) notFull.await();   // `while`: re-check after EVERY wake-up
        items.addLast(item);
        notEmpty.signal();                                  // only consumers wait on notEmpty
    } finally { lock.unlock(); }
}
// take() is the mirror: while (items.isEmpty()) notEmpty.await(); ... notFull.signal();
```

Full class: [`LockBuffer`](java/01_producer_consumer/Main.java). `while` + `notifyAll()` on a monitor also works, at the cost of waking every waiter on every operation.

**The same thing in three lines**, by delegating (hold-and-delegate again, [composition over inheritance](../../02-composition-over-inheritance/README.md)):

```java
BlockingQueue<Ticket> q = new ArrayBlockingQueue<>(8);   // bounded
q.put(ticket);                                           // producer: blocks when full
Ticket t; while ((t = q.take()) != POISON) handle(t);    // consumer: blocks when empty
```

Stress, all three buffers: 4 producers × 20,000 tickets, 3 consumers, capacity 8. **[asserted]** every ticket consumed exactly once, sampled size never above 8, every consumer exits on its pill, buffer empty at the end.

### Shutdown: poison pill and its alternatives

| Option | Use when | Pitfall |
| :--- | :--- | :--- |
| **Poison pill** (a sentinel item) | Any queue; you want queued work finished | One pill **per consumer**; compare with `==`; enqueue pills only **after every producer has finished** |
| **Stop flag + `poll(timeout)`** | Consumers can tolerate up to one timeout of exit latency | Check the flag **first, then drain**: an item can arrive after a `poll` timed out but before the flag is read. Set the flag only after every producer finished **[asserted]** |
| `interrupt()` | Stop now | Queued items are dropped unless drained; blocking calls throw, handle it |
| Executor `shutdown()` + `awaitTermination` | You already use an executor | `shutdownNow()` interrupts and returns unstarted tasks |
| `close(ch)` (Go) / `Queue.shutdown()` (Python 3.13+) | The language has it | Java's queues have no close; see below |

### Rules people get wrong

* **`signal()` is safe here only because** each `Condition` has one kind of waiter and each operation frees exactly one slot or item. A batch operation (a `drainTo`) needs `signalAll()`
* **Pills go in after all producers are done** *(reasoned, not run)*: a pill queued early can overtake another producer's remaining items, so they are never consumed
* **The pill must be a real object**: `BlockingQueue` rejects `null`, so use a dedicated sentinel and compare with `==` (see [04 §3](../04-concurrent-data-structures/README.md#3-blockingqueue))
* **Count the pills:** if a consumer dies on an exception, the pills no longer match. Catch per item, or use an executor
* `put(pill)` blocks forever on a full queue whose consumers are gone; use `offer(pill, timeout, unit)` when that can happen
* **Capacity is a policy decision**, not a tuning knob: what should a full buffer do to the producer (block, time out, drop, reject)? Decide it explicitly
* In Java prefer `BlockingQueue`. Hand-build only to learn, or when the wait condition is not "queue not empty/full" (for example "total weight under N")

<details>
<summary><b>Go:</b> the channel <i>is</i> the buffer, and <code>close</code> replaces the pill</summary>

* `make(chan Ticket, 8)` is the bounded buffer: send blocks when full, receive blocks when empty
* Shutdown is `close(ch)`; consumers `for t := range ch` drain what is queued, then exit. No pill, no per-consumer count
* Rule that replaces "pills after all producers": **only the side that knows every send is finished closes**. Sending on a closed channel panics
* [golang/01_producer_consumer](golang/01_producer_consumer/main.go): 80,000 tickets each consumed exactly once, run with `go run -race` and clean **[asserted]**

```go
go func() { producerWG.Wait(); close(ch) }()      // the single closer
for t := range ch { seen[t.ID].Add(1) }            // each consumer
```

</details>

<details>
<summary><b>Python:</b> <code>queue.Queue</code> is the bounded buffer; 3.13 added <code>shutdown()</code></summary>

* `queue.Queue(maxsize=8)`: `put` blocks when full, `get` blocks when empty
* `q.join()` waits until every item was **processed** (`task_done()`), not merely taken
* Python 3.13+: `q.shutdown()` makes `get` drain the queue and then raise `queue.ShutDown`. The nearest thing to Go's `close`; on older versions use a pill
* [python/producer_consumer.py](python/producer_consumer.py): pills and `shutdown()`, both 20,000 items exactly once, on 3.13.3 **[asserted]**

</details>

<details>
<summary><b>C++:</b> no blocking queue in the standard library, so you build the Java one</summary>

* `std::condition_variable::wait(lock, predicate)` **is** the `while` loop
* Two condition variables, same reason as Java's two `Condition`s
* [cpp/bounded_buffer.cpp](cpp/bounded_buffer.cpp): 80,000 items each exactly once; built with `clang++` at `-O0` and `-O2`, 5 runs each **[asserted]**

```cpp
not_full_.wait(lock, [&] { return items_.size() < capacity_; });   // predicate = the Java `while`
```

</details>

> **Tradeoff (the ledger entry):** Producer-consumer costs a capacity decision and a shutdown protocol; accepted because it decouples the two rates and gives backpressure. The hand-built buffer additionally costs the `while`/`signal` correctness work that `BlockingQueue` already did.

---

## 2. Readers-writers

**Problem.** Many readers, few writers, and a reader needs a **consistent view of several fields at once**. A plain lock is correct but lets one reader in at a time.

**Spine.** The occupancy board: gates `park/unpark` (write), lobby screens read `sum(per-floor counts)` and `total`, which must agree.

```mermaid
stateDiagram-v2
    [*] --> Free
    Free --> Reading : lock read
    Reading --> Reading : more readers join
    Reading --> Free : last reader unlocks
    Free --> Writing : lock write
    Writing --> Free : unlock write
    Writing --> Reading : downgrade, take read then release write
```

### Naive, then fixed

| Version | Setup (4 readers) | Result | Verdict |
| :--- | :--- | :--- | :--- |
| No lock | 1 writer | **708 to 1,062** torn snapshots (`sum != total`) in ~10-13k reads **[observed]** | Broken: a reader lands between the two writes |
| No lock | 4 writers | final total 12 to 22 after every park was matched by an unpark **[observed]** | Broken: `total++` also loses updates |
| `synchronized` | 4 writers | 0 torn, final total 0 **[asserted]** | Correct; readers go one at a time |
| `ReentrantReadWriteLock` | 4 writers | 0 torn, final total 0 **[asserted]** | Correct; readers overlap |

```java
int[] snapshot() {                         // read lock: many at once
    rw.readLock().lock();
    try {
        int sum = 0;
        for (int c : floors) sum += c;
        return new int[] {sum, total};     // both values from the same instant
    } finally { rw.readLock().unlock(); }
}
void park(int f) {                         // write lock: exclusive
    rw.writeLock().lock();
    try { floors[f]++; total++; } finally { rw.writeLock().unlock(); }
}
```

Code: [`RwBoard`](java/02_readers_writers/Main.java). The lock protects the **pair**, not each field.

### Non-obvious trigger: is the optimisation even a win?

A read lock makes every reader update one shared reader count, so it only pays when the read is long enough to amortise that. 8 threads, ops/ms, 250 ms per cell **[observed, run 3 of 3; the shape was the same in all three, synchronized's first row varied 12k to 39k]**:

| Read critical section | Writes | `synchronized` | RW lock | immutable snapshot |
| :--- | :-: | -: | -: | -: |
| short (64 adds) | 0% | 36,179 | **2,165** | 707,188 |
| short | 1% | 14,650 | 10,692 | 321,308 |
| short | 10% | 21,119 | 19,832 | 35,066 |
| short | 50% | 20,141 | 19,094 | 7,712 |
| long (25,600 adds) | 0% | 127 | **1,186** | 1,246 |
| long | 1% | 126 | 844 | 1,253 |
| long | 10% | 138 | 394 | 1,326 |
| long | 50% | 256 | 351 | 2,243 |

Compare **within a row** (each op is a read or a write, so rows are not comparable to each other).

* **Short reads: the RW lock lost to plain `synchronized`**, by ~5 to 17× at 0% writes. The likely cause (not verified here) is every reader's update to the one shared reader count
* **Long reads: the RW lock won by ~6 to 9×** at 0 to 1% writes, and only ~1.4× at 50%
* **The no-lock snapshot** (readers load one `AtomicReference` to an array nobody mutates; writers copy it) wins or ties everywhere except short reads with 50% writes, where copying the array hurts
* In this module's own board stress, the RW board served **fewer** reads than the `synchronized` one (30k to 46k vs 76k to 161k reads across four runs **[observed]**; a 4-int read is the "short" case)

> **Decision rule:** an RW lock is worth it when reads are **long**, writes are **rare**, and the data is a multi-field structure. For a tiny read, use `synchronized`, an atomic, or an immutable snapshot ([03](../03-lock-free-concurrency/README.md), [04](../04-concurrent-data-structures/README.md)).

### Rules and traps people get wrong

* **Upgrade deadlocks, downgrade works, the read lock has no `Condition`**: explained in [02 §3](../02-synchronization-primitives/README.md#3-reentrantreadwritelock-many-readers-or-one-writer); re-checked here, single-threaded and deterministic **[asserted]**
  * holding the read lock, `writeLock().tryLock(200 ms)` returns `false`; `write → read → release write` succeeds; `readLock().newCondition()` throws `UnsupportedOperationException`
* **A "read" must not write.** LRU `get`, lazy initialisation, last-access timestamps: all mutate under a lock that allows concurrency. This is the [opening scene](#opening-scene--the-cache-that-forgot-things) and the next section (also flagged in [02 §3](../02-synchronization-primitives/README.md#3-reentrantreadwritelock-many-readers-or-one-writer))
* **Writer starvation** ([the hazard](../01-thread-fundamentals/README.md#6-starvation)) is a property of the *policy*, not of "RW locks"
  * hand-rolled reader-preference lock (a new reader may enter while a writer waits), 4 readers holding ~2 ms each back to back: the writer **never got in within 1.5 s**, 3 of 3 runs **[observed]**
  * `ReentrantReadWriteLock`, same load: the writer got in after **2 ms**, in both non-fair and fair mode **[observed]**
  * the Javadoc warns that a continuously contended non-fair lock may postpone some threads indefinitely *(from memory, not fetched)*; it just did not happen here
  * the mirror image (writer-preference) can starve **readers**; fair mode trades throughput for ordering *(not measured here)*
* Keep calls to unknown code (callbacks, loaders) out of the read section

<details>
<summary><b>Go:</b> <code>sync.RWMutex</code> blocks new readers once a writer waits, so it does not starve writers</summary>

* Unlike the hand-rolled lock above: continuous overlapping readers cannot keep the writer out
* Checked: while reader A holds `RLock`, `TryRLock()` succeeds until a writer is waiting in `Lock()`, then fails; the writer gets in once A leaves **[asserted]**
* The same rule is why recursive `RLock` can deadlock in Go: see [02's Go note](../02-synchronization-primitives/README.md#3-reentrantreadwritelock-many-readers-or-one-writer)
* [golang/03_rwmutex](golang/03_rwmutex/main.go), clean under `-race` in 3 of 3 runs
* Python has no read-write lock in the standard library (also covered in 02)

</details>

> **Tradeoff (the ledger entry):** An RW lock costs a bigger, more delicate primitive (no upgrade, no `Condition`, a fairness policy to understand) and is **slower than a plain lock for short reads**; accepted only where reads are long and writes rare, and not before measuring.

---

## 3. Thread-safe in-memory cache (LRU, with a lock)

**Problem.** Keep the expensive lookups that were used recently, in bounded memory, for many threads.

An LRU is a hash map plus a doubly linked list. The list order *is* the eviction order.

```mermaid
flowchart LR
    idx["HashMap<br/>key to node"] -.-> n1
    idx -.-> n2
    idx -.-> n3
    H["head"] <--> n1["a<br/>(least recent)"] <--> n2["b"] <--> n3["c<br/>(most recent)"] <--> T["tail"]
```

### Trigger 1: `get()` is a write

A hit must move its node to the most-recent end: unlink (2 pointer writes) and relink (2 more). **A read lock lets many threads do that to the same list at once.**

* naive (the opening scene): `get` under `ReentrantReadWriteLock.readLock()` over an access-order `LinkedHashMap` ([`BrokenReadLockCache`](java/03_cache/BrokenReadLockCache.java))
* **[observed]** 5 trials × 8 threads × 200,000 `get`s on a full cache, no puts: the list was damaged in **5 of 5** trials, in every run. Example findings: "list has 4 entries but `size()` = 100", "25 entries but 100". **No exception, no stuck thread, no wrong value**
  * silent: later evictions pick wrong victims and the cache shrinks
  * a single-thread test cannot see it
* the same mistake in Go is caught mechanically by `go run -race` (see the Go note below)

The fix is one **exclusive** lock for `get` and `put`:

```java
public V get(K key) {
    lock.lock();                                   // NOT a read lock: map.get() relinks the entry
    try {
        Entry<V> e = map.get(key);                 // LinkedHashMap(accessOrder = true); TTL check omitted here
        return e == null ? null : e.value();
    } finally { lock.unlock(); }
}
```

Two interchangeable implementations behind [`Cache`](java/03_cache/Cache.java), both passing the same tests:

| Class | Structure | Role |
| :--- | :--- | :--- |
| [`LinkedHashLru`](java/03_cache/LinkedHashLru.java) | `LinkedHashMap` in access order + `removeEldestEntry` | the pragmatic answer |
| [`ListLru`](java/03_cache/ListLru.java) | `HashMap` + hand-rolled doubly linked list | the interview answer |

* **[asserted]** single-thread LRU order (a read refreshes, an overwrite refreshes, a miss changes nothing), identical for both
* **[asserted]** stress, 8 threads × 100,000 mixed ops on 1,000 keys with capacity 96: size never above capacity, every returned value belongs to its key, the order list and the map agree, hits + misses = gets

### Trigger 2: the one lock becomes the bottleneck

[`ShardedCache`](java/03_cache/ShardedCache.java): N independent caches, each with its own lock; a key always maps to one shard.

* **Cost: LRU order is per shard.** A shard can evict while the cache is half empty: with 2 shards of 2, putting keys 0, 2, 4 (all shard 0) evicts key 0 at `size() = 2` of 4 **[asserted]**
* **Does it help?** 8 threads, ops/ms, 300 ms per cell **[observed, one run]**:

| Work per op outside the cache | 1 lock, 1 thread | 1 lock, 8 threads | 8 shards, 8 threads |
| :--- | -: | -: | -: |
| none (cache is the only work) | 47,929 | **28,700** | 9,645 |
| 100 loop iterations | 19,206 | 7,348 | 8,961 |
| 1,000 loop iterations | 2,148 | 2,051 | **4,539** |

* With *no* other work, one lock beat eight shards by ~3×; shards pulled ahead only once each op was followed by real work (1.2× at 100 iterations, ~2.2× at 1,000)
* 8 threads on one lock did not beat 1 thread at 1,000 iterations
* Why the zero-work row inverts is **not investigated**. A plausible hypothesis is that a non-fair lock lets the thread that just released it re-acquire immediately, which suits tiny critical sections
* **Takeaway: do not shard on instinct. Measure with your real per-op work.**
* Production libraries avoid taking an exclusive lock on every hit by buffering recency updates and applying them off the hot path (Caffeine does this, *from memory, not fetched*)

### Trigger 3: get-then-load is two steps (the stampede)

```mermaid
sequenceDiagram
    participant T1 as Thread 1
    participant T2 as Thread 2
    participant C as Cache
    participant L as Loader
    T1->>C: get(7) miss
    T2->>C: get(7) miss
    T1->>L: load(7)
    T2->>L: load(7) again
    T1->>C: put(7)
    T2->>C: put(7)
```

The cache is thread-safe; the **sequence** is not. **[observed]** 16 threads asking for key 7 at once with a 50 ms loader: the loader ran **16 times** (in every run).

Fix, [`LoadingCache`](java/03_cache/LoadingCache.java): the first thread to miss registers an in-flight future; the others wait on it.

```java
CompletableFuture<V> mine = new CompletableFuture<>();
CompletableFuture<V> theirs = inFlight.putIfAbsent(key, mine);
if (theirs != null) return theirs.join();     // someone else is loading: wait for them
try {
    hit = cache.get(key);                      // RE-CHECK: a load may have finished between our miss and putIfAbsent
    if (hit != null) { mine.complete(hit); return hit; }
    V loaded = Objects.requireNonNull(loader.apply(key));   // runs OUTSIDE any cache lock
    cache.put(key, loaded);  mine.complete(loaded);  return loaded;
} catch (RuntimeException e) { mine.completeExceptionally(e); throw e; }
finally { inFlight.remove(key); }
```

* **[asserted]** 16 threads, one key: loader ran **exactly once**; 16 threads over 4 keys: exactly 4 loads
* **[asserted]** a failing load reaches all 8 waiting callers, is not cached, and the next call retries and succeeds

### Optional: TTL

* Entry stores its write time; `get` compares `now - writtenAt >= ttl` and **removes the entry in the same lock hold** as the check
  * a check in one call and a remove in another can delete a fresher value written in between *(reasoned, not run)*
* The clock is **injected** ([`LongSupplier`](java/03_cache/LinkedHashLru.java)), so the test is instant and deterministic: a hit at t=9, expired at t=10, TTL counts from the **write** not the last read **[asserted]**
* Lazy expiry leaves dead entries in memory until touched or evicted; an active sweeper needs its own thread and the same lock

### Optional: LFU (discussion only, not implemented)

| | LRU | LFU |
| :--- | :--- | :--- |
| Evicts | least recently used | least frequently used (ties: oldest) |
| `get()` mutates | the order list | a counter and the entry's frequency bucket |
| O(1) design | `HashMap` + doubly linked list | `HashMap` + frequency → list buckets + a `minFreq` pointer (the parent lists "frequency map + min-heap", which is O(log n)) |
| Failure case | a one-off big scan evicts everything | old popular entries never leave without aging; new entries are evicted first |
| Locking | exclusive on `get` | **exactly the same**: `get` is still a write |

All of this section's locking advice carries over to LFU unchanged.

### Rules people get wrong

* **`get` and `put` take the same exclusive lock.** `size()` and iteration take it too (the tests read order through `keysOldestFirst()` under the lock)
* **Never store `null`**: `get` returns `null` for a miss. Cache "not found" as an explicit value
* **Never run a loader or callback while holding the cache lock**: one slow key then blocks every key
* **Cache immutable values.** A mutable object handed to many threads is a race the cache cannot fix
* Per-shard capacity must divide evenly, or the sum can exceed the total (the constructor rejects it)

<details>
<summary><b>Go:</b> mutex + map + list is the idiomatic cache; confining it to one goroutine works and is slower</summary>

Same non-thread-safe core, made safe two ways ([golang/02_cache](golang/02_cache/main.go)):

* **`MutexLRU`**: `sync.Mutex` around the core, structurally identical to the Java `LinkedHashLru`
* **`ActorLRU`**: one goroutine owns the core; every `Get`/`Put` is a message to it, no lock at all
* **`BrokenRW`**: `RLock` in `Get`. `go run -race main.go broken` reports `WARNING: DATA RACE` inside `container/list.MoveToFront`, the same bug as the opening scene **[observed]**

Results **[asserted]** for both correct versions: same LRU order, 800,000 concurrent ops, size ≤ 96, no wrong value, map and list agree; clean under `-race`.
Throughput **[observed, no race detector]**: `MutexLRU` ~9,000 to 10,000 ops/ms vs `ActorLRU` ~1,500 to 2,100 ops/ms (about 5×).

**So the parent's claim needs a correction:** the idiomatic Go cache is *not* structurally unlike Java's: it is a mutex around a map and a list. Channels change the answer for **producer-consumer**, not for a shared lookup structure (see the [Verification note](#verification-note)).

</details>

<details>
<summary><b>Python:</b> <code>functools.lru_cache</code> is thread-safe and still stampedes</summary>

* Its internal structure stays coherent under threads, but "miss → call → store" is not atomic
* [python/lru_cache_duplicate_calls.py](python/lru_cache_duplicate_calls.py): 16 threads, same key, a 50 ms function: it ran **16 times** **[observed]**; the in-flight-future version ran **once** **[asserted]**
* Same fix as `LoadingCache`: one `Future` per key, decide who loads under a short lock, load outside it

</details>

> **Tradeoff (the ledger entry):** An LRU with one exclusive lock costs read concurrency, because every hit is a write; accepted because it is correct and simple; one lock sustained ~29 million operations a second here, so contention is something to measure, not to assume. Sharding costs global LRU order; stampede protection costs an in-flight map.

---

## 4. Which pattern for which problem

| You have... | Reach for | Instead of | Watch for |
| :--- | :--- | :--- | :--- |
| Work handed from some threads to others, rates differ | **Bounded** `BlockingQueue` (+ pills / close) | An `ArrayList` + `synchronized`; `newFixedThreadPool` with its unbounded queue | Capacity policy; pills after the last producer |
| A wait on a custom condition ("weight under N") | Lock + `Condition`s | `BlockingQueue` | `while`; one wait set per kind of waiter |
| One counter or flag read by many | Atomic or `volatile` ([03](../03-lock-free-concurrency/README.md)) | Any lock | Compound updates are still not atomic |
| Many long, consistent multi-field reads, rare writes | **`ReentrantReadWriteLock`** | `synchronized` | No upgrade; measure first |
| Many *tiny* reads, rare writes | Immutable snapshot behind an atomic reference, or `synchronized` | A read-write lock | Writers copy the structure |
| A lookup cache where **hits reorder** (LRU, LFU) | **One exclusive lock**, then shards if measured | A read lock | `get` is a write |
| A lookup cache where hits change nothing (fixed TTL, no ordering) | Read lock, or `ConcurrentHashMap` ([04](../04-concurrent-data-structures/README.md)) | | Check-then-act across two calls |
| Many threads missing the same key | **In-flight future per key** (`LoadingCache`) | get-then-load-then-put | Re-check after registering; failures |
| At most N threads in a section (connection pool) | `Semaphore` ([02](../02-synchronization-primitives/README.md)) | Producer-consumer | Not a queue |
| Independent per-key state | `ConcurrentHashMap.compute` ([04](../04-concurrent-data-structures/README.md)) | One global lock | Do not block inside `compute` |

**Related solved problem.** [OOP problem 3](../../00-oop-foundations/problems/03_rate_limiter.md)'s `RateLimiter.allow()` reads and updates a plain `HashMap` of `Deque`s: as written it is a check-then-act on shared state and is **not** thread-safe. The tools above fix it: one lock, or a per-client atomic update.

---

## Worked example: the parking-lot exit flow

All three patterns in one flow ([java/04_parking_lot_pipeline](java/04_parking_lot_pipeline/Main.java)):

```mermaid
flowchart LR
    G["4 exit gates"] -->|"vacate(floor): WRITE lock"| BD["OccupancyBoard"]
    G -->|"put"| Q[("ArrayBlockingQueue<br/>capacity 32")]
    Q -->|"take"| W["3 billing workers"]
    W -->|"get(plate)"| LC["LoadingCache<br/>over LinkedHashLru"]
    S["2 lobby screens"] -.->|"snapshot(): READ lock"| BD
```

20,000 tickets, 40 distinct plates. **[asserted]** on every run:

* every ticket billed exactly once
* revenue equals a single-threaded recomputation (1,850,000)
* the discount loader ran exactly **40** times: once per plate, despite 3 workers racing
* screens saw **0** torn snapshots (~150,000 of them) and the board ends at 0
* every worker exited on its pill, queued after all gates joined

| Decision | Pattern | Why |
| :--- | :--- | :--- |
| Queue capacity 32; gates block when billing lags | Producer-consumer | Backpressure, not unbounded growth |
| Pills sent after all gates are joined | Shutdown | A pill cannot overtake a real ticket |
| Board snapshot reads two fields under one read lock | Readers-writers | The pair must agree |
| Discount lookups through `LoadingCache` | Cache | One slow lookup per plate |
| No thread ever holds two locks; the loader and the queue wait run with none held | Deadlock avoidance | Lock ordering never arises |

**Honest note:** the board's 4-int read is the "short read" case from section 2, so a plain `synchronized` board would likely perform as well here (inferred from section 2, not run on this program). The RW lock is used to show the consistent multi-field read, not because it wins.

---

## Design exercise

> *Paper-based. Think, then write.*

**Task.** The exit flow gets three new requirements:

* **(a)** EV tickets need a remote surcharge lookup that makes their billing about 5× slower than the rest
* **(b)** 300 lobby screens refresh 20 times a second; gates write about 50 times a second
* **(c)** A "most frequent plates today" feature is added, sharing the same discount cache

1. **(a)** What happens to the gates when billing falls behind: block, time out, drop, or reject? Who decides, and what does the driver see? Write a one-paragraph ADR. Then say what "shutdown" means: drain or discard?
2. **(b)** Estimate the read:write ratio and say how long a read lasts. Choose `synchronized`, a read-write lock, or an immutable snapshot, and justify it with the table in section 2. Which two values must a screen see together?
3. **(c)** For an LFU, what does `get()` mutate? Which lock does it need? What tie-break rule evicts one entry of equal frequency, and what ages out a plate that was popular last week?
4. Find the one place in your design where a lock is held while calling out (a loader, a remote service). Rewrite it so that no lock is held across the call.
5. For each choice above, write a test that asserts an **invariant** (exactly once, size ≤ capacity, snapshot consistent), not a **race outcome**.

**Why this exercise matters.** In an interview the textbook shape is the easy part. The marks are in the follow-up: "what if the consumer is slower", "what if reads dominate", "why not a read lock on `get`". Naming the *effect* of each operation, and picking the tool from that, is the skill.

---

## Sources

Recorded for orientation. **These were not fetched during this writing** (see Verification note). Links are reused from the [parent README](../../../README.md); none were invented.

* Goetz, *Java Concurrency in Practice*: bounded buffer with condition queues, read-write locks, and the `Memoizer` cache (the in-flight-future idea); chapter numbers not checked
* Courtois, Heymans, Parnas, "Concurrent Control with Readers and Writers" (CACM, 1971): the original readers-writers formulations (reader preference and writer preference) *(from memory)*
* Shah, Mitra, Matani, "An O(1) algorithm for implementing the LFU cache eviction scheme" (2010) *(from memory)*
* `java.util.concurrent.locks.ReentrantReadWriteLock`, `Condition`, `BlockingQueue`, `LinkedHashMap` Javadoc; Go `sync.RWMutex` and `container/list` docs; Python `queue` docs (3.13 `shutdown()`)
* Go proverb "Do not communicate by sharing memory; instead, share memory by communicating" (Effective Go) *(from memory)*
* Videos, from the [parent's Phase 4 resources](../../../README.md#phase-4-concurrency-thread-safety--state-synchronization) and [problem 17](../../../README.md#5-infrastructure--system-utilities-6-problems):
  * [Defog Tech · Java Concurrency & ExecutorService series](https://www.youtube.com/watch?v=6Oo-9Can3H8)
  * [codeWithAryan · Concurrency & Multithreading complete LLD course](https://www.youtube.com/watch?v=Rot2QnaUqBU)
  * [NeetCode · LRU Cache design explained](https://www.youtube.com/watch?v=7ABFKPK2hD4)
  * [codeWithAryan · Low Level Design of Cache](https://www.youtube.com/watch?v=8qcxn7eJdw4)
  * [Rob Pike · Go Concurrency Patterns (Google I/O 2012)](https://www.youtube.com/watch?v=f6kdp27TYZs): producer-consumer via channels
  * [Hitesh Choudhary · Race Condition in Golang](https://www.youtube.com/watch?v=4TCNUa-5wmI): the `-race` detector
  * [David Beazley · Understanding the Python GIL](https://www.youtube.com/watch?v=Obt-vMVdM8s) and [Sahil Batra · Multi-Threading & Concurrency in C++](https://www.youtube.com/playlist?list=PL5AvXwmzg5S1DrsLiTH2HLnim0fiKXcQC)

---

## Verification note

**Status 🟡 written.** Module-only rewrite: no sources were fetched and no memory-less verifier rounds were run. Behaviour claims were checked by running code; items marked *(from memory)* or *(reasoned, not run)* were not.

**Ran, JDK 17 (HotSpot), Go 1.24, Python 3.13.3, Apple clang 17:**

* All four Java programs compile with `-Xlint:all` with no warnings; on the final sources each passed its **[asserted]** checks in 3 consecutive full runs (more runs during development, with the same results)
* Go: all three programs under `go run -race`, clean; the `broken` variant produces the expected `DATA RACE` report
* Python: both scripts, on 3.13.3 only
* C++: plain builds at `-O0` and `-O2`, 5 runs each. **The sanitizer builds did not work in this environment** (the TSan binary segfaulted at start; the ASan/UBSan one spun at 100% CPU and was stopped), so there is no sanitizer verdict on the C++ file
* Every **[observed]** number is one machine and a handful of runs: not a benchmark, no JMH, no warm-up control beyond a warm-up pass

**Neighbour modules:** [02](../02-synchronization-primitives/README.md) and [04](../04-concurrent-data-structures/README.md) were read after this module was written. Their results agree with this one where they overlap (upgrade/downgrade/`Condition`, HotSpot's `notify()` order, Go's `TryRLock`, the unbounded `LinkedBlockingQueue`); duplicated text was cut to links.

**Not run / not verified:** the hypothesis for the zero-work row of the sharding table and for the short-read RW result; fair-mode throughput; Caffeine's design; Python on versions before 3.13; free-threaded Python; Windows or Linux JVMs (the `notify()` deadlock count depends on HotSpot's waiter order).

**Factual issues in the parent README's description of these topics** (parent not edited):

* **LRU "Thread-safe access with `ReentrantReadWriteLock`"** ([problem 17](../../../README.md#5-infrastructure--system-utilities-6-problems)), and the same pairing in the **Week 7 checklist** ("LRU Cache and Producer-Consumer queue using `ReentrantReadWriteLock` and `Condition`"): if the read lock guards an LRU's `get()`, it is wrong, because `get()` reorders the list (section 3). A read-write lock suits a cache only when hits change nothing. The `Condition` half (producer-consumer) is fine
* **"Communicate by sharing memory → share memory by communicating"** (Track selection guidance): the Go proverb is *"Do not* communicate by sharing memory; instead, share memory by communicating"; the line as written reads as an instruction to do both
* **"a Go answer to 'thread-safe cache' is structurally unlike the Java one"**: true for producer-consumer (channel, `close`), **overstated for a cache**. The idiomatic Go cache is a `sync.Mutex` around a map and a list, same shape as Java. A single-goroutine-owner version exists and works, but was ~5× slower here. I recall the Go wiki and well-known Go LRU libraries also using mutexes *(from memory, not fetched)*
* **LFU "Frequency Map + Min-Heap"**: valid, but O(log n) per operation; the O(1) scheme uses frequency buckets and a `minFreq` pointer (section 3)
* **`sync.Map` as the "Concurrent map" for Go**: not a general `ConcurrentHashMap` equivalent; its docs target write-once-read-many and disjoint-key workloads *(from memory)*, so a `map` with a mutex is the usual general answer
* **Python "⚠️ GIL makes this largely moot"** for atomics: overstated. The GIL does not make `n += 1` a single step. (A quick test, 4 threads × 1M increments on 3.13.3, lost nothing; that shows rarity, not safety)

**Decisions for you:** (1) whether the parent's Week 7 line and problem-17 pattern line should be corrected; (2) whether to keep the `golang/`, `python/`, `cpp/` folders as is or fold them into one `ports/` folder like the OOP module's layout.

---

**Previous module:** [Concurrency 4 · Concurrent Data Structures](../04-concurrent-data-structures/README.md): the queues and maps these patterns lean on.

**Next module:** [Architecture 1 · Schema Design](../../05-schema-api-architecture/01-schema-design/README.md): from in-memory state to persistent state and the contracts around it.
