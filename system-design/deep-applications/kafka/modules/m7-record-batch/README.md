# M7 · What are the actual bytes of "a record"?

> **Module question:** What are the exact bytes of a record batch?
> **Domain spine:** `page-views` events (200,000 per second at peak) $\rightarrow$ a partitioned, replicated Kafka topic $\rightarrow$ consumer groups (feed builder, abuse detector, search indexer, log store, and later an ML team).

---

## Table of contents

- [1. The immediate instinct — one message, one envelope (magic 0/1)](#1-the-immediate-instinct--one-message-one-envelope-magic-01)
- [2. Make the batch the unit — the record batch header, byte by byte](#2-make-the-batch-the-unit--the-record-batch-header-byte-by-byte)
- [3. Records that share a header — deltas and varints inside each record](#3-records-that-share-a-header--deltas-and-varints-inside-each-record)
- [4. The attributes bit field, all sixteen bits](#4-the-attributes-bit-field-all-sixteen-bits)
- [5. What exactly gets compressed](#5-what-exactly-gets-compressed)
- [6. Whose clock — create time vs log append time](#6-whose-clock--create-time-vs-log-append-time)
- [7. Catching corruption — CRC-32C, and why the leader epoch sits outside it](#7-catching-corruption--crc-32c-and-why-the-leader-epoch-sits-outside-it)
- [8. Records that are not data — control batches and transaction markers](#8-records-that-are-not-data--control-batches-and-transaction-markers)
- [9. Where batches sit in a Produce and a Fetch — and how a reader walks them](#9-where-batches-sit-in-a-produce-and-a-fetch--and-how-a-reader-walks-them)

---

We know where a record goes ([M6 §1 The address of a record](../m6-log-model/README.md#1-the-address-of-a-record--topic-partition-offset)), who writes it ([M6 §2 Keeping copies identical](../m6-log-model/README.md#2-keeping-copies-identical--leader-followers-isr-and-the-fetch-that-replicates)) and when it becomes visible ([M6 §4 What may a reader see](../m6-log-model/README.md#4-what-may-a-reader-see--three-offsets)). \
We also know from Origins that Kafka stores one format, shared by the producer's request, the broker's disk and the consumer's response — so the broker can hand a reader the producer's exact bytes with `sendfile(2)` and never re-encode them ([M6 §1 The address of a record](../m6-log-model/README.md#1-the-address-of-a-record--topic-partition-offset): "the same format used by the producer and consumer"). \
A record is therefore not a request field. It is a binary object with its own versioned format, its own variable-length integers, its own checksum, and its own compression container — and you cannot implement `Produce` or `Fetch` without writing and reading it exactly. \
The first question in designing it:

> *"A page view has a key (`u42`), a value (`/home`), a timestamp and maybe some headers. What is the simplest container that lets it travel, be stored, and be read back — intact and at a known offset?"*

## 1. The immediate instinct — one message, one envelope (magic 0/1)
The immediate instinct: wrap each record in its own envelope — its own offset, its own size, its own checksum, its own flags.

That is exactly what Kafka did first. "Prior to Kafka 0.11, messages were transferred and stored in *message sets*." You will not write these, but you will *see* them: a topic created on a very old broker, a log segment not yet rewritten, or a very old client. The shape is worth knowing so you can reject it cleanly.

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

- the legacy checksum is the ordinary CRC-32, not Castagnoli: "The crc field contains the CRC32 (and not CRC-32C) of the subsequent message bytes (i.e. from magic byte to the value)." ([§7 Catching corruption](#7-catching-corruption--crc-32c-and-why-the-leader-epoch-sits-outside-it))
- the set has **no array count**: "Note that although message sets are represented as an array, they are not preceded by an int32 array size like other array elements in the protocol"
- **why the envelope-per-message instinct was outgrown** — every requirement that arrived later hit the same wall:
  - **per-message overhead:** a page view of ~20 bytes carried 8 (offset) + 4 (size) + 4 (crc) + 1 (magic) + 1 (attributes) + 8 (timestamp, v1) + 4 + 4 (key and value lengths) = 34 bytes of envelope — more envelope than data
  - **compression had to be recursive:** compression works on many records together ([§5 What exactly gets compressed](#5-what-exactly-gets-compressed)), but the unit was one message — so a compressed set was an "outer" message whose *value* was a compressed inner message set, with its own offsets to reconcile
  - **no producer identity:** nothing in the envelope says who wrote it, so a retried message cannot be recognised as a duplicate ([Origins' retry problem](../m1-origins/README.md#problem-retry-duplicates), [M8 §5 A retry that must not duplicate](../m8-producing/README.md#5-a-retry-that-must-not-duplicate--idempotence))
  - **no transactions:** no way to mark a group of messages as one unit, or to write a commit/abort marker ([atomic writes](../m1-origins/README.md#problem-atomic-writes), [M8 §7 All or nothing across partitions](../m8-producing/README.md#7-all-or-nothing-across-partitions--transactions))
  - **no headers:** no place for application metadata outside the value

What changed with magic 2 (KIP-101, Kafka 0.11), all in one direction — *batching*:

| Feature | magic 0 / 1 | magic 2 (record batch) |
|---|---|---|
| container | one message per `offset/message_size` pair; an array of them with **no array count** | one batch with `recordCount` and per-record *deltas* |
| offsets | one per message | one `baseOffset` for the batch, `offsetDelta` per record |
| timestamps | one per message | one `baseTimestamp` for the batch, `timestampDelta` per record |
| compression | recursive: an "outer" message whose value is a compressed inner message set | the records region of one batch, compressed in place |
| checksum | **CRC-32**, from magic byte to value | **CRC-32C**, from attributes to end of batch |
| idempotence | impossible — no producer id | `producerId`, `producerEpoch`, `baseSequence` |
| transactions | impossible — no control batches | `isTransactional`, `isControlBatch`, transaction markers |
| headers | none | per-record key/value headers |

- **magic 2 has been the only format written since Kafka 0.11.** The type table still calls the field `RECORDS` and its definition still says `NULLABLE_BYTES`, but the content is a sequence of *v2* batches
- **read the magic byte first, always:** "It is located after the magic byte, which means that clients must **parse the magic byte before deciding how to interpret the bytes between the batch length and the magic byte**."
  - the CRC's *coverage* depends on the magic: `INT32` crc for magic < 2, `UINT32` crc for magic 2
  - if you are handed magic 0 or 1, decode it as a legacy message set or fail with a clear error — do not silently reinterpret the bytes
- **a mixed sequence is legal in theory:** a fetch response's `records` region is a concatenation of batches, and the region is walked by length (`batchLength + 12`, [§9 Where batches sit in a Produce and a Fetch](#9-where-batches-sit-in-a-produce-and-a-fetch--and-how-a-reader-walks-them)) regardless of each batch's magic

The envelope-per-message failed for one reason: producers already send many records at once, and every feature that mattered — compression, deduplication, transactions — is a statement about *a group* of records.

> *"What if the group, not the message, were the unit — one header for many records? What does that header have to carry, field by field?"*

## 2. Make the batch the unit — the record batch header, byte by byte
The fix: one **record batch** (magic 2) — a fixed header that every record in it shares, followed by the records. Each header field exists because some earlier question demanded it:

- **`baseOffset` (int64)** — the offset of the batch's first record. A batch occupies a contiguous run of offsets, so one number plus per-record deltas ([§3 Records that share a header](#3-records-that-share-a-header--deltas-and-varints-inside-each-record)) addresses them all. **Assigned by the leader** on append ([M6 §1 The address of a record](../m6-log-model/README.md#1-the-address-of-a-record--topic-partition-offset)); from a producer it is a placeholder the leader overwrites
- **`batchLength` (int32)** — a reader walking a region of several batches ([§9 Where batches sit in a Produce and a Fetch](#9-where-batches-sit-in-a-produce-and-a-fetch--and-how-a-reader-walks-them)) must know where this one ends without parsing its records — the length-prefix idea from [M2 §1 The immediate instinct](../m2-framing/README.md#1-the-immediate-instinct--put-a-length-at-the-front), one level down
- **`partitionLeaderEpoch` (int32)** — which leadership wrote this batch ([M6 §3 Stopping a stale leader](../m6-log-model/README.md#3-stopping-a-stale-leader--the-leader-epoch)); filled in by the leader, so it must sit outside the checksum ([§7 Catching corruption](#7-catching-corruption--crc-32c-and-why-the-leader-epoch-sits-outside-it))
- **`magic` (int8)** — the format version; read first, because it decides how to read everything after it ([§1 The immediate instinct](#1-the-immediate-instinct--one-message-one-envelope-magic-01))
- **`crc` (uint32)** — corruption detection for the bytes that follow ([§7 Catching corruption](#7-catching-corruption--crc-32c-and-why-the-leader-epoch-sits-outside-it))
- **`attributes` (int16)** — compression codec, timestamp type, transactional/control flags ([§4 The attributes bit field, all sixteen bits](#4-the-attributes-bit-field-all-sixteen-bits))
- **`lastOffsetDelta` (int32)** — the delta of the last record, so the batch's last offset is known without walking the records (and survives compaction removing records, [M6 §6 If reading deletes nothing, what does](../m6-log-model/README.md#6-if-reading-deletes-nothing-what-does--retention-compaction-tombstones-deleterecords))
- **`baseTimestamp`, `maxTimestamp` (int64 each)** — a base for per-record timestamp deltas, and the batch's maximum, which retention reads ([§6 Whose clock](#6-whose-clock--create-time-vs-log-append-time))
- **`producerId`, `producerEpoch`, `baseSequence`** — who wrote this and which sequence number it starts at, so a retry is recognisable ([retry duplicates](../m1-origins/README.md#problem-retry-duplicates), [M8 §5 A retry that must not duplicate](../m8-producing/README.md#5-a-retry-that-must-not-duplicate--idempotence))
- **`recordsCount` (int32)** — how many records follow

Verbatim from Kafka's *Message Format* page (`docs/implementation/message-format.md`):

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

- **`batchLength` is "the number of bytes from the current position (immediately after the batchLength field) to the end of the batch. In other words, the total size of a record batch on disk is `batchLength + 12` bytes, which includes the 8-byte baseOffset and the 4-byte batchLength field itself."** So `batchLength` counts `partitionLeaderEpoch` through the end of the records — **not** itself, and **not** `baseOffset`
- **`crc` is `uint32`** (the type table says `UINT32`), not `int32`. Writing it signed is harmless in practice — the bytes are the same — but a decoder that sign-extends it into a 64-bit field and compares will mismatch
- **the CRC covers offsets 21..end**: attributes and everything after it. It excludes `batchLength`, `partitionLeaderEpoch`, and `magic`
- **`baseOffset` from a producer is a placeholder** the leader fills in on append. The Java producer writes `0` (as the verified sample in [M13 §5 A produce trace, with annotated bytes](../m13-implementation/README.md#5-a-produce-trace-with-annotated-bytes) does); some descriptions say `-1`. Either way the leader overwrites it, so a broker must not trust it.
- **`partitionLeaderEpoch` is `-1` from a producer** and is filled in by the leader ([M13 §5 A produce trace, with annotated bytes](../m13-implementation/README.md#5-a-produce-trace-with-annotated-bytes)'s sample writes `0`; since the field is outside the CRC, the value a producer writes cannot affect validation)
- **`maxTimestamp`** is the maximum of `baseTimestamp + timestampDelta` over the records, as the producer computed it. In a batch with `LogAppendTime`, the broker overwrites both the timestamps and this field
- **`recordCount` counts records, not bytes**, and after compression the records region is *decompressed first* to count. The design doc: "the broker decompresses the batch in order to validate it. For example, it validates that the number of records in the batch is same as what batch header states."
- **`producerId` / `producerEpoch` / `baseSequence` are all `-1`** for a non-idempotent producer, which is the only correct encoding of "no idempotence". (`producerEpoch` is `int16`, so `-1` = `ff ff`.)
- **an empty batch is legal** after compaction ([M6 §6 If reading deletes nothing, what does](../m6-log-model/README.md#6-if-reading-deletes-nothing-what-does--retention-compaction-tombstones-deleterecords)): `recordCount = 0`, records region empty, `batchLength = 49` (4 epoch + 1 magic + 4 crc + 2 + 4 + 8 + 8 + 8 + 2 + 4 + 4 = 49)

**Example — one page view, as one batch.** Key `u42`, value `/home`, timestamp `1700000000000`, no compression, no idempotence, as a producer would send it to partition 3 of `page-views`. 76 bytes; every byte was produced by an encoder and the CRC by a CRC-32C implementation validated against the check value `0xE3069283` and against [M13 §5 A produce trace, with annotated bytes](../m13-implementation/README.md#5-a-produce-trace-with-annotated-bytes)'s sample.

```
00 00 00 00 00 00 00 00 | 00 00 00 40 | ff ff ff ff | 02 | e5 0d d7 f0
└──────baseOffset──────┘   └batchLen─┘   └leaderEp─┘  mag  └───crc───┘
        (placeholder)          (64)         (-1)      (2)  (CRC-32C of everything after)

00 00 | 00 00 00 00 | 00 00 01 8b cf e5 68 00 | 00 00 01 8b cf e5 68 00
└attr┘  └lastOffΔ─┘   └────baseTimestamp─────┘  └─────maxTimestamp─────┘
 (0)       (0)          (1700000000000)            (1700000000000)

ff ff ff ff ff ff ff ff | ff ff | ff ff ff ff | 00 00 00 01
└──────producerId──────┘  └pEp┘   └baseSeq──┘   └recCount─┘
          (-1)             (-1)      (-1)           (1)

1c 00 00 00 06 75 34 32 0a 2f 68 6f 6d 65 00
└──────────────── the one record (M7 §3) ────┘
```

- **arithmetic check:** total = 76; `batchLength = 76 − 12 = 64 = 0x40`; equivalently `49` (header after `batchLength`) `+ 15` (the record)
- the same shape, with key `k` / value `hello`, is [M13 §5 A produce trace, with annotated bytes](../m13-implementation/README.md#5-a-produce-trace-with-annotated-bytes)'s verified 74-byte sample (CRC `0x36ff4dc3`)

The header is shared. But inside it, each of the records still needs its own offset, timestamp, key and value — and the whole point of batching was not to repeat what the header already says.

> *"Every record in a batch has an offset and a timestamp that are almost the same as its neighbours'. How do you write each record without paying 16 bytes to repeat them?"*

## 3. Records that share a header — deltas and varints inside each record
The immediate instinct: give each record its own `int64` offset and `int64` timestamp, as magic 0/1 did.

- **why that wastes the batch:** in a batch of 100 page views produced within a few milliseconds, the offsets are `base, base+1, …, base+99` and the timestamps differ by a handful of milliseconds. Writing each in full costs 16 bytes per record to say "almost the same as the header"
- **the fix — two ideas we already have:**
  - **store the difference from the header, not the value:** `recordOffset = baseOffset + offsetDelta`, `recordTimestamp = baseTimestamp + timestampDelta`
  - **write the small differences as varints** ([M3 §5 Small numbers in fewer bytes](../m3-encoding/README.md#5-small-numbers-in-fewer-bytes--varints-and-zig-zag)) — a delta of `0`..`63` costs one byte. Because a timestamp delta *can* be negative (records need not be timestamped in order), the varints are the **signed zig-zag** form, not the unsigned one used for compact lengths ([M3 §6 Shrinking the lengths themselves](../m3-encoding/README.md#6-shrinking-the-lengths-themselves--compact-strings-bytes-and-arrays))
  - and since key and value lengths are almost always small, they become zig-zag varints too, with `-1` meaning null

Each record, byte by byte:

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

- **`length` is a zig-zag varint of the record's body size** — the bytes after the length field. `length = 12` is written `0x18`. Getting this wrong shifts everything
- **`attributes` is one byte and every bit is unused.** Write `00`
- **`timestampDelta` is a `varlong`** (zig-zag, 64-bit): `recordTimestamp = baseTimestamp + timestampDelta`
- **`offsetDelta` is a `varint`**: `recordOffset = baseOffset + offsetDelta`. A batch of 3 records has deltas 0, 1, 2, and `lastOffsetDelta = 2`
- **`keyLength`/`valueLength` are zig-zag varints with `-1` meaning null.** A null value is a **tombstone** on a compacted topic ([M6 §6 If reading deletes nothing, what does](../m6-log-model/README.md#6-if-reading-deletes-nothing-what-does--retention-compaction-tombstones-deleterecords)). A null key is legal on a non-compacted topic (and is what a keyless produce gives you, which changes partitioning — [M8 §4 Which partition](../m8-producing/README.md#4-which-partition--the-producer-chooses))
- **`headersCount` is a varint of the number of headers**; each header is `varint keyLength`, UTF-8 key bytes, `varint valueLength`, value bytes
- **a header key must not be null; a header value may be.** "The key of a record header is guaranteed to be non-null, while the value of a record header may be null."
- **header order is preserved** end to end: "The order of headers in a record is preserved when producing and consuming."
- **`length` and the two length prefixes are signed zig-zag varints.** That is the single densest source of bugs in a hand-written encoder, so [M13 §3 Record batch encoder and decoder](../m13-implementation/README.md#3-record-batch-encoder-and-decoder) gives a working one and [M13 §11 Annotated byte samples](../m13-implementation/README.md#11-annotated-byte-samples) gives the verified bytes
- **Example — the record from [§2 Make the batch the unit](#2-make-the-batch-the-unit--the-record-batch-header-byte-by-byte)'s batch, `u42` → `/home`:**
  ```
  1c | 00 | 00 | 00 | 06 | 75 34 32 | 0a | 2f 68 6f 6d 65 | 00
  └┘   └┘   └┘   └┘   └┘   └──u42─┘   └┘   └────/home────┘  └┘
  (1)  (2)  (3)  (4)  (5)    (6)      (7)       (8)         (9)
  ```
  | # | Field | Wire | Decoded |
  |---|---|---|---|
  | (1) | `length` | `1c` = 28 | zig-zag → **14** bytes of body follow |
  | (2) | `attributes` | `00` | unused |
  | (3) | `timestampDelta` | `00` | 0 → timestamp = `baseTimestamp` |
  | (4) | `offsetDelta` | `00` | 0 → offset = `baseOffset` |
  | (5) | `keyLength` | `06` = 6 | zig-zag → **3** |
  | (6) | key | `75 34 32` | `u42` |
  | (7) | `valueLength` | `0a` = 10 | zig-zag → **5** |
  | (8) | value | `2f 68 6f 6d 65` | `/home` |
  | (9) | `headersCount` | `00` | 0 |
  - count the body: `00 00 00 06 75 34 32 0a 2f 68 6f 6d 65 00` = 14 ✓ — the whole record costs 15 bytes, of which 8 are data; magic 1 would have spent 34 bytes of envelope on the same page view ([§1 The immediate instinct](#1-the-immediate-instinct--one-message-one-envelope-magic-01))
  - a second record produced 3 ms later in the same batch would carry `timestampDelta = 3` → `06`, `offsetDelta = 1` → `02`

The records are compact. The header's `attributes` field has been mentioned four times now — codec, timestamp type, transactions, control batches.

> *"What does each bit of the batch's `attributes` field mean, and what must a reader do with each?"*

## 4. The attributes bit field, all sixteen bits
| Bits | Mask | Name | Values |
|---|---|---|---|
| 0–2 | `0x0007` | compression codec | `0` none, `1` gzip, `2` snappy, `3` lz4, `4` zstd. 5–7 unused → `UNSUPPORTED_COMPRESSION_TYPE` (76) |
| 3 | `0x0008` | timestamp type | `0` = CreateTime (the producer's timestamp is kept), `1` = LogAppendTime (the broker overwrites it) |
| 4 | `0x0010` | isTransactional | `1` = this batch belongs to a transaction, so `producerId` must be a real id |
| 5 | `0x0020` | isControlBatch | `1` = a transaction marker; **must not be returned to applications** |
| 6 | `0x0040` | hasDeleteHorizonMs | `1` = `baseTimestamp` is the delete horizon for compaction |
| 7–15 | `0xFF80` | unused | must be 0; a reader should ignore them |

- **`attributes` is `int16`, big-endian.** `00 00` is a plain, uncompressed, CreateTime, non-transactional, non-control batch. `00 20` is a control batch. `00 10` is transactional. `00 08` is LogAppendTime. `00 01` is gzip
- **the compression codec is entirely the producer's choice**, and a consumer must be able to decode any of the five. The broker does not recompress
- **`isControlBatch` is how the transaction markers travel.** "A control batch contains a single record called the control record. Control records should not be returned to applications." A broker that returns control records to a consumer, or a consumer that surfaces them, breaks `read_committed` ([§8 Records that are not data](#8-records-that-are-not-data--control-batches-and-transaction-markers))
- contrast with AMQP's bit packing ([AMQP 0-9-1 M3 §2 Packing several flags into one octet](../../../amqp-0-9-1/modules/m3-encoding/README.md#2-packing-several-flags-into-one-octet)): there, bits were packed LSB-first in declaration order and their meaning came from the method schema; here the 16 bits are one fixed, named field in a fixed position — same idea, one table instead of per-method rules
- **Example — a transactional, lz4-compressed, CreateTime batch:** `0x0010 | 0x0003` = `00 13`

Bits 0–2 decide compression. Origins said batching is what makes compression pay; now the exact boundary of "what is compressed" matters, because the broker must still read the header.

> *"When a batch is compressed, which bytes are compressed — and does the broker have to decompress it to store or serve it?"*

## 5. What exactly gets compressed
The immediate instinct: compress the whole batch.

- **why that fails:** the broker must read `baseOffset`, `batchLength`, `magic`, `crc`, `attributes` and `recordCount` to walk, validate and assign offsets — a compressed header would force it to decompress just to find the next batch
- **the fix — only the records region.** "Note that when compression is enabled, the compressed **record data** is serialized directly following the count of the number of records." The batch header — including `crc`, `attributes` and `recordCount` — stays plain
  - so a compressed batch is: `… baseSequence, recordsCount, <compressed bytes>`. The decompressed bytes are exactly what an uncompressed `records` region would have been: `recordCount` records back to back
- **the codec's own framing is inside those bytes.** For gzip there is a gzip member; for snappy the Kafka-specific block format; for lz4 an LZ4 frame; for zstd a zstd frame. You need a real codec implementation, not just a stream. (LZ4's frame is the only little-endian thing in the whole system.)
- **zstd exists from Produce request v7 and Fetch request v10** — "Starting in version 7, records can be produced using ZStandard compression. See KIP-110" and "Version 10 indicates that we can use the ZStd compression algorithm"
  - a producer must not *send* zstd before the broker's `Produce` max version is ≥ 7; a broker must not send zstd to a client whose `Fetch` max version is < 10
- **the broker does not decompress on the read path.** It writes the batch compressed, sends it compressed, and the consumer decompresses. That is why the batch has to be self-describing — and why a client may be handed batches written by a completely different client implementation, with any codec it must be able to decode
  - (on the *write* path the leader does decompress, to validate `recordCount`, [§2 Make the batch the unit](#2-make-the-batch-the-unit--the-record-batch-header-byte-by-byte) — but it stores the producer's bytes)
- **compression is batch-wide, so batching is what makes compression work.** "Compression is of full batches of data, so the efficacy of batching will also impact the compression ratio (more batching means better compression)."
- **compressing changes nothing else.** A compressed batch's `crc` covers the *compressed* bytes (they are what follows `crc`), so you compute the CRC after compressing ([§7 Catching corruption](#7-catching-corruption--crc-32c-and-why-the-leader-epoch-sits-outside-it), [M8 §9 Putting it together](../m8-producing/README.md#9-putting-it-together--how-the-producer-assembles-and-seals-a-batch))
- **Example — 500 page views from one producer, lz4:**
  ```
  [61-byte plain header: …, attributes = 00 03, …, recordCount = 500][lz4 frame of 500 records]
   └── broker reads this ──────────────────────────────────────────┘ └── broker stores & ships as-is
  ```

The header carries `baseTimestamp` and bit 3 says which kind of timestamp it is. Producer and broker each have a clock.

> *"Whose clock does a record's timestamp come from — the producer's or the broker's — and what does the producer learn about it?"*

## 6. Whose clock — create time vs log append time
- each batch has one `baseTimestamp` and a per-record delta; each record's timestamp is `baseTimestamp + timestampDelta`
- **`attributes` bit 3 selects the semantics:**
  - `CreateTime` (`0`): the producer's timestamp is stored and preserved
  - `LogAppendTime` (`1`): the broker overwrites every timestamp with its own clock at append time, and the `Produce` response's `logAppendTimeMilliseconds` tells the producer what it was
- the topic's `message.timestamp.type` decides which the broker enforces; the broker may overwrite a producer's bit and its timestamps
- **`logAppendTimeMilliseconds` in the `Produce` response is `-1` under CreateTime.** From the schema: "If CreateTime is used for the topic, the timestamp will be -1. If LogAppendTime is used for the topic, the timestamp will be the broker local time when the messages are appended." A client reading it must treat `-1` as "not applicable", not as an error ([M8 §2 The leader's answer](../m8-producing/README.md#2-the-leaders-answer--the-produce-response))
- **`maxTimestamp`** in the batch header is the batch's high-water timestamp, maintained by the producer
- **timestamps drive retention.** "For time-based policies, the record timestamps are considered, with the largest timestamp in a segment file (order of records is not relevant) defining the retention time for the entire segment." — the 7-day deletion in [M6 §6 If reading deletes nothing, what does](../m6-log-model/README.md#6-if-reading-deletes-nothing-what-does--retention-compaction-tombstones-deleterecords)'s example is decided by these fields
- **a timestamp is not part of the identity of a record.** Two records with the same key and different timestamps are two records
- **Example:** the [§2 Make the batch the unit](#2-make-the-batch-the-unit--the-record-batch-header-byte-by-byte) batch under a `LogAppendTime` topic arrives with `attributes = 00 00`; the leader appends it at broker time `1700000000250`, sets bit 3 (`00 08`), rewrites `baseTimestamp`/`maxTimestamp` to `1700000000250`, and answers `logAppendTimeMilliseconds = 1700000000250`

The broker can rewrite timestamps and the leader writes `partitionLeaderEpoch` and `baseOffset`. Meanwhile the batch travels over several networks and sits on disk for days.

> *"TCP's checksum covers one hop, not a week on a disk or a buggy client. What detects a corrupt batch — and how can the leader edit fields without breaking that detection?"*

## 7. Catching corruption — CRC-32C, and why the leader epoch sits outside it
The immediate instinct: trust TCP. AMQP did — its frames carry no checksum, only the `0xCE` frame-end byte that catches *drift* ([AMQP 0-9-1 M2 §4 Catching drift](../../../amqp-0-9-1/modules/m2-framing/README.md#4-catching-drift--add-a-frame-end-marker)).

- **why that is not enough for a log:** the same bytes are written by a producer, stored by a leader, copied by followers, kept for days, and served to readers written in other languages. Corruption can happen on any disk or in any buggy encoder, long after TCP's per-hop checksum was checked
- **the fix — one checksum per batch, written by the producer and verifiable by anyone:**

| Where | Checksum | Covers |
|---|---|---|
| **Record batch v2** (magic 2) | **CRC-32C (Castagnoli)** | the bytes from `attributes` to the end of the batch, i.e. everything after the CRC. **Not** the `batch_length`, `partition_leader_epoch` or `magic` bytes. |
| **Message set v0 / v1** (magic 0, 1) — legacy | **CRC-32 (the ordinary one, not Castagnoli)** | "the subsequent message bytes (i.e. **from magic byte to the value**)" |

Both facts are stated verbatim in Kafka's own docs. On the CRC-32C:

> "The CRC covers the data from the attributes to the end of the batch (i.e. all the bytes that follow the CRC). It is located after the magic byte, which means that clients must parse the magic byte before deciding how to interpret the bytes between the batch length and the magic byte. The **partition leader epoch field is not included in the CRC computation to avoid the need to recompute the CRC when this field is assigned for every batch that is received by the broker.** The CRC-32C (Castagnoli) polynomial is used for the computation."

And on the legacy one:

> "The crc field contains the CRC32 (and not CRC-32C) of the subsequent message bytes (i.e. from magic byte to the value)."

- **why `partition_leader_epoch` is outside the CRC:** the leader writes it as the batch hits the log, after the producer computed the CRC. Putting it inside would force the leader to re-checksum every batch it receives — and the whole point of [§5 What exactly gets compressed](#5-what-exactly-gets-compressed) is that the leader stores the producer's bytes untouched
- **a CRC-32C implementation you can check:** the standard check value for the ASCII string `123456789` is `0xE3069283`. The reflected polynomial is `0x82F63B78`. If your implementation does not produce `0xE3069283` for `123456789`, it is wrong — and every batch you write will be rejected
- **the CRC is not a MAC.** It detects corruption, not tampering. There is no per-record checksum: one CRC covers the whole batch, so a corrupt record makes the whole batch `CORRUPT_MESSAGE` (error code 2)
- **Example — the leader edits, the CRC survives:**
  ```
  producer sends M7 §2's batch:  … ff ff ff ff | 02 | e5 0d d7 f0 | 00 00 …
                                  └leaderEp=-1┘      └── crc ──┘
  leader appends at epoch 6:    … 00 00 00 06 | 02 | e5 0d d7 f0 | 00 00 …
                                  └leaderEp=6─┘      └ unchanged ┘   ← still valid: epoch is outside coverage
  leader assigns baseOffset 1,041,577: bytes 0–7 change, also outside coverage → crc still valid
  ```
  - this is verifiable from the samples: [M13 §5 A produce trace, with annotated bytes](../m13-implementation/README.md#5-a-produce-trace-with-annotated-bytes)'s batch writes `partitionLeaderEpoch = 0` and this one `-1`; the CRC over offsets 21..end is computed identically in both

The checksum protects data written by producers. But transactions (Origins' [atomic writes](../m1-origins/README.md#problem-atomic-writes)) need the log to also hold *outcomes* — "that group of records committed", "that one aborted" — and no producer writes those.

> *"How does the broker record that a transaction committed or aborted, in a log that only holds batches — and how is that kept away from applications?"*

## 8. Records that are not data — control batches and transaction markers
The immediate instinct: keep transaction outcomes in a separate structure beside the log.

- **why that fails:** a reader walks the log in order; if the outcome lived elsewhere, it would need a second lookup per batch, and followers would need to replicate a second thing. The outcome must appear *in the log, at a position*, so it is replicated, ordered and retained like everything else ([M6 §7 The log stores its own bookkeeping](../m6-log-model/README.md#7-the-log-stores-its-own-bookkeeping--the-internal-topics)'s idea, again)
- **the fix — a control batch:** a batch with `attributes` bit 5 set, containing exactly one control record
  - it is written **by the broker**, not by a producer: the transaction coordinator tells the leader to append it when a transaction ends (`WriteTxnMarkers`, [M8 §7 All or nothing across partitions](../m8-producing/README.md#7-all-or-nothing-across-partitions--transactions))
- **the control record's key** is:
  ```
  version: int16 (current version is 0)
  type: int16
  ```
  with `type = 0` **ABORT** ("Marks a transaction as aborted") and `type = 1` **COMMIT** ("Marks a transaction as committed"). "Types 0 and 1 are used as end-of-transaction markers for the transactional messaging protocol. Types 2 through 6 are used internally by the KRaft consensus protocol." The **value is opaque to clients**
- **control records are not data.** "Control records should not be returned to applications. Instead, they are used by consumers to filter out aborted transactional messages, and by the KRaft implementation for its protocol metadata."
- **`hasDeleteHorizonMs` (bit 6)** is set on a batch whose `baseTimestamp` was rewritten by compaction to the delete horizon — a marker of a *deletion* rather than a transaction ([M6 §6 If reading deletes nothing, what does](../m6-log-model/README.md#6-if-reading-deletes-nothing-what-does--retention-compaction-tombstones-deleterecords))
- **a control batch still has a `producerId`, a `producerEpoch` and a `baseSequence`.** They identify the transaction whose outcome it marks
- **Example — a transaction from producer 4001 touching partition 3:**
  ```
  off 200  batch  attr 00 10 (transactional)  producerId 4001  "u42 /cart"
  off 201  batch  attr 00 10                  producerId 4001  "u42 /checkout"
  off 202  batch  attr 00 30 (txn + control)  producerId 4001  control key: version 0, type 1 (COMMIT)
  ```
  - a `read_committed` reader sees offsets 200 and 201 only once 202 exists, and never sees 202 itself ([M8 §8 Hiding aborted records from readers](../m8-producing/README.md#8-hiding-aborted-records-from-readers--isolation-levels))

We can now build every kind of batch. The last question is how batches sit inside the requests that carry them — `Produce` sends them, `Fetch` returns them — and how a reader finds the boundaries.

> *"A `Produce` carries batches and a `Fetch` returns them. Where exactly do the batch bytes sit inside those requests, and how does a reader walk a region that holds several?"*

## 9. Where batches sit in a Produce and a Fetch — and how a reader walks them
The immediate instinct: give each record its own request field.

- **why that would undo everything:** the broker would have to re-encode records into its own format on write and back into a response format on read — no `sendfile`, no "same bytes on disk and on the wire"
- **the fix — one opaque field holding whole batches.** Inside a `Produce` request and a `Fetch` response the payload field is `RECORDS`, which the type table defines as "a sequence of Kafka records as `NULLABLE_BYTES`":
  - on the wire a `RECORDS` field is **an `int32` length followed by that many bytes** (and a flexible version uses `varint(length+1)`, with `0` meaning null, [M3 §6 Shrinking the lengths themselves](../m3-encoding/README.md#6-shrinking-the-lengths-themselves--compact-strings-bytes-and-arrays)). The bytes are one or more **complete record batches**, each of which is itself length-prefixed by its own `batchLength` field
  - so the nesting is: `requestSizeBytes` → request body fields → `recordsLength` → `recordBatchBytes` → `batchLength` → the batch's tail
  - **`recordsLength = -1` (or `0` in compact form) means "no records"**, and is how an empty `Fetch` response partition says "nothing new"
- **in `Produce`:** `records` is `NULLABLE_BYTES`/`COMPACT_NULLABLE_BYTES`, and a real produce always carries **one** batch per partition. "A record batch is never split." The design doc: "our protocol is built around a 'message set' abstraction that naturally groups messages together."
- **in `Fetch`:** `records` is the same field type, but the region may contain **several** batches. Walk it as: offset 0, read `batchLength` at offset 8, `next = current + batchLength + 12`, repeat until the region is exhausted
  - **`records = null` (`-1` or compact `0`) means "no records for this partition this time"** — the normal answer from a long poll that timed out with nothing new
- **never split a batch across a response, and never exceed `maxResponseBytes` by more than a batch.** That is KIP-74, referenced by the field descriptions themselves: "The maximum bytes to fetch. **See KIP-74 for cases where this limit may not be honored.**"
  - the rule a broker implements: accumulate batches for the partitions in the request *in request order*, and return whole batches. The first batch of the first partition is returned even if it alone exceeds `partitionMaxBytes`, so that a record larger than the limit can still be consumed rather than deadlocking
  - a client must therefore be prepared for `records` to be **larger** than the `partitionMaxBytes` it asked for — `partition_max_bytes` may be exceeded by up to one batch. Treat that field as a target, not a hard cap
  - **`Fetch` request v3 and later make partition order significant:** "Starting in version 3, the partition ordering in the request is now relevant. Partitions will be processed in the order they appear in the request." That is how a consumer expresses priority when `maxResponseBytes` is tight
- **the record batch format is shared** between the producer's request, the broker's log file, and the consumer's response — the same bytes. That is what lets the broker use `sendfile(2)` and copy nothing (Kafka's design doc, "Efficiency")
- **Example — a `Fetch` response region with two batches for partition 3:**
  ```
  records length = 152
  ┌ batch A: baseOffset 1,041,577  batchLength 64  → spans bytes 0 .. 75   (64 + 12 = 76)
  └ batch B: baseOffset 1,041,578  batchLength 64  → spans bytes 76 .. 151
  walk: 0 → read batchLength at 8 (=64) → next = 0 + 76 = 76 → read batchLength at 84 (=64) → next = 152 = end ✓
  next fetchOffset = B.baseOffset + B.lastOffsetDelta + 1 = 1,041,579   (M6 §1's rule)
  ```
  - contrast with AMQP: a publish there was three frames — method, content header, body chunks ([AMQP 0-9-1 M7 §1 The 3-frame sequence](../../../amqp-0-9-1/modules/m7-publishing/README.md#1-the-3-frame-sequence--method-content-header-body)) — and the broker re-framed content for each consumer. Here a batch is one opaque byte range, moved unchanged from producer to disk to every reader

Every byte of "a record" is now defined: the batch header and why each field exists, the delta-encoded records, the attributes, compression, timestamps, the CRC-32C and its deliberate gaps, control batches, and how batches nest inside requests. \
We can build a batch for partition 3 of `page-views`. But building is not appending.

> *"How do I get this batch appended — which request carries it, how do I learn the offset the leader gave it, how do I know it survived, and how do I retry after a timeout without writing it twice?"*

---

## Sources
- [Apache Kafka, "Protocol" guide](https://kafka.apache.org/protocol.html) — owns the wire protocol: framing, headers, types and versioning.
- [Kafka message schemas (`clients/src/main/resources/common/message`)](https://github.com/apache/kafka/tree/trunk/clients/src/main/resources/common/message) — owns the per-API request and response layouts.
- [Apache Kafka, "Message Format"](https://raw.githubusercontent.com/apache/kafka/trunk/docs/implementation/message-format.md) — owns the record batch layout.

**Verification note:** Split from `system-design/deep-applications/archive/kafka.md`. Claims are sourced inline and in [M18 §2 References](../m18-appendix/README.md#2-references); the limits of certainty are in [M18 §3 Notes on certainty](../m18-appendix/README.md#3-notes-on-certainty).
