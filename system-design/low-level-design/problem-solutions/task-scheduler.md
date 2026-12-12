# Task Scheduler — Thought Tree (with LLD-tool retrieval)

🔙 [Back to LLD Problem Solutions](./README.md) · [Back to the tool catalog](../tool-catalog.md)

> **Problem (verbatim, thin)**: "Design a task scheduler / cron job engine (Quartz-lite)."

---

## Seed — observe, don't abstract

> "Before any class, what *does* a task scheduler do? A caller hands it a task and a time — or a recurring pattern such as a cron string. The scheduler keeps every task ordered by when it is next due, and when the soonest one comes due it runs it — on a worker, so the caller is never blocked. A recurring task, once it has run, does not vanish: it *re-arms* itself for its next occurrence. So the verbs are **schedule** (store with a due time), **pick next-due** (find the soonest), **execute** (run it on a worker), and **reschedule** (re-arm the recurring ones). And the central object is the **scheduled task** — a time-stamped unit the scheduler repeatedly finds the soonest of and runs."

Two things to hold: **pick next-due** is a repeated "find the minimum" over a set that changes every tick, and **reschedule** is the re-arm that turns a one-shot into recurring work.

---

## The thought stream (with tool retrieval)

### Thought 1 — "pick next-due" is a repeated find-minimum → a min-heap

> "'Pick the next-due task' is not a one-off lookup. It is the *hot path*: the scheduler finds the soonest task, runs it, and immediately looks again — forever. Scanning the whole list every tick is O(n) per firing, and the set mutates constantly as tasks are added, run, and re-armed."

**Clarifying question #1 — "How do we keep the soonest task cheaply reachable at all times?"**

*Observation that birthed it:* "pick next-due" is a repeated find-minimum over a mutating set, and it sits on the critical path.

**The fork:** keep a list and scan each time → O(n) per fire; keep tasks ordered by next-execution time → the soonest is always at the head.

🧰 **Retrieve: Min-Heap [L2]** — a `PriorityQueue` keyed on `nextExecutionTime`; the head is always the soonest task, `peek` is O(1), and `poll`/`offer` are O(log n).

### Thought 2 — executing must not block the scheduling loop → a thread pool

> "If the scheduler runs the task inline on its own thread, a slow job delays every job behind it — and the whole point of a scheduler is that one late task must not move the next task's deadline. The loop that watches the clock must stay on time."

**Clarifying question #2 — "Does the scheduler execute tasks itself, or hand them to workers?"**

*Observation that birthed it:* `execute` is variable-duration work, while `pick next-due` must keep a steady beat.

**The fork:** run inline → the loop stalls on a slow job; hand off to a pool → the loop pops the due task, submits it, and returns to the heap.

🧰 **Retrieve: thread pool [L3]** (+ **task queue [L2]**, and the surrounding **producer-consumer [L4]** shape) — an `ExecutionThreadPool` with a fixed worker set drains due tasks; the scheduling loop is the producer, the workers the consumers.

### Thought 3 — waiting for the next deadline without spinning → a timed wait

> "The heap's head is due at 10:00:05 and it is 10:00:01. The loop has nothing to do for four seconds — yet it must also notice *immediately* if someone schedules a task due sooner, because that new task becomes the head."

**Clarifying question #3 — "How does the loop wait for the next deadline without busy-spinning?"**

*Observation that birthed it:* the loop must block until the head's due time, but wake early when an earlier task arrives and becomes the head.

**The fork:** busy-poll the head → burns a core for nothing; timed wait → sleep until `head.nextExecutionTime − now`, signal when a new earlier head is inserted.

🧰 **Retrieve: condition variable [L1]** — the loop does a timed `wait`/`awaitNanos` on the head's remaining time, and `schedule()` signals it when an earlier task lands. (The JDK's `DelayQueue` [L2] folds this ordering + timed-wait into one structure.)

