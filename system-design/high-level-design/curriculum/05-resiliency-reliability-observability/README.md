# Phase 5: Resiliency, Reliability & Observability

🔙 [Back to High-Level Design master](../../README.md)

> **Objective**: Build fault-tolerant systems that self-heal, degrade gracefully, and expose end-to-end telemetry.

> **Source phase**: [Phase 5 of the HLD coursework](../../README.md#phase-5-resiliency-reliability--observability)

---

## Why this phase exists

Every distributed system eventually fails — the interview question is whether *you* know how it fails, how it contains the blast radius, and how you'd find out. This phase is the operational half of system design: the **resilience patterns** that keep a system alive when dependencies misbehave (circuit breakers, rate limiters, retries, bulkheads, dead-letter queues), and the **observability pillars** that tell you what the system is actually doing (metrics, traces, logs) plus the **SLO/error-budget** framework that turns reliability into a budget you can deliberately spend.

```mermaid
flowchart TD
    subgraph Phase5["Phase 5: Resiliency, Reliability & Observability"]
        R1["1. Resilience Patterns<br/>Circuit Breaker • Rate Limiting • Retry<br/>Bulkhead • Dead Letter Queues"]
        R2["2. Telemetry & Observability<br/>Metrics • Distributed Tracing • Structured Logging<br/>SLA / SLO / SLI & Error Budgets"]
    end
    R1 --> R2
```

---

## Core Topics (one directory each)

| # | Core Topic | Directory | Notes + Go demos |
|---|------------|-----------|------------------|
| 1 | **Resilience Patterns** | [`01-resilience-patterns/`](01-resilience-patterns/README.md) | Circuit Breaker (Closed/Open/Half-Open), Rate Limiting (Token/Leaky Bucket, Sliding Window, distributed), Retry with backoff + jitter, Bulkhead, DLQ |
| 2 | **Telemetry & Observability** | [`02-telemetry-observability/`](02-telemetry-observability/README.md) | Metrics (Prometheus/Grafana), Distributed Tracing (OpenTelemetry/Jaeger), Structured Logging (ELK), SLA/SLO/SLI & Error Budgets |

Each core-topic directory contains:
- a `README.md` — bullets, analogies, and interview-ready takeaways for every subtopic in the phase's "Core Topics to Master" list;
- a `code/` directory — runnable **Go** demonstrations (stdlib only) that make the concepts observable, e.g. `cd 01-resilience-patterns/code && go run ./circuit-breaker`.

---

## Suggested reading order

1. **Resilience Patterns** first — they are the *mechanisms* (what to do when things break).
2. **Telemetry & Observability** — the *signals* that tell you things are breaking (and whether your SLO survived the day).
