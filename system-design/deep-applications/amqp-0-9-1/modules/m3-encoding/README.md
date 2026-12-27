# M3 · How Do You Write a Value Inside the Payload?

> **Module question:** How are integers, bit-packed flags, strings, and field tables encoded into raw bytes?
> **Domain spine:** E-commerce checkout publisher (`OrderSvc`) $\rightarrow$ AMQP Broker $\rightarrow$ Subscriber worker pools (Email, Inventory, Fraud).

---
## Table of contents

- [1. The simplest value — a whole number, and the byte-order problem](#1-the-simplest-value--a-whole-number-and-the-byte-order-problem)
- [2. Packing several flags into one octet](#2-packing-several-flags-into-one-octet)
- [3. Overflow and interruption — finishing the bit-packing rule](#3-overflow-and-interruption--finishing-the-bit-packing-rule)
- [4. Variable-length text — shortstr and longstr](#4-variable-length-text--shortstr-and-longstr)
- [5. Key-value dictionaries — field tables and self-describing tags](#5-key-value-dictionaries--field-tables-and-self-describing-tags)

---



We know the frame is fully solved — type, channel, length, payload, frame-end. \
But every example so far used a placeholder string (`hello`, `queue.declare`, `basic.publish`) standing in for the real thing. \
A real turn needs real values inside that payload: a queue name (a string), a flag (true or false), maybe a count (a number), maybe a whole map of arguments. \
The first question in actually building this:

> *"Two peers — maybe on different machines, maybe written in different languages — need to write and read the exact same value from the same bytes. How does the sender write a string, a number, a flag, such that the receiver gets back exactly what was sent?"*
>
> - **the two peers here are genuinely independent:** one is the Publisher's machine (e.g. the checkout service `OrderSvc`'s server, running your AMQP client SDK), the other is your Broker's machine — not the same box, not under the same control
> - **different hardware is possible:** the Publisher's server and the Broker's server could sit on different CPU architectures, each with its own native way of storing multi-byte numbers in memory
> - **different languages are possible:** the Publisher's SDK might be written in Python, your Broker might be written in Erlang, Go, or C — each with its own native integer representation
> - neither side controls the other's hardware or language choice — which is exactly why the wire encoding has to be a single, fixed, shared convention, not "whatever this language's native integer happens to look like in memory"

## 1. The simplest value — a whole number, and the byte-order problem

The immediate instinct: just write the number's bytes directly onto the wire. A number like `5` is `5` in binary — write that.

- **Q1: in what order of bytes to read a particular number**: a multi-byte number has more than one way to arrange its bytes: is the most significant byte written first, or last?
  - **Example — the ambiguity:** the number 300 in binary is `00000001 00101100` (2 bytes: `01 2C`)
    - if the sender's machine writes the most-significant byte first: `01 2C`
    - if the sender's machine writes the least-significant byte first: `2C 01`
    - the receiver has no way to tell which convention was used just by looking at the bytes — `01 2C` read the "wrong" way comes out as `11265` (`0x2C01` = 44 × 256 + 1), not `300`
  - **why this actually happens:** different CPU architectures store multi-byte values in memory in different orders (x86 is little-endian; many network and embedded chips are big-endian) — if each side just dumps its own native memory layout onto the wire, the two sides disagree
  - **the fix: pick one fixed order for the wire, independent of either side's native order** — **big-endian** ("network byte order"): most significant byte first, always, no matter what either machine's CPU prefers internally
    - "network byte order" is itself a long-standing convention (used throughout TCP/IP, hence the name) — AMQP adopts the same convention so it composes cleanly with the rest of the network stack
    - a machine whose native order differs must explicitly convert before writing and after reading — a cheap, bounded, one-time conversion, instead of letting hardware-dependent ambiguity bleed into the protocol
- **Q2: a number also needs a fixed number of bytes to represent its own length**: otherwise the receiver won't know how many bytes to read before it can start interpreting them — exactly the same width problem already solved for the frame's length field in [M2 §1](../m2-framing/README.md#1-the-immediate-instinct--put-a-length-at-the-front)
  - the receiver has to already know, ahead of time, which width a given field uses — the method definition fixes this per field, so there is no separate "how many bytes" prefix the way there was for the frame length
  - a handful of fixed widths cover every whole number the protocol needs:
    - **octet** — 1 byte, unsigned 8-bit (0 to 255)
    - **short** — 2 bytes, unsigned 16-bit, big-endian
    - **long** — 4 bytes, unsigned 32-bit, big-endian
    - **longlong** — 8 bytes, unsigned 64-bit, big-endian
- **Example — `octet` (1 byte), the number 42:**
  ```
  2A
  └┘
  octet
  ```
  - a single byte, no ordering question possible — `0x2A` = 42
- **Example — `short` (2 bytes), the number 300:**
  ```
  01 2C
  └─short─┘
  ```
  - MSB first: `01` (high byte), then `2C` (low byte) → `0x012C` = 300
- **Example — `long` (4 bytes), the number 1,000,000:**
  ```
  00 0F 42 40
  └───long───┘
  ```
  - MSB first: `00`, `0F`, `42`, `40` → `0x000F4240` = 1,000,000
- **Example — `longlong` (8 bytes), the number 10,000,000,000:**
  ```
  00 00 00 02 54 0B E4 00
  └────────longlong────────┘
  ```
  - MSB first: `00 00 00 02 54 0B E4 00` → `0x00000002540BE400` = 10,000,000,000 — a value that would not even fit in 4 bytes (max `long` value is ~4.29 billion), which is exactly why `longlong` exists
  - in every case above, any receiver, regardless of its own CPU's native byte order, interprets the bytes identically, because the wire format never depended on either side's hardware in the first place

Numbers are solved. But a lot of what AMQP needs to say isn't a number at all — it's a plain yes/no: is this queue durable? is it auto-delete? is it exclusive? A single method can carry five or six of these flags.

> *"Does each yes/no flag really need its own whole byte? That's a lot of wasted bits for a value that only ever needs one."*

## 2. Packing several flags into one octet

The immediate instinct: a flag needs only 1 bit, and a single octet has 8 of them — so pack several flags into the same byte instead of giving each its own.

- **the question this immediately raises: which bit means which flag, and in what order?** two peers reading the same octet must agree, bit for bit, on the mapping, or `durable=true, internal=false` on one side becomes `durable=false, internal=true` on the other
- **the fix: pack bits low-first (LSB), in the order the flags are declared** — the first flag goes in bit 0, the second in bit 1, the third in bit 2, and so on, up to bit 7
  - "accumulated into whole octets... starting from the low bit in each octet" — both sides apply the exact same rule, so there is nothing to negotiate at connection time; it is baked into the protocol definition of each method
  - any bits left over after the last flag (because fewer than 8 flags were packed) are just padded with `0`
- **Example — `exchange.declare` has 5 consecutive flags:** `passive, durable, auto_delete, internal, nowait`
  ```
  bit:    7  6  5  4  3  2  1  0
  value:  0  0  0  e  d  c  b  a

  a = passive
  b = durable
  c = auto_delete
  d = internal
  e = nowait
  ```
  - if a Publisher declares the exchange with `durable=true` and every other flag `false`: `durable` is the 2nd flag declared, so it occupies bit 1 → octet = `00000010` = `0x02`
  - if `durable=true` AND `nowait=true`: bit 1 set (durable) and bit 4 set (nowait) → octet = `00010010` = `0x12`
  - the receiver unpacks the same octet by checking the same bit positions in the same order — no ambiguity, because the order was fixed by the method's own definition, not inferred at runtime

Five flags fit in one octet with 3 bits spare. But a method could just as easily declare 10 or 12 boolean flags in a row.

> *"What happens once there are more bit flags than fit in a single octet — and what happens if a flag run is interrupted partway through by a field that isn't a bit at all, like a string?"*

## 3. Overflow and interruption — finishing the bit-packing rule

**Problem A — more than 8 flags.** The instinct is the same one used everywhere else in this derivation: when a fixed-width unit fills up, start a new one.

- the first 8 flags fill octet 1 (bits 0–7); flag 9 starts a fresh octet 2 at bit 0, flag 10 at bit 1, and so on
- **the one rule that matters: never split a single flag across two octets** — a flag is either fully inside the current octet, or it starts the next one; there is no such thing as "half a flag" spanning a byte boundary
- **Example — 10 consecutive flags, `a` through `j`:**
  ```
  octet 1:  bit 7 6 5 4 3 2 1 0
            val  h g f e d c b a

  octet 2:  bit 7 6 5 4 3 2 1 0
            val  0 0 0 0 0 0 j i
  ```
  - octet 1 carries flags `a`–`h` (8 flags, bits 0–7, fully packed)
  - octet 2 carries flags `i`–`j` (2 flags, bits 0–1), with bits 2–7 padded `0`
  - receiver reads octet 1, unpacks 8 flags, reads octet 2, unpacks the remaining 2 — same LSB-first rule applied twice

**Problem B — a non-bit field interrupts the flag run.** Say a hypothetical method `queue.configure` has arguments, in this exact order: `durable` (bit), `auto_delete` (bit), `queue_name` (shortstr), `exclusive` (bit). A Publisher calls it with `durable=true`, `auto_delete=false`, `queue_name="email_tasks"`, `exclusive=true`.

- the instinct that *doesn't* work: wait and see if more bits show up before deciding how to pack — but the frame has to be read strictly in order, field by field; nothing can "hold open" a partially-filled octet across an arbitrary gap while something else (the string) gets written in between
- **the fix — the flush rule:** the moment a non-bit field appears, whatever bits have accumulated so far are immediately written out as one complete octet, padding the unused high bits with `0` — even if fewer than 8 bits were ever set
- after the non-bit field, if bit fields resume, they start a **brand new octet** at bit 0 — they never reuse or continue the one that was flushed early
- **Step 1 — `durable` and `auto_delete` are consecutive bits; they pack together and flush immediately, because the very next argument (`queue_name`) is not a bit:**
  ```
  octet:        bit 7 6 5 4 3 2 1 0
                val  0 0 0 0 0 0 0 1
                                   │
                              durable=1 (bit 0)
                           auto_delete=0 (bit 1)
  ```
  = `0x01` — only 2 of 8 bits are meaningful, the rest are padding, but the octet is still emitted whole, right now
- **Step 2 — `queue_name = "email_tasks"` is encoded as a `shortstr` (1-byte length, then the UTF-8 bytes):**
  ```
  0B 65 6D 61 69 6C 5F 74 61 73 6B 73
  └┘ └──────────email_tasks──────────┘
  length
  ```
  = `0B 65 6D 61 69 6C 5F 74 61 73 6B 73` (length `11` = `0x0B`, then `e m a i l _ t a s k s`)
- **Step 3 — `exclusive` arrives after the string. It cannot rejoin Step 1's octet — that one is already flushed and gone. It starts a fresh octet:**
  ```
  octet:        bit 7 6 5 4 3 2 1 0
                val  0 0 0 0 0 0 0 1
                                   │
                             exclusive=1 (bit 0)
  ```
  = `0x01`
- **the full byte sequence for these four arguments, in order:**
  ```
  01 0B 65 6D 61 69 6C 5F 74 61 73 6B 73 01
  └┘ └──────────────shortstr──────────────┘ └┘
  (1)                                       (2)
  (1) durable+auto_delete octet    (2) exclusive octet
  ```
- the receiver applies the identical logic in reverse: read a bit-typed field → accumulate; the moment the next field in the method's own definition is non-bit → flush and read it as a whole octet; resume accumulating fresh if bit fields appear again later — nothing is ambiguous, because both sides already agree, from the method's fixed argument list, exactly which fields are bits and which aren't, and in what order

**Both problems at once.** A hypothetical method has, in order: 7 consecutive bit flags (`a`–`g`), a `short` argument `weight`, then 12 more consecutive bit flags (`h`–`s`). Values: `a=1, b=0, c=1, d=0, e=1, f=0, g=1`, `weight=1000`, `h=1, i=0, j=1, k=0, l=1, m=0, n=1, o=0, p=1, q=1, r=0, s=1`.

```
(NULL=0 g=1 f=0 e=1 d=0 c=1 b=0 a=1)
0101 0101 = 55

55 03 E8 55 0B
└┘ └──┘ └┘ └┘
(1) (2) (3)(4)
(1) a–g octet    (2) weight (short)    (3) h–o octet    (4) p–s octet
```

- **A clarifying note: the frame has zero knowledge of the payload's internal structure, especially its datatypes.** 
  - Its job ended the moment it said "here are N bytes, type = method, channel = X, frame-end verified" — it never looks inside those N bytes. 
  - Argument count, argument order, argument type — none of that is frame-level information.
- **So how does the receiver correctly read `0B 65 6D...` as a shortstr, and `03 E8` as a short, with no tags anywhere in the bytes themselves?** 
  - Both sides already share a hardcoded schema per method — baked into the client/server library from the spec, not derived from the bytes at decode time. 
  - The schema says *"this method's 3rd argument is always a shortstr"* — the receiver applies that because it already knows which method this is, not because the bytes "look like" anything.
- **This is a strict separation of concerns:** 
  - framing ([M2](../m2-framing/README.md)) is a transport-layer job — boundary, coarse kind, channel, integrity — generic and reusable, knowing nothing about content; 
  - argument encoding (this section onward) is an application-layer job — schema-driven, specific to each method, living entirely in code both sides already agree on ahead of time.
- **But this creates a dependency:** decoding a method's arguments correctly requires knowing *which* method this is *first* — which is exactly the problem [M4](../m4-methods/README.md) solves next.

Numbers are solved, flags are solved. But a queue name, a routing key, an exchange name — these are text, and nobody fixed their length in advance the way an integer's width is fixed.

> *"How do you encode a string whose length isn't known ahead of time, the same way a number's width is known ahead of time?"*

## 4. Variable-length text — shortstr and longstr

We already solved this exact kind of problem once — in [M2 §1](../m2-framing/README.md#1-the-immediate-instinct--put-a-length-at-the-front), a frame's payload boundary was solved with a length prefix. The same idea, reapplied one level down: put a length in front of the characters.

- **the immediate instinct: `[length][UTF-8 bytes]`**
- **but how wide should the length prefix itself be?**
  - most strings AMQP actually needs are short, human-chosen names: a queue name, an exchange name, a routing key, a consumer tag — none of these realistically need more than a couple dozen characters
  - spending 4 bytes (like the frame's own length field) just to say "11" (for `"email_tasks"`) is wasteful when 1 byte already covers 0–255 characters — more than enough for any reasonable name
- **the fix: a 1-byte length prefix for ordinary names — called `shortstr`:** `[1-byte length, 0–255][that many UTF-8 bytes]`
  - **Example — `"email_tasks"` as a shortstr:**
    ```
    0B 65 6D 61 69 6C 5F 74 61 73 6B 73
    └┘ └──────────email_tasks──────────┘
    length
    ```
- **but a 1-byte length caps out at 255 bytes — too small for everything else the protocol needs to carry:** a list of supported SASL mechanisms, an authentication response payload, or (later) a message body running into megabytes
- **the fix: a second string type with a wider length field — called `longstr`:** `[4-byte length, up to ~4 billion][that many bytes]` — the same 4-byte width already established for the frame's own length field
  - **Example — `"PLAIN"` (a SASL mechanism name) as a longstr:**
    ```
    00 00 00 05 50 4C 41 49 4E
    └───length───┘ └────PLAIN────┘
    ```
  - **Example — a 400-byte token/API key with punctuation characters (cannot fit in `shortstr`):**
    - say an API key begins with `sk_live_#99!~*` and totals exactly 400 ASCII bytes
    - 400 decimal = `0x0190` hex → 4-byte big-endian length prefix is `00 00 01 90`
    ```
    00 00 01 90 73 6B 5F 6C 69 76 65 5F 23 39 39 21 7E 2A ... (386 more bytes)
    └───length───┘ └────────────────────────────payload────────────────────────────┘
    (400 bytes)   s  k  _  l  i  v  e  _  #  9  9  !  ~  *
    ```
    - `shortstr`'s 1-byte length prefix maxes out at 255; `longstr` handles the 400 bytes cleanly because its 4-byte length prefix allows up to 4 GB
  - unlike `shortstr`, a `longstr` can hold **any bytes**, not only UTF-8 text — and its layout (4-byte length, then raw bytes) is the one a field table reuses for binary values, under their own tag `x` ([§5](#5-key-value-dictionaries--field-tables-and-self-describing-tags))

Two string widths now exist for two different needs: `shortstr` for short, protocol-level names; `longstr` for anything that might legitimately be large or arbitrary.

Numbers, flags, and strings are all solved individually as fixed positional arguments. \
But methods often have one special argument slot — usually the final parameter named `arguments` (e.g. `queue_declare(ticket, queue, passive, durable, exclusive, auto_delete, nowait, arguments)`) — that must hold arbitrary custom configuration (`{"x-max-priority": 10, "x-message-ttl": 60000}`). \
This map is NOT a Python `**kwargs` replacement for the whole function call; it is literally just **one single positional argument** whose internal contents cannot be hardcoded into the protocol spec.

> *"How do you encode a single argument slot that contains an arbitrary dictionary of key-value pairs — when every other argument before it relied on a fixed schema where keys and types were known in advance?"*

## 5. Key-value dictionaries — field tables and self-describing tags

Every argument we encoded so far was **strictly positional**: the method's schema dictated its type and position ahead of time (*"argument 1 is a 2-byte short, argument 2 is a shortstr, arguments 3–7 are bits"*).

- **why the `arguments` parameter breaks that fixed model:**
  - `queue.declare` has 7 fixed positional parameters, and then an 8th parameter: `arguments`
  - the protocol designers could not predict every future plugin or broker feature (dead-lettering, TTLs, max-length, queue priorities)
  - so while arguments 1–7 are fixed positional values, **argument 8 is a dynamic key-value dictionary**
- **the solution — self-describing pairs wrapped in a length prefix:** this data type is called a **field table** (`table`)
  - **1. Outer boundary:** a 4-byte total byte length prefix ($L$) so the receiver knows exactly how many bytes this single parameter consumes
  - **2. Inside the table:** consecutive key-value pairs:
    - **key:** encoded as a `shortstr` (1-byte length prefix + UTF-8 string)
    - **type tag:** a **1-byte ASCII character** explicitly announcing what data type follows (e.g. `'I'` = 32-bit int, `'S'` = string, `'t'` = boolean)
    - **value:** encoded strictly according to the rules of that announced tag
- **the wire structure of a single pair:**
  ```
  [shortstr key] [1-octet type tag] [value bytes]
  ```
- **the wire structure of the whole table:**
  ```
  [4 octets total byte length L] [pair 1] [pair 2] ... [pair N]
  ```

- **Example — encoding `queue.declare`'s `arguments` parameter with `{"priority": 5}`:**
  - key: `"priority"` (8 characters) $\rightarrow$ `shortstr`: `08 70 72 69 6F 72 69 74 79` (9 bytes)
  - type tag: `'I'` (signed 32-bit integer, ASCII `0x49`) (1 byte)
  - value: `5` as a 4-byte big-endian `long`: `00 00 00 05` (4 bytes)
  - pair size: $9 + 1 + 4 = 14$ bytes (`0x0000000E`)
  ```
  00 00 00 0E 08 70 72 69 6F 72 69 74 79 49 00 00 00 05
  └──length─┘ └──────key: priority──────┘ └┘ └──val: 5──┘
  (14 bytes)                              tag
                                         ('I')
  ```
  - the receiver reads 4 bytes of total table length (`14`), enters a loop, reads the key `"priority"`, reads the tag `'I'`, immediately knows to read exactly 4 bytes of integer, and terminates cleanly when all 14 bytes are consumed

- **A key rule of AMQP field tables:**
  - **A key is ALWAYS a string (`shortstr`).** Just like JSON keys, keys cannot be raw integers or booleans.
  - **A value can be ANY supported type** (int, bool, string, timestamp, nested map, etc.), signaled by its 1-byte type tag.

- **The type tags (1-byte ASCII Chars) table (how values are distinguished inside a table):**
  - `'t'` (`0x74` / dec 116, 1 byte): boolean (`0` = false, anything else true)
  - `'b'` (`0x62` / dec 98, 1 byte): signed 8-bit integer
  - `'B'` (`0x42` / dec 66, 1 byte): unsigned 8-bit integer
  - `'s'` (`0x73` / dec 115, 2 bytes): signed 16-bit integer *(RabbitMQ convention: `s` = int16)*
  - `'u'` (`0x75` / dec 117, 2 bytes): unsigned 16-bit integer
  - `'I'` (`0x49` / dec 73, 4 bytes): signed 32-bit integer
  - `'i'` (`0x69` / dec 105, 4 bytes): unsigned 32-bit integer
  - `'l'` (`0x6C` / dec 108, 8 bytes): signed 64-bit integer
  - `'f'` (`0x66` / dec 102, 4 bytes): IEEE-754 single-precision float
  - `'d'` (`0x64` / dec 100, 8 bytes): IEEE-754 double-precision float
  - `'D'` (`0x44` / dec 68, 5 bytes): decimal — 1-octet scale (number of decimal places) + 4-byte signed integer value
  - `'S'` (`0x53` / dec 83, 4-byte length + bytes): `longstr` string
  - `'A'` (`0x41` / dec 65, 4-byte length + values): array of tagged values (`[tag][value][tag][value]...`)
  - `'T'` (`0x54` / dec 84, 8 bytes): timestamp (64-bit POSIX seconds)
  - `'F'` (`0x46` / dec 70, 4-byte length + pairs): nested field table (allowing maps inside maps)
  - `'V'` (`0x56` / dec 86, 0 bytes): void / null (no value octets follow)
  - `'x'` (`0x78` / dec 120, 4-byte length + bytes): byte array — raw binary, unlike `'S'` which is meant for text

- **Example — putting it together: a single dictionary containing three different value types at once:**
  - say a queue is configured with `{"count": 42, "urgent": true, "env": "prod"}`:
    - **Pair 1 (`"count": 42`):** key `"count"` (6B) + tag `'I'` (1B) + int `42` (4B) = 11 bytes
    - **Pair 2 (`"urgent": true`):** key `"urgent"` (7B) + tag `'t'` (1B) + bool `01` (1B) = 9 bytes
    - **Pair 3 (`"env": "prod"`):** key `"env"` (4B) + tag `'S'` (1B) + `longstr` `"prod"` (4B len + 4B text = 8B) = 13 bytes
    - **Total table payload length:** $11 + 9 + 13 = 33$ bytes (`0x00000021`)
  ```
  00 00 00 21 | 05 63 6F 75 6E 74 49 00 00 00 2A | 06 75 72 67 65 6E 74 74 01 | 03 65 6E 76 53 00 00 00 04 70 72 6F 64
  └─table len─┘ └──────────pair 1: count=42──────┘ └────pair 2: urgent=true───┘ └──────pair 3: env="prod"─────────────┘
   (33 bytes)      key(6B) + tag(1B) + val(4B)       key(7B) + tag(1B) + val(1B)    key(4B) + tag(1B) + val(8B)
                    = 11 bytes                        = 9 bytes                      = 13 bytes
  ```
  - **how the receiver knows the dictionary has ended:**
    - receiver decrements remaining bytes: $33 \rightarrow 22 \rightarrow 13 \rightarrow 0$
    - when exactly 33 bytes have been parsed, the dictionary loop exits immediately — no special closing delimiter needed!

Every primitive data type — numbers, bit flags, short strings, long strings, and dynamic maps — is now completely defined and unambiguous down to the bit.

The receiver can now unpack any payload. But an urgent question remains: before unpacking the arguments, which specific operation is this payload actually trying to execute?

> *"How does the sender signal whether this frame is a 'queue.declare', an 'exchange.bind', or a 'basic.publish' — before its arguments are parsed?"*

---

## Sources
- [AMQP 0-9-1 Specification (OASIS / AMQP Working Group 2008)](https://www.amqp.org/spec/0.9.1) — accessed: 2026-12-24 · owns wire specification, method definitions, and frame layouts.
- [John O'Hara (2007), 'Toward a Commodity Enterprise Middleware', ACM Queue](https://queue.acm.org/detail.cfm?id=1242750) — accessed: 2026-12-24 · owns original broker architectural intent and enterprise messaging deconstruction at JPMorgan Chase.
- AMQP Working Group (2008), AMQP 0-9-1 Specification, Section 4.2.5 (Types and Encodings) & RabbitMQ Errata #3.

**Verification note:** Spliced directly from verified source file `amqp.md` and grounded against John O'Hara's foundational middleware research and the official AMQP 0-9-1 / RabbitMQ specification standards.
