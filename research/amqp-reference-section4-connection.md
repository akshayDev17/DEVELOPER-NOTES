## 4. The sub-problem: starting a conversation — connection, auth, limits, vhost, liveness

**The problem.** The other end is an unknown server. Which protocol version does it speak? How do you authenticate? How large may frames be, how many channels may you open, which virtual host do you want — and how do both sides find out the other has gone silent?

**The solution in one line.** The connection handshake — the 8-octet protocol header, `connection.start` / `start-ok` (SASL), `connection.tune` / `tune-ok`, `connection.open` / `open-ok` — then `channel.open` on channel numbers you choose, and a two-step `close` at the end. **Heartbeat** frames keep the conversation alive.

---

### 4.1 Ports and the protocol header

**Ports.** AMQP 0-9-1's spec declares port **5672** (`port = "5672"` on the root `<amqp>` element; RabbitMQ's `?PROTOCOL_PORT` constant is 5672). TLS ("AMQPS") conventionally uses **5671**. RabbitMQ's own defaults: `listeners.tcp.1` on `5672` on all interfaces, `listeners.ssl.1` on `5671` when TLS is configured ([docs: networking](https://www.rabbitmq.com/docs/networking)). AMQP 1.0 defines no port; RabbitMQ serves both protocols on 5672 and distinguishes them by the protocol header.

**The protocol header is the very first thing the client writes**, 8 octets, with no frame wrapper:

```
AMQP 0-9-1:  'A' 'M' 'Q' 'P'   0x00   0x00   0x09   0x01
AMQP 1.0:    'A' 'M' 'Q' 'P'   0x00   0x01   0x00   0x00
AMQP 1.0 SASL layer: 'A' 'M' 'Q' 'P'   0x03   0x01   0x00   0x00
AMQP 1.0 TLS layer:  'A' 'M' 'Q' 'P'   0x02   0x01   0x00   0x00
```

- The 0-9-1 PDF gives exactly this: `+---+---+---+---+---+---+---+---+ |'A'|'M'|'Q'|'P'| 0 | 0 | 9 | 1 |` — "`AMQP`" then the constant `%d0`, then major `0`, minor `9`, revision `1`.
- The 1.0 transport spec defines the same shape: `"AMQP"` + protocol id 0 + major/minor/revision. **1.0's SASL layer uses protocol id 3 and the TLS layer uses protocol id 2** (security spec §5.2/§5.3), not 0.
- RabbitMQ's parser (`rabbit_reader.erl`) matches literally:
  - `<<"AMQP", 0, 0, 9, 1>>` → 0-9-1;
  - `<<"AMQP", 1, 1, 0, 9>>` → also treated as 0-9 (it is the 0-9 header);
  - `<<"AMQP", 3, 1, 0, 0>>` → AMQP 1.0 (`?PROTOCOL_ID_SASL` is 3);
  - `<<"AMQP", 0, 1, 0, 0>>` → **refused**, because RabbitMQ requires AMQP 1.0 to run over SASL. It replies `AMQP\x03\x01\x00\x00` and closes.
- **Refusal rule (0-9-1)**: if the server does not recognise the first 5 octets, or does not support the requested version, it writes a *valid* protocol header and closes. It must not just drop the socket. (Same rule in 1.0.)

Server-side niceties worth copying: RabbitMQ also detects `GET ` (an HTTP request) and a TLS ClientHello (`16 03 ..`) on the AMQP port and refuses them gracefully instead of hanging.

---

### 4.2 The handshake, step by step

The spec's own grammar for the connection class:

```
connection        = open-connection *use-connection close-connection
open-connection   = C:protocol-header
                    S:START C:START-OK
                    *challenge
                    S:TUNE C:TUNE-OK
                    C:OPEN S:OPEN-OK
challenge         = S:SECURE C:SECURE-OK
use-connection    = *channel
close-connection  = C:CLOSE S:CLOSE-OK / S:CLOSE C:CLOSE-OK
```

As a sequence with IDs, class 10:

