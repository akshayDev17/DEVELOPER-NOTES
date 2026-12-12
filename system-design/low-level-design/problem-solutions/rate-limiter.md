# Rate Limiter — Thought Tree (with LLD-tool retrieval)

🔙 [Back to LLD Problem Solutions](./README.md) · [Back to the tool catalog](../tool-catalog.md)

> **Problem (verbatim, thin)**: "Design a rate limiter (token bucket / leaky bucket / sliding window)."

---

## Seed — observe, don't abstract

> "Before a single class, what *does* a rate limiter do? A request arrives from some user, and the limiter answers one question — **may this request through?** — by spending from a **per-user budget** that **refills over time**: when the budget is spent it says *deny*, and as time passes the budget is topped back up. So the verbs are **allow/deny**, **refill**, and **track per user** — and the core object is a **per-user budget** that is spent and then replenished, never a single global counter."

Two things to hold: **allow/deny** and **refill** are the verbs, and the **per-user budget** is the stateful thing that changes over time.

---

## The thought stream (with tool retrieval)

### Thought 1 — the limiter decides, it does not do → it wraps the protected call

> "The limiter does not *do* the protected work — it decides *whether* the work runs. So it must sit **in front of** the protected call, look like the call it guards (same interface), and either forward it or refuse it. Baking the check inside every caller means every caller repeats 'check budget → call or reject'."

**Clarifying question #1 — "Does the limiter live *inside* each caller, or wrap the protected call?"**

*Observation that birthed it:* allow/deny is a *decision layered over* an existing operation, not a new operation of its own.

**The fork:** bake the check into each caller → duplicated; wrap it → a same-interface stand-in that forwards or declines.

🧰 **Retrieve: Decorator [L4]** — `RateLimitedService` implements the same interface as the protected service and holds one inside; `execute()` forwards when the budget allows and refuses when it does not. The forward-or-refuse is the *added behaviour*, and the caller never learns the limiter exists.

### Thought 2 — three named algorithms, one question → strategy

> "The problem names *three* algorithms — token bucket, leaky bucket, sliding window. They all answer the same question ('may this request through?'), but they keep different internal state and give different burst behaviour. So the algorithm is a **policy**, and the caller should not care which one is running."

**Clarifying question #2 — "Is the limiting algorithm fixed, or must it vary across token bucket / leaky bucket / sliding window?"**

*Observation that birthed it:* one question, three named answers — the algorithm is swappable.

**The fork:** hardcode one algorithm → can't switch and can't compare; an interface → pluggable implementations.

🧰 **Retrieve: Strategy [L4]** — `RateLimitStrategy` interface with `allow(user) → boolean`; `TokenBucket`, `LeakyBucket`, and `SlidingWindow` each implement it behind that one interface.

### Thought 3 — "track per user" → a shared per-user store → concurrent map

> "Every algorithm tracks a *per-user* record — tokens left, last-refill time, or a window of timestamps. So there is a store keyed by user, and every request reads and writes it. Because many requests arrive on many threads at once, that store is shared mutable state."

**Clarifying question #3 — "One user at a time, or many concurrent users?"**

*Observation that birthed it:* per-user tracking means a keyed store, hit by many threads.

**The fork:** a plain `HashMap` → races on concurrent `put`/`get`; a thread-safe map → atomic single operations.

🧰 **Retrieve: `ConcurrentHashMap` [L2]** — `Map<UserId, UserRequestInfo> requests` with `computeIfAbsent(user, ...)` so a user's record is created on first sight without a separate null-check.

### Thought 4 — "may this through?" is check-then-act on one user → atomic

> "'May this request through?' is a **check-then-act**: read the budget, decide, then *spend* it — decrement the token count or append a timestamp to the window. Two requests from the *same* user racing would both see the budget and both pass. The read and the write must be one atomic step."

**Clarifying question #4 — "Is the per-user budget read and written atomically, or in separate steps?"**

*Observation that birthed it:* check→spend is the classic race shape; same-user concurrency double-spends the budget.

**The fork:** read-then-write in steps → over-admit; atomic → serialize each user's mutation.

🧰 **Retrieve: `synchronized` / `AtomicInteger` [L1]** — synchronize each `UserRequestInfo`'s `allow` (a short, per-user lock), or make the token count an `AtomicInteger` whose decrement is one CAS.

### Thought 5 — refill is elapsed time → inject the clock

> "A budget 'refills over time' — but *over how much* time? The refill is a function of elapsed time since the last top-up, computed lazily on each `allow`. If the limiter reads the wall clock directly, you cannot test 'an hour passed' without sleeping, and the refill math is untestable."

**Clarifying question #5 — "How does the limiter read time — a hard-coded wall clock, or an injectable one?"**

*Observation that birthed it:* refill depends on *now*, and *now* must be controllable to test refill and expiry.

**The fork:** call `System.currentTimeMillis()` → untestable; inject a clock → tests fake time.

🧰 **Retrieve: dependency injection / constructor injection [L3]** — pass a `Clock` (or `TimeSource`) into the strategy; production uses the system clock, tests use a mutable fake.

