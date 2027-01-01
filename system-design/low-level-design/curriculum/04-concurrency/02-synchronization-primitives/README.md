# Concurrency 2 · Synchronization Primitives

> **Module question:** Given state that several threads share, which primitive do you reach for, and what exactly does it guard, count, or wait for?
> **Cross-cutting threads:** Failure modes · Tradeoff ledger
> **Domain spine:** The parking lot (slot table, entry gates, occupancy dashboard), the same spine as the [OOP](../../00-oop-foundations/README.md) and [SOLID](../../01-solid-principles/README.md) modules.
> **Language:** Java ([java/](java/)). C++, Python and Go appear only in collapsible notes, where their behaviour differs enough to matter.

This is the second module behind **Phase 4** of the [LLD coursework](../../../README.md#phase-4-concurrency-thread-safety--state-synchronization). It starts where [Concurrency 1 · Thread fundamentals](../01-thread-fundamentals/README.md) stops: races, atomicity, visibility and deadlock are *defined* there; here you **pick the tool**.

* Not here
  * deadlock theory → [Concurrency 1](../01-thread-fundamentals/README.md)
  * atomics and CAS → [Concurrency 3](../03-lock-free-concurrency/README.md)
  * `ConcurrentHashMap`, `BlockingQueue` → [Concurrency 4](../04-concurrent-data-structures/README.md)
  * the full bounded buffer and a thread-safe LRU → [Concurrency 5](../05-classic-concurrency-patterns/README.md)

**Runnable code** lives in [java/](java/): one folder per section, each with a `Main` that prints what it observed and asserts what must always hold.

| Section | Demonstrated in |
| :--- | :--- |
| 1 · `synchronized` | [java/01_synchronized](java/01_synchronized/Main.java) |
| 2 · `ReentrantLock` | [java/02_reentrant_lock](java/02_reentrant_lock/Main.java) |
| 3 · `ReentrantReadWriteLock` | [java/03_read_write_lock](java/03_read_write_lock/Main.java) |
| 4 · `Semaphore` | [java/04_semaphore](java/04_semaphore/Main.java) |
| 5 · `CountDownLatch`, `CyclicBarrier` | [java/05_latch_barrier](java/05_latch_barrier/Main.java) |
| 6 · wait/notify, `Condition` | [java/06_wait_notify_condition](java/06_wait_notify_condition/Main.java) |
| Worked example | [java/07_parking_lot](java/07_parking_lot/Main.java) |

Run any example from its folder: `javac -Xlint:all -d out Main.java && java -cp out Main`

**How to read the numbers.** Races are nondeterministic.
* A **"before"** run only *prints* what it saw. It never asserts that a race happened.
* An **"after"** run *asserts* a property that holds on every run (for example "highest number inside is at most N").
* Every number below is from this machine (JDK 17, 12 cores) and will differ on yours.
* A **†** marks a statement taken from the Javadoc that no code here demonstrates.

---

## Contents

1. [Opening scene](#opening-scene--the-lot-that-sold-slot-17-twice)
2. [Which primitive do I need?](#which-primitive-do-i-need)
3. [`synchronized`](#1-synchronized-the-built-in-mutex)
4. [`ReentrantLock`](#2-reentrantlock-the-explicit-mutex)
5. [`ReentrantReadWriteLock`](#3-reentrantreadwritelock-many-readers-or-one-writer)
6. [`Semaphore`](#4-semaphore-at-most-n-at-once)
7. [`CountDownLatch` and `CyclicBarrier`](#5-countdownlatch-and-cyclicbarrier-wait-for-an-event)
8. [wait/notify and `Condition`](#6-waitnotify-and-condition-wait-for-state)
9. [Cross-language mapping](#7-cross-language-primitive-mapping)
10. [Worked example: the parking lot](#worked-example-the-parking-lot-spine)
11. [Design exercise](#design-exercise)
12. [Sources](#sources)

---

## Opening scene — the lot that sold slot 17 twice

Friday, 18:02. Two gate threads call `park()` for two different cars. Both scan the slot table, both see slot 17 free, both write their plate there, both print a ticket for slot 17.

* No exception and no log line
* The board says 99 of 100 full while 100 cars are inside, and one driver finds a stranger in their slot

A teammate marks every `ParkingLot` method `synchronized`. Three new problems arrive:

* 50 dashboard screens poll `occupied()` and queue up *behind the gates*
* `if (!lot.isFull()) lot.park(...)` still throws "full" at the last slot: each call is safe, **the pair is not**
* a monitoring library runs `synchronized (lot) { slowHttpCall(); }` and every gate freezes

> **Failure mode (the module in one line):** treating "thread-safe" as "add `synchronized` somewhere", instead of choosing the primitive by the *shape* of the problem (exclusion, sharing, counting, waiting) and guarding the **whole** invariant.

---

## Which primitive do I need?

| You need... | Primitive | The non-obvious trigger | Classic silent failure | § |
| :--- | :--- | :--- | :--- | :-: |
| One thread at a time in a short section | `synchronized` on a **private** object | A check followed by an act, or an invariant over 2+ fields | Locks `this`; only the writers lock | [1](#1-synchronized-the-built-in-mutex) |
| The same, plus *give up*, *time out*, *be cancellable*, *fair*, or *several wait queues* | `ReentrantLock` | "What if the holder is slow or stuck?" | An exception skips `unlock()` | [2](#2-reentrantlock-the-explicit-mutex) |
| Many readers, rare writers | `ReentrantReadWriteLock` | Reads dominate **and** a read takes real time | A "read" that mutates; read-to-write upgrade | [3](#3-reentrantreadwritelock-many-readers-or-one-writer) |
| At most **N** at once, or a pool of N interchangeable things | `Semaphore` | The limit is a **count**, not an owner | `release()` without a matching `acquire()` raises the limit | [4](#4-semaphore-at-most-n-at-once) |
| Wait until N events have happened, once; or release everyone together | `CountDownLatch` | The waiter needs an *event*, not a lock | A worker dies before `countDown()`; the waiter hangs | [5](#5-countdownlatch-and-cyclicbarrier-wait-for-an-event) |
| N threads wait for **each other**, round after round | `CyclicBarrier` | Phases of work | One timeout breaks every party | [5](#5-countdownlatch-and-cyclicbarrier-wait-for-an-event) |
| Block until a **state predicate** holds | `wait/notify` or `Condition` | You wait for *state*, not for an event | `if` instead of `while`; the wrong waiter is woken | [6](#6-waitnotify-and-condition-wait-for-state) |

**Not a lock problem** (check these first):

| Situation | Use | Where |
| :--- | :--- | :--- |
| Nothing needs to be shared | immutability, one owner per object | [Concurrency 1](../01-thread-fundamentals/README.md) |
| One counter or flag | an atomic | [Concurrency 3](../03-lock-free-concurrency/README.md) |
| A shared map or hand-off queue | a concurrent collection | [Concurrency 4](../04-concurrent-data-structures/README.md) |

---

## 1. `synchronized`: the built-in mutex

**Definition.** One thread at a time may hold a given object's **monitor**. Code guarded by the same monitor runs serially, and a thread that takes the monitor sees the writes of the previous holder (visibility → [Concurrency 1](../01-thread-fundamentals/README.md)).

* **Trigger:** a **check followed by an act** on shared state (`if free then assign`), or an invariant that spans more than one field. A single variable is an atomic's job.
* **Naive:** no lock around the scan-and-assign ([run](java/01_synchronized/Main.java), part A)

  ```java
  // BEFORE: two threads both pass the check
  if (slots[i] == null) { slots[i] = plate; return i; }

  // AFTER: the whole scan-and-assign is one critical section, behind a private lock
  synchronized (lock) { /* same loop */ }
  ```

  * 8 threads park 500 cars each into 4000 slots
  * before: 4000 tickets but only 3116 distinct slots (884 double-booked); four runs gave 148 to 884
  * after: 4000 tickets, 4000 distinct slots (asserted)

What each form locks (checked with `Thread.holdsLock`):

| Form | Monitor held |
| :--- | :--- |
| instance `synchronized` method | `this` |
| `static synchronized` method | the `Class` object (a **different** monitor) |
| `synchronized (obj) { }` | `obj` |

### Rules people get wrong

* **Every method being `synchronized` does not make a *sequence* atomic** (part B)
  * `if (!lot.isFull()) lot.parkOrThrow(...)`: two threads pass the check, one throws
  * 20,000 duels for the last slot, with a `Thread.yield()` between check and act: it threw in 10,277 to 12,652 of them
  * **without** the yield it threw in 0 of 20,000 in each of three runs. **Rare is not absent.**
  * fix: expose **one atomic operation**, `tryPark`, whose "full" answer is `-1`, not an exception
* **Lock a private object, not `this`** (part C)
  * anyone holding a reference can write `synchronized (lot)`
  * outsider holds `lot`: `park()` on a `this`-locked class is `BLOCKED`; on a privately-locked class it completes
  * this is encapsulation ([OOP §1](../../00-oop-foundations/README.md#1-abstraction-and-encapsulation)) applied to your locking policy: the lock is a private detail, not part of the class's API
  * exception: a class that **documents** "lock on me" as its protocol (the synchronized collection wrappers do this for iteration†)
* **Reads take the same lock.** An unlocked reader gets neither visibility nor a consistent view ([§3, part C](#3-reentrantreadwritelock-many-readers-or-one-writer))
* **Never lock on** a string literal, a boxed number, or a field you reassign
  * `"LOCK"` literals in two unrelated classes are **one** monitor, and so are small boxed `Integer`s (both checked)
  * a monitor belongs to an object, not to a field name
* **Keep it short, and call nothing you do not own while holding it** (listeners, callbacks, I/O). That is how a stall becomes a deadlock → [Concurrency 1](../01-thread-fundamentals/README.md)
* It **is reentrant**: a `synchronized` method may call another on the same object (checked)

<details>
<summary><b>Reentrancy is a Java thing:</b> a straight port to C++, Python or Go can deadlock</summary>

* **Python:** a second `Lock.acquire(timeout=0.2)` by the holder returned `False`; `RLock` returned `True` (run)
* **Go:** `Mutex.TryLock()` by the holder returned `false` (run). Go has no reentrant mutex
* **C++:** locking a `std::mutex` you already hold is undefined behaviour†; `std::recursive_mutex` exists
* **Porting rule:** a locked method that calls another locked method needs a split: a public method that locks, and a private helper that assumes the lock is held

</details>

> **Tradeoff (the ledger entry):** `synchronized` costs blocking with no timeout, no `try`, and a monitor that is easy to widen by accident; accepted as the **default** because it unlocks itself (it cannot leak) and is the shortest to read. On JDK 21 to 23, blocking inside it could pin a virtual thread's carrier; JEP 491 removed that in JDK 24 (stated from memory, not run: JDK 17 here).

---

## 2. `ReentrantLock`: the explicit mutex

**Definition.** The same mutual exclusion and reentrancy as `synchronized`, but as an **object** you lock and unlock yourself. In exchange: `tryLock`, timeouts, interruptible waits, optional fairness, several `Condition`s.

* **Trigger:** **"what if the holder is slow or stuck?"** If the right answer is *give up*, *report busy* or *stay cancellable*, `synchronized` cannot say it
* **Spine:** the payment kiosk takes one card at a time; if it is busy for 2 s, send the driver to another lane

```java
lock.lock();                       // outside the try
try { /* work */ } finally { lock.unlock(); }
```

* **Naive:** `lock(); work(); unlock();` ([run](java/02_reentrant_lock/Main.java), part A)
  * one declined card throws; `unlock()` never runs
  * `isLocked()` stays `true` forever and another thread's `tryLock(100 ms)` returns `false`
  * after the `finally` fix the lock is free and other threads can charge

| | `synchronized` | `ReentrantLock` |
| :--- | :--- | :--- |
| Release | automatic | you, in `finally` |
| Give up | no | `tryLock()`, `tryLock(timeout)` |
| Waiting thread can be interrupted | no: the flag is set, the thread stays `BLOCKED` | `lockInterruptibly()` |
| Thread-dump state while waiting | `BLOCKED` | `WAITING` |
| Wait queues | one per monitor | any number of `Condition`s |
| Fairness | none | optional |

The last four rows are measured in part C.

### Rules people get wrong

* **`lock()` goes *before* the `try`**
  * inside the `try`, a failed `lock()` runs `finally`, which unlocks a lock you do not hold
  * `unlock()` without holding throws `IllegalMonitorStateException` (checked)
* **One `unlock()` per `lock()`** (part D)
  * two `lock()` calls give `getHoldCount() == 2`; after one `unlock()` it is **still held** and another thread cannot get it
  * reentrancy is why `park()` may call `isFull()`, which locks again, without deadlocking itself
* **`tryLock(timeout)` returns a boolean: unlock only if it said `true`**
  * on a busy kiosk it returned `false` after about 55 ms for a 50 ms timeout (part B)
* **Fairness is about queue order, not speed** (part E)
  * `new ReentrantLock(true)` serves the longest waiter first
  * 4 threads, 300 ms, an *empty* critical section: non-fair did 43 and 44 million acquisitions; fair did 76 thousand and 55 thousand
  * the non-fair threads were not starved in those runs (each within 8% of the others)
  * use it when starvation is observed, not by default; an untimed `tryLock()` ignores fairness and `tryLock(0, SECONDS)` honours it†
* **Read thread dumps knowing the difference:** a thread parked on a `Lock` shows `WAITING`, not `BLOCKED`. "No `BLOCKED` threads" does not mean "no lock contention"

> **Tradeoff (the ledger entry):** `ReentrantLock` costs a manual `unlock()` discipline and more code; accepted only when you need `tryLock`, timeouts, interruption, fairness or several conditions, and `synchronized` otherwise.

---

## 3. `ReentrantReadWriteLock`: many readers or one writer

**Definition.** Two locks over one resource: the **read lock** is shared (any number of holders), the **write lock** is exclusive.

* **Trigger:** reads dominate **and** a read takes real time (scanning the slot table for a dashboard)
  * if the section is a few nanoseconds, a plain lock is simpler and often as fast; the Javadoc says the benefit depends on read/write ratio, section length and contention†. **Measure.**
* **Spine:** the occupancy dashboard reads the table; gates write it

| Holder → wants ↓ | read | write |
| :--- | :--- | :--- |
| nobody | yes | yes |
| readers | **yes** | wait |
| a writer | wait | wait |
| *same thread* holds read | yes (reentrant, even with a writer queued) | **never: no upgrade** |
| *same thread* holds write | yes (this is **downgrade**) | yes (reentrant) |

* **Readers really share** ([run](java/03_read_write_lock/Main.java), part A): three threads meet at a barrier *while holding* the lock
  * on the read lock all three get in
  * on a plain lock or the write lock they cannot, and the barrier never fills

**Two naive versions, both common** (parts C and D)

* "Only writers need a lock; readers just look"
  * 1 writer doing 200,000 park/leave cycles, 3 readers checking "count equals the number of plates listed"
  * readers without the read lock saw **343,776** and **411,901** inconsistent snapshots (two runs); with the read lock, **0**
  * a reader needs the lock for a **consistent view**, not only for visibility
* "`get()` only reads, so the read lock will do"
  * 4 threads × 100,000 hit-count updates under the *read* lock: 318,400 and 343,452 of 400,000 counted
  * under the write lock: 400,000, asserted

### Rules people get wrong

* **A "read" that mutates is a write.** Hit counters, `lastAccessed`, and the LRU reorder-on-`get` all qualify → the LRU cache in [Concurrency 5](../05-classic-concurrency-patterns/README.md)
* **No upgrade.** Holding the read lock, `writeLock().tryLock(200 ms)` returned `false`
  * a plain `lock()` would wait for *yourself* forever
  * release the read lock, take the write lock, then **recheck** the condition: the state may have changed in between
* **Downgrade works:** take the read lock, *then* release the write lock (checked). Other readers may enter, other writers may not
* **Only the write lock has `Condition`s:** `readLock().newCondition()` throws `UnsupportedOperationException` (checked)
* **Ordering under contention:** non-fair mode leaves the order unspecified; fair mode serves in arrival order†
* `StampedLock` (optimistic reads, not reentrant) is the next step when this is still too slow; not covered here

<details>
<summary><b>Python:</b> there is no read-write lock in the standard library</summary>

* `threading` has no name containing `rw`, `readwrite`, `shared`, `latch` or `countdown` (checked on 3.13.3)
* Readers-writers in Python means a third-party package, or building it from a `Condition` plus counters
* The GIL does **not** substitute for a lock: it serialises single bytecodes, not your invariants. `self.n += 1` compiles to separate load, add and store steps (checked with `dis` on 3.13.3)

</details>

<details>
<summary><b>C++:</b> <code>std::shared_mutex</code> (C++17) matches the Java semantics, minus upgrade</summary>

* Take it with `std::shared_lock` for readers and `std::unique_lock` / `std::lock_guard` for the writer
* Three readers met inside together while holding shared ownership; a writer's `try_lock()` from another thread returned `false` while a reader held it (run, C++20, Apple clang 17)
* There is no upgrade here either
* It is not reentrant: a thread must not lock it again while holding it†

</details>

<details>
<summary><b>Go:</b> <code>sync.RWMutex</code> forbids recursive read locking</summary>

* In Java a thread holding the read lock may re-enter it even with a writer queued (checked)
* In Go, once a writer is waiting, **new** `RLock` calls block, including from a goroutine that already holds a read lock. With a writer queued, `TryRLock()` returned `false` (run)
* So Go code that takes the read lock in a function and again in a helper it calls can deadlock when a writer arrives
* No upgrade or downgrade either

</details>

> **Tradeoff (the ledger entry):** the read-write lock costs harder rules (no upgrade, "reads" that must really be reads) and per-acquire overhead; accepted only where reads dominate **and** are long enough to be worth sharing, and only after measuring against a plain lock.

---

## 4. `Semaphore`: at most N at once

**Definition.** A counter of **permits**. `acquire()` takes one (blocking at zero), `release()` returns one. **A permit has no owner.**

* **Trigger:** the limit is a **count of interchangeable things**: slots in the lot, database connections, concurrent calls to a rate-limited API
  * a mutex is a semaphore of 1; a semaphore is "up to N"
* **Spine:** `Semaphore(capacity)` is the lot's admission control, and `tryAcquire()` is "lot full" without waiting
* **Naive:** a hand-rolled counter (`if (inside < N) inside++`) ([run](java/04_semaphore/Main.java), part A)
  * limit 3, 8 threads: the highest number **actually inside** was **8** in all three runs
  * with `Semaphore(3)`: never above 3 (asserted)
* **Positive proof (part B):** with 3 permits, 3 threads were inside at once, the 4th was refused immediately, a timed attempt gave up, and all permits came back

### Rules people get wrong

* **Release only what you acquired, and always release it**

  ```java
  if (!permits.tryAcquire()) return false;        // refused: there is nothing to release
  try { /* work */ } finally { permits.release(); }
  ```

  * `try { tryAcquire(); ... } finally { release(); }` also releases when the acquire **failed**
  * part C: `Semaphore(1)`, one car inside, one refused car "released" → another car got in: two cars inside a lot of capacity 1
* **Nothing enforces the initial count.** `release()` just adds a permit; there is no upper bound
* **A `Semaphore(1)` is not a mutex** (part D)
  * no owner: a different thread released the permit and it worked; `ReentrantLock.unlock()` from a non-owner threw
  * not reentrant: the same thread cannot take it twice
  * so use it as a mutex only when you *want* hand-off between threads
* **Order matters when permits and state move together**
  * the lot must **clear the slot, then release the permit**
  * release first and a newcomer holds a permit, finds no free slot, and the invariant breaks: about **1 million** times in 300 ms with four hammering threads ([worked example](#worked-example-the-parking-lot-spine))
* Fair mode exists; `tryAcquire()` barges even then†

<details>
<summary><b>Go, Python, C++:</b> the same idea, three different guard rails</summary>

* **Go:** a buffered channel is the semaphore (`sem <- struct{}{}` to acquire, `<-sem` to release). 50 goroutines on `n = 3`: highest inside **3**, clean under `-race` (run)
* **Python:** `threading.BoundedSemaphore` raises `ValueError` if released more than acquired (run); plain `Semaphore(2)` released three times without an acquire silently reached 5 (run). **That is exactly the leak above, caught.**
* **C++20:** `std::counting_semaphore<3>` takes the *maximum* as a template argument (`max()` returned 3, run); releasing past it breaks a precondition†

</details>

> **Tradeoff (the ledger entry):** a semaphore costs the lack of an owner (no reentrancy, no protection against over-release); accepted because "at most N" is the exact shape of the problem and any thread may hand a permit back.

---

## 5. `CountDownLatch` and `CyclicBarrier`: wait for an event

**Definition.** A **latch** holds a count. `await()` blocks until it reaches 0; `countDown()` decrements it. **One-shot:** once open, it stays open.

* **Trigger:** a thread must wait for an **event**, not for a lock
  * *start gun* (count 1): release all gates together
  * *done latch* (count N): the end-of-day report waits for all N gates
  * it guards **no data**; it only orders events
* **Naive:** `Thread.sleep(20)` and "that should be enough" ([run](java/05_latch_barrier/Main.java), part A): the report printed with **0 of 4** gates finished
* **Fix (part B):** a start latch and a done latch
  * the workers wrote a **plain** array; after `await` returned `true` the report saw all four values (total 1000, asserted)
  * Javadoc: everything before `countDown()` *happens-before* the return of `await()`; that is why a plain array is safe here†

| | `CountDownLatch` | `CyclicBarrier` |
| :--- | :--- | :--- |
| Who waits | the waiters wait for **N events** | the **N parties** wait for each other |
| Reusable | **no** | yes, every round |
| Typical use | start gun, "all done" | phased work: everyone finishes phase 1 before anyone starts phase 2 |

### Rules people get wrong

* **`countDown()` in `finally`, and `await(timeout)` with its boolean checked** (part C)
  * a gate that throws before `countDown()` leaves the count stuck at 1; `await(300 ms)` returned `false`, and a bare `await()` would hang forever
  * with `countDown()` in `finally` the latch opened and the crash was recorded separately
* **One-shot** (part D): extra `countDown()` calls are ignored, an open latch stays open, and there is **no `reset()`**. Need another round? New latch, or a barrier
* **A barrier is only as patient as its least patient party** (part E)
  * 3 threads × 3 rounds on **one** barrier: nobody ran ahead, and the barrier action ran 3 times
  * one party's timeout broke the barrier: the other party got `BrokenBarrierException` and `isBroken()` was `true` (it stays so until `reset()`†)
* `Phaser` handles a changing number of parties; not covered

> **Tradeoff (the ledger entry):** latches are one-shot and hang the waiter if a worker never counts down; accepted because "wait for N things" without join bookkeeping is simple, as long as `countDown()` sits in `finally` and `await` has a timeout.

---

## 6. wait/notify and `Condition`: wait for state

**Definition.** Block a thread until a **predicate about shared state** is true. The thread holds the lock; `wait()` / `await()` **atomically releases it and sleeps**; on wake-up it must **re-acquire the lock** before it returns.

```mermaid
flowchart LR
    A["holds lock,<br/>checks predicate"] -- "false: wait() releases the lock" --> B["asleep in the wait-set"]
    B -- "notify, signal or spurious wake-up" --> C["queued to re-acquire the lock"]
    C -- "lock re-acquired" --> A
    A -- "true" --> D["proceeds, still holding the lock"]
```

* **Trigger:** you wait for **state** ("a slot is free"), not for an event
  * the state is a plain count of permits → use a `Semaphore` ([§4](#4-semaphore-at-most-n-at-once))
  * the state is "the queue is not empty" → use a `BlockingQueue` ([Concurrency 4](../04-concurrent-data-structures/README.md))
  * the predicate is custom (two fields, or "on duty **and** a car is waiting") → this section
* **Naive:** `if (free == 0) wait(); free--;` ([run](java/06_wait_notify_condition/Main.java), part B)
  * two drivers asleep, **one** slot freed, `notifyAll()` wakes **both**; neither rechecks
  * observed free-slot count: **-1** in all three runs
  * with `while (free == 0) wait();` exactly one parked, the other went back to sleep, and the lowest free count ever was **0** (asserted)

### Rules people get wrong

* **`while`, never `if`.** A wake-up only means "look again"
  * another thread may have taken the slot first (shown above), and spurious wake-ups are allowed†
* **Hold the lock to wait or signal.** `wait()` / `notify()` outside `synchronized`, and `await()` / `signal()` without `lock()`, all threw `IllegalMonitorStateException` (part A)
* **Set the state under the lock *before* you signal.** The predicate persists; a signal does not (a `notify` with nobody waiting is lost†)
* **`notify()` wakes one *arbitrary* waiter.** One monitor has **one** wait-set, so with two kinds of waiter it can wake the wrong one (part C)
  * setup: a gate waiter had waited longest, a slot waiter second, then a slot was freed with `notify()`
  * HotSpot 17 woke the gate waiter; the slot waiter stayed asleep. Observed in all three runs, and the spec leaves the choice open
  * fix 1: `notifyAll()`; each waiter rechecks its own predicate (asserted)
  * fix 2: **one `Condition` per predicate** on one lock; `signal()` reaches only the threads that care, and the gate waiter was never involved (asserted)
* **`wait` releases only the lock it waits on.** Any other lock you hold stays held while you sleep → [Concurrency 1](../01-thread-fundamentals/README.md) (deadlock)
* **Timed waits: loop on the *remaining* time.** `awaitNanos` returns what is left, so a wake-up does not restart the full timeout (part D: gave up after about 103 ms for a 100 ms budget)
* The complete bounded buffer, with `notFull` and `notEmpty` conditions, is in [Concurrency 5](../05-classic-concurrency-patterns/README.md)

<details>
<summary><b>Python, C++ and Go:</b> the predicate form removes the <code>if</code> bug</summary>

* **Python:** `Condition.wait_for(predicate)` runs the loop for you (called, returned `True`)
* **C++:** `cv.wait(lock, predicate)` does the same†
* **Go:** `sync.Cond.Wait()` has no predicate form; you write the `for` loop yourself†

</details>

> **Tradeoff (the ledger entry):** wait/notify and `Condition` cost a predicate loop and signalling discipline that are easy to get subtly wrong; accepted only when no higher-level blocking structure (`Semaphore`, `BlockingQueue`) already expresses the wait.

---

## 7. Cross-language primitive mapping

Carried over from the [parent's table](../../../README.md#cross-language-primitive-mapping), rows for this module only; atomics, maps, queues and pools belong to Concurrency 3 to 5. **Cells where I added a caveat are marked ⚠️**; the reasons follow the table.

| Concept | Java | C++ | Python | Go |
| :--- | :--- | :--- | :--- | :--- |
| Basic mutual exclusion | `synchronized`, `ReentrantLock` (both reentrant) | `std::mutex`, `std::recursive_mutex` ⚠️ | `threading.Lock`, `RLock` ⚠️ | `sync.Mutex` ⚠️ |
| Read-write lock | `ReentrantReadWriteLock` | `std::shared_mutex` | *(none built-in)* | `sync.RWMutex` ⚠️ |
| Semaphore | `Semaphore` | `std::counting_semaphore` | `threading.Semaphore`, `BoundedSemaphore` ⚠️ | buffered `chan struct{}` |
| Latch / barrier | `CountDownLatch`, `CyclicBarrier` | `std::latch`, `std::barrier` | `threading.Event` ⚠️, `Barrier` | `sync.WaitGroup` ⚠️ |
| Condition variable | `Object.wait/notify`, `Condition` | `std::condition_variable` | `threading.Condition` | `sync.Cond` *(channels preferred)* |

* **Mutual exclusion:** the parent's cells are right but hide the porting trap: only Java's two and Python's `RLock` / C++'s `recursive_mutex` are reentrant. `Lock`, `sync.Mutex` and `std::mutex` are not (checked for Python and Go, see [§1](#1-synchronized-the-built-in-mutex))
* **Read-write:** `sync.RWMutex` forbids recursive read locking where Java allows it ([§3](#3-reentrantreadwritelock-many-readers-or-one-writer)). Python's "none" is correct (checked)
* **Semaphore (Python):** `BoundedSemaphore` is the one that guards against over-release ([§4](#4-semaphore-at-most-n-at-once))
* **Latch (Python):** `Event` is a flag, equal to a latch of count 1 only. There is no counted latch
* **Latch / barrier (Go):** `WaitGroup` is the latch only; the cell lists no barrier, and none exists
  * a negative counter **panics** (`Done()` below zero, run), where Java's extra `countDown()` is a silent no-op
  * C++20 `std::latch` counting below zero violates a precondition†
* **Unchanged:** the condition-variable row and the Java column, apart from the reentrancy note. C++20 types need `-std=c++20` (compiled with Apple clang 17)

<details>
<summary><b>Go:</b> channels or mutex? Use each for what it is for</summary>

* **Channel:** hand ownership of a value from one goroutine to another (pipelines, worker queues, "done" signals). A buffered channel is also a semaphore ([§4](#4-semaphore-at-most-n-at-once))
* **Mutex / RWMutex:** guard state several goroutines read and modify **in place**: a counter, a cache, the parking lot's slot table
* So the Go parking lot's slot table is a `sync.Mutex` or `sync.RWMutex` around a slice: **structurally the same as §1 and §3**. Reaching for a channel to protect it is the common over-use†
* The mutex-versus-channel guidance is community advice, not fetched; see the Verification note

</details>

---

## Worked example: the parking lot spine

Each primitive does the one job it is shaped for ([run](java/07_parking_lot/Main.java)).

```mermaid
flowchart LR
    SG["start latch"] -.-> G1["Gate 1"]
    SG -.-> G2["Gate 2"]
    G1 --> SEM["Semaphore(capacity)<br/>admission"]
    G2 --> SEM
    SEM --> TBL["slot table<br/>ReadWriteLock"]
    DASH["Dashboards"] -. "read lock" .-> TBL
    G1 -. "countDown when done" .-> DONE["done latch"]
    G2 -. "countDown when done" .-> DONE
```

| Job | Primitive | Why not another |
| :--- | :--- | :--- |
| At most N cars inside; "full" is a normal answer | `Semaphore` (`tryAcquire`) | A lock cannot count; wait/notify would hand-roll the count |
| Pick a free slot and write the plate | **write** lock | Exactly the check-then-act of [§1](#1-synchronized-the-built-in-mutex) |
| Dashboard reads a consistent table | **read** lock | Many readers, rare writers ([§3](#3-reentrantreadwritelock-many-readers-or-one-writer)) |
| A car waits up to *t* for a slot | `Semaphore.tryAcquire(t)` | No wait/notify loop needed |
| Start all gates together, know when all are done | two latches | Test harness only |

```java
Optional<Ticket> tryPark(String plate) {
    if (!freeSlots.tryAcquire()) return Optional.empty();   // full: answer, do not wait
    return Optional.of(assignSlot(plate));                  // holding a permit means a slot exists; write lock picks it
}

void leave(Ticket t) {
    /* write lock */ table[t.slot()] = null;                // 1. free the slot ...
    freeSlots.release();                                    // 2. ... THEN give the permit back
}
```

What the run shows:

* **Scene 1 (deterministic):** 3 cars fill a 3-slot lot; a 4th is refused at once and a timed attempt gives up; a thread blocked in `parkWithin(5 s)` (state `TIMED_WAITING`) was admitted **to the exact slot** that was freed
* **Scene 2 (observed):** `leave()` with the two steps swapped → "permit held but no free slot" **1,196,769**, **970,865** and **1,098,620** times in 300 ms (three runs)
* **Scene 3 (asserted):** 4 gates × 5,000 cars on 3 slots, 2 dashboards polling the table
  * highest number inside: **3**; double-booked slots: **0**; the highest count any dashboard saw: **3**
  * parked vs refused varies per run (e.g. 4401 / 15,599); only "parked + refused = 20,000" is asserted

The primitives stay `private` ([OOP §1](../../00-oop-foundations/README.md#1-abstraction-and-encapsulation)): callers see `tryPark`, `leave`, `snapshot`, never a semaphore. The lot has two jobs, **admission** and **slot assignment**, with one primitive each, which is [SRP](../../01-solid-principles/README.md#1-s--single-responsibility-principle-srp) applied to concurrency.

Where it still falls short:

* `snapshot()` copies the whole table under the read lock: fine for 3 slots, a design question for 10,000
* `leave(ticket)` trusts the ticket's slot; a forged ticket is rejected only by a plate comparison
* waiting cars are served in arbitrary order; `new Semaphore(n, true)` would give FIFO at a throughput cost (see [§2](#2-reentrantlock-the-explicit-mutex), part E)

---

## Design exercise

> *Paper-based. Think, then write.*

**Task.** The lot grows. For each requirement name **the primitive**, **the one fact in the requirement that decided it**, and **the neighbour you rejected**.

* **(a)** A payment kiosk takes one card at a time; if it is busy for 2 s the driver is sent to another lane
* **(b)** The SMS provider allows 3 calls in flight; an exit that cannot send within 1 s skips the SMS
* **(c)** A live board is read by 50 screens every 100 ms and updated on every park and leave
* **(d)** The end-of-day report must wait until all 4 gate threads have flushed their logs
* **(e)** A valet thread must sleep until "I am on duty **and** a car is waiting for me"

Then:

1. A teammate proposes "make every `ParkingLot` method `synchronized`". Give **two concrete ways** that still produces wrong results or stalls, and the change you would make for each.
2. Write the two steps of `leave()` in order. Say what a gate observes if you swap them, and which of the two (permits, table) is the source of truth.
3. The dashboard needs "occupied count" **and** "list of plates" from **one** consistent view. Why is calling `occupied()` and then `snapshot()` not enough, and what do you write instead?
4. For (a), write a one-paragraph ADR: why `tryLock(2 s)` and not `synchronized`, and what the caller does on `false`.

**Why this exercise matters.** In an interview the lock is rarely the hard part; the hard part is **saying why this primitive and not its neighbour**, and spotting the compound action ("check, then act") that a blanket `synchronized` leaves broken.

---

## Sources

Recorded for orientation. **None of these were fetched during this write-up** (see Verification note).

* Java SE API documentation (Javadoc) for `java.util.concurrent` and `java.util.concurrent.locks`: the statements marked † come from it, from memory
* [`java.lang.Object` API](https://docs.oracle.com/en/java/javase/21/docs/api/java.base/java/lang/Object.html), reused from the [OOP module](../../00-oop-foundations/README.md#sources): the `wait` / `notify` contract
* Goetz et al., *Java Concurrency in Practice*, and Bloch, *Effective Java* (3rd ed.), the concurrency chapter: named from memory, not in the parent's list
* Videos, reused from the Primary Study Resources under [Phase 4 in the parent README](../../../README.md#phase-4-concurrency-thread-safety--state-synchronization) (not watched):
  * Java: [Defog Tech - Java Concurrency & ExecutorService Series](https://www.youtube.com/watch?v=6Oo-9Can3H8), [codeWithAryan - Concurrency & Multithreading Complete LLD Course](https://www.youtube.com/watch?v=Rot2QnaUqBU)
  * C++: [Sahil Batra - Multi-Threading & Concurrency in C++](https://www.youtube.com/playlist?list=PL5AvXwmzg5S1DrsLiTH2HLnim0fiKXcQC), [Anthony Williams - An Introduction to Multithreading in C++20 (CppCon)](https://www.youtube.com/watch?v=A7sVFJLJM-A) (`latch`, `barrier`, `counting_semaphore`)
  * Python: [David Beazley - Understanding the Python GIL](https://www.youtube.com/watch?v=Obt-vMVdM8s), [Corey Schafer - Python Threading Tutorial](https://www.youtube.com/watch?v=IEEhzQoKtQU)
  * Go: [Rob Pike - Concurrency is not Parallelism](https://www.youtube.com/watch?v=oV9rvDllKEg), [Rob Pike - Go Concurrency Patterns](https://www.youtube.com/watch?v=f6kdp27TYZs), [Hitesh Choudhary - Race Condition in Golang](https://www.youtube.com/watch?v=4TCNUa-5wmI)

---

**Verification note:** Status **🟡 written**. This is a module-only write-up: no source was fetched and no memory-less verifier rounds were run.

* **Run:** all seven Java examples compile with `-Xlint:all` (JDK 17.0.21, macOS arm64, 12 cores) and pass their own asserts. The full suite ran about 30 times, 18 of them with six copies competing for the CPU, with no failed assert; each example takes 0.3 to 1.5 s. Each has a 60 s watchdog, daemon threads and join timeouts, so none can hang
* **Observed, not asserted:** every "before" number above is from one or a few runs on this machine. Two needed care: the check-then-act race in §1 part B showed **0 of 20,000** duels until a `Thread.yield()` widened the window (stated in the code), and the `notify()` choice in §6 part C is what HotSpot 17 happened to do
* **Cross-language claims were run in throwaway programs, not shipped:** Python 3.13.3 (`Lock`/`RLock`, no RW lock in `threading`, `BoundedSemaphore`, `wait_for`), Go 1.24.6 with `-race` (`Mutex.TryLock`, channel semaphore, `TryRLock` with a queued writer, `WaitGroup` panic), C++20 on Apple clang 17 (`shared_mutex` readers and writer exclusion, `counting_semaphore`). Statements marked † (including every C++ undefined-behaviour claim, `sync.Cond`, `std::condition_variable`, untimed `tryLock` barging, `StampedLock`) were **not** run. JEP 491 was not run either (needs JDK 24)
* **Parent table:** the cells marked ⚠️ above carry my caveats to the [parent's table](../../../README.md#cross-language-primitive-mapping); the parent itself was **not** edited. Two statements near it look wrong or misleading to me but are outside this module's topics: the "Python ... threads give correctness-under-shared-state" line (the GIL does not make `self.n += 1` atomic; its bytecode is separate load, add and store steps, checked with `dis`), and "a Go answer to thread-safe cache is structurally unlike the Java one" (community guidance, from memory, is mutex for state; see the Go note in §7)
* **Out of scope:** C++, Go and Python ports of the Java examples

**Previous module:** [Concurrency 1 · Thread Fundamentals](../01-thread-fundamentals/README.md)

**Next module:** [Concurrency 3 · Lock-Free Concurrency](../03-lock-free-concurrency/README.md)
