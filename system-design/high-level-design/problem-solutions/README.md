# Problem Solutions & Thought Trees

🔙 [Back to High-Level Design master](../README.md)

> **Objective**: Capture how a human *actually arrives* at a system design from a thin problem statement — the chain of thought, the clarifying questions that shape it, and the way one idea gives birth to many (a **tree of thought**) — instead of reciting a memorised diagram.

> **Home for**: one thought-tree walkthrough per problem from the [Master Problem Taxonomy](../README.md#4-master-problem-taxonomy-30-tiered-interview-systems).

---

## Why this exists

The master README's "Problem Deep Dives" give you the **answer** — *Core Challenge*, *Key Tech*, a YouTube link. That is the finished diagram, already solved.

But in an interview you are not handed the answer. You are handed three words — *"Design a URL shortener"* — and asked to grow the answer live, in front of someone, in a way that reads as *discovering* it, not *recalling* it.

The gap is the **thinking**, not the architecture. This directory closes that gap.

---

## The core idea: thought before diagram

Every rote answer has the same tell — it starts from the *diagram* ("we'll put Redis here, Kafka there") and works backwards. A natural answer starts from the *thing* and works forwards.

> **Rule zero — before any box, observe what the product concretely *does*. The diagram is the *conclusion* of your thinking, never its starting point.**

Given "design a URL shortener", the first move is not "what's the QPS?". It is:

> "What is this thing? I paste a long link, it gives me a short one. I click the short one and land on the long one. So it is a **mapping** with two verbs — **create** and **resolve**."

That one sentence is the seed. Every branch grows from poking at that seed. Nothing else is needed up front.

---

## The chain of thought

A chain of thought is just: **observation → consequence → question → (fork) → repeat**. Each link is *caused* by the last.

1. **Observe** something concrete about the product (a verb, a value, a place the artifact lives).
2. **Consequence** — what follows from that observation? ("a click happens far more often than a creation").
3. **Question** — what is now *incomplete* that I must resolve to continue?
4. **Fork** — the answer chooses a branch; the other branch is left **dangling** (not deleted).

The discipline lives in step 3: the question must be **load-bearing**. It has to genuinely change the design. If the answer forks nothing, it was not a clarifying question — it was filler.

---

## The clarifying question: natural vs rote

This is the single most important skill in the exercise, so it gets its own section.

**The test for a natural question:** can you point to the *exact concrete observation* that forced you to ask it?

| Rote question | Natural question | The observation that birthed it |
|---|---|---|
| "What's the read/write ratio?" | "Do we track clicks?" | *resolve* has a hidden side-effect — someone might want to know it happened |
| "What consistency do we need?" | "Can a link change after it's made?" | if immutable, the cache never needs invalidation |
| "What's our availability SLI?" | "What happens when my server is down but a tweet still has my link?" | the short link lives *inside someone else's artifact, forever* |

Rote questions come from the blueprint. Natural questions come from **noticing** something about the thing. The rote question is true but hollow — you would never ask "what's your read/write ratio" about a product you were actually building in a startup; you'd ask "do we care about click counts?" first, and the ratio would *fall out* of the answer.

**Rule:** if you cannot say *"I asked this because I noticed X"*, do not ask it yet.

---

## How ideas give birth to ideas (the tree of thought)

A tree of thought is what happens when you keep asking the same small set of questions at *every* node. These questions are the **generative engine** — they turn one observation into many branches without any memorisation:

1. **Look at the verb** — every operation hides sub-actions; name them, each is a new question. *(create → "where does the code come from?" → ID generation)*
2. **Does anyone observe this?** — a side-effect spawns analytics/logging → async. *(resolve → "who cares that a click happened?" → a queue)*
3. **Where does the data come from / go?** — follow a value to its source and sink → storage & partitioning. *(the short code → "who mints it?" → coordination; the mapping → "where does it live?" → KV store + sharding)*
4. **What's the concrete wire/disk shape?** — status codes, bytes, pages → networking & storage engines. *(301 vs 302 → browser caching collides with analytics)*
5. **What if it breaks, and where does the artifact live?** — lifetime + failure → availability & resiliency. *(the link lives in a tweet forever → availability > consistency)*
6. **What if two happen at once?** — concurrency → consistency & coordination. *(mint two codes at once → collision → distributed theory)*
7. **Who's allowed, and how much?** — actors + abuse → rate limiting & auth. *(spammers hide links → throttle creation)*

These seven questions, asked at every node, *are* the tree. You do not need a taxonomy of 31 problems — you need these seven questions and the nerve to ask them of a concrete thing.

---

## From branches to tools (the hld-tool vocabulary)

A **hld-tool** is a named, reusable design building block you *choose among alternatives* — load balancing, sharding, CDN, poll vs push, SQL vs NoSQL, caching, consistent hashing, a saga, a rate limiter. Even "Cassandra vs PostgreSQL" is a tool choice: it is an alternative you pick, not a fact you state.

The tree's **leaves are tools**. Every branch terminates in a tool decision — so solving an HLD problem is, ultimately, **composing tools**. The seven generative questions are the *engine*; the tools are the *parts* the engine selects from.

Here is the tool inventory across the problems solved so far (✓ = that problem reaches for it):

| Tool (grouped by module) | URL Shortener | Google Drive | Messaging | LRU Cache |
|---|:---:|:---:|:---:|:---:|
| **networking-foundations** | | | | |
| Persistent connection (WebSocket) | | | ✓ | |
| Poll vs push | | ✓ | ✓ | |
| Long-polling | | ✓ | | |
| CDN | ✓ | ✓ | ✓ | |
| Chunked / resumable upload | | ✓ | ✓ | |
| Signed + revocable URL | | ✓ | | |
| 301 vs 302 redirect (browser/edge caching) | ✓ | | | |
| **scalability-building-blocks** | | | | |
| Caching (Redis, cache-aside) | ✓ | | | ✓ |
| Cache invalidation (immutable vs mutable) | ✓ | | | |
| Load balancing | ✓ | ✓ | | |
| Consistent hashing | ✓ | | | ✓ |
| Sharding (key selection) | ✓ | | ✓ | ✓ |
| Fan-out on write vs on read | | | ✓ | |
| Single-flight (thundering herd) | | | | ✓ |
| **database-architectures-storage-partitioning** | | | | |
| SQL vs NoSQL / relational vs KV | ✓ | ✓ | ✓ | |
| Object / blob store | | ✓ | ✓ | |
| Metadata vs blob store split | | ✓ | | |
| Message store (sharded by conversation) | | | ✓ | |
| Membership store | | | ✓ | |
| Dedup (content-addressing / hash) | ✓ | ✓ | | |
| Ephemeral / TTL storage | | | ✓ | |
| View / append log | | | ✓ | |
| **distributed-systems-theory** | | | | |
| ID generation (counter vs Snowflake → base62) | ✓ | | | |
| Read-your-write consistency | ✓ | | | |
| Ordering (per-conversation sequence) | | | ✓ | |
| Last-writer-wins | | ✓ | | |
| Version vectors / merge (conflict resolution) | | ✓ | | |
| Availability vs consistency (CAP) | ✓ | ✓ | | |
| **asynchronous-processing** | | | | |
| Message queue (Kafka) | ✓ | ✓ | | |
| Store-and-forward (offline queue) | | | ✓ | |
| Background worker (thumbnail) | | | ✓ | |
| Fan-out worker | | | ✓ | |
| Expiry sweeper | | | ✓ | ✓ |
| Write-behind (async drain) | | | | ✓ |
| **resiliency-reliability-observability** | | | | |
| Rate limiter (token bucket) | ✓ | | | |
| OTP auth (identity) | | | ✓ | |
| Access control (ACL) | | ✓ | | |
| Delivery retries / reconnection | | | ✓ | |
| TTL / expiry | | | ✓ | ✓ |
| Observability (hit/miss/eviction) | | | | ✓ |

> The "thought-4 tool" that was left unnamed in the URL shortener: it is the **301 vs 302 redirect** — a *networking* decision (HTTP status-code semantics) that collides with both *caching* (browser/edge caches the redirect) and *analytics* (a 301 means repeat clicks never reach your counter).

The **full catalog** of every tool in the coursework — not just the ones these four problems happened to use — is extracted module-by-module in [`tool-catalog.md`](tool-catalog.md).

---

## Reading a tree (and when to stop)

- A branch is worth following only while it **changes the diagram**. The moment a fork stops changing boxes, prune it.
- Leave a branch **dangling** (an explicit "not now") rather than pretending to resolve everything. An interviewer is satisfied by a *conscious* "I'll assume no analytics for now" far more than by a frantic attempt to cover everything.
- **Depth over breadth**: one branch followed to its concrete conclusion beats five branches each mentioned and abandoned.

---

## Adding a new problem

1. Create `problem-solutions/<slug>.md` (kebab-case, e.g. `twitter-news-feed.md`).
2. Follow `url-shortener.md` — it is the reference — with this fixed anatomy:
   - **The problem statement** (verbatim, deliberately thin).
   - **The thought stream** — observation → consequence → question → fork, in first person.
   - **The clarifying questions** — each with the observation that birthed it.
   - **The tree** — a mermaid diagram of the branches, leaves tagged by module.
   - **Branch → module cross-map** — which of the 6 HLD modules each branch lands in.
   - **The collapse** — how the tree becomes the final diagram.
   - **Rote traps** — what *not* to do first.
3. Add a row to the index below.

---

## Index of solved problems

| # | Problem | File | Seed observation (first thought) |
|---|---------|------|----------------------------------|
| 10 | Google Drive / Dropbox | [`google-drive.md`](google-drive.md) | "Not storage — replication: a blob + its record, kept identical everywhere." |
| 14 | URL Shortener | [`url-shortener.md`](url-shortener.md) | "It's a mapping with two verbs: create and resolve." |
| 16 | Messaging App (WhatsApp-style) | [`messaging-app.md`](messaging-app.md) | "Send + receive, where receive means the server pushes; address = phone number." |
| — | LRU Cache | [`lru-cache.md`](lru-cache.md) | "A faster memory in front of a slower store; two verbs + which item dies when full." |
