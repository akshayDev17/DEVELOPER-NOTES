# Phase 4 · Concurrency 4: Concurrent Data Structures

> **Module question:** Which shared collection do you reach for, and what does it still *not* do for you?
> **Cross-cutting threads:** Failure modes · Tradeoff ledger
> **Domain spine:** The parking lot: a `spotId → Ticket` map, a lane of waiting vehicles, and a list of display-board listeners.
> **Language:** Java ([java/](java/)) is the runnable primary; Go equivalents live in [go/](go/) as runnable single-file demos. C++ and Python appear only in collapsible notes, where they differ in a way that matters.

This is module 4 of **[Phase 4](../../../README.md#phase-4-concurrency-thread-safety--state-synchronization)**. It uses the vocabulary of [Concurrency 1](../01-thread-fundamentals/README.md) (race, atomicity, visibility), the locks of [Concurrency 2](../02-synchronization-primitives/README.md) and the CAS idea of [Concurrency 3](../03-lock-free-concurrency/README.md). The full producer-consumer and cache designs are in [Concurrency 5](../05-classic-concurrency-patterns/README.md). Here you get the parts they are built from.

**Runnable code** lives in [java/](java/), one folder per section:

| Section | Demonstrated in |
| :--- | :--- |
| 1. `ConcurrentHashMap` | [java/01_concurrent_hash_map](java/01_concurrent_hash_map/Main.java) |
| 2. `synchronizedMap` vs `ConcurrentHashMap` | [java/02_synchronized_vs_concurrent](java/02_synchronized_vs_concurrent/Main.java) |
| 3. `BlockingQueue` | [java/03_blocking_queue](java/03_blocking_queue/Main.java) |
| 4. `CopyOnWriteArrayList` | [java/04_copy_on_write](java/04_copy_on_write/Main.java) |
| 5. Ordered and concurrent (nearest free spot) | [java/05_ordered_free_spots](java/05_ordered_free_spots/Main.java) |
| Worked example | [java/06_parking_lot](java/06_parking_lot/Main.java) |

Run any example from its folder: `javac -Xlint:all -d out Main.java && java -cp out Main`

**Go equivalents** live in [go/](go/) — one flat file per section, mapping each `java.util.concurrent` class to its idiomatic Go counterpart (a channel, `map`+`RWMutex`, `sync.Map`, `atomic.Value`, or mutex+sorted slice):

| Section | Go equivalent |
| :--- | :--- |
| 1. `ConcurrentHashMap` | [`go/concurrent_hash_map.go`](go/concurrent_hash_map.go) — `map` + `sync.RWMutex` (and `sync.Map`) |
| 2. `synchronizedMap` vs `ConcurrentHashMap` | [`go/synchronized_vs_concurrent.go`](go/synchronized_vs_concurrent.go) — `Mutex` vs `RWMutex` |
| 3. `BlockingQueue` | [`go/blocking_queue.go`](go/blocking_queue.go) — a buffered `chan` |
| 4. `CopyOnWriteArrayList` | [`go/copy_on_write.go`](go/copy_on_write.go) — `atomic.Value` + copy-on-write slice |
| 5. Ordered and concurrent (nearest free spot) | [`go/ordered_free_spots.go`](go/ordered_free_spots.go) — `Mutex` + sorted slice |
| Worked example | [`go/parking_lot.go`](go/parking_lot.go) — the whole spine in three idioms |

Run any: `go run <file>.go`

**How to read the output.** Races are not repeatable, so:

* lines about a **broken** version report *what that run saw* (the number changes every run, and could be 0)
* lines marked **(asserted)** hold on every run, because they do not depend on timing
* the broken numbers are inflated on purpose: threads are lined up on a spin start line so the race fires often

---

## Contents

1. [Opening scene](#opening-scene--the-double-ticket)
2. [The four at a glance](#the-four-at-a-glance)
3. [`ConcurrentHashMap`](#1-concurrenthashmap)
4. [`synchronizedMap` vs `ConcurrentHashMap`](#2-synchronizedmap-vs-concurrenthashmap)
5. [`BlockingQueue`](#3-blockingqueue)
6. [`CopyOnWriteArrayList`](#4-copyonwritearraylist)
7. [Which structure for which access pattern](#5-which-structure-for-which-access-pattern)
8. [Worked example: the parking lot spine](#worked-example-the-parking-lot-spine)
9. [Design exercise](#design-exercise)
10. [Sources](#sources)

---

## Opening scene — the double ticket

A review comment says: *"`HashMap` is not thread-safe."* The fix is one word: `HashMap` becomes `ConcurrentHashMap`. The review passes.

Two entry gates then get a car for spot `L2-17` at the same moment:

```java
if (!spotToTicket.containsKey("L2-17")) {   // gate A: false.  gate B: false.
    spotToTicket.put("L2-17", ticket);      // both put; the second overwrites the first
}
```

```mermaid
sequenceDiagram
    participant A as Gate A
    participant M as spotToTicket
    participant B as Gate B
    A->>M: containsKey("L2-17")
    M-->>A: false
    B->>M: containsKey("L2-17")
    M-->>B: false
    A->>M: put("L2-17", ticketA)
    B->>M: put("L2-17", ticketB)
    Note over M: one entry, two printed tickets
```

No exception, no log line. The map holds one ticket, two were printed, and two drivers turn up at `L2-17`.

> **Failure mode (the module in one line):** assuming a thread-safe container makes the code *around* it thread-safe. Each call is atomic; **a sequence of calls is not.**

---

## The four at a glance

| Structure | Reach for it when | Its atomic unit | Failure mode if misused |
| :--- | :--- | :--- | :--- |
| [`ConcurrentHashMap`](#1-concurrenthashmap) | many threads look up or update by key | one method call | double allocation, lost updates, a half-updated state across two maps |
| [`synchronizedMap`](#2-synchronizedmap-vs-concurrenthashmap) | you need nulls, a sorted backing map, or you own a multi-step lock | one method call | exceptions while iterating; one lock serialises every thread |
| [`BlockingQueue`](#3-blockingqueue) | one thread hands work to another at a different speed | one `put` / `take` | unbounded growth, a hung shutdown, a swallowed interrupt |
| [`CopyOnWriteArrayList`](#4-copyonwritearraylist) | read on every event, changed rarely (listeners) | a whole-array swap | quadratic write cost, loops that act on a stale snapshot |

**None of these makes a *sequence* of operations atomic.** What each one gives you instead is the subject of sections 1 to 4.

---

## 1. `ConcurrentHashMap`

**Definition.** A hash map that many threads use at once with **no map-wide lock**.

* reads do not lock
* a write locks only the bucket it touches (JDK source: a CAS into an empty bucket, otherwise `synchronized` on that bucket's first node)
* **every single method is atomic; a sequence of methods is not**

### The non-obvious trigger

The trigger is not "I have a shared map". It is: **"I read a key, decide, then write the same key."**

That sequence must become **one** call:

| You wrote | It is | Write this instead |
| :--- | :--- | :--- |
| `if (!m.containsKey(k)) m.put(k, v)` | check-then-act | `m.putIfAbsent(k, v) == null` |
| `v = m.get(k); if (v == null) { v = create(); m.put(k, v); }` | lazy init | `m.computeIfAbsent(k, kk -> create())` |
| `m.put(k, m.get(k) + 1)` | read-modify-write | `m.merge(k, 1, Integer::sum)` |
| `if (m.get(k) == cur) m.put(k, next)` | compare-and-set | `m.replace(k, cur, next)` |
| `if (m.get(k) == v) m.remove(k)` | conditional remove | `m.remove(k, v)` |
| any update computed from the current value | read-modify-write | `m.compute(k, (kk, cur) -> ...)` |

### Naive, and why it breaks

The opening scene, as code ([run](java/01_concurrent_hash_map/Main.java)):

```java
static boolean claimBroken(Map<String, Ticket> spotToTicket, String spot, Ticket ticket) {
    if (!spotToTicket.containsKey(spot)) {   // (1) check
        spotToTicket.put(spot, ticket);      // (2) act: another gate can run (1) and (2) in between
        return true;
    }
    return false;
}
```

* observed over five runs (4 gates, 20,000 spots): **5,050 to 11,684 spots got more than one ticket**; 26,452 to 42,826 tickets were issued for 20,000 spots
* a real lot is far less contended, so the rate is lower; the bug is the same

### The fix

```java
static boolean claim(ConcurrentMap<String, Ticket> spotToTicket, String spot, Ticket ticket) {
    return spotToTicket.putIfAbsent(spot, ticket) == null;   // null = I inserted it; non-null = someone else holds it
}
```

* **asserted:** exactly one winner for each of the 20,000 spots
* same shape for counters: a `get` then `put` ended between 66,080 and 110,491 instead of 400,000 (five runs); `merge(type, 1, Integer::sum)` lost nothing (asserted)

### Rules people get wrong

* **Per-key atomic is not per-map atomic**
  * a `spotToTicket` map plus a `ticketToSpot` reverse index are **two** maps
    * a reader can see the first updated and not the second: 14,780 to 18,418 times in 20,000 parks (five runs)
  * fix: **one lock owns the invariant, and readers take it too** (0 half-updated states, asserted)
  * better: **derive instead of duplicate**, so `Ticket` carries its own spot and there is one map
  * the same reason an LRU cache (map + order list) needs a lock: [Concurrency 5](../05-classic-concurrency-patterns/README.md)
* **One hot key is still one lock**: eight threads on `merge("CAR", ...)` serialise on that bucket; a `LongAdder` spreads it ([Concurrency 3 §3](../03-lock-free-concurrency/README.md#3-longadder-the-contention-friendly-counter); not measured here)
* **`putIfAbsent(k, create())` builds the value on every call**
  * 4 gates built 4 tickets and threw 3 away
  * `computeIfAbsent(k, kk -> create())` runs the function once, for the winner (asserted)
* **The `compute*` function must be short and must not touch the map**
  * other writers to that bucket wait while it runs
  * a memoised `fib` via `computeIfAbsent`: fine for `fib(10)`, `IllegalStateException: Recursive update` for `fib(16)` on JDK 17
  * the Javadoc promises the exception only when the recursion is *detectable*; otherwise it may never finish (I did not observe a hang)
* **Release with `remove(spot, ticket)`, not `remove(spot)`**
  * a stale or duplicate release must not free a spot now held by someone else (asserted)
* **`size()` and `isEmpty()` are estimates while others write** (Javadoc: fine for monitoring, "not for program control")
  * so `if (map.size() < CAPACITY) put(...)` is check-then-act again
  * a capacity limit needs a lock, a `Semaphore` or a bounded queue
* **No `null` keys or values**, so `get(k) == null` always means "absent" (asserted in [02](java/02_synchronized_vs_concurrent/Main.java))
* **A safe map does not make its contents safe**: make `Ticket` immutable (a `record`); keys need stable `equals`/`hashCode` ([OOP §8](../../00-oop-foundations/README.md#8-equals-hashcode-and-clone))
* Iterators are *weakly consistent*: they never throw `ConcurrentModificationException` and may or may not show concurrent updates

<details>
<summary><b>Go, Python, C++:</b> the atomic claim in each language</summary>

| | Atomic claim | What I checked |
| :--- | :--- | :--- |
| **Java** | `putIfAbsent(k, v) == null` | above |
| **Go** | `sync.Map.LoadOrStore(k, v)`, claimed when `loaded == false` | `Load` then `Store` double-claimed 16,400 of 20,000 spots in one run; `LoadOrStore` 0 |
| **Python** | `dict.setdefault(k, v) is v` | `if k not in d: d[k] = v` never double-claimed in 20,000 rounds x 4 threads (CPython 3.13.3) |
| **C++** | `try_emplace` under `std::unique_lock<std::shared_mutex>` | `std::concurrent_unordered_map` and friends do not exist (compile check, `-std=c++2b`) |

* **Go**
  * the `sync.Map` doc comment says it is specialised and that **most code should use a plain `map` with separate locking**
  * it has no compute-if-absent, so `LoadOrStore(k, build())` builds eagerly, like `putIfAbsent`
  * a plain `map` written by two goroutines does not corrupt quietly: the runtime kills the process (`fatal error: concurrent map writes`, observed)
* **Python**
  * single `dict` operations are atomic under CPython's GIL (from the Python FAQ, not fetched); a `Lock` is for **compound** steps and multi-key invariants
  * I could not provoke the check-then-act race, and **a race you cannot reproduce is still a race**
  * a `dict` changed while iterating raises `RuntimeError: dictionary changed size during iteration` (observed)
* **C++**
  * a `shared_mutex` around an `unordered_map` lets reads run in parallel under `shared_lock`
  * the check-then-act step needs the **exclusive** lock; under a shared lock it is still broken
  * third-party concurrent maps exist; I did not check any

</details>

> **Tradeoff (the ledger entry):** `ConcurrentHashMap` costs weaker aggregate guarantees (estimated `size`, weakly consistent iteration, no nulls, no client-side locking) and the discipline of writing every compound step as one method; accepted because reads never block and writers contend only inside one bucket.

---

## 2. `synchronizedMap` vs `ConcurrentHashMap`

**Definition.** `Collections.synchronizedMap(map)` wraps any map. Every method runs inside `synchronized (mutex)`, and **the mutex is the wrapper itself** (JDK source). That is **one lock for every read and every write**.

### The non-obvious trigger

You rarely choose on features. Choose on two questions:

1. **Does anyone iterate while others write?**
2. **How many threads contend?**

| | `synchronizedMap(new HashMap<>())` | `ConcurrentHashMap` |
| :--- | :--- | :--- |
| Lock | one, the wrapper; reads and writes alike | none for reads; one bucket for writes |
| Iterate while others write | **you** hold `synchronized (map)` for the whole loop, or it fails | safe with no lock; weakly consistent |
| `putIfAbsent`, `computeIfAbsent`, `merge` | atomic (the wrapper takes its lock) | atomic |
| `synchronized (map) { check; put }` | works, if every writer uses it | **excludes nobody** |
| `null` keys / values | allowed (HashMap) | `NullPointerException` |
| `size()` | exact | an estimate while others write |
| Backing map | any (`TreeMap` for sorted) | fixed |

### Naive, and why it breaks

A plain for-each over a `synchronizedMap` while a writer churns keys ([run](java/02_synchronized_vs_concurrent/Main.java)):

```java
for (Map.Entry<Integer, String> e : map.entrySet()) { ... }   // no lock: every single call is synchronized, the loop is not
```

* observed in 300 ms, five runs: 34 to 134 completed passes and **25,365 to 54,306 `ConcurrentModificationException`**
* the display board does not just glitch: it throws

### The fix: three options

| Option | Cost |
| :--- | :--- |
| `synchronized (map) { for (...) ... }` | blocks **every** writer for the whole loop |
| `synchronized (map) { copy = new HashMap<>(map); }`, then loop over `copy` | an O(n) copy; the lock is held briefly; the board shows one point in time |
| `ConcurrentHashMap`, no lock | none; the loop may mix states from before and after concurrent writes |

All three had 0 failures (asserted).

### Locking granularity, observed

8 threads, 95% `get` / 5% `put`, 1,000 keys, 12-core machine, crude (no JMH, nothing asserted):

| `synchronizedMap` | `ConcurrentHashMap` |
| :---: | :---: |
| 13 to 21 M ops/s | 250 to 470 M ops/s |

Read it for the **shape**, not the magnitude: one lock serialises the readers; `ConcurrentHashMap` reads never wait.

### Rules people get wrong

* **The wrapper's lock *is* the map's lock; `ConcurrentHashMap` has no such lock** (asserted)
  * while one thread held `synchronized (map)`, a `put` on a `synchronizedMap` waited; on a `ConcurrentHashMap` it finished
  * so **never lock a `ConcurrentHashMap` to make a compound step atomic**: the Javadoc says there is no support for locking the whole table
* **Compound steps on a `synchronizedMap` need `putIfAbsent`/`computeIfAbsent`/`merge` or `synchronized (map)`**
  * `containsKey` then `put` double-claimed 2,420 to 2,870 of 10,000 spots (five runs); both fixes gave 0 (asserted)
* **Views share the map's lock**: for `keySet()`, `entrySet()` and `values()`, synchronize on the **map**, not on the view
* **Do not call out while holding the lock** (listeners, I/O): it stalls every thread and invites deadlock ([Concurrency 2](../02-synchronization-primitives/README.md))
* `synchronizedMap` is still right when you need what `ConcurrentHashMap` rejects: nulls, a sorted or ordered backing map, an exact `size()`, or a lock you own because an invariant spans several steps

> **Tradeoff (the ledger entry):** `synchronizedMap` costs one lock for everything and manual locking around every iteration; accepted only when you need its extras, or when the lock *is* the design because one invariant spans several operations.

---

## 3. `BlockingQueue`

**Definition.** A queue whose methods can **wait** instead of failing: `take()` waits while empty, `put()` waits while full. It is the buffer and the hand-off between threads.

* parking lot: gate threads produce waiting vehicles; a gate worker consumes them when a spot frees
* the hand-off is safe by contract: **everything a thread did before `put` is visible to the thread that `take`s** (Javadoc: *happen-before*), so the vehicle's fields need no extra synchronisation

### The non-obvious trigger

It is not "I need a queue". It is **"two threads run at different speeds"**, and the real question is: **what should happen when the slow side falls behind?** The capacity and the method you call are that answer.

Four ways to ask for the same thing:

| | throws | special value | blocks | times out |
| :--- | :--- | :--- | :--- | :--- |
| **insert** | `add(e)` | `offer(e)` | `put(e)` | `offer(e, t, unit)` |
| **remove** | `remove()` | `poll()` | `take()` | `poll(t, unit)` |

On a **full** lane:

| Call | What happens | Use when |
| :--- | :--- | :--- |
| `add(e)` | throws `IllegalStateException` | never as a policy; it is a bug report |
| `offer(e)` | returns `false` at once | the caller can say no (turn the car away) |
| `offer(e, t, unit)` | waits up to `t`, then `false` | a short wait is acceptable |
| `put(e)` | blocks until there is room | the producer may stall; **needs a shutdown plan** |

The two main implementations:

| | `ArrayBlockingQueue` | `LinkedBlockingQueue` |
| :--- | :--- | :--- |
| Capacity | required | optional; **default `Integer.MAX_VALUE`** |
| Storage | one fixed array | one node per element |
| Locks | one lock for both ends; optional fair mode | separate put and take locks |
| Javadoc says | fairness lowers throughput but avoids starvation | typically higher throughput, less predictable performance |

Also in the family (names only, not run here): `PriorityBlockingQueue` (unbounded, ordered), `SynchronousQueue` (no capacity, pure hand-off), `DelayQueue` (an element is available after its delay).

### Naive, and why it breaks

`new LinkedBlockingQueue<>()` plus `add`: it looks like free buffering ([run](java/03_blocking_queue/Main.java)).

* `remainingCapacity()` is `2147483647`; 100,000 offers were all accepted (asserted)
* 300 vehicles arrive at full speed at a gate that serves one per millisecond
  * **unbounded:** all 300 queued, the lane reached 299 deep, nobody was told anything (observed)
  * **bounded to 5:** 6 queued, 294 turned away, the lane **never** exceeded 5 (asserted)
* in production an unbounded lane is a memory leak with a delay: waits grow, and the heap eventually fills far from the cause (reasoning; I did not run it to exhaustion)

### The fix

```java
BlockingQueue<Vehicle> lane = new ArrayBlockingQueue<>(20);   // capacity is a business number: how long the lane is
if (!lane.offer(vehicle)) turnAway(vehicle);                  // the caller learns about overload immediately
```

### Rules people get wrong

* **Always pass a capacity**, and derive it: how long a wait you will accept, divided by the service time per item
* **`put` and `take` without a timeout can block forever**, which is how shutdowns hang
  * loop on `poll(timeout)` and check a stop flag; the full pattern is in [Concurrency 5](../05-classic-concurrency-patterns/README.md)
* **Catching `InterruptedException` clears the interrupt flag** (asserted: `false` inside the `catch`)
  * restore it with `Thread.currentThread().interrupt()`, or the thread can no longer be stopped
* **`size()` is not a decision**: `if (q.size() < cap) q.put(x)` is check-then-act again; `offer` is the atomic form
* **No `null` elements** (`NullPointerException`, asserted): use a sentinel object for a "stop" marker
* **The happens-before edge covers what was written before `put`**
  * do not keep mutating the vehicle after handing it over
* A **fair** `ArrayBlockingQueue` serves waiting threads in FIFO order and costs throughput; leave it off unless starvation is observed

<details>
<summary><b>Go, Python, C++:</b> where the bounded queue lives</summary>

| | Bounded blocking queue | Offer and timed offer |
| :--- | :--- | :--- |
| **Go** | `make(chan T, n)` | `select { case ch <- v: ... default: ... }` refuses when full; add `case <-time.After(d):` for a timed offer |
| **Python** | `queue.Queue(maxsize=n)` | `put_nowait` and `put(timeout=...)` raise `queue.Full`; `get(timeout=...)` raises `queue.Empty` |
| **C++** | none in the standard library | hand-rolled: `std::mutex` + `std::condition_variable` + `std::deque` |

* **Go**
  * an unbuffered channel has capacity 0: a send completes only when a receiver arrives (observed), like `SynchronousQueue`
  * the timed `select` refused after 100 ms (observed)
  * [Rob Pike - Go Concurrency Patterns](https://www.youtube.com/watch?v=f6kdp27TYZs) is the producer-consumer view of the same thing
* **Python**
  * **`queue.Queue()` defaults to `maxsize=0`, which means infinite**: the same trap as `new LinkedBlockingQueue<>()` (100,000 accepted, observed)
* **C++**
  * `std::blocking_queue` and `std::concurrent_queue` do not exist (compile check, `-std=c++2b`)

</details>

> **Tradeoff (the ledger entry):** a bounded queue costs you a number to choose and a rejection policy to write; accepted because memory stays flat and overload becomes visible at the edge, where you can still act on it, instead of as an out-of-memory error later.

---

## 4. `CopyOnWriteArrayList`

**Definition.** An array-backed list where **every write copies the whole array** and swaps it in. Readers keep the array they started with, so iteration takes **no lock and sees a fixed snapshot**.

### The non-obvious trigger

**Read on every event, changed rarely, small, and the callbacks may change the list.** That is a **listener list**: display boards register once a day and are notified on every park ([Observer, Phase 3](../../03-design-patterns/03-behavioral/README.md#2-observer)).

If you look things up by key, that is a map, not this.

### Naive, and why it breaks

An `ArrayList` of boards, where a one-shot board unsubscribes itself inside its callback ([run](java/04_copy_on_write/Main.java)):

```java
for (OccupancyListener listener : listeners) listener.onParked(spot);   // listener.onParked calls listeners.remove(this)
```

* observed: `ConcurrentModificationException`, and the **second board saw 0 events**: one board's unsubscribe silently dropped the others' notification
* iterating a `synchronizedList` with no lock while a writer churns (300 ms, five runs): 6,800 to 18,100 `ConcurrentModificationException` **and** 1.5 to 2.9 million other failures; a `NullPointerException` was among them
  * a half-removed slot can be handed out, so it is not always a clean exception

### The fix

```java
List<OccupancyListener> listeners = new CopyOnWriteArrayList<>();
```

* **asserted:** all 3 boards are called in round 1, the one-shot board is gone in round 2
* **asserted:** 300 ms of iteration under a constant writer: 0 failures

### The cost model

Every write is O(n): it allocates and copies. `n` appends cost O(n²) in total. Observed, appending one element at a time:

| `n` | `ArrayList` | `CopyOnWriteArrayList` |
| ---: | ---: | ---: |
| 5,000 | 0.13 ms | 1.60 ms |
| 10,000 | 0.20 ms | 6.64 ms |
| 20,000 | 0.40 ms | 23.70 ms |
| 40,000 | 0.28 ms | 117.60 ms |

* **doubling `n` roughly quadruples the cost**; the `ArrayList` column is within timing noise (I measured time only, not GC)
* reads and iteration cost nothing extra: no lock, no copy

### Rules people get wrong

* **Snapshot means a running loop does not see later writes** (asserted)
  * a listener added during round 1 is first called in round 2
  * a listener removed mid-loop is **still called** by loops already running (an iterator created before `clear()` still visited both elements); write callbacks to tolerate that
* **The iterator is read-only**: `Iterator.remove()` throws `UnsupportedOperationException` (asserted); call `list.remove(x)` instead
* **Not for write-heavy use, large lists, or as a queue**: see the cost table
* **Callbacks run in the *caller's* thread**, so a slow listener slows the park path
  * if listeners can be slow, hand events to a [`BlockingQueue`](#3-blockingqueue) and let a worker notify them
* **Only the list structure is protected**, not the elements: same rule as the map

<details>
<summary><b>Python, Go, C++:</b> no built-in copy-on-write list</summary>

* **Python**
  * a `list` mutated during a loop raises nothing: removing `"a"` from `["a", "b", "c"]` inside `for x in l` visits `a` and `c` and **silently skips `b`** (observed)
  * so the naive bug is *quiet* there, which is worse than Java's exception
* **Go and C++**
  * the idiom is an immutable slice / vector behind an atomic pointer (`atomic.Pointer`, `std::atomic<std::shared_ptr<...>>`)
  * named from memory; I did not run it

</details>

> **Tradeoff (the ledger entry):** copy-on-write costs O(n) per write and a snapshot that may be stale; accepted for small, read-mostly lists because iteration needs no lock and callbacks can change the list without breaking the loop that is running them.

---

## 5. Which structure for which access pattern

```mermaid
flowchart TD
    Start["A collection shared between threads"] --> Q1{"Does ONE invariant span several maps or fields?<br/>(spot map + reverse index, LRU = map + order list)"}
    Q1 -- yes --> Lock["One lock around plain collections<br/>(readers take it too)"]
    Q1 -- no --> Q2{"Looked up by key?"}
    Q2 -- yes --> Q2b{"Need the smallest / nearest / sorted?"}
    Q2b -- no --> CHM["ConcurrentHashMap<br/>+ putIfAbsent / compute / merge"]
    Q2b -- yes --> SKIP["ConcurrentSkipListMap / Set<br/>+ pollFirst"]
    Q2 -- no --> Q3{"Handing work from one thread to another?"}
    Q3 -- yes --> Q4{"Must overload be visible?"}
    Q4 -- yes --> BQ["Bounded BlockingQueue<br/>+ offer / offer with timeout"]
    Q4 -- no --> CLQ["ConcurrentLinkedQueue (not run here)"]
    Q3 -- no --> Q5{"Read on every event, changed rarely,<br/>small, callbacks may unsubscribe?"}
    Q5 -- yes --> COW["CopyOnWriteArrayList"]
    Q5 -- no --> Lock2["Lock + ArrayList,<br/>or rethink who owns the data"]
```

| Access pattern | Structure | Why | Trap |
| :--- | :--- | :--- | :--- |
| Look up or insert by key (`spotId → ticket`) | `ConcurrentHashMap` | reads do not block; writes lock one bucket | check-then-act: use the compound methods |
| Read-modify-write one key (counters, lazy init) | `ConcurrentHashMap` + `merge` / `compute` / `computeIfAbsent` | atomic per key | the function must be short and must not touch the map |
| One invariant over several structures | **one lock** around plain collections | no concurrent collection spans two structures | readers must take the lock too |
| A consistent view of the whole map ("print the board") | lock and copy, or an immutable snapshot | `ConcurrentHashMap` iteration is weakly consistent | iterating a live map shows a blend of states |
| Hand work between threads | `BlockingQueue` | blocks instead of spinning | the default `LinkedBlockingQueue` is unbounded |
| ...and overload must be visible | bounded `ArrayBlockingQueue` or `LinkedBlockingQueue(cap)` + `offer` | back-pressure at the edge | you must write the "full" policy |
| Hand work off, consumers never wait, unbounded is acceptable | `ConcurrentLinkedQueue` *(not run here)* | non-blocking | no back-pressure |
| Listeners, observers | `CopyOnWriteArrayList` | snapshot iteration; callbacks may unsubscribe | O(n) per write; stale snapshot |
| Sorted, concurrent ("nearest free spot") | `ConcurrentSkipListSet` / `Map` | sorted; log(n) operations | `first()` then `remove()` is check-then-act: use `pollFirst()` |
| Write-heavy list, large list, or a queue | **not** copy-on-write | a copy per write | use a queue or a lock |
| Needs `null`s or an exact `size()` | `synchronizedMap` / lock | those are rejected or estimated elsewhere | iteration needs the lock |
| The data never leaves one thread | a plain collection | no cost | none |

`ConcurrentLinkedQueue` is listed for completeness; no code in this module exercises it.

### Ordered and concurrent: the nearest free spot

[Concurrency 3](../03-lock-free-concurrency/README.md) hands this one forward: a "nearest spot" strategy needs **order**, and `ConcurrentHashMap` has none.

* **Trigger:** many threads take "the smallest / nearest / next" from a shared set: `ConcurrentSkipListSet` (or `ConcurrentSkipListMap` for key → value)
* **Naive:** `first()` then `remove(x)` ([run](java/05_ordered_free_spots/Main.java))
  * two gates read the same `first()` and both are handed it
  * observed over five runs (4 gates, 20,000 spots): **15,206 to 17,337 spots handed out more than once**; 48,516 to 61,411 hand-outs for 20,000 spots
* **Fix:** `pollFirst()` (look at the lowest and remove it in one step; `null` means full)
  * or a retry loop: `x = first(); if (remove(x)) return x;`, where **the boolean from `remove` decides who won**
  * both asserted: each of the 20,000 spots handed out exactly once
  * order holds under release: a freed spot that is nearer than the rest is handed out next (asserted)
* **Rules**
  * no `null` elements; operations are expected O(log n) (Javadoc)
  * `size()` is **not constant-time** and may be inaccurate under concurrent change
  * bulk operations (`addAll`, `removeIf`, `forEach`) are **not atomic**
  * a `free` set plus a `spotToTicket` map is **two structures** again ([section 1](#rules-people-get-wrong)): keep one as the source of truth

> **Tradeoff (the ledger entry):** an ordered concurrent set costs O(log n) per operation and a `size()` that walks the set; accepted only where order is the requirement.

---

## Worked example: the parking lot spine

One `ParkingLot` where each structure does the one job it is good at ([run](java/06_parking_lot/Main.java)).

| Field | Structure | Job | The one operation that matters |
| :--- | :--- | :--- | :--- |
| `spotToTicket` | `ConcurrentHashMap` | who holds which spot | claim: `putIfAbsent`; release: `remove(spot, ticket)` |
| `parkedByType` | `ConcurrentHashMap` | live counts | `merge(type, +1 or -1, Integer::sum)` |
| `waitingLane` | `ArrayBlockingQueue` (injected) | cars waiting for a spot | `offer`: a full lane turns the car away |
| `listeners` | `CopyOnWriteArrayList` | display boards | iterate a snapshot on every park and free |

```java
Optional<Ticket> park(Vehicle vehicle) {
    Ticket ticket = new Ticket(ticketIds.incrementAndGet(), vehicle.plate(), vehicle.type());
    for (String spot : spotIds) {
        if (spotToTicket.putIfAbsent(spot, ticket) == null) {      // the whole safety argument is this line
            parkedByType.merge(ticket.type(), 1, Integer::sum);
            for (LotListener listener : listeners) listener.onParked(spot, ticket);
            return Optional.of(ticket);
        }
    }
    return Optional.empty();
}

Arrival arrive(Vehicle vehicle) {                                   // PARKED, QUEUED or TURNED_AWAY
    if (park(vehicle).isPresent()) return Arrival.PARKED;
    return waitingLane.offer(vehicle) ? Arrival.QUEUED : Arrival.TURNED_AWAY;
}
```

Abridged: in the source, the claim is a private method with a demo switch that selects the broken `containsKey` + `put` version for the "Before" row below.

The run, with 50 spots, a lane of 20 and 200 cars through 8 gates:

| Phase | What races | Asserted at the end |
| :--- | :--- | :--- |
| Before | the same lot with `containsKey` then `put` | nothing: **about 60 tickets for 50 spots** (58 to 68 over the runs I made) |
| 1. Rush | 8 gates park, queue or turn away; a third board registers mid-rush | exactly 50 parked (one ticket per spot), 20 queued, 130 turned away; both early boards heard 50 parks; counters sum to 50 |
| 2. Release | 4 threads each release the same 10 tickets (40 attempts) | exactly **10 effective** releases; one `onFreed` per real release |
| 3. Drain | 4 gate workers serve the lane into the 10 free spots | 10 parked, 10 turned away, lane empty, lot full again |

* `occupied()` returns `Map.copyOf(...)`, a **copy**, so callers cannot bypass `putIfAbsent` ([composition over inheritance: do not leak the part](../../02-composition-over-inheritance/README.md#rules-people-get-wrong))
* the lane is **injected** as a `BlockingQueue<Vehicle>`, so swapping implementations is a one-line change at the wiring site ([SOLID §5, DIP](../../01-solid-principles/README.md#5-d--dependency-inversion-principle-dip))
* the late board registered in the middle of the rush and heard 32 to 42 of the 50 parks (observed); registration did not disturb the loop that was notifying

Honest limits of this design, left for later modules:

* the gate worker tries every waiting car whether or not a spot is free: a real design signals "a spot freed" ([Concurrency 5](../05-classic-concurrency-patterns/README.md))
* listeners run in the caller's thread (see [section 4](#the-cost-model))
* `ticketIds` is an `AtomicLong`: a CAS counter ([Concurrency 3 §1](../03-lock-free-concurrency/README.md#1-atomic-primitives))

---

## Design exercise

> *Paper-based. Think, then write.*

**Task.** The lot adds four requirements:

* **(a)** a *reservation hold*: a spot can be held for a driver for 10 minutes, then it expires
* **(b)** a plate may not be parked twice, so you need `plate → spot` as well as `spot → plate`
* **(c)** a live board that lists every occupied spot once a second while cars come and go
* **(d)** an audit logger and an SMS notifier join the display boards; the SMS call takes about 50 ms

1. **(a)** Name the single `ConcurrentHashMap` method that claims a spot, and say what its return value means. Then write the one-line rule that stops an *expired* hold from freeing a spot already reallocated to someone else.
2. **(b)** Can two `ConcurrentHashMap`s keep `plate → spot` and `spot → plate` in step? Write the invariant, then choose: a lock, one map keyed by something, or deriving one from the other. Say who must take the lock.
3. **(c)** `synchronizedMap` or `ConcurrentHashMap` for the board? Write what the board can show *wrongly* with your choice, and decide whether that is acceptable. What would you change if the board had to show one point in time?
4. **(d)** Which structure holds the notifiers? Which thread runs the 50 ms SMS call, and what does that do to the park path? Write the change that fixes it, and the new failure mode it creates (hint: what is the capacity of the new queue, and what happens when it is full?).
5. Write a one-paragraph ADR: where were you tempted to lock a `ConcurrentHashMap` or call `size()` to decide something, and what did you use instead?

**Why this exercise matters.** In an interview the first design usually uses a concurrent collection. The follow-up is "what happens between these two calls?" and "what if the queue fills?". Being able to name the atomic unit, and the number you chose for the capacity, is the whole skill.

---

## Sources

Recorded for orientation. **None of these links were fetched during this module** (see Verification note).

* Goetz et al., *Java Concurrency in Practice*, as listed under [Authoritative Textbooks](../../../README.md#authoritative-textbooks) in the parent README. Chapter and section numbers are deliberately not cited because I did not open the book.
* The JDK Javadoc for `ConcurrentHashMap`, `ConcurrentMap`, `Collections.synchronizedMap`, `BlockingQueue`, `ArrayBlockingQueue`, `LinkedBlockingQueue`, `CopyOnWriteArrayList` and `ConcurrentSkipListSet`. No URL is given because none is in the parent README. I read the doc comments in the local JDK 17.0.21 `src.zip` and paraphrase them.
* Go `sync.Map` doc comment: read in the local Go 1.24.6 source (`src/sync/map.go`); paraphrased.
* Videos, as listed under Phase 4 "Primary Study Resources" in the [parent README](../../../README.md#phase-4-concurrency-thread-safety--state-synchronization):
  * ☕ Java: [Defog Tech - Java Concurrency & ExecutorService Series](https://www.youtube.com/watch?v=6Oo-9Can3H8) (covers concurrent collections), and [Defog Tech - Java Concurrency & Multithreading playlist](https://www.youtube.com/playlist?list=PLinedj3B30sDEU_g_VaaERb6mPq_T_B9z)
  * ☕ Java: [codeWithAryan - Concurrency & Multithreading Complete LLD Course](https://www.youtube.com/watch?v=Rot2QnaUqBU)
  * 🐹 Go: [Rob Pike - Go Concurrency Patterns](https://www.youtube.com/watch?v=f6kdp27TYZs) (channels as queues)
  * 🐍 Python: [David Beazley - Understanding the Python GIL](https://www.youtube.com/watch?v=Obt-vMVdM8s) (why Python concurrency differs; the parent lists it for the Python track)
  * ⚙️ C++: [Sahil Batra - Multi-Threading & Concurrency in C++](https://www.youtube.com/playlist?list=PL5AvXwmzg5S1DrsLiTH2HLnim0fiKXcQC) (LLD-scoped C++ concurrency; the parent lists it for the C++ track)

---

**Verification note:** Status **🟡 written**. This is a module-only write: no external source was fetched, the literature survey and the memory-less verifier rounds were **not run**.

* **Run:** all six Java examples compile with `-Xlint:all -Werror` (no warnings) on JDK 17.0.21 (macOS arm64, 12 cores) and were each run five times in a row at the end: 30 of 30 runs passed every assertion. The broken-version numbers quoted above are the ranges from those runs. The Go, Python and C++ claims in the collapsibles were each run once: Go 1.24.6 (`LoadOrStore` race, channel `select`, unbuffered send, plain-map crash), Python 3.13.3 (`queue.Queue` limits and exceptions, `dict`/`list` mutation during iteration, the `setdefault` race), and Apple clang 17 (the missing standard names with `-std=c++2b`, and a `shared_mutex` + `try_emplace` claim: 5,000 of 5,000).
* **Checked against source, not fetched docs:** the JDK claims (single mutex in `synchronizedMap`; `putIfAbsent`/`computeIfAbsent`/`merge` overridden under it; `computeIfAbsent` runs its function once; `size()` is "not for program control"; `LinkedBlockingQueue` default capacity; two-lock vs one-lock queues; the `BlockingQueue` happens-before sentence; `CopyOnWriteArrayList` snapshot and read-only iterator; `ConcurrentSkipListSet` log(n), non-constant `size()` and non-atomic bulk operations) were read in the local `src.zip`; the `sync.Map` guidance was read in the local Go source.
* **Not run:** `ConcurrentLinkedQueue`, `ConcurrentSkipListMap` (only the `Set` was run), `PriorityBlockingQueue`, `SynchronousQueue`, `DelayQueue` (named only). The Go and C++ copy-on-write idiom is from memory. A recursion *hang* inside `computeIfAbsent` was not observed (only the exception). GC cost of copy-on-write writes was not measured. No JMH: the throughput and append timings are crude and show shape, not magnitude. The Python free-threaded build was not tested; C++26 was not checked.
* **Parent README, Phase 4 table, for these topics:** no outright error. Two entries are incomplete rather than wrong: **Go `sync.Map`** is presented as the concurrent map, but Go's own doc comment calls it specialised and says most code should use a plain `map` with a `Mutex`/`RWMutex`; **Python `dict` + explicit `Lock`** hides that single `dict` operations are already atomic under the GIL, so the lock is for compound steps. "No std equivalent" for C++ is right (checked through C++23 mode only).
* **Not covered:** `Hashtable`, `ConcurrentHashMap` internals beyond the lock granularity, parallel streams, `ConcurrentHashMap.newKeySet()`.

**Previous module:** [Concurrency 3 — Lock-Free Concurrency](../03-lock-free-concurrency/README.md): the CAS that `ConcurrentHashMap` uses to fill an empty bucket.

**Next module:** [Concurrency 5 — Classic Concurrency Patterns](../05-classic-concurrency-patterns/README.md): producer-consumer, readers-writers and the thread-safe cache, built from these structures.
