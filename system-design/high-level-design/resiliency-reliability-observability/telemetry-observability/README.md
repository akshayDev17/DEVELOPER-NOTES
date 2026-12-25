# Telemetry & Observability (The 3 Pillars)

> **Objective**: Master the three observability signals — **metrics** (aggregated, alert-friendly), **distributed tracing** (per-request, debug-friendly), and **structured logging** (queryable events) — plus the **SLA / SLO / SLI & error-budget** framework that turns reliability into a countable, deliberately spendable resource.

🔙 [Back to Resiliency, Reliability & Observability](../README.md)

---

## Metrics

- **Metrics** are **time-series** measurements of system state — a stream of `(value, timestamp)` samples that can be aggregated, graphed, and alerted on.
- **Counter** — a **monotonically increasing total** (only ever goes up; resets on restart): e.g., `http_requests_total`, errors served. A single reading is meaningless — only the **rate between two scrapes** matters (`rate(http_requests_total[5m])`).
- **Gauge** — the **current value** of something that can go **up and down**: e.g., **queue depth**, in-flight requests, memory usage, temperature.
- **Histogram** — the **distribution of observations** in **pre-defined buckets** (`le="0.05"`, `le="0.1"`, `le="0.25"`, … `le="+Inf"`): e.g., request latency. Cumulative bucket counts (plus `_sum` / `_count`) let you derive **percentiles** like **p50 / p95 / p99**.
<a name="observability_stack"></a>- **Tools**: **Prometheus** — **pull-based** scraping of each service's `/metrics` endpoint, time-series storage, and the **PromQL** query language; **Grafana** — **dashboards** and alerting on top of Prometheus.
- **Key trade-off**: metrics are **aggregated** signals — **great for alerting** ("p99 > 500ms for 5 min", "queue depth > 10"), but **bad for debugging a single request**: they cannot tell you *which* specific request was slow or why.
- **Analogy** — *a car's dashboard*: the speedometer, fuel gauge, and temperature dial show **aggregated, current state** — you glance at them to know the car is healthy overall, and an alarm (check-engine light) tells you something is wrong. But the dashboard can't tell you which specific pothole you just hit or why this one trip felt slow — that needs a different signal.
- **Mental model**: metrics answer *"how is the system as a whole behaving?"* — count, level, and distribution.

---

## Distributed Tracing

- **Distributed tracing** follows **ONE request** across every **service boundary** it crosses, recording one **span** per unit of work done in each service.
<a name="trace_id"></a>- **Trace ID** — identifies the **whole request**; every span of that request shares the same `traceID`.
- **Span ID** — identifies **one unit of work in one service** (a single span carries service, operation, start time, duration, tags/attributes).
- **Parent-child span relationships** — each span records its **`parentSpanID`**, so all spans assemble into a **span tree** (root = the entry span; leaves = leaf calls such as a DB query or cache read).
- **Propagation**: trace/span IDs travel across RPC boundaries in **headers** (e.g., W3C **`traceparent`**) — the caller injects `traceID + parentSpanID`, the callee reads it, creates its own span, and forwards the same `traceID` downstream.
- **Tools**: **OpenTelemetry** — the **vendor-neutral** instrumentation standard + context **propagation** (one SDK exports to any backend); **Jaeger** — **UI + storage** for querying, visualizing, and comparing traces.
- **Critical path** — the **longest chain of spans** from root to leaf — is exactly **where the request's latency is spent**; optimizing that chain (faster DB query, caching) cuts end-to-end latency.
- **Origin**: **Dapper** (Google, 2010) — the seminal paper that introduced trace IDs, span IDs, sampling, and the span tree; Zipkin, Jaeger, and OpenTelemetry all descend from it.
- Tracing answers **"what happened to THIS request?"** — the **counterpart** to metrics' aggregation (metrics: *"how many? how fast overall?"*; traces: *"this one request — which services, which hops, where was the time?"*).
- **Analogy** — *a package's tracking history*: one parcel (one request) gets a **single tracking number** (trace ID) and a log entry at **every sorting facility it passes through** (each hop = a span with its own event ID / span ID, linked to the previous hop as its parent). You can replay the parcel's exact route and see which facility held it longest — that holding point is its **critical path**.
- **Mental model**: traces are **per-request**, hierarchical, and correlation-based — the debugging companion to metrics.

---

## Structured Logging

- **Structured logging** writes logs as **machine-readable events** — typically **JSON** with fields like `{timestamp, level, service, request_id, message, fields}` — instead of **free-form text** ("grep-able prose").
- **Why**: only structured events can be **centrally indexed and queried** — every field becomes a key a search engine can filter and aggregate on, with no fragile regex over text.
- **Tools — ELK Stack**: **Elasticsearch** (index/store), **Logstash** (ingest/transform), **Kibana** (search/visualize).
- **Why it beats grepping text files**: **correlate** every event sharing one `request_id` across services; **filter** by `level` or `service`; **aggregate** error counts per service — all impossible (or manual and fragile) with grep over prose; JSON also round-trips losslessly.
- **Analogy** — *a flight recorder vs a pile of handwritten notes*: a black-box **standardized report** (structured event: time, altitude, speed, warnings) can be ingested, indexed, and replayed to reconstruct exactly what happened; a stack of handwritten pilot notes (free text) must be read by a human, one line at a time, and can never be queried automatically.
- **Mental model**: logs are **events, not text** — treat them as an **event stream** to be shipped, indexed, and queried (Twelve-Factor App, *Logs*).

