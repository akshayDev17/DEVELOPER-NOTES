# M14 · Errata, gotchas, and version-dependence

> **Module question:** Where is the documentation easy to misread, and which version-dependent traps will an implementer hit?
> **Domain spine:** `page-views` events (200,000 per second at peak) $\rightarrow$ a partitioned, replicated Kafka topic $\rightarrow$ consumer groups (feed builder, abuse detector, search indexer, log store, and later an ML team).

---

## Table of contents

- [1. Where the documentation is easy to misread](#1-where-the-documentation-is-easy-to-misread)
- [2. The flexible versions, and the tagged-field traps](#2-the-flexible-versions-and-the-tagged-field-traps)
- [3. `ApiVersions` and the version check, exactly](#3-apiversions-and-the-version-check-exactly)
- [4. Reading a record batch — the traps](#4-reading-a-record-batch--the-traps)
- [5. Implementation pitfalls, in the order you will hit them](#5-implementation-pitfalls-in-the-order-you-will-hit-them)

---

Everything in this chapter is either (a) a place where the documentation is easy to misread, (b) a place where two primary sources differ, or (c) a trap that will cost you an afternoon.

## 1. Where the documentation is easy to misread
- **`batchLength` does not count itself, and does not count `baseOffset`.** "the total size of a record batch on disk is `batchLength + 12` bytes, which includes the 8-byte baseOffset and the 4-byte batchLength field itself." The "+12" is the whole of the confusion, and it is stated only in that one sentence of *Message Format*.
- **The CRC covers `attributes` onward, not the whole batch.** And it is **CRC-32C** for magic 2, **CRC-32** for magic 0/1 — two different polynomials in the same specification page family. The legacy statement is in the 2.x implementation page; the modern one is in *Message Format*.
- **`RECORDS` is `NULLABLE_BYTES`, not an array.** The type table defines it that way, and the 4.x protocol guide renders it as `NULLABLE_RECORDS`/`COMPACT_NULLABLE_RECORDS`. There is no `int32` array count of batches.
- **A `headerVersions` map is per *message version*, not per API.** `Produce` uses request header 1 for versions 0–8 and 2 for 9+. `Metadata` uses response header 0 for versions 0–8 and 1 for 9+. You cannot pick one header version per API.
- **`ApiVersionsResponse` uses response header v0 at every body version.** The schema says it in a comment and in `"headerVersions": { "0+": "0" }`; the protocol guide's header table does not mention the exception.
- **`clientId` is a `NULLABLE_STRING`, not `COMPACT_NULLABLE_STRING`, even in header v2.** Stated in the protocol guide's "Notes on reading the request format grammars" section, and nowhere else.
- **`Fetch` went flexible at v12, not at the same version as everyone else.** Most APIs went flexible between v3 and v9; `Fetch` waited for v12. A generic "flexible from v9" rule is wrong for `Fetch`, `SaslHandshake` (never) and several others. **Read `flexibleVersions` per message.**
- **`Metadata` v10 and v11 are unusable for topic ids.** The schema comment: "this functionality was not implemented on the server. Versions 10 and 11 should not use the topicId field or set topic name to null."
- **`ReplicaId` is not a plain field from `Fetch` v15 on.** It moved into the tagged `ReplicaState` struct at tag 1. A v15 consumer fetch must set no tag, which is indistinguishable from "not a follower" — and that is the design.
- **`OffsetCommit` versions 2–4 have `RetentionTimeMs`, version 5+ does not.** The field was removed, not deprecated. A client that always sends it produces a malformed request at v5+.

## 2. The flexible versions, and the tagged-field traps
- **Every struct gains a trailing tag buffer, so a flexible message has *more* tag buffers than you expect**: in `Produce` v9, one after the body, one after each topic, and one after each partition. An empty one is `00`.
- **Compact encodings redefine the meaning of `0` and `1`.** `COMPACT_STRING` of length `n` is a varint of `n+1`, so an *empty* string is `0x01`, and `0x00` means *null*. In the non-compact form, an empty string is `00 00` and null is `ff ff`.
- **A compact array of length 0 is `0x01`, not `0x00`.** Writing `0x00` where a non-nullable compact array is expected is a null array, and the broker will reject it.
- **Tagged fields are sorted ascending by tag, and the *size* of the payload is itself a varint.** A tag payload that is a struct has its own trailing tag buffer inside those bytes — `SupportedFeatures` in `ApiVersionsResponse` v3 is a compact array of structs, each with its own empty tag buffer ([M13 §11 Annotated byte samples](../m13-implementation/README.md#11-annotated-byte-samples)).
- **A tag you do not know must be skipped by size, not by guessing its type.** That is the whole point of the `size` field.
- **`flexibleVersions` is a per-message version *range*, and it starts where the schema says.** For `Produce` it is `"9+"`; for `Fetch` it is `"12+"`; for `SaslHandshake` it is `"none"`; for `ConsumerGroupHeartbeat` it is `"0+"` (flexible from birth).
- **A flexible request whose body you build from an old schema will still parse** — because unknown fields cannot appear, but a *missing* tag buffer will consume the next field as a tag count. The failure looks like "the broker rejects a field I never sent".

## 3. `ApiVersions` and the version check, exactly
This is the one place where the broker's behaviour is genuinely asymmetric, and it is documented across two sources (protocol guide + `RequestContext.java`).

| The client sends | The broker does |
|---|---|
| `ApiVersions` with a **supported** version | answers that version. Response header v0, body at that version |
| `ApiVersions` with an **unsupported** version, broker ≥ 2.4 | parses the header with **header v1** (the four common fields), does **not** parse the body, and answers with a **v0 `ApiVersionsResponse`** whose `errorCode = UNSUPPORTED_VERSION` and whose `supportedApiList` contains the `ApiVersions` versions the broker supports. The client retries at the intersection (KIP-511) |
| **any other API** with an unsupported version | throws `UnsupportedVersionException` internally. Because there is no response layout it can safely write for a version it does not know, the observable result is that **no response arrives and the connection is dropped** |
| **any API** with an unknown `requestApiKey` | `InvalidRequestException`; the connection is closed |
| a request whose body fails to parse | `InvalidRequestException`; the connection is closed (`INVALID_REQUEST` is the code when a response *is* produced for a per-item failure) |

- **The tolerant header parse is deliberate.** `RequestHeader.parse`'s javadoc: "If the request API version is not supported by this node, the corresponding header version may also be unknown. In this case, the header is parsed using version 1, which contains only the fields common to all header versions… Any remaining header bytes, including tagged fields, are left unread."
- **Consequence for a client: never pipeline an untested version assumption.** Because the failure is a *disconnect*, not an error code, a client that sends `Fetch` v13 to a v12 broker loses the socket and any other in-flight request with it.
- **Consequence for a broker: send `ApiVersions` first, and answer it at any version you can.** Advertising a narrow range is safer than advertising a wide one you handle incorrectly.
- **`UNSUPPORTED_VERSION` returning a v0 *body* is the only place in the protocol where "the response version differs from the request version" is legal.** The design doc says exactly that: "There is an exceptional case while retrieving supported API versions where the server can respond with a different version."
- **Kafka 4.0 removed the oldest API versions**, so "start at v0" is now wrong for `Produce` (3+), `Fetch` (4+), `ListOffsets` (1+), `CreateTopics` (2+), `OffsetCommit` (2+), `OffsetFetch` (1+), `DeleteTopics` (1+), `DescribeConfigs` (1+) — and the broker will treat a v0 request as an unsupported version and close.
- **`latestVersionUnstable: true`** in a message schema means the highest version is not yet considered stable and is disabled by default (`enableUnstableLastVersion`). On trunk that flag is set for `ProduceRequest`, `FetchRequest`, `ListOffsetsRequest`, `ApiVersionsRequest`, `InitProducerIdRequest`, `FindCoordinatorRequest`, `CreateTopicsRequest`, `AddPartitionsToTxnRequest` and `SaslAuthenticateRequest`. **A client should not use the last version of an API whose schema says `latestVersionUnstable`.**
- **Request header v3 exists on trunk and in no released protocol guide.** The schemas declare `"headerVersions": { … "N+": "3" }` and `RequestHeader` mentions "the client instance ID is a tagged field from header version 3". The released 3.9 and 4.4 protocol guides show only v1 and v2. Do not send v3 to a released broker.

## 4. Reading a record batch — the traps
- **Read the magic byte before deciding how to parse anything between `batchLength` and `magic`.** For magic < 2, `crc` is a CRC-32; for magic 2 it is a CRC-32C covering a different range. Both are documented; the docs put the sentence in the middle of the CRC paragraph.
- **`partitionLeaderEpoch` is inside `batchLength` but outside the CRC.** A batch re-checksummed without it is the correct behaviour; a batch whose CRC you expect to cover it is a permanent false `CORRUPT_MESSAGE`.
- **`lastOffsetDelta` is not a count.** It is `recordCount - 1` for a producer's batch, and after compaction the *first* records may be gone while the offsets are preserved — so `lastOffsetDelta` may exceed `recordCount - 1`. "On compaction, we preserve the first and last offset/sequence numbers from the original batch when the log is cleaned." A decoder must use `recordCount` to size an array and `lastOffsetDelta` to compute the batch's offset range.
- **An empty batch is legal** (`recordCount = 0`), and exists so that a producer's last sequence number survives compaction. Do not divide by `recordCount`.
- **`baseTimestamp` can change on compaction** and can be rewritten to a delete horizon with bit 6 set. A consumer that treats `baseTimestamp` as immutable history is wrong.
- **`recordCount` counts records, and compression does not change it.** Decompress first, then count.
- **The record's `length` is a *zig-zag varint*, so `0x18` is 12.** Reading it as unsigned LEB128 gives 24 and your offsets are wrong by 12 bytes per record.
- **A compressed batch's `records` region is the codec's own framing.** Kafka's snappy is the xerial block format, not raw snappy; LZ4 is a frame, not a block. Using a raw codec will "work" until it does not.
- **`zstd` needs `Produce` v7+ on both sides and `Fetch` v10+ on the consumer.** A broker must not send a zstd batch to a consumer whose Fetch version is below 10.
- **Do not split a batch across a `Fetch` response, and do not assume `partitionMaxBytes` is a hard cap.** The field descriptions themselves cite KIP-74: "cases where this limit may not be honored".
- **A `fetchOffset` inside a batch's offset range** (i.e. not on a batch boundary) is legal: return the batch and let the consumer skip records below the requested offset. `fetchOffset` is a logical position in the log, not a batch index.
- **Control batches must be filtered before the application sees them**, and the `abortedTransactions` list must be applied by the consumer, not the broker.

## 5. Implementation pitfalls, in the order you will hit them
1. **`clientId` is not compact.** Header v2, and it is still a 2-byte length.
2. **An empty tag buffer is one byte `00`, and every flexible struct has one — including the two headers.** `ApiVersionsResponse` is the sole exception: v0 header at all versions.
3. **Zig-zag varints.** `0x02` is 1, `0x01` is −1, `0x00` is 0. Both as values and as lengths.
4. **Compact vs non-compact**: `0` is null and `1` is empty in the compact forms; `-1` is null and `0` is empty in the plain forms.
5. **`Metadata`'s null array and empty array swapped meaning at v1.** Empty means *all* at v0 and *none* at v1+.
6. **`batchLength + 12` is the batch's total size**, and `crc` starts 21 bytes into the batch. <span style="color:red">**Error:** the `crc` field is at byte **17** of the batch (after `baseOffset` 8, `batchLength` 4, `partitionLeaderEpoch` 4, `magic` 1). The CRC *coverage* starts at byte 21 (`attributes`). Fix: say the CRC field is at offset 17 and it covers bytes 21 to the end.</span>
7. **The CRC is CRC-32C**, and it covers `attributes`→end, not the whole batch. Test with `123456789 → 0xE3069283`.
8. **`record length` is zig-zag.** One byte wrong and every subsequent record is garbage.
9. **One in-flight request per connection at the broker.** A client that sends two requests at once without pipelining logic may see them answered in order but must still correlate by `correlationId`.
10. **`acks=0` has no response.** Do not await a correlation id.
11. **`leaderId` may be `-1`.** That is `LEADER_NOT_AVAILABLE`, not a bug.
12. **`NOT_LEADER_OR_FOLLOWER` is the error for both "not the leader" and "not a replica"**, so the same handler serves `Produce`, `Fetch`, `ListOffsets` and `DeleteRecords`.
13. **`lastStableOffset` bounds `read_committed`, `highWatermark` bounds `read_uncommitted`.** Using the wrong one makes a transactional consumer read aborted data or hang.
14. **`abortedTransactions` null vs empty list.** Null means "not maintained"; empty means "maintained and none".
15. **`JOIN_GROUP` v4+ needs two rounds.** `MEMBER_ID_REQUIRED` (79) is not an error to log — it is the protocol's first round.
16. **`SyncGroup` from a follower sends an empty announcements array and blocks.** The coordinator holds it.
17. **A member must not commit offsets during `CompletingRebalance`** (`REBALANCE_IN_PROGRESS`), but *may* during `PreparingRebalance` from the previous generation. That asymmetry is in the state table only.
18. **`FindCoordinator` needs `coordinatorKeyType`.** `0` group, `1` transaction. One octet; forgetting it shortens the request by one byte.
19. **Throw away your metadata on the right errors only.** `NOT_LEADER_OR_FOLLOWER`, `LEADER_NOT_AVAILABLE`, `UNKNOWN_TOPIC_OR_PARTITION`, `FENCED_LEADER_EPOCH`, `UNKNOWN_LEADER_EPOCH`, and socket failures. Not on `MESSAGE_TOO_LARGE`.
20. **`throttleTimeMilliseconds` is not advice — sleep for it.** The broker mutes the channel if you do not, and a muted channel answers only after the delay.
21. **`SaslHandshake` is never flexible** and must be answered before anything but `ApiVersions`. A rejected mechanism gets a response *and then a close*.
22. **Do not send `ApiVersions` before TLS**, and do not expect TLS to be a Kafka message.
23. **A `CreateTopics` topic name with an error is not a failed request.** Per-item `errorCode` fields are the norm, top-level ones the exception.
24. **`AlterConfigs` replaces the whole config set**; use `IncrementalAlterConfigs` to change one key.
25. **Never recompute a batch you are relaying.** The broker must not re-encode: the producer's `crc32cValue` is over the producer's bytes, and re-encoding after setting `partitionLeaderEpoch` breaks nothing *only because* that field is outside the CRC. Re-encoding anything else breaks the CRC.
26. **A `Produce` retry with `acks=all` and no idempotence can duplicate**, and a retry *with* idempotence needs `max.in.flight.requests.per.connection <= 5` and a stable `producerId`. This is the one place where the client's own configuration is a correctness requirement, not a performance one.
27. **Do not assume `CompressionType` support.** A broker must answer `UNSUPPORTED_COMPRESSION_TYPE` (76) for a codec it was not built with, and the producer must be able to fall back.
28. **An `OffsetCommit` with a stale `generationId` must be rejected** (`ILLEGAL_GENERATION`), or a zombie consumer rewinds the group's position.

---

## Sources
- [Apache Kafka, "Protocol" guide](https://kafka.apache.org/protocol.html) — owns the wire protocol: framing, headers, types and versioning.
- [Kafka message schemas (`clients/src/main/resources/common/message`)](https://github.com/apache/kafka/tree/trunk/clients/src/main/resources/common/message) — owns the per-API request and response layouts.

**Verification note:** Split from `system-design/deep-applications/archive/kafka.md`. Claims are sourced inline and in [M18 §2 References](../m18-appendix/README.md#2-references); the limits of certainty are in [M18 §3 Notes on certainty](../m18-appendix/README.md#3-notes-on-certainty). Errors already found in this module are marked in red where they occur.