### Thought 4 — recurrence re-arms the task → the schedule is a strategy

> "'Reschedule' is where a scheduler stops being a one-shot timer. After a task fires, whether it has a next time — and what that next time is — depends on the schedule: a one-shot has none, a cron job has an infinite next-occurrence. The 'what happens next' rule is an algorithm the rest of the system must not hardcode."

**Clarifying question #4 — "Is a task one-shot or recurring — and is the recurrence rule fixed?"**

*Observation that birthed it:* `reschedule` means the next-due computation differs by schedule kind, and the kinds are open to change.

**The fork:** hardcode a `repeat` boolean → cannot express cron; a `Schedule` abstraction → each kind knows how to answer "when next?".

🧰 **Retrieve: Strategy [L4]** — a `Schedule` interface with `nextAfter(Instant lastFire)`; `OneTimeSchedule` returns "never", `CronSchedule` computes the next firing.

### Thought 5 — a cron string is a grammar → an interpreter

> "`0 0 9 * * MON-FRI` is not a value you can `if` against. It is a small language — five or six fields, each with `*`, ranges, lists, and steps — that must be parsed once and then *evaluated* to answer 'given the last firing, when is the next one?'. A regex or a `split` that returns a boolean cannot answer 'next occurrence'."

**Clarifying question #5 — "How do we turn a cron string into the next firing time?"**

*Observation that birthed it:* a cron expression is a grammar to parse and a next-occurrence query to evaluate, not a one-shot match.

**The fork:** ad-hoc string munging per query → brittle, and cannot compute "next"; a parser + evaluator → parse to a structure that answers `nextAfter(now)`.

🧰 **Retrieve: Interpreter [L4]** — `CronExpressionParser` parses the fields into field patterns and evaluates `nextAfter`; the `CronSchedule` strategy wraps it.

### Thought 6 — a task has phases → state

> "A scheduled task is not always runnable. It is waiting, then running, then done — and from any of those it can be cancelled, failed, or skipped. 'Cancel a task that already completed' is a no-op; 'run a cancelled task' is forbidden. What is legal depends on the phase."

**Clarifying question #6 — "Is a task a flag, or does it have phases with phase-specific rules?"**

*Observation that birthed it:* the task has a lifecycle, and cancel/retry behave differently per phase.

**The fork:** a `boolean done` → cannot distinguish cancelled from failed from completed; phases → each phase governs what actions are allowed.

🧰 **Retrieve: State [L4]** — a `TaskState` interface with `Pending` / `Running` / `Completed` / `Cancelled` / `Failed`; `ScheduledTask` delegates to its current state. (For a machine-coding round this may collapse to an **enum + guarded transitions [L1]**.)

### Thought 7 — the "what to run" is a stored object → a command

> "The scheduler must hold a task it has not yet run, hand it to a worker, and — for a recurring job — re-arm the *same* work for the next occurrence. It should not need to know what the task does, only that it can be invoked, stored, and invoked again."

**Clarifying question #7 — "How does the scheduler store and re-invoke arbitrary work?"**

*Observation that birthed it:* the work is a request that must be stored, queued, and replayed — a request turned into an object.

**The fork:** the scheduler calls caller functions directly → couples to every job's signature; wrap the work in a command object → a uniform `run()` the pool can invoke.

🧰 **Retrieve: Command [L4]** — a `Task` (a `Runnable` / `Callable` [L1]) wrapped by `ScheduledTask`; the scheduler queues the command and the pool executes `run()`, so re-arm just re-queues the same command.

### Thought 8 — the heap is shared state → a thread-safe structure

> "`schedule`, `cancel`, and `take-due` all touch the same heap from different threads — a caller scheduling while the loop pops while a cancel lands. A plain heap with two writers races; and `cancel` is a check-then-act: find the task, then remove it, in one atomic step."

**Clarifying question #8 — "Single-threaded, or concurrent?"**

