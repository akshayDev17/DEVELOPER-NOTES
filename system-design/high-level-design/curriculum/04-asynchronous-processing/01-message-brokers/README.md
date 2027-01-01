# Message Broker Architecture (Kafka vs RabbitMQ vs SQS)

> **Objective**: Know why a broker sits between producers and consumers, and be able to contrast the three dominant architectures — **RabbitMQ** (smart broker, per-message delivery), **Kafka** (dumb broker, replayable commit log), **SQS** (fully managed, at-least-once) — and pick one on the spot for any interview system.

🔙 [Back to Asynchronous Processing & Event-Driven Architecture](../README.md)

---

## 1. Why a Broker at All

- **Decouples producers from consumers**: the producer publishes and moves on — it does **not wait** for the consumer, so each side ships, scales, and fails independently.
- **Buffers bursts & absorbs backpressure**: when a consumer is slow or down, messages **pile up in the broker** instead of overwhelming the producer or being dropped.
- **Independent scaling & retries**: add more consumers to drain a backlog; a failed task can be **retried** without the producer knowing or caring.
- **Resilience to consumer downtime**: the broker holds messages until the consumer is back, so the system keeps accepting work while one component is down.
- **One-liner**: the broker is the *shock absorber* between a firehose producer and a fragile consumer.

<a name="rabbitmq_sqs"></a>## 2. RabbitMQ (AMQP) — "Smart Broker, Dumb Consumer"

- **The broker does the routing**; consumers are passive — they just sit on a queue and receive what the broker delivers.
<a name="routing_key"></a>- **Exchanges + routing keys + bindings**: a producer publishes to an **exchange** with a **routing key**; the exchange type decides the match:
  - **`direct`** — exact routing-key match → one queue (task dispatch).
  - **`fanout`** — broadcast to *all* bound queues (pub/sub).
  - **`topic`** — wildcard pattern on the routing key (`orders.*`, `*.eu`).
  - The **binding** connects an exchange to a queue with a routing pattern.
- **Queues hold messages until a consumer acks**: a message sits in the queue until a consumer fetches it *and* acknowledges it.
- **Message acknowledgments**: the consumer must send `ack`, or the broker **redelivers** the message (to the same or another consumer) — this is what makes delivery survive consumer crashes; `nack`/`reject` triggers explicit redelivery or **dead-lettering**.
- **Transient vs durable queues**: **durable** queues (with persistent messages) survive a **broker restart**; **transient** queues vanish with it — durability costs performance.
- **Per-message delivery — no replay**: once `ack`ed, the message is **deleted from the queue**; consumers don't track offsets (the broker does), so old messages can't be re-read.
- **Good for**: **task distribution / work queues / RPC-style** request-response with **complex routing** (priority queues, per-task dispatch, routing keys).
- **One-liner**: per-message work queues with rich routing — *not* a history.

### Analogy

- *A postal service that sorts mail by address*: you drop a letter at the post office (**exchange**), it's sorted by address (**routing key + bindings**) into exactly one recipient's mailbox (**queue**). The recipient must **sign for it** (**ack**) — if they don't, the postman **redelivers** it later. Delivered letters are gone: you can't ask the post office to re-read last week's mail.

<a name="kafka"></a>## 3. Apache Kafka — "Dumb Broker, Smart Consumer"

<a name="commit_log"></a>- **The broker is an append-only distributed commit log**: an **ordered, immutable** sequence of records — nothing is deleted on consumption.
<a name="topic_partition"></a>- **Topics → partitions**: a **topic** splits into **partitions** for **parallelism**; each partition is an ordered log, so messages *within* a partition are strictly ordered, while order across partitions is only **loose** (keyed messages hash to the same partition → per-key order).
<a name="consumer_group"></a><a name="fan_out"></a>- **Consumer groups**: each partition is consumed by **exactly one** consumer in the group → a group scales **up to the number of partitions** (extra consumers sit idle); multiple *independent* groups each read the **full stream** (queue + pub/sub semantics in one).
<a name="offset"></a>- **Consumers track their own offsets**: the consumer stores where it left off → **message replayability** — it can re-read from **any offset**, because the log is retained by time/size, *not* deleted on consumption.
- **Zero-copy OS transfers**: Kafka serves data straight from the **page cache** via `sendfile()` — no userspace copies — a key reason for its **high throughput** (hundreds of thousands of msg/s per broker).
- **Good for**: **stream processing, event buses, audit logs, data pipelines** — anything needing history, replay, or multiple independent consumers.
- **One-liner**: a durable, replayable history of everything that happened — *not* a per-message work queue.

