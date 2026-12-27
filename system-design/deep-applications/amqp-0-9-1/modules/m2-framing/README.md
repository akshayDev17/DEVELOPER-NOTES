# M2 · How Does One Turn Begin and End on a Raw TCP Socket?

> **Module question:** How do peers establish message boundaries and multiplex streams over raw TCP?
> **Domain spine:** E-commerce checkout publisher (`OrderSvc`) $\rightarrow$ AMQP Broker $\rightarrow$ Subscriber worker pools (Email, Inventory, Fraud).

---
## Table of contents

- [1. The immediate instinct — put a length at the front](#1-the-immediate-instinct--put-a-length-at-the-front)
- [2. Naming the kind of turn — add a type field](#2-naming-the-kind-of-turn--add-a-type-field)
- [3. Running turns in parallel — add a channel number](#3-running-turns-in-parallel--add-a-channel-number)
- [4. Catching drift — add a frame-end marker](#4-catching-drift--add-a-frame-end-marker)

---



We know what must travel between Publisher, Broker, and Consumer — the Architecture told us that. \
Each side speaks in **turns**: the Publisher's turn to say "declare queue", the Broker's turn to say "queue.declare-ok", the Consumer's turn to send "ack", the Broker's turn to push a delivery. \
The first question in actually building it:

> *"All of these turns travel over raw TCP — and TCP gives you nothing but a byte stream. How does either side know where one turn ends and the next begins?"*

## 1. The immediate instinct — put a length at the front

The moment you do this, you have invented a named structure: a **frame**.

- the sender writes how many bytes follow; the receiver reads that number and takes exactly that many bytes — that is one complete turn, delivered as a self-describing unit
- **`[length][payload]` is the embryonic frame**
- the length field is **fixed at 4 bytes** (u32, big-endian, 1 byte = 8 bits)
  - fixed width means the receiver always reads exactly 4 bytes first — no ambiguity about where the length ends
  - if the length were variable width, you'd need a "length of the length" — infinite regress; fixed width breaks that loop
- *Example* — two frames in a row on the wire:
  - Frame 1, payload `hello` (5 bytes):
    ```
    00 00 00 05 68 65 6c 6c 6f
    └─length─┘ └───hello────┘
    ```
  - Frame 2, payload `ack` (3 bytes): sender writes `00 00 00 03 61 63 6b`
  - byte stream: `00 00 00 05 68 65 6c 6c 6f 00 00 00 03 61 63 6b`
  - receiver reads 4 → `5` → takes 5 bytes → one frame done → reads 4 → `3` → takes 3 → second frame done
  - no ambiguity — the frame boundary is in the frame itself

The receiver has a complete frame — but the payload is just raw bytes.

> *"Is it a structured command ('declare queue', 'ack', 'publish'...)? Or a chunk of a business payload (part of a large message being streamed)? Or a pulse ('heartbeat')? These are fundamentally different shapes — how does the receiver know which parser to run?"*

## 2. Naming the kind of turn — add a type field

One byte prepended that names the kind of turn — the receiver reads it first, picks the right parser, then reads the rest.

- **the frame grows: `[type][length][payload]`**
- the type field is **1 byte (u8)** — a design bet: 256 possible turn types, the protocol currently uses 4 of them; if tomorrow 20-bit types were needed, the protocol version would change, not the frame mid-stream — both sides are locked to this convention once they connect
- **Example — same two frames, now with a type field:**
  - Frame 1 is a method call (type `1`), payload `hello` (5 bytes):
    ```
    01 00 00 00 05 68 65 6c 6c 6f
    └┘ └───────┘ └─────────────┘
     │    length      hello
    type
    ```
  - Frame 2 is a heartbeat (type `8`), empty payload (0 bytes): `08 00 00 00 00`
  - byte stream: `01 00 00 00 05 68 65 6c 6c 6f 08 00 00 00 00`
  - receiver reads 1 → `1` → "method call, I know its parser" → reads 4 → `5` → takes 5 bytes → frame done
  - receiver reads 1 → `8` → "heartbeat, nothing to parse" → reads 4 → `0` → takes 0 bytes → frame done
  - one byte, all ambiguity gone — the frame now carries both its own boundary and its own kind
- **So which types must exist, and why?** — derived directly from what the Architecture said must travel:
  - **type `1` — method** (`0x01`): protocol commands between peers — "declare this queue", "bind this exchange", "I want to consume", "ack this delivery"; structured operations with named fields; the core vocabulary of the protocol
  - **type `2` — content header** (`0x02`): when a Publisher sends a business message, its metadata travels in its own frame — how big is the payload in total? what content type? what priority? TTL?; the receiver needs this *before* any payload bytes arrive so it knows how much to expect
  - **type `3` — content body** (`0x03`): the raw bytes of the business message payload; a large payload cannot fit in a single frame — frame size is capped (negotiated at connection time, typically 128 KB); so the payload is chopped into chunks, each sent as a separate type `3` frame, and the receiver accumulates them until it has received exactly as many bytes as the content header declared

    Example — `OrderSvc` publishing an `OrderPlaced` event with a 350 KB invoice PDF attached, with a frame cap of 128 KB:
    - content header frame (type `2`): declares total payload size = 358,400 bytes
    - `frame_max` counts the *whole* frame, including the 7-byte header and the 1-byte frame-end — so each body frame carries at most 131,072 − 8 = **131,064** payload bytes
    - content body frame 1 (type `3`): bytes 0 – 131,063 (131,064 bytes)
    - content body frame 2 (type `3`): bytes 131,064 – 262,127 (131,064 bytes)
    - content body frame 3 (type `3`): bytes 262,128 – 358,399 (remaining 96,272 bytes, ~94 KB)
    - receiver accumulates all 3 chunks; once it has received exactly 358,400 bytes it knows the full payload is complete — the content header told it the finish line
  - **type `8` — heartbeat** (`0x08`): either side can go silent on a TCP connection (firewall idle timeout, kernel freeze) without the connection being visibly dropped; **heartbeat is a no-op ping — empty payload**, just proof of life; the receiver notes the peer is alive and does nothing else
  - these 4 cover everything: **commands** (method), **message metadata** (content header), **message body chunks** (content body), **liveness** (heartbeat) — no other kind of turn exists in AMQP 0-9-1
  - *(note: the PDF spec writes the heartbeat type as `4`, the XML spec and all implementations use `8` — this is a known erratum; use `8`)*

Everything so far — "declare queue", "publish", "ack", "heartbeat" — is going over the same single stream of bytes between Publisher and Broker; this single stream is what we'll call a **channel**, and right now there is only one. What if the Publisher wants to declare a queue AND publish a message at the same time, without waiting for one to finish?

- **why parallel, not sequential:**
  - `declare queue` needs a round trip — send it, wait for `queue.declare-ok`
  - if every operation waits for the previous one's round trip, latency stacks up
  - a real process isn't doing one task — it has independent concerns running at once
    - e.g. one part publishing orders continuously
    - another part occasionally declaring queues for new customers
    - neither depends on the other finishing first
  - **head-of-line blocking:** force them onto one channel, one at a time → a slow `declare queue` round trip stalls unrelated publishes behind it
  - **connection cost:** opening a new TCP + AMQP handshake per concern is expensive — reuse one connection, let concerns run independently inside it
- both tasks send frames onto the same channel — the frames from task A and task B arrive as one continuous sequence of bytes; the receiver cannot tell where task A's frames end and task B's begin — this is **interleaving**
- **why interleaving breaks things:** some turns are not a single frame — a "publish" is three frames in sequence (method → content header → body chunks); if another task's frame lands in the middle of those three, the Broker was expecting a content header but got something else entirely — the sequence is corrupted
- **the root cause:** frames carry no ownership tag — no indicator of which task they belong to — so the receiver has no way to separate them

> *"If we allow multiple channels on one TCP connection, carrying turns in parallel — how does the receiver know which channel a given frame belongs to?"*

## 3. Running turns in parallel — add a channel number

Picture it concretely first — one TCP connection per client, multiple channels inside it:

- Publisher ↔ Broker:
  ```
  Publisher Process                    Broker Process
        │                                    │
        │◄──────── one TCP connection ───────►│
        │                                    │
        │  channel 0 (connection-level)      │
        │  channel 1 (queue declare)         │
        │  channel 2 (basic.publish)         │
        │  channel 3 (another publish)       │
        │  ...all multiplexed on that        │
        │  one TCP socket                    │
  ```
- Consumer ↔ Broker (a separate TCP connection, same idea):
  ```
  Consumer Process                     Broker Process
        │                                    │
        │◄──────── one TCP connection ───────►│
        │                                    │
        │  channel 0 (connection-level)      │
        │  channel 1 (basic.consume)         │
        │  channel 2 (another consume)       │
  ```
- the Broker holds **one TCP connection per client**, not one per channel — channels are virtual lanes painted on top of that one pipe

**Add a channel number to the frame.** A 2-byte integer that tags which logical stream this frame belongs to — the receiver reads it right after the type and routes the frame to the right handler.

- **the frame grows: `[type][channel][length][payload]`**
- channel `0` is reserved for the connection itself — connection setup, teardown, heartbeats; every other number (`1`, `2`, `3`, ...) is an independent logical stream multiplexed over the same TCP socket
- 2 bytes = up to 65,535 channels on one connection; both sides negotiate the actual maximum at connection time
- **Example — three simultaneous streams on one TCP connection:**
  - Publisher declares a queue on channel `1`:
    ```
    01 00 01 00 00 00 0D 71 75 65 75 65 2e 64 65 63 6c 61 72 65
    └┘ └─┘ └───────┘ └─────────────────────────────────────┘
     │  │     length              queue.declare
     │ channel
    type
    ```
  - Publisher publishes a message on channel `2`:
    ```
    01 00 02 00 00 00 0D 62 61 73 69 63 2e 70 75 62 6c 69 73 68
    └┘ └─┘ └───────┘ └─────────────────────────────────────┘
     │  │     length              basic.publish
     │ channel
    type
    ```
  - Broker sends a heartbeat (whole connection, channel `0`): type=`08`, channel=`00 00`, length=`00 00 00 00`
  - all three are interleaved on the same byte stream — the receiver reads the channel number and dispatches: channel `1` goes to its queue-declare handler, channel `2` goes to its publish handler, channel `0` heartbeat is noted and discarded
  - neither stream blocks the other — they share the TCP connection without stepping on each other

> *"The receiver knows the type, the channel, and the length — but how does it know the bytes it assembled are correct and that it didn't drift out of sync due to a bug or corruption?"*

## 4. Catching drift — add a frame-end marker

A fixed sentinel byte — `0xCE` — appended right after the payload; after reading exactly `length` payload bytes, the receiver checks that the very next byte is `0xCE`.

- **the frame grows one final time: `[type][channel][length][payload][frame-end]`**
- **why this specific check matters:** if a bug or corruption flips a bit in the length field, the receiver reads the wrong number of payload bytes and silently starts parsing the next frame's header from the wrong offset — every frame after that is garbage, and nothing in the stream says so
- the frame-end byte catches this **immediately**, at most one frame late — not after it has cascaded through the rest of the connection
- this is not a replacement for length-based framing — it is a cheap, late-stage sanity check that catches drift as close to the point of failure as possible
- **Example — a correct frame:**
  ```
  01 00 01 00 00 00 05 68 65 6c 6c 6f CE
  └┘ └─┘ └───────┘ └─────────────┘ └┘
   │  │     length      hello      │
   │ channel                  frame-end
  type
  ```
  - receiver reads type, channel, length (`5`), takes exactly 5 payload bytes (`hello`), then reads the next byte — it is `CE` — match, frame accepted, move on to the next frame
- **Example — a miscounted frame, caught:**
  ```
  01 00 01 00 00 00 06 68 65 6c 6c 6f CE 01 00 02 ...
  └┘ └─┘ └───────┘ └───────────────┘
   │  │     length   (says 6 — wrong — swallows the real frame-end as "payload")
   │ channel
  type
  ```
  - the length field reads `6` instead of `5` — a flipped bit or an off-by-one bug — and the receiver takes 6 bytes as payload: `68 65 6c 6c 6f CE`; the real frame-end byte gets eaten as if it were data
  - receiver then checks the *next* byte for frame-end — but that byte is `01`, the start of the next frame's type field, not `0xCE`
  - mismatch → the receiver knows it has drifted out of sync, and can stop and close the connection instead of silently misparsing everything from here on

The frame itself is fully solved — type, channel, length, payload, frame-end. But the payload has been treated as an opaque blob the whole way through (`hello`, `queue.declare`, `basic.publish` — just strings stood in for the real thing). A real "declare queue" needs to carry a queue name, some flags, maybe arguments; a real "publish" needs an exchange name, a routing key.

> *"How does the sender write a string, a number, a flag — inside that payload — such that the receiver on a completely different machine, maybe a different language, reads back the exact same values?"*

---

## Sources
- [AMQP 0-9-1 Specification (OASIS / AMQP Working Group 2008)](https://www.amqp.org/spec/0.9.1) — accessed: 2026-12-24 · owns wire specification, method definitions, and frame layouts.
- [John O'Hara (2007), 'Toward a Commodity Enterprise Middleware', ACM Queue](https://queue.acm.org/detail.cfm?id=1242750) — accessed: 2026-12-24 · owns original broker architectural intent and enterprise messaging deconstruction at JPMorgan Chase.
- AMQP Working Group (2008), AMQP 0-9-1 Specification, Section 2.3 (Transport Framing).

**Verification note:** Spliced directly from verified source file `amqp.md` and grounded against John O'Hara's foundational middleware research and the official AMQP 0-9-1 / RabbitMQ specification standards.
