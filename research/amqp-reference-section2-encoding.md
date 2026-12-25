# Reference archive — §2 (data types and wire encoding), pre-derivation version

This is the full, previously-written content of what used to be "§2. The sub-problem: values need writing down — data types and wire encoding" in `amqp.md`, saved here for reference before §2 is rebuilt from scratch using the same first-principles derivation method used for §1 (frames).

All facts here (native types table, bit-packing rules, shortstr/longstr, field table type tags, field arrays/decimals/timestamps, encoding pitfalls) remain accurate and sourced from the AMQP 0-9-1 spec and RabbitMQ's implementation — they are simply being re-derived in the main document rather than stated directly, so the reasoning is apparent to the reader.

---

## 2. The sub-problem: values need writing down — data types and wire encoding

**The problem.** A frame payload is not opaque: it is a list of typed fields — a name, a number, a flag, a key→value map. Two peers on different machines, in different languages, must write and read those values identically down to the bit.

**The solution in one line.** Fixed-width big-endian integers; **bit packing** (method arguments LSB-first, content-header property flags MSB-first); length-prefixed strings (`shortstr`, `longstr`); and a tagged **field table** for maps. Read everything in order — no alignment, no padding.

This is the part where from-scratch implementations break, so it is spelled out with byte counts. Everything multi-octet is **big-endian** ("network byte order"). "The AMQP specification makes no attempt to optimise the case when two low-high systems talk to each other" (PDF §4.2.5.1).

---

### 2.1 Native types

| Spec name | Wire name in XML | Octets | Encoding |
|---|---|---|---|
| octet | `octet` | 1 | unsigned 8-bit |
| short | `short` | 2 | unsigned 16-bit, big-endian |
| long | `long` | 4 | unsigned 32-bit, big-endian |
| longlong | `longlong` | 8 | unsigned 64-bit, big-endian |
| timestamp | `timestamp` | 8 | unsigned 64-bit, **POSIX time_t in seconds** ("64-bit POSIX time_t with an accuracy of one second … avoids 31/32-bit wraparound") |
| bit | `bit` | 1/8 | packed, see §2.2 |
| shortstr | `shortstr` | 1 + n | see §2.3 |
| longstr | `longstr` | 4 + n | see §2.3 |
| table | `table` | 4 + n | field table, see §2.4 |

"A `shortstr` may hold up to **255 octets** of UTF-8, may not contain binary zero octets; a `longstr` may contain any data." (PDF §4.2.5.3). The XML spec also puts regex/length assertions on `exchange-name` and `queue-name`: `^[a-zA-Z0-9-_.:]*$`, length ≤ 127. RabbitMQ's documented limit for names, routing keys and consumer tags is **255 bytes**.

**Decode every integer as unsigned** unless the spec's field table tag says otherwise. Method arguments are unsigned.

---

### 2.2 Bit packing

From the PDF (§4.2.5.2), verbatim in substance:

> "Bits are accumulated into whole octets. When two or more bits are contiguous in a frame these will be packed into one or more octets, **starting from the low bit in each octet**."

So for a method with consecutive bit arguments `a, b, c, d, e`:

```
bit 0 (LSB) = a, bit 1 = b, bit 2 = c, bit 3 = d, bit 4 = e, bits 5,6,7 = 0
octet = a<<0 | b<<1 | c<<2 | d<<3 | e<<4
```

RabbitMQ's generated encoder confirms exactly this (Erlang `bsl` = shift left):

```erlang
% exchange.declare: passive, durable, auto_delete, internal, nowait
F3Bits = ((bitvalue(F3) bsl 0) bor (bitvalue(F4) bsl 1) bor (bitvalue(F5) bsl 2)
          bor (bitvalue(F6) bsl 3) bor (bitvalue(F7) bsl 4)),
<< ..., F3Bits:8, arguments... >>
```

Rules (method arguments only — content-header property flags use a different, MSB-first order, see below):