| # | Direction | Method | `classId`/`methodId` | Arguments (in order) |
|---|---|---|---|---|
| 0 | client → server | protocol header (raw, no frame) | — | `AMQP\x00\x00\x09\x01` |
| 1 | server → client | `connection.start` | 10 / 10 | `versionMajor` u8, `versionMinor` u8, `serverProperties` table, `offeredSecurityMechanisms` longstr, `offeredLocales` longstr |
| 2 | client → server | `connection.start-ok` | 10 / 11 | `clientProperties` table, `mechanismName` shortstr, `authenticationResponse` longstr, `localeName` shortstr |
| 2a | (loop) | `connection.secure` / `connection.secure-ok` | 10 / 20, 10 / 21 | `challenge` longstr / `response` longstr — only for challenge-response mechanisms; **not** used by PLAIN |
| 3 | server → client | `connection.tune` | 10 / 30 | `channelMaximum` u16, `frameMaximum` u32, `heartbeatTimeoutSeconds` u16 |
| 4 | client → server | `connection.tune-ok` | 10 / 31 | same three fields |
| 5 | client → server | `connection.open` | 10 / 40 | `virtualHostName` shortstr, `capabilities` shortstr (reserved, send `""`), `insistFlag` bit (reserved, send 0) |
| 6 | server → client | `connection.open-ok` | 10 / 41 | `knownHosts` shortstr (reserved, send `""`) |

Field notes:

- `connection.start.versionMajor`/`versionMinor` for 0-9-1 are **0 and 9** (there is no revision field). RabbitMQ sends whatever version pair the protocol header implied: 0-9-1 header → `0, 9`; the legacy 0-9 header → `0, 9`.
- `serverProperties` is a field table. The spec says it SHOULD contain `product`, `version`, `platform`, `copyright`, `information` and `host`. **Erratum #23: RabbitMQ deliberately does not supply `host`** (it leaks network topology). RabbitMQ's real `server_properties` include `product = "RabbitMQ"`, `version`, `platform`, `information`, and a nested `capabilities` table — e.g. `publisher_confirms = true`, `exchange_exchange_bindings = true`, `basic.nack = true`, `consumer_cancel_notify = true` ([docs: connections → capabilities](https://www.rabbitmq.com/docs/connections)).
- `offeredSecurityMechanisms` is a **space-separated** list in a longstr, e.g. `"PLAIN AMQPLAIN"`.
- `offeredLocales` is likewise space-separated; the server must at least offer `en_US`. RabbitMQ sends `"en_US"`.
- **Capabilities a client should advertise in `clientProperties.capabilities`** to receive RabbitMQ extensions: `publisher_confirms`, `exchange_exchange_bindings`, `basic.nack`, `consumer_cancel_notify`, `connection.blocked`, `consumer_priorities`, `per_consumer_qos`, `direct_reply_to`, `authentication_failure_close`. Without `consumer_cancel_notify` the broker will not send asynchronous `basic.cancel`.
- The client must not exceed the server's proposed limits, and must close without further data if it cannot handle the proposed protocol version.

---

### 4.3 SASL: mechanism names and response bytes

`mechanismName` is a `shortstr`; `authenticationResponse` is a `longstr` holding the mechanism's opaque bytes.

| Mechanism | RabbitMQ status | `authenticationResponse` bytes |
|---|---|---|
| `PLAIN` | Built-in, **enabled by default**, the default for most clients | RFC 4616: `authzid \0 authcid \0 passwd`, sent with an **empty** authzid. RabbitMQ's parser (`extract_elem/1`) requires a leading `0` octet, then the user bytes up to the next `0`, then the password bytes **to the end of the response** (no trailing NUL needed). So user `guest`, password `guest` → `00 67 75 65 73 74 00 67 75 65 73 74` (12 octets). |
| `AMQPLAIN` | Built-in, enabled by default; "non-standard version of PLAIN retained for backwards compatibility"; Qpid heritage | A **field table** (its 4-byte length prefix included) with keys `LOGIN` and `PASSWORD` whose values are string types (RabbitMQ accepts `longstr`, `shortstr` or `binary`). |
| `ANONYMOUS` | Built-in, **enabled by default** in current docs | No credentials; RabbitMQ authenticates as `anonymous_login_user` / `anonymous_login_pass` (both `guest` by default). Docs say remove it in production. |
| `EXTERNAL` | Provided by the `rabbitmq_auth_mechanism_ssl` plugin | Credentials come from an out-of-band source (e.g. the TLS client certificate); the client-supplied password is ignored. The AMQP 1.0 equivalent uses EXTERNAL + SASL INIT with no initial response. |
| `RABBIT-CR-DEMO` | Built-in, **not enabled by default** | Non-standard challenge/response demo; security equivalent to PLAIN. |