*Observation that birthed it:* the heap is shared mutable state, and pop/cancel are check-then-act on it.

**The fork:** single-threaded → no guard; concurrent → a thread-safe ordered queue, or a lock around the heap.

🧰 **Retrieve: `PriorityBlockingQueue` [L2]** (or **`DelayQueue` [L2]**) **+ `synchronized` / `ReentrantLock` [L1]** — atomic take-lowest and cancel; a plain `PriorityQueue` shared across threads needs an external lock to be safe.

---

## The collapse: tree → class diagram

```mermaid
classDiagram
    class Task {
        <<interface>>
        +run() void
    }

    class Schedule {
        <<interface>>
        +nextAfter(Instant lastFire) Instant
    }
    class OneTimeSchedule
    class CronSchedule
    Schedule <|.. OneTimeSchedule
    Schedule <|.. CronSchedule

    class CronExpressionParser {
        +parse(String expr) CronSchedule
    }
    CronSchedule ..> CronExpressionParser

    class ScheduledTask {
        -String id
        -Task task
        -Schedule schedule
        -Instant nextExecutionTime
        -TaskState state
        +isDue(Instant now) boolean
        +rearm() void
    }
    ScheduledTask o-- Task
    ScheduledTask o-- Schedule
    ScheduledTask o-- TaskState

    class TaskState {
        <<interface>>
    }
    class PendingState
    class RunningState
    class CompletedState
    class CancelledState
    TaskState <|.. PendingState
    TaskState <|.. RunningState
    TaskState <|.. CompletedState
    TaskState <|.. CancelledState

    class ExecutionThreadPool {
        -BlockingQueue~Task~ queue
        -int size
        +execute(Task) void
    }

    class TaskScheduler {
        -PriorityQueue~ScheduledTask~ dueTasks
        -ExecutionThreadPool pool
        +schedule(Task, Schedule) String
        +cancel(String id) boolean
        +run() void
    }
    TaskScheduler *-- ScheduledTask : "heap, keyed by nextExecutionTime"
    TaskScheduler *-- ExecutionThreadPool
```

---

## Tool-composition summary

| Fork | Tool retrieved | Level | Why *this* tool |
|---|---|---|---|
| pick next-due is a repeated find-minimum | **Min-Heap** (`PriorityQueue`) | L2 | the head is always the soonest task |
| execution must not block the loop | **thread pool** (+ task queue) | L3 / L2 | fixed workers drain due tasks; loop stays on time |
| the loop waits for the head's deadline | **condition variable** | L1 | timed wait; wake on an earlier head |
| recurrence is swappable | **Strategy** | L4 | one-shot vs cron behind one `Schedule` interface |
| a cron string is a grammar | **Interpreter** | L4 | parse the fields once, evaluate `nextAfter` |
| a task has phases | **State** | L4 | cancel/retry behave differently per phase |
| store and re-invoke arbitrary work | **Command** | L4 | the task is a queueable, replayable object |
| the heap is shared state | **`PriorityBlockingQueue`/`DelayQueue`** + lock | L2 / L1 | atomic take-lowest and cancel |

---

## Rote traps to avoid

- ❌ Opening with "we'll use a `PriorityQueue` + a thread pool" before observing *why* (a repeated find-minimum, and a loop that must not stall).
- ❌ Running the task inline on the scheduler thread — one slow job delays every deadline behind it.
- ❌ Busy-polling the heap head — the loop must timed-wait on the next deadline, not spin.
- ❌ Treating cron as a boolean `matches(now)` — a scheduler needs *next occurrence*, so the expression must parse to something that answers `nextAfter`, not "is it time now?".
- ❌ A bare `PriorityQueue` shared by the schedule/cancel/execute threads — it is shared mutable state; it needs a lock or a `PriorityBlockingQueue`.
- ❌ Forgetting re-arm — a recurring task that fires once and dies is just a delayed one-shot; the schedule owns the next occurrence.
