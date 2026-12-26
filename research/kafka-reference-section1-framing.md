# Reference archive — §1 (framing), pre-derivation version

This is the full, previously-written content of §1 (framing) in `kafka.md`, saved here for reference before that chapter was rebuilt using the same first-principles derivation method used in `amqp.md` (Origins → one question per section → each section's last question opens the next).

All facts here remain accurate and sourced from the Kafka protocol guide, the message schemas, the design docs and the KIPs. They are re-derived in the main document rather than stated directly, so the reasoning is visible. Section numbers and cross-references below are the **old** numbering.

---

## 1. The sub-problem: a request needs boundaries — framing

**The problem.** TCP gives you a byte stream: bytes out, bytes in, nothing that says "that was one message". Before either side can do anything else, they have to agree where one unit of work ends and the next begins — and how to know *which operation* the unit of work is, because there is no handshake and no verb in the stream.

**The solution in one line.** Every message is a 4-byte big-endian length followed by that many bytes; the first fields inside are `requestApiKey`, `requestApiVersion`, `correlationId` and `clientId`, so the receiver learns what the request is by reading the start of it. The header's *shape* depends on the API version, and from the first flexible version on it carries a tagged-fields buffer.

---

### 1.1 Sockets and ports

- Kafka uses a **binary protocol over TCP**. "The client initiates a socket connection and then writes a sequence of request messages and reads back the corresponding response message. **No handshake is required on connection or disconnection.**" (protocol guide, "Preliminaries — Network").
- **Ports are configuration, not protocol constants.** The broker's `listeners` property holds a comma-separated list of `LISTENER_NAME://host:port`. Kafka's own sample KRaft configuration ships:

  ```properties
  listeners=PLAINTEXT://:9092,CONTROLLER://:9093
  listener.security.protocol.map=CONTROLLER:PLAINTEXT,PLAINTEXT:PLAINTEXT,SSL:SSL,SASL_PLAINTEXT:SASL_PLAINTEXT,SASL_SSL:SASL_SSL
  ```

- **Therefore: 9092 is the conventional client port and the default when a broker listener is not declared** (the sample config says: "If the broker listener is not defined, the default listener will use … PLAINTEXT listener name, and port 9092"). **9093 in Kafka's own sample is the CONTROLLER listener, not SSL.**
- The frequently quoted mapping **9092 = PLAINTEXT, 9093 = SSL, 9094 = SASL_PLAINTEXT, 9095 = SASL_SSL** is a *deployment convention* (Confluent's container images and many `docker-compose.yml` files use it). Kafka's documentation does not define it, and a default broker will not be listening on 9094. Read the real host and port out of a `Metadata` response (§4.5) rather than assuming.
- A `Metadata` response may advertise a **different** host and port from the one you connected to (`advertised.listeners`), and that is the address you must use for that broker from then on. See §4.6.
- There is **no protocol-version magic in the first bytes** — unlike AMQP's `AMQP\x00\x00\x09\x01`, Kafka sends nothing special. A Kafka broker receiving garbage closes the connection.

---

### 1.2 The four-byte length prefix

Every request and every response starts with an `int32` giving the size in bytes of everything that follows:

```
 0        4                                                     4+N
+--------+-----------------------------------------------------+
| size   |                    the message                      |
| (i32)  |             exactly `size` octets                   |
+--------+-----------------------------------------------------+
  4 octets                        size octets
```

The protocol guide's grammar says this in one production:

```
RequestOrResponse => Size (RequestMessage | ResponseMessage)
  Size => int32
```

- **The size field is not counted in itself.** "The `message_size` field gives the size of the subsequent request or response message in bytes." So a 4-byte length of 22 means 22 more bytes will follow, and the whole thing on the wire is 26 bytes.
- **Big-endian everywhere.** Every fixed-width integer in the protocol is network byte order unless the schema says otherwise (there is no "otherwise" in Kafka's type table — the only little-endian thing in the whole system is LZ4's frame inside a compressed batch).
- **The broker enforces a maximum request size.** `socket.request.max.bytes` in the sample broker config is `104857600` (100 MiB). The protocol guide: "The server has a configurable maximum limit on request size and any request that exceeds this limit will result in the socket being disconnected." There is no error response for this — the socket just goes away, so a client must treat a disconnect during an oversized request as its own bug.
- **Reading loop.** Read exactly 4 bytes, decode `int32`, allocate that many, read exactly that many. A short read of either is a connection failure, not a protocol error. Never read past `size`.

---

### 1.3 The request header: three versions

The header is *not* fixed. Each API message version declares which header version it uses, because changing the header would break old brokers reading the front of the message. The protocol guide's generated table for the headers is:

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
| `2` | v1 **+** `TAG_BUFFER` | every **flexible** request version |
| `3` | v2 plus a tagged `clientInstanceId` | **trunk only** (KIP-1313). The released 4.x protocol guide shows no Request Header v3; message schemas on trunk declare `"headerVersions": {"…": "2", "N+": "3"}`. Do not send it to a 4.x broker. |

Two details that will bite you:

- **`clientId` is *not* compact even in header v2.** The protocol guide says so explicitly: "Individual fields can override this encoding in the message schema. For example, `ClientId` in flexible request headers uses `NULLABLE_STRING` with a two-byte length prefix, rather than `COMPACT_NULLABLE_STRING`, so that older brokers can read the header of an `ApiVersions` request." So in a flexible request, the four header fields are written exactly as in v1 and the tag buffer is an extra byte at the end (`00` when empty).
- **A null `clientId` is treated as the empty string.** From `RequestHeader.parse` in the source: "Due to a quirk in the protocol, client ID is marked as nullable. However, we treat a null client ID as equivalent to an empty client ID."

**How the receiver knows the header shape.** `requestApiKey` and `requestApiVersion` are the first two fields, so the receiver reads them first, looks up the API's header version *for that message version*, and then re-reads from the beginning with the right shape. This is exactly what Kafka's `RequestHeader.parse` does:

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

So an unsupported version can still be *diagnosed*: the broker can read the key, the version and the correlation id, even though it cannot parse the body. §13.3 covers what it does next.

---

### 1.4 The response header: two versions

```
Response Header v0 => correlation_id
  correlation_id => INT32

Response Header v1 => correlation_id TAG_BUFFER
  ... plus:  _tagged_fields
```

- The response header carries **only** the correlation id (plus, at v1, the tag buffer). There is no error code in the header and no API key echo — the client matches the response by `correlationId` and already knows which request it belongs to.
- **A response has no `apiVersion`.** It is implied: "the server … will always respond to the client with exactly the protocol format it expects based on the version it included in its request."
- **The trap: `ApiVersionsResponse` always uses a v0 header, at every message version.** The schema comment says it outright:

  > `// ApiVersionsResponse always includes a v0 header. See KIP-511 for details.`
  > `"headerVersions": { "0+": "0" }`

  And: "Version 3 is the first flexible version. Tagged fields are only supported in the body but not in the header. The length of the header must not change in order to guarantee the backward compatibility."

  So an `ApiVersions` response at v3, v4 or v5 has a **compact, tagged-fields body but a four-byte, tag-free header**. This exists because a client that has not yet negotiated versions must be able to parse the response with the code path it already has. Get this wrong and every modern client fails against your broker at the very first message. §11.11 has a worked hex sample of exactly this.

---

### 1.5 Correlation, ordering and pipelining

- **Every response echoes the `correlationId` of the request it answers.** A client picks integers (typically starting at 1 and incrementing per connection) and keeps a map from correlation id to the pending request's completion handler.
- **Within one connection the broker answers in order.** From the protocol guide: "The server guarantees that on a single TCP connection, requests will be processed in the order they are sent and responses will return in that order as well. **The broker's request processing allows only a single in-flight request per connection in order to guarantee this ordering.**"
- **Where parallelism comes from, then.** Not from pipelining on one connection in the broker's model, but from the client's ability to pipeline into the socket buffer, and from having **one connection per broker**. The protocol guide: "clients can (and ideally should) use non-blocking IO to implement request pipelining and achieve higher throughput … since the outstanding requests will be buffered in the underlying OS socket buffer."
- **A client that pipelines must still match by correlation id**, because although the broker processes one at a time, the *client's* requests may be outstanding together and a disconnect loses a suffix of them. The Kafka Java client tracks `max.in.flight.requests.per.connection` (default 5) per connection; the same bound exists because of idempotent-producer sequencing (§7.5).
- **`acks=0` Produce requests get no response.** "All requests are initiated by the client, and result in a corresponding response message from the server **except where noted**." `Produce` with `acksMode = 0` is the case that is noted. There is therefore no correlation id to reap, and the client must not block on one.
- **There is no server-initiated message.** Everything is a response to something. Two exceptions in spirit, not in framing: a broker may **close** the connection (an error you must detect as EOF), and it may **mute** the socket to enforce a quota (§9.4).
- **`apiVersion` is per message, not per connection.** A client may send `Metadata` at v12 and `Produce` at v9 on the same connection; both are legal.

---

### 1.6 Where a record batch ends and the request begins

Inside a `Produce` request and a `Fetch` response the payload field is `RECORDS`, which the type table defines as "a sequence of Kafka records as `NULLABLE_BYTES`". That means:

- On the wire a `RECORDS` field is **an `int32` length followed by that many bytes** (and a flexible version uses `varint(length+1)`, with `0` meaning null). The bytes are one or more **complete record batches**, each of which is itself length-prefixed by its own `batch_length` field.
- So the nesting is: `requestSizeBytes` → request body fields → `recordsLength` → `recordBatchBytes` → `batchLength` → the batch's tail.
- **`recordsLength = -1` (or `0` in compact form) means "no records"**, and is how an empty `Fetch` response partition says "nothing new".
- **A record batch is never split across a response.** The broker's rule is that it returns whole batches; `partition_max_bytes` may therefore be exceeded by up to one batch. See §6.9 and §8.2.
- **The record batch format is shared** between the producer's request, the broker's log file, and the consumer's response — the same bytes. That is what lets the broker use `sendfile(2)` and copy nothing (Kafka's design doc, "Efficiency"). A client may therefore be handed batches written by a completely different client implementation, with a compression codec it must be able to decode.

**Where this leaves you.** You can cut a TCP stream into typed, addressed units and name any operation by number. Next sub-problem: the values *inside* the payload — see §2.