### Thought 6 — a config name becomes a strategy → factory

> "The three strategies are configured, not chosen in code: 'token-bucket, capacity 10, refill 1/s'. Turning that config into the right `RateLimitStrategy` is a *creation* decision — and it should live in one place, not scattered where each caller `new`s its own."

**Clarifying question #6 — "Where does the strategy get constructed from config?"**

*Observation that birthed it:* the name→concrete mapping is a repeated `switch` that belongs in one spot.

**The fork:** scattered `new` → brittle; centralize → a factory owns the mapping.

🧰 **Retrieve: Factory [L4]** — `RateLimitStrategyFactory.create(config)` maps the algorithm name to `TokenBucket` / `LeakyBucket` / `SlidingWindow`. Adding a new algorithm touches only the factory (the OCP-friendly shape).

### Thought 7 — tokens and last-refill change together → one immutable snapshot

> "A token bucket's record bundles fields that change *together* — tokens left and last-refill time. If they are updated one at a time under separate guards, a reader can observe tokens decremented but `lastRefill` stale. They must be swapped as a single snapshot."

**Clarifying question #7 — "Is the per-user state mutated field-by-field, or replaced as one snapshot?"**

*Observation that birthed it:* the fields form one logical unit — partial updates are an inconsistent read.

**The fork:** mutate fields in place → torn intermediate states; swap a whole immutable value → atomic replace. (This is the composite-state companion to Thought 4: Thought 4 makes the single mutation atomic; this makes the *multi-field* record consistent as a unit.)

🧰 **Retrieve: immutable object [L3] (+ `record` [L1], atomic/CAS [L1])** — make `UserRequestInfo` an immutable `record`, and on each `allow` compute the next value and atomically replace it (`ConcurrentHashMap.compute` / `AtomicReference`), so both fields change in one swap.

---

## The collapse: tree → class diagram

```mermaid
classDiagram
    class RateLimiter {
        -Map~UserId, UserRequestInfo~ requests
        -RateLimitStrategy strategy
        +allow(UserId) boolean
    }
    class RateLimitStrategy {
        <<interface>>
        +allow(UserId) boolean
    }
    class TokenBucket
    class LeakyBucket
    class SlidingWindow
    RateLimitStrategy <|.. TokenBucket
    RateLimitStrategy <|.. LeakyBucket
    RateLimitStrategy <|.. SlidingWindow
    RateLimiter o-- RateLimitStrategy

    class UserRequestInfo {
        <<record>>
        -long tokensLeft
        -Instant lastRefill
    }
    RateLimiter *-- UserRequestInfo

    class Service {
        <<interface>>
        +execute(Request) Response
    }
    class ConcreteService
    class RateLimitedService {
        -RateLimiter limiter
        +execute(Request) Response
    }
    Service <|.. ConcreteService
    Service <|.. RateLimitedService
    RateLimitedService o-- Service : delegates
    RateLimitedService o-- RateLimiter

    class RateLimitStrategyFactory {
        +create(config) RateLimitStrategy
    }
    RateLimitStrategyFactory ..> RateLimitStrategy
```

---

## Tool-composition summary

| Fork | Tool retrieved | Level | Why *this* tool |
|---|---|---|---|
| limiter decides, it does not do | **Decorator** | L4 | same-interface wrapper that forwards or refuses |
| three algorithms, one question | **Strategy** | L4 | swappable policy behind one interface |
| track per user, many threads | **`ConcurrentHashMap`** | L2 | shared `UserId → UserRequestInfo` map, atomic single ops |
| check→spend on one user | `synchronized` / `AtomicInteger` | L1 | make the read-modify-write atomic |
| refill depends on "now" | **dependency injection** | L3 | inject a `Clock` so refill is testable |
| config name → strategy | **Factory** | L4 | one place maps a name to a concrete strategy |
| fields change together | **immutable object** (+ `record`) | L3 / L1 | swap the whole snapshot, not field-by-field |

---

## Rote traps to avoid

- ❌ Opening with "we'll use Strategy + Decorator + a `ConcurrentHashMap`" before observing *why* (swappable algorithms, a same-interface wrapper, a shared per-user store).
- ❌ A single global counter (or one bucket for everyone) — the budget is **per user**; a global counter lets one noisy user starve everyone else.
- ❌ `HashMap<UserId, …>` when requests are concurrent — the per-user store is shared state; it needs `ConcurrentHashMap`, and the counter needs `synchronized`/atomic.
- ❌ Baking the check into each caller instead of wrapping the protected call — the limiter is a decision layered over an existing operation.
- ❌ Reading the wall clock directly — refill is a function of elapsed time, and "an hour passed" must be testable; inject the clock.
- ❌ Treating token bucket, leaky bucket, and sliding window as one class with an `if` — they keep different state and differ in burst behaviour; they are separate strategies behind one interface.
- ❌ Updating `tokensLeft` and `lastRefill` one at a time — a reader can see a torn state; swap them as one immutable snapshot.
