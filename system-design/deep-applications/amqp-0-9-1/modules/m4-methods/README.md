# M4 · How Do You Signal Which Specific Operation You Want to Execute?

> **Module question:** How do peers address commands using classIds, methodIds, and synchronous RPC vs asynchronous rules?
> **Domain spine:** E-commerce checkout publisher (`OrderSvc`) $\rightarrow$ AMQP Broker $\rightarrow$ Subscriber worker pools (Email, Inventory, Fraud).

---
## Table of contents

- [1. The vocabulary is finite — discovering the command set](#1-the-vocabulary-is-finite--discovering-the-command-set)
- [2. Two-level numeric addressing — classId and methodId](#2-two-level-numeric-addressing--classid-and-methodid)
- [3. Synchronous RPCs vs. Asynchronous streaming, and content-bearing methods](#3-synchronous-rpcs-vs-asynchronous-streaming-and-content-bearing-methods)

---



We know how to encode every single data type inside the payload — integers, bits, strings, and dictionaries. \
In [M2](../m2-framing/README.md), our toy examples wrote literal strings like `"queue.declare"` or `"basic.publish"` inside the payload to stand in for the operation. \
The first question in actually executing operations:

> *"Sending string function names like 'queue.declare' wastes 13 bytes on every single frame, requires string parsing across different programming languages, and is slow. How does the sender identify the exact command — cheaply, unambiguously, and in a fixed number of bytes — before its arguments begin?"*

## 1. The vocabulary is finite — discovering the command set

Before we can number or index commands, we must observe an essential fact: **the set of operations in AMQP is not arbitrary or infinite.**

- in a generic RPC system (like gRPC or REST), users invent infinite function names (`calculateTaxes`, `processImage`, `updateUserProfile`)
- but a message broker is **infrastructure**, not application business logic:
  - clients only ever need to do a small, finite set of structural operations:
    1. Manage the physical socket (**Connection**: start, tune, open, close)
       - **tune (`channel_max`):** *"how many parallel tasks can we talk about at once?"* — caps active channels so the client doesn't OOM the broker
       - **tune (`frame_max`):** *"how loud / big can a single turn of speech be?"* — caps single frame byte size (e.g. 128 KB) so internal socket buffers never overflow
       - **tune (`heartbeat`):** *"if neither of us speaks for 60 seconds, do we assume the call dropped?"* — agrees on liveness check interval to close silent dead sockets cleanly
    2. Manage virtual multiplexed streams (**Channel**: open, close)
    3. Configure routing tables (**Exchange**: declare, delete, bind (*binds exchange to another exchange for chained routing*) )
    4. Configure message buffers (**Queue**: declare, bind (*binds queue to an exchange so it receives matching messages*), unbind, purge(empty a queue), delete (delete a queue))
    5. Move and settle messages (**Basic**: publish(producer to broker), consume, deliver(broker to consumer), ack, nack(*i failed to process this*), recover(*redeliver what I hold*), get(*pull one message*), cancel, qos(*Stop overwhelming me with load*))
    6. Learn whether a publish was durably accepted (**Confirm**: select)
- because this vocabulary is fixed and known to both the client SDK and the broker ahead of time, we do not need to transmit arbitrary text names over the wire

> *"Since both sides already know the complete universe of commands in advance, why send strings at all? Can we assign them numbers — and if so, how should those numbers be structured?"*

## 2. Two-level numeric addressing — classId and methodId

The immediate instinct: assign every command a simple flat integer ID (`1` = declare queue, `2` = bind exchange, `3` = publish, ...).

- **why a flat list gets messy:**
  - AMQP has dozens of operations grouped around distinct architectural domains: connection management, channels, exchanges, queues, basic message transfer, confirmations
  - flattening them into one giant 1–100 enum loses domain boundaries and makes error handling and permission scopes messy (e.g. "close all queue operations" vs "close the whole connection")
- **the solution — two-level hierarchical indexing:**
  - **Level 1 — `classId` (2 bytes, `short`):** identifies the domain entity being addressed (e.g. `Connection`, `Channel`, `Exchange`, `Queue`, `Basic`)
  - **Level 2 — `methodId` (2 bytes, `short`):** identifies the specific action on that entity (e.g. `declare`, `bind`, `publish`, `consume`, `ack`)
- **the wire layout of every Method frame payload:**
  - a method payload begins with exactly 4 bytes of numeric routing:
  ```
  [2 octets: classId] [2 octets: methodId] [arguments...]
  ```
- **Example — comparing the string toy vs the real 4-byte identifier:**
  - In our [M2 §3](../m2-framing/README.md#3-running-turns-in-parallel--add-a-channel-number) toy example, we wrote the ASCII string `"queue.declare"` (13 bytes):
    `71 75 65 75 65 2E 64 65 63 6C 61 72 65` (13 bytes)
  - In real AMQP 0-9-1:
    - `Queue` class = **50** (`0x0032`)
    - `declare` method = **10** (`0x000A`)
    - On the wire, the operation is just **4 bytes**:
    ```
    00 32 00 0A
    └─┘   └─┘
     │     methodId = 10 (declare)
    classId = 50 (Queue)
    ```
  - The receiver reads the first 4 bytes of the payload:
    1. Sees `classId = 50, methodId = 10`.
    2. Instantly looks up its hardcoded jump table: *"This is `queue.declare`! Its argument schema is: ticket (short), queue (shortstr), passive (bit), durable (bit)..."*
    3. Proceeds to parse the arguments that follow using the exact schema rules we derived in [M3](../m3-encoding/README.md).

- **The Core Classes & their methodId numbers:**
  - **Class 10 (`Connection`):** `start=10`, `start-ok=11`, `secure=20`, `secure-ok=21`, `tune=30`, `tune-ok=31`, `open=40`, `open-ok=41`, `close=50`, `close-ok=51`, `blocked=60`†, `unblocked=61`†
  - **Class 20 (`Channel`):** `open=10`, `open-ok=11`, `flow=20`, `flow-ok=21`, `close=40`, `close-ok=41`
  - **Class 40 (`Exchange`):** `declare=10`, `declare-ok=11`, `delete=20`, `delete-ok=21`, `bind=30`†, `bind-ok=31`†, `unbind=40`†, `unbind-ok=51`†
  - **Class 50 (`Queue`):** `declare=10`, `declare-ok=11`, `bind=20`, `bind-ok=21`, `purge=30`, `purge-ok=31`, `delete=40`, `delete-ok=41`, `unbind=50`, `unbind-ok=51`
  - **Class 60 (`Basic`):** `qos=10`, `qos-ok=11`, `consume=20`, `consume-ok=21`, `cancel=30`, `cancel-ok=31`, `publish=40`, `return=50`, `deliver=60`, `get=70`, `get-ok=71`, `get-empty=72`, `ack=80`, `reject=90`, `recover=110`, `recover-ok=111`, `nack=120`†
  - **Class 85 (`Confirm`)†:** `select=10`, `select-ok=11`
  - † = RabbitMQ extension, not part of the AMQP 0-9-1 specification (`exchange.bind`/`unbind`, `basic.nack`, the whole `Confirm` class, `connection.blocked`/`unblocked`)

- **Putting it all together — constructing a complete real-world wire frame:** 

  Now we combine every single concept derived across **[M2](../m2-framing/README.md)** (frame boundaries, type, channel, length, frame-end), **[M3](../m3-encoding/README.md)** (data types, bit-packing, strings, dictionaries), and **[§2](#2-two-level-numeric-addressing--classid-and-methodid)** (classId and methodId) into **one complete, living wire frame**.

  Say a developer on the checkout team (writing `OrderSvc`) writes this line of Python code:

  ```python
  channel.queue_declare(queue="email_tasks", durable=True, arguments={"priority": 5})
  ```

  Here is how the AMQP client SDK physically compiles that call into wire bytes from scratch:

  - **Step 1: The Method's Fixed Argument Schema**
    From the AMQP specification, the arguments for `Queue.declare` (Class 50, Method 10) are strictly defined in this order:
    1. `ticket`: **short** (reserved, always 0) $\rightarrow$ `00 00` (2 bytes)
    2. `queue`: **shortstr** (`"email_tasks"`) $\rightarrow$ `0B 65 6D 61 69 6C 5F 74 61 73 6B 73` (12 bytes)
    3. `passive`: **bit** (`0`)
    4. `durable`: **bit** (`1`)
    5. `exclusive`: **bit** (`0`)
    6. `auto_delete`: **bit** (`0`)
    7. `nowait`: **bit** (`0`)
      - Bits 3–7 are contiguous; they pack into **1 single octet** (LSB-first): `00000010` = `0x02` (1 byte)
    8. `arguments`: **table** (`{"priority": 5}`)
      - key `"priority"` (8 chars) $\rightarrow$ `shortstr`: `08 70 72 69 6F 72 69 74 79` (9 bytes)
      - tag `'I'` $\rightarrow$ `0x49` (1 byte)
      - value `5` $\rightarrow$ `long`: `00 00 00 05` (4 bytes)
      - table length prefix: $9 + 1 + 4 = 14$ bytes (`0x0000000E`) (4 bytes)
      - total table parameter bytes: $4 + 14 = 18$ bytes

  - **Step 2: Assemble the Payload** \
  The payload begins with the 4-byte operation identifier (`classId` + `methodId`), followed by the encoded arguments:
    - `classId`: `50` (`0x0032`)
    - `methodId`: `10` (`0x000A`)
    - `arguments`: ticket (2B) + queue (12B) + bits (1B) + table (18B) = 33 bytes
    - **Total Payload Size:** $4 + 33 = \mathbf{37\text{ bytes}}$ (`0x00000025`).

  - **Step 3: Wrap Inside the [M2](../m2-framing/README.md) Frame Header and Trailer**
    - **Frame Type:** `1` (Method frame) $\rightarrow$ `0x01` (1 byte)
    - **Channel Number:** `1` $\rightarrow$ `0x0001` (2 bytes)
    - **Payload Size:** `37` $\rightarrow$ `0x00000025` (4 bytes)
    - **Payload Bytes:** The 37 bytes from Step 2
    - **Frame-End:** `0xCE` (1 byte)
    - **Total Wire Frame Size:** $1 + 2 + 4 + 37 + 1 = \mathbf{45\text{ bytes}}$.

  - **The Complete 45-Byte Wire Frame on the Socket:**

    ```
    Line 1 (Header + Method + Ticket + Queue):
    01 | 00 01 | 00 00 00 25 | 00 32 | 00 0A | 00 00 | 0B 65 6D 61 69 6C 5F 74 61 73 6B 73
    └┘   └───┘   └─────────┘   └───┘   └───┘   └───┘   └──────────────────────────────────┘
    (1)   (2)        (3)        (4)     (5)     (6)                    (7)

    Line 2 (Flags + Arguments Table + Trailer):
    02 | 00 00 00 0E 08 70 72 69 6F 72 69 74 79 49 00 00 00 05 | CE
    └┘   └──────────────────────────────────────────────────────┘   └┘
    (8)                             (9)                            (10)
    ```

    | # | Field Name | Width | Wire Bytes | Value / Meaning |
    |---|---|---|---|---|
    | **(1)** | `frameType` | 1 byte | `01` | Type 1 = Method Frame (from [M2 §2](../m2-framing/README.md#2-naming-the-kind-of-turn--add-a-type-field)) |
    | **(2)** | `channelNumber` | 2 bytes | `00 01` | Channel 1 (from [M2 §3](../m2-framing/README.md#3-running-turns-in-parallel--add-a-channel-number)) |
    | **(3)** | `payloadSize` | 4 bytes | `00 00 00 25` | Payload length = 37 bytes (from [M2 §1](../m2-framing/README.md#1-the-immediate-instinct--put-a-length-at-the-front)) |
    | **(4)** | `classId` | 2 bytes | `00 32` | Class 50 = Queue (from [§2](#2-two-level-numeric-addressing--classid-and-methodid)) |
    | **(5)** | `methodId` | 2 bytes | `00 0A` | Method 10 = declare (from [§2](#2-two-level-numeric-addressing--classid-and-methodid)) |
    | **(6)** | `ticket` | 2 bytes | `00 00` | Reserved ticket = 0 (from [M3 §1](../m3-encoding/README.md#1-the-simplest-value--a-whole-number-and-the-byte-order-problem)) |
    | **(7)** | `queue` | 12 bytes | `0B 65 6D 61 69 6C 5F 74 61 73 6B 73` | shortstr: len 11 + `"email_tasks"` (from [M3 §4](../m3-encoding/README.md#4-variable-length-text--shortstr-and-longstr)) |
    | **(8)** | `bits` | 1 byte | `02` | `00000010` = durable=1, others=0 (from [M3 §2](../m3-encoding/README.md#2-packing-several-flags-into-one-octet)) |
    | **(9)** | `arguments` | 18 bytes | `00 00 00 0E 08 70...` | table: len 14 + `"priority"` + tag `'I'` + `5` (from [M3 §5](../m3-encoding/README.md#5-key-value-dictionaries--field-tables-and-self-describing-tags)) |
    | **(10)**| `frame-end` | 1 byte | `CE` | Sentinel byte = `0xCE` (from [M2 §4](../m2-framing/README.md#4-catching-drift--add-a-frame-end-marker)) |

  - **Checking against the negotiated `frame_max` (Why this needs only 1 frame):**
    - the total wire size of this command is **45 bytes** (payload is 37 bytes)
    - the negotiated real-world frame size limit (`frame_max`) agreed during `connection.tune` is **128 KB (131,072 bytes)**
    - because $45 \text{ bytes} \ll 131,072 \text{ bytes}$, the entire method call easily fits inside a single frame — there is zero need for splitting or multi-frame chunking; the sender writes this single 45-byte unit onto the socket and moves on
  - **How the Broker's Engine Parses This in Real Time:**
    1. **Reads 7 bytes (Header):**
      - Byte 1 = `01` $\rightarrow$ *"This is a Method frame."*
      - Bytes 2–3 = `00 01` $\rightarrow$ *"Route this to Channel 1's state machine."*
      - Bytes 4–7 = `00 00 00 25` $\rightarrow$ *"Read exactly 37 bytes of payload."*
    2. **Reads 37 bytes (Payload):**
      - Bytes 8–9 = `00 32` $\rightarrow$ *"Class 50 (Queue)."*
      - Bytes 10–11 = `00 0A` $\rightarrow$ *"Method 10 (declare). Load queue.declare argument schema!"*
      - Bytes 12–13 $\rightarrow$ ticket = `0`.
      - Bytes 14–25 $\rightarrow$ reads `0B`, takes 11 chars $\rightarrow$ `queue_name = "email_tasks"`.
      - Byte 26 = `0x02` $\rightarrow$ checks bit 1: `durable = true`.
      - Bytes 27–44 $\rightarrow$ reads 4-byte len (`14`), consumes table pairs $\rightarrow$ `{"priority": 5}`.
    3. **Reads 1 byte (Trailer):**
      - Byte 45 = `CE` $\rightarrow$ `0xCE` matches! Frame is verified intact, zero desync.
    4. **Execution:**
      - The broker creates the durable queue `"email_tasks"` with priority 5 on disk, and sends back `queue.declare-ok`!

We can now identify any command with 4 bytes (`classId` + `methodId`) and encode its arguments completely. But commands in messaging systems are not all identical: some are synchronous RPCs that require an immediate confirmation (*"did the queue declare succeed?"*), while others are fire-and-forget streaming events (*"here is a published message, do not block me"*). Furthermore, some commands carry an attached payload body, while others are pure metadata.

> *"How does the protocol distinguish between synchronous commands that require an immediate '-ok' response vs asynchronous streaming commands — and how does it signal which methods are accompanied by message content?"*

## 3. Synchronous RPCs vs. Asynchronous streaming, and content-bearing methods

Now that we can address any operation with `classId` + `methodId`, a critical operational problem emerges: **methods cannot all be handled with the same network loop.**

- **Problem 1: Synchronous RPCs vs Asynchronous Events**
  - **Synchronous RPCs (`-ok` methods):**
    - when a client sends `queue.declare` (50, 10), it **must block and wait** for the broker's verdict before doing anything else
    - if the queue creation succeeds, the broker replies on the same channel with `queue.declare-ok` (50, 11)
    - if the declaration fails (e.g. invalid arguments), the broker sends `channel.close` or `connection.close` with an error code
    - **convention:** synchronous success replies are systematically assigned **`request_methodId + 1`** (`declare=10 → declare-ok=11`, `bind=20 → bind-ok=21`, `open=10 → open-ok=11`, `tune=30 → tune-ok=31`)
  - **Asynchronous Fire-and-Forget Streaming:**
    - when a client sends `basic.publish` (60, 40), or a worker replies with `basic.ack` (60, 80), stopping to wait for a synchronous reply per message would destroy publishing throughput (reducing it to network ping round-trip times!)
    - so `basic.publish`, `basic.deliver`, `basic.ack`, `basic.nack`, and `basic.reject` **have no `-ok` reply frames**
    - they are streamed pipelined onto the socket without blocking
    - *(durability confirmation is handled asynchronously via Publisher Confirms on Class 85, never by synchronous RPC)*

- **Problem 2: Which methods carry a payload body?**
  - Most methods are pure metadata (e.g. `queue.declare` only needs its arguments, then stops)
  - But four specific methods represent **moving an actual message body across the wire**:
    1. `basic.publish` (Producer $\rightarrow$ Broker: publishing a message)
    2. `basic.deliver` (Broker $\rightarrow$ Consumer: pushing a message to a worker)
    3. `basic.return` (Broker $\rightarrow$ Producer: unroutable message bounced back under `mandatory=true`)
    4. `basic.get-ok` (Broker $\rightarrow$ Consumer: reply to a synchronous pull request)
  - **The 3-frame sequence rule:**
    - the protocol spec hardcodes that whenever one of these 4 methods appears, **the Method frame MUST be immediately followed by a Content Header frame (Type 2), which is then followed by one or more Content Body frames (Type 3)**
    - for all other methods, the Method frame is standalone and complete on its own

Every command's wire ID, argument schema, synchronous/asynchronous nature, and content-carrying expectations are now completely defined.

We have the entire protocol language down to the bit. But right now, we are sitting in front of a raw, closed TCP socket. Both machines know how to talk, but nobody has spoken a word yet.

> *"How do two peers open this conversation from a dead start — what is the exact handshake that verifies the protocol version, authenticates credentials, and agrees on tuning limits before any queues or messages can even be mentioned?"*

---

## Sources
- [AMQP 0-9-1 Specification (OASIS / AMQP Working Group 2008)](https://www.amqp.org/spec/0.9.1) — accessed: 2026-12-24 · owns wire specification, method definitions, and frame layouts.
- [John O'Hara (2007), 'Toward a Commodity Enterprise Middleware', ACM Queue](https://queue.acm.org/detail.cfm?id=1242750) — accessed: 2026-12-24 · owns original broker architectural intent and enterprise messaging deconstruction at JPMorgan Chase.
- AMQP Working Group (2008), AMQP 0-9-1 Specification, Section 1.5 (Method Classes and Methods) & RabbitMQ Framing Module.

**Verification note:** Spliced directly from verified source file `amqp.md` and grounded against John O'Hara's foundational middleware research and the official AMQP 0-9-1 / RabbitMQ specification standards.
