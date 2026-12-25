# Resilience Patterns

> **Objective**: Master the five resilience mechanisms — **circuit breaker**, **rate limiting & throttling**, **retry with backoff + jitter**, **bulkheads**, and **dead-letter queues** — that contain dependency failures locally, so a single slow or failing component degrades gracefully instead of cascading through the whole system.

🔙 [Back to Resiliency, Reliability & Observability](../README.md)

---

## 1. Circuit Breaker (Closed, Open, Half-Open)

- **Purpose**: **fast-fail** calls to a dependency that is unhealthy, so its outage does not cascade into the whole system.
- **CLOSED** — *normal* state: calls pass through to the dependency; **failures are counted** (consecutive failures or an error-rate window).
- **OPEN** — entered after a **failure threshold** (e.g., 3 consecutive failures): calls **fail fast** — they return an immediate local error **without hitting the dependency** at all.
- **HALF-OPEN** — entered after a **cooldown** (e.g., 300ms): **exactly one probe request** is allowed through; if it **succeeds → CLOSED** (counters reset), if it **fails → OPEN** again (cooldown restarts).
- **Why it's needed**: a slow/failing dependency consumes scarce resources on every call — **connections, threads, timeouts** — and lets failures **cascade** (callers pile up → more timeouts → their own capacity drains). Fail-fast turns a dependency outage into a **contained, local error** and gives the dependency room to recover.
- **Origin**: Michael Nygard's *Release It!* (2007) named the pattern; Martin Fowler's *CircuitBreaker* bliki (2014) popularized the three-state model; Netflix's Hystrix made it mainstream in production.

### Analogy

- *A household electrical breaker*: when too much current flows, the breaker **trips** and cuts power to protect the wiring. You don't keep flipping it while the fault is live — you wait (cooldown), test once (half-open probe), and only keep the power on once the fault is gone. Without the breaker, the overload melts the wiring — i.e., the fault cascades to the whole house.

---

<a name="token_bucket"></a>## 2. Rate Limiting & Throttling

- **Purpose**: protect a service from **overuse** — a buggy client, an abusive user, or a viral spike must not exhaust the service's capacity.
- **Token Bucket** — a bucket of capacity `B` is refilled at `r` tokens/sec; each request **consumes 1 token**; `B` bounds the **burst** size and steady state is capped at `r`/sec. Allows bursts up to `B` then enforces the rate — simple, memory O(1) per key, the most common choice (API gateways, Stripe).
- **Leaky Bucket** — **fixed-rate outflow**: requests enter a queue/buffer and are drained at a constant rate; it **smooths bursts** (no bursting at all) but a full buffer queues/rejects — good when you need perfectly even pacing.
- **Sliding Window Log** — keep **timestamps of every request**; admit a request only if **fewer than `limit`** timestamps fall in the **last `window`**; **exact** accounting but **memory-heavy** (O(requests) per key).
- **Distributed Rate Limiter** — when requests spread across **many server instances**, a per-instance in-memory counter is wrong: each instance sees only *its own* traffic, so the global rate can be exceeded N×. Counters must be **shared** — typically **Redis with Lua scripts** for an **atomic check-and-increment** (`INCR` + `EXPIRE` on a key like `rate:{user}:{minute}`) so concurrent requests cannot race past the limit. Trade-off: Redis is a network hop and a potential SPOF (mitigate with local buckets + async sync).

### Analogy

- *A toll booth / bouncer*: only a fixed number of cars enter the highway per minute (steady rate), but a platoon that arrives together can still pass in a burst up to the booth's capacity (token bucket). A bouncer admits exactly `limit` people per window and turns the rest away (sliding window log). And if the booth is per-lane (per-instance) instead of at the single entrance (shared counter), every lane lets its own crowd in and the venue overflows — the distributed-rate-limiter problem.

---

## 3. Retry Strategies

