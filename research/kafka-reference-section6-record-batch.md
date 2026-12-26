# Reference archive — §6 (the record batch), pre-derivation version

This is the full, previously-written content of §6 (the record batch) in `kafka.md`, saved here for reference before that chapter was rebuilt using the same first-principles derivation method used in `amqp.md` (Origins → one question per section → each section's last question opens the next).

All facts here remain accurate and sourced from the Kafka protocol guide, the message schemas, the design docs and the KIPs. They are re-derived in the main document rather than stated directly, so the reasoning is visible. Section numbers and cross-references below are the **old** numbering.

---

## 6. The sub-problem: what are the actual bytes of "a record"? — the record batch

**The problem.** A record is not a request field. It is a binary object with its own versioned format, its own variable-length integers, its own checksum, and its own compression container — and the same bytes must be readable by the producer, the broker and the consumer, on the wire and on disk. You cannot implement `Produce` or `Fetch` without being able to write and read it exactly.

**The solution in one line.** A **record batch** (magic byte 2): a 61-byte header carrying the base offset, a length, an epoch, a magic byte, a **CRC-32C**, an attributes bit field, the offset and timestamp deltas, a producer id, an epoch, a base sequence and a record count — followed by the records region, which is either the records themselves or the same records compressed. Each record is a varint length followed by attributes, a timestamp delta, an offset delta, a key, a value and headers.

---

### 6.1 Magic 0 / 1: the legacy message set, and why it matters here

"Prior to Kafka 0.11, messages were transferred and stored in *message sets*." You will not write these, but you will *see* them: a topic created on a very old broker, a log segment not yet rewritten, or a very old client. The shape is worth knowing so you can reject it cleanly.

```
MessageSet (Version: 0) => [offset message_size message]
    offset       => INT64
    message_size => INT32
    message => crc magic_byte attributes key value
        crc        => INT32
        magic_byte => INT8
        attributes => INT8
            bit 0~2: 0 none, 1 gzip, 2 snappy
            bit 3~7: unused
        key   => BYTES
        value => BYTES

MessageSet (Version: 1) => [offset message_size message]
    ... message => crc magic_byte attributes timestamp key value
        attributes:
            bit 0~2: 0 none, 1 gzip, 2 snappy, 3 lz4
            bit 3: timestampType (0 create time, 1 log append time)
            bit 4~7: unused
        timestamp => INT64
```

What changed with magic 2 (KIP-101, Kafka 0.11), all in one direction — *batching*:

| Feature | magic 0 / 1 | magic 2 (record batch) |
|---|---|---|
| container | one message per `offset/message_size` pair; an array of them with **no array count** ("Note that although message sets are represented as an array, they are not preceded by an int32 array size like other array elements in the protocol") | one batch with `recordCount` and per-record *deltas* |
| offsets | one per message | one `baseOffset` for the batch, `offsetDelta` per record |
| timestamps | one per message | one `baseTimestamp` for the batch, `timestampDelta` per record |
| compression | recursive: an "outer" message whose value is a compressed inner message set | the records region of one batch, compressed in place |
| checksum | **CRC-32**, from magic byte to value | **CRC-32C**, from attributes to end of batch |
| idempotence | impossible — no producer id | `producerId`, `producerEpoch`, `baseSequence` |
| transactions | impossible — no control batches | `isTransactional`, `isControlBatch`, transaction markers |
| headers | none | per-record key/value headers |

- **Magic 2 has been the only format written since Kafka 0.11.** The type table still calls the field `RECORDS` and its definition still says `NULLABLE_BYTES`, but the content is a sequence of *v2* batches.
- **Read the magic byte first, always.** "It is located after the magic byte, which means that clients must **parse the magic byte before deciding how to interpret the bytes between the batch length and the magic byte**." The CRC's *coverage* depends on the magic: `INT32` crc for magic < 2, `UINT32` crc for magic 2. If you are handed magic 0 or 1, decode it as a legacy message set or fail with a clear error — do not silently reinterpret the bytes.
- **A mixed sequence is legal in theory**: a fetch response's `records` region is a concatenation of batches, and the region is walked by length (`batchLength + 12`) regardless of each batch's magic.

---

### 6.2 The record batch, byte by byte

Verbatim from Kafka's *Message Format* page (`docs/implementation/message-format.md`), with the byte offsets that follow from it:

```
baseOffset: int64
batchLength: int32
partitionLeaderEpoch: int32
magic: int8 (current magic value is 2)
crc: uint32
attributes: int16
    bit 0~2:
        0: no compression
        1: gzip
        2: snappy
        3: lz4
        4: zstd
    bit 3: timestampType
    bit 4: isTransactional (0 means not transactional)
    bit 5: isControlBatch (0 means not a control batch)
    bit 6: hasDeleteHorizonMs (0 means baseTimestamp is not set as the delete horizon for compaction)
    bit 7~15: unused
lastOffsetDelta: int32
baseTimestamp: int64
maxTimestamp: int64
producerId: int64
producerEpoch: int16
baseSequence: int32
recordsCount: int32
records: [Record]
```

Laid out against byte positions, for magic 2 with no compression:

```
 off  size  field                    plain code name
----  ----  -----------------------  ------------------------------------
  0     8   baseOffset               baseOffset
  8     4   batchLength              batchLength
 12     4   partitionLeaderEpoch     partitionLeaderEpoch
 16     1   magic                    magicByte                (must be 2)
 17     4   crc                      crc32cValue        ── CRC-32C ──┐
 21     2   attributes               attributesBitField            │
 23     4   lastOffsetDelta          lastOffsetDelta               │  the CRC covers
 27     8   baseTimestamp            baseTimestampMilliseconds     │  exactly these
 35     8   maxTimestamp             maxTimestampMilliseconds      │  bytes:
 43     8   producerId               producerId                    │  off 21 .. end
 51     2   producerEpoch            producerEpoch                 │
 53     4   baseSequence             baseSequence                  │
 57     4   recordsCount             recordCount                   │
 61     n   records                  recordsRegion  ◄──────────────┘
----  ----  -----------------------  ------------------------------------
 total = batchLength + 12
```

Rules that are easy to get wrong, all from the same page:

- **`batchLength` is "the number of bytes from the current position (immediately after the batchLength field) to the end of the batch. In other words, the total size of a record batch on disk is `batchLength + 12` bytes, which includes the 8-byte baseOffset and the 4-byte batchLength field itself."** So `batchLength` counts `partitionLeaderEpoch` through the end of the records — **not** itself, and **not** `baseOffset`.
- **`crc` is `uint32`** (the type table says `UINT32`), not `int32`. Writing it signed is harmless in practice — the bytes are the same — but a decoder that sign-extends it into a 64-bit field and compares will mismatch.
- **The CRC covers offsets 21..end**: attributes and everything after it. It excludes `batchLength`, `partitionLeaderEpoch`, and `magic`.
- **`baseOffset` is `-1` in a Produce request** and is filled in by the leader on append. A batch that arrives with a real `baseOffset` from a producer is either a retry or a bug.
- **`partitionLeaderEpoch` is `-1` from a producer** and is filled in by the leader.
- **`maxTimestamp`** is the maximum of `baseTimestamp + timestampDelta` over the records, as the producer computed it. In a batch with `LogAppendTime`, the broker overwrites both the timestamps and this field.
- **`recordCount` counts records, not bytes**, and after compression the records region is *decompressed first* to count. The design doc: "the broker decompresses the batch in order to validate it. For example, it validates that the number of records in the batch is same as what batch header states."
- **`producerId` / `producerEpoch` / `baseSequence` are all `-1`** for a non-idempotent producer, which is the only correct encoding of "no idempotence". (`producerEpoch` is `int16`, so `-1` = `ff ff`.)
- **An empty batch is legal** after compaction (§5.6): `recordCount = 0`, records region empty, `batchLength = 49`.

---

### 6.3 The attributes bit field, all sixteen bits

| Bits | Mask | Name | Values |
|---|---|---|---|
| 0–2 | `0x0007` | compression codec | `0` none, `1` gzip, `2` snappy, `3` lz4, `4` zstd. 5–7 unused → `UNSUPPORTED_COMPRESSION_TYPE` (76) |
| 3 | `0x0008` | timestamp type | `0` = CreateTime (the producer's timestamp is kept), `1` = LogAppendTime (the broker overwrites it) |
| 4 | `0x0010` | isTransactional | `1` = this batch belongs to a transaction, so `producerId` must be a real id |
| 5 | `0x0020` | isControlBatch | `1` = a transaction marker; **must not be returned to applications** |
| 6 | `0x0040` | hasDeleteHorizonMs | `1` = `baseTimestamp` is the delete horizon for compaction |
| 7–15 | `0xFF80` | unused | must be 0; a reader should ignore them |

- **`attributes` is `int16`, big-endian.** `00 00` is a plain, uncompressed, CreateTime, non-transactional, non-control batch. `00 20` is a control batch. `00 10` is transactional. `00 08` is LogAppendTime. `00 01` is gzip.
- **The compression codec is entirely the producer's choice**, and a consumer must be able to decode any of the five. The broker does not recompress.
- **`isControlBatch` is how the transaction markers travel.** "A control batch contains a single record called the control record. Control records should not be returned to applications." A broker that returns control records to a consumer, or a consumer that surfaces them, breaks `read_committed`.

---

### 6.4 Each record, byte by byte

```
length: varint
attributes: int8
    bit 0~7: unused
timestampDelta: varlong
offsetDelta: varint
keyLength: varint
key: byte[]
valueLength: varint
value: byte[]
headersCount: varint
Headers => [Header]

Header:
headerKeyLength: varint
headerKey: String
headerValueLength: varint
Value: byte[]
```

- **`length` is a zig-zag varint of the record's body size** — the bytes after the length field. `length = 12` is written `0x18`. Getting this wrong shifts everything.
- **`attributes` is one byte and every bit is unused.** Write `00`.
- **`timestampDelta` is a `varlong`** (zig-zag, 64-bit): `recordTimestamp = baseTimestamp + timestampDelta`.
- **`offsetDelta` is a `varint`**: `recordOffset = baseOffset + offsetDelta`. A batch of 3 records has deltas 0, 1, 2, and `lastOffsetDelta = 2`.
- **`keyLength`/`valueLength` are zig-zag varints with `-1` meaning null.** A null value is a **tombstone** on a compacted topic (§5.6). A null key is legal on a non-compacted topic (and is what a keyless produce gives you, which changes partitioning — §7.4).
- **`headersCount` is a varint of the number of headers**; each header is `varint keyLength`, UTF-8 key bytes, `varint valueLength`, value bytes.
- **A header key must not be null; a header value may be.** "The key of a record header is guaranteed to be non-null, while the value of a record header may be null."
- **Header order is preserved** end to end: "The order of headers in a record is preserved when producing and consuming."
- **`length` and the two length prefixes are signed zig-zag varints.** That is the single densest source of bugs in a hand-written encoder, so §11.3 gives a working one and §11.11 gives the verified bytes.

---

### 6.5 Compression: what exactly gets compressed

- **Only the records region.** "Note that when compression is enabled, the compressed **record data** is serialized directly following the count of the number of records." The batch header — including `crc`, `attributes` and `recordCount` — stays plain.
- So a compressed batch is: `… baseSequence, recordsCount, <compressed bytes>`. The decompressed bytes are exactly what an uncompressed `records` region would have been: `recordCount` records back to back.
- **The codec's own framing is inside those bytes.** For gzip there is a gzip member; for snappy the Kafka-specific block format; for lz4 an LZ4 frame; for zstd a zstd frame. You need a real codec implementation, not just a stream.
- **zstd exists from Produce request v7 and Fetch request v10** — "Starting in version 7, records can be produced using ZStandard compression. See KIP-110" and "Version 10 indicates that we can use the ZStd compression algorithm". A producer must not *send* zstd before the broker's `Produce` max version is ≥ 7; a broker must not send zstd to a client whose `Fetch` max version is < 10.
- **The broker does not decompress on the read path.** It writes the batch compressed, sends it compressed, and the consumer decompresses. That is why the batch has to be self-describing.
- **Compression is batch-wide, so batching is what makes compression work.** "Compression is of full batches of data, so the efficacy of batching will also impact the compression ratio (more batching means better compression)."
- **Compressing changes nothing else.** A compressed batch's `crc` covers the *compressed* bytes (they are what follows `crc`), so you compute the CRC after compressing.

---

### 6.6 Timestamps: create time vs log append time

- Each batch has one `baseTimestamp` and a per-record delta; each record's timestamp is `baseTimestamp + timestampDelta`.
- **`attributes` bit 3 selects the semantics.** `CreateTime` (`0`): the producer's timestamp is stored and preserved. `LogAppendTime` (`1`): the broker overwrites every timestamp with its own clock at append time, and the `Produce` response's `logAppendTimeMilliseconds` tells the producer what it was.
- The topic's `message.timestamp.type` decides which the broker enforces; the broker may overwrite a producer's bit and its timestamps.
- **`logAppendTimeMilliseconds` in the `Produce` response is `-1` under CreateTime.** From the schema: "If CreateTime is used for the topic, the timestamp will be -1. If LogAppendTime is used for the topic, the timestamp will be the broker local time when the messages are appended." A client reading it must treat `-1` as "not applicable", not as an error.
- **`maxTimestamp`** in the batch header is the batch's high-water timestamp, maintained by the producer.
- **Timestamps drive retention.** "For time-based policies, the record timestamps are considered, with the largest timestamp in a segment file (order of records is not relevant) defining the retention time for the entire segment."
- **A timestamp is not part of the identity of a record.** Two records with the same key and different timestamps are two records.

---

### 6.7 Control batches and transaction markers

- A **control batch** is a batch with `attributes` bit 5 set, containing exactly one control record. It is written **by the broker**, not by a producer: the transaction coordinator tells the leader to append it when a transaction ends.
- **The control record's key** is:

  ```
  version: int16 (current version is 0)
  type: int16
  ```

  with `type = 0` **ABORT** ("Marks a transaction as aborted") and `type = 1` **COMMIT** ("Marks a transaction as committed"). "Types 0 and 1 are used as end-of-transaction markers for the transactional messaging protocol. Types 2 through 6 are used internally by the KRaft consensus protocol." The **value is opaque to clients**.
- **Control records are not data.** "Control records should not be returned to applications. Instead, they are used by consumers to filter out aborted transactional messages, and by the KRaft implementation for its protocol metadata."
- **`hasDeleteHorizonMs` (bit 6)** is set on a batch whose `baseTimestamp` was rewritten by compaction to the delete horizon — a marker of a *deletion* rather than a transaction.
- **A control batch still has a `producerId`, a `producerEpoch` and a `baseSequence`.** They identify the transaction whose outcome it marks.

---

### 6.8 Where a batch sits in a `Produce` and in a `Fetch`

- In **`Produce`**: `records` is `NULLABLE_BYTES`/`COMPACT_NULLABLE_BYTES`, and a real produce always carries **one** batch per partition. "A record batch is never split." The design doc: "our protocol is built around a 'message set' abstraction that naturally groups messages together."
- In **`Fetch`**: `records` is the same field type, but the region may contain **several** batches. Walk it as: offset 0, read `batchLength` at offset 8, `next = current + batchLength + 12`, repeat until the region is exhausted.
- **`records = null` (`-1` or compact `0`) means "no records for this partition this time"** — the normal answer from a long poll that timed out with nothing new.

**Never split a batch across a response, and never exceed `maxResponseBytes` by more than a batch.** That is KIP-74, referenced by the field descriptions themselves: "The maximum bytes to fetch. **See KIP-74 for cases where this limit may not be honored.**"

- The rule a broker implements: accumulate batches for the partitions in the request *in request order*, and return whole batches. The first batch of the first partition is returned even if it alone exceeds `partitionMaxBytes`, so that a record larger than the limit can still be consumed rather than deadlocking.
- A client must therefore be prepared for `records` to be **larger** than the `partitionMaxBytes` it asked for. Treat that field as a target, not a hard cap.
- **`Fetch` request v3 and later make partition order significant**: "Starting in version 3, the partition ordering in the request is now relevant. Partitions will be processed in the order they appear in the request." That is how a consumer expresses priority when `maxResponseBytes` is tight.

**Where this leaves you.** You can read and write the object that everything else exists to move. Next: how a producer gets one appended — see §7.
