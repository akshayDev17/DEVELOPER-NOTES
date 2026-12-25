# M5 · How Do Two Peers Start a Conversation from a Dead Start?

> **Module question:** How do peers negotiate protocol versions, authenticate via SASL, tune limits, and open virtual hosts?
> **Cross-cutting threads:** Failure modes · Tradeoff ledger · AMQP 0-9-1 Spec at a glance
> **Domain spine:** E-commerce checkout publisher (`OrderSvc`) $
ightarrow$ AMQP Broker $
ightarrow$ Subscriber worker pools (Email, Inventory, Fraud).

---
## Table of contents

- [1. The very first bytes — negotiating the protocol itself (The Protocol Header)](#1-the-very-first-bytes--negotiating-the-protocol-itself-the-protocol-header)
- [2. The first frame and authentication — connection.start and start-ok](#2-the-first-frame-and-authentication--connectionstart-and-start-ok)
- [3. Negotiating operational limits — connection.tune and tune-ok](#3-negotiating-operational-limits--connectiontune-and-tune-ok)
- [4. Isolating environments and opening the connection — connection.open and open-ok](#4-isolating-environments-and-opening-the-connection--connectionopen-and-open-ok)
- [5. Activating virtual lanes — channel.open and open-ok](#5-activating-virtual-lanes--channelopen-and-open-ok)

---



In §1–§3, we derived the complete wire vocabulary: frames, data types, and method IDs. In §3.2, we even assembled a complete 40-byte `queue.declare` frame. But right now, both machines are sitting in front of a brand new, raw TCP socket on port 5672. Neither machine has spoken. No channel exists. Neither peer knows the other's identity or capabilities.

> *"Can the client immediately fire a `queue.declare` or `basic.publish` frame the moment TCP connects? Why must there be an opening handshake first?"*

## 1. The very first bytes — negotiating the protocol itself (The Protocol Header)

The immediate instinct: TCP three-way handshake finishes $\rightarrow$ client immediately sends a Type 1 Method frame (`connection.open` or `queue.declare`).

- **why this crashes immediately:**
  - the server listening on port 5672 is a general-purpose message broker (or a multi-protocol proxy)
  - it **does not know what client just connected**: is it an AMQP 0-9-1 client? an AMQP 1.0 client? an HTTP health check? an SSH scanner?
  - worse, AMQP 0-9-1 frames and AMQP 1.0 frames have **completely incompatible byte layouts** — if the server tries to parse an AMQP 1.0 frame with an AMQP 0-9-1 parser, the frame desynchronizes and crashes
  - **the chicken-and-egg trap:** you cannot send an AMQP frame to negotiate the protocol, because until the server knows the protocol, it cannot parse your frame!
- **the solution — a raw, un-framed 8-byte magic greeting:**
  - the client writes **exactly 8 bytes** directly onto the bare TCP socket — with **zero frame header and zero `0xCE` trailer**:
  ```
  +---+---+---+---+---+---+---+---+
  |'A'|'M'|'Q'|'P'| 0 | 0 | 9 | 1 |
  +---+---+---+---+---+---+---+---+
  ```
  - **Bytes 0–3:** The 4-character ASCII constant `"AMQP"` (`0x41 0x4D 0x51 0x50`)
  - **Byte 4:** Protocol ID constant = `0` (classic AMQP)
  - **Byte 5:** Major version = `0`
  - **Byte 6:** Minor version = `9`
  - **Byte 7:** Revision = `1`
- **the wire byte trace:**
  ```
  41 4D 51 50 00 00 09 01
  └────AMQP──┘ └┘ └┘ └┘ └┘
                │  │  │  revision = 1
                │  │  minor = 9
                │  major = 0
               protocolId = 0
  ```
- **how the server reacts:**
  - **if the server supports 0-9-1:** it sends nothing back yet! It simply switches its internal socket reader to the AMQP 0-9-1 frame parser we derived in §1, and prepares to speak first.
  - **if the server DOES NOT support 0-9-1:** it writes back its own 8-byte header containing the highest version it *does* support (e.g. `AMQP 0 0 8 0`), and immediately closes the TCP socket.
- **The generic 8-byte structure and its variations across AMQP specs:**
  ```
  Bytes:  0   1   2   3    4    5    6    7
          'A' 'M' 'Q' 'P' [Proto] [Maj] [Min] [Rev]
  ```
  | Protocol / Layer | Wire Bytes (Hex) | Byte Breakdown | Meaning |
  |---|---|---|---|
  | **AMQP 0-9-1 (Default / RabbitMQ)** | `41 4D 51 50 00 00 09 01` | `0, 0, 9, 1` | Classic AMQP 0-9-1 (what we are building) |
  | **AMQP 0-9 (Legacy)** | `41 4D 51 50 01 01 00 09` | `1, 1, 0, 9` | AMQP 0-9 spec |
  | **AMQP 0-8 (Historic)** | `41 4D 51 50 01 01 08 00` | `1, 1, 8, 0` | Original 2006 prototype spec |
  | **AMQP 1.0 (Core Transport)** | `41 4D 51 50 00 01 00 00` | `0, 1, 0, 0` | AMQP 1.0 (OASIS standard: Major=1, Minor=0) |
  | **AMQP 1.0 (TLS Security Layer)** | `41 4D 51 50 02 01 00 00` | `2, 1, 0, 0` | Protocol ID `2` = Client requests TLS upgrade before core 1.0 |
  | **AMQP 1.0 (SASL Security Layer)** | `41 4D 51 50 03 01 00 00` | `3, 1, 0, 0` | Protocol ID `3` = Client requests SASL auth handshake before core 1.0 |

Both machines have now agreed on the protocol version down to the byte. The server's 0-9-1 frame engine is active. But who speaks first, and how does the server verify who you are?

> *"Now that both sides speak AMQP 0-9-1, who sends the first real frame — does the client ask to log in, or does the server demand credentials?"*

## 2. The first frame and authentication — connection.start and start-ok

The immediate instinct: the client connected, so the client should speak first by sending a login frame (`"my user is Alice, my password is secret"`).

- **why the client speaking first breaks authentication:**
  - how does the client know what authentication mechanism the server even supports?
  - does this broker want a plain password (`PLAIN`)? Kerberos (`GSSAPI`)? an X.509 certificate (`EXTERNAL`)? a custom LDAP token?
  - if the client blindly blasts a plaintext password at a server that requires Kerberos or certificate auth, it leaks credentials into a rejecting socket
- **the solution — the server speaks first (`connection.start`):**
  - the client (Producer and/or Consumer) sends its 8-byte greeting and **silently waits**
  - the server emits the very first AMQP frame on the connection: a Method frame on **Channel 0** (`classId=10, methodId=10`)
  - **what the server announces in `connection.start`:**
    1. `server_properties` (table): metadata about the broker (`product="RabbitMQ"`, `version="3.13"`, cluster capabilities)
    2. `mechanisms` (longstr): space-separated list of accepted auth protocols, e.g. `"PLAIN AMQPLAIN"`
    3. `locales` (longstr): e.g. `"en_US"`
- **the client responds with credentials (`connection.start-ok`):**
  - the client reads the server's offered mechanisms, picks one it supports (typically `"PLAIN"`), and replies on Channel 0 (`classId=10, methodId=11`):
    1. `client_properties` (table): client metadata (`product="pika"`, `platform="Python 3.11"`, desired capabilities)
    2. `mechanism` (shortstr): e.g. `"PLAIN"`
    3. `response` (longstr): the raw credentials encoded per the chosen SASL mechanism's RFC
- **The PLAIN SASL encoding (RFC 4616):**
  - for standard username and password auth, the format is NUL-separated bytes:
  ```
  [0x00] [username bytes] [0x00] [password bytes]
  ```
  - **Example — authenticating with user `"guest"`, password `"guest"`:**
    ```
    00 67 75 65 73 74 00 67 75 65 73 74
    └┘ └───guest────┘ └┘ └───guest────┘
    NUL               NUL
    ```
    - length = 12 bytes; wrapped in `longstr` $\rightarrow$ `00 00 00 0C 00 67 75 65 73 74 00 67 75 65 73 74`
- **why channel 0?**
  - notice that this entire handshake happens on **Channel 0**
  - no virtual channels (`1, 2, ...`) are allowed to exist yet because the connection itself is unauthenticated!

The server verifies the credentials. The client is authenticated. But before we open channels or declare queues, the two machines must settle their operational boundaries.

> *"How do the client and server negotiate buffer limits, frame sizes, and heartbeat intervals so neither machine crashes the other?"*

## 3. Negotiating operational limits — connection.tune and tune-ok

Authentication is complete. But the broker server and the client are different machines with different memory capacities.

- **why negotiation is required (the asymmetry of two peers):**
  - if the client decides to open 50,000 parallel channels, the broker might run out of channel tracking RAM
  - if the client sends a single 10 MB frame, it might blow past the broker's OS socket buffer limits
  - if the network cable is pulled silently, both sides will sit on zombie half-open TCP connections forever
- **the solution — the broker proposes limits (`connection.tune`):**
  - the broker sends a Method frame on **Channel 0** (`classId=10, methodId=30`):
    1. `channel_max` (short / 2 bytes): maximum number of channels allowed on this connection (e.g. `2047`)
    2. `frame_max` (long / 4 bytes): maximum byte size of any single frame (e.g. `131072` = 128 KB)
    3. `heartbeat` (short / 2 bytes): recommended heartbeat timeout in seconds (e.g. `60`)
- **the client confirms its limits (`connection.tune-ok`):**
  - the client cannot exceed the broker's proposed limits (it can request smaller, but never larger)
  - the client replies on Channel 0 (`classId=10, methodId=31`) with its agreed numbers:
    - e.g. `channel_max=1000`, `frame_max=131072`, `heartbeat=60`
  - **the binding contract:**
    - from this moment forward, neither peer may send a frame exceeding 128 KB
    - the client will never use a channel ID higher than 1000
    - every 60 seconds of network silence triggers an empty heartbeat frame (Type 8) to prove the socket is alive

Operational boundaries are now locked. But an enterprise broker hosts many isolated environments (e.g. `development`, `staging`, `production`) and multiple tenant systems on the same physical server.

> *"How does the client specify which isolated environment / tenant namespace (virtual host) it wants to work in — and how does the connection finally transition to 'ready'?"*

## 4. Isolating environments and opening the connection — connection.open and open-ok

Credentials are authenticated and limits are tuned. But a single message broker server is rarely used by only one application or one environment.

- **why global names cause collisions:**
  - if Team Payments names their queue `"orders"`, and Team Logistics also names their queue `"orders"` on the same broker, they will steal each other's messages
  - running separate physical brokers for `development`, `staging`, and `production` (or for different clients) is expensive and operationally wasteful
- **the solution — Virtual Hosts (`vhost`):**
  - a **vhost** is a completely isolated logical namespace inside the broker (like an independent database inside PostgreSQL, or a virtual host in Apache/Nginx)
  - every queue, exchange, and binding lives inside exactly one vhost
  - a queue named `"orders"` in vhost `/payments` and a queue named `"orders"` in vhost `/logistics` have zero connection to each other
- **the client requests its namespace (`connection.open`):**
  - the client sends a Method frame on **Channel 0** (`classId=10, methodId=40`):
    1. `virtual_host`: a `shortstr` naming the namespace (default is `"/"`, or custom like `"/production"`)
    2. `capabilities`: reserved `shortstr` (send `""`)
    3. `insist`: reserved `bit` (send `0`)
  - **Example — requesting the default vhost `"/"`:**
    ```
    01 2F
    └┘ └┘
    len "/"
    ```
- **the broker confirms readiness (`connection.open-ok`):**
  - the broker checks user permissions for that vhost:
    - if the user has access $\rightarrow$ broker replies on Channel 0 with `connection.open-ok` (`classId=10, methodId=41`)
    - if unauthorized or vhost does not exist $\rightarrow$ broker rejects and closes connection
- **the milestone: The Connection is now OPEN!**
  - the entire connection handshake on **Channel 0** is complete!
  - `protocol-header → connection.start → start-ok → tune → tune-ok → open → open-ok`
  - the physical TCP pipe is officially an authenticated, tuned, and scoped AMQP connection

The connection is open! But Channel 0 is reserved for connection-level management. We cannot declare queues or publish messages on Channel 0.

> *"How do we open an actual working virtual channel (e.g. Channel 1) — and what is the exact wire handshake to activate it?"*

## 5. Activating virtual lanes — channel.open and open-ok

With the physical TCP connection open and scoped to a vhost, the client can now spin up independent virtual lanes for actual work.

- **how channels are opened:**
  - the client simply picks an unused channel integer (e.g. `1`, up to the negotiated `channel_max`)
  - the client sends a Method frame using that target channel number:
    - **Header:** `frameType=1`, **`channelNumber=1`**, `payloadSize=...`
    - **Payload:** `classId=20` (Channel), `methodId=10` (`open`), `outOfBand` (reserved `shortstr`, send `""`)
- **the broker confirms channel activation (`channel.open-ok`):**
  - the broker initializes internal state machine trackers for Channel 1
  - replies on **Channel 1** with `classId=20, methodId=11` (`open-ok`)
- **the channel is now active:**
  - Channel 1 can now send commands, publish messages, declare queues, and consume tasks
  - opening another channel (e.g. Channel 2 for a background thread) follows the exact same pattern independently on the same TCP socket
  - if Channel 2 crashes due to an error, Channel 1 continues operating unaffected!

Both the connection and Channel 1 are active. Now, a publisher has a message to send. But as we proved in our architectural derivation, publishers never publish directly to queues — they publish to an abstract routing entity.

> *"How do we create an Exchange, how many routing types exist, and how do their exact mathematical matching rules decide where a message lands?"*

---

## Sources
- [AMQP 0-9-1 Specification (OASIS / AMQP Working Group 2008)](https://www.amqp.org/spec/0.9.1) — accessed: 2026-12-24 · owns wire specification, method definitions, and frame layouts.
- [John O'Hara (2007), 'Toward a Commodity Enterprise Middleware', ACM Queue](https://queue.acm.org/detail.cfm?id=1242750) — accessed: 2026-12-24 · owns original broker architectural intent and enterprise messaging deconstruction at JPMorgan Chase.
- AMQP Working Group (2008), AMQP 0-9-1 Specification, Section 2 (Connection Lifecycle & Handshake) & RFC 4616 (SASL PLAIN).

**Verification note:** Spliced directly from verified source file `amqp.md` and grounded against John O'Hara's foundational middleware research and the official AMQP 0-9-1 / RabbitMQ specification standards.