- **Exponential backoff** — the delay between retries grows **exponentially**: `delay = base * 2^attempt` (e.g., 1s, 2s, 4s, 8s…), so retries space out over time instead of hammering immediately.
- **Random jitter** — **randomize** each delay (e.g., full jitter: uniform in `[0, delay]`) so clients do not retry in lockstep.
- **Thundering herd** — *without* jitter, `N` clients that observe the same failure compute the **same delays** and retry **at the same instant**, re-creating the exact burst that broke the service in the first place. Jitter spreads the herd so each retry arrives alone.
- <a name="idempotency_keys"></a>**Idempotency keys** — make retries **safe**: a unique key per logical operation lets the server deduplicate (a replayed request that already succeeded returns the stored result instead of applying the side effect twice) — essential for payments/orders, where a retried request must not double-charge.
- **Bound your retries**: always cap the number of attempts and pair retries with a **circuit breaker** upstream, so retrying clients don't hammer a dependency that is actually down.

### Analogy

- *Asking again after a fight*: you wait **longer each time** before asking again (exponential backoff) — and you don't have all your friends call at the same second (jitter). If everyone texted simultaneously at minute 1, 2, 4…, the recipient's phone would explode exactly when things were already tense. Jitter = each friend calls at a slightly different moment, so no single instant drowns the recipient.

---

## 4. Bulkhead Pattern

- **Purpose**: **isolate resources** — thread pools, connection pools, queues — **per dependency/feature**, so a slow or failing feature can exhaust **only its own pool** and never consume all system capacity.
- **Shared pool vs per-dependency pools**: one shared pool is simple and maximizes utilization, but a slow dependency (or buggy feature) **monopolizes the workers** and starves everything else — all features queue behind it. Per-dependency pools bound each feature's **blast radius**: feature A can be completely stuck while feature B keeps its own workers and stays fast.
- **Trade-off**: **static partitioning wastes idle capacity** — if A is idle, B cannot borrow A's workers; pool sizes must match each feature's real load profile (too small → false contention, too big → no isolation).
- **Origin**: named by Nygard in *Release It!* — from **ship hulls**: a ship is divided into **watertight compartments**, so a leak in one compartment floods only that compartment and does not sink the ship.

### Analogy

- *A ship's watertight compartments*: the hull is divided into sealed sections; a breach floods **one compartment** while the rest of the ship stays afloat. An undivided hull (shared pool) sinks on any leak — one slow feature drags the whole system down with it.

---

## 5. Dead Letter Queues (DLQ)

- **Purpose**: a queue for messages that **could not be processed** — **poison messages**: malformed payloads, or messages that fail repeatedly.
- **Mechanism**: a consumer **retries a bounded number of times** (e.g., 3 attempts, typically with backoff); after `N` failures the message is **moved to the DLQ** instead of blocking the main queue (head-of-line blocking) or being silently dropped.
- **DLQ contents**: the original message + **failure reason** + attempt count, so an operator (or a replay job) can **inspect, fix, and replay** it back into the queue.
- **Why not retry forever?** a message that can never succeed would stall the consumer and every message behind it; the DLQ keeps the main queue flowing and turns "mystery loss" into an **auditable, recoverable** pile.
- **Implementation**: broker feature — RabbitMQ **Dead Letter Exchanges**, AWS SQS DLQs, Kafka dead-letter topics per consumer group.
- **Pattern origin**: *Enterprise Integration Patterns* (Hohpe & Woolf, 2003) — the **Dead Letter Channel**.

### Analogy

- *A hospital quarantine ward / "return to sender" bin*: a patient who can't be treated in the normal ward isn't left blocking the ER hallway — they're moved to a **quarantine ward** where staff examine them and decide what to do. Undeliverable mail goes to a **"return to sender" bin** for inspection instead of clogging the sorting machine. Either way the main line (ER / mail queue) keeps moving.

---

## Code Demos

All demos are **stdlib-only**, deterministic (simulated clocks, fixed scripts, seeded randomness, sorted output), concurrency-safe, and terminate in well under 10 seconds. Run each from `code/`:

