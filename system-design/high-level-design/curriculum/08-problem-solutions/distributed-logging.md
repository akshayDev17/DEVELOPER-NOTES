# Distributed Logging / Metrics / Observability — Thought Tree

🔙 [Back to Problem Solutions & Thought Trees](./README.md) · [Back to HLD master](../../README.md)

> **Problem (verbatim, thin)**: "Design a distributed logging / metrics / observability system (Datadog / Prometheus-scale)."

---

## Contents

1. [Seed](#seed)
2. [The thought stream (with tool retrieval)](#the-thought-stream-with-tool-retrieval)
   - [Thought 1 — the firehose never pauses, and it arrives faster than storage can absorb → an ingest buffer](#thought-1--the-firehose-never-pauses-and-it-arrives-faster-than-storage-can-absorb--an-ingest-buffer)
   - [Thought 2 — metrics, logs, traces are three different shapes → polyglot persistence](#thought-2--metrics-logs-traces-are-three-different-shapes--polyglot-persistence)
   - [Thought 3 — a metric is a high-cardinality time series → a time-series DB](#thought-3--a-metric-is-a-high-cardinality-time-series--a-time-series-db)
   - [Thought 4 — a log is a free-form event, not a number → structured logging + search engine](#thought-4--a-log-is-a-free-form-event-not-a-number--structured-logging--search-engine)
   - [Thought 5 — one request fans out across N services → trace context propagation](#thought-5--one-request-fans-out-across-n-services--trace-context-propagation)
   - [Thought 6 — recording every span is itself expensive → sampling](#thought-6--recording-every-span-is-itself-expensive--sampling)
   - [Thought 7 — billions of series, sampled every second, forever → downsampling + retention tiers](#thought-7--billions-of-series-sampled-every-second-forever--downsampling--retention-tiers)
   - [Thought 8 — someone must be paged automatically → alert evaluation at scale](#thought-8--someone-must-be-paged-automatically--alert-evaluation-at-scale)
3. [The collapse: tree → diagram](#the-collapse-tree--diagram)
4. [Tool-composition summary](#tool-composition-summary)
5. [Rote traps](#rote-traps)

---

## Seed

> "Before a single box, what *is* this thing? A fleet of services — hundreds or thousands of them — each emits **metrics** (a number over time), **logs** (a free-form event), and **traces** (the path one request took through many services). Together they are a **firehose**: a continuous, never-pausing stream that arrives in bursts, is **high-cardinality** (billions of distinct series, each with its own label set), and must be **ingested, stored, queried, and alerted on** — while the storage stays bounded (so older data is **downsampled and eventually dropped**) and any one request must be **correlated** across every service it touched (so a trace has to carry its identity across process boundaries)."

Two facts to hold from that seed: the **four verbs** — ingest, store, query, alert — and the **two load-bearing shapes** — high cardinality (billions of series) and three *different* signal kinds (metric, log, trace).

---

## The thought stream (with tool retrieval)

### Thought 1 — the firehose never pauses, and it arrives faster than storage can absorb → an ingest buffer

> "The first verb is **ingest** — and the first thing to notice is that the *emit* rate is not the *store* rate. Traffic bursts: a deploy, a flash sale, a noisy neighbor. In that instant the fleet produces a spike of metrics and logs far beyond what the storage layer can write in real time. Yet the services being observed must never slow down, block, or lose a measurement because the observability pipeline is busy — observability is a *side-effect*, and it is not allowed to hurt the thing it observes."

**Clarifying question #1 — "Do producers write straight into storage, or is there a buffer between them?"**

*Observation that birthed it:* emit is bursty and must be fire-and-forget from the service's point of view — so "ingest" needs a shock absorber, not a synchronous write.

**The fork:** synchronous write-through → a burst either drops data or backpressures into the very services you're watching (unacceptable); a durable buffer → producers append and move on, consumers drain at their own rate.

🧰 **Retrieve: Apache Kafka [L5]** — the ingest buffer is an append-only **commit log [L2]** partitioned into **topics/partitions [L2]**; every service appends, and the downstream indexers/writers pull at their own pace. This is exactly the "shock absorber" role of a **message broker [L5]**.

### Thought 2 — metrics, logs, traces are three different shapes → polyglot persistence

> "Follow the data. The firehose is not one stream — it is *three* streams that only look alike because they're all 'telemetry'. A **metric** is an aggregated number over time: you query *'p99 latency over the last hour, grouped by service'*. A **log** is a free-form event: you search *'errors containing "timeout"'*. A **trace** is a tree of spans: you traverse *'the path of request #abc'*. Three shapes, three access patterns — and one store that serves all three well serves none of them well."

**Clarifying question #2 — "One unified store, or a store per signal type?"**

*Observation that birthed it:* the three signals have different write shapes (aggregate vs append vs tree) and different read shapes (aggregate vs full-text search vs traversal) — so storage is the first fork.

**The fork:** one unified store → you bend a single schema to fit all three and get slow everything; polyglot → a **time-series DB** for metrics, a **search engine** for logs, a **trace store** for traces.

🧰 **Retrieve: Polyglot persistence [L4]** — pick a store family per access pattern, integrated by the trace/log/metric IDs they share. The next three thoughts open each box.

### Thought 3 — a metric is a high-cardinality time series → a time-series DB

> "A metric is the tuple `(name, labels, timestamp, value)` — and the cardinality is the killer: `http_requests_total{service, endpoint, status, region}` multiplies out to **billions of series**. The only query that matters is *'aggregate a time range, grouped by labels'*. A row store would do a billion-row scan per query; a KV store can't range-scan. What this needs is **columnar, append-only storage** where each series sits contiguously, so a scan reads one column and aggregates it."

**Clarifying question #3 — "What store serves 'aggregate a time range, grouped by labels' over billions of series?"**

*Observation that birthed it:* the read is a range-scan-plus-aggregation and the write is a constant append — the columnar/append-only profile, not the row/OLTP profile.

**The fork:** relational/KV (row-shaped, JOINs, wrong access pattern) → collapses at cardinality; columnar append-only TSDB → contiguous series, cheap scans and aggregation.

🧰 **Retrieve: Prometheus [L5]** — a pull-based scraper with time-series storage and the PromQL query language. Its store is **columnar (OLAP) [L4]** in shape, with background **compaction [L3]**; its vocabulary is **Counter / Gauge / Histogram / Summary [L2]**, and the number you alert on is a **percentile (p50/p95/p99) [N]** — all of it **metrics [N]**.

### Thought 4 — a log is a free-form event, not a number → structured logging + search engine

> "A log line is not a metric: it is an *event* — 'request failed with a timeout on route /checkout'. You do not aggregate it; you *search* it. But free-form prose is unsearchable at scale, so the first move is to force the event into **structured, machine-readable JSON** (fields, not prose). Then the question becomes: what indexes a firehose of JSON events for sub-second full-text search?"

**Clarifying question #4 — "Are logs free-form text or structured events, and what serves full-text search over them?"**

*Observation that birthed it:* logs are queried by *search* ("show me error events containing X in the last five minutes"), which is an inverted-index workload, not an aggregation workload.

**The fork:** free-form text → unsearchable at scale; structured JSON + a **search engine** → an **inverted index** turns terms into postings for sub-linear lookup.

🧰 **Retrieve: Search engine [L4]** (deployed as the **ELK Stack [L5]** — Logstash ingest, Elasticsearch index/store, Kibana search) — under it an **inverted index [L2]** plus **BM25 [L3]** relevance. The discipline that makes it work is **structured logging** (JSON events): store fields, not prose.

### Thought 5 — one request fans out across N services → trace context propagation

> "Now the *correlation* verb. A single user request touches 20 services; when it's slow, the evidence is scattered across 20 services' logs and metrics, and nothing ties them together. To answer *'where did this request spend its time'*, each service must record its *share* of the work and hand the request a shared identity as it hops. That identity has to **ride the RPC boundary** — a header that says *'this is request #abc, my span is #123, child of #122'*."

**Clarifying question #5 — "How is one request's path through N services correlated?"**

*Observation that birthed it:* a slow request's latency is split across many services, so the unit of work must be joinable — and the join key must travel *with* the request.

**The fork:** no correlation → grep N services' logs by timestamp and guess (hopeless at scale); a **trace ID** propagated in headers, each service emitting **spans** linked by **parent span ID** into a **span tree**.

🧰 **Retrieve: Trace context propagation (traceparent) [L3]** — carry **Trace ID [L1]** + **Span ID [L1]** across RPC boundaries in W3C headers; each span is a node in a **span tree [L2]** (parent–child links). The vendor-neutral way to ship it is **OpenTelemetry [L5]**, queried through **Jaeger [L5]** — the whole thing being **distributed tracing [N]** in the Dapper line.

### Thought 6 — recording every span is itself expensive → sampling

> "Tracing has a hidden cost: instrumenting every operation, at the firehose's rate, consumes CPU and storage comparable to the value the traces return. The instrumentation must cost less than the insight it buys — and you do not need *every* trace; you need a *representative* sample plus *all* of the slow and failing ones."

**Clarifying question #6 — "Do we record every trace, or sample?"**

*Observation that birthed it:* a trace is a write per operation, so "record everything" reintroduces the unbounded-storage problem that tracing was meant to answer.

**The fork:** record all → the instrumentation tax and storage blow up to match the firehose; sample → keep a representative subset (head-based, fixed rate) and always keep errors and slow requests.

🧰 **Retrieve: Trace sampling [L3]** — Dapper's technique for bounding overhead while keeping the interesting tail. Sampling is the *trace-side* twin of the retention decision in Thought 7: both are "bound the storage by keeping less of the old / less of the unimportant."

### Thought 7 — billions of series, sampled every second, forever → downsampling + retention tiers

> "Follow the growth. Billions of series × one sample per second × forever is not a number you can store. But *recency* is everything: last week you want per-second resolution; last month, per-minute; last year, hourly — and past some horizon, you want it gone. So the storage is not one flat pile; it is a **ladder of tiers**, each coarser and cheaper than the one before, and old data is **rolled up** into the next rung until it expires."

**Clarifying question #7 — "Do we keep raw data forever, or bound storage by downsampling and expiring?"**

*Observation that birthed it:* storage grows monotonically with the firehose, and old data is queried coarsely or not at all — so resolution should decay with age.

**The fork:** keep everything → unbounded, and most of it is never looked at again; downsample + retain → roll 1s→5m→1h as data ages (hot/fast → cold/object), then **TTL-expire** it.

🧰 **Retrieve: downsampling + retention tiers [L4]** — an L4 strategy composed from catalog primitives: **Snapshot [L2]** (roll a raw series into a coarser checkpoint), **TTL-based eviction [L4]** (expire a tier on schedule), and, on the trace side, the **Trace sampling [L3]** from Thought 6. (In production this tier is where a long-term remote-storage backend such as Thanos/Cortex/M3 would own the downsampled blocks; the catalog's L5 anchor stays Prometheus.)

### Thought 8 — someone must be paged automatically → alert evaluation at scale

> "Dashboards are **pull** — a human looks. But nobody is watching at 3 a.m. So the system must *notice* on its own: *'if p99 latency > 500 ms for 5 minutes, page the on-call'*. That rule must be **evaluated continuously**, against billions of series — and one central process scanning everything every few seconds is both a single point of failure and a throughput wall."

**Clarifying question #8 — "How are alert rules evaluated continuously at this scale, without one big scanner?"**

*Observation that birthed it:* an alert is a rule evaluated over time (an **SLI [N]** measured against an **SLO [N]**), and at billions of series the evaluation must be sharded exactly like the data it scans.

**The fork:** one central evaluator → a single point of failure that cannot keep up; evaluate *in the TSDB's pull path*, sharded with the data, and **dedup + rate-limit** the notifications so a fleet-wide outage pages once, not ten thousand times.

🧰 **Retrieve: alert evaluation at scale [L4]** — the strategy is to co-locate rule evaluation with the sharded TSDB (**Prometheus [L5]** evaluates rules on pull; **Grafana [L5]** renders and fires) and to cap the notification fan-out with **rate limiting [L4]** + **token bucket [L3]**. Alerting scales by *sharding the evaluation* and *throttling the output*.

---

## The collapse: tree → diagram

The tree had eight forks; each one that "changed the diagram" left a box behind. The buffer exists because emit outruns store (Thought 1); three stores exist because the three signals have three access patterns (Thoughts 2–5); the trace side-channel exists because the join key must ride the RPC (Thought 5); the retention ladder and the sampling exist because storage must stay bounded (Thoughts 6–7); and the alerting arrow exists because noticing must be automatic and sharded (Thought 8).

```mermaid
flowchart LR
    A["Service A"] -. "trace context (traceparent)" .-> B["Service B"]
    A -->|"metrics · logs · spans"| IN["Ingest Buffer<br/>(Kafka)"]
    B -->|"metrics · logs · spans"| IN

    IN -->|"metrics"| TS["Time-Series DB<br/>(Prometheus, columnar)"]
    IN -->|"logs"| LX["Search Index<br/>(ELK, inverted index)"]
    IN -->|"spans"| TR["Trace Store<br/>(Jaeger, sampled)"]

    TS -->|"downsample + TTL retention tiers"| RT["Cold storage<br/>(coarse, expiring)"]
    TS --> G["Grafana<br/>(query + alerting)"]
    G -->|"rate-limited page"| O["On-call"]
```

---

## Tool-composition summary

| Fork | Tool retrieved | Level | Why *this* tool |
|---|---|---|---|
| emit outruns store, must not backpressure the fleet | **Apache Kafka** | L5 | durable append-only buffer decouples producers from consumers |
| metrics/logs/traces are three shapes | **Polyglot persistence** | L4 | one store family per access pattern |
| aggregate a time range over billions of series | **Prometheus** (+ columnar, compaction) | L5 (L4/L3) | append-only columnar TSDB with PromQL |
| logs are searched, not aggregated | **Search engine** (ELK Stack) | L4 (L5) | inverted index + BM25 for full-text |
| correlate one request across N services | **Trace context propagation (traceparent)** + OpenTelemetry | L3 (L5) | shared ID rides the RPC boundary |
| recording every span is costly | **Trace sampling** | L3 | bounded overhead, keep the interesting tail |
| billions of series forever | **downsampling + retention tiers** (Snapshot, TTL-based eviction) | L4 | resolution decays with age; storage stays bounded |
| rules evaluated continuously at scale | **alert evaluation at scale** (rate limiting, token bucket) | L4 | shard evaluation with the data, throttle the output |

---

## Rote traps

- ❌ Opening with "we'll use Prometheus + Kafka + Jaeger" before observing that the firehose is *three different shapes* (metric, log, trace) and *high-cardinality*.
- ❌ Treating logs, metrics, and traces as one stream ("just telemetry") — they have different write and read shapes, so one store serves none well.
- ❌ Writing metrics into a relational row store because "it's just data" — the access pattern (range-scan + aggregate over billions of series) forces columnar/append-only.
- ❌ Keeping raw data forever — storage grows monotonically with the firehose; resolution must decay with age (downsample + TTL tiers).
- ❌ Tracing every request — recording every span reintroduces the unbounded-storage problem; sample, and keep the slow/error tail.
- ❌ Correlating a request by grepping logs by timestamp — the trace ID must ride the RPC boundary (context propagation), not be inferred after the fact.
- ❌ One central alert evaluator scanning all series — evaluation must be sharded with the data, and notifications rate-limited so an outage pages once.
