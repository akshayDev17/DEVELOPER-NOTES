# Distributed Rate Limiter — Thought Tree (with tool retrieval)

🔙 [Back to Problem Solutions & Thought Trees](./README.md) · [Back to the tool catalog](./tool-catalog.md)

> **Problem (verbatim, thin)**: "Design a distributed rate limiter."

---

## Contents

1. [Seed — observe, don't abstract](#seed--observe-dont-abstract)
2. [The thought stream (with tool retrieval)](#the-thought-stream-with-tool-retrieval)
   - [Thought 1 — "distributed" means no instance sees the whole stream → the counter must be shared](#thought-1--distributed-means-no-instance-sees-the-whole-stream--the-counter-must-be-shared)
   - [Thought 2 — "check the count, then allow" is a race → atomicity](#thought-2--check-the-count-then-allow-is-a-race--atomicity)
   - [Thought 3 — "too many" is always per someone → the key is the identity](#thought-3--too-many-is-always-per-someone--the-key-is-the-identity)
   - [Thought 4 — the key space outgrows one store → shard by key](#thought-4--the-key-space-outgrows-one-store--shard-by-key)
   - [Thought 5 — "the last window" is a counting policy → swappable algorithm](#thought-5--the-last-window-is-a-counting-policy--swappable-algorithm)
   - [Thought 6 — a counter that never dies counts forever → expiry](#thought-6--a-counter-that-never-dies-counts-forever--expiry)
   - [Thought 7 — exact or approximate? → accuracy is a memory cost](#thought-7--exact-or-approximate--accuracy-is-a-memory-cost)
   - [Thought 8 — where it's enforced, and what "reject" costs → the edge and the response](#thought-8--where-its-enforced-and-what-reject-costs--the-edge-and-the-response)
3. [The collapse: tree → diagram](#the-collapse-tree--diagram)
4. [Tool-composition summary](#tool-composition-summary)
5. [Rote traps to avoid](#rote-traps-to-avoid)

---

## Seed — observe, don't abstract

> "Before a single box, what *is* rate limiting — a request arrives, I count it, and if the caller has made too many in the last window I refuse it — so the verb is **count-and-admit** (*increment a counter, compare it to a limit, allow or reject*); on *one* machine that is a trivial local counter, but the word **distributed** is the whole problem, because a load balancer spreads each caller's traffic across N instances that each see only a slice, so local counters quietly let the caller through N× the global limit — which means the counter must live in **one shared place**, every instance must **atomically** check-and-increment it, and since "too many" is always *per someone*, that shared counter is **keyed per identity** (user or IP)."

Three things to hold: **the counter is shared, not local**; **check-and-increment is atomic**; and **the key is the identity**.

---

## The thought stream (with tool retrieval)

### Thought 1 — "distributed" means no instance sees the whole stream → the counter must be shared

> "On one machine, a local counter is enough: every request from a caller hits the same process, so the count is complete. Add a load balancer and N instances, and that breaks. Each instance sees only its slice of a caller's traffic, so each local counter under-counts — and the *sum* of N independently-enforced 'limits' is N× the limit you meant to enforce. The counter cannot live where the slice lives; it must live where the whole stream is visible."

**Clarifying question #1 — "Is the counter local to each instance, or shared across all of them?"**

*Observation that birthed it:* one machine can count locally, but "distributed" means no single instance sees a caller's full traffic.

**The fork:**
- **Local (per-instance)** → each instance enforces `limit` independently; the aggregate admits up to `N × limit`. The caller need only spread its traffic (or let the load balancer do it for free) to defeat the limiter.
- **Shared** → a single counter every instance reads and writes, so the *global* rate is what gets enforced.

🧰 **Retrieve: `Distributed rate limiter` [L4]** — shares the counters across server instances so the global rate cannot be exceeded N×.

### Thought 2 — "check the count, then allow" is a race → atomicity

> "The shared counter makes the next problem visible. 'Count the caller, compare to the limit, allow if under' is **check-then-act** — a read and a write with a decision in between. If two instances both read `count = limit − 1`, both compare 'under', both increment, and both admit: the limit is exceeded even though the counter is shared. The read-compare-increment must be one indivisible step."

**Clarifying question #2 — "Is check-and-increment a single atomic operation, or read-then-write?"**

*Observation that birthed it:* the counter is now shared, so read-compare-increment is the classic check-then-act race.

**The fork:**
- **Read-then-write (two calls)** → instances interleave and both admit; the race is invisible until the limit is exceeded under load.
- **Atomic check-and-increment** → one operation that reads, compares and increments without interleaving.

🧰 **Retrieve: `Redis` [L5] + `Single-key atomic ops` [L3]** — Redis executes commands single-threaded, so a **Lua script** that does `GET → compare → INCR` runs as one atomic unit (or `INCR` alone when the algorithm needs only the increment). No read-then-write gap.

### Thought 3 — "too many" is always per someone → the key is the identity

> "A rate limit is never 'the system allows 100 requests/sec, full stop.' It is '*this user* gets 100/min,' '*this IP* gets 10/sec,' '*this API key* gets 1000/hr.' So the shared store holds not one counter but one counter *per identity*, and the identity must be in the key."

**Clarifying question #3 — "What identity is the rate measured against — user, IP, or API key?"**

*Observation that birthed it:* "too many" has a hidden subject — rate limiting is always keyed on client identity.

**The fork:**
- **One global counter** → a single abusive caller exhausts the shared limit and blocks everyone else.
- **Per-identity** → the key carries the identity (and the window): `user:{id}:{window}` or `ip:{addr}:{window}`, one counter each.

🧰 **Retrieve: `rate limiting` [L4]** — cap requests keyed on client identity; the key *is* the identity (plus the window).

### Thought 4 — the key space outgrows one store → shard by key

> "Every identity × every window is a key, and every admitted request is a write to that key. A single shared store now carries the whole system's rate-limit traffic — it becomes the hot path, and a single point of failure. But the keys are independent and hashable: one user's counter has nothing to do with another's. So the counter store shards cleanly by key."

**Clarifying question #4 — "Does the shared counter store stay a single node, or shard by key?"**

*Observation that birthed it:* the shared store is now the bottleneck, and rate-limit keys are independent and evenly hashable.

**The fork:**
- **Single node** → one hotspot and one SPOF on the hottest path in the system.
- **Shard by key** → `hash(key) → shard`; a caller's counter always lands on the same node, and load spreads across the cluster.

🧰 **Retrieve: `Sharding (horizontal partitioning)` + `Hash-based partitioning` [L4], with `consistent hashing` [L3]** — each key hashes to one shard (`Redis Cluster` [L5] in practice), so a caller's counter stays put and membership changes remap only ~1/N keys.

### Thought 5 — "the last window" is a counting policy → swappable algorithm

> "'Count requests in the last window' is not one algorithm. A **fixed-window counter** resets each period and lets a burst at the boundary through twice; a **sliding-window log** keeps every timestamp and is exact but memory-heavy; a **token bucket** refills tokens at a steady rate and bounds burst *and* rate; a **leaky bucket** drains at a fixed rate for perfectly even pacing. They differ on burst, accuracy and memory — and which one you want is a policy, not a constant."

**Clarifying question #5 — "Which counting algorithm — and is it fixed or swappable?"**

*Observation that birthed it:* "count" hides a family of algorithms with different burst/accuracy/memory tradeoffs.

**The fork:**
- **Hardcode one** → the accuracy/memory tradeoff is frozen into the system.
- **Swappable policy** → the algorithm plugs in behind one interface; pick token bucket today, sliding-window log where exactness matters.

🧰 **Retrieve: `rate limiting` [L4] (the swappable policy) — instantiated by `token bucket`, `sliding window log`, or `leaky bucket` [L3].** The algorithms are the L3 procedures; treating them as a pluggable policy — a choice among alternatives — is the L4 move, the same swappable-algorithm shape as Strategy in the LLD catalog.

### Thought 6 — a counter that never dies counts forever → expiry

> "The window rolls forward. A caller who made 10 requests a minute ago should not still be 'spent' now. Each counter is *per window*, so it must die when its window closes — otherwise yesterday's traffic blocks today's, or a counter leaks and grows without bound."

**Clarifying question #6 — "Does each counter expire with its window, or accumulate forever?"**

*Observation that birthed it:* the limit is per-window, so the counter's lifetime is the window's lifetime.

**The fork:**
- **Never expire** → stale counts punish a returning caller and the key space grows without bound.
- **Expire (TTL)** → the counter auto-deletes at the window's end, so a new window starts from zero.

🧰 **Retrieve: `INCR / EXPIRE` [L1]** — the atomic increment and time-to-live primitives; set the TTL on the first increment so the counter dies exactly with its window.

### Thought 7 — exact or approximate? → accuracy is a memory cost

> "The algorithm fork hides a second axis: *strictness*. A sliding-window log is exact — it counts every request in the last N seconds — but it stores a timestamp per request, so a hot caller costs O(requests) memory. A fixed-window counter or a token bucket is O(1) — one number or one bucket — but approximate: a burst straddling two windows can slip through at up to 2× the limit. 'How strict' is a tradeoff, not a given."

**Clarifying question #7 — "Exact limits, or approximate within bounded memory?"**

*Observation that birthed it:* the algorithm's memory is per request; strictness and cost move together.

**The fork:**
- **Exact** → sliding-window log; every request's timestamp is remembered, so the limit holds exactly — at memory cost.
- **Approximate** → fixed-window counter / token bucket; one counter, but boundary bursts can double the effective limit.

🧰 **Retrieve: `sliding window log` [L3] (exact, memory-heavy) vs `token bucket` [L3] (approximate, O(1))** — the accuracy-vs-memory axis that decides between them; most systems accept the approximation because a rate limiter is a safety valve, not a billing ledger.

### Thought 8 — where it's enforced, and what "reject" costs → the edge and the response

> "Finally: *where* does the limiter sit, and what happens on reject? If each service limits itself, the request already crossed the network and consumed a thread before it was refused. If the limiter sits at the edge, an over-limit caller is turned away before it touches a service. And the caller needs to be told *why* and *when to retry* — a bare drop is indistinguishable from an outage."

**Clarifying question #8 — "Enforce at the edge (one gate) or per service — and how is a rejection signalled?"**

*Observation that birthed it:* the value of a limiter is refusing early and signalling clearly; a silent drop wastes the caller's retries.

**The fork:**
- **Per-service** → each service carries its own limiter; protection is local, but the request already consumed resources.
- **At the edge** → a single gate turns back over-limit callers before they reach any service.

🧰 **Retrieve: `API gateway` / `reverse proxy/gateway` [L5] + `rate limiting` [L4]** — the edge enforces the policy and answers a rejection with `429 Too Many Requests` + `Retry-After`, so the caller backs off instead of hammering.

---

## The collapse: tree → diagram

```mermaid
flowchart LR
    A["Client (user / IP)"] -->|"request"| LB["Load Balancer"]
    LB --> I1["App instance 1"]
    LB --> I2["App instance 2"]
    LB --> I3["App instance N"]
    I1 -->|"atomic check-and-increment (Lua)"| R[("Redis — shared counter store<br/>key = user:{id}:{window} / ip:{addr}:{window}<br/>sharded by key")]
    I2 --> R
    I3 --> R
    R -->|"swappable policy: token bucket / sliding window / leaky bucket"| D{"count < limit?"}
    D -->|"allow"| A
    D -.->|"reject (429 + Retry-After)"| A
```

Every box here exists because a branch required it: the shared Redis counter because "distributed" breaks local counting (Thought 1); the Lua check-and-increment because read-then-write races (Thought 2); the key and its sharding because "too many" is per identity and the key space outgrows one node (Thoughts 3–4); the swappable algorithm because "count in the last window" is a policy, not a constant (Thought 5).

---

## Tool-composition summary

| Fork | Tool retrieved | Level | Why *this* tool |
|---|---|---|---|
| counter local vs shared | `Distributed rate limiter` | L4 | share counters so the global rate can't be exceeded N× |
| check-then-act race | `Redis` + `Single-key atomic ops` (Lua) | L5 / L3 | one atomic read-compare-increment |
| "too many" per someone | `rate limiting` (keyed on identity) | L4 | the key is the client identity |
| key space outgrows one store | `Sharding (horizontal partitioning)` + `Hash-based partitioning` (+ `consistent hashing`) | L4 / L3 | independent, hashable keys shard cleanly |
| counting algorithm varies | `rate limiting` (swappable policy) + `token bucket` / `sliding window log` / `leaky bucket` | L4 / L3 | the algorithm is a choice among alternatives |
| counter outlives its window | `INCR / EXPIRE` | L1 | counter dies with the window |
| exact vs approximate | `sliding window log` vs `token bucket` | L3 | accuracy and memory move together |
| where it's enforced | `API gateway` / `reverse proxy/gateway` | L5 | refuse early, before the service pays |

---

## Rote traps to avoid

- ❌ Opening with "Redis + token bucket" before observing that "distributed" means no instance sees the whole stream — the shared counter is the reason, not the recipe.
- ❌ A per-instance local counter behind the load balancer — it enforces N separate limits, not one global limit.
- ❌ Read-then-write (`GET` the count, then `INCR`) — the race silently over-admits under concurrency; it must be a single atomic op.
- ❌ One global counter for all callers — one abusive user exhausts everyone's budget; the key must be the identity.
- ❌ Reciting "token bucket" as *the* answer — the algorithm is a swappable policy, and exact-vs-approximate is the axis that picks it.
- ❌ Forgetting the counter's TTL — a counter that outlives its window blocks returning callers and leaks memory.