- **`circuit-breaker`** — [`code/circuit-breaker/main.go`](code/circuit-breaker/main.go): a `CircuitBreaker` state machine (CLOSED/OPEN/HALF-OPEN) wrapping a scripted downstream (2 successes, 5 failures, 3 successes) on a simulated clock. Trips at 3 consecutive failures → fail-fast calls that never touch the dependency → 300ms cooldown → half-open probes (a failed probe re-opens the breaker; a concurrent caller during the probe fails fast — exactly one probe at a time) → a successful probe recovers to CLOSED. Prints every call's state before/after, whether it reached the downstream, and a computed trip → fail-fast → probe → recovery summary.
  - Run: `cd code && go run ./circuit-breaker`
- **`rate-limiter`** — [`code/rate-limiter/main.go`](code/rate-limiter/main.go): **Token Bucket** (B=5, r=1/unit: a burst of 10 → 5 allowed / 5 rejected, then refills restore capacity) and **Sliding Window Log** (W=5, limit=3: exact accounting, expired timestamps slide out of the window). Prints every decision plus token/window counts, and ends with a burst-tolerance contrast (including leaky bucket + distributed notes).
  - Run: `cd code && go run ./rate-limiter`
- **`retry-backoff`** — [`code/retry-backoff/main.go`](code/retry-backoff/main.go): 8 goroutine clients × 5 attempts (per-client seeded `math/rand`) retrying a flaky endpoint; compares **no jitter** (`delay = base*2^n`, identical for everyone) vs **full jitter** (`uniform [0, delay]`), histograms the instant of every retry per strategy, and quantifies the **thundering herd** — e.g., 8 clients land in the same instant-bucket without jitter vs a small handful with jitter.
  - Run: `cd code && go run ./retry-backoff`
- **`bulkhead`** — [`code/bulkhead/main.go`](code/bulkhead/main.go): 10 slow A-tasks (200ms) + 10 fast B-tasks (20ms) run twice — on a **shared 4-worker pool** vs **isolated 2-worker pools**. Prints sorted B-task completion latencies for both setups and contrasts **starvation** (B queues behind A) vs **isolation** (B unaffected by A), plus the static-partitioning trade-off.
  - Run: `cd code && go run ./bulkhead`
- **`dlq`** — [`code/dlq/main.go`](code/dlq/main.go): in-memory channel queue + consumer: good messages processed on attempt 1, a "flaky" message retried then processed on attempt 3, and a "poison" message exhausting 3 attempts and moved to the **Dead Letter Queue**; then inspects the DLQ (message + reason + attempts) and summarizes the quarantine value.
  - Run: `cd code && go run ./dlq`

---

# Appendix

- **Michael T. Nygard** (2007). *Release It! Design and Deploy Production-Ready Software*. Pragmatic Bookshelf. — origin of the Circuit Breaker and Bulkhead patterns.
- **Martin Fowler** (2014). *CircuitBreaker*. martinfowler.com bliki. https://martinfowler.com/bliki/CircuitBreaker.html
- **Ben Christensen** (2012). *Fault Tolerance in a High Volume, Distributed System*. Netflix TechBlog (Hystrix). https://netflixtechblog.com/fault-tolerance-in-a-high-volume-distributed-system-91ab4faae74a
- **Marc Brooker** (2015). *Exponential Backoff and Jitter*. AWS Architecture Blog. https://aws.amazon.com/blogs/architecture/exponential-backoff-and-jitter/
- **Alex Xu** (2020). *System Design Interview – An Insider's Guide* — Chapter 4: Design a Rate Limiter.
- **Gregor Hohpe, Bobby Woolf** (2003). *Enterprise Integration Patterns* — Dead Letter Channel.
- **RabbitMQ** (n.d.). *Dead Letter Exchanges*. https://www.rabbitmq.com/docs/dlx
