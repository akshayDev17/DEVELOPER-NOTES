# M5 · How Do Two Peers Start — and End — a Conversation?

> **Module question:** How do peers negotiate protocol versions, authenticate via SASL, tune limits, open virtual hosts and channels — and close them again, cleanly or on error?
> **Domain spine:** E-commerce checkout publisher (`OrderSvc`) $\rightarrow$ AMQP Broker $\rightarrow$ Subscriber worker pools (Email, Inventory, Fraud).

---
## Table of contents

- [1. The very first bytes — negotiating the protocol itself (The Protocol Header)](#1-the-very-first-bytes--negotiating-the-protocol-itself-the-protocol-header)
- [2. The first frame and authentication — connection.start and start-ok](#2-the-first-frame-and-authentication--connectionstart-and-start-ok)
- [3. Negotiating operational limits — connection.tune and tune-ok](#3-negotiating-operational-limits--connectiontune-and-tune-ok)
- [4. Isolating environments and opening the connection — connection.open and open-ok](#4-isolating-environments-and-opening-the-connection--connectionopen-and-open-ok)
- [5. Activating virtual lanes — channel.open and open-ok](#5-activating-virtual-lanes--channelopen-and-open-ok)
- [6. Ending a lane or the whole pipe — channel.close and connection.close](#6-ending-a-lane-or-the-whole-pipe--channelclose-and-connectionclose)

---



In [M2](../m2-framing/README.md)–[M4](../m4-methods/README.md), we derived the complete wire vocabulary: frames, data types, and method IDs. In [M4 §2](../m4-methods/README.md#2-two-level-numeric-addressing--classid-and-methodid), we even assembled a complete 45-byte `queue.declare` frame. But right now, both machines are sitting in front of a brand new, raw TCP socket on port 5672. Neither machine has spoken. No channel exists. Neither peer knows the other's identity or capabilities.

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
  - **if the server supports 0-9-1:** it sends nothing back yet! It simply switches its internal socket reader to the AMQP 0-9-1 frame parser we derived in [M2](../m2-framing/README.md), and prepares to speak first.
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

The immediate instinct: the client connected, so the client should speak first by sending a login frame (`"my user is order-svc, my password is secret"`).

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
- **but what are the "capabilities" inside those two property tables?**
  - [M4's class table](../m4-methods/README.md#2-two-level-numeric-addressing--classid-and-methodid) marked several methods † — RabbitMQ extensions the 0-9-1 spec never defined: `confirm.select`, `basic.nack`, `exchange.bind`, `connection.blocked`, and a `basic.cancel` sent *by the broker*
  - a client written to the plain spec has never heard of them — if the broker suddenly sent it `connection.blocked`, the client would receive a method it cannot decode, and the connection would end in a protocol error
  - so both peers must learn which extensions are in play — before any channel exists — and the only two frames exchanged so far are `start` and `start-ok`
  - **the solution:** each side places a nested field table (tag `'F'`, [M3 §5](../m3-encoding/README.md#5-key-value-dictionaries--field-tables-and-self-describing-tags)) named `capabilities` inside its properties table, mapping each extension's name to `true`:
    - `server_properties.capabilities` — what the broker supports, e.g. `{"publisher_confirms": true, "basic.nack": true, "exchange_exchange_bindings": true, "consumer_cancel_notify": true, ...}`
    - `client_properties.capabilities` — which broker-initiated behaviours the client can handle, e.g. `{"consumer_cancel_notify": true, "connection.blocked": true}`
  - **why the two tables do different jobs — it depends on who speaks first:**
    - extensions the **client** initiates (`confirm.select`, `basic.nack`, `exchange.bind`): the client reads the server's table and simply never calls what isn't offered
    - extensions the **broker** initiates (a broker-sent `basic.cancel`, [M8 §6](../m8-consuming/README.md#6-detaching-cleanly--basiccancel); `connection.blocked`, [M7 §3](../m7-publishing/README.md#3-when-the-broker-itself-is-drowning--channelflow-and-connectionblocked)): the broker cannot know what the client understands, so it sends them **only if the client's table opted in**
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
- **but what if the chosen mechanism needs more than one round?**
  - PLAIN is one-shot: everything the server needs fits in `start-ok`'s `response`
  - a challenge-response mechanism can't work that way — the server must first send something (a nonce, a question) that the client's answer depends on
  - `start-ok` has no room for a second round, so the protocol adds a loop between authentication and tuning:
    - **`connection.secure` (`classId=10, methodId=20`), server → client:** `challenge` (longstr) — the mechanism-specific challenge bytes
    - **`connection.secure-ok` (`classId=10, methodId=21`), client → server:** `response` (longstr) — the answer to that challenge
  - the server repeats `secure` as many times as the mechanism needs; once satisfied, it moves on to `connection.tune` ([§3](#3-negotiating-operational-limits--connectiontune-and-tune-ok)) — or rejects the login and closes the connection ([§6](#6-ending-a-lane-or-the-whole-pipe--channelclose-and-connectionclose))
  - *example:* RabbitMQ ships a demonstration mechanism, `RABBIT-CR-DEMO` (disabled by default): `start-ok` carries only the username, the server sends `secure` with the challenge `"Please tell me your password"`, and the client answers in `secure-ok` with `"My password is <password>"`
  - with PLAIN, `connection.secure` never appears on the wire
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
    - with `heartbeat=60`, each peer sends an empty heartbeat frame (Type 8) about every 30 seconds (timeout / 2); any other frame also counts as proof of life, so heartbeats only matter on an idle connection
    - after two missed heartbeats (roughly 60 seconds of total silence), the peer is considered unreachable and the connection is closed

Operational boundaries are now locked. But an enterprise broker hosts many isolated environments (e.g. `development`, `staging`, `production`) and multiple tenant systems on the same physical server.

> *"How does the client specify which isolated environment / tenant namespace (virtual host) it wants to work in — and how does the connection finally transition to 'ready'?"*

## 4. Isolating environments and opening the connection — connection.open and open-ok

Credentials are authenticated and limits are tuned. But a single message broker server is rarely used by only one application or one environment.

- **why global names cause collisions:**
  - if the Checkout team (`OrderSvc`) names their queue `"email_tasks"`, and the Warehouse team also names their queue `"email_tasks"` on the same broker, they will steal each other's messages
  - running separate physical brokers for `development`, `staging`, and `production` (or for different clients) is expensive and operationally wasteful
- **the solution — Virtual Hosts (`vhost`):**
  - a **vhost** is a completely isolated logical namespace inside the broker (like an independent database inside PostgreSQL, or a virtual host in Apache/Nginx)
  - every queue, exchange, and binding lives inside exactly one vhost
  - a queue named `"email_tasks"` in vhost `/checkout` and a queue named `"email_tasks"` in vhost `/warehouse` have zero connection to each other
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
    - if unauthorized or vhost does not exist $\rightarrow$ broker rejects and closes connection (`connection.close` with `530 NOT_ALLOWED`, [§6](#6-ending-a-lane-or-the-whole-pipe--channelclose-and-connectionclose))
- **the milestone: The Connection is now OPEN!**
  - the entire connection handshake on **Channel 0** is complete!
  - `protocol-header → connection.start → start-ok → [secure ↔ secure-ok]* → tune → tune-ok → open → open-ok` (the bracketed loop runs zero times with PLAIN)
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

Both the connection and Channel 1 are active. But that last promise is vague: a channel can't just "crash" — on the wire, there are only frames. Something has to tell the other side that the lane is gone, and why.

> *"What does it actually mean on the wire for a channel to 'crash' — and how does either side end a channel, or the whole connection, deliberately or because something went wrong?"*

## 6. Ending a lane or the whole pipe — channel.close and connection.close

- **the immediate instinct:** to end a channel, just stop using it; to end the connection, just close the TCP socket
- **why that breaks:**
  - **frames are still in flight:** the broker may be midway through pushing deliveries on that channel, and the client's last publish frames may still sit in the socket buffer — if one side silently stops, neither knows which frames the other actually processed
  - **the channel number can't be safely reused:** a late frame meant for the old Channel 2 would land in a freshly opened Channel 2 and corrupt it
  - **closing TCP to end one channel kills every channel:** one lane's problem would take down `OrderSvc`'s publishing lane too — exactly what multiplexing ([M2 §3](../m2-framing/README.md#3-running-turns-in-parallel--add-a-channel-number)) was meant to prevent
  - **errors have no carrier:** a synchronous RPC ([M4 §3](../m4-methods/README.md#3-synchronous-rpcs-vs-asynchronous-streaming-and-content-bearing-methods)) answers success with its `-ok`, but a failed `queue.declare` has no `-ok` to send — the broker needs some frame that says *what* failed and *why*
- **the solution — a close handshake, with the same shape at two scopes:**
  - **`channel.close` (`classId=20, methodId=40`)** on the channel being closed, and **`connection.close` (`classId=10, methodId=50`)** on Channel 0; both carry the same 4 fields:
    1. `reply-code` (short): a numeric reason (`200` = clean close)
    2. `reply-text` (shortstr): a human-readable reason
    3. `class-id` (short) and 4. `method-id` (short): the method that caused the close (`0`, `0` for a clean close)
  - the peer acknowledges with **`channel.close-ok` (20, 41)** or **`connection.close-ok` (10, 51)** — no fields
  - **either peer** may initiate: the client to shut down, the broker to report an error
- **the close rules that solve the in-flight problem:**
  - after sending `close`, the sender **discards every frame arriving on that channel except `close` / `close-ok`** — in-flight frames are dropped, not misread
  - `close-ok` is the receipt: only after it arrives may that channel number be opened again
  - after `connection.close-ok`, the TCP socket is closed and every channel on it dies with it
- **errors come in two scopes — soft and hard:**
  - **channel errors (soft) — the broker can blame one lane → `channel.close`**, every other channel keeps working (this is what "Channel 2 crashes" means):
    - `403 ACCESS_REFUSED` (no permission for that resource), `404 NOT_FOUND` (e.g. a passive declare of a missing queue), `405 RESOURCE_LOCKED` (e.g. another connection's exclusive queue), `406 PRECONDITION_FAILED` (e.g. redeclaring a queue with different flags, acking an unknown delivery tag)
  - **connection errors (hard) — the pipe itself can no longer be trusted → `connection.close`**, all channels die:
    - `501 FRAME_ERROR` (e.g. [M2 §4](../m2-framing/README.md#4-catching-drift--add-a-frame-end-marker)'s frame-end mismatch — this is the frame the receiver sends when it "stops and closes the connection"), `502 SYNTAX_ERROR`, `503 COMMAND_INVALID`, `504 CHANNEL_ERROR` (a frame on a channel that isn't open), `505 UNEXPECTED_FRAME`, `530 NOT_ALLOWED` (e.g. vhost access denied at `connection.open`, [§4](#4-isolating-environments-and-opening-the-connection--connectionopen-and-open-ok)), `540 NOT_IMPLEMENTED`, `541 INTERNAL_ERROR`, `320 CONNECTION_FORCED` (an operator closed the connection)
  - *(3xx codes such as `312 NO_ROUTE` are not close reasons — they travel inside `basic.return`, M7)*
- **Example — `OrderSvc` passively declares `email_tasks` on Channel 1, but the queue doesn't exist:**
  - the broker replies with `channel.close` on Channel 1: `reply-code=404`, `reply-text="NOT_FOUND - no queue 'email_tasks' in vhost '/'"` (47 bytes), `class-id=50`, `method-id=10` (the failing `queue.declare`)
    ```
    01 | 00 01 | 00 00 00 3A | 00 14 | 00 28 | 01 94 | 2F 4E 4F 54 5F ... | 00 32 | 00 0A | CE
    └┘   └───┘   └─────────┘   └───┘   └───┘   └───┘   └────────────────┘   └───┘   └───┘   └┘
    type  ch 1   payload=58    class   method  reply     reply-text          failing class   frame
     (1)          bytes        (20)    (40)    (404)     (len 47 + text)     (50)  method    -end
                                       close                                      (10)
    ```
  - the client acknowledges: `channel.close-ok` → `01 00 01 00 00 00 04 00 14 00 29 CE` (12 bytes)
  - Channel 1 is now closed; the client must open a channel again ([§5](#5-activating-virtual-lanes--channelopen-and-open-ok)) before doing anything else — while any other open channel never noticed
- **but every close above is a handshake — what if the peer can't speak at all?**
  - `close` → `close-ok` assumes both sides are alive to say it; a peer whose machine lost power, or whose network cable was cut, sends nothing — not even `close`
  - and TCP won't report it either: with no FIN or RST ever sent, the socket on the survivor's side looks perfectly open — the "zombie half-open connection" that [§3](#3-negotiating-operational-limits--connectiontune-and-tune-ok) set out to prevent
  - **the detector is the heartbeat timeout negotiated in [§3](#3-negotiating-operational-limits--connectiontune-and-tune-ok):** each peer expects *some* frame — a heartbeat on an idle connection, any other frame on a busy one — at least every `heartbeat / 2` seconds; after two missed heartbeats (≈ `heartbeat` seconds of total silence), it declares the peer unreachable
  - **the survivor then closes the TCP socket without any handshake** — there is no one to send `close-ok` — and the outcome is the same as a `connection.close`: every channel on that connection is gone
  - what that means for the work in flight is decided one layer up:
    - deliveries the dead consumer had not yet acknowledged go back to their queue ([M8 §2](../m8-consuming/README.md#2-settling-the-delivery--basicack-basicnack-basicreject))
    - queues declared `exclusive` by that connection are deleted ([M6 §2](../m6-routing/README.md#2-declaring-a-queue--the-storage-buffers))
    - publishes the dead publisher had not yet seen confirmed are left in doubt ([M9 §2](../m9-confirms/README.md#2-when-the-connection-dies-with-publishes-still-unconfirmed))

We can now open lanes, use them, and close them — cleanly, with an exact reason when something fails, or by timeout when the peer has simply vanished. Now, a publisher has a message to send. But as we proved in our architectural derivation, publishers never publish directly to queues — they publish to an abstract routing entity.

> *"How do we create an Exchange, how many routing types exist, and how do their exact mathematical matching rules decide where a message lands?"*

---

## Sources
- [AMQP 0-9-1 Specification (OASIS / AMQP Working Group 2008)](https://www.amqp.org/spec/0.9.1) — accessed: 2026-12-24 · owns wire specification, method definitions, and frame layouts.
- [John O'Hara (2007), 'Toward a Commodity Enterprise Middleware', ACM Queue](https://queue.acm.org/detail.cfm?id=1242750) — accessed: 2026-12-24 · owns original broker architectural intent and enterprise messaging deconstruction at JPMorgan Chase.
- AMQP Working Group (2008), AMQP 0-9-1 Specification, Section 2 (Connection Lifecycle & Handshake) & RFC 4616 (SASL PLAIN).

**Verification note:** Spliced directly from verified source file `amqp.md` and grounded against John O'Hara's foundational middleware research and the official AMQP 0-9-1 / RabbitMQ specification standards.
