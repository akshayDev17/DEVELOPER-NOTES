# Reference archive — §2 (data types and wire encoding), pre-derivation version

This is the full, previously-written content of §2 (data types and wire encoding) in `kafka.md`, saved here for reference before that chapter was rebuilt using the same first-principles derivation method used in `amqp.md` (Origins → one question per section → each section's last question opens the next).

All facts here remain accurate and sourced from the Kafka protocol guide, the message schemas, the design docs and the KIPs. They are re-derived in the main document rather than stated directly, so the reasoning is visible. Section numbers and cross-references below are the **old** numbering.

---

## 2. The sub-problem: values need writing down — data types and wire encoding

**The problem.** Inside a framed, typed message you must be able to write an integer of a chosen width, a string, an array of structs, and — from the flexible versions — a *list of optional fields the receiver may not know about*. Two of these encodings are variable-length and one of them is shared with the record format, where the same rules are used with signed deltas.

**The solution in one line.** Kafka's primitive types (the protocol guide's own table): fixed-width big-endian ints, `UINT32`, zig-zag `VARINT`/`VARLONG`, `BOOLEAN`, `UUID`, `FLOAT64`; and composite types `STRING`/`NULLABLE_STRING`/`COMPACT_STRING`/`COMPACT_NULLABLE_STRING`, `BYTES`/`NULLABLE_BYTES`/`COMPACT_BYTES`/`COMPACT_NULLABLE_BYTES`, `ARRAY`/`COMPACT_ARRAY`, `RECORDS`/`COMPACT_RECORDS`, and the tagged-fields buffer. **A flexible version swaps every length prefix from a fixed int to a varint of `length + 1`, and appends a tag buffer to every struct.**

---

### 2.1 Fixed-width primitives

| Type | Range | Encoding (protocol guide, verbatim where quoted) |
|---|---|---|
| `BOOLEAN` | false / true | "Represents a boolean value in a byte. Values 0 and 1 are used to represent false and true respectively. **When reading a boolean value, any non-zero value is considered true.**" |
| `INT8` | -2^7 … 2^7-1 | one octet, two's complement |
| `INT16` | -2^15 … 2^15-1 | "two bytes in network byte order (big-endian)" |
| `INT32` | -2^31 … 2^31-1 | four bytes, big-endian |
| `INT64` | -2^63 … 2^63-1 | eight bytes, big-endian |
| `UINT32` | 0 … 2^32-1 | "four bytes in network byte order (big-endian)". Used for the record batch CRC. |
| `FLOAT64` | IEEE 754 double | "eight bytes in network byte order (big-endian)" |
| `UUID` | a 16-byte id | "sixteen bytes in network byte order (big-endian)". `Uuid.ZERO_UUID` (16 zero bytes) means "no topic id". |

- There is **no `FLOAT32`**, no signed-vs-unsigned ambiguity elsewhere, and no alignment or padding anywhere. Fields are packed.
- **`UINT32` exists in the type table only because of the record batch CRC.** No request field uses it.
- Decode `INT16`/`INT32` as **signed** unless the schema's type is `UINT32`. A length of `-1` is meaningful, which is why lengths are signed.

---

### 2.2 Varints and zig-zag

Two variable-length integer types:

| Type | Range | Encoding |
|---|---|---|
| `VARINT` | -2^31 … 2^31-1 | "Encoding follows the variable-length zig-zag encoding from Google Protocol Buffers" |
| `VARLONG` | -2^63 … 2^63-1 | same, 64-bit |

**Zig-zag** maps signed to unsigned so small magnitudes stay short: `0 → 0`, `-1 → 1`, `1 → 2`, `-2 → 3`, `2 → 4`, and in general `unsignedValue = (signedValue << 1) XOR (signedValue >> (bits - 1))`. Then the unsigned value is written as base-128 LEB128: 7 bits per octet, low group first, with bit 7 set on every octet except the last.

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

