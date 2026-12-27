# M10 · Kafka or a queue — what differs, and which to choose?

> **Module question:** Is Kafka a replacement for a queue or a better fit for certain jobs, and how do you choose?
> **Domain spine:** `page-views` events (200,000 per second at peak) $\rightarrow$ a partitioned, replicated Kafka topic $\rightarrow$ consumer groups (feed builder, abuse detector, search indexer, log store, and later an ML team).

---

## Table of contents

- [1. What a message is, and which to pick](#1-what-a-message-is-and-which-to-pick)
- [2. The other protocol — Kafka against AMQP, side by side](#2-the-other-protocol--kafka-against-amqp-side-by-side)

---

## 1. What a message is, and which to pick
Kafka is not a global upgrade over AMQP. It is an alternative that is better for certain jobs, and each gives up something to get what the other lacks.

The core difference is what a message *is*:

- **AMQP/RabbitMQ:** a task to be done. The broker tracks each message until a consumer acknowledges it, then removes it.
- **Kafka:** a fact that happened. It stays in the log for a set retention period, and each consumer group just remembers how far it has read.

| You need | Better fit | Why |
|---|---|---|
| Background jobs (send email, resize image) | RabbitMQ | Each job can be acknowledged, retried or dead-lettered on its own |
| Routing rules inside the broker | RabbitMQ | Exchanges and bindings do it; Kafka consumers filter for themselves |
| Priorities, per-message TTL | RabbitMQ | Built in; Kafka has neither |
| Many systems reading the same events independently | Kafka | One stored copy, each group reads at its own pace |
| Replaying old events | Kafka | Reading doesn't delete anything |
| Very high volume, long retention | Kafka | Partitions and sequential disk writes |

**To choose, ask: "after this message has been handled, will anyone need it again?"** If not, and it is work to be done, start with RabbitMQ. If so, lean towards Kafka.

The line is not absolute: RabbitMQ has Streams for replayable logs, and Kafka has added share groups for queue-style consumption. Many systems run both, using Kafka for the event history and RabbitMQ for the jobs.

## 2. The other protocol — Kafka against AMQP, side by side
This is not a competition and not a mapping. It is a table of the questions you would ask of either protocol, answered for both, so that a reader coming from AMQP 0-9-1 in this same directory can see immediately where their AMQP intuition will be wrong. Every Kafka cell is a claim made elsewhere in this document with a source; every AMQP cell is from the AMQP 0-9-1 specification and RabbitMQ's documentation.

| Question | Kafka | AMQP 0-9-1 |
|---|---|---|
| What is the model? | A **replicated, partitioned, ordered log**. Append; read at an offset. | A **broker-routed message queue**. Publish to an exchange; bind queues; deliver to consumers. |
| Who decides where a message goes? | The **client**: it names the partition explicitly and the broker enforces nothing about keys. | The **broker**: the exchange type and bindings decide, from the routing key and headers. |
| Are there named objects to declare? | Topics and partitions, via `CreateTopics`/`CreatePartitions`. | Exchanges, queues and bindings, via `exchange.declare`/`queue.declare`/`queue.bind`. |
| Push or pull? | **Pull, with a long poll.** `Fetch` with `maxWaitMs` and `minBytes`. | **Push.** `basic.deliver` is sent when the broker decides. |
| Where does the consumer's position live? | With the **consumer**: one 64-bit offset per partition, optionally committed to `__consumer_offsets`. | With the **broker**: a per-consumer unacknowledged-delivery set, tracked from the moment of delivery. |
| Acknowledgement model | **None per message.** "Acknowledged" is the consumer's position advancing. Nothing is deleted on consumption. | **Per delivery**: `basic.ack`/`nack`/`reject` against a per-channel `deliveryTag`. The broker removes the message. |
| Can the consumer replay? | **Yes, trivially** — seek to any offset still in the log. "A consumer can deliberately *rewind* back to an old offset and re-consume data. This violates the common contract of a queue." | **No.** Once acknowledged, the message is gone. Replay needs a new publish or a broker plugin. |
| Ordering | Guaranteed **within a partition**, never across partitions of a topic. | Guaranteed **within a queue**, by FIFO. Ambiguous across queues and with requeues. |
| How do multiple readers share the work? | **Consumer groups**: a partition is assigned to exactly one member of a group at a time. Separate groups each read the whole stream. | **Competing consumers**: round-robin delivery among all consumers on the queue; `x-single-active-consumer` for exclusivity. |
| How is partitioning expressed? | First-class: `partitionIndex` in the request; the client hashes the key (murmur2) or round-robins. | **Not at all.** Sharding is done by creating N queues and putting `N` in the routing key. |
| Retention | **Time- or size-based on the log**, per topic, default 168 hours. Plus **compaction** (keep the last value per key) and explicit `DeleteRecords`. | Deleted on acknowledgement (classic), on acknowledgement+quorum (quorum queues), or on TTL/length limits. |
| Delivery semantics | **At least once** by default. **Exactly once** achievable inside Kafka with the idempotent producer, transactions and `read_committed`. | At most once or at least once per consumer, by when you ack. Publisher confirms give at-least-once to the broker. No transactions across the consumer's work. |
| Transactions | A **producer-only** transaction spanning partitions and topics, with broker-written COMMIT/ABORT control batches and a `read_committed` filter. `InitProducerId`, `AddPartitionsToTxn`, `EndTxn`. | `tx.select/commit/rollback`: a **channel-scoped** batching of publishes and acks. Not durable across a broker crash, not atomic with the consumer's work. Publisher confirms are the usual alternative. |
| Error reporting | A **per-item `errorCode`** in the response, per topic and per partition, plus a few top-level ones. | A `channel.close` or `connection.close` with a numeric `reply-code`; hard errors kill the connection. |
| API style | A **flat catalogue of typed request/response pairs** named by a 16-bit key; every message is length-prefixed and schema-driven. | A **class/method ID hierarchy** (`classId`, `methodId`) with hand-written per-method argument lists, plus a content header + body frame sequence for message content. |
| Versioning and negotiation | `requestApiKey` + `requestApiVersion` in every request header; `ApiVersions` (key 18) negotiated first; **flexible versions** add tagged fields so the schema can grow without a version bump. | **One version in the protocol header** (`AMQP\x00\x00\x09\x01`); no per-method negotiation; RabbitMQ's extensions are gated by announced `capabilities`. |
| Wire framing | `int32` length prefix, then a header whose shape depends on the version, then a versioned body. **No frame terminator, no heartbeat frame, no frame-max negotiation.** | 7-octet frame header (`frameType`, `channelNumber`, `payloadSize`), payload, then a `0xCE` frame-end octet. Frame type 8 is a heartbeat. `frame-max` negotiated in `connection.tune`. |
| Multiplexing | **None inside a frame** — but many APIs on one TCP connection, matched by `correlationId`, and **one in-flight request per connection** at the broker. | **Channels** (1..`channelMaximum`) inside a connection, each an independent lane; channel 0 for connection-level methods. |
| Authentication | **SASL after the connection is up**, wrapped in Kafka messages (`SaslHandshake` + `SaslAuthenticate`), or TLS client certs. `ApiVersions` is answered *before* authentication. | **SASL in the handshake**, as part of `connection.start`/`start-ok`; `PLAIN`, `AMQPLAIN`, `EXTERNAL`, `RABBIT-CR-DEMO`. TLS is negotiated out of band. |
| Timestamps | **Per record**, in the batch, with a per-batch base and per-record delta. `CreateTime` or `LogAppendTime` selectable per topic. | **Per message property** (`timestamp`, a 64-bit POSIX time) or `expiration` as a per-message TTL. Not enforced by the broker unless it is a TTL. |
| Payload size limits | `max.message.bytes` and `socket.request.max.bytes` on the broker; `max.request.size` on the producer. **A batch is never split**, so `Fetch` may exceed `partition_max_bytes` by one batch. | `frame-max` (default 131072) bounds a frame; content body is split across body frames. |
| The server can start a conversation | **Never.** Every message is a response to a request. | **Yes**: `basic.deliver`, `basic.return`, `channel.flow`, `connection.blocked`, `basic.cancel`. |
| Connection liveness | `connections.max.idle.ms` on the broker (sample default 10 minutes); the **group** has a session timeout, but the **connection** does not heartbeat. | A negotiated **heartbeat interval** with a heartbeat frame (type 8) that either side may send; any traffic counts. |
| What is a "message" on the wire? | A **record** inside a **record batch** (magic 2) with one CRC-32C per batch and a shared format used by producer, broker and consumer. | A **method** (`basic.publish`) followed by a **content header** frame and one or more **content body** frames. No checksum. |
| Can a broker serve bytes without decoding? | **Yes, deliberately**: the batch is opaque, so the broker uses `sendfile(2)` and a consumer receives the producer's exact bytes. | No; the broker must parse properties to route, and content is re-encoded into frames. |

---

## Sources
- [Apache Kafka, "Protocol" guide](https://kafka.apache.org/protocol.html) — owns the wire protocol: framing, headers, types and versioning.
- [Kafka message schemas (`clients/src/main/resources/common/message`)](https://github.com/apache/kafka/tree/trunk/clients/src/main/resources/common/message) — owns the per-API request and response layouts.

**Verification note:** Split from `system-design/deep-applications/archive/kafka.md`. Claims are sourced inline and in [M18 §2 References](../m18-appendix/README.md#2-references); the limits of certainty are in [M18 §3 Notes on certainty](../m18-appendix/README.md#3-notes-on-certainty).
