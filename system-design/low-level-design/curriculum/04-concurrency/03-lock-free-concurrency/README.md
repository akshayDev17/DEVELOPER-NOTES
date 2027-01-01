# Phase 4 · Concurrency 3: Lock-Free Concurrency

> **Module question:** When can shared state be updated without a lock, and how do you recognise the cases where it cannot?
> **Cross-cutting threads:** Failure modes · Tradeoff ledger
> **Domain spine:** The parking lot: a ticket-id generator, a free-spot pool, a display-sign counter.
> **Language:** Java for every section ([java/](java/)). Short C++, Go and Python notes sit in collapsible blocks; each is backed by a runnable file ([cpp/](cpp/), [go/](go/), [python/](python/)).

This is module 3 of 5 behind **Phase 4** of the [LLD coursework](../../../README.md#phase-4-concurrency-thread-safety--state-synchronization).

* Builds on [01 Thread fundamentals](../01-thread-fundamentals/README.md) (atomicity, visibility) and [02 Synchronization primitives](../02-synchronization-primitives/README.md) (locks). Neither is re-explained here.
* Encapsulation and composition rules come from [OOP](../../00-oop-foundations/README.md); the Strategy/OCP angle from [SOLID](../../01-solid-principles/README.md).

**Runnable code.** Every example separates two kinds of output:

* **asserted**: deterministic for correct code; a wrong result fails the run
* **observed**: marked `<- nondeterministic, not asserted`; races are reported, never required to happen

| Section | Demonstrated in |
| :--- | :--- |
| 1 Atomic primitives | [java/01_atomics](java/01_atomics/Main.java) |
| 2 CAS and the retry loop | [java/02_cas_loop](java/02_cas_loop/Main.java) |
| 3 `LongAdder` | [java/03_long_adder](java/03_long_adder/Main.java) |
| 4 Treiber stack | [java/04_treiber_stack](java/04_treiber_stack/Main.java), rough timings in [Bench.java](java/04_treiber_stack/Bench.java) |
| 5 ABA and `AtomicStampedReference` | [java/05_aba](java/05_aba/Main.java) (forced interleaving, no luck involved) |
| Worked example | [java/06_parking_lot](java/06_parking_lot/Main.java) |
| Python / C++ / Go notes | [python/gil_atomicity.py](python/gil_atomicity.py), [cpp/free_spots.cpp](cpp/free_spots.cpp), [go/free_spots.go](go/free_spots.go), [go/naive_race.go](go/naive_race.go) |

Run any Java example from its folder: `javac -Xlint:all -d out Main.java && java -cp out Main` (JDK 17 used). `Bench` needs both files: `javac -d out Main.java Bench.java && java -cp out Bench`.

---

## Contents

1. [Opening scene](#opening-scene--the-spot-handed-out-twice)
2. [The tools at a glance](#the-tools-at-a-glance)
3. [Atomic primitives](#1-atomic-primitives)
4. [CAS and the retry loop](#2-cas-and-the-retry-loop)
5. [`LongAdder`: the contention-friendly counter](#3-longadder-the-contention-friendly-counter)
6. [A lock-free structure: the Treiber stack](#4-a-lock-free-structure-the-treiber-stack)
7. [The ABA problem and `AtomicStampedReference`](#5-the-aba-problem-and-atomicstampedreference)
8. [Progress guarantees](#6-progress-guarantees)
9. [When NOT to go lock-free](#7-when-not-to-go-lock-free)
10. [Worked example: the parking lot](#worked-example-the-parking-lot-spine)
11. [Design exercise](#design-exercise)
12. [Sources](#sources)

---

## Opening scene — the spot handed out twice

The entry software keeps free spots in a linked stack behind a lock. On busy mornings the lock shows up in a profile, so a developer rewrites `pop()` as a compare-and-set on the head: read the head, read `head.next`, swap. It is short and it passes the load test.

Weeks later, rarely, two cars are sent to spot 3. No exception, no log line. The CAS "succeeded" every time.

What happened: a thread read the head (spot 7) and its `next` (spot 3), and was paused. Meanwhile other threads took 7, took 3 (a car parked there), and put 7 back. The head was 7 again, so the paused thread's CAS passed and installed the **stale** `next`.

> **Failure mode (the module in one line):** assuming a successful CAS proves nothing else changed, when it proves only that **one word holds the value you expected**.

---

## The tools at a glance

| Tool | Reach for it when | Not for |
| :--- | :--- | :--- |
| `AtomicInteger` / `AtomicLong` | one number, and the **returned value** matters (ids, bounded counters) | an invariant over two or more variables |
| `AtomicReference` + immutable value | a small snapshot swapped in one step | big objects rebuilt on every update |
| `LongAdder` | write-heavy statistics read rarely | anything that **decides** from the value |
| CAS loop, Treiber stack | a single-head structure, or a thread that must not block | ordering, arbitrary removal, multi-pointer invariants |
| `AtomicStampedReference` | recycled nodes or ids (ABA-sensitive) | structures that allocate fresh nodes anyway |

**None of these is a default.** Each trades simplicity for a progress guarantee ([section 6](#6-progress-guarantees)); [section 7](#7-when-not-to-go-lock-free) says when the trade is a bad one.

---

## 1. Atomic primitives

**Definition.** A variable whose read-modify-write operations run as **one indivisible step**, with the memory effects of a `volatile` ([01](../01-thread-fundamentals/README.md)).

* JDK package docs: classes that "support lock-free thread-safe programming on **single variables**" (read in the JDK 17 source)
* Types: `AtomicInteger`, `AtomicLong`, `AtomicBoolean`, `AtomicReference<V>`, plus array forms (`AtomicIntegerArray`)
* Core operations: `incrementAndGet`, `getAndAdd`, `compareAndSet`, `updateAndGet`

**Naive: `volatile` is not atomic** ([run](java/01_atomics/Main.java))

```java
static volatile int count;        // every thread sees the latest value ...
count++;                          // ... but ++ is read, add, write: three steps
```

* 8 threads × 500,000 increments, expected 4,000,000
  * `volatile int`: **3,396,404 lost** in the captured run (observed, nondeterministic)
  * `AtomicInteger.incrementAndGet`: **exactly 4,000,000** (asserted)
* Same tool for the ticket-id generator: `AtomicLong.incrementAndGet()` issued 800,000 ids from 8 threads, each exactly once (asserted)

**The non-obvious trigger.** Atomics fit when the **whole invariant lives in one variable** and the update is a pure function of the old value. The moment the rule mentions two variables, an atomic alone is not enough.

### Rules people get wrong

* **Two atomic calls are not one atomic action (check-then-act)**
  * `if (free.get() > 0) free.decrementAndGet()`: capacity 4, 12 threads, 300 rounds
  * oversold in **7 of 300 rounds**, `free` reached **-2** (observed)
  * fix: a CAS loop that checks the bound on the value it swaps from (`tryAcquire`, [section 2](#2-cas-and-the-retry-loop))
* **Two atomics for one invariant give torn reads**
  * `free` and `occupied` updated separately: a reader between the writes sees `free + occupied != capacity`
  * observed on 287,303 to 1,856,336 of 2,000,000 reads across three runs
  * fix: **one** `AtomicReference` to an immutable `record Counts(free, occupied)`; the pair changes in a single CAS (2,000,000 reads, every one consistent, asserted)
* **`AtomicReference<T>` protects the reference, not the object**
  * keep `T` immutable (a record); mutating a field of the held object is a plain race
* Do not leak the atomic
  * a getter returning the `AtomicInteger` lets callers bypass the bound check
  * same rule as [composition over inheritance, "do not leak the part"](../../02-composition-over-inheritance/README.md#rules-people-get-wrong); the bound lives in **one** method ([OOP §1](../../00-oop-foundations/README.md#1-abstraction-and-encapsulation))

<details>
<summary><b>Python:</b> the GIL changes the question, not the answer</summary>

Run: [python/gil_atomicity.py](python/gil_atomicity.py) (CPython 3.13.3, GIL enabled).

* `counter += 1` is **four bytecodes**: `LOAD_GLOBAL → LOAD_CONST → BINARY_OP → STORE_GLOBAL` (printed with `dis`, so not a single step)
  * yet 8 threads × 500,000 came out **exactly 4,000,000** here, even with `sys.setswitchinterval(1e-6)`
  * **do not read that as a guarantee**: it is an interpreter detail (my understanding, not verified here: CPython only offers a thread switch at certain instructions such as calls and backward jumps)
* **Check-then-act still breaks.** With any function call between the check and the act, 12 threads oversold a 4-spot lot in **16 of 300 rounds** (observed). A `Lock` around check and act: exactly 4 granted in all 300 (asserted)
* Single operations are atomic under the GIL: `list.append`, `dict[k] = v`, `next(itertools.count())` (asserted, CPython behaviour)
* The standard library has **no atomic integer and no CAS**: searching `dir(threading)` finds nothing
* **Verdict on "GIL makes this largely moot":** lock-free algorithms are indeed not a Python tool, but races are **not** moot. The fix is a `Lock`. Python 3.13 also ships an optional free-threaded build without a GIL; it is not installed here and was **not run**

</details>

> **Tradeoff (the ledger entry):** Atomics cost you the ability to protect anything bigger than one variable; accepted for counters and ids where one word is the whole invariant, because they need no lock and cannot deadlock.

---

## 2. CAS and the retry loop

**Definition.** `compareAndSet(expected, new)` writes `new` **only if** the current value is still `expected`, and tells you whether it did, as one atomic step.

```mermaid
flowchart LR
    R["read current"] --> C["compute next from current (pure)"]
    C --> X{"CAS(current, next)"}
    X -- "success" --> D["done"]
    X -- "fail: someone else changed it" --> R
```

**Naive:** `get()`, compute, `set()`. Nothing stops another thread writing in between, so its update is silently overwritten.

**Fix:** the loop above. A bounded decrement is the parking-lot case:

```java
boolean tryAcquire() {
    while (true) {
        int current = free.get();
        if (current == 0) return false;                       // check on the value we swap from
        if (free.compareAndSet(current, current - 1)) return true;
    }
}
```

* Hand-written increment loop, 8 threads × 200,000: all 1,600,000 applied (asserted)
  * **4,641,291 failed CAS attempts** in the captured run (observed): under contention most attempts are wasted work
  * with 1 thread: 0 failures

### Rules people get wrong

* **The update function must be pure: it can run more than once**
  * `updateAndGet`'s function is re-applied when the CAS fails (the JDK javadoc says "side-effect-free")
  * forced deterministically in [the example](java/02_cas_loop/Main.java): the function ran **twice** while the update applied once, so a "print receipt" inside would print twice
* **`compareAndSet` on references compares identity (`==`), not `equals`**
  * `ref.compareAndSet(new String("LOT-A"), ...)` fails although the strings are equal (asserted)
  * boxed `Integer`: `CAS(100, 101)` succeeded and `CAS(1000, 1001)` failed on this JDK (observed; the language only promises the cache for -128..127)
  * "passes with small test numbers, fails in production" is this bug; use `AtomicInteger` for ints
* **Read the shared state once per iteration and derive everything from that read**
  * reading a second thing separately is how ABA gets in ([section 5](#5-the-aba-problem-and-atomicstampedreference))
* Keep the loop body tiny: no I/O, no locks, no allocation you cannot afford to repeat
* Prefer `updateAndGet` / `accumulateAndGet` when you do not need a success flag; hand-write the loop when you must decide (the bound above)

<details>
<summary><b>C++:</b> same loop, but you choose the memory order</summary>

Run: [cpp/free_spots.cpp](cpp/free_spots.cpp) (`g++ -std=c++17 -O2 -Wall -Wextra -pthread`, Apple clang on arm64; no warnings).

```cpp
int current = free_spots.load(std::memory_order_relaxed);
while (true) {
    if (current == 0) return false;
    if (free_spots.compare_exchange_weak(current, current - 1,
            std::memory_order_acq_rel, std::memory_order_relaxed)) return true;
}   // on failure, compare_exchange_* writes the fresh value into `current`
```

* `compare_exchange_weak` may fail **spuriously**: fine inside a loop, cheaper on some CPUs. `_strong` does not, for use outside loops
* Memory orders (Java atomics behave like the default `seq_cst`; Java 9+ `VarHandle` also offers acquire/release modes)

| Order | Use |
| :--- | :--- |
| `relaxed` | a pure counter: atomicity only (`fetch_add` for ticket ids) |
| `release` store / `acquire` load | publish plain data through a flag (reader saw `payload == 42`, asserted) |
| `seq_cst` (default) | when unsure; costs more on weakly-ordered CPUs |

* Checked: 8 × 200,000 `fetch_add(relaxed)` exact; `tryAcquire` granted exactly 4 in 300 rounds
* Observed here: `atomic<int>` always lock-free; an 8-byte index+tag and a 16-byte pointer+tag struct both reported `is_lock_free() == 1`. **That is machine-specific**: a large `atomic<T>` may silently use a lock elsewhere
* I tried ThreadSanitizer on this file; the TSan binary crashed at startup on this macOS (exit 139), so it was **not** verified under TSan

</details>

> **Tradeoff (the ledger entry):** A CAS loop costs wasted retries under contention and forbids side effects in the loop body; accepted for single-word updates where a failed attempt is cheap to redo, because no thread can ever block another.

---

## 3. `LongAdder`: the contention-friendly counter

**Definition.** A counter split across several **cells**. Threads that collide on one cell spread to others; `sum()` adds them up.

* JDK source: cells are padded (`@Contended`) so they do not share a cache line, which costs memory
* `AtomicLong` is one hot word that every thread fights over; `LongAdder` is many cold ones

**Observed, not a benchmark** ([run](java/03_long_adder/Main.java); 1M increments per thread, ms elapsed, 12 cores, ranges over three runs, no JMH):

| Threads | `synchronized` | `AtomicLong` | `LongAdder` |
| :-: | :-: | :-: | :-: |
| 1 | 2.3 to 2.6 | 1.9 to 2.0 | 4.2 to 4.8 |
| 2 | 44 to 48 | 18 to 26 | 4.4 to 4.8 |
| 4 | 170 to 252 | 73 to 86 | 4.8 |
| 8 | 335 to 381 | 237 to 392 | 6.1 to 7.3 |

* Every counter ended **exact** (asserted); the speed is only observed
* With 1 thread `LongAdder` was **not** faster; at 8 threads it was tens of times faster than `AtomicLong` here (6 to 7 ms against 237 to 392 ms)
* `AtomicLong` was not clearly better than a plain `synchronized` counter at 8 threads

**The non-obvious trigger: both must hold**

* many threads **write** heavily, and
* the value is read rarely and only for reporting

### Rules people get wrong

* **`sum()` is not an atomic snapshot**
  * the javadoc says concurrent updates "might not be incorporated"
  * fine for a dashboard, wrong as the input to a decision
* **There is no `compareAndSet`, so there is no bounded `tryAcquire`**
  * the free-spot count must stay an `AtomicInteger` CAS loop (or, better, not a counter at all: [worked example](#worked-example-the-parking-lot-spine))
* **Id generators keep `AtomicLong`:** the returned unique value is the point; `LongAdder.increment()` returns nothing
* Not a drop-in for every `AtomicLong`: it costs memory and has no gain without contention
* Parking lot: `TicketIds` is an `AtomicLong`; the display sign's `occupied` gauge is a `LongAdder` (advisory only)

> **Tradeoff (the ledger entry):** `LongAdder` costs memory and an inexact read; accepted for statistics under heavy write contention, because the hot word disappears.

---

## 4. A lock-free structure: the Treiber stack

**Definition.** A LIFO stack: a singly linked list whose **head** is an `AtomicReference`. Push and pop are each one CAS on the head (R. K. Treiber, 1986).

```java
void push(T v) { while (true) { Node<T> h = head.get(); if (head.compareAndSet(h, new Node<>(v, h))) return; } }
T pop()        { while (true) { Node<T> h = head.get(); if (h == null) return null;
                                if (head.compareAndSet(h, h.next)) return h.value; } }
```

* Parking lot: the **free-spot pool**. `acquire` is `pop`, `release` is `push`, an empty pool means the lot is full

**Naive:** `node.next = head.get(); head.set(node)`. Two pushers read the same head; the second `set` drops the first node.

* 8 threads × 100,000 pushes: **640,141 of 800,000 values lost** in the captured run (observed)

**Verified under stress** ([run](java/04_treiber_stack/Main.java), asserted):

* 8 concurrent pushers × 100,000: all 800,000 values present, each exactly once
* 4 pushers + 4 poppers at the same time: 400,000 values, each popped exactly once, stack empty at the end
* every wait loop has a deadline and every join has a timeout, so a bug fails the run instead of hanging it

### Rules people get wrong

* **`pop() == null` means "empty at that instant", not "finished"**
  * a popper that spins until all items arrive needs a termination condition (here: a counter and a deadline)
  * 105,267 to 271,553 pops hit an empty stack while waiting (observed)
* **Only operations that touch the head are one CAS**
  * `size()`, `contains`, removing spot 42 from the middle must look at several pointers: one CAS on the head cannot protect that
  * the JDK's `ConcurrentLinkedQueue` does support interior removal, with a much more intricate algorithm: that is the "complexity" cost
* **It is LIFO and has no fairness**
  * the lot hands out the **last freed** spot, not the nearest one
  * a "nearest spot" `SlotAllocationStrategy` ([SOLID, OCP](../../01-solid-principles/README.md#2-o--openclosed-principle-ocp)) needs ordering: an ordered concurrent structure ([04](../04-concurrent-data-structures/README.md)) or a lock
* Do not hand-roll this in production: the JDK ships `ConcurrentLinkedDeque` (documented in its source as a lock-free deque)
* Fresh node per push is what makes it safe: [section 5](#5-the-aba-problem-and-atomicstampedreference)

**Is it faster than a lock?** [Bench.java](java/04_treiber_stack/Bench.java), push+pop pairs, 500,000 per thread, ms, three runs, rough:

| Threads | Treiber | `synchronized` `ArrayDeque` | `ConcurrentLinkedDeque` |
| :-: | :-: | :-: | :-: |
| 1 | 4.3 to 8.1 | 3.3 to 5.5 | 9.6 to 10.9 |
| 4 | 209 to 333 | 133 to 171 | 288 to 516 |
| 8 | 1155 to 1402 | 171 to 535 | 1278 to 1370 |

* **On this machine the lock won at 4 and 8 threads.** One hot head means every operation fights for the same cache line, and a failed CAS repeats its allocation (cause not profiled)
* This is one laptop, one workload; it is evidence to **measure before choosing**, not a ranking

<details>
<summary><b>Go:</b> same structure, <code>sync/atomic</code> typed values, and the race detector</summary>

Run: [go/free_spots.go](go/free_spots.go) and [go/naive_race.go](go/naive_race.go) (go 1.24, `gofmt` and `go vet` clean).

* Typed atomics (Go 1.19+): `atomic.Int64`, `atomic.Pointer[T]`; the older `atomic.CompareAndSwapInt64(&x, ...)` functions still exist
* The same four checks as Java: ticket ids unique (800,000), bounded `CompareAndSwap` loop exact (4 granted in 300 rounds), an immutable `Counts` snapshot behind `atomic.Pointer`, and a Treiber stack of spots with a fresh node per push (no spot held twice, pool ends with all 8)
* `go run -race free_spots.go`: **clean**
* `naive_race.go` (a plain `int` incremented by 8 goroutines):
  * printed **204,310** and **731,636** of 800,000 in two runs (observed)
  * `go run -race` reported "WARNING: DATA RACE" (`Found 2 data race(s)`, exit status 66)
* Garbage collector, so the ABA story is the same as Java's: fresh nodes are safe
* Idiom: reach for a mutex or a channel first; atomics are for counters, flags and swap-a-snapshot (`atomic.Pointer`)

</details>

> **Tradeoff (the ledger entry):** A hand-rolled lock-free structure costs complexity, a restricted API (head-only operations) and no fairness; accepted only where a lock is measured to hurt or a thread must never block, because the JDK structure is almost always the better answer.

---

## 5. The ABA problem and `AtomicStampedReference`

**Definition.** A thread reads **A**, others change the value to **B** and back to **A**, and its CAS succeeds because the value is A again, while something it **derived** from the old state (here `head.next`) is stale.

```mermaid
sequenceDiagram
    participant A as Thread A pops
    participant H as head of the pool
    participant B as Thread B
    A->>H: read head = spot7 and next = spot3
    Note over A: descheduled before its CAS
    B->>H: pop spot7, then pop spot3
    Note over B: car Y parks in spot 3
    B->>H: push spot7 back
    A->>H: CAS spot7 to spot3 succeeds
    Note over H: head is spot3 and car Y is parked in it
```

**Shown deterministically** ([run](java/05_aba/Main.java)): latches freeze thread A between its read and its CAS, so the interleaving is scripted, not hoped for. Pool is `7, 3, 5` (top first).

| Variant | A's CAS | A got | Pool offers afterwards |
| :--- | :--- | :--- | :--- |
| 1. recycled spot objects, plain `AtomicReference` | **succeeds** (1 attempt) | spot 7 | **spot 3 (occupied by car Y)**, spot 5 |
| 2. same objects, `AtomicStampedReference` | fails on the stamp, retries (2 attempts) | spot 7 | spot 5 |
| 3. fresh wrapper node per push | fails on identity, retries (2 attempts) | spot 7 | spot 5 |
| 4. counter 5 → 4 → 5 under A's feet | succeeds | n/a | answer (4) still correct |

* Output identical across five consecutive runs; every row is asserted

**The fix.** `AtomicStampedReference<V>` holds a reference **and** an `int` stamp; `compareAndSet(expectedRef, newRef, expectedStamp, newStamp)` needs both to match. **Bump the stamp on every successful change** (push and pop).

### The non-obvious trigger: when ABA matters

* **Harmless** when the new value is computed from the expected value alone (a counter, variant 4)
* **Harmful** when the CAS decision relies on something else you read earlier (`head.next`) **and** nodes or ids are **recycled**
* **"Java has a GC, so no ABA" is half true**
  * the JDK's own `ConcurrentLinkedQueue` source says that in garbage-collected systems there is no ABA "due to recycled nodes", so counted pointers are unnecessary
  * but the GC only prevents **address reuse**; an object pool, intrusive nodes (the spot **is** the node), or enum/int states can still be re-pushed or re-entered

### Rules people get wrong

* **Do not test ABA with a stress run:** it can pass for years. Script the interleaving (latches), as above
* The stamp must change on **every** successful update, not only on pop
* `AtomicStampedReference` allocates a new internal pair on each change (JDK source): it costs garbage; prefer fresh nodes when you control allocation
* `AtomicMarkableReference` (reference + boolean) is a different tool (logical deletion), not an ABA fix
* The stamp is an `int`: it wraps after 2^32 updates, so ABA is possible again **in theory**; a stale thread would have to sleep through about four billion updates

<details>
<summary><b>C++:</b> ABA is easier to hit, and freeing nodes is a second problem</summary>

* No GC: `delete` on a popped node can return memory that `new` reuses at the **same address**, so address-reuse ABA is real
* Worse: while thread A reads `old->next`, thread B may already have `delete`d `old`. That is a **use-after-free**, and a stamp does not fix it
  * you need **safe memory reclamation**: hazard pointers, epoch-based reclamation, or reference counting (all from general knowledge here; not run)
* Stamp-by-hand: pack index + tag into one atomic ([cpp/free_spots.cpp](cpp/free_spots.cpp) checks that an 8-byte `{index, tag}` and a 16-byte `{pointer, tag}` are lock-free **on this machine**)
* **Sanity check on the parent README's "C++ maps ~1:1 onto every Java bullet":** true for the *API* (`std::atomic`, `compare_exchange`, `fetch_add`, which I ran). **False for lock-free structures**: they need reclamation, which Java gets from the GC, and C++ has no standard `LongAdder` (none that I know of)

</details>

> **Tradeoff (the ledger entry):** Stamps cost an extra field, an allocation per update and a wrap-around argument; accepted only where nodes or ids are recycled, because the alternative is a bug that survives every stress test.

---

## 6. Progress guarantees

"Lock-free" is a **precise term** about who is allowed to get stuck, not a synonym for "fast" or "no waiting".

| Guarantee | The promise | One stalled thread... | Seen in this module |
| :--- | :--- | :--- | :--- |
| **Blocking** | none: lock holders can stall everyone | blocks all | `synchronized` counter in [03](java/03_long_adder/Main.java) |
| **Obstruction-free** | a thread running **alone** finishes in bounded steps | can livelock with another thread | (none; mostly a theory stepping stone) |
| **Lock-free** | **some** thread always makes progress | cannot block the others | CAS loops, the Treiber stack; `ConcurrentLinkedQueue` is described in its source as "non-blocking" |
| **Wait-free** | **every** thread finishes in a bounded number of its own steps | no thread waits | `AtomicInteger.get()` (one volatile read) |

* Strength: wait-free ⊂ lock-free ⊂ obstruction-free
* **A lock-free thread can still starve:** one thread can lose its CAS indefinitely while others win. Section 2 measured 4.6 million failed attempts against 1.6 million successes
* **What lock-free actually buys: robustness to a stalled thread**
  * with a lock, a thread paused (preempted, GC) while holding it stops everyone
  * with CAS, a paused thread holds nothing; the others carry on
  * it is **not** a throughput promise; the benchmarks above say otherwise
* `incrementAndGet`: the JDK 17 source writes `getAndAddInt` as a **CAS loop** (so lock-free by the code). I believe HotSpot can compile it to one hardware instruction on some CPUs (wait-free there); that part I did not verify

> **Tradeoff (the ledger entry):** A stronger guarantee costs a harder algorithm; accepted when a stalled or high-priority thread must not be blocked, and not otherwise.

---

## 7. When NOT to go lock-free

```mermaid
flowchart TD
    Q1{"Measured: is the lock the bottleneck, or must a thread never block?"}
    Q1 -- "no" --> L["Use the lock, module 02"]
    Q1 -- "yes" --> Q2{"Is the invariant ONE variable or one immutable reference?"}
    Q2 -- "no" --> L
    Q2 -- "yes" --> Q3{"Does the JDK already ship it?"}
    Q3 -- "yes" --> J["Use it: AtomicLong, LongAdder, ConcurrentLinkedDeque"]
    Q3 -- "no" --> Q4{"Is the update pure and safe to retry?"}
    Q4 -- "no" --> L
    Q4 -- "yes" --> H["Hand-roll a CAS loop and add a forced-interleaving test"]
```

| Situation | Choose | Why |
| :--- | :--- | :--- |
| Invariant spans two or more variables (spot + ticket + wallet) | a lock, or one immutable snapshot in one `AtomicReference` | one CAS protects one word |
| The update does I/O or has side effects | a lock | the loop can repeat the effect |
| You need order or fairness (nearest spot, FIFO queue of waiting cars) | an ordered structure ([04](../04-concurrent-data-structures/README.md)) or a lock | a head-only CAS gives LIFO and no fairness |
| A caller must **wait** for a free spot | `Semaphore` / `BlockingQueue` ([02](../02-synchronization-primitives/README.md), [04](../04-concurrent-data-structures/README.md)) | lock-free structures answer "empty"; they never wait |
| The JDK already has the structure | use it | hand-rolled lock-free code is the hardest to write, review and debug |
| Low contention, short critical section | `synchronized` | the uncontended lock cost is tiny (1 thread: 3.3 to 5.5 ms vs 4.3 to 8.1 ms for 500k push+pop pairs) |
| One hot word under heavy contention, decision-making | **measure** | the lock beat the Treiber stack at 4 and 8 threads here |

**The non-obvious trigger, restated:** lock-free pays when state is **one word**, updates are **short and pure**, and you need either **no blocking** or a measured win. Missing any one of the three, use a lock.

> **Tradeoff (the ledger entry):** Going lock-free spends readability, reviewability and easy extension (every new requirement re-opens the proof); accepted only for the few hot, single-word spots where measurement or a no-blocking rule demands it.

---

## Worked example: the parking lot spine

[java/06_parking_lot](java/06_parking_lot/Main.java): 16 threads, 8 spots, 50,000 arrivals each (800,000 total).

| Piece | Tool | Why |
| :--- | :--- | :--- |
| `TicketIds` | `AtomicLong` | the **returned** value is the id |
| `SpotPool` | Treiber stack, fresh node per release | the allocation **decision**: empty means the lot is full |
| `LotStats.occupied` (sign) | `LongAdder` | advisory; never gates anything |

```java
Optional<Ticket> park() {
    int spot = pool.acquire();                           // one CAS loop: THE decision
    if (spot < 0) { stats.rejected.increment(); return Optional.empty(); }
    stats.entered.increment(); stats.occupied.increment();
    return Optional.of(new Ticket(ids.next(), spot));
}
```

**Asserted:** no spot ever held by two cars, all ticket ids unique, entered + rejected == arrivals, the sign reads 0 at rest, the pool ends with exactly the 8 spots, once each.
**Observed:** in the captured run 220,186 arrivals were admitted and 579,814 found the lot full (the split changes each run).

Design decisions worth defending:

* **There is no separate "free spots" counter.**
  * a counter plus a stack are two lock-free objects that cannot be updated together; they would drift apart
  * the pool is the single source of truth
* **`park()` as a whole is not atomic**
  * the sign can lag the pool by an instant: fine for a sign, not for billing
  * anything that must be all-or-nothing (spot + wallet debit) needs a lock
* **What was given up:** nearest-spot ordering (LIFO instead) and removing an out-of-service spot from the pool

---

## Design exercise

> *Paper-based. Think, then write.*

**Task.** The lot gets four new requirements:

* **(a)** the entry sign shows free spots **per floor**, updated by 40 gates and read by a dashboard every 5 seconds
* **(b)** "reserve the nearest free spot on level 2 **and** debit the driver's wallet": both or neither
* **(c)** monthly passes are capped at 500: `issuePass()` must never issue the 501st
* **(d)** staff can take spot 42 out of service at any moment while cars are entering

1. For each, choose a **lock**, an **atomic/CAS loop**, `LongAdder`, or **something else**. Name the one-phrase trigger that decided it (one word or many? does it decide from the value? ordering? side effects?).
2. For (a): `LongAdder` or `AtomicInteger` per floor? What stale value can the sign show, and is it acceptable?
3. For (c): write the loop in three lines of words (read, check, CAS). What exactly would `LongAdder` break?
4. For (d): why can a Treiber stack not remove from the **middle** with one CAS on the head? Name two ways out and the guarantee or simplicity each gives up.
5. Write a one-paragraph ADR for the spot pool: Treiber stack, `ConcurrentLinkedDeque` or `synchronized ArrayDeque`? Run [Bench.java](java/04_treiber_stack/Bench.java) on your machine and cite your own numbers.

**Why this exercise matters.** In an interview, "I'd make it lock-free" without saying **which single word it protects and what it gives up** is a red flag. The strong answer names the trigger, names the simpler lock-based alternative, and says how it would be measured.

---

## Sources

Recorded for orientation. **URLs were not fetched during this rewrite** (see Verification note). Links are reused from the [parent README](../../../README.md#phase-4-concurrency-thread-safety--state-synchronization); none were added.

* 📺 [Fedor Pikus, C++ atomics, from basic to advanced (CppCon)](https://www.youtube.com/watch?v=ZQFzMfHIxng): the parent marks it as directly covering the lock-free / CAS bullet
* 📺 [Defog Tech, Java Concurrency & ExecutorService series](https://www.youtube.com/watch?v=6Oo-9Can3H8): atomics and concurrent collections
* 📺 [codeWithAryan, Concurrency & Multithreading Complete LLD Course](https://www.youtube.com/watch?v=Rot2QnaUqBU)
* 📺 [Sahil Batra, Multi-Threading & Concurrency in C++ (Interview Prep)](https://www.youtube.com/playlist?list=PL5AvXwmzg5S1DrsLiTH2HLnim0fiKXcQC)
* 📺 [Anthony Williams, An Introduction to Multithreading in C++20 (CppCon)](https://www.youtube.com/watch?v=A7sVFJLJM-A)
* 📺 [David Beazley, Understanding the Python GIL](https://www.youtube.com/watch?v=Obt-vMVdM8s): watch before the Python note above
* 📺 [Hitesh Choudhary, Race Condition in Golang](https://www.youtube.com/watch?v=4TCNUa-5wmI): the `-race` detector
* 📺 [Rob Pike, Go Concurrency Patterns (Google I/O 2012)](https://www.youtube.com/watch?v=f6kdp27TYZs)
* **JDK 17 source (`src.zip`), read locally:** `AtomicInteger.updateAndGet`, `Unsafe.getAndAddInt`, `AtomicStampedReference`, `LongAdder`/`Striped64`, `ConcurrentLinkedQueue`/`ConcurrentLinkedDeque` comments, `java.util.concurrent.atomic` package docs
* Goetz et al., *Java Concurrency in Practice*: the chapter on atomic variables and nonblocking synchronization (no URL recorded)
* Herlihy and Shavit, *The Art of Multiprocessor Programming*: progress conditions (lock-free, wait-free, obstruction-free), ABA (no URL recorded)
* Treiber, "Systems Programming: Coping with Parallelism" (IBM Research Report RJ 5118, 1986): the stack (no URL recorded)
* Michael and Scott, "Simple, Fast, and Practical Non-Blocking and Blocking Concurrent Queue Algorithms": cited by the JDK `ConcurrentLinkedQueue` source (no URL recorded)
* cppreference `std::atomic` / `std::memory_order`, the Go memory model, and the CPython `dis` docs: consulted from memory only (no URL recorded)

---

**Verification note:** Status **🟡 written**. Module-only write-up: no source URL was fetched and no memory-less verifier rounds were run.

* **Run, with results**
  * all six Java examples: `javac -Xlint:all` (JDK 17) gave no warnings; every asserted check passed
  * the ABA example printed identical output on five consecutive runs
  * the stress examples ran several times with no failure and no hang (observed numbers vary per run and are marked as such)
  * `python3 gil_atomicity.py` (CPython 3.13.3); `g++ -std=c++17 -O2 -Wall -Wextra -pthread free_spots.cpp` (Apple clang); `go run free_spots.go`; `go run -race free_spots.go` (clean); `go run -race naive_race.go` (race reported); `gofmt`; `go vet`
* **Not run or not verified**
  * ThreadSanitizer on the C++ file (the binary crashed at startup on this macOS)
  * Python's free-threaded build (not installed)
  * whether HotSpot compiles `getAndAddInt` to a single instruction
  * why the lock beat the Treiber stack in `Bench` (not profiled); all timings are single-laptop observations without JMH
  * the C++ memory-reclamation schemes and the Go memory model rest on general knowledge
* **Findings about the parent README's description of this topic**
  * "C++ maps ~1:1 onto every bullet" holds for the atomics API but not for lock-free structures: C++ also needs safe memory reclamation and is more exposed to ABA ([section 5](#5-the-aba-problem-and-atomicstampedreference))
  * the Resources note that C++ "has a real memory model, so it covers visibility/ordering *better* than Java does" is overstated: Java has a formal memory model too (plus `VarHandle` acquire/release modes since Java 9); C++ exposes weaker orderings directly
  * "GIL makes this largely moot" is right that CAS is absent, but misleading if read as "no races": check-then-act oversold in 16 of 300 Python rounds
  * the Lock-Free bullet omits `LongAdder`, ABA and progress guarantees; this module adds them
  * nit: the Go row names `atomic.CompareAndSwap*` functions; the typed `atomic.Int64` / `atomic.Pointer[T]` (Go 1.19+) are the current form

**Previous module:** [Concurrency 2: Synchronization Primitives](../02-synchronization-primitives/README.md)
**Next module:** [Concurrency 4: Concurrent Data Structures](../04-concurrent-data-structures/README.md)
