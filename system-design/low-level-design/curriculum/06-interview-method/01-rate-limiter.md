# 01 · Rate Limiter — the from-scratch retrieval trail

> **Primary language:** Python (grounded in [`OOP/python/examples/03_rate_limiter/solution.py`](../00-oop-foundations/python/examples/03_rate_limiter/solution.py))
> **Problem statement:** [`OOP/problems/03_rate_limiter.md`](../00-oop-foundations/problems/03_rate_limiter.md)
> **Why this problem:** the smallest concept set that *naturally* touches all five surfaces — GoF, thread-safety, concurrency, OOP, SOLID.

**Bare requirement:** "each client gets at most N requests per window" → `allow(client_id) -> bool` over per-client timestamp history.

---

## Surface 1 — OOP (encapsulation / abstraction)

- **The cue** — the first draft stores history in a bare `dict[str, deque[float]]`; any caller can append, clear, or corrupt a client's window.
- **Why retrieval was possible** — the repo's OOP failure mode verbatim: a class treated as a bag of fields, not a guardian of its invariant. The invariant here is concrete — *at most `max_requests` timestamps per client inside `(now - window, now]`* — and a public dict promises nothing.
- **How it advanced the build** — hide it: `self._accepted: dict[str, deque[float]] = defaultdict(deque)`; `allow(client_id) -> bool` becomes the single choke point enforcing the invariant.
  - *Next cue:* inside `allow()`, the first draft calls `time.monotonic()` directly.

## Surface 2 — SOLID (DIP → ISP → OCP)

**D — Dependency Inversion (first).**

- **The cue** — `time.monotonic()` in place means "the t=0 request leaves the window at t=10" forces a real `sleep(10)`, or monkeypatching `time`. The file header states it: "WRONG FIRST DESIGN … you have to sleep 10 real seconds."
- **Why retrieval was possible** — the repo's DIP line: "Invert only at volatile boundaries: **database, clock**, network…". A clock is the canonical volatile dependency; the smell is reaching out to the world from policy code.
- **How it advanced the build** — inject it: `clock: Clock | None = None` in `__init__`, `now = self._clock.now()` in `allow()`. Produced `Clock`, `SystemClock`, `FakeClock` (`set`/`advance`).
  - *Next cue:* the injected `Clock` has exactly one method.

**I — Interface Segregation.**

- **The cue** — the limiter needs one thing from a clock: `now() -> float`, nothing else.
- **Why retrieval was possible** — "No client should depend on methods it does not use" (SOLID §4), and the repo names the exact artifact: "Python: `typing.Protocol` … see `Clock` in the Python rate limiter."
- **How it advanced the build** — `Clock` is a one-method `typing.Protocol`, a role interface; `SystemClock`/`FakeClock` satisfy it structurally with no `class Clock:` inheritance.
  - *Next cue:* the header's "FOLLOW-UP (token bucket): write `TokenBucket` with the same `allow(client_id)`" → the algorithm seam.

**O — Open/Closed (the seam).**

- **The cue** — sliding-window log is one algorithm; token bucket is a second; stakeholders keep asking for "one more rule."
- **Why retrieval was possible** — "open for extension, closed for modification … add behaviour by adding code, not editing working code" (SOLID §2), packaged as Strategy.
- **How it advanced the build** — `allow(client_id) -> bool` stays the interchangeable seam: a `TokenBucket` (`tokens: float` + `last_refill: float`) implements the same `allow()` beside `RateLimiter`, editing nothing.
  - *Next cue:* "interchangeable algorithms behind one interface" is a named GoF pattern.

## Surface 3 — GoF (Strategy → Proxy)

**Strategy.**

- **The cue** — two interchangeable `allow()` implementations behind one `allow(client_id)` surface; the requirement is phrased as *alternatives*.
- **Why retrieval was possible** — Strategy intent: "Put each interchangeable algorithm behind one interface. The caller holds the interface and is told which one to use" ([behavioral §1](../03-design-patterns/03-behavioral/README.md)).
- **How it advanced the build** — `RateLimiter` (sliding-window log) and `TokenBucket` are siblings; a caller holds the strategy and is told which one to use. This is the OCP seam given a pattern name.
  - *Next cue:* where does the limiter *sit* relative to the gated client?

**Proxy (the middleware wrap).**

