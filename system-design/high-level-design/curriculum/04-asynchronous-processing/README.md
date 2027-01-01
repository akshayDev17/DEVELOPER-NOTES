# Phase 4: Asynchronous Processing & Event-Driven Architecture

🔙 [Back to High-Level Design master](../../README.md)

> **Objective**: Decouple synchronous user requests from background processing using message queues, streams, and pub-sub brokers.

> **Source phase**: [Phase 4 of the HLD coursework](../../README.md#phase-4-asynchronous-processing--event-driven-architecture)

---

## Why this phase exists

Synchronous request-response coupling is the default — but it breaks at scale: a slow downstream blocks the caller, bursts overwhelm consumers, and one hot path drags everything with it. This phase is the **asynchronous toolkit**: brokers that decouple producers from consumers (Kafka, RabbitMQ, SQS), the **delivery semantics** that define what "processing a message" even means (at-most-once / at-least-once / exactly-once), and the **event-driven patterns** that restructure an application around immutable events instead of mutable state (CQRS, Event Sourcing, Change Data Capture).

```mermaid
flowchart TD
    subgraph Phase4["Phase 4: Asynchronous Processing & Event-Driven Architecture"]
        T1["1. Message Broker Architecture<br/>Kafka vs RabbitMQ vs SQS"]
        T2["2. Event Delivery Semantics<br/>At-most-once • At-least-once • Exactly-once"]
        T3["3. Architectural Patterns<br/>CQRS • Event Sourcing • Change Data Capture"]
    end
    T1 --> T2 --> T3
```

---

## Core Topics (one directory each)

| # | Core Topic | Directory | Notes + Go demos |
|---|------------|-----------|------------------|
| 1 | **Message Broker Architecture** | [`01-message-brokers/`](01-message-brokers/README.md) | RabbitMQ (smart broker, acks, routing keys) vs Kafka (dumb broker, commit log, consumer groups, replay) vs AWS SQS |
| 2 | **Event Delivery Semantics** | [`02-delivery-semantics/`](02-delivery-semantics/README.md) | At-most-once, At-least-once (idempotent consumers, dedup IDs), Exactly-once (Kafka transactions) |
| 3 | **Architectural Patterns** | [`03-event-driven-patterns/`](03-event-driven-patterns/README.md) | CQRS (write vs read models), Event Sourcing (immutable event log), Change Data Capture (WAL streaming, Debezium) |

Each core-topic directory contains:
- a `README.md` — dense, exam-ready bullets with analogies for every subtopic in the phase's "Core Topics to Master" list;
- a `code/` directory — runnable **Go** demonstrations (stdlib only), e.g. `cd 01-message-brokers/code && go run ./commit-log`.

---

## Suggested reading order

1. **Message Broker Architecture** first — the *plumbing* (how messages actually move).
2. **Event Delivery Semantics** — what *guarantees* you can promise on top of that plumbing (and why consumers must be idempotent).
3. **Architectural Patterns** — how whole systems get *restructured* around events (CQRS, Event Sourcing, CDC).
