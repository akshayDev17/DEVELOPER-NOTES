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

Across the **32 solved problems**, the tools sort by how often a fork retrieves them *(counts are approximate "retrieve-mentions"; a tool retrieved twice in one problem counts twice)*:

| Tool | Level | Mentions | What it's always for |
|---|---|---|---|
| **L1 — Primitive** | | | |
| [`TTL` / lease / EXPIRE](../curriculum/00-networking-foundations/03-edge-infrastructure/README.md#3-ttl-the-dial-between-freshness-load-and-agility) | L1 | ~18 | every expiring hold, cache entry, lock |
| [`idempotency key`](../curriculum/05-resiliency-reliability-observability/01-resilience-patterns/README.md#idempotency_keys) | L1 | ~10 | every retry-safe side-effect |
| [Version token / sequence](../curriculum/03-distributed-systems-theory/02-consistency-models/README.md#version_token) | L1 | ~9 | every "my last write" cursor |
| [`Offset`](../curriculum/04-asynchronous-processing/01-message-brokers/README.md#offset) | L1 | ~4 | every consumer's position in a log |
| [Routing key / binding](../curriculum/04-asynchronous-processing/01-message-brokers/README.md#routing_key) | L1 | ~4 | every message's address |
| [`Deduplication ID`](../curriculum/04-asynchronous-processing/02-delivery-semantics/README.md#deduplication_id) | L1 | ~2 | every duplicate detector |
| [`Fencing token`](../curriculum/03-distributed-systems-theory/03-distributed-transactions-consensus/README.md#fencing_token) | L1 | ~1 | every stale-writer guard |
| [Trace ID / Span ID](../curriculum/05-resiliency-reliability-observability/02-telemetry-observability/README.md#trace_id) | L1 | ~1 | every request's identity across services |
| **L2 — Data structure** | | | |
| [`Topic` / `Partition` / `Consumer group`](../curriculum/04-asynchronous-processing/01-message-brokers/README.md#topic_partition) | L2 | ~28 | Kafka's internal skeleton |
| [`Counter` / `Gauge` / `Histogram`](../curriculum/05-resiliency-reliability-observability/02-telemetry-observability/README.md#metrics) | L2 | ~12 | every metric's shape |
| [`Commit log` / `WAL`](../curriculum/04-asynchronous-processing/01-message-brokers/README.md#commit_log) | L2 | ~11 | every append-only durable record |
| [`Inverted index` / `Posting list`](../curriculum/02-database-architectures-storage-partitioning/03-database-types/README.md#inverted_index) | L2 | ~8 | every full-text search |
| [`Hash ring` / `Virtual nodes`](../curriculum/02-database-architectures-storage-partitioning/04-scaling-partitioning/README.md#the-hash-ring) | L2 | ~6 | every consistent placement |
| [`Snapshot`](../curriculum/04-asynchronous-processing/03-event-driven-patterns/README.md#snapshot) | L2 | ~4 | every checkpoint / as-of copy |
| [`Vector clock` / `Version vector`](../curriculum/03-distributed-systems-theory/02-consistency-models/README.md#4-happened-before-and-vector-clocks) | L2 | ~2 | every concurrent-write detector |
| [`Bloom filter`](../curriculum/02-database-architectures-storage-partitioning/02-storage-engines/README.md#bloom_filter) | L2 | ~2 | every "definitely not present" check |
| **L3 — Protocol & algorithm** | | | |
| [Compare-and-set (CAS)](../curriculum/03-distributed-systems-theory/02-consistency-models/README.md#cas) | L3 | ~18 | every atomic claim (seat, stock, rate) |
| [`WebSocket` / SSE / long-poll](../curriculum/00-networking-foundations/02-communication-paradigms/README.md#4-websockets) | L3 | ~12 | every live / server-push channel |
| [Replay](../curriculum/04-asynchronous-processing/03-event-driven-patterns/README.md#replay) | L3 | ~12 | every rebuild / re-read of the past |
| [`gRPC` / `REST` / `Protobuf`](../curriculum/00-networking-foundations/02-communication-paradigms/README.md#3-grpc-and-protocol-buffers) | L3 | ~11 | every service-to-service contract |
| [`Consistent hashing`](../curriculum/02-database-architectures-storage-partitioning/04-scaling-partitioning/README.md#consistent-hashing) | L3 | ~9 | every placement that survives node churn |
| [`Token bucket` / `Sliding window`](../curriculum/05-resiliency-reliability-observability/01-resilience-patterns/README.md#token_bucket) | L3 | ~5 | every rate-limit algorithm |
| [`BM25` / PageRank](../curriculum/02-database-architectures-storage-partitioning/03-database-types/README.md#bm25) | L3 | ~5 | every relevance / authority ranking |
| [Anti-entropy / Merkle tree](../curriculum/02-database-architectures-storage-partitioning/04-scaling-partitioning/README.md#anti_entropy) | L3 | ~4 | every efficient divergence reconciliation |
| **L4 — Strategy & pattern** | | | |
| [Caching (cache-aside)](../curriculum/01-scalability-building-blocks/03-distributed-caching/README.md#cache-aside-lazy-loading) | L4 | ~26 | every hot path |
| [Sharding](../curriculum/02-database-architectures-storage-partitioning/04-scaling-partitioning/README.md#sharding-horizontal-partitioning) | L4 | ~21 | every scale-out |
| [Fan-out (on write vs read)](../curriculum/04-asynchronous-processing/01-message-brokers/README.md#fan_out) | L4 | ~17 | every one-to-many materialization |
| [Replication](../curriculum/02-database-architectures-storage-partitioning/04-scaling-partitioning/README.md#replication) | L4 | ~13 | every durability / availability |
| [Delivery semantics (at-least / exactly-once)](../curriculum/04-asynchronous-processing/02-delivery-semantics/README.md#at-least-once) | L4 | ~13 | every message's guarantee |
| [State machine / lifecycle](../curriculum/03-distributed-systems-theory/03-distributed-transactions-consensus/README.md#state_machine) | L4 | ~10 | every trip / order / shipment |
| [Rate limiting](../curriculum/05-resiliency-reliability-observability/01-resilience-patterns/README.md#token_bucket) | L4 | ~9 | every abuse / throttle |
| [Circuit breaker / retry / backoff](../curriculum/05-resiliency-reliability-observability/01-resilience-patterns/README.md#1-circuit-breaker-closed-open-half-open) | L4 | ~9 | every dependency failure |
| **L5 — System & service** | | | |
| [`Redis`](../curriculum/01-scalability-building-blocks/03-distributed-caching/README.md#redis) | L5 | ~22 | the cache / counter / lock store |
| [Apache `Kafka`](../curriculum/04-asynchronous-processing/01-message-brokers/README.md#kafka) | L5 | ~17 | the async backbone |
| [`CDN`](../curriculum/00-networking-foundations/03-edge-infrastructure/README.md#6-cdn-caches-at-points-of-presence) | L5 | ~14 | the edge for bytes |
| [Elasticsearch (search engine)](../curriculum/02-database-architectures-storage-partitioning/03-database-types/README.md#7-search-engines-elasticsearch-opensearch) | L5 | ~8 | the search index |
| [`Prometheus` / `OpenTelemetry` / `Grafana`](../curriculum/05-resiliency-reliability-observability/02-telemetry-observability/README.md#observability_stack) | L5 | ~6 | the observability stack |
| [Cassandra / DynamoDB / Spanner / `ZooKeeper`](../curriculum/02-database-architectures-storage-partitioning/03-database-types/README.md#9-choosing-summary) | L5 | ~5 | the distributed stores |
| [S3 / object store](../curriculum/02-database-architectures-storage-partitioning/03-database-types/README.md#object_store) | L5 | ~5 | the blob store |
| [RabbitMQ / SQS](../curriculum/04-asynchronous-processing/01-message-brokers/README.md#rabbitmq_sqs) | L5 | ~4 | the task queue |
| **N — Not a tool** | | | |
| [CAP / availability-vs-consistency](../curriculum/03-distributed-systems-theory/01-fundamental-theorems/README.md#cap-theorem) | N | ~9 | the partition tradeoff you cite |
| [Exactly-once effect](../curriculum/04-asynchronous-processing/02-delivery-semantics/README.md#exactly-once) | N | ~6 | the guarantee you *achieve*, not apply |
| [Eventual / causal consistency](../curriculum/03-distributed-systems-theory/02-consistency-models/README.md#6-eventual-consistency) | N | ~3 | the consistency level you name |
| [Read-your-writes](../curriculum/03-distributed-systems-theory/02-consistency-models/README.md#read_your_writes) | N | ~1 | the session guarantee |
| [Linearizability](../curriculum/03-distributed-systems-theory/02-consistency-models/README.md#2-linearizability) | N | ~1 | the strongest single-object guarantee |

> **The skeleton of an HLD answer**: a **cache** for the hot path, a **shard key** for scale, a **queue** for the async part, a **CDN** for the bytes, an **idempotency key** for any retryable side-effect, and a **rate limiter** at every boundary. Six tools do most of the work; the rest are situational.

The **full catalog** of every tool in the coursework — not just the ones these problems happened to use — is extracted module-by-module in [`tool-catalog.md`](tool-catalog.md), with the grain-size view in [`tool-levels.md`](tool-levels.md).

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

## Index of solved problems — learn in this order

> **Like LeetCode:** don't pick at random. Start **Easy** (the building blocks), then **Medium** (one whole system), then **Hard** (correctness under concurrency + many-way coordination). Each tier reuses the tools of the one before: the Easy set teaches snowflake IDs, the hash ring, TTL, rate limiting and the prefix index; Medium composes those into fan-out, sharding, replication and CDNs; Hard adds sagas, exactly-once, OT/CRDT and deterministic ordering on top.

| # | Problem | File | Seed observation (first thought) |
|---|---------|------|----------------------------------|
| **🟢 Easy — the building blocks** | | | |
| 29 | Unique ID Generator | [`unique-id-generator.md`](unique-id-generator.md) | "Uniqueness + sortability without a coordinator: time + machine + sequence." |
| 30 | Consistent Hashing | [`consistent-hashing.md`](consistent-hashing.md) | "Add/remove a node and only ~K/N keys remap, never all." |
| — | LRU Cache | [`lru-cache.md`](lru-cache.md) | "A faster memory in front of a slower store; two verbs + which item dies when full." |
| 28 | Distributed Rate Limiter | [`distributed-rate-limiter.md`](distributed-rate-limiter.md) | "A shared atomic counter across N instances, keyed per user/IP." |
| 14 | URL Shortener | [`url-shortener.md`](url-shortener.md) | "It's a mapping with two verbs: create and resolve." |
| 12 | Typeahead / Autocomplete | [`typeahead.md`](typeahead.md) | "Every keystroke is a <50ms prefix lookup; frequencies rebuild offline." |
| **🟡 Medium — one whole system** | | | |
| 19 | Notification Service | [`notification-service.md`](notification-service.md) | "One event fans out to channels; never twice (idempotency), never lost (retry + DLQ)." |
| 5 | Ad Click Aggregator | [`ad-click-aggregator.md`](ad-click-aggregator.md) | "Count a firehose of clicks, grouped by ad and time, exactly once despite drops/dupes." |
| 13 | Distributed KV Store | [`distributed-kv-store.md`](distributed-kv-store.md) | "Hash ring + quorum + anti-entropy: the Dynamo recipe." |
| 15 | Object Storage (S3-like) | [`object-storage.md`](object-storage.md) | "Content-addressed chunks + erasure coding + a sharded metadata index." |
| 11 | Web Crawler / Search Engine | [`web-crawler.md`](web-crawler.md) | "Fetch the whole web politely, dedup, and build an inverted index." |
| 21 | Proximity / Yelp | [`proximity-service.md`](proximity-service.md) | "Businesses within radius R of a point — a read-heavy spatial containment lookup." |
| 10 | Google Drive / Dropbox | [`google-drive.md`](google-drive.md) | "Not storage — replication: a blob + its record, kept identical everywhere." |
| 31 | Distributed Logging / Observability | [`distributed-logging.md`](distributed-logging.md) | "Ingest a high-cardinality firehose, correlate traces, bound storage." |
| 18 | Distributed Message Queue | [`distributed-message-queue.md`](distributed-message-queue.md) | "A durable append-only partitioned log; every consumer walks it with its own cursor." |
| 16 | Messaging App (WhatsApp-style) | [`messaging-app.md`](messaging-app.md) | "Send + receive, where receive means the server pushes; address = phone number." |
| 1 | Twitter / X News Feed | [`twitter-news-feed.md`](twitter-news-feed.md) | "One post fans out to N followers; the design hangs on when those N copies get materialized." |
| 2 | Instagram / Pinterest Feed | [`instagram-feed.md`](instagram-feed.md) | "Bytes (huge, immutable) vs metadata (small, mutable) — two shapes, two access patterns." |
| 3 | Facebook News Feed & Graph | [`facebook-news-feed.md`](facebook-news-feed.md) | "Ranked posts over a social graph; the core is graph + ranking, fan-out downstream." |
| 4 | TikTok Recommendation Stream | [`tiktok-feed.md`](tiktok-feed.md) | "A model-ranked 'For You' stream; every watch/like feeds back, videos prefetch instantly." |
| 9 | Spotify / Audio Streaming | [`spotify.md`](spotify.md) | "Small chunks cached ahead from the edge; per-user library in a separate store." |
| 6 | YouTube / Video Sharing | [`youtube.md`](youtube.md) | "Upload → transcode → CDN; metadata separate from bytes." |
| 7 | Netflix Video Delivery | [`netflix.md`](netflix.md) | "Encode once into many bitrates, place at the edge ahead of demand." |
| 8 | Live Streaming (Twitch) | [`live-streaming.md`](live-streaming.md) | "Sub-second ingest → transcode → segment → fan-out + chat side-channel." |
| 23 | Google Maps | [`google-maps.md`](google-maps.md) | "Shortest path on a planet-sized graph, re-ranked by live traffic." |
| **🔴 Hard — correctness under concurrency + many-way coordination** | | | |
| 20 | Uber / Ride Dispatch | [`uber.md`](uber.md) | "Find the nearest available driver in real time; the core is the spatial index + match." |
| 22 | Food Delivery | [`food-delivery.md`](food-delivery.md) | "Three parties, one order that advances through fallible phases (a saga)." |
| 17 | Google Docs | [`google-docs.md`](google-docs.md) | "Two people edit one text, no lock; both copies converge (OT vs CRDT)." |
| 24 | Ticketmaster / Flash Sale | [`ticketmaster.md`](ticketmaster.md) | "100k people race for one seat; the unbreakable rule is zero double-booking." |
| 25 | Payment Gateway | [`payment-gateway.md`](payment-gateway.md) | "Exactly-once money movement via idempotency + a double-entry ledger + reconciliation." |
| 26 | E-Commerce Platform | [`ecommerce-platform.md`](ecommerce-platform.md) | "Search the catalog, reserve stock with TTL, place a saga order, CDC the index." |
| 27 | Stock Exchange | [`stock-exchange.md`](stock-exchange.md) | "Microsecond matching under a strict, deterministic total order; event-sourced." |