1. A run of consecutive bit fields packs into octet(s), **LSB first**, and **flushes** into whole octets as soon as 8 bits accumulate.
2. A bit run ends when a **non-bit** field appears; the partial octet is then emitted (padding high bits with 0).
3. If more than 8 consecutive bits exist, a new octet starts; do not spill a bit field across an octet boundary.
4. Bit fields are only used for method arguments and for **property flags**; property flags have their own ordering (see §2.6/q.v.).
5. A single bit is still a whole octet on the wire (e.g. `basic.ack` is `deliveryTag` 8 bytes + 1 octet for the `multipleFlag`).

**Contrast: property flags are MSB-first.** The PDF says: "The property flags are an array of bits … The bits are ordered from most high to low — **bit 15 indicates the first property**." And bit 0 is the continuation flag: "If the last bit (0) is set, this indicates that a further property flags field follows." So for the basic class, property bit 15 = `content-type`, bit 14 = `content-encoding`, bit 13 = `headers`, bit 12 = `delivery-mode`, and so on down to bit 2 = the 14th property (reserved/cluster-id).

RabbitMQ's encoder packs the *first* property as the **most significant** bit:

```erlang
list_to_binary([<<P0:1, P1:1, P2:1, P3:1, P4:1, P5:1, P6:1, P7:1,
                  P8:1, P9:1, P10:1, P11:1, P12:1, P13:1, 0:2>> | ...])
% P0 = content_type -> bit 15 (MSB), P13 = cluster_id -> bit 2, bits 1,0 reserved/continuation
```

Encoding both directions in one implementation requires two different bit helpers: `packBitsLowFirst` for method arguments, and `packPropertyFlagsHighFirst` for content-header property flags. Mixing them up is the single most common AMQP encoder bug.

---

### 2.3 shortstr and longstr

```
shortstr:  [1 octet length = N] [N octets UTF-8]          0 <= N <= 255
longstr:   [4 octets length = N, big-endian] [N octets]   0 <= N <= 2^32-1
```

- `shortstr` fields: exchange names, queue names, routing keys, consumer tags, reply text, mechanism name, locale, most basic message properties.
- `longstr` fields: `connection.start.mechanisms`, `connection.start.locales`, `connection.start-ok.response` (the SASL payload), and field-table values tagged `S`/`x`.
- RabbitMQ validates shortstr UTF-8 on parse and raises **501 frame-error** on malformed UTF-8 ("Malformed UTF-8 in shortstr").
- `table` (`field-table`) is length-prefixed with a 4-byte big-endian total byte count of the encoded pairs; see below.

---

### 2.4 Field tables and the type tag table

A field table is the AMQP 0-9-1 "arguments"/"properties" map. Layout:

```
field-table = [4 octets total byte length L] [L octets of field-value-pairs]
a pair      = [shortstr key] [1 octet type tag] [value encoded per tag]
```

Decoding pseudocode is in §9.1.

**The type tags are the messiest part of AMQP 0-9-1.** The spec's own grammar and the RabbitMQ/Qpid implementations **disagree**, and RabbitMQ's erratum #3 documents the whole table. Here it is, joined:

| Tag | 0-9-1 spec grammar | RabbitMQ / Qpid / RabbitMQ clients | Value encoding | Width |
|---|---|---|---|---|
| `t` | boolean | boolean | 1 octet, `0` = false, anything else true | 1 |
| `b` | short-short-int | signed 8-bit | 2's complement | 1 |
| `B` | short-short-uint | unsigned 8-bit | | 1 |
| `s` | **short-string** | **signed 16-bit integer** *(conflict)* | 2's complement | 2 |
| `u` | short-uint | unsigned 16-bit | | 2 |
| `I` | long-int | signed 32-bit | | 4 |
| `i` | long-uint | unsigned 32-bit | | 4 |
| `l` | long-long-uint | **signed 64-bit** *(conflict: spec says unsigned)* | | 8 |
| `L` | long-long-int | decoded as signed 64-bit by RabbitMQ (accepts it) | | 8 |
| `f` | float | IEEE-754 binary32 | | 4 |
| `d` | double | IEEE-754 binary64 | | 8 |
| `D` | decimal-value | scale octet + **signed** 32-bit integer | 1 + 4 | 5 |
| `S` | long-string | length-prefixed bytes | 4 + n | variable |
| `A` | field-array | array of tagged field-values | 4-byte length + values | variable |
| `T` | timestamp | 64-bit POSIX seconds | | 8 |
| `F` | field-table | nested table (4-byte length + pairs) | | variable |
| `V` | void | no value octets | | 0 |
| `x` | (absent from spec) | byte array | 4-byte length + bytes | variable |

