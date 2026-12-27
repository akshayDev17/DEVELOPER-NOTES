# M2 · How does one request begin and end on a raw TCP socket — and which answer belongs to which request?

> **Module question:** How do peers establish request boundaries, and match each answer to its request, over raw TCP?
> **Domain spine:** `page-views` events (200,000 per second at peak) $\rightarrow$ a partitioned, replicated Kafka topic $\rightarrow$ consumer groups (feed builder, abuse detector, search indexer, log store, and later an ML team).

---

## Table of contents

- [1. The immediate instinct — put a length at the front](#1-the-immediate-instinct--put-a-length-at-the-front)
- [2. Naming the request — an API key and a version at the front of a header](#2-naming-the-request--an-api-key-and-a-version-at-the-front-of-a-header)
- [3. Matching answers to questions — the correlation id (and the client id)](#3-matching-answers-to-questions--the-correlation-id-and-the-client-id)
- [4. The header evolves too — request header versions](#4-the-header-evolves-too--request-header-versions)
- [5. The answer's header — response header versions, and the ApiVersions trap](#5-the-answers-header--response-header-versions-and-the-apiversions-trap)
- [6. No frame-end marker, no channels — what Kafka relies on instead](#6-no-frame-end-marker-no-channels--what-kafka-relies-on-instead)

---

We know what must travel between a client and a broker — Origins told us. \
Every interaction is a **request** from the client and a **response** from the broker: "give me the cluster map" (`Metadata`), "append this batch" (`Produce`), "give me records from offset 1041" (`Fetch`), "I want to join this group" (`JoinGroup`). The broker never speaks first and never pushes — that was the price, and the point, of choosing [pull over push](../m1-origins/README.md#problem-pull-spin). \
The first question in actually building it:

> *"All of these requests and responses travel over raw TCP — and TCP gives you nothing but a byte stream. How does either side know where one request ends and the next begins?"*

## 1. The immediate instinct — put a length at the front
Exactly the instinct AMQP's [§1 The immediate instinct](#1-the-immediate-instinct--put-a-length-at-the-front) started from, and here it survives unchanged: the sender writes how many bytes follow, the receiver reads that number and takes exactly that many bytes.

- **`[size][message]` is the whole frame** — the protocol guide says it in one production:
  ```
  RequestOrResponse => Size (RequestMessage | ResponseMessage)
    Size => int32
  ```
  ```
   0        4                                                     4+N
  +--------+-----------------------------------------------------+
  | size   |                    the message                      |
  | (i32)  |             exactly `size` octets                   |
  +--------+-----------------------------------------------------+
    4 octets                        size octets
  ```
- **the size field is fixed at 4 bytes (`int32`), big-endian** — fixed width for the same reason as in AMQP: a variable-width length would need a length of its own, and that regress has to stop somewhere
- **the size field is not counted in itself.** "The `message_size` field gives the size of the subsequent request or response message in bytes." A size of 22 means 22 more bytes follow, and the whole thing on the wire is 26 bytes
- **big-endian everywhere.** Every fixed-width integer in the protocol is network byte order — the type table has no "otherwise". The only little-endian thing in the whole system is LZ4's frame *inside* a compressed batch ([M7 §5 What exactly gets compressed](../m7-record-batch/README.md#5-what-exactly-gets-compressed))
- **Example — the smallest real request a client ever sends, `ApiVersions` v0, with client id `notes-client`:**
  ```
  00 00 00 16 00 12 00 00 00 00 00 01 00 0c 6e 6f 74 65 73 2d 63 6c 69 65 6e 74
  └──size───┘ └──────────────────── 22 bytes of message ───────────────────────┘
     (22)
  ```
  - receiver reads 4 bytes → `0x16` = 22 → takes exactly 22 bytes → one request done → reads the next 4
  - two requests back to back are just two of these concatenated; the boundary is in the frame itself — what the 22 bytes *mean* is the next five subsections
- **the reading loop.** Read exactly 4 bytes, decode the `int32`, allocate that many, read exactly that many. A short read of either is a **connection failure**, not a protocol error. Never read past `size`.
- **the broker caps the size — and the cap has no error message.** `socket.request.max.bytes` in the sample broker config is `104857600` (100 MiB). The protocol guide: "The server has a configurable maximum limit on request size and any request that exceeds this limit will result in the socket being disconnected." There is no error response — the socket just goes away, so a client must treat a disconnect during an oversized request as its own bug.

*(Which port the socket is on, and what — if anything — is sent before the first request, is [M5 §1 The very first bytes](../m5-conversation/README.md#1-the-very-first-bytes--no-protocol-header-ports-and-listeners).)*

The receiver now has one complete unit of bytes. But nothing in it yet says what it is.

> *"Is this 22-byte unit asking for the cluster map, appending records, or joining a group? And even once the receiver knows the operation — operations change over the years, so which layout of that operation's fields is it?"*

## 2. Naming the request — an API key and a version at the front of a header
AMQP's next move (its [§2 Naming the request](#2-naming-the-request--an-api-key-and-a-version-at-the-front-of-a-header)) was a **type byte** in front of the length, naming the kind of turn: method, content header, content body, heartbeat. Kafka does not need that byte, and seeing why is the first place the two protocols part ways.

- **why Kafka needs no frame type:**
  - AMQP had four *shapes* of turn because a single publish was **three frames** (method → content header → body chunks) and because the broker **pushed** heartbeats unprompted
  - Kafka has exactly one shape: a request, or the response to one
    - a message's records are not a separate frame — they are **one field inside** the `Produce` request (and inside the `Fetch` response), carried as a length-prefixed blob ([§6 No frame-end marker, no channels](#6-no-frame-end-marker-no-channels--what-kafka-relies-on-instead), [M7 The record batch](../m7-record-batch/README.md))
    - there is no heartbeat frame — the broker never speaks unprompted, so there is nothing to keep alive at the frame layer (group liveness is an ordinary `Heartbeat` *request*, [M9 §5 Sharing partitions in a group](../m9-consuming/README.md#5-sharing-partitions-in-a-group--the-classic-group-protocol))
- **what Kafka needs instead: two numbers at the very start of the message**
  - **`requestApiKey`** (`INT16`) — *which operation*: 18 = `ApiVersions`, 3 = `Metadata`, 0 = `Produce`, 1 = `Fetch` (the full registry is [M4 §1 The vocabulary is finite](../m4-api-keys/README.md#1-the-vocabulary-is-finite--discovering-the-api-set))
  - **`requestApiVersion`** (`INT16`) — *which layout* of that operation's fields
- **why a version per request, when AMQP had one version for the whole protocol:**
  - AMQP announces its version once, in the 8-byte `AMQP\x00\x00\x09\x01` greeting, and every method's layout is frozen by it
  - Kafka's APIs evolve **independently** — `Produce` added a transactional id at v3, `Fetch` added fetch sessions at v7, `Metadata` added topic ids at v10 — and a single client talks to brokers of many ages
  - so the version travels in **every request**, and `apiVersion` is **per message, not per connection**: a client may send `Metadata` at v12 and `Produce` at v9 on the same connection; both are legal
- **Example — the same 22 bytes, first two fields decoded:**
  ```
  00 00 00 16 | 00 12 | 00 00 | ...
  └──size───┘   └───┘   └───┘
     (22)       key=18  version=0
                (ApiVersions)
  ```

The broker now knows *what* is being asked. But Origins also said clients don't wait politely for one answer before asking the next — a consumer fetching from a leader and a producer appending to it may share one socket, and a client pipelines.

> *"The client writes `Metadata`, then `Produce`, then `Fetch` without waiting. Three responses come back. Which response answers which request?"*

## 3. Matching answers to questions — the correlation id (and the client id)
- **the instinct: "responses come back in order, so count them"** — Kafka does in fact promise order: "The server guarantees that on a single TCP connection, requests will be processed in the order they are sent and responses will return in that order as well. **The broker's request processing allows only a single in-flight request per connection in order to guarantee this ordering.**"
- **why counting is still not enough:**
  - a disconnect loses an unknown *suffix* of the outstanding requests — the client must know exactly which ones got answers
  - `acks=0` `Produce` requests get **no response at all** ("All requests are initiated by the client, and result in a corresponding response message from the server **except where noted**" — `Produce` with `acksMode = 0` is the case that is noted), so a pure counter drifts the first time one is sent
- **the fix: the client stamps every request with a number, and the broker echoes it** — **`correlationId`** (`INT32`)
  - the client picks integers (typically starting at 1 and incrementing per connection) and keeps a map from correlation id to the pending request's completion handler
  - "the server … will always respond to the client with exactly the protocol format it expects based on the version it included in its request" — so the response does not repeat the key or version; the correlation id says which request it answers, and the client already knows that request's key and version
  - for `acks=0` there is no correlation id to reap, and the client must not block on one
- **where parallelism comes from, then.** Not from the broker working on several requests of one connection at once — it does not — but from:
  - the client **pipelining** into the socket: "clients can (and ideally should) use non-blocking IO to implement request pipelining and achieve higher throughput … since the outstanding requests will be buffered in the underlying OS socket buffer"
  - **one connection per broker** ([M5 §5 Keeping the map fresh](../m5-conversation/README.md#5-keeping-the-map-fresh--caching-refreshing-and-routing))
  - a client that pipelines must still match by `correlationId`. The Java client bounds pipelining with `max.in.flight.requests.per.connection` (default 5) — and the same bound appears again because of idempotent-producer sequencing ([M8 §5 A retry that must not duplicate](../m8-producing/README.md#5-a-retry-that-must-not-duplicate--idempotence))
- **there is no server-initiated message.** Everything is a response to something. Two exceptions in spirit, not in framing: a broker may **close** the connection (an error you must detect as EOF), and it may **mute** the socket to enforce a quota ([M11 §4 Throttling and quotas](../m11-administration/README.md#4-throttling-and-quotas)).
- **one more field: who is asking — `clientId`** (a string). It changes nothing about how the request is processed; it names the client application in broker logs, metrics and quotas ([M12 §5 `client.id`, principals, and quotas](../m12-security/README.md#5-clientid-principals-and-quotas)). It sits right after the correlation id.
- **Example — the full 22-byte `ApiVersions` v0 request:**
  ```
  00 00 00 16 | 00 12 | 00 00 | 00 00 00 01 | 00 0c | 6e 6f 74 65 73 2d 63 6c 69 65 6e 74
  └──size───┘   └───┘   └───┘   └─────────┘   └───┘   └──────────── notes-client ────────┘
     (22)        key=18  ver=0  correlationId  length        clientId (12 bytes)
                                     = 1        = 12
  ```
  - and a pipelined `Metadata` request right behind it carries `correlationId = 2`; whichever response arrives carrying `00 00 00 02` is that one's answer

These four fields — `requestApiKey`, `requestApiVersion`, `correlationId`, `clientId` — are the **request header**. But the header is itself a layout, and Origins promised a protocol that keeps growing.

> *"The body of each request has a version. What happens when the header itself needs a new field — how does a broker know which header shape it is reading, before it has read the header?"*

## 4. The header evolves too — request header versions
- **the instinct: freeze the header forever** — then no field could ever be added to it, and two were (`clientId`, later a tag buffer)
- **the fix: version the header too, but tie its version to the message's version.** Each API message version *declares* which header version it uses, because changing the header would break old brokers reading the front of the message. The protocol guide's generated table:
  ```
  Request Header v0 => request_api_key request_api_version correlation_id
    request_api_key => INT16
    request_api_version => INT16
    correlation_id => INT32

  Request Header v1 => request_api_key request_api_version correlation_id client_id
    ... plus:  client_id => NULLABLE_STRING

  Request Header v2 => request_api_key request_api_version correlation_id client_id TAG_BUFFER
    ... plus:  _tagged_fields
  ```

  | Header version | Fields | Used by |
  |---|---|---|
  | `0` | `requestApiKey` (i16), `requestApiVersion` (i16), `correlationId` (i32) | the oldest message versions. **Gone in Kafka 4.x**: with the old API versions removed, the lowest header in the 4.x protocol guide is v1. |
  | `1` | v0 **+** `clientId` (`NULLABLE_STRING`, i.e. a non-compact 2-byte length, -1 for null) | every non-flexible request; the default for most APIs |
  | `2` | v1 **+** `TAG_BUFFER` | every **flexible** request version ([M3 §6 Shrinking the lengths themselves](../m3-encoding/README.md#6-shrinking-the-lengths-themselves--compact-strings-bytes-and-arrays)–[M3 §7 Growing a message without a new version](../m3-encoding/README.md#7-growing-a-message-without-a-new-version--tagged-fields-kip-482)) |
  | `3` | v2 plus a tagged `clientInstanceId` | **trunk only** (KIP-1313). The released 4.x protocol guide shows no Request Header v3; message schemas on trunk declare `"headerVersions": {"…": "2", "N+": "3"}`. Do not send it to a 4.x broker. |

- **how the receiver breaks the chicken-and-egg.** The header's shape depends on `(requestApiKey, requestApiVersion)`, and those are the header's first two fields. They are in the **same place in every header version** — so the receiver reads them first, looks up the header version for that message version, then rewinds and re-reads with the right shape. That is exactly what Kafka's `RequestHeader.parse` does:
  ```
  function parseRequestHeader(buffer):
      initialOffset = buffer.position
      requestApiKey    = readInt16(buffer)          # the first field IS the API key
      requestApiVersion = readInt16(buffer)
      apiDescription = lookUpApiDescription(requestApiKey)     # unknown key => fail, close
      if requestApiVersion is not supported by this broker:
          headerVersion = 1                 # the four fields common to ALL header versions
      else:
          headerVersion = headerVersionFor(apiDescription, requestApiVersion)
      buffer.position = initialOffset       # rewind and re-read with the right shape
      header = decodeRequestHeader(buffer, headerVersion)
      return header
  ```
  - so an unsupported version can still be **diagnosed**: the broker can read the key, the version and the correlation id even though it cannot parse the body. [M14 §3 `ApiVersions` and the version check, exactly](../m14-errata/README.md#3-apiversions-and-the-version-check-exactly) covers what it does next.
- **two details that will bite you:**
  - **`clientId` is *not* compact even in header v2.** The protocol guide: "Individual fields can override this encoding in the message schema. For example, `ClientId` in flexible request headers uses `NULLABLE_STRING` with a two-byte length prefix, rather than `COMPACT_NULLABLE_STRING`, so that older brokers can read the header of an `ApiVersions` request." So in a flexible request the four header fields are written exactly as in v1, and the tag buffer is one extra byte at the end (`00` when empty). *(What "compact" and "tag buffer" mean is [M3 §6 Shrinking the lengths themselves](../m3-encoding/README.md#6-shrinking-the-lengths-themselves--compact-strings-bytes-and-arrays)–[M3 §7 Growing a message without a new version](../m3-encoding/README.md#7-growing-a-message-without-a-new-version--tagged-fields-kip-482); the point here is only that the header's front never changes.)*
  - **a null `clientId` is treated as the empty string.** From `RequestHeader.parse`: "Due to a quirk in the protocol, client ID is marked as nullable. However, we treat a null client ID as equivalent to an empty client ID."
- **Example — `ApiVersions` v3 (a flexible version, so header v2), software name `notes`, version `1.0`:**
  ```
  00 00 00 22 | 00 12 | 00 03 | 00 00 00 02 | 00 0c 6e 6f 74 65 73 2d 63 6c 69 65 6e 74 | 00 | 06 6e 6f 74 65 73 | 04 31 2e 30 | 00
  └──size───┘   └───┘   └───┘   └─────────┘   └─────────── clientId (non-compact!) ────┘   └┘   └─── "notes" ───┘   └── "1.0" ─┘   └┘
     (34)        key=18  ver=3  correlationId                                            header    body: compact     body: compact   body
                                    = 2                                                  tag buf   software name     software ver.   tag buf
  ```
  - the first 26 bytes after the size have the same shape as a v1 header; only the one-byte tag buffer is new — which is why an old broker can still read the front of it

The request side is settled. The response side has the same need — a header the client can parse before it knows anything else — and one famous exception.

> *"What does the broker put at the front of its answer — and does that header evolve too?"*

## 5. The answer's header — response header versions, and the ApiVersions trap
```
Response Header v0 => correlation_id
  correlation_id => INT32

Response Header v1 => correlation_id TAG_BUFFER
  ... plus:  _tagged_fields
```

- **the response header carries only the correlation id** (plus, at v1, the tag buffer). There is no error code in the header and no API key echo — the client matches the response by `correlationId` and already knows which request it belongs to.
- **a response has no `apiVersion`.** It is implied: "the server … will always respond to the client with exactly the protocol format it expects based on the version it included in its request."
- **Example — a v0 response header for `correlationId = 1`:** `00 00 00 01`, preceded by the 4-byte size like every message
- **The trap: `ApiVersionsResponse` always uses a v0 header, at every message version.** The schema comment says it outright:

  > `// ApiVersionsResponse always includes a v0 header. See KIP-511 for details.`
  > `"headerVersions": { "0+": "0" }`

  And: "Version 3 is the first flexible version. Tagged fields are only supported in the body but not in the header. The length of the header must not change in order to guarantee the backward compatibility."
  - **why the exception exists:** `ApiVersions` is the request a client sends *before* it knows which versions the broker speaks ([M4 §3 Agreeing on versions before anything else](../m4-api-keys/README.md#3-agreeing-on-versions-before-anything-else--apiversions)). Its response must be parseable by the code path the client already has, so its header can never grow.
  - so an `ApiVersions` response at v3, v4 or v5 has a **compact, tagged-fields body but a four-byte, tag-free header**. Get this wrong and every modern client fails against your broker at the very first message. [M13 §11 Annotated byte samples](../m13-implementation/README.md#11-annotated-byte-samples) has a worked hex sample of exactly this.

Every unit is now bounded, named, versioned and matched to its question. AMQP added one more thing to its frame at this point — a `0xCE` frame-end byte — and before that, channel numbers. Kafka has neither.

> *"AMQP ended every frame with `0xCE` to catch drift, and painted channels on the connection so parallel conversations wouldn't interleave. Why can Kafka do without both — and where, inside a request, do the actual records sit?"*

## 6. No frame-end marker, no channels — what Kafka relies on instead
- **why no channels:**
  - AMQP needed channels because one logical operation (a publish) spanned **several frames**; a second task's frame landing between them corrupted the sequence ([AMQP 0-9-1 M2 §2 Naming the kind of turn](../../../amqp-0-9-1/modules/m2-framing/README.md#2-naming-the-kind-of-turn--add-a-type-field)–[AMQP 0-9-1 M2 §3 Running turns in parallel](../../../amqp-0-9-1/modules/m2-framing/README.md#3-running-turns-in-parallel--add-a-channel-number))
  - a Kafka request is **one size-delimited unit**: everything it says — including all its records — is inside its `size` bytes. Nothing can land "in the middle" of it, so there is nothing to separate
  - independent conversations are distinguished by `correlationId` on one connection, and spread by opening **one connection per broker**. There is **no multiplexing inside a frame** — many APIs share one TCP connection, matched by `correlationId`, with one in-flight request per connection at the broker
- **why no frame-end marker:**
  - `0xCE` catches a miscounted length one frame late. In Kafka a miscounted length shows up just as fast: every request body is **schema-driven** ([M3 Encoding](../m3-encoding/README.md)), so a decoder that finishes the schema with bytes left over — or runs out before the schema ends — knows the frame is wrong right there
  - transport bit-flips are TCP's job (its checksum, plus TLS's MAC when TLS is on)
  - the bytes that actually *matter* — records that will sit on disk for days and be read by readers years apart — carry their **own checksum, CRC-32C, inside the record batch** ([M7 §7 Catching corruption](../m7-record-batch/README.md#7-catching-corruption--crc-32c-and-why-the-leader-epoch-sits-outside-it)). Integrity is attached to the data that lives, not to a frame that is gone a millisecond later
- **where a record batch ends and the request begins.** Inside a `Produce` request and a `Fetch` response the payload field is `RECORDS`, which the type table defines as "a sequence of Kafka records as `NULLABLE_BYTES`". That means:
  - on the wire a `RECORDS` field is **an `int32` length followed by that many bytes** (and a flexible version uses `varint(length+1)`, with `0` meaning null — [M3 §6 Shrinking the lengths themselves](../m3-encoding/README.md#6-shrinking-the-lengths-themselves--compact-strings-bytes-and-arrays)). The bytes are one or more **complete record batches**, each of which is itself length-prefixed by its own `batch_length` field
  - so the nesting is: `requestSizeBytes` → request body fields → `recordsLength` → `recordBatchBytes` → `batchLength` → the batch's tail
    ```
    [size] [header] [body fields ... [recordsLength] [ batch: [baseOffset][batchLength][ ...batch tail... ] ] ... ]
     └─ §1 ─┘└§2–§4┘└── M3 ──┘    └── §6 ──┘   └──────────────────── M7 ────────────────────┘
    ```
  - **`recordsLength = -1` (or `0` in compact form) means "no records"**, and is how an empty `Fetch` response partition says "nothing new"
  - **a record batch is never split across a response.** The broker returns whole batches; `partition_max_bytes` may therefore be exceeded by up to one batch. See [M7 §9 Where batches sit in a Produce and a Fetch](../m7-record-batch/README.md#9-where-batches-sit-in-a-produce-and-a-fetch--and-how-a-reader-walks-them) and [M9 §2 What comes back](../m9-consuming/README.md#2-what-comes-back--the-fetch-response)
  - **the record batch format is shared** between the producer's request, the broker's log file, and the consumer's response — the same bytes. That is what lets the broker use `sendfile(2)` and copy nothing (Kafka's design doc, "Efficiency") — the [one shared format Origins derived](../m1-origins/README.md#conclusion-doubt-2), made concrete. A client may therefore be handed batches written by a completely different client implementation, with a compression codec it must be able to decode

The frame is fully solved: size, then a versioned header (`requestApiKey`, `requestApiVersion`, `correlationId`, `clientId`), then a body, and inside some bodies an opaque, self-checking blob of records. But every field so far was described in passing — "an `INT16`", "a string", "a length-prefixed blob". A real `Metadata` request carries a *list* of topic names; a real `Produce` carries nested lists of topics, partitions and batches; some fields may be absent altogether.

> *"How does the sender write a number, a string, a list, an absent value — inside that body — such that a Java broker and a Go client, on different machines, read back exactly the same thing?"*

---

## Sources
- [Apache Kafka, "Protocol" guide](https://kafka.apache.org/protocol.html) — owns the wire protocol: framing, headers, types and versioning.
- [Kafka message schemas (`clients/src/main/resources/common/message`)](https://github.com/apache/kafka/tree/trunk/clients/src/main/resources/common/message) — owns the per-API request and response layouts.

**Verification note:** Split from `system-design/deep-applications/archive/kafka.md`. Claims are sourced inline and in [M18 §2 References](../m18-appendix/README.md#2-references); the limits of certainty are in [M18 §3 Notes on certainty](../m18-appendix/README.md#3-notes-on-certainty).
