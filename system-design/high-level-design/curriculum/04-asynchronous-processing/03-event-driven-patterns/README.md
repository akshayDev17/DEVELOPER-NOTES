# Architectural Patterns (CQRS, Event Sourcing, Change Data Capture)

> **Objective**: Master the three patterns that decouple how a system *writes* state from how it *reads* it — CQRS splits the models, Event Sourcing makes the event log the truth, and CDC streams database changes outward without dual-writes.

🔙 [Back to Asynchronous Processing & Event-Driven Architecture](../README.md)

## CQRS (Command Query Responsibility Segregation)

- **Core idea**: split the model that **mutates** state (**commands**, *write model*) from the model that **reads** state (**queries**, *read model*) — instead of one model doing both.
- **Write side**: optimized for **validation + writes** — **normalized**, transaction-friendly, enforces invariants (e.g., the order aggregate).
- **Read side**: **materialized views / read-optimized projections** — **denormalized**, pre-joined, cached, often a different shape from the write model (e.g., an order-summary dashboard vs. the order aggregate).
- **Why**: reads and writes have **different shapes and loads**; each side can now **scale and be optimized independently** (e.g., many read replicas, different storage tech per side).
- **When it's justified**: complex domains with **divergent read/write shapes**, or **high read-scaling needs**. The price: **eventual consistency between models** + more infrastructure — the write model **publishes events**; the read model **subscribes and rebuilds**.
- **Attribution**: Fowler's CQRS bliki + Greg Young.
- **Analogy**: a library with two entrances — one for **dropping off books** (the write side) and one for **browsing a constantly-updated catalog** of what's available (the read side). The catalog is a denormalized view of the shelves; it never holds the books, but it answers "what can I read?" instantly.

<a name="snapshot"></a><a name="replay"></a>## Event Sourcing

- **Core idea**: instead of storing the **current state**, store the **immutable, chronological sequence of events** (the deltas) that led to it — `AccountOpened`, `MoneyDeposited`, `MoneyWithdrawn`.
- **State is derived**: **replay** the events to rebuild the entity's current state (a **projection**).
- **Properties**:
  - **Full audit / history** — the log IS the truth; you can answer "what was the balance on March 3?"
  - **Replayability** — re-run events with fixed logic to correct derived state after a bug.
  - Events are **facts — never mutated, only appended**; an error is corrected by appending a **compensating event**, not by editing history.
- **Pitfalls**:
  - **Event schema evolution** — old events must still replay against new code.
  - **Event-store size** — mitigate with **snapshots** (periodic state checkpoints, replay from snapshot).
  - **Eventual consistency** with projections.
- **Analogy**: a **bank statement** vs. a **running balance** — the statement (the list of transactions) is the truth; the balance is just the transactions added up. You never "fix" a past transaction; you add a correction entry.

## CQRS + Event Sourcing Together

- The **classic pairing**: the **write side appends events** (ES); the **read side is a set of materialized projections fed by those events** (CQRS).
- The **event log becomes the integration backbone** — one stream of facts feeds every read model, analytics, and other services.
- Each service/projection keeps only the view it needs, rebuilt independently from the shared log.

## Change Data Capture (CDC)

- **Core idea**: stream **database mutations** (inserts/updates/deletes) out of the database by **reading the write-ahead log (WAL)** — no polling, no dual-writes.
- **Example**: **Debezium** tails the MySQL binlog / Postgres WAL and publishes change events to **Kafka**.
- **Use cases**: sync a **search index (Elasticsearch)** or cache from the DB; feed **analytics pipelines**; keep a **data lake** in sync; let microservices **react to DB changes** without dual-write inconsistency.
- **Why WAL**: it is the DB's **own ordered, authoritative record** of changes — no application-level **dual-writes** (which can diverge), no **polling lag**.
- **Analogy**: a **journalist** who reads the government's **official record book** (the WAL) rather than asking each department to report changes — they see **every amendment in order** as it's logged, with no department ever forgetting to report.

## Interview Takeaway

- **CQRS** splits read/write models; **ES** makes the event log the source of truth; **CDC** bridges the "database is the source of truth" world to the event-driven world **without dual-writes**.

## Code Demos

- **`cqrs-event-sourcing`** — [`code/cqrs-event-sourcing/main.go`](code/cqrs-event-sourcing/main.go): a bank account as an immutable event stream — write side appends events, state is rebuilt by replay (event sourcing), and a read-side projection serves a denormalized view (CQRS).
- **`cdc`** — [`code/cdc/main.go`](code/cdc/main.go): a database write-ahead log tailed by a Debezium-style connector that publishes change events (insert/update/delete with before/after payloads) to a downstream search index.
- Run: `cd code && go run ./cqrs-event-sourcing` and `go run ./cdc`.

# Appendix

- **Martin Fowler** (2011). *CQRS*. https://martinfowler.com/bliki/CQRS.html
- **Martin Fowler** (2005). *Event Sourcing*. https://martinfowler.com/eaaDev/EventSourcing.html
- **Greg Young** (2010). *CQRS Documents*. https://cqrs.files.wordpress.com/2010/11/cqrs_documents.pdf
- **Martin Kleppmann** (2015). *Turning the database inside out*. Confluent Blog. https://www.confluent.io/blog/turning-the-database-inside-out-with-apache-samza/
- **Debezium** documentation. https://debezium.io/
- **Martin Kleppmann** (2017). *Designing Data-Intensive Applications* — Chapter 11 (Stream Processing).
