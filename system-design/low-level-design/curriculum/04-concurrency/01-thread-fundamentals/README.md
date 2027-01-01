# Concurrency 1 · Thread Fundamentals

> **Module question:** When two threads touch the same state, what can go wrong, how do you recognise each hazard before it ships, and what is the smallest fix?
> **Cross-cutting threads:** Failure modes · Tradeoff ledger
> **Domain spine:** The parking lot, now with two gates, an entrance display and valets who move cars between floors. The recurring scene: two gates racing for the last spot.
> **Language:** Java ([java/](java/)). Short Python, Go and C++ files back the cross-language notes.

This is the first module behind **Phase 4** of the [LLD coursework](../../../README.md#phase-4-concurrency-thread-safety--state-synchronization). It **names the hazards**. The tools that fix them come next: locks in [Concurrency 2](../02-synchronization-primitives/README.md), atomics in [Concurrency 3](../03-lock-free-concurrency/README.md), concurrent collections in [Concurrency 4](../04-concurrent-data-structures/README.md).

It builds on [OOP](../../00-oop-foundations/README.md) (a class guards its own invariants, [§1](../../00-oop-foundations/README.md#1-abstraction-and-encapsulation)) and [SOLID](../../01-solid-principles/README.md) (same parking-lot spine).

**Runnable code.** Each example has a `Main`. Run from its folder: `javac -Xlint:all -d out Main.java && java -cp out Main`

| Section | Demonstrated in |
| :--- | :--- |
| 1a Read-modify-write | [java/01_lost_update](java/01_lost_update/Main.java), [python/lost_update.py](python/lost_update.py), [go/race_demo.go](go/race_demo.go), [cpp/data_race.cpp](cpp/data_race.cpp) |
| 1b Check-then-act | [java/02_check_then_act](java/02_check_then_act/Main.java), [python/parking_lot_race.py](python/parking_lot_race.py) |
| 3 Visibility | [java/03_visibility](java/03_visibility/Main.java) |
| 4 Deadlock | [java/04_deadlock](java/04_deadlock/Main.java) |
| 5 Livelock, 6 Starvation | [java/05_liveness](java/05_liveness/Main.java) |
| Worked example | [java/06_parking_lot](java/06_parking_lot/Main.java) |
| Design exercise | [java/07_exercise](java/07_exercise/Buggy.java) |

**How the demos treat races.** A race is nondeterministic, so no demo asserts that one *happens*.

* **Reported:** a bug is run many times and the observed numbers are printed (and the demo says so when it did *not* reproduce).
* **Staged:** a latch forces one bad interleaving, which proves the code *admits* it. That is deterministic, so it is asserted.
* **Asserted:** only the fixed version, because its guarantee holds for every interleaving.

---

## Contents

1. [Opening scene](#opening-scene--two-gates-one-spot)
2. [The six hazards at a glance](#the-six-hazards-at-a-glance)
3. [Race conditions](#1-race-conditions): [1a read-modify-write](#1a-read-modify-write-the-lost-update), [1b check-then-act](#1b-check-then-act-the-last-spot)
4. [Critical sections and atomicity](#2-critical-sections-and-atomicity)
5. [Visibility and happens-before](#3-visibility-and-happens-before)
6. [Deadlock](#4-deadlock)
7. [Livelock](#5-livelock)
8. [Starvation](#6-starvation)
9. [Choosing a fix](#choosing-a-fix)
10. [Worked example: the parking lot](#worked-example-the-parking-lot-spine)
11. [Design exercise](#design-exercise)
12. [Notes: threads, Runnable, Callable, ExecutorService](#notes-threads-runnable-callable-executorservice)
13. [Sources](#sources)

---

## Opening scene — two gates, one spot

The entrance board says `1 free`. Gate A and gate B each ask the lot for a spot at the same instant. Both see the spot as free, both print a ticket for spot 0. Two cars arrive at one spot.

Nothing throws and nothing logs. Every unit test passes, because a unit test parks one car at a time. We measured how often it happens: two gates racing for one spot, 50,000 times, double-booked it **1 to 6 times** per run (7 runs). A test suite never sees that.

> **Failure mode (the module in one line):** code that is correct for one thread at a time and wrong for some interleavings, with no error, no stack trace, and a failure rate too low for tests to catch.

---

## The six hazards at a glance

```mermaid
flowchart TD
    C["<b>Shared mutable state</b><br/>touched by 2+ threads"] --> S["<b>Safety</b><br/>something bad happens"]
    C --> L["<b>Liveness</b><br/>something good never happens"]
    S --> R["<b>Race condition</b><br/>result depends on timing"]
    S --> V["<b>Visibility</b><br/>a write is never seen"]
    L --> D["<b>Deadlock</b><br/>all waiting"]
    L --> LL["<b>Livelock</b><br/>all busy, no progress"]
    L --> ST["<b>Starvation</b><br/>one thread never served"]
    R --> R1["1a read-modify-write"]
    R --> R2["1b check-then-act"]
```

| § | Hazard | The non-obvious trigger | Fix family | Taught in |
| :-: | :--- | :--- | :--- | :--- |
| 1a | Lost update | `count++`, `total += fee`: it is **three steps**, not one | make the step indivisible | here; atomics in [Concurrency 3](../03-lock-free-concurrency/README.md) |
| 1b | Check-then-act | `if (!map.containsKey(k)) map.put(k, v)` on a **thread-safe** map | one critical section, or one atomic call | here; [Concurrency 4](../04-concurrent-data-structures/README.md) |
| 2 | Broken invariant | an invariant that spans **two fields** | one lock per invariant | here; [Concurrency 2](../02-synchronization-primitives/README.md) |
| 3 | Invisible write | `while (!done) { }` on a plain field | `volatile`, a lock, `join` | here |
| 4 | Deadlock | `move(a, b)` and `move(b, a)`: **argument order is lock order** | one global lock order | here |
| 5 | Livelock | "release and retry at once" on both sides | break the symmetry | here |
| 6 | Starvation | strict priority; a pool task waiting on its own pool | aging; separate pools | here |

**The model behind all six: a program is correct only if it is correct under every interleaving of its threads.** You cannot test your way there; you design the interleavings out.

---

## 1. Race conditions

**Definition.** A **race condition** is a bug where the result depends on the relative timing of threads. Two shapes cover almost everything: **read-modify-write** and **check-then-act**. Both assume a multi-step operation is one step.

Do not confuse it with a **data race**:

| | Data race | Race condition |
| :--- | :--- | :--- |
| Meaning | two threads access one variable, at least one writes, nothing orders them (no happens-before, [§3](#3-visibility-and-happens-before)) | the outcome depends on interleaving |
| Level | memory | logic |
| Example | a plain `int count` incremented by two threads | `containsKey` then `put` on a `ConcurrentHashMap` |

**Removing every data race does not remove every race condition.** The `ConcurrentHashMap` case in [1b](#1b-check-then-act-the-last-spot) has no data race and still double-books.

### 1a. Read-modify-write: the lost update

**Definition.** The new value is computed from the old one: read, compute, write. If another thread writes in between, its update is overwritten.

```mermaid
sequenceDiagram
    participant A as Thread A
    participant M as count in memory
    participant B as Thread B
    A->>M: read 5
    B->>M: read 5
    A->>M: write 6
    B->>M: write 6
    Note over M: two increments, count rose by 1
```

**Trigger (non-obvious).** Any `x++`, `x += y`, `total = total + fee`, `free = free - 1` on a field two threads reach. `javap -c` on `count++` shows a `getfield`, an `iadd` and a `putfield`: a read, an add and a write as separate instructions.

**Naive** ([01_lost_update](java/01_lost_update/Main.java)):

```java
final class UnsafeCounter implements Counter {
    private int count;
    public void increment() { count++; }      // getfield, iconst_1, iadd, putfield
    public int get() { return count; }
}
```

* 4 threads × 250,000 increments, expected 1,000,000
* observed over 5 invocations of 10 runs each
  * plain `int`: lost updates in **50 of 50** runs; between 260,290 and 800,797 of the 1,000,000 survived
  * `volatile int`: lost updates in **50 of 50** runs; between 251,481 and 394,953 survived
  * an earlier batch of 50 plain-`int` runs had **one exact run**: a passing run is luck

**Fix.** Make the whole read-modify-write one critical section:

```java
final class SynchronizedCounter implements Counter {
    private int count;                         // guarded by this
    public synchronized void increment() { count++; }
    public synchronized int get() { return count; }
}
```

* 1,000,000 in every run, **asserted**
* `AtomicInteger` does the same without a lock: [Concurrency 3](../03-lock-free-concurrency/README.md)

**Rules people get wrong**

* **`volatile` is not atomic.** The `volatile int` runs above lost as many updates as the plain ones (typically more, on this machine)
* **Guard every access with the same lock**, reads included; two different locks guard nothing
* A passing run proves little
  * the unsafe counter was exact once in 110 runs
  * a test with 1,000 increments would pass almost always (*not run*)
* Reading `count` after `join()` is safe: `join` is a happens-before edge ([§3](#3-visibility-and-happens-before))

> **Tradeoff (the ledger entry):** a lock makes threads queue on the counter and adds a lock to reason about; accepted because a counter that is wrong by a fifth to three quarters is not a counter.

<details>
<summary><b>Python:</b> the GIL does not make a read-modify-write atomic</summary>

* The GIL runs one bytecode at a time; `counter += 1` is four (`LOAD_GLOBAL`, `LOAD_CONST`, `BINARY_OP`, `STORE_GLOBAL`, from `dis` on CPython 3.13.3)
* Observed in [python/lost_update.py](python/lost_update.py) (GIL on)
  * plain `counter += 1`: **no lost updates** in 15 runs at the default switch interval and 15 at 1 µs. That is an interpreter detail (it checks for a thread switch at calls and backward jumps), **not a guarantee**
  * `counter += one()` (a call between load and store): lost updates in 1 to 4 of 5 runs (5 batches of the script)
  * the same under `with lock:`: exact, asserted
* **The GIL protects the interpreter's own data, not your invariants.** You still need locks
* The repo's own Python lot has the 1b bug: [python/parking_lot_race.py](python/parking_lot_race.py) raced two gates for one slot and both got a ticket in **714 to 2,871 of 20,000** rounds (12 runs, 4 invocations of 3)

</details>

<details>
<summary><b>C++:</b> a data race is undefined behaviour, not just a wrong number</summary>

* Java still defines what a racy read may return (a value some thread wrote; the JLS excepts non-volatile `long` and `double`). C++ places **no requirement at all** on a program with a data race
* [cpp/data_race.cpp](cpp/data_race.cpp), same unsafe counter
  * `-O0`: lost updates (about 228,000 to 410,000 of 1,000,000 survived, 25 runs)
  * `-O2`: **exactly 1,000,000 every run.** The compiler turned the 250,000-iteration loop into one load, `add 250000`, one store (read in the generated assembly), because it may assume no other thread touches the variable
  * the bug is still there; it just became **harder to see**
* Tools: `std::mutex` ([Concurrency 2](../02-synchronization-primitives/README.md)), `std::atomic` ([Concurrency 3](../03-lock-free-concurrency/README.md)). ThreadSanitizer (`-fsanitize=thread`) is the analogue of Go's `-race`; **not verified here** (the TSan binary crashed on startup on this macOS, exit 139)

</details>

<details>
<summary><b>Go:</b> the <code>-race</code> detector finds it for you</summary>

* `go run -race go/race_demo.go` prints `WARNING: DATA RACE` with both stack traces, then `Found 2 data race(s)` and exit status 66
  * both reports point at the `counter++` line of the unsafe counter; the mutex version is clean
  * the plain runs lost updates in 19 of 20 runs: 250,000 to 573,103 of 1,000,000 survived (250,000, exactly one goroutine's worth, came up twice)
* **Run your tests with `-race`.** It proves a race exists, never that none does: it only sees accesses that actually happen in that run

</details>

### 1b. Check-then-act: the last spot

**Definition.** An action depends on a condition read earlier, and the condition may no longer hold when the action runs.

```mermaid
sequenceDiagram
    participant A as Gate A
    participant L as Lot, 1 spot free
    participant B as Gate B
    A->>L: is spot 0 free?
    L-->>A: yes
    B->>L: is spot 0 free?
    L-->>B: yes
    A->>L: assign spot 0 to CAR-A
    B->>L: assign spot 0 to CAR-B
    Note over L: two tickets, one spot
```

**Trigger (non-obvious).** Every `if (state) { change state }`. The ones people miss:

* **each call is thread-safe, the pair is not**: `containsKey` then `put` on a `ConcurrentHashMap` (run below); `contains` then `add` on a synchronized list (same shape, *not run*)
* lazy initialisation: `if (instance == null) instance = new X()`
* the repo's own `ParkingLot.park` in [SOLID/parking_lot](../../01-solid-principles/parking_lot/services/parking_lot.py): `find_slot` (check), then `slot.park` (act)

**Naive** ([02_check_then_act](java/02_check_then_act/Main.java)):

```java
int tryPark(String plate, Runnable gap) {
    for (int i = 0; i < spots.length; i++) {
        if (spots[i] == null) {                    // CHECK
            gap.run();
            spots[i] = plate;                      // ACT
            return i;
        }
    }
    return -1;
}
```

`gap` is a test seam (a no-op in normal use). It lets a latch hold both gates between the check and the act.

**Fix.** One critical section around check **and** act. For a map, one atomic call:

```java
synchronized int tryPark(String plate, Runnable gap) { ... }          // SafeLot: same body, one lock
boolean claim(String spot, String plate) {                              // AtomicMapLot
    return occupied.putIfAbsent(spot, plate) == null;   // null means we were first
}
```

**What the demo shows**

| Lot | Staged (latch holds both gates between check and act) | Natural (50,000 rounds, 2 gates, 1 spot) |
| :--- | :--- | :--- |
| `NaiveLot` | both got spot 0 (asserted) | double-booked in 1 to 6 rounds (7 runs) |
| `HalfLockedLot` (each step `synchronized` separately) | both got spot 0 (asserted) | not measured |
| `NaiveMapLot` (`ConcurrentHashMap`, `containsKey` + `put`) | both won (asserted) | double-claimed in 10 to 33 rounds (7 runs) |
| `SafeLot`, `AtomicMapLot` | exactly one wins (asserted) | **0** (asserted) |

**Rules people get wrong**

* **The lock must cover the check and the act.** `HalfLockedLot` has only `synchronized` methods and still double-books: the lock is released between the two calls
* **Thread-safe parts do not compose into a thread-safe whole.** Use the one call built for the pair: `putIfAbsent`, `computeIfAbsent`
* **To test a race, stage it.** Force the bad interleaving with a latch and assert the naive code admits it. Do not wait for luck: 50,000 natural rounds gave a handful of hits
* The fixed lot's staged run also uses a latch, with a 300 ms timeout so the locked-out gate does not hang the demo
* Lazy init needs the same treatment; the double-checked-locking fix also needs `volatile` ([§3](#3-visibility-and-happens-before)). *Not run here*; the Singleton variants are in [design-patterns/01-creational](../../03-design-patterns/01-creational/README.md)

> **Tradeoff (the ledger entry):** a critical section around check-and-act serialises gates on that lot; accepted because the alternative is selling one spot twice. Finer locks (per floor) are in the [worked example](#worked-example-the-parking-lot-spine).

---

## 2. Critical sections and atomicity

**Definition.**

* **Critical section:** code that touches shared mutable state and must not interleave with other threads' access to the *same* state
* **Atomic:** to every other thread, the operation either happened completely or not at all

**Trigger (non-obvious).** An **invariant that spans two or more fields**. Each field may be fine alone, yet the rule between them breaks mid-update.

* The lot's `free` count and its `spots[]` array: `free == number of null entries` is false between the two writes
* In the Python spine, `ParkingSlot.unpark` sets `parked_vehicle` and `is_occupied` separately ([SOLID/parking_lot/models/slot.py](../../01-solid-principles/parking_lot/models/slot.py))
* Evidence: the [worked example](#worked-example-the-parking-lot-spine) with its locks disabled ends with "occupied spots" and "tickets held" disagreeing

**What is atomic in Java**

| Operation | Atomic? |
| :--- | :--- |
| read or write of an `int` or a reference | yes (atomic, but not necessarily *visible*) |
| read or write of a non-volatile `long` / `double` | **not guaranteed** by the JLS (two 32-bit halves are allowed). Not reproduced here; 64-bit HotSpot does it in one |
| read or write of a `volatile long` | yes |
| `count++`, `x += y` | no ([1a](#1a-read-modify-write-the-lost-update)) |
| one `ConcurrentHashMap` call | yes |
| two calls in a row | no ([1b](#1b-check-then-act-the-last-spot)) |
| a `synchronized` block | atomic **only relative to other blocks on the same lock** |

**Rules people get wrong**

* **A lock guards data, not code.** For every shared field, name the lock that guards it. The [worked example](#worked-example-the-parking-lot-spine) has that table; write one in a `// guarded by` comment
* **One lock per invariant, on every access path.** Fields in one invariant share one lock
* Size
  * **as big as the invariant**, no smaller
  * as small as possible otherwise: no I/O, and no call into code you do not control (a listener, an overridable method) while holding a lock. Both feed [deadlock](#4-deadlock) and [starvation](#6-starvation)
* **Immutable data needs no lock.** `Ticket` in the worked example is a `record`; nothing to guard after it is handed out ([OOP §5](../../00-oop-foundations/README.md#what-final-means-three-different-things))
* Lock granularity is a ladder: one lock for the whole lot, then one per floor, then one per spot. Each step buys parallelism and costs a new rule, because the first operation touching two locks (a valet move) creates the [deadlock](#4-deadlock) rule

> **Tradeoff (the ledger entry):** big critical sections are easy to get right and serialise everything; small ones run in parallel and are easier to get subtly wrong. Start coarse, split only where contention is measured, and write the lock order down when you do.

The lock APIs themselves (`ReentrantLock`, `ReadWriteLock`, `Semaphore`) are in [Concurrency 2](../02-synchronization-primitives/README.md).

---

## 3. Visibility and happens-before

**Definition.** A write by one thread is **not guaranteed to be seen** by another, unless a **happens-before** edge connects them. Causes: CPU caches and store buffers, and a compiler or JIT that is allowed to reorder or hoist reads.

The beginner rule set. If A happens-before B, then everything A wrote is visible to B:

| Edge | Meaning |
| :--- | :--- |
| Program order | inside one thread, each step happens-before the next |
| Monitor | `unlock` of a lock happens-before every later `lock` of that same lock |
| Volatile | a write to a `volatile` variable happens-before every later read of it |
| Thread start | `start()` happens-before everything the new thread does |
| Thread end | everything a thread does happens-before another thread's `join()` returning |
| Library | `CountDownLatch.countDown()` happens-before the matching `await()` returning (the demos rely on this) |
| Transitive | A before B and B before C means A before C |

```mermaid
flowchart LR
    W1["data = 42<br/>plain write"] --> W2["ready = true<br/>volatile write"]
    W2 -. happens-before .-> R1["while (!ready)<br/>volatile read"]
    R1 --> R2["read data<br/>sees 42"]
```

**Trigger (non-obvious).** A loop that polls a plain field written by another thread: `while (!done) { }`, a "stop" flag, a "dirty" flag. Also: a `sleep` in the loop makes it appear fixed (case 3) while the spec still promises nothing.

**Naive and what happened** ([03_visibility](java/03_visibility/Main.java)): a monitor thread spins until the main thread closes the lot after 200 ms.

| Case | Result on this machine |
| :--- | :--- |
| 1 `volatile` flag | stopped, **asserted** |
| 2 `volatile` flag publishing a plain `data = 42` | reader saw 42 in 200 of 200 rounds, **asserted** |
| 3 plain flag, `Thread.sleep(1)` in the loop | stopped (observed; the JMM does not promise it) |
| 4 plain flag, tight loop | **never stopped**: still spinning after 2 s, in 3 of 3 runs |
| 4 again with `java -Xint` | stopped (the interpreter re-reads the field every time) |

* The code is identical in 4 and the `-Xint` run. **Only the JIT differs.** The usual explanation: the JIT may read the flag once and reuse it, because without an edge nothing says another thread could change it *(the compiled loop was not inspected here)*
* Case 4 is reported, not asserted: it depends on the JIT, and the demo says so if it does not reproduce

**Fix.** Make the edge explicit:

```java
static volatile boolean volatileClosed;
static boolean plainClosed;                       // NOT volatile: that is the point
```

The spinner loop and the closer are identical in both cases; only the declaration differs.

**Rules people get wrong**

* **`volatile` = visibility and ordering, never atomicity** ([1a](#1a-read-modify-write-the-lost-update): `volatile int` still lost updates)
* **The edge is what matters**: a volatile write also publishes everything written *before* it (case 2)
* `volatile` on a reference does not make the *object's* fields safe; share immutable objects (`final` fields) or lock *(standard rule, not run here)*
* A passing run is not evidence. Hardware memory models differ (x86 is stricter than ARM), so code can pass on one CPU and fail on another. Everything here ran on one Apple Silicon machine
* The same rule covers locks: a reader that skips the lock gets no edge ([§2](#2-critical-sections-and-atomicity))

> **Tradeoff (the ledger entry):** `volatile` gives cross-thread visibility for one variable cheaply, but cannot protect a multi-step update and invites "it works" folklore; accepted for flags and one-shot publication, and nothing bigger.

---

## 4. Deadlock

**Definition.** A set of threads each wait for a lock another in the set holds. **None can ever proceed.** Symptom: **0% CPU and threads stuck in `BLOCKED`**.

**The four conditions** (Coffman, all four must hold) and the valet scenario: valet 1 moves a car from floor 1 to floor 2 while valet 2 moves one from floor 2 to floor 1.

| Condition | In the demo | Break it by |
| :--- | :--- | :--- |
| Mutual exclusion | each floor lock has one holder | rarely possible; immutability, lock-free structures |
| Hold and wait | holds `from`, waits for `to` | take locks one at a time, or one coarse lock |
| No preemption | a held monitor cannot be taken away | `tryLock` with a timeout, then back off (can [livelock](#5-livelock)) |
| **Circular wait** | 1 waits for 2 waits for 1 | **a global lock order** |

```mermaid
flowchart LR
    V1["valet-1"] -- holds --> F1["floor 1 lock"]
    V1 -. waits for .-> F2["floor 2 lock"]
    V2["valet-2"] -- holds --> F2
    V2 -. waits for .-> F1
```

A cycle in this graph is a deadlock.

**Trigger (non-obvious).**

* **The argument order is the lock order**: `move(f1, f2)` on one thread and `move(f2, f1)` on another
* a hidden second lock: a `synchronized` method that calls another object's `synchronized` method, or a callback/listener invoked while a lock is held
* it only appears under load. In [04_deadlock](java/04_deadlock/Main.java), two valets moving in opposite directions deadlocked in **8 of 8 runs**, after 656 to 2,511 completed moves in total (2,000,000 were planned). A test with 10 moves would pass

**Naive:**

```java
static void moveCarNaive(Floor from, Floor to, Runnable betweenLocks) {
    synchronized (from) {
        betweenLocks.run();
        synchronized (to) {
            from.cars--;
            to.cars++;
        }
    }
}
```

**Fix.** Always lock the lower floor id first, whatever the direction:

```java
static void moveCarOrdered(Floor from, Floor to, Runnable betweenLocks) {
    Floor first = from.id <= to.id ? from : to;
    Floor second = first == from ? to : from;
    synchronized (first) {
        betweenLocks.run();
        synchronized (second) {
            from.cars--;
            to.cars++;
        }
    }
}
```

**How the demo stays safe.** Workers are daemon threads, the main thread waits with a timeout, and a deadlock is **detected, not waited for**:

* **Staged:** a latch makes both valets hold their first floor before either asks for its second. The deadlock is then certain, so `ThreadMXBean.findDeadlockedThreads()` returning exactly the two valets is **asserted**
* **Ordered:** the same staging with `moveCarOrdered` finishes (asserted), and a stress run of 4 valets × 200,000 random moves finishes and conserves the car count (asserted)
* **Detection tools:** the demo's in-process check, or `jcmd <pid> Thread.print` / `jstack <pid>` from outside. With `java -cp out Main hold` the demo parks after the staged deadlock so you can run `jcmd`; it printed (addresses elided):

```
Found one Java-level deadlock:
"valet-1":
  waiting to lock monitor ... (a Main$Floor),
  which is held by "valet-2"
"valet-2":
  waiting to lock monitor ... (a Main$Floor),
  which is held by "valet-1"
```

**Rules people get wrong**

* **The order must be global**: every code path that takes these locks, in every class. One violator brings the cycle back
* The order key must be **unique and stable** (a floor id). Ties need a tie-breaker; object hash codes can collide *(standard caution, not run)*
* `from == to` is fine: `synchronized` is reentrant, and the stress run includes same-floor moves
* **Hold at most one lock where you can.** `park()` in the worked example never holds two
* A timeout (`tryLock`) turns a hang into a retry, not into a fix: see [livelock](#5-livelock)
* **Detection is not recovery.** A deadlocked `synchronized` cannot be freed; the demo abandons the threads, production restarts

> **Tradeoff (the ledger entry):** lock ordering costs a global convention every author must know and a tie-break; accepted because it removes the cycle, while timeouts only hide it.

---

## 5. Livelock

**Definition.** Threads are **busy** (running, burning CPU) but make **no progress**, because each keeps reacting to the other.

**Trigger (non-obvious).** A *polite* retry: on failure, release what you hold and try again at once, **with the same timing on both sides**. The classic is "`tryLock` the second lock; on failure release the first and retry".

**Naive and what happened** ([05_liveness](java/05_liveness/Main.java), case A and B):

* **Forced** (a barrier makes both valets hold their first floor at the same moment each round): 1,000 rounds, 2,000 failed `tryLock` attempts, **0 moves completed** (asserted)
* **Unforced** (no barrier, same retry loop, 200 trials): every trial finished; mean 0.00 to 0.10 retries per valet, worst 0 to 23 (13 runs)
  * **a real scheduler's jitter usually breaks the tie.** A sustained livelock needs sustained symmetry: identical sleeps or timeouts, lockstep clocks, retry storms between services
  * so a livelock is hard to reproduce on demand

**Fix.** Break the symmetry:

* a global lock order (both valets take floor A first): both finish, **asserted**
* or randomised back-off before retrying *(standard fix; not demonstrated here: its effect is probabilistic)*

**Rules people get wrong**

* `tryLock` + immediate retry is **not** a deadlock fix; it is a livelock waiting for equal timing
* Back-off needs **jitter**; the same fixed delay on both sides keeps them in step
* Look for it with: high CPU, threads `RUNNABLE`, logs repeating the same retry

> **Tradeoff (the ledger entry):** back-off with jitter costs latency (threads sleep when they could retry) and a nondeterministic schedule; accepted only where the lock order cannot be fixed.

---

## 6. Starvation

**Definition.** A thread is ready to run but **never gets** the resource (a lock, a CPU, a queue slot), because others keep getting it first. The system moves on; **one party does not**.

**Trigger (non-obvious).** Three shapes ([05_liveness](java/05_liveness/Main.java), cases C to E):

* **Strict priority with a steady high-priority stream** (a "VIP first" valet queue)
  * the regular car was still waiting after 10,000 ticks (asserted)
  * fix: **aging**. Give the regular request a deadline key (arrival tick + 50): it was served at tick 50 (asserted). The wait is now bounded
* **An unfair lock** (`ReentrantLock(false)`): one thread keeps re-acquiring
  * **did not reproduce here.** 4 threads for 500 ms shared the acquisitions evenly (slowest got 96% to 99.6% of the fastest's count, 8 runs)
  * what we did measure: the **fair** lock did roughly **100 to 220 times fewer** acquisitions (about 105,000 to 192,000 against 19 to 23 million), split evenly. Fairness is not free
* **A pool task that waits on its own pool**: no lock involved
  * 1-thread pool: the outer task holds the only thread while waiting for an inner task queued behind it (timeout, asserted)
  * 2-thread pool with 2 outer tasks: 1 or 2 of 2 timed out (asserted at least 1); the first timeout frees a thread and may let the other through. With a plain `get()` none would ever finish
  * fix: a **separate pool** for the inner tasks: 0 timeouts (asserted). A bigger pool only moves the limit

**Rules people get wrong**

* **Priority needs aging**, or low priority means never
* **Never block a pool thread on work queued behind it** in the same pool; use a separate pool, or do not block (chain the work instead)
* A reader-heavy read-write lock can starve writers *(the classic readers-writers problem; not run here)*; see [Concurrency 2](../02-synchronization-primitives/README.md) and [Concurrency 5](../05-classic-concurrency-patterns/README.md)

> **Tradeoff (the ledger entry):** fairness and aging cost throughput (the fair lock above) or slightly worse latency for the favoured class; accepted wherever a class of work needs a bound on its wait.

**Telling the three liveness failures apart**

| | CPU | Thread states | Progress | Where to look |
| :--- | :--- | :--- | :--- | :--- |
| Deadlock | about 0% | `BLOCKED`, waiting on each other | none for those threads | thread dump: "Found one Java-level deadlock" |
| Livelock | high | `RUNNABLE` | none | logs repeating one retry |
| Starvation | normal | one thread repeatedly waiting, others fine | the system moves, one party does not | per-thread counters, queue-wait metrics |
| *(a plain race)* | normal | normal | wrong results | **no symptom at all** |

---

## Choosing a fix

```mermaid
flowchart TD
    Q1{"Shared by 2+ threads?"} -- no --> A1["Confine it to one thread.<br/>Nothing to fix."]
    Q1 -- yes --> Q2{"Can it be immutable?"}
    Q2 -- yes --> A2["final fields, records.<br/>Nothing to guard."]
    Q2 -- no --> Q3{"One variable, one step?"}
    Q3 -- yes --> A3["volatile for a flag,<br/>an atomic for a counter<br/>(Concurrency 3)"]
    Q3 -- no --> A4["One lock around the whole step<br/>(section 2, Concurrency 2)"]
    A4 --> Q5{"Ever hold two locks?"}
    Q5 -- yes --> A5["Global lock order<br/>(section 4)"]
    Q5 -- no --> A6["Done. Keep it to one lock at a time."]
```

* **Cheapest fixes come first: do not share, then do not mutate, then lock.**
* The lock APIs, atomics and concurrent collections are the next three modules; the hazards above are why you need them.

---

## Worked example: the parking lot spine

[06_parking_lot](java/06_parking_lot/Main.java): a thread-safe lot designed **from its invariants**, with 8 gates parking, unparking and moving cars between 4 floors.

| Shared state | Invariant | Guarded by |
| :--- | :--- | :--- |
| `Floor.spots[]` | a spot holds at most one plate | that floor's monitor |
| `Floor.free` | `free` == number of null entries in `spots[]` | the **same** monitor |
| a car during `move` | on exactly one floor, never zero or two | **both** floors' monitors, lower id first |
| `Ticket` | immutable | nothing |

Design decisions (each is a concurrency decision, not a style one):

* **one lock per floor**, not per lot: gates on different floors do not wait for each other
* `park()` visits floors one at a time and **never holds two locks**: no deadlock possible there
* `move()` is the **only** code that needs two locks, so it is the only code with a lock-order rule:

```java
Floor first = from.id <= to.id ? from : to;
Floor second = first == from ? to : from;
synchronized (first.lock()) {
    synchronized (second.lock()) {
        Optional<Ticket> moved = to.tryPark(ticket.plate());      // reentrant: we already hold this floor's lock
        if (moved.isEmpty()) return Optional.empty();             // target full: the car stays where it was
        if (!from.release(ticket)) throw new IllegalStateException("moved a car that was not at its ticket");
        return moved;
    }
}
```

**Results** (7 runs of 8 gates × 100,000 random operations each):

| Lot | Result |
| :--- | :--- |
| fixed | **0 violations, asserted** (about 216,000 to 220,000 parks and 95,000 to 99,000 moves per run); every floor's `free` matches its spots, occupied spots equal tickets held, no plate held twice |
| negative control: the same code with the locks made ineffective | 34,183 to 413,641 violations (reported, not asserted) |

* The negative control matters: it shows the checker **can** see the bugs, so "0 violations" means something
* A watchdog fails the run after 30 s instead of hanging
* The Python lot in [SOLID/parking_lot](../../01-solid-principles/parking_lot/services/parking_lot.py) has none of this. Make it safe the same way: lock around `find_slot` + `slot.park`, and around the two writes in `unpark`

---

## Design exercise

> *Paper-based. Think, then write.*

**Task.** The lot gets four requirements: an **entrance display** that polls the free count; **valets** who move cars up and down; **reservations** held for five minutes, cancelled by a timer thread; a **nightly report** that reads occupancy while gates are running.

Here is a first draft that passes every single-threaded test ([07_exercise/Buggy.java](java/07_exercise/Buggy.java), compiled and smoke-tested with one thread):

```java
public class Buggy {
    private int free = 3;
    private boolean dirty;                                        // set when `free` changes; the display thread polls it
    private final Map<String, Integer> spotOfPlate = new HashMap<>();
    private final Object floor1 = new Object(), floor2 = new Object();

    boolean park(String plate) {                                  // called by every gate thread
        if (free > 0) {
            free--;
            dirty = true;
            spotOfPlate.put(plate, free);
            return true;
        }
        return false;
    }

    void displayLoop() {                                          // runs on the display thread
        while (true) {
            if (dirty) {
                dirty = false;
                System.out.println("free: " + free);
            }
        }
    }

    void rebalance(boolean up) {                                  // valets call rebalance(true) and rebalance(false)
        Object first = up ? floor1 : floor2;
        Object second = up ? floor2 : floor1;
        synchronized (first) {
            synchronized (second) {
                // move one car between the floors
            }
        }
    }
}
```

1. **Find the hazards.** For each, name it (lost update, check-then-act, visibility, deadlock, shared non-thread-safe collection), say whether it is a **safety** or a **liveness** failure, and write the numbered two-thread interleaving that breaks it. There are at least five.
2. **Write the guard table**: every shared field, its invariant, the lock that guards it. Which invariants need one lock, and which operation needs two?
3. **Reservations.** The gate thread and the timer thread both touch a held spot. Name the two conflicting operations. Is `volatile` enough? Answer in two lines.
4. **The nightly report.** Should it take the lot's lock? What does that cost the gates, and what weaker guarantee (a snapshot, a slightly stale view) could you offer instead?
5. **ADR (one paragraph).** One lock for the lot, or one per floor? Name the number (gates, floors, moves per second) at which you would switch, and the one-sentence global rule a new developer could silently break.

**Why this exercise matters.** In an interview the first design usually works; the follow-up ("now two gates") is where the marks are. Naming the hazard, drawing the interleaving and stating the lock rule is the whole skill.

---

## Notes: threads, Runnable, Callable, ExecutorService

### Analogy of process (closed program) and thread (fundamental unit of execution)
- say program == "Bake a cake", thread pool = You, your sister, your mother, your father.
- House: shared memory space, another person's house = another process's shared memory space
    - hence inter process communication will be relatively tough
- steps (tasks) of the Recipe == can be scheduled and carried out upon threads
    - you bring up all ingredients
    - sister whisks the eggs
    - father grinds the sugar and whisks it with butter
    - mother heats up the milk and melts the chocolate, and brings up all purpose flour and cocoa powder. 
    - and so on.., essentially each task gets assigned to the idle thread.

### Thread vs Runnable vs Callable
- `Thread`: abstract class, a concrete class is supposed to implement the run method.
- `Runnable`: interface, a concrete class is supposed to implement the run method.
    - more advantageous as a class can implement multiple other interfaces in addition to being `Runnable` (thread compliant) as well.
- `Callable`: interface, a concrete class is supposed to implement the `call` method; unlike `run`, it returns a value (via `Future`) and can throw checked exceptions.

<details>
<summary>💡 Thread vs Runnable vs Callable — one example each (click to expand)</summary>

```java
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

// 1. THREAD — extend the Thread class and override run(); start() launches a new OS thread.
//    Downside: single inheritance, so the class cannot extend anything else.
class MyThread extends Thread {
    @Override
    public void run() {
        for (int i = 0; i < 5; i++) {
            System.out.println("Thread " + Thread.currentThread().getId() + " is running: Loop " + i);
            try {
                Thread.sleep(500); // 500 ms
            } catch (InterruptedException e) {
                System.out.println("Thread interrupted");
            }
        }
    }
}

// 2. RUNNABLE — implement run(); no return value, cannot throw checked exceptions.
//    Advantage over Thread: the class can still implement other interfaces.
class MyRunnable implements Runnable {
    @Override
    public void run() {
        for (int i = 0; i < 5; i++) {
            System.out.println("Runnable " + Thread.currentThread().getId() + " is running: Loop " + i);
            try {
                Thread.sleep(500); // 500 ms
            } catch (InterruptedException e) {
                System.out.println("Runnable interrupted");
            }
        }
    }
}

// 3. CALLABLE — implement call(); returns a value and can throw checked exceptions.
//    Normally submitted to an ExecutorService; the result is read back via a Future.
class MyCallable implements Callable<String> {
    @Override
    public String call() throws Exception {
        Thread.sleep(500);
        return "Callable " + Thread.currentThread().getId() + " finished";
    }
}

public class ThreadExample {
    public static void main(String[] args) throws Exception {
        // 1. Thread: instantiate and start directly
        new MyThread().start();

        // 2. Runnable: wrap the object in a Thread, then start
        new Thread(new MyRunnable()).start();

        // 3. Callable: submit to an executor, collect the result from a Future
        ExecutorService executor = Executors.newSingleThreadExecutor();
        Future<String> future = executor.submit(new MyCallable());
        System.out.println(future.get()); // blocks until the callable finishes
        executor.shutdown();
    }
}
```

</details>

#### Same pattern in other languages

<details>
<summary>🐍 Python — Thread vs Runnable vs Callable (click to expand)</summary>

```python
import threading
import time
from concurrent.futures import ThreadPoolExecutor

# 1. THREAD — subclass threading.Thread and override run(); start() launches it.
#    Downside: single inheritance — the class cannot extend anything else.
class MyThread(threading.Thread):
    def run(self):
        for i in range(5):
            print(f"Thread {self.ident} is running: Loop {i}")
            time.sleep(0.5)  # 500 ms

# 2. RUNNABLE — a plain function (or any callable) passed as target=.
#    No interface needed, so the function/class can still do anything else.
def my_runnable():
    for i in range(5):
        print(f"Runnable {threading.current_thread().ident} is running: Loop {i}")
        time.sleep(0.5)

# 3. CALLABLE — submit a callable to an executor; the result comes back via Future.
def my_callable():
    time.sleep(0.5)
    return f"Callable {threading.current_thread().ident} finished"

if __name__ == "__main__":
    # 1. Thread: instantiate the subclass and start
    MyThread().start()

    # 2. Runnable: pass the function to a Thread
    threading.Thread(target=my_runnable).start()

    # 3. Callable: submit to an executor, read the result from a Future
    with ThreadPoolExecutor() as executor:
        future = executor.submit(my_callable)
        print(future.result())  # blocks until the callable finishes
```

</details>

<details>
<summary>➕➕ C++ — std::thread vs callable vs std::async (click to expand)</summary>

```cpp
#include <chrono>
#include <future>
#include <iostream>
#include <sstream>
#include <string>
#include <thread>

// 1. THREAD — std::thread runs any callable; join() blocks until it finishes.
//    Like Java Thread: fire-and-forget — no return value comes back from the function.
void my_thread() {
    for (int i = 0; i < 5; i++) {
        std::cout << "Thread " << std::this_thread::get_id()
                  << " is running: Loop " << i << "\n";
        std::this_thread::sleep_for(std::chrono::milliseconds(500));
    }
}

// 2. RUNNABLE — a functor (or lambda / plain function) handed to std::thread.
//    No interface to implement, so the type can still inherit from anything.
struct MyRunnable {
    void operator()() {
        for (int i = 0; i < 5; i++) {
            std::cout << "Runnable " << std::this_thread::get_id()
                      << " is running: Loop " << i << "\n";
            std::this_thread::sleep_for(std::chrono::milliseconds(500));
        }
    }
};

// 3. CALLABLE — std::async + std::future: the task returns a value,
//    and any exception it throws is re-thrown by future.get().
std::string my_callable() {
    std::this_thread::sleep_for(std::chrono::milliseconds(500));
    std::ostringstream os;
    os << "Callable " << std::this_thread::get_id() << " finished";
    return os.str();
}

int main() {
    // 1. Thread: construct and join
    std::thread t1(my_thread);
    t1.join();

    // 2. Runnable: same mechanism with a functor / lambda
    std::thread t2(MyRunnable{});
    t2.join();

    // 3. Callable: async + future — collect the value
    std::future<std::string> future = std::async(std::launch::async, my_callable);
    std::cout << future.get() << "\n"; // blocks until the callable finishes
    return 0;
}
```

</details>

<details>
<summary>🐹 Go — goroutines, go-able functions, and channels as the Future (click to expand)</summary>

```go
package main

import (
	"fmt"
	"sync"
	"time"
)

// 1. THREAD — a goroutine is Go's lightweight thread: launch any function with `go`.
//    Fire-and-forget: the return value (if any) is discarded, so results must be
//    communicated out-of-band (channels, shared state, etc.).
func myThread() {
	for i := 0; i < 5; i++ {
		fmt.Println("Thread is running: Loop", i)
		time.Sleep(500 * time.Millisecond)
	}
}

// 2. RUNNABLE — any function or closure can be `go`-ed; there is no interface to implement.
func myRunnable() {
	for i := 0; i < 5; i++ {
		fmt.Println("Runnable is running: Loop", i)
		time.Sleep(500 * time.Millisecond)
	}
}

// 3. CALLABLE — the goroutine computes a value and sends it on a channel;
//    receiving from the channel is Go's equivalent of Future.get().
func myCallable(ch chan<- string) {
	time.Sleep(500 * time.Millisecond)
	ch <- "Callable finished"
}

func main() {
	// 1. Thread: launch and wait (WaitGroup is the idiomatic join)
	//    go func() { ... }() runs an anonymous closure on a brand-new goroutine:
	//      wg.Add(1)        -> register one goroutine main is waiting on
	//      defer wg.Done()  -> decrement the counter when the goroutine finishes
	//                          (defer guarantees it runs even if the code panics)
	//      wg.Wait()        -> block main until the counter is back to zero
	var wg sync.WaitGroup
	wg.Add(1)
	go func() {
		defer wg.Done()
		myThread()
	}()
	wg.Wait()

	// 2. Runnable: the same `go` keyword with any function/closure
	wg.Add(1)
	go func() {
		defer wg.Done()
		myRunnable()
	}()
	wg.Wait()

	// 3. Callable: channel as the Future — receive blocks until the value arrives.
	//    No WaitGroup needed here: <-ch blocks main until the goroutine sends, so the
	//    receive itself is both the synchronization point AND the result delivery.
	ch := make(chan string)
	go myCallable(ch)
	fmt.Println(<-ch)
}
```

</details>


### ExecutorService
- A pool manager: it handles thread creation, lifecycle, and reuse internally, so you never touch raw threads — you only hand it the task (function) you want executed on a worker thread.
- Two ways to submit work:
    - `execute(task)` — fire-and-forget: runs the task, no result comes back (Runnable only)
    - `submit(task)` — returns a `Future` that you can block on for the task's result (Callable/Runnable)
- The service also owns the task queue (tasks wait when every worker is busy) and cleanup (`shutdown()` — always call it when done, or your program won't terminate).

- 🎂 Back to the bake-a-cake analogy: the ExecutorService is the kitchen manager who runs the whole bake-off:
    - You (the main thread) stop walking around the kitchen assigning steps by hand — you just hand the manager the recipe steps (tasks) and it does the coordination
    - The manager keeps track of which family members are idle (the thread pool) and assigns each step to whoever is free
    - If every member is busy, the manager pins the step to the fridge (the task queue) until someone frees up
    - When a step produces a result — e.g. "chocolate melted" — the manager brings it to you (the `Future`) instead of you polling everyone
    - When the bake-off is over, the manager dismisses everyone (`shutdown()`) — no need to track each member yourself

#### ExecutorService across languages

<details>
<summary>☕ Java — ExecutorService in action (click to expand)</summary>

```java
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

public class ExecutorDemo {
    public static void main(String[] args) throws Exception {
        // fixed pool of 4 worker threads (the 4 family members in the kitchen)
        ExecutorService executor = Executors.newFixedThreadPool(4);

        // fire-and-forget task: execute() runs the task, no result comes back
        // (Runnable -> run() cannot throw checked exceptions, hence try/catch)
        executor.execute(() -> {
            for (int i = 0; i < 5; i++) {
                System.out.println("Task " + Thread.currentThread().getName() + " is running: Loop " + i);
                try {
                    Thread.sleep(500); // 500 ms
                } catch (InterruptedException e) {
                    System.out.println("Task interrupted");
                }
            }
        });

        // task with a result: submit() returns a Future you can block on
        // (Callable -> call() may throw checked exceptions, so no try/catch needed)
        Future<String> future = executor.submit(() -> {
            for (int i = 0; i < 5; i++) {
                Thread.sleep(500); // 500 ms
            }
            return "Task " + Thread.currentThread().getName() + " finished";
        });
        System.out.println(future.get()); // blocks until the task finishes

        // cleanup: no new tasks, waits for running ones, then releases threads
        executor.shutdown();
    }
}
```

</details>

<details>
<summary>🐍 Python — ThreadPoolExecutor in action (click to expand)</summary>

```python
import threading
import time
from concurrent.futures import ThreadPoolExecutor


# fire-and-forget task: submitted, result not used
def my_task():
    for i in range(5):
        print(f"Task {threading.current_thread().ident} is running: Loop {i}")
        time.sleep(0.5)  # 500 ms


# task with a result: same 5-iteration work, then returns a value
def my_task_with_result():
    for i in range(5):
        time.sleep(0.5)  # 500 ms
    return f"Task {threading.current_thread().ident} finished"


# fixed pool of 4 worker threads (the 4 family members in the kitchen)
with ThreadPoolExecutor(max_workers=4) as executor:
    # fire-and-forget: submit a task, ignore the result
    executor.submit(my_task)

    # task with a result: submit() returns a Future; .result() blocks until done
    future = executor.submit(my_task_with_result)
    print(future.result())

# exiting the `with` block calls shutdown() automatically:
# no new tasks are accepted and pending ones are awaited
```

</details>

<details>
<summary>➕➕ C++ — no standard executor; closest standard analogs (click to expand)</summary>

```cpp
#include <chrono>
#include <future>
#include <iostream>
#include <string>
#include <thread>

// C++ has NO standard ExecutorService. std::async is the closest standard
// analog for "submit a task, get a result" (like executor.submit());
// real thread pools are hand-rolled or come from libraries (e.g., Intel TBB).
int main() {
    // fire-and-forget analog -> std::thread + join() (no result back)
    std::thread t([] {
        for (int i = 0; i < 5; i++) {
            std::cout << "Task " << std::this_thread::get_id()
                      << " is running: Loop " << i << "\n";
            std::this_thread::sleep_for(std::chrono::milliseconds(500));
        }
    });
    t.join(); // like shutdown: wait for the worker to finish

    // submit a task that returns a value -> std::future
    std::future<std::string> future = std::async(std::launch::async, [] {
        for (int i = 0; i < 5; i++) {
            std::this_thread::sleep_for(std::chrono::milliseconds(500));
        }
        return std::string("Task finished");
    });
    std::cout << future.get() << "\n"; // blocks until the task finishes

    return 0;
}
```

</details>

<details>
<summary>🐹 Go — the worker-pool pattern (click to expand)</summary>

```go
package main

import (
	"fmt"
	"sync"
	"time"
)

// Go has no ExecutorService either — the idiomatic analog is a worker pool:
// a fixed number of goroutines (the 4 family members) pulling jobs off a channel.

func main() {
	const workers = 4
	jobs := make(chan int)

	var wg sync.WaitGroup
	// hire the workers: each keeps pulling jobs until the channel closes
	for i := 0; i < workers; i++ {
		wg.Add(1)
		go func(id int) {
			defer wg.Done()
			for job := range jobs {
				// each job does the same 5-iteration loop as the earlier examples
				for step := 0; step < 5; step++ {
					fmt.Printf("worker %d: job %d, Loop %d\n", id, job, step)
					time.Sleep(500 * time.Millisecond)
				}
			}
		}(i) // i passed by value — avoids loop-variable capture pitfalls
	}

	// submit the tasks (jobs)
	jobs <- 1
	jobs <- 2
	jobs <- 3
	close(jobs) // no more jobs -> workers drain the channel and exit

	wg.Wait() // wait for everyone to finish
}
```

</details>

### Thread Safety
- `start()`: creates the thread and calls the `run()`; `run()`: houses the main code to be run to execute the task in that thread.
    - use 2 constructor calls to create 2 thread objects, but call `thread.start()` once only, but for the 2nd directly call `thread.run()`. The latter runs in main thread.
    - thread thats already started cannot be started again, so calling start twice on the same thread object: `IllegalThreadStateException`.
- why these are the toolbox of thread safety: threads share memory, so concurrent access to the same data can corrupt it — each mechanism below is a strategy for keeping that shared state consistent (preventing race conditions, torn reads/writes, and lost updates).
- `synchronization`: `synchronized` blocks/locks enforce mutual exclusion, so only one thread at a time can touch shared data — preventing concurrent reads/writes from corrupting it.
- `immutable objects`: fields can't change after construction, so the object can be shared freely with zero locking — nothing to corrupt when no thread can modify it.
- `concurrent collections`: ready-made thread-safe structures (e.g., `ConcurrentHashMap`, `CopyOnWriteArrayList`) that manage their own internal locking — shared collections stay consistent without hand-written sync.
- `atomic variables`: `AtomicInteger`, `AtomicReference`, etc. do lock-free, thread-safe single-variable updates (via CAS) — ideal for counters/flags where full locking is overkill.
- `thread-local variables`: `ThreadLocal<T>` gives each thread its own private copy of the value — sharing is removed entirely, so the race disappears because the data is never actually shared.

---

## Sources

Recorded for orientation. **These were not fetched during this rewrite** (see Verification note).

* Goetz et al., *Java Concurrency in Practice* (listed in the [parent README](../../../README.md#authoritative-textbooks)): the chapters on thread safety, sharing objects (visibility), avoiding liveness hazards and the Java memory model (chapter 16, as the sibling modules cite it). Source of the *check-then-act* / *read-modify-write* vocabulary and of the thread-starvation-deadlock example. Cited from memory, not re-read
* *The Java Language Specification*, chapter 17 "Threads and Locks" (happens-before, `volatile`, non-atomic `long`/`double`): <https://docs.oracle.com/javase/specs/>
* Coffman, Elphick and Shoshani, "System Deadlocks", ACM Computing Surveys (1971): the four conditions
* Java SE API documentation: `java.lang.management.ThreadMXBean` (`findDeadlockedThreads`), and the memory-consistency notes in the `java.util.concurrent` package summary. No link given
* Videos, from the Phase 4 resource tables in the [parent README](../../../README.md#phase-4-concurrency-thread-safety--state-synchronization)
  * Java: [Defog Tech, Java Concurrency & Multithreading](https://www.youtube.com/playlist?list=PLinedj3B30sDEU_g_VaaERb6mPq_T_B9z), [codeWithAryan, Concurrency & Multithreading Complete LLD Course](https://www.youtube.com/watch?v=Rot2QnaUqBU)
  * Python: [David Beazley, Understanding the Python GIL](https://www.youtube.com/watch?v=Obt-vMVdM8s), [Corey Schafer, Python Threading Tutorial](https://www.youtube.com/watch?v=IEEhzQoKtQU)
  * Go: [Hitesh Choudhary, Race Condition in Golang](https://www.youtube.com/watch?v=4TCNUa-5wmI) (the `-race` detector)
  * C++: [Anthony Williams, An Introduction to Multithreading in C++20](https://www.youtube.com/watch?v=A7sVFJLJM-A), [Sahil Batra, Multi-Threading & Concurrency in C++](https://www.youtube.com/playlist?list=PL5AvXwmzg5S1DrsLiTH2HLnim0fiKXcQC)
* Original context: the parent [Phase 4](../../../README.md#phase-4-concurrency-thread-safety--state-synchronization) bullet "Thread Fundamentals" and the [SOLID parking lot](../../01-solid-principles/parking_lot/main.py)

---

**Verification note:** Status **🟡 written**. This is a module-only write: no sources were fetched and no memory-less verifier rounds were run. Behaviour claims were checked by running code on **one machine** (Apple Silicon, macOS, 12 cores, OpenJDK 17.0.21, CPython 3.13.3, Go 1.24.6, Apple clang 17). Nothing was run on x86, Linux, Windows, other JDKs, or a free-threaded Python.

| Demo | Asserted (deterministic) | Only reported (nondeterministic) |
| :--- | :--- | :--- |
| `01_lost_update` | synchronized counter exact in 10 runs | unsafe and volatile lost updates (final batch: 50/50 and 50/50 runs; over all batches 1 exact run in 110 for unsafe) |
| `02_check_then_act` | staged double-booking of the 3 broken lots; fixed lots: exactly one winner, 0 doubles in 50,000 rounds | natural double-bookings of the broken lots |
| `03_visibility` | `volatile` flag stops; `volatile` publishes `data` (200 rounds) | plain-flag cases 3 and 4 (hang reproduced 3/3 with the JIT, not with `-Xint`) |
| `04_deadlock` | staged naive: both valets detected as deadlocked; ordered: finishes, car count conserved | natural naive deadlock (8/8 runs) |
| `05_liveness` | forced livelock; lock-order fix; strict priority starves, aging bounds the wait; pool starvation | unforced retries; fair vs unfair lock counts (starvation did **not** reproduce) |
| `06_parking_lot` | 0 invariant violations over 8 gates × 100,000 ops | negative-control violations |
| Python, Go, C++ | locked versions | unsafe counters; Go `-race` output; C++ `-O0` vs `-O2` |

Not run, or run and not conclusive:

* ThreadSanitizer: the binary crashed at startup on this macOS (exit 139), so no TSan output is shown
* non-atomic `long`/`double` tearing, double-checked locking without `volatile`, `identityHashCode` ties, writer starvation: stated as standard results, **not** demonstrated
* randomised back-off for livelock: described, not run
* the visibility result depends on the JIT; it is a demonstration, not a proof

Where this module **differs from the parent README's Phase 4 text** (the parent was not edited):

* **Wrong or inconsistent**
  * "C++ maps ~1:1 onto every bullet above" vs the table in the same section, which lists no std concurrent map and a hand-rolled blocking queue
  * the Defog Tech link `watch?v=6Oo-9Can3H8` is a "Series" in the Java table and an "Introduction" in problem 21; one video link either way (not fetched)
* **Misleading as written**
  * Python: "GIL makes this largely moot" and "threads give correctness-under-shared-state". Read as "the GIL protects you", it is false: a Python read-modify-write with a call in it lost updates here, and the repo's own lot double-books. (Read as "Python has no atomics API", it is fair)
  * "C++ ... has a real memory model, so it covers visibility/ordering *better* than Java": Java has had a formal memory model since Java 5 (from memory, not re-checked). They differ in kind: C++ makes a data race undefined behaviour and exposes finer ordering; Java defines racy behaviour
  * "Communicate by sharing memory → share memory by communicating": the Go proverb is *"Do not* communicate by sharing memory; instead, share memory by communicating"; the arrow drops the "do not" and reads as an instruction to do both

Checks run outside the repo (scripts kept in scratch, not stored): all 80 relative links and in-page anchors resolve; the 6 Mermaid diagrams parse (mermaid 10.9.3 `parse()`; **not rendered visually**); every Java snippet in this README appears verbatim in its source file.

**Previous module:** [Design Patterns 3 — Behavioral](../../03-design-patterns/03-behavioral/README.md)

**Next module:** [Concurrency 2 — Synchronization Primitives](../02-synchronization-primitives/README.md): the lock APIs that implement the fixes named here.