Also relevant:
- The 0-9-1 spec dropped `U` (signed 16-bit in 0-9) in favour of `s` — meaning **the same tag `s` means "string" in 0-9 and "int16" in RabbitMQ**. The spec grammar still lists `'s' short-string`, but RabbitMQ's parser has no `'s'` → string; it reads `s` as int16 and `S` as longstr. So **if you want interop with RabbitMQ clients, `s` = int16 and `S` = string.**
- `l` signedness: RabbitMQ treats **both `l` and `L` as signed 64-bit** (with a code comment referencing the errata and issue #1093).
- `D` decimal: the spec prose says "an octet representing the number of places followed by a long signed integer", the grammar says "scale long-uint". RabbitMQ treats the value as **signed** (erratum #3, other notes).
- `V` (void) has **no** payload octets at all.
- **Field names** must start with a letter, `$` or `#`, continue with letters, digits, `$`, `#`, `_`, and be at most 128 characters. Duplicates are illegal; behaviour is undefined. RabbitMQ's parser does not validate the name, but the spec says a server SHOULD reject invalid names with 503 syntax-error.

RabbitMQ's `rabbit_binary_parser.erl` head comment summarises it accurately: it "supports the AMQP 0-8/0-9 standard types, `S`, `I`, `D`, `T` and `F`, as well as the QPid extensions `b`, `d`, `f`, `l`, `s`, `t`, `x`, and `V`."

---

### 2.5 Field arrays, decimals, timestamps

- **Field array (`A`)**: `long-int(length) *field-value`. The spec's grammar gives a length but never says what it means (erratum #4). RabbitMQ treats the 4-byte value as the **total byte length of the encoded values**, exactly like a field table's length, and treats it as a long-uint. Array elements carry their **tag but no key**: `[tag][value][tag][value]…`.
- **Decimal (`D`)**: `[1 octet scale][4 octets signed value]`; value = `mantissa × 10^(−scale)`. "Decimal values are not intended to support floating point values, but rather fixed-point business values such as currency rates and amounts." The scale octet is not signed.
- **Timestamp (`T`)**: 8-byte unsigned, POSIX `time_t` in **seconds**. Note: the `basic` message property `timestamp` is also a `timestamp` and therefore seconds, not milliseconds.

---

### 2.6 Encoding pitfalls

1. **Bit order**: method argument bits LSB-first; content-header **property flags MSB-first**. (§2.2)
2. **Flush rule**: emit the partial octet when the next field is not a bit. A common bug is emitting a *separate* octet per bit argument.
3. **`s` means int16, not string**, for RabbitMQ interop. `S` is the string. (§2.4)
4. **`V` has no bytes**; reading a value for `V` will desynchronise the parser.
5. **`l` is signed** in RabbitMQ even though the 0-9-1 grammar says long-long-uint.
6. **Table length is a byte count, not an entry count** of the encoded pairs, and it is re-derived when re-encoding.
7. **shortstr cannot contain a zero octet** and is at most 255 bytes; a longer name should be rejected before encoding, not truncated.
8. **Do not align anything.** "Implementers MUST NOT assume that integers encoded in a frame are aligned on memory word boundaries." Sequential parsing only.
9. **Frame-end is not part of the payload length.** Off-by-one here means every frame fails the `0xCE` check.
10. RabbitMQ rejects shortstr that is not valid UTF-8 with a frame error; encode UTF-8, not Latin-1.

**Where this leaves you.** Every value in the protocol now has a known byte encoding. Next: the value list that says *which operation* — see §3.

---