### Analogy

- *A public town ledger / event log*: everyone **appends** entries in order and nobody erases anything. Anyone can come back **later and re-read any page from the start** (replay from any offset), and many readers can each keep their **own bookmark** (offset) without disturbing each other.

## 4. AWS SQS — Fully Managed, Zero-Ops

- **Fully managed**: no servers, partitions, or offsets — you just `SendMessage`/`ReceiveMessage`; AWS handles replication and failover.
- **At-least-once delivery**: a message can be delivered **more than once** → consumers must be **idempotent**.
- **Visibility timeout**: a fetched message is **hidden** (in flight); if the consumer doesn't **delete** it within the timeout, it becomes **visible again** and can be redelivered → **duplicates are possible** (the classic "process twice" pitfall).
- **Standard queues**: **best-effort ordering**, very high throughput, at-least-once.
- **FIFO queues**: **strict order**, **exactly-once** processing (dedup window), throughput capped at **~300 msg/s** (up to 3,000 batched).
- **No consumer groups, no replay**: once deleted, messages are gone — you cannot re-read history.
- **Simplest to operate**: the default for **decoupling in AWS-native apps** — SNS → SQS fan-out, Lambda-triggered consumers, **dead-letter queues** for failures.
- **One-liner**: the "just works" managed queue — you trade control and ordering for zero operations.

### Analogy

- *A self-service locker room with a timeout*: you take an item off the shelf (**receive**); if you don't **confirm** within the timeout it goes **back on the shelf** for someone else to take — which is why you might see the same item twice. Items are one-at-a-time, and once confirmed they're gone; you can't re-read yesterday's shelf.

## 5. Choosing Between Them (Interview Cheat Sheet)

- **Complex routing / per-task work / RPC-style jobs** → **RabbitMQ** (exchanges + routing keys, acks, per-message consumption).
- **High-throughput streams, replay, audit logs, multiple independent consumers / event bus** → **Kafka** (commit log, consumer-owned offsets, consumer groups).
- **Zero-ops, AWS-native decoupling, simplest to operate** → **SQS** (managed, at-least-once; FIFO when strict order is required).
- **Quick matrix**:
  - *Delivery model*: RabbitMQ = delete-on-ack; Kafka = append-only, retain + replay; SQS = delete-on-confirm, at-least-once.
  - *Ordering*: RabbitMQ = per-queue; Kafka = per-partition (strong); SQS = best-effort (standard) / strict (FIFO).
  - *Consumer state*: RabbitMQ = broker tracks; Kafka = consumer tracks (offsets); SQS = broker tracks (visibility timeout).
  - *Scale ceiling*: RabbitMQ = ~thousands msg/s per node; Kafka = hundreds of thousands msg/s; SQS = elastic, effectively unlimited.
  - *Ops burden*: RabbitMQ = self-managed; Kafka = self-managed, ops-heavy (partitions, retention, KRaft/ZooKeeper); SQS = zero.

## Code Demos

- **`commit-log`** — [`code/commit-log/main.go`](code/commit-log/main.go): an append-only commit log (Kafka's model) — partitions, consumer groups, consumer-owned offsets, and replaying the log from offset 0.
- **`amqp-queue`** — [`code/amqp-queue/main.go`](code/amqp-queue/main.go): a RabbitMQ-style queue — direct-exchange routing keys, ack/nack with redelivery, transient vs durable semantics.
- Run: `cd code && go run ./commit-log` and `go run ./amqp-queue`.

---

# Appendix

- **Jay Kreps, Neha Narkhede, Jun Rao** (2011). *Kafka: a Distributed Messaging System for Log Processing*. NetDB '11 workshop.
- **Jay Kreps** (2013). *The Log: What every software engineer should know about real-time data's unifying abstraction*. LinkedIn Engineering Blog. https://engineering.linkedin.com/distributed-systems/log-what-every-software-engineer-should-know-about-real-time-datas-unifying
- **RabbitMQ documentation**. https://www.rabbitmq.com/
- **Apache Kafka documentation**. https://kafka.apache.org/documentation/
- **AWS SQS documentation**. https://docs.aws.amazon.com/sqs/
- **Martin Kleppmann** (2017). *Designing Data-Intensive Applications* — Chapter 11 (Stream Processing).