- **The cue** — the limiter should sit in front of a handler and decide whether the call is forwarded, without callers changing or knowing which one they got.
- **Why it is Proxy, not Decorator — the repo's rule applied** — "A 'same interface' wrapper is not automatically a decorator: ask whether it can skip the call." Rate limiting **refuses** when over the window; the boundary list names it outright: "caching, **rate limiting**, authorization …: **Proxy** (may not forward)" ([structural §6](../03-design-patterns/02-structural/README.md)).
- **How it advanced the build** — a `RateLimitingProxy` holding a `RateLimiter`/`TokenBucket` + the wrapped handler: `handle(request)` checks `allow(client_id)`; on `False` it refuses (429-style) without calling the handler, on `True` it forwards.
  - *Next cue:* who shares the limiter, and across how many threads?

## Surface 4 — Concurrency (structural)

- **The cue** — one limiter gates many requests on many worker threads at once; history is already per-client keyed (`_accepted[client_id]`), hinting at the access shape.
- **Why retrieval was possible** — [concurrency 05](../04-concurrency/05-classic-concurrency-patterns/README.md) names this exact object ("`RateLimiter.allow()` reads and updates a plain `HashMap` of `Deque`s"); the structural question is one-instance vs many, shared vs per-thread.
- **How it advanced the build** — **one shared `RateLimiter`, many worker threads, per-client keyed state**; shared because the *total* per client is what's limited.
  - **"One shared instance" is DI, NOT GoF Singleton** — constructed once and passed in (wiring), not enforced by a private constructor/global accessor. The repo separates them (SOLID §5: DI is the *technique*, DIP the *principle*).
  - *Next cue:* that shared multi-threaded `_accepted` is mutated by `allow()` in a read-evict-check-append sequence.

## Surface 5 — Thread-safety (mechanical)

- **The cue** — `allow()` is **check-then-act** on shared state: evict (`popleft()`) → check (`if len(accepted) >= self._max: return False`) → mutate (`append(now)`). Two threads interleaving between the check and the append both pass and both append.
- **Why retrieval was possible** — the repo names it: "as written it is a check-then-act on shared state and is **not** thread-safe. The tools above fix it: one lock, or a per-client atomic update" (concurrency 05).
- **How it advanced the build** — `self._lock = threading.Lock()`; wrap the evict→check→append body in `with self._lock:` — one exclusive lock (a "read" that mutates must be exclusive). Alternative: a per-`client_id` lock to cut cross-client contention, at the cost of per-key bookkeeping. `deque.popleft()`/`append` are individually safe, but the *sequence* is not — the lock owns the sequence.

## Finished Python class list

- `Clock(Protocol)` — `now(self) -> float` (DIP + ISP).
- `SystemClock` — `return time.monotonic()`.
- `FakeClock` — `_t: float`, `now()`, `set(t)`, `advance(seconds)`.
- `RateLimiter` — `__init__(max_requests, window_seconds, clock: Clock | None = None)`; `_max`, `_window`, `_clock`, `_accepted: dict[str, deque[float]] = defaultdict(deque)`, `_lock: threading.Lock`; `allow(client_id: str) -> bool`.
- `TokenBucket` — same `allow(client_id) -> bool`, plus `tokens: float` and `last_refill: float`, same injected `Clock` (the Strategy sibling).
- `RateLimitingProxy` — holds a `RateLimiter`/`TokenBucket` + the wrapped handler; `handle(request)` checks `allow()` and refuses to forward on `False`.

**Dependency chain:** OOP → SOLID (DIP→ISP→OCP) → GoF (Strategy→Proxy) → concurrency → thread-safety, with the injected `Clock` as the pivot — it opens the first abstraction seam, which the `allow()` strategy family and every later surface reuse.

---

## Sources

- [`OOP/python/examples/03_rate_limiter/solution.py`](../00-oop-foundations/python/examples/03_rate_limiter/solution.py) — the worked example (Clock injection + sliding-window log)
- [`OOP/problems/03_rate_limiter.md`](../00-oop-foundations/problems/03_rate_limiter.md) — the problem statement
- [`OOP/README.md`](../00-oop-foundations/README.md) · [`SOLID/README.md`](../01-solid-principles/README.md) — encapsulation/DIP/ISP/OCP vocabulary
- [`design-patterns/03-behavioral/README.md`](../03-design-patterns/03-behavioral/README.md) · [`design-patterns/02-structural/README.md`](../03-design-patterns/02-structural/README.md) — Strategy; the Proxy-vs-Decorator rule
- [`concurrency/05-classic-concurrency-patterns/README.md`](../04-concurrency/05-classic-concurrency-patterns/README.md) · [`Threads/README.md`](../04-concurrency/01-thread-fundamentals/README.md) — the thread-safety verdict and toolbox