RabbitMQ's default `auth_mechanisms` list is `PLAIN`, `AMQPLAIN`, `ANONYMOUS`. Mechanism names are matched exactly (the Erlang registry key is e.g. `<<"PLAIN">>`). `rabbit_auth_mechanism_plain.erl`'s comment notes PLAIN is "as used by the Qpid Java client and our clients. Also, apparently, by OpenAMQ."

**CRAM-MD5 / DIGEST-MD5**: RabbitMQ removed these in the 3.6 era; they do not appear in the current mechanism list. Do not implement them against modern RabbitMQ. If you need a challenge/response mechanism, use the generic `connection.secure`/`secure-ok` exchange.

**Error handling on bad credentials.** With the `authentication_failure_close` capability advertised by the client, RabbitMQ sends a proper `connection.close` with reply code **403 access-refused** and a text like `ACCESS_REFUSED - Login was refused using authentication mechanism PLAIN. For details see the broker logfile.` Without that capability, older behaviour is to simply drop the TCP connection — which is why the capability exists.

---

### 4.4 connection.tune / tune-ok negotiation rules

- The **server proposes**; the **client answers** and must not exceed the proposal (with the 0-means-unlimited caveat).
- RabbitMQ's checks, exactly (`rabbit_reader:validate_negotiated_integer_value/3`, called with `frame_max`/`?FRAME_MIN_SIZE` and `channel_max`/`?CHANNEL_MIN`):
  1. `clientValue != 0 andalso clientValue < minimum` → negotiation failure (reply code 530 `not_allowed`).
  2. `serverValue != 0 andalso (clientValue == 0 orelse clientValue > serverValue)` → negotiation failure (530).
  3. otherwise OK.
- Consequences worth coding in a client:
  - `frameMaximum` you send must be **0 or ≥ 8192** against RabbitMQ.
  - `channelMaximum` you send must be **0 or ≥ 1**.
  - If the server sent a non-zero `channelMaximum`, **do not answer 0** — RabbitMQ rejects it, even though the spec describes 0 as unlimited.
  - Raising the value above the server's is a hard error, and RabbitMQ replies with a `not_allowed` close rather than silently dropping the socket (the spec permits the silent close).
