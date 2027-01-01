# Event Delivery Semantics (At-Most-Once, At-Least-Once, Exactly-Once)

> **Objective**: Know how many times a message can be delivered/processed between producer and consumer, what happens on every failure mode, and why "exactly-once" in practice usually means at-least-once + idempotency.

🔙 [Back to Asynchronous Processing & Event-Driven Architecture](../README.md)

## The Core Question

- **Delivery semantics** = how many times a message can be **delivered / processed** between producer and consumer: once, at least once, or at most once.
- **Failure modes drive the answer** — a semantics is only as strong as what it guarantees when things break:
  - **Crash after send** — producer sent the message but crashed before confirming; does it retry (risk of duplicate) or not (risk of loss)?
  - **Crash after process** — consumer did the work but crashed before acknowledging; will the broker redeliver the message (duplicate work) or trust it was done (possible loss)?
  - **Network retry** — a timeout is ambiguous: the message may or may not have arrived, so retries can create duplicates.
- Three named semantics: **at-most-once**, **at-least-once**, **exactly-once** — a spectrum of **loss vs. duplication vs. correctness guarantees**.

## At-Most-Once

- Message may be **lost but never duplicated** — the cheapest guarantee.
- **Producer sends, no retry**; **consumer processes without tracking acks** — if the consumer crashes mid-process or the network drops the message, it is simply gone.
- **Lowest overhead, fastest** — zero acknowledgment bookkeeping, zero dedup state.
- Acceptable **only for loss-tolerant data**: metrics samples, non-critical analytics, heartbeat/telemetry — a dropped sample is harmless.
- **Analogies**: throwing a **paper airplane** with a message — if it misses its target, it's gone forever, but you will never accidentally send two.

## At-Least-Once

- Message may be **duplicated but never lost** — the **most common default** in real systems.
- Achieved by **retries + acks**: producer **retries sends**; broker **redelivers unacked messages** (e.g., **SQS visibility timeout** re-delivers after the consumer fails to delete; **Kafka** consumers **commit the offset AFTER processing**, so a crash before commit → redelivery).
<a name="deduplication_id"></a>- The cost: **consumers MUST be idempotent** — a redelivery must be a **no-op**, not a second side effect.
- **Idempotency pattern**: use **unique deduplication IDs** (e.g., `order_id` / `event_id`); the consumer **stores every processed ID** (in a DB, cache, or store) and **skips anything already seen** — turning a duplicate into a no-op instead of a **double charge / double email / double insert**.
- **Analogies**: **registered mail with a delivery receipt** — the courier keeps retrying until you sign, so you might receive two copies and must recognize the duplicate (and ignore it).

## Exactly-Once

- Each message is processed **exactly once end-to-end** — the hardest guarantee; read it honestly in one of two ways:
- **(a) Exactly-once effect** — the practical reading: **at-least-once delivery + idempotent consumer + dedup = exactly-once semantics from the application's viewpoint**. The app sees each message take effect once, even if it was delivered twice.
- **(b) True exactly-once across systems** — requires **atomicity of the side effect AND the "already processed" marker**:
  - Write the **effect AND the dedup record in ONE atomic transaction** (e.g., same DB transaction: insert the order row + insert the processed-event ID together — either both commit or neither).
  - Or use **Kafka's transactional producer/consumer**: `enable.idempotence` gives **per-partition dedup**; **transactions span partitions** so a **consume-process-produce cycle commits atomically**; **read-committed consumers** only see fully-committed records.
- True cross-system exactly-once = **distributed transaction** (Kafka transactions or DB-level atomicity) — **expensive** (transactional coordination, higher latency, more state) and often unnecessary.
- **Analogies**: a **numbered ticket system** — each ticket can be redeemed only once; the ticket number is the **dedup ID**, and redemption is **recorded atomically** so a second attempt to redeem the same number is rejected.

## Interview Takeaway

- "Exactly-once" almost always means **at-least-once delivery + idempotent consumer** — say this explicitly in interviews.
- **True cross-system exactly-once** needs a distributed transaction (Kafka transactions or DB atomicity) and is **expensive** — justify it, don't default to it.
- Quick comparison: **at-most-once = no duplicates, may lose** → loss-tolerant data; **at-least-once = no loss, may duplicate** → requires idempotent consumers; **exactly-once = neither loss nor duplicates** → idempotency + atomic dedup (or transactions).

## Code Demos

- **`delivery-semantics`** — [`code/delivery-semantics/main.go`](code/delivery-semantics/main.go): simulates all three semantics on one message flow — at-most-once (crash loses an unprocessed message), at-least-once (redelivery causes a duplicate side effect), and the idempotent-consumer fix (dedup IDs make the redelivery a no-op → exactly-once effect).
- Run: `cd code && go run ./delivery-semantics`.

# Appendix

- **Narkhede, N.** (2017). *Exactly-Once Semantics are Possible: Here's How Apache Kafka Does It*. Confluent Blog. https://www.confluent.io/blog/exactly-once-semantics-are-possible-heres-how-apache-kafka-does-it/
- **Apache Kafka** (n.d.). *Exactly-once semantics* (documentation). https://kafka.apache.org/documentation/#semantics
- **Kleppmann, M.** (2017). *Designing Data-Intensive Applications* — Chapter 11 (Stream Processing). O'Reilly Media.
