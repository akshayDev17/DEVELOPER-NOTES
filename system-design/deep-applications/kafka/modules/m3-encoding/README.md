# M3 · How do you write a value inside a request, such that both sides read back the same thing?

> **Module question:** How are values encoded inside a request so that both sides read back the same thing?
> **Domain spine:** `page-views` events (200,000 per second at peak) $\rightarrow$ a partitioned, replicated Kafka topic $\rightarrow$ consumer groups (feed builder, abuse detector, search indexer, log store, and later an ML team).

---

## Table of contents

- [1. The simplest value — fixed-width integers, big-endian](#1-the-simplest-value--fixed-width-integers-big-endian)
- [2. Variable-length text and bytes — STRING and BYTES](#2-variable-length-text-and-bytes--string-and-bytes)
- [3. Absent is not empty — nullable strings and bytes](#3-absent-is-not-empty--nullable-strings-and-bytes)
- [4. Lists of things — ARRAY, null vs empty, and nested structs](#4-lists-of-things--array-null-vs-empty-and-nested-structs)
- [5. Small numbers in fewer bytes — varints and zig-zag](#5-small-numbers-in-fewer-bytes--varints-and-zig-zag)
- [6. Shrinking the lengths themselves — compact strings, bytes and arrays](#6-shrinking-the-lengths-themselves--compact-strings-bytes-and-arrays)
- [7. Growing a message without a new version — tagged fields (KIP-482)](#7-growing-a-message-without-a-new-version--tagged-fields-kip-482)
- [8. Encoding pitfalls](#8-encoding-pitfalls)

---

We know the frame is fully solved — size, header, body. \
But the body has been "a sequence of fields" so far, and a real request is full of different kinds of field: an `acksMode` (a small number), a `topicName` (a string), a list of topics each holding a list of partitions, a `transactionalId` that may simply not exist. \
The first question in actually building this:

> *"Two peers — a Java broker, a Go or Python client, maybe different CPUs — need to write and read the exact same values from the same bytes. How does the sender write each kind of value so the receiver gets back exactly what was sent?"*

## 1. The simplest value — fixed-width integers, big-endian
AMQP's [§1 The simplest value](#1-the-simplest-value--fixed-width-integers-big-endian) already did the derivation, and Kafka lands in the same place for the same reasons:

- **byte order:** the number 300 is `01 2C` most-significant-first and `2C 01` least-significant-first; read the wrong way, `2C 01` is 11,265. CPUs disagree (x86 is little-endian), so the wire picks one order: **big-endian, network byte order**, always
- **width:** the receiver must know in advance how many bytes a field takes — the message schema fixes it per field, so there is no per-field width prefix
- **Kafka's fixed-width types** (the protocol guide's own table, verbatim where quoted):

  | Type | Range | Encoding |
  |---|---|---|
  | `BOOLEAN` | false / true | "Represents a boolean value in a byte. Values 0 and 1 are used to represent false and true respectively. **When reading a boolean value, any non-zero value is considered true.**" |
  | `INT8` | -2^7 … 2^7-1 | one octet, two's complement |
  | `INT16` | -2^15 … 2^15-1 | "two bytes in network byte order (big-endian)" |
  | `INT32` | -2^31 … 2^31-1 | four bytes, big-endian |
  | `INT64` | -2^63 … 2^63-1 | eight bytes, big-endian |
  | `UINT32` | 0 … 2^32-1 | "four bytes in network byte order (big-endian)". Used for the record batch CRC. |
  | `FLOAT64` | IEEE 754 double | "eight bytes in network byte order (big-endian)" |
  | `UUID` | a 16-byte id | "sixteen bytes in network byte order (big-endian)". `Uuid.ZERO_UUID` (16 zero bytes) means "no topic id". |

- **two differences from AMQP worth noticing:**
  - **signed, not unsigned.** AMQP's octet/short/long/longlong are unsigned. Kafka's are signed, because **`-1` is a meaningful value all over the protocol**: "null" for a length ([§3 Absent is not empty](#3-absent-is-not-empty--nullable-strings-and-bytes)), "no leader" for a `leaderId`, "no producer id" in a batch, "all in-sync replicas" for `acksMode`. Decode `INT16`/`INT32` as **signed** unless the schema's type is `UINT32`
  - **no bit packing.** AMQP packed consecutive flags into one octet, LSB-first, with a flush rule ([AMQP 0-9-1 M3 §2 Packing several flags into one octet](../../../amqp-0-9-1/modules/m3-encoding/README.md#2-packing-several-flags-into-one-octet)–[AMQP 0-9-1 M3 §3 Overflow and interruption](../../../amqp-0-9-1/modules/m3-encoding/README.md#3-overflow-and-interruption--finishing-the-bit-packing-rule)). Kafka spends a whole byte on every `BOOLEAN`. Requests carry few booleans and are dominated by strings and arrays, so the saving is not worth the packing rules — and one byte per flag keeps every field independently addressable by the schema
- there is **no `FLOAT32`**, and **no alignment or padding anywhere** — fields are packed back to back
- **`UINT32` exists in the type table only because of the record batch CRC** ([M7 §7 Catching corruption](../m7-record-batch/README.md#7-catching-corruption--crc-32c-and-why-the-leader-epoch-sits-outside-it)). No request field uses it.
- **Example — four fixed-width values:**
  ```
  00 12                      INT16  18        (requestApiKey = ApiVersions)
  00 0f 42 40                INT32  1,000,000
  00 00 00 00 00 00 04 11    INT64  1,041     (an offset)
  ff ff                      INT16  -1        (two's complement: all ones)
  01                         BOOLEAN true
  ```
  - any receiver, whatever its native byte order, reads these identically

Numbers are solved. But most of a request is not numbers: topic names, group ids, client ids — text of no fixed width — and, in `Produce`, raw record bytes.

> *"How do you write a string whose length isn't known ahead of time?"*

## 2. Variable-length text and bytes — STRING and BYTES
The same move as [M2 §1 The immediate instinct](../m2-framing/README.md#1-the-immediate-instinct--put-a-length-at-the-front) and as AMQP's [§4 Lists of things](#4-lists-of-things--array-null-vs-empty-and-nested-structs): put a length in front.

- **`STRING`** — an `INT16` length **N**, then N octets of UTF-8. "Length must not be negative."
- **`BYTES`** — an `INT32` length **N**, then N octets of anything
- **why two widths** (AMQP made the same split: `shortstr` with a 1-byte length, `longstr` with a 4-byte one):
  - names — topics, groups, client ids — are short; a 2-byte length covers them
  - opaque payloads — a SASL token, a consumer group's assignment blob, a batch of records — can be large; they get 4 bytes
  - Kafka's short form is 2 bytes, not AMQP's 1, because topic names may legitimately exceed 255 bytes
- **lengths are byte lengths, not character counts.** Strings are UTF-8; a non-ASCII name costs more than one octet per character
- **`STRING`'s limit is 32,767 bytes**, because the length is a signed `INT16`
- **Example — `topicName = "page-views"` as a `STRING`:**
  ```
  00 0a 70 61 67 65 2d 76 69 65 77 73
  └───┘ └─────────── page-views ───────┘
  len 10
  ```
- **Example — three raw bytes `01 02 03` as `BYTES`:**
  ```
  00 00 00 03 01 02 03
  └──len 3──┘ └──────┘
  ```

Lengths solved text. But the length field is *signed* — which leaves room for a value no real string has.

> *"Some fields are optional — a non-transactional producer has no `transactionalId`, a client may send no `clientId`. How do you say 'this value does not exist', as opposed to 'this value is empty'?"*

## 3. Absent is not empty — nullable strings and bytes
- **the instinct: send an empty string for "absent"** — but empty is a real value: a zero-length name is a name. The two must be distinguishable
- **the fix: use the length's sign.** A string or byte array can never have a negative length, so **`-1` means null**, and no bytes follow:

  | Type | Wire form | Null? |
  |---|---|---|
  | `STRING` | `INT16` N, then N octets of UTF-8 | no |
  | `NULLABLE_STRING` | `INT16` N; "A null value is encoded with length of -1 and there are no following bytes." | yes |
  | `BYTES` | `INT32` N, then N octets | no |
  | `NULLABLE_BYTES` | `INT32` N; null is -1 | yes |
  | `RECORDS` | "a sequence of Kafka records as `NULLABLE_BYTES`" | yes |

- **an empty string is not null.** Sending `NULLABLE_STRING` with `-1` where the broker expects a name is an `INVALID_REQUEST`, and sending `0` where it expects null is a literal zero-length name
- **Example — the same field three ways:**
  ```
  ff ff                           NULLABLE_STRING  null    (length -1, nothing follows)
  00 00                           NULLABLE_STRING  ""      (length 0, nothing follows)
  00 0a 70 61 67 65 2d 76 69 65 77 73   "page-views"
  ```
  - `transactionalId` in a non-transactional `Produce` is the first form; `clientId` in the [M2 §3 Matching answers to questions](../m2-framing/README.md#3-matching-answers-to-questions--the-correlation-id-and-the-client-id) example was the third

Single values are solved. But almost every request is a **list**: `Metadata` names several topics, `Produce` carries several topics each with several partitions.

> *"How do you write a list of values — or a list of structs that themselves contain lists — and how do you tell 'no list' from 'an empty list'?"*

## 4. Lists of things — ARRAY, null vs empty, and nested structs
- **the instinct: a count, then the elements** — and the same sign trick for null:

  | Type | Wire form | Null? | Empty |
  |---|---|---|---|
  | `ARRAY` | `INT32` count N, then N elements. "A null array is represented with a length of -1." | count `-1` | count `0` |

- **a count, not a byte length.** Each element's own encoding tells the receiver where it ends, so counting elements is enough
- **a nested struct is just its fields concatenated**, with no length prefix of its own — the schema says which fields it has. *(In a flexible version every struct gains a trailing tag buffer — [§7 Growing a message without a new version](#7-growing-a-message-without-a-new-version--tagged-fields-kip-482).)*
- **null and empty are different, and both are used.** The canonical case is the `Metadata` request: "In version 0, an empty array indicates 'request metadata for all topics.' In version 1 and higher, an empty array indicates 'request metadata for no topics,' and a null array is used to indicate 'request metadata for all topics.'"
- **an array of length zero must still be written** (as `00 00 00 00`). Omitting it is the most common hand-rolled-client bug
- **Example — a complete `Metadata` v1 request for `["page-views"]` (header v1):**
  ```
  00 00 00 26 | 00 03 | 00 01 | 00 00 00 02 | 00 0c 6e 6f 74 65 73 2d 63 6c 69 65 6e 74 | 00 00 00 01 | 00 0a 70 61 67 65 2d 76 69 65 77 73
  └──size───┘   └───┘   └───┘   └─────────┘   └──────────────── clientId ──────────────┘   └─────────┘   └──────────── topic name ───────────┘
     (38)       key=3   ver=1   correlationId                                              ARRAY count       STRING (element 1)
                                     = 2                                                       = 1
  ```
  - the same request with `ff ff ff ff` in place of the array means *all topics*; with `00 00 00 00`, *no topics*

Every value in the protocol can now be written. But look at where the bytes went in that example: 4 bytes to say "1 topic", 2 bytes to say "10 characters". A `Fetch` for 500 partitions, or a record batch of thousands of tiny records, is mostly made of small numbers written in big fixed widths.

> *"Most counts and lengths are tiny numbers, yet each costs 2 or 4 bytes. Can a small number cost fewer bytes than a large one — and what about small negative numbers like -1?"*

## 5. Small numbers in fewer bytes — varints and zig-zag
- **the instinct: let the number decide its own width** — write 7 bits per byte, low bits first, and use the top bit of each byte to say "more bytes follow". This is base-128 **LEB128**, the unsigned varint (the protocol's `UNSIGNED_VARINT`)
  - `0`–`127` cost 1 byte; `128`–`16383` cost 2; and so on
  - **Example — unsigned 150:** `150 = 0b1_0010110` → low 7 bits `0010110` with the "more" bit set = `0x96`, then the remaining `1` = `0x01` → `96 01`
- **why that alone fails for signed values:** `-1` in two's complement is all ones — as an unsigned 32-bit pattern it is 4,294,967,295, and costs **5** bytes, the worst case. But `-1` is exactly the value the protocol uses most for "null"
- **the fix: zig-zag first, then LEB128.** **Zig-zag** maps signed to unsigned so small magnitudes stay short: `0 → 0`, `-1 → 1`, `1 → 2`, `-2 → 3`, `2 → 4`, and in general `unsignedValue = (signedValue << 1) XOR (signedValue >> (bits - 1))`. Then the unsigned value is written as LEB128: 7 bits per octet, low group first, with bit 7 set on every octet except the last
- Kafka borrows this exactly: "Encoding follows the variable-length zig-zag encoding from Google Protocol Buffers"

  | Type | Range | Encoding |
  |---|---|---|
  | `VARINT` | -2^31 … 2^31-1 | zig-zag, then LEB128 |
  | `VARLONG` | -2^63 … 2^63-1 | same, 64-bit |
  | `UNSIGNED_VARINT` | 0 … 2^32-1 | LEB128 only, no zig-zag |

  ```
  function writeVarint(output, signedValue):          # VARINT: 32-bit
      unsignedValue = (signedValue << 1) ^ (signedValue >> 31)
      loop:
          lowSevenBits = unsignedValue & 0x7F
          unsignedValue = unsignedValue >> 7
          if unsignedValue == 0: appendOctet(output, lowSevenBits); return
          appendOctet(output, lowSevenBits | 0x80)
  ```

  ```
  function readVarint(input) -> signedValue:
      unsignedValue = 0
      shift = 0
      loop:
          octet = nextOctet(input)
          unsignedValue = unsignedValue | ((octet & 0x7F) << shift)
          if (octet & 0x80) == 0: break
          shift = shift + 7
          if shift > 28: fail("varint too long")
      return (unsignedValue >> 1) ^ -(unsignedValue & 1)      # undo zig-zag
  ```
- **Example — signed values, zig-zag then LEB128:**
  ```
  value   zig-zag   bytes
     0        0     00
    -1        1     01
     1        2     02
    -2        3     03
    12       24     18
    63      126     7e
    64      128     80 01
   300      600     d8 04
  -1000    1999     cf 0f
  ```
- **the trap: a positive value costs one extra bit.** `1` encodes as `0x02`, not `0x01`. Whenever you see a `0x02` where you expected a count of 1, you are looking at a zig-zag varint
- `VARLONG` is the same algorithm with a 63-bit shift, used for `timestampDelta` inside a record ([M7 §3 Records that share a header](../m7-record-batch/README.md#3-records-that-share-a-header--deltas-and-varints-inside-each-record))
- **where varints are used:** almost entirely **inside the record batch** ([M7 §3 Records that share a header](../m7-record-batch/README.md#3-records-that-share-a-header--deltas-and-varints-inside-each-record)) — record `length`, `offsetDelta`, `keyLength` — where thousands of tiny records make every byte count, and (next subsection) as the length prefix of the compact types

Varints make small numbers cheap. And the most common small numbers in any request are the lengths and counts of [§2 Variable-length text and bytes](#2-variable-length-text-and-bytes--string-and-bytes)–[§4 Lists of things](#4-lists-of-things--array-null-vs-empty-and-nested-structs).

> *"Can every string length and array count switch to a varint — and if the new length is unsigned, where does `-1` for null go?"*

## 6. Shrinking the lengths themselves — compact strings, bytes and arrays
- **the instinct: replace each fixed-width length with an unsigned varint** — but unsigned has no `-1` for null
- **the fix: shift by one.** Write **`length + 1`** as an `UNSIGNED_VARINT`, and let **`0` mean null**. So `1` is the empty value, `11` is a 10-byte string
- these are the **compact** types, and a whole new family of them:

  | Type | Wire form | Null? |
  |---|---|---|
  | `COMPACT_STRING` | `UNSIGNED_VARINT` **N + 1**, then N octets of UTF-8 | no |
  | `COMPACT_NULLABLE_STRING` | `UNSIGNED_VARINT` N + 1; "A null string is represented with a length of 0." | yes |
  | `COMPACT_BYTES` | `UNSIGNED_VARINT` N + 1, then N octets | no |
  | `COMPACT_NULLABLE_BYTES` | `UNSIGNED_VARINT` N + 1; "A null object is represented with a length of 0." | yes |
  | `COMPACT_RECORDS` | the compact form of `RECORDS` | yes |
  | `COMPACT_ARRAY` | `UNSIGNED_VARINT` N + 1, then N elements. "A null array is represented with a length of 0." | yes |

  So the two conventions side by side:
  - **Non-compact**: a 2-byte (string) or 4-byte (bytes, array) signed length; `-1` is null; `0` is the empty value
  - **Compact**: an unsigned varint of `length + 1`; `0` is null; `1` is the empty value

  | | Null | Empty | 10-byte value |
  |---|---|---|---|
  | `ARRAY` count | `ff ff ff ff` | `00 00 00 00` | `00 00 00 0a` |
  | `COMPACT_ARRAY` count | `00` | `01` | `0b` |

- **`COMPACT_STRING` has no 32,767-byte limit in the type**, though broker-side limits apply
- **`COMPACT_NULLABLE_RECORDS`** (as the 4.x protocol guide renders the Fetch/Produce `records` field) is `COMPACT_NULLABLE_BYTES`: an unsigned varint of `bytesLength + 1`, `0` for null
- **you cannot mix them per field at will — a message version picks.** A **flexible** message version swaps **every** length prefix from a fixed int to a varint of `length + 1` (and appends a tag buffer to every struct — [§7 Growing a message without a new version](#7-growing-a-message-without-a-new-version--tagged-fields-kip-482)). A non-flexible version uses none of them. Each API's schema says from which version it is flexible (`"flexibleVersions": "9+"` for `Produce`, `"12+"` for `Fetch`)
- **the one deliberate exception:** `clientId` in the flexible request header stays a non-compact `NULLABLE_STRING`, so an old broker can still read the header of an `ApiVersions` request ([M2 §4 The header evolves too](../m2-framing/README.md#4-the-header-evolves-too--request-header-versions))
- **Example — `["page-views"]` as a `COMPACT_ARRAY` of `COMPACT_STRING`:**
  ```
  02 0b 70 61 67 65 2d 76 69 65 77 73
  └┘ └┘ └─────────── page-views ───────┘
  │  len+1 = 11 → 10 bytes
  count+1 = 2 → 1 element
  ```
  - 12 bytes, against 16 for the non-compact `00 00 00 01 00 0a …` of [§4 Lists of things](#4-lists-of-things--array-null-vs-empty-and-nested-structs)

The encoding is now compact as well as unambiguous. But every change so far — a new field, a wider type — has needed a **new version** of the message, and both sides must know that version's schema before either can send it.

> *"Some new fields are optional extras an old peer could safely ignore — a cluster id for validation, a hint about a new leader. Must each one bump the version of every message it touches, or can a field be added that an old receiver simply skips?"*

## 7. Growing a message without a new version — tagged fields (KIP-482)
- **the instinct: AMQP's answer — a self-describing dictionary.** AMQP's field table ([AMQP 0-9-1 M3 §5 Key-value dictionaries](../../../amqp-0-9-1/modules/m3-encoding/README.md#5-key-value-dictionaries--field-tables-and-self-describing-tags)) gives each value a key and a type tag, so a receiver can skip what it does not understand
- **why Kafka does not copy it wholesale:** a field table spells out the key name and a type for every entry; Kafka's fields are mostly mandatory and positional, and the schema already knows their types. What is needed is a cheap side-channel for the *optional* fields only
- **the fix: a tag buffer at the end of every struct.** A **flexible** message version ends every struct with:
  ```
  TAG_BUFFER (written `TAG_BUFFER` or `_tagged_fields` in the generated tables)
    count : UNSIGNED_VARINT          number of tagged fields present
    repeated `count` times, in ascending order of tag number:
      tag      : UNSIGNED_VARINT     the field's tag number (schema-assigned)
      size     : UNSIGNED_VARINT     the number of octets of the field's value
      value    : `size` octets       the field, encoded as its own type
  ```
  - the **tag number** is the key (a small integer, not a string); the **size** is what lets an old receiver skip a tag it does not know, without knowing its type
- **the rules:**
  - **empty tag buffer = the single octet `00`.** Three tagged fields set = `03`, then three (tag, size, bytes) triples
  - **tags are assigned in the message schema**, e.g. `{ "name": "ClusterId", "taggedVersions": "12+", "tag": 0 }` in `FetchRequest.json`. They are stable per message and are **not** array positions
  - **they must be written in ascending tag order**, and a receiver skips any tag it does not know: "tagged fields are ignored by recipients that don't know about them" (design doc, "Compatibility")
  - **a tag buffer appears at the end of *every* struct in a flexible message**, not just the top level. In `Produce` request v9 there are tag buffers after the topic struct and after the partition struct as well as after the body. The generated tables in the protocol guide show this by repeating a `_tagged_fields | The tagged fields` **Description** row once per struct — and that repetition is the signal
  - **tagged fields cost nothing when unset**: the buffer is one byte, and a field in the mandatory schema would cost its full size even when unused. That is why rarely-used fields are tagged
- **Example — a tag buffer carrying `ClusterId = "abc"` as tag 0 (its type is `COMPACT_NULLABLE_STRING`):**
  ```
  01 00 04 04 61 62 63
  └┘ └┘ └┘ └──────────┘
  │  │  │   value: compact string, len+1 = 4 → "abc"
  │  │  size = 4 bytes
  │  tag = 0
  count = 1
  ```
  - a receiver that does not know tag 0 reads `tag`, reads `size = 4`, skips 4 bytes, and carries on
- **two consequences to internalise:**
  - **a flexible request's trailing bytes are always `00` when you set no tags.** If your decoder insists on consuming the whole request exactly, forgetting that one byte makes every flexible message look corrupt
  - **a tag's payload has its own encoding** — it is the field's schema type. `SupportedFeatures` in `ApiVersionsResponse` is a `COMPACT_ARRAY` of structs *inside* a tag payload, so the tag's bytes themselves contain a varint of `count+1`. See [M13 §11 Annotated byte samples](../m13-implementation/README.md#11-annotated-byte-samples)
- **the KIP-482 rule about growth.** "Tagged fields do not take up any space when the field is not set. … However, tagged fields are ignored by recipients that don't know about them, which could pose a challenge if this is not the behavior that the sender wants. In such cases, a version bump may be more appropriate." So: **use a tag for a field whose absence is harmless; use a new version for a field whose absence changes semantics.**

Every value type is now defined — fixed and compact, mandatory and tagged. Before moving on, the traps that this two-convention design sets, collected in one place.

> *"With two length conventions, two meanings of `-1`, and tag buffers everywhere — where exactly does a hand-written encoder go wrong?"*

## 8. Encoding pitfalls
1. **Zig-zag, not two's complement.** A varint `0x02` is `1`; a varint `0x00` is `0`; a varint `0x01` is `-1`. Reading `keyLength` as unsigned and getting `0x02` means the key is 1 byte long.
2. **Two length conventions in the same message.** In a flexible message, a `COMPACT_STRING`'s length is an *unsigned* varint of `N+1`; a `varint` *value* elsewhere in the same message may be a *zig-zag* varint. The `COMPACT_STRING` definition says "the length N + 1 is given as an `UNSIGNED_VARINT`", while the record format says `offsetDelta: varint`. Same LEB128 tail, different sign handling. Read the schema, not your assumptions.
3. **`-1` and `0` both mean things.** For non-compact types `-1` is null and `0` is empty; for compact types `0` is null and `1` is empty. Choosing the wrong convention silently shifts every subsequent field by a byte or two.
4. **A null array is not an empty array**, and the two have different meanings in `Metadata` ([§4 Lists of things](#4-lists-of-things--array-null-vs-empty-and-nested-structs)).
5. **`clientId` is not compact in a flexible header** ([M2 §4 The header evolves too](../m2-framing/README.md#4-the-header-evolves-too--request-header-versions)). The one field in the whole protocol that deliberately keeps the old encoding.
6. **Every struct in a flexible message has a tag buffer — including the headers.** Request header v2 and response header v1 each add one byte. `ApiVersionsResponse` is the exception: v0 header at all body versions ([M2 §5 The answer's header](../m2-framing/README.md#5-the-answers-header--response-header-versions-and-the-apiversions-trap)).
7. **Tagged fields are sorted by tag**, and a receiver must be prepared to see tags it does not know and skip them by `size`.
8. **Booleans accept any non-zero byte**, and must be written as exactly `0` or `1`.
9. **`UUID` is 16 raw bytes, not a string.** A `ZERO_UUID` is sixteen `00` bytes and means "unknown / not set".
10. **Compression changes nothing about the surrounding encoding.** A compressed batch still has a plain `batch_length`, `magic` and `crc`; only the bytes after `recordsCount` change meaning ([M7 §5 What exactly gets compressed](../m7-record-batch/README.md#5-what-exactly-gets-compressed)).

Every value in the protocol — fixed integers, strings and bytes, nulls, arrays of structs, varints, compact lengths, tagged extras — now has one unambiguous byte encoding.

But notice what every decode in this chapter assumed: that the receiver **already knew the schema** — that the third field is a `STRING`, that this message version is flexible, that tag 0 is a cluster id. As in AMQP ([AMQP 0-9-1 M3 §3 Overflow and interruption](../../../amqp-0-9-1/modules/m3-encoding/README.md#3-overflow-and-interruption--finishing-the-bit-packing-rule)'s "strict separation of concerns"), the bytes carry no type information of their own; the schema lives in code both sides share. And which schema applies is named by just two `INT16`s at the front of the header — `requestApiKey` and `requestApiVersion`.

> *"What exactly do those two numbers name — how many operations are there, why is each one versioned separately, and how do two peers that have never met agree on a version both of them can parse?"*

---

## Sources
- [Apache Kafka, "Protocol" guide](https://kafka.apache.org/protocol.html) — owns the wire protocol: framing, headers, types and versioning.
- [Kafka message schemas (`clients/src/main/resources/common/message`)](https://github.com/apache/kafka/tree/trunk/clients/src/main/resources/common/message) — owns the per-API request and response layouts.

**Verification note:** Split from `system-design/deep-applications/archive/kafka.md`. Claims are sourced inline and in [M18 §2 References](../m18-appendix/README.md#2-references); the limits of certainty are in [M18 §3 Notes on certainty](../m18-appendix/README.md#3-notes-on-certainty).