- **What to store:** `negotiatedChannelMaximum`, `negotiatedFrameMaximum`, `negotiatedHeartbeatSeconds`. Treat `0` as "no limit" and clamp nothing else.
- RabbitMQ defaults ([docs: limits](https://www.rabbitmq.com/docs/limits)): `frame_max` default **131072** (128 KiB), `initial_frame_max` (the limit before tuning) **8192**, `heartbeat` default **60 s**, and `max_channels_per_connection` documented default **2047** with 0 meaning "no limit" in the config schema. **Whether the tune frame carries 0 or 2047 has varied; always read the value from the frame rather than hard-coding it.**
- `channel-max` semantics: the largest usable channel number. Channel numbers are 1..`channelMaximum`; **channel 0 is reserved** for connection-level frames. The spec's global binary layout notes "number of channels per connection: 16-bit channel number".
- After `tune-ok`, start the heartbeat timer (send interval = negotiated value / 2). RabbitMQ starts its heartbeater on receiving `tune-ok`.

---

### 4.5 connection.open: virtual hosts

- `virtualHostName` is a shortstr; **default vhost is `/`**.
- An unknown vhost → reply code **402 invalid-path** (hard error, i.e. `connection.close`, then socket close).
- `capabilities` is a reserved shortstr: send `""`. `insist` is a reserved bit: send 0.
- `connection.open-ok` carries `knownHosts` (shortstr, reserved; send `""`).
- Only after `connection.open-ok` is the connection usable for channels. A method on channel 0 before `open-ok`, other than `connection.close`, is a command-invalid (503).

---

### 4.6 Channel lifecycle and channel.flow

Class 20, channel-scoped frames:

| Method | ID | Fields (wire order) |
|---|---|---|
| `channel.open` | 20 / 10 | `outOfBand` shortstr (reserved, `""`) |
| `channel.open-ok` | 20 / 11 | `channelId` longstr (reserved, `""`) |
| `channel.flow` | 20 / 20 | `activeFlag` bit — "pause/restart the flow of content data sent by a consumer" |
| `channel.flow-ok` | 20 / 21 | `activeFlag` bit |
| `channel.close` | 20 / 40 | `replyCode` u16, `replyText` shortstr, `failingClassId` u16, `failingMethodId` u16 |
| `channel.close-ok` | 20 / 41 | *(no fields)* |

- **Opening** a channel is `channel.open` on the `channelNumber` you choose; the reply `channel.open-ok` also arrives on that channel number. The channel is then active.
- **`channel.flow` is effectively dead.** The spec's initial state rule: a new channel is *active* (flow on); a client may open then pause it. **RabbitMQ behaviour**: `channel.flow{active=true}` is answered with `channel.flow-ok{active=true}`; `channel.flow{active=false}` raises **540 not-implemented** (`not_implemented, "active=false"`), which is a hard error and closes the *connection*. RabbitMQ also no longer sends `channel.flow` for back-pressure; it uses TCP back-pressure and `connection.blocked` instead. Implement `flow` in a server as a no-op that echoes `flow-ok`, and do not rely on pausing channels.
- **Channel exceptions** are delivered as `channel.close` on that channel: `replyCode` (the numeric error), `replyText` (human text, RabbitMQ uses e.g. `NOT_FOUND - no queue 'x' in vhost '/'`), and `failingClassId`/`failingMethodId` identifying the method that caused it (RabbitMQ sends `{0,0}` when it cannot attribute the failure). The offending channel is then closed; the client must reply `channel.close-ok`. The connection and all other channels survive.
- **Method-level rules for channel 0** (spec): channel 0 is for connection-class frames only.
- **Unimplemented method** on a channel: RabbitMQ raises **503 command-invalid** ("unimplemented method").
- **Channel state your implementation needs**: `channelClosed`, `channelOpening`, `channelOpen`, `channelClosing`; plus `pendingContentClassId`, `pendingProperties`, `pendingBodyChunks`, `pendingContentKind` for content assembly, `consumerTagMap`, `nextDeliveryTag`, `unacknowledgedDeliveries`.

---

### 4.7 Graceful close and reply codes

**Graceful close** is a symmetric two-step:

```
C: connection.close{replyCode=200, replyText="", classId=0, methodId=0}   -> S: connection.close-ok
S: connection.close{replyCode=320, replyText="...", classId=0, methodId=0}-> C: connection.close-ok
```

- `replyCode` on a *normal* close is **200** (`reply-success`). The spec notes 200 is "reserved for future use — the current protocol design does not use positive confirmation and reply codes are sent only in case of an error", yet the close handshake uses 200 for a clean shutdown. After `close-ok`, the socket is closed. RabbitMQ waits up to 30 s for `close-ok` before dropping the socket (`?CLOSING_TIMEOUT`).
- A channel close is `channel.close`/`channel.close-ok` with the same field shape.

**Reply codes** (constants at the head of the XML spec; `class="hard-error"` / `soft-error`):

| Code | Name | Soft/hard | RabbitMQ closes | Meaning |
|---|---|---|---|---|
| 200 | `reply-success` | — | — | Positive confirmation (used on a normal close handshake). |
| 311 | `content-too-large` | soft | channel | Content larger than the server can accept right now; client may retry later. |
| 312 | `no-route` | soft | channel | **Not in the original spec** (erratum #17). RabbitMQ sends it with `basic.return` for an unroutable `mandatory` publish. |
| 313 | `no-consumers` | soft | channel | `immediate` set and the message can't be delivered to a consumer now. |
| 320 | `connection-forced` | hard | connection | An operator closed the connection. |
| 402 | `invalid-path` | hard | connection | Unknown virtual host. |
| 403 | `access-refused` | soft | channel | No permission, or internal exchange used, or exclusive consumer conflict. |
| 404 | `not-found` | soft | channel | Named entity does not exist. |
| 405 | `resource-locked` | soft | channel | Someone else holds exclusive access. |
| 406 | `precondition-failed` | soft | channel | A precondition failed (e.g. declare with non-equivalent flags, redelivery limit). |
| 501 | `frame-error` | hard | connection | Malformed frame / bad frame end / bad UTF-8 / bad content header class id. |
| 502 | `syntax-error` | hard | connection | Illegal values for fields. **Erratum #18: the spec's "502 channel exception" for an unnamed queue is in fact a connection exception.** |
| 503 | `command-invalid` | hard | connection | Invalid sequence of frames / unimplemented method / non-zero channel on a connection-class frame. |
| 504 | `channel-error` | hard | connection | Channel not correctly opened; channel 0 used for content. |
| 505 | `unexpected-frame` | hard | connection | Frame not expected in the middle of content. |
| 506 | `resource-error` | hard | connection | Server lacked resources. |
| 530 | `not-allowed` | hard | connection | Prohibited by policy (e.g. failed negotiation, access to `amq.*`). |
| 540 | `not-implemented` | hard | connection | Functionality not implemented (`immediate=true`, `channel.flow{active=false}`). |
| 541 | `internal-error` | hard | connection | Internal server error. |

RabbitMQ's soft/hard mapping is `rabbit_framing_amqp_0_9_1:lookup_amqp_exception/1`: the error names with `ShouldClose = true` (hard) are `connection_forced`, `invalid_path`, `frame_error`, `syntax_error`, `command_invalid`, `channel_error`, `unexpected_frame`, `resource_error`, `not_allowed`, `not_implemented`, `internal_error`; everything else is a channel error. An unknown error name is mapped to `internal_error` (541).

---

### 4.8 Heartbeats

A heartbeat is a **frame** with `frameType = 8`, `channelNumber = 0`, `payloadSize = 0`, then `0xCE` — exactly 8 bytes:

```
08 00 00 00 00 00 00 CE
^^ ^^^^^^^^ ^^^^^^^^^^ ^^
|  |        |          frame-end
|  |        payloadSize = 0 (4 octets)
|  channelNumber = 0 (2 octets)
frameType = 8
```

Negotiation and semantics:

- `connection.tune.heartbeat` (server's suggestion, in **seconds**) and `connection.tune-ok.heartbeat` (client's answer). **`0` disables heartbeats, and both peers must agree on 0** to disable them.
- RabbitMQ's documented reconciliation algorithm (used by the Java, .NET and Erlang clients): *"If either value is 0, the greater value of the two is used; otherwise the smaller value of the two is used."* So the negotiated value is `min(server, client)` unless one is 0, in which case `max(server, client)`. RabbitMQ's default suggested value is **60 seconds**.
- **Send at `timeout / 2`.** "Heartbeat frames are sent about every `heartbeat timeout / 2` seconds"; this is the *interval*. After **two missed heartbeats** (i.e. no octets received for two intervals) the peer is considered unreachable and the TCP connection is closed. RabbitMQ docs also warn that values below 5 s cause false positives, and 5–20 s is the recommended range.
- **Any traffic counts.** "Any traffic (e.g. protocol operations, published messages, acknowledgements) counts for a valid heartbeat." Only send a heartbeat frame if nothing else has gone out for longer than one interval.
- Spec §4.2.7: the client should start **sending** heartbeats after it *receives* `connection.tune`, and start **monitoring** after `connection.open`; the server starts sending and monitoring after receiving `connection.tune-ok`. (Erratum #13 notes the spec's wording is confused about who sends `connection.open` — the client does.)
- Heartbeat frames have channel 0; an "invalid" heartbeat is a frame-error (erratum #22 points out that "identify it as a heartbeat and as invalid simultaneously" is incoherent).
- A peer with no heartbeat support **must discard** heartbeat frames silently, not error.

**Where this leaves you.** A live, authenticated connection with open channels and negotiated limits. Next: exchange, binding, queue — *where* a message goes — see §5.

---