- **The trap: a positive value costs one extra bit.** `1` encodes as `0x02`, not `0x01`. Whenever you see a `0x02` where you expected a count of 1, you are looking at a zig-zag varint.
- `VARLONG` is the same algorithm with a 63-bit shift, used for `timestampDelta` inside a record.
- **`VARINT` is used in two places with different intent:** as the *length prefix of a compact string/array* (there it is an **unsigned** varint and the doc's type name is `UNSIGNED_VARINT`), and as a *value* (record `length`, `offsetDelta`, `keyLength`), where it is the signed zig-zag form. The `COMPACT_STRING` definition says "the length N + 1 is given as an `UNSIGNED_VARINT`", while the record format says `offsetDelta: varint`. Same LEB128 tail, different sign handling. §2.7 lists the rule.

---

### 2.3 Strings and bytes: the non-compact and compact pairs

| Type | Wire form | Null? |
|---|---|---|
| `STRING` | `INT16` length **N**, then N octets of UTF-8. "Length must not be negative." | no |
| `NULLABLE_STRING` | `INT16` N; "A null value is encoded with length of -1 and there are no following bytes." | yes |
| `BYTES` | `INT32` length **N**, then N octets | no |
| `NULLABLE_BYTES` | `INT32` N; null is -1 | yes |
| `COMPACT_STRING` | `UNSIGNED_VARINT` **N + 1**, then N octets of UTF-8 | no |
| `COMPACT_NULLABLE_STRING` | `UNSIGNED_VARINT` N + 1; "A null string is represented with a length of 0." | yes |
| `COMPACT_BYTES` | `UNSIGNED_VARINT` N + 1, then N octets | no |
| `COMPACT_NULLABLE_BYTES` | `UNSIGNED_VARINT` N + 1; "A null object is represented with a length of 0." | yes |
| `RECORDS` | "a sequence of Kafka records as `NULLABLE_BYTES`" | yes |
| `COMPACT_RECORDS` | the compact form of the same | yes |

So:

- **Non-compact**: a 2-byte (string) or 4-byte (bytes) signed length; `-1` is null; `0` is the empty value.
- **Compact**: an unsigned varint of `length + 1`; `0` is null; `1` is the empty value.
- **An empty string is not null.** Sending `NULLABLE_STRING` with `-1` where the broker expects a name is an `INVALID_REQUEST`, and sending `0` where it expects null is a literal zero-length name.
- **Strings are UTF-8 and lengths are byte lengths**, not character counts. A non-ASCII name costs more than one octet per character.
- **`STRING`'s limit is 32,767 bytes** because the length is an `INT16`. `COMPACT_STRING` has no such limit in the type, though broker-side limits apply.

---

### 2.4 Arrays

| Type | Wire form | Null? | Empty |
|---|---|---|---|
| `ARRAY` | `INT32` count N, then N elements. "A null array is represented with a length of -1." | count `-1` | count `0` |
| `COMPACT_ARRAY` | `UNSIGNED_VARINT` N + 1, then N elements. "A null array is represented with a length of 0." | varint `0` | varint `1` |

- **Null and empty are different and both are used.** The canonical case is `Metadata` request: "In version 0, an empty array indicates 'request metadata for all topics.' In version 1 and higher, an empty array indicates 'request metadata for no topics,' and a null array is used to indicate 'request metadata for all topics.'"
- **A nested struct is just its fields concatenated**, with no length prefix of its own — *except* that in a flexible version every struct gains a trailing tag buffer. So a `COMPACT_ARRAY` of structs is `varint(count+1)`, then for each element: the element's fields, then the element's tag buffer.
- `COMPACT_NULLABLE_RECORDS` (as the 4.x protocol guide renders the Fetch/Produce `records` field) is `COMPACT_NULLABLE_BYTES`: an unsigned varint of `bytesLength + 1`, `0` for null.
- **An array of length zero must still be written** (as `00 00 00 00`, or `0x01` in the compact form). Omitting it is the most common hand-rolled-client bug.

---

### 2.5 Tagged fields (KIP-482)

A **flexible** message version ends every struct with a **tag buffer**. It looks like this:

```
TAG_BUFFER (written `TAG_BUFFER` or `_tagged_fields` in the generated tables)
  count : UNSIGNED_VARINT          number of tagged fields present
  repeated `count` times, in ascending order of tag number:
    tag      : UNSIGNED_VARINT     the field's tag number (schema-assigned)
    size     : UNSIGNED_VARINT     the number of octets of the field's value
    value    : `size` octets       the field, encoded as its own type
```

- **Empty tag buffer = the single octet `00`.** Three tagged fields set = `03`, then three (tag, size, bytes) triples.
- **Tags are assigned in the message schema**, e.g. `{ "name": "ClusterId", "taggedVersions": "12+", "tag": 0 }` in `FetchRequest.json`. They are stable per message and are **not** array positions.
- **They must be written in ascending tag order**, and a receiver skips any tag it does not know: "tagged fields are ignored by recipients that don't know about them" (design doc, "Compatibility").
- **A tag buffer appears at the end of *every* struct in a flexible message**, not just the top level. In `Produce` request v9 there are tag buffers after the topic struct and after the partition struct as well as after the body. The generated tables in the protocol guide show this by repeating a `_tagged_fields | The tagged fields` **Description** row once per struct — and that repetition is the signal.
- **Tagged fields cost nothing when unset**: the buffer is one byte, and a field in the mandatory schema would cost its full size even when unused. That is why rarely-used fields are tagged.
- Two consequences to internalise:
  - **A flexible request's trailing bytes are always `00` when you set no tags.** If your decoder insists on consuming the whole request exactly, forgetting that one byte makes every flexible message look corrupt.
  - **A tag's payload has its own encoding** — it is the field's schema type. `SupportedFeatures` in `ApiVersionsResponse` is a `COMPACT_ARRAY` of structs *inside* a tag payload, so the tag's bytes themselves contain a varint of `count+1`. See §11.11.

**The KIP-482 rule about growth.** "Tagged fields do not take up any space when the field is not set. … However, tagged fields are ignored by recipients that don't know about them, which could pose a challenge if this is not the behavior that the sender wants. In such cases, a version bump may be more appropriate." So: use a tag for a field whose absence is harmless; use a new version for a field whose absence changes semantics.

---

### 2.6 Checksums: CRC-32C and CRC-32

| Where | Checksum | Covers |
|---|---|---|
| **Record batch v2** (magic 2) | **CRC-32C (Castagnoli)** | the bytes from `attributes` to the end of the batch, i.e. everything after the CRC. **Not** the `batch_length`, `partition_leader_epoch` or `magic` bytes. |
| **Message set v0 / v1** (magic 0, 1) — legacy | **CRC-32 (the ordinary one, not Castagnoli)** | "the subsequent message bytes (i.e. **from magic byte to the value**)" |

Both facts are stated verbatim in Kafka's own docs. On the CRC-32C statement:

> "The CRC covers the data from the attributes to the end of the batch (i.e. all the bytes that follow the CRC). It is located after the magic byte, which means that clients must parse the magic byte before deciding how to interpret the bytes between the batch length and the magic byte. The **partition leader epoch field is not included in the CRC computation to avoid the need to recompute the CRC when this field is assigned for every batch that is received by the broker.** The CRC-32C (Castagnoli) polynomial is used for the computation."

And on the legacy one:

> "The crc field contains the CRC32 (and not CRC-32C) of the subsequent message bytes (i.e. from magic byte to the value)."

- **Why `partition_leader_epoch` is outside the CRC:** the leader writes it as the batch hits the log, after the producer computed the CRC. Putting it inside would force the leader to re-checksum every batch it receives.
- **A CRC-32C implementation you can check:** the standard check value for the ASCII string `123456789` is `0xE3069283`. The reflected polynomial is `0x82F63B78`. If your implementation does not produce `0xE3069283` for `123456789`, it is wrong — and every batch you write will be rejected.
- **The CRC is not a MAC.** It detects corruption, not tampering. There is no per-record checksum: one CRC covers the whole batch, so a corrupt record makes the whole batch `CORRUPT_MESSAGE` (error code 2).

---

### 2.7 Encoding pitfalls

1. **Zig-zag, not two's complement.** A varint `0x02` is `1`; a varint `0x00` is `0`; a varint `0x01` is `-1`. Reading `keyLength` as unsigned and getting `0x02` means the key is 1 byte long.
2. **Two length conventions in the same message.** In a flexible message, a `COMPACT_STRING`'s length is an *unsigned* varint of `N+1`; a `varint` *value* elsewhere in the same message may be a *zig-zag* varint. Read the schema, not your assumptions.
3. **`-1` and `0` both mean things.** For non-compact types `-1` is null and `0` is empty; for compact types `0` is null and `1` is empty. Choosing the wrong convention silently shifts every subsequent field by a byte or two.
4. **A null array is not an empty array**, and the two have different meanings in `Metadata` (§2.4).
5. **`clientId` is not compact in a flexible header** (see §1.3). The one field in the whole protocol that deliberately keeps the old encoding.
6. **Every struct in a flexible message has a tag buffer — including the headers.** Request header v2 and response header v1 each add one byte. `ApiVersionsResponse` is the exception: v0 header at all body versions.
7. **Tagged fields are sorted by tag**, and a receiver must be prepared to see tags it does not know and skip them by `size`.
8. **Booleans accept any non-zero byte**, and must be written as exactly `0` or `1`.
9. **`UUID` is 16 raw bytes, not a string.** A `ZERO_UUID` is sixteen `00` bytes and means "unknown / not set".
10. **Compression changes nothing about the surrounding encoding.** A compressed batch still has a plain `batch_length`, `magic` and `crc`; only the bytes after `recordsCount` change meaning.

**Where this leaves you.** Every value in the protocol now has a known byte encoding, in both the fixed and the compact form. Next: the value list that says *which operation* — see §3.