---

## Service Level Metrics — SLA / SLO / SLI & Error Budgets

- **SLI** (Service Level **Indicator**) — the **measured number**, e.g., **availability = successful requests / total requests** (other SLIs: latency percentiles, durability, throughput).
- **SLO** (Service Level **Objective**) — the **target you commit to**, e.g., **99.9% availability over 30 days** (an internal, quantified reliability goal).
- **SLA** (Service Level **Agreement**) — the **contract with customers**, usually **derived from the SLO**, often with **penalties** (SLO = internal ambition; SLA = external, legal commitment).
- **Error Budget** = **100% − SLO** — the amount of **unreliability you are allowed**; e.g., with a **99.9%** SLO you may be down **~43.2 min/month** (0.1% of 30 days × 24 h × 60 min).
- **Spending the budget**: while budget remains, teams may **release more aggressively / take risk** (the budget is the *room to experiment*); when the budget is **burned**, you must **slow down and fix reliability first** — no risky releases until it recovers.
- The budget turns **reliability into a finite resource you can deliberately spend** — a shared, quantified agreement between development and SRE about how much downtime is acceptable in exchange for velocity. (Google **SRE Book**, Ch. 3 *Embracing Risk* & Ch. 4 *Service Level Objectives*.)
- **Analogy** — *a monthly allowance*: each month you get a fixed allowance (the error budget, e.g., 43.2 minutes of downtime). Spend it on fun risky projects (bold releases) and it's fine — but once it's **gone, you stop spending** (no more risky releases) until next month refills it. If you blow the whole allowance in one weekend, you don't get extra — you tighten up and fix reliability first.
- **Mental model**: SLI is *measured*, SLO is *promised*, SLA is *contracted*, and the **error budget** is the *currency* that connects reliability to release velocity.

---

## Code Demos

- **`metrics`** — [`code/metrics/main.go`](code/metrics/main.go): a minimal stdlib-only registry with a **Counter** (`Inc`), a **Gauge** (`Set`), and a **Histogram** (`Observe` into buckets `le=0.05/0.1/0.25/0.5/1/2.5/5/+Inf`). It feeds 200 deterministic fake requests (seeded log-normal latencies + a noisy queue-depth wave), prints the **Prometheus text exposition** (`_total`, `_bucket{le=...}`, `_sum`, `_count`), and derives **p50/p95/p99** from the histogram buckets (compared against exact raw-sample percentiles).
  - Run: `cd code && go run ./metrics`
- **`tracing`** — [`code/tracing/main.go`](code/tracing/main.go): simulates ONE request flowing `api-gateway (A) → inventory (B) → [redis cache + catalog (C) → postgres]`, generating a `traceID`, per-span `spanID`s, `parentSpanID`s, and fixed durations. It prints the **span tree** (Jaeger-style indented hierarchy), the **`traceparent`-style propagation header** carried across each RPC hop, and identifies the **critical path** (longest root-to-leaf chain).
  - Run: `cd code && go run ./tracing`
- **`logging`** — [`code/logging/main.go`](code/logging/main.go): defines a `LogEvent` struct (timestamp, level, service, requestID, message, fields) and renders the **same event** as (a) a free-text line and (b) a JSON line. It then ingests 12 events from two services into a simulated **centralized log store** (JSON round-trip: Logstash → Elasticsearch) and runs **ELK-style queries**: filter by service, filter by level, error counts by service, and correlate every event sharing one `request_id`.
  - Run: `cd code && go run ./logging`
- **`slo`** — [`code/slo/main.go`](code/slo/main.go): implements the **SLI/SLO/error-budget math** over a 30-day window — seeded daily requests/failures (mostly healthy at ~0.01–0.1% errors, plus one bad day at ~5%). It computes daily availability (the SLI), the 30-day rolling availability against a **99.9% SLO**, the error budget (**0.1% ≈ 43.2 min/month**, 1.44 min/day allowance), per-day budget consumption and remaining budget, and shows the bad day blowing the budget → **"STOP RELEASES, FIX RELIABILITY FIRST"** verdict.
  - Run: `cd code && go run ./slo`

All demos are **stdlib-only**, deterministic (seeded randomness), self-terminating in well under 10 seconds, and each prints a final summary line.

---

# Appendix

- **Prometheus documentation**. *Metric Types* (Counter, Gauge, Histogram, Summary). https://prometheus.io/docs/concepts/metric_types/
- **Benjamin H. Sigelman, Luiz André Barroso, Mike Burrows, et al.** (Google, 2010). *Dapper, a Large-Scale Distributed Systems Tracing Infrastructure*. https://research.google/pubs/pub36356/
- **OpenTelemetry documentation**. *Traces*. https://opentelemetry.io/docs/concepts/signals/traces/
- **Jaeger documentation**. https://www.jaegertracing.io/docs/
- **Elastic**. *What is the ELK Stack?* https://www.elastic.co/what-is/elk-stack
- **The Twelve-Factor App**. *Logs* (treat logs as event streams). https://12factor.net/logs
- **Google SRE Book** (Beyer, Jones, Petoff, Murphy, eds., 2016). Chapter 3 *Embracing Risk* & Chapter 4 *Service Level Objectives*. https://sre.google/sre-book/
