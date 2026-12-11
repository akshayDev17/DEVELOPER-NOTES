# HLD 2 · Communication Paradigms

**Status:** 🟡 written, not fully verified (see the Verification note)

> **Module question:** When two programs must exchange data, which shape of conversation (a request and a reply, a typed remote call, a request the server holds open, a one-way stream, a two-way socket) fits the traffic, and what does each shape do to your servers on the worst day?
> **Cross-cutting threads:** Failure modes · Tradeoff ledger
> **Domain spine:** the concert-ticketing platform (event page, seat inventory, orders, payments, notifications, search). Here: the public API behind the event page, the service-to-service calls between orders, inventory and payments, and the live seat map during an on-sale.
> **Prerequisites:** [HLD 1 · Network Protocols](../01-network-protocols/README.md) (TCP versus UDP, OSI L4 versus L7, HTTP/1.1, HTTP/2, HTTP/3 and QUIC). Course overview: [networking foundations](../README.md). HLD numbers are the module numbers in reading order, 1 to 21.
> **Runnable code:** two Go demos in [code/](code/), standard library only (Go 1.24). From this module's folder: `cd code && go run ./rest-vs-grpc` and `cd code && go run ./websockets-vs-polling`.

This is the second of three networking modules. The first covers the pipe (TCP, UDP, HTTP versions); this one covers the shapes of conversation you put on it; [HLD 3](../03-edge-infrastructure/README.md) covers what sits between the client and your servers. HTTP versions and QUIC are **not** re-surveyed here: the survey lives in [HLD 1](../01-network-protocols/README.md), and this module cites it only where a claim needs it (`rfc9112http11`, `rfc9113http2`).

| Section | Demonstrated in |
| :--- | :--- |
| [§3 gRPC and Protocol Buffers](#3-grpc-and-protocol-buffers) | [code/rest-vs-grpc](code/rest-vs-grpc/main.go): one message as JSON and as a hand-rolled protobuf-style binary encoding |
| [§4 WebSockets](#4-websockets), [§5 SSE](#5-server-sent-events-sse), [§6 polling](#6-short-polling-and-long-polling) | [code/websockets-vs-polling](code/websockets-vs-polling/main.go): one scripted event stream delivered four ways, on a simulated clock |
| [§2 REST](#2-rest) | no demo (a prose-and-table section) |

---

## Contents

1. [Opening scene](#opening-scene--the-ten-oclock-on-sale)
2. [The six shapes at a glance](#1-the-six-shapes-at-a-glance)
3. [REST](#2-rest)
4. [gRPC and Protocol Buffers](#3-grpc-and-protocol-buffers)
5. [WebSockets](#4-websockets)
6. [Server-sent events (SSE)](#5-server-sent-events-sse)
7. [Short polling and long polling](#6-short-polling-and-long-polling)
8. [Choosing a paradigm](#7-choosing-a-paradigm)
9. [Failure modes](#failure-modes)
10. [Worked example: the on-sale](#worked-example-the-on-sale-spine)
11. [Design exercise](#design-exercise)
12. [Where the literature disagrees](#where-the-literature-disagrees)
13. [Sources](#sources)
14. Verification note

---

Failure codes: F1 single point of failure · F2 hot spot · F3 retry storm · F4 cascading failure · F5 split brain · F6 stale or lost write · F7 duplicate or lost message · F8 unbounded growth · F9 time and clock assumptions · F10 silent failure (the table is in [Failure modes](#failure-modes)).

---

## Opening scene — the ten o'clock on-sale

The platform opens sales for a 20,000-seat stadium show at 10:00. The event page keeps its seat map fresh the simple way: every browser calls `GET /events/42/seats` every 2 seconds and redraws. At 09:59 there are 200,000 browsers on the page, and nothing is changing.

At 10:00 seats start selling, about 50 a second. From now on every poll returns a different 20 KB map, so no poll is cheap: 100,000 requests a second hit the seat-inventory service, roughly 2 GB a second leaves it. Inventory slows down.

The browser's fetch gives up after 1 second and retries at once. Each browser now sends one request a second instead of one every two (the retry replaces its next scheduled poll), so the load doubles to 200,000 requests a second, and the abandoned requests are still being worked on by a server that cannot tell nobody is listening.

The orders service calls inventory over gRPC to hold seats and set no deadline, and gRPC's default is none. Orders threads wait. `POST /orders` stops answering, payments (which are only called by orders) go quiet, and fans who see nothing happen mash refresh.

Operations restarts inventory. All 200,000 browsers, retrying in lockstep, find one fresh instance with a cold cache. It falls over again.

> **Failure mode (the module in one line):** choosing how two programs talk by the quiet-network case (one client, instant replies), not by what 200,000 clients, a slow server and a restart do to the requests, the retries and the reconnects.

*The numbers in this scene are assumptions of the worked example below (A1 to A3; the 1 s timeout and 2 s poll interval are ours too). The opening's rates are offered demand, not served load. Units are decimal throughout.*

---

## 1. The six shapes at a glance

**Vocabulary.** A **request/response** exchange is one message from the client and one reply. **Push** means the server sends a message the client did not just ask for; **pull** means the client asks. A **held request** is a request the server has received and deliberately not answered yet. A **connection** is a TCP (or QUIC) connection; on HTTP/1.1 it persists by default and can carry many requests one after another (`rfc9112http11`), so "a request" and "a new connection" are not the same thing. **Per-client held state** is what the server must keep for a client, beyond the transport, while that client is idle (no message is being exchanged; a held request is held state): nothing, a held request, or an open response or socket it pushes on. A persistent HTTP/1.1 connection that is only reused for the next request is transport state and is not counted here. The third column of the table below is the axis that matters most at scale. Each decision below ends with a tradeoff ledger line (*X costs Y; accepted because Z*).

| Shape | Who can send | Server holds per idle client | Rides on | Section |
| :--- | :--- | :--- | :--- | :-: |
| REST (request/response) | client starts every exchange | nothing | HTTP semantics, any HTTP version | [2](#2-rest) |
| gRPC | client starts each call; bidirectional streaming lets both sides send inside the call | nothing between calls; an open HTTP/2 stream while a streaming call runs | HTTP/2 | [3](#3-grpc-and-protocol-buffers) |
| Short polling | client only, repeated on a timer | nothing | plain HTTP requests | [6](#6-short-polling-and-long-polling) |
| Long polling | client sends a request, server answers when it has something | one held request (and its connection) | plain HTTP requests | [6](#6-short-polling-and-long-polling) |
| SSE | server pushes after one client request | one open response | HTTP, `text/event-stream` | [5](#5-server-sent-events-sse) |
| WebSocket | both sides, at any time | one open connection | an HTTP handshake, then WebSocket frames | [4](#4-websockets) |

Each row's claims are developed in the section named in the last column. Three of the six shapes (REST, short polling, and gRPC between calls) hold nothing for an idle client; the other three (long polling, SSE and WebSocket) hold a **thing per client**, which is what makes them behave differently on the disaster path. The gRPC idle cell is an inference from the call model in [§3](#3-grpc-and-protocol-buffers): no call is active between calls.

---

## 2. REST

**Intent.** REST is an **architectural style**: a set of constraints applied to the elements of an architecture, each constraint inducing certain properties (`fielding2000rest`, chapter 5). It is the vocabulary behind the HTTP APIs of browsers, mobile apps and third parties.

**The constraints and what each buys and costs.** The dissertation builds REST by adding constraints one at a time (`fielding2000rest`, chapter 5):

| Constraint | What it gives | What it costs (as the source states it) |
| :--- | :--- | :--- |
| Client–server | portability of the client; the two sides evolve independently | none stated as a trade-off |
| Stateless: every request carries everything needed to understand it, session state stays on the client | visibility, reliability, scalability: a server can free resources between requests | repeated data on every request, and less server control over consistent behaviour across client versions |
| Cache: responses are labelled cacheable or not | fewer interactions, lower average latency | a cache can reduce reliability when its data is stale |
| Uniform interface: identified resources, manipulation through representations, self-descriptive messages, hypermedia as the engine of application state | independent evolvability; simpler architecture | efficiency: data moves in a standard form, not one shaped to the application |
| Layered system | intermediaries (proxies, gateways, shared caches) can be inserted without changing the interface | added overhead and latency |
| Code on demand (optional) | clients can be extended by downloaded code | lower visibility |

**Over HTTP.** The HTTP method definitions give REST its verbs. What the HTTP specification states (`rfc9110semantics`, section 9; `rfc5789patch`):

| Method | Safe | Idempotent | Meaning |
| :--- | :-: | :-: | :--- |
| `GET` | yes | yes | transfer a representation of the resource |
| `PUT` | no | yes | create or **replace** the resource's state with the enclosed representation |
| `DELETE` | no | yes | remove the resource |
| `POST` | no | no | process the enclosed content under the resource's own semantics |
| `PATCH` | no | no | apply a **partial** modification (`PATCH` is "neither safe nor idempotent") |

"Safe" means the client does not request a state change; "idempotent" means that repeating the identical request has the same intended effect on the server as sending it once (`rfc9110semantics`, §9.2.1 and §9.2.2). Mapping `POST`, `GET`, `PUT`/`PATCH` and `DELETE` to create, read, update and delete is a common convention, not something the specification states.

**Caching and revalidation.** Of the methods the specification defines, it gives caching semantics to `GET`, `HEAD` and `POST`, and notes that the overwhelming majority of caches support only `GET` and `HEAD` (`rfc9110semantics`, §9.2.3). A cached response is reusable while it is fresh; `max-age=N` says the response is stale after `N` seconds (`rfc9111caching`, §5.2.2.1). A client that holds a stored representation can send its entity tag (the server's version identifier for a representation) in `If-None-Match`; if it still matches, the server answers `304 Not Modified`, which carries no content (`rfc9110semantics`, §13.1.2, §15.4.5, §8.8.3). This is why the event page, which is read-heavy, belongs in REST: its `GET` can be cached at every layer ([HLD 3](../03-edge-infrastructure/README.md), [HLD 5](../../scalability-building-blocks/02-distributed-caching/README.md)).

**Why it gets chatty.** Statelessness repeats data on every request (`fielding2000rest`, §5.1.3), and a client that needs `N` resources makes `N` requests unless the API offers a composed one. Over HTTP/2 those requests can share one connection (`rfc9113http2`; surveyed in [HLD 1](../01-network-protocols/README.md)), so the cost shifts from connections to per-request overhead.

```mermaid
sequenceDiagram
    participant C as Browser
    participant E as Cache or edge
    participant O as Event page backend
    C->>E: GET /events/42  (If-None-Match: "v7")
    E-->>C: 304 Not Modified  (no body)
    C->>E: POST /orders
    E->>O: POST (never answered from cache)
    O-->>E: 201 Created
    E-->>C: 201 Created
```

### Rules people get wrong

* **"REST means JSON over HTTP with the verbs."** The originator of the term says an HTTP API that is not driven by hypertext is not REST (`fielding2008hypertext`; see [Where the literature disagrees](#where-the-literature-disagrees)). In an interview say "a resource-oriented HTTP API"; say "REST" when you mean the constraints.
* **"`PUT` updates a field."** `PUT` replaces the target's state with the enclosed representation (`rfc9110semantics`, §9.3.4). A partial body sent with `PUT` overwrites everything else. Partial change is `PATCH`, which RFC 5789 describes as neither safe nor idempotent, while noting that "a PATCH request can be issued in such a way as to be idempotent" (`rfc5789patch`).
* **"Stateless means the system keeps no state."** The constraint is about the exchange: the server keeps no per-client context between requests, and session state lives on the client (`fielding2000rest`, §5.1.3). Orders still live in a database.
* **"A `GET` can do anything as long as it works."** A safe method is read-only from the client's point of view; automated crawlers, link checkers and prefetchers issue `GET` on every link. The spec says that when a URL's parameters select an unsafe action, such as `page?do=delete`, "the resource owner MUST disable or disallow that action when it is accessed using a safe request method", so `GET /orders/9?do=cancel` must not cancel anything (`rfc9110semantics`, §9.2.1).
* **"Retrying a failed `POST` is harmless."** A client SHOULD NOT automatically retry a non-idempotent method unless it knows the request is idempotent or can tell it was never applied, and a proxy MUST NOT (`rfc9110semantics`, §9.2.2). A `POST /orders` retried after a timeout can create two orders (F7). The idempotency machinery that fixes this is owned by [HLD 13](../../asynchronous-processing/02-delivery-semantics/README.md).

> **Tradeoff (the ledger entry):** REST costs a request per resource, text on the wire and a weaker typed contract; accepted because every browser, proxy, cache and third party already speaks it, and statelessness lets any instance serve any request.

---

## 3. gRPC and Protocol Buffers

**Intent.** gRPC lets a client call a method on a server on another machine as if it were a local object: you define a **service** (methods, their parameters and return types), the server implements it, and the client holds a **stub** with the same methods (`grpcdocs2026concepts`). By default it uses Protocol Buffers as both its interface definition language and its message format (`grpcdocs2026intro`). It runs on HTTP/2: each call is an HTTP/2 `POST` whose `content-type` is `application/grpc`, messages travel length-prefixed in `DATA` frames, and the call's status arrives in trailers (headers sent after the body) (`grpcdocs2026http2`).

**Four kinds of call** (`grpcdocs2026concepts`): *unary* (one request, one response), *server streaming* (one request, a stream of responses), *client streaming* (a stream of requests, one response), *bidirectional streaming* (two independent streams). gRPC guarantees message order **within one call**.

```mermaid
sequenceDiagram
    participant O as Orders (client stub)
    participant I as Inventory (server)
    Note over O,I: one HTTP/2 connection, one stream per call
    O->>I: HoldSeat(seat A12)  timeout 800 ms
    I-->>O: response + status OK (trailers)
    O->>I: WatchSeats(event 42)  server streaming
    I-->>O: update 1
    I-->>O: update 2
    I-->>O: status OK (trailers)
```

### What Protocol Buffers puts on the wire

You declare a message once in a `.proto` file with **numbered fields**. A serialized message is a sequence of **records**, each a key and a value. The key is a varint equal to `(field_number << 3) | wire_type`; the wire types used here are `VARINT` (0, for integers), `I64` (1, a fixed 8 bytes, for `double`) and `LEN` (2, a length prefix then bytes, for strings and nested messages) (`protobufdocs2026encoding`). A **varint** stores an unsigned integer in 7-bit groups, least significant first, with the high bit of each byte meaning "more follows", so values below 128 take one byte (`protobufdocs2026encoding`). A repeated field whose type cannot be packed (strings, messages) is written as one record per element (`protobufdocs2026encoding`).

The [demo](code/rest-vs-grpc/main.go) uses this schema, written out by hand: `int64 id = 1; string name = 2; double price = 3; repeated string tags = 4;`. Its binary encoding of `{id 42, name "Laptop", price 899.99, tags ["electronics","sale"]}` printed `082a12064c6170746f701952b81e85eb1f8c40220b656c656374726f6e696373220473616c65` (**given**, demo output). Reading it with the rules above, record by record:

| Bytes (hex) | Key | Meaning | Count |
| :--- | :--- | :--- | :-: |
| `08` `2a` | `08` = (1 << 3) \| 0: field 1, `VARINT` | `2a` = 42 | 2 B |
| `12` `06` `4c6170746f70` | `12` = (2 << 3) \| 2: field 2, `LEN` | length 6, then "Laptop" | 8 B |
| `19` `52b81e85eb1f8c40` | `19` = (3 << 3) \| 1: field 3, `I64` | the 8 bytes of the double 899.99 | 9 B |
| `22` `0b` `656c656374726f6e696373` | `22` = (4 << 3) \| 2: field 4, `LEN` | length 11, then "electronics" | 13 B |
| `22` `04` `73616c65` | field 4 again | length 4, then "sale" | 6 B |

The total is 2 + 8 + 9 + 13 + 6 = **38 bytes** (**derived**; the demo printed 38). The same message as JSON, `{"id":42,"name":"Laptop","price":899.99,"tags":["electronics","sale"]}`, is **70 bytes** (**given**, demo output). The binary form is 38/70 = 54.3% of the JSON, 45.7% smaller (**derived**; the demo printed `54.3%` and `45.7% smaller`). The names `id`, `name`, `price` and `tags` are not on the wire at all: the schema supplies them, which is the whole trade (`protobufdocs2026encoding`).

What this demo does and does not show. It uses a **hand-rolled** encoder that follows the documented record layout; it was not compared byte for byte with the official library's output. It measures **size for one message**, not parse time, CPU, or headers. The official overview calls Protobuf "like JSON, except it's smaller and faster" without giving a figure (`protobufdocs2026overview`), so this module states no general speed-up factor. The demo's transfer line (1,000 copies over a 1 MB/s link: 70,000 B in 70.00 ms against 38,000 B in 38.00 ms, a 1.84× ratio) is plain division, `bytes ÷ 10^6 B/s` (**derived**), and ignores latency, framing and headers.

### Evolving a schema without breaking callers

Clients and servers are never updated at exactly the same time, even when you try, and one of them may be rolled back, so you cannot assume a breaking change is safe because both sides "ship together" (`protobufdocs2026practices`). The documented rules:

* **never reuse a field number**, even for a field you think nobody uses: serialized messages may sit in logs and old code may still run;
* **reserve** the number (and name) of a deleted field so nobody reuses it later (`reserved 2, 3;`);
* **do not change a field's type**; it breaks deserialization (`protobufdocs2026practices`).

Followed, old code reads new messages ignoring the new fields, and new code reads old messages with defaults for the absent ones (`protobufdocs2026overview`).

### Deadlines, retries and what "failed" means

In this module a **deadline** is the point in time by which a call must finish, and a **timeout** is the duration from the start of the call. The budget in [the worked example](#worked-example-the-on-sale-spine) states timeouts (durations).

* **There is no default deadline.** The guide says "by default, gRPC does not set a deadline which means it is possible for a client to end up waiting for a response effectively forever", and that you "should always explicitly set a realistic deadline" (`grpcdocs2026deadlines`). This is the second half of the opening scene.
* **Deadlines propagate as durations.** When a server calls another server, some implementations carry the caller's deadline forward automatically (on by default in Java and Go, to be enabled in C++); because clocks on two machines may disagree, gRPC converts the deadline into a timeout with the elapsed time already deducted (`grpcdocs2026deadlines`). This is an F9 guard: a time assumption (the two clocks agree) removed by design.
* **`DEADLINE_EXCEEDED` does not mean "did not happen".** The status table says that for operations that change state it "may be returned even if the operation has completed successfully" (`grpcdocs2026status`). Client and server decide the outcome of a call independently, and their conclusions may differ (`grpcdocs2026concepts`). A timed-out `Charge` may have charged the card (F7).
* **Retries are enabled, but no retry policy is on by default.** Without one, only calls that failed from low-level races and that gRPC is certain no server processed are retried ("transparent retry"). A configured policy sets `maxAttempts`, an exponential backoff (`initialBackoff`, `backoffMultiplier`, `maxBackoff`) and retryable status codes, with ±20% jitter (a random spread) on the delay; **retry throttling** keeps a per-server token count (`maxTokens`, `tokenRatio`), where a failed call subtracts 1, a successful call adds `tokenRatio`, and retries pause while the count is below half of `maxTokens` (`grpcdocs2026retry`). Once the response headers arrive, the call is committed and is not retried. The algorithms in general (backoff, jitter, budgets) are owned by [HLD 15](../../resiliency-reliability-observability/01-resilience-patterns/README.md); the deadline budget in [the worked example](#worked-example-the-on-sale-spine) uses assumptions of ours, and its retry settings are this module's choice, starting from the guide's example values.

### Where gRPC does not fit

* **Browsers.** gRPC-Web clients reach gRPC services through a special proxy (the gRPC-Web README uses Envoy) and support unary calls and server streaming; **client streaming and bidirectional streaming are not supported** (`grpcwebdocs2026readme`). That is the limit behind the usual "gRPC is for internal calls" rule.
* **Large payloads.** Protobuf "tends to assume that entire messages can be loaded into memory at once"; the documentation says the format suits messages "up to a few megabytes in size" and, for larger data, suggests a different solution, because serialized copies can cause "surprising spikes in memory usage" (`protobufdocs2026overview`).
* **Load balancing.** gRPC puts many calls on one HTTP/2 connection. The gRPC project's balancing write-up says a transport-level (L4) balancer copies HTTP/2 frames between one client connection and one backend connection, whereas an application-level (L7) balancer parses HTTP/2 and "can distribute the streams from one client among multiple backends", and recommends application-level balancing when RPC load varies a lot among connections (`grpcblog2017balancing`). The inference for the ticketing platform: an L4 balancer in front of inventory spreads *connections*, so one chatty orders instance can pin its load on one inventory instance (F2). Balancer behaviour is owned by [HLD 4](../../scalability-building-blocks/01-load-balancing/README.md).
* **Long-lived streams use stream slots.** A peer limits concurrent streams with `SETTINGS_MAX_CONCURRENT_STREAMS`, and open or half-closed streams count toward it (`rfc9113http2`, §5.1.2). One server-streaming call per subscriber consumes one slot each for as long as it is open.

### Rules people get wrong

* **"gRPC is faster because it is binary."** Binary encoding makes this message 45.7% smaller; how much that matters depends on the schema, and the bytes are only part of the cost. The demo cannot support a latency claim, and no located source gives a general factor.
* **"Typed contracts fail at compile time, so mismatches cannot reach production."** Generated stubs are checked at compile time against *one* `.proto`. Two deployed services compiled against different versions of it talk anyway, because deploys are never simultaneous (`protobufdocs2026practices`); what protects you is the compatibility rules above, not the compiler.
* **"The framework will time the call out."** It does not, by default (`grpcdocs2026deadlines`).
* **"`DEADLINE_EXCEEDED` is safe to retry."** Not for a call that changes state, unless it is idempotent ([HLD 13](../../asynchronous-processing/02-delivery-semantics/README.md)).
* **"gRPC replaces WebSockets in the browser."** gRPC-Web has no client streaming and no bidirectional streaming (`grpcwebdocs2026readme`).

> **Tradeoff (the ledger entry):** gRPC costs a binary format you cannot read on the wire, schema discipline (numbered fields, reserved numbers) and a proxy for browsers; accepted for internal service-to-service calls because the contract is explicit, calls are multiplexed, and deadlines and retries are first-class.

---

## 4. WebSockets

**Intent.** WebSocket gives a client and a server **one two-way channel** in which "each side can, independently from the other, send data at will" (`rfc6455websocket`, §1.2). It exists because bidirectional web applications had been built on HTTP polling, which the RFC describes as forcing the server to use "a number of different underlying TCP connections for each client" and as having "a high overhead", since each client-to-server message carries an HTTP header (`rfc6455websocket`, §1.1).

**The handshake.** The client sends an HTTP/1.1 `GET` with `Upgrade: websocket`, `Connection: Upgrade`, a random `Sec-WebSocket-Key`, and an `Origin` header; the server replies `101 Switching Protocols` with a `Sec-WebSocket-Accept` derived from the key (`rfc6455websocket`, §1.2). After that the TCP connection carries WebSocket **frames**, not HTTP. Data moves as **messages**, each one or more frames; a frame is a text frame (opcode `0x1`), a binary frame (`0x2`) or a control frame: Close (`0x8`), Ping (`0x9`), Pong (`0xA`) (`rfc6455websocket`, §5.2, §5.5). A Ping "may serve either as a keepalive or as a means to verify that the remote endpoint is still responsive" (§5.5.2). HTTP/2 has no `Upgrade` or `101`, so WebSocket over HTTP/2 uses an extended `CONNECT` that turns one HTTP/2 stream into the WebSocket (`rfc8441websocket`, §1).

```mermaid
sequenceDiagram
    participant C as Browser
    participant S as Chat server, illustrative
    C->>S: GET /chat  Upgrade: websocket  Origin: https://tickets.example
    S-->>C: 101 Switching Protocols
    C->>S: text frame (message)
    S-->>C: text frame (message)
    S-->>C: Ping
    C->>S: Pong
    Note over C,S: connection drops (abnormal closure)
    C->>S: reconnect after a random delay, then back off
```

### What the server pays

**One open connection per client**, for as long as the client is connected. The RFC notes there is no limit on how many WebSocket connections a client may open to one host, and that servers can refuse hosts with an excessive number or disconnect resource-hogging connections under load (`rfc6455websocket`, §4.1). A server therefore needs a per-client and per-IP policy of its own. The demo shows the connection count and nothing else: SSE and WebSocket each print `opened=1`, short polling `opened=8`, long polling `opened=7` over the same six events (**given**, demo output; see [§6](#6-short-polling-and-long-polling) for why long polling shows 7).

**Fanning out to the right node.** A WebSocket is one TCP connection to **one** node, so a message for client B reaches B only if it arrives at the node that holds B's connection. A deployment of several nodes therefore needs two things, as the Socket.IO documentation puts it: load balancing so that every request of a session reaches the process that owns it, and **forwarding messages between servers** (`socketiodocs2026nodes`). The document lists three ways to make every request of a session reach its owning process: sticky sessions, disabling HTTP long-polling, and client-side load balancing. It notes that Socket.IO "could technically work without sticky sessions by synchronizing the session state between servers" (`socketiodocs2026nodes`). Inference: for a pure WebSocket connection there is no later request to route, so the stickiness question applies only to fallback transports. For the cross-node forwarding, a common tool is Redis Pub/Sub, whose delivery is **at-most-once**: if the subscriber cannot handle a message, for example "due to an error or a network disconnect", "the message is forever lost"; Redis Streams persist messages and support at-least-once (`redisdocs2026pubsub`). A node that loses its bus connection therefore silently misses messages (F7) unless clients can resynchronise (Decision 3 of the [worked example](#worked-example-the-on-sale-spine) gives the snapshot-and-gap design that SSE uses; a WebSocket design needs the same path). Delivery semantics are owned by [HLD 13](../../asynchronous-processing/02-delivery-semantics/README.md); brokers by [HLD 12](../../asynchronous-processing/01-message-brokers/README.md).

### The reconnect storm

When a connection closes abnormally, the RFC says reconnecting may be right if the cause was transient, but if every client "immediately and persistently tries to reconnect" the server "may experience what amounts to a denial-of-service attack by a large number of clients trying to reconnect", and recovery becomes much harder (`rfc6455websocket`, §7.2.3). It therefore says clients SHOULD back off: the first attempt delayed by a **random** amount (a value between 0 and 5 seconds is called "reasonable", and left to the client to choose), later attempts delayed longer with something like truncated binary exponential backoff (`rfc6455websocket`, §7.2.3). The 0 to 5 seconds is the RFC's example, not a requirement; Decision 3 uses its own 0 to 10 s window for SSE. This is the F3 guard for every held-connection shape in this module; the general algorithms are owned by [HLD 15](../../resiliency-reliability-observability/01-resilience-patterns/README.md).

### Rules people get wrong

* **"WebSocket is HTTP."** Only the handshake is HTTP. After the `101` the bytes are WebSocket frames, so any L7 proxy in the path must understand the upgrade, and an L7 balancer sees one long request, not many (see [HLD 4](../../scalability-building-blocks/01-load-balancing/README.md)).
* **"Any web page can't hurt my socket server."** The handshake can carry cookies (`rfc6455websocket`, §1.2), and a page on any origin can ask the browser to open the socket. The RFC says servers that are not meant to take input from any web page SHOULD check the `Origin` header and answer `403 Forbidden` otherwise (§10.2). Skipping the check lets a malicious page talk to your server as the logged-in visitor (inference from the two sentences).
* **"WebSocket guarantees delivery."** Within one connection TCP delivers in order; across a reconnect nothing is replayed. Inference from reading the protocol: RFC 6455 defines frames, close and ping, but no acknowledgement or resume mechanism, so any "missed message" recovery is yours to build.
* **"The browser will slow a fast server down for you."** The browser `WebSocket` interface does not support backpressure: when messages arrive faster than the application handles them it will fill memory, or peg the CPU, or both (`mdn2026websockets`). The unbounded-growth failure (F8) is yours to cap, for example by sending a slow client a snapshot instead of an ever-longer queue.
* **"WebSocket is the modern answer to everything real-time."** If only the server talks, SSE needs no handshake protocol, no frame layer and no `Origin` policy ([§5](#5-server-sent-events-sse)).

> **Tradeoff (the ledger entry):** WebSocket costs a held connection per client, a second protocol on the wire (frames, ping, close, origin checks) and cross-node fan-out you must build; accepted when both sides really send and must send immediately.

---

## 5. Server-sent events (SSE)

**Intent.** SSE is **one-way push over plain HTTP**: the browser opens an `EventSource` on a URL, the server answers with `Content-Type: text/event-stream` and keeps the response open, writing events as it has them (`whatwgdocs2026sse`, §9.2).

**The wire format.** An event is lines of `field: value`, ended by a blank line. The fields are `data`, `event` (the event type, default `message`), `id` and `retry`; a line starting with `:` is a comment; the stream is always decoded as UTF-8 (`whatwgdocs2026sse`, §9.2.1, §9.2.5). Binary data must be encoded as text.

```text
: keep-alive comment
id: 1041
event: seat
data: A12 held

id: 1042
event: seat
data: A13 sold
```

This is the unbatched form, one id per change. Decision 2(c) batches changes into flushes, with one id per flush.

**Reconnection.** If the connection ends, the browser waits the stream's **reconnection time**, which starts as an implementation-defined value "probably in the region of a few seconds" and which the server can change with `retry:`; it then reconnects, sending the last received `id` in a `Last-Event-ID` request header (`whatwgdocs2026sse`, §9.2.2, §9.2.3, §9.2.4). The spec allows an exponential backoff after a failed attempt but does not require one. A server can stop the client from reconnecting by answering `204 No Content` (§9.2.1).

```mermaid
sequenceDiagram
    participant B as Browser (EventSource)
    participant S as Server
    B->>S: GET /events/42/live
    S-->>B: 200 text/event-stream
    S-->>B: id 1041, data A12 held
    S-->>B: id 1042, data A13 sold
    Note over B,S: connection drops
    B->>S: GET /events/42/live  Last-Event-ID: 1042
    S-->>B: events after 1042, if the server keeps them
```

### What the spec does not give you

* **Replay is the server's job.** The spec defines the `Last-Event-ID` header as the client reporting its last id "to the server when the user agent is to reestablish the connection" (`whatwgdocs2026sse`, §9.2.4); it does not say the server resends anything. Inference: whether missed events come back depends entirely on whether your server stored them.
* **A failed reconnect can end the stream.** If a response has a status other than `200`, or a `Content-Type` other than `text/event-stream`, the user agent *fails the connection* and "does not attempt to reconnect" (`whatwgdocs2026sse`, §9.2.2, §9.2.3). A `503` from an overloaded balancer therefore ends an `EventSource` for good; the `error` event fires, and your client code must create a new one (with backoff). This is an F10 trap: the page just stops updating.
* **Proxies are not guaranteed to behave.** The spec warns that legacy proxies drop HTTP connections after a short timeout, so authors can send a comment line "every 15 seconds or so", and that HTTP chunking done by a layer unaware of the timing can hurt reliability (`whatwgdocs2026sse`, §9.2.7).
* **Connection limits, on HTTP/1.1.** Without HTTP/2, browsers cap open connections per browser and domain at a low number (`mdn2026sse` says 6, and that the issue is "Won't fix" in Chrome and Firefox), shared across all tabs; with HTTP/2 the number of simultaneous streams is negotiated and defaults to 100 (`mdn2026sse`). The spec makes the same point about several pages with an `EventSource` to one domain (`whatwgdocs2026sse`, §9.2.7).
* **Headers and method.** `new EventSource(url, {withCredentials})` takes no header argument (`whatwgdocs2026sse`, §9.2.2). Inference: you cannot set an `Authorization` header on it; authentication rides on cookies (`withCredentials`) or on the URL.

### Rules people get wrong

* **"SSE never loses an event: it resumes from the last id."** The id is only a *report* from the client (see above). Resumption exists only if you build a bounded buffer keyed by event id and decide what to send when the gap is too old.
* **"It is plain HTTP, so every proxy passes it."** Plain HTTP, yes; a streamed response, no guarantee. Send periodic comments, turn off buffering where the spec warns, test through your real proxy chain.
* **"A client can send things on the same SSE connection."** It cannot. The usual pairing is SSE down and ordinary `POST` requests up, which is how the seat map works in [the worked example](#worked-example-the-on-sale-spine).
* **"The browser handles every reconnect."** It handles *dropped connections*; it does not handle error responses ([above](#what-the-spec-does-not-give-you)).

> **Tradeoff (the ledger entry):** SSE costs a held response per client, text-only events and a replay mechanism you build yourself; accepted for server-to-client feeds because it is plain HTTP with automatic reconnection and event ids built in, with no second protocol.

---

## 6. Short polling and long polling

**Definitions** (`rfc6202polling`, §2.1). With **short polling** a client sends regular requests, each one tries to "pull" any available data, and if there is none the server returns an empty response and the client waits before asking again. With **long polling** the server "responds to a request only when a particular event, status, or timeout has occurred", and the client typically sends a new request straight away, so that at any time the server holds an open request it can answer when something happens.

**What the source says each costs** (`rfc6202polling`, §2.1, §2.2):

* Short polling's server and network cost "strongly depend on the acceptable latency": when the acceptable latency is low (seconds), polling "can cause an unacceptable burden on the server, the network, or both".
* Long polling's latency: after a long-poll response the server must wait for the next request before it can send another message, so the **average latency is close to one network transit, but the maximal latency is over three transits** (response, next request, response), more under packet loss.
* Long polling's held resources: each client needs a TCP connection and an HTTP request held open; per-connection cost is usually small, but "the resources allocated to HTTP requests can be significant", and the number of outstanding requests "can be limited on some gateways, proxies, and servers".
* Under load, queued events can be delivered in one response ("graceful degradation").
* **Timeouts:** the browser default is 300 seconds, but most infrastructure has shorter timeouts; "generally 30 seconds is a safer value" than the 120 seconds that worked in some experiments (`rfc6202polling`, §5.5). Suppress caching: set `Cache-Control: no-cache` (§5.6).
* **Connections can be reused.** "Both polling mechanisms work well with persistent HTTP connections that can be reused for many poll requests" (`rfc6202polling`, §2.2); HTTP/1.1 connections persist by default (`rfc9112http11`, §9.3).

```mermaid
sequenceDiagram
    participant C as Client
    participant S as Server
    Note over C,S: short polling, every 5 time units
    C->>S: poll at t=0
    S-->>C: nothing new
    C->>S: poll at t=5
    S-->>C: event from t=2  (latency 3)
    Note over C,S: long polling
    C->>S: request (held)
    Note over S: event happens at t=2
    S-->>C: response with the event
    C->>S: new request (held)
```

### The demo, and what its numbers mean

The [demo](code/websockets-vs-polling/main.go) delivers one scripted stream of 6 events (at t = 2, 7, 11, 14, 23, 27) four ways, on an integer clock (one unit = one second) with no network delay. Short polling is run with an interval of 5, long polling with a 30-unit hold, and the clock horizon is 35.

| Paradigm | Avg latency (units) | Connections or requests | What it is, in this model |
| :--- | :-: | :-: | :--- |
| Short polling | 2.67 | 8 | 8 polls (t = 0, 5, …, 35); **3 of 8 returned nothing** |
| Long polling | 0.00 | 7 | 6 answered requests plus 1 still held at the end |
| SSE | 0.00 | 1 | one connection |
| WebSocket | 0.00 | 1 | one connection |

(**given**, demo output.) The short-polling latency is the six individual latencies 3, 3, 4, 1, 2, 3, which sum to 16, and 16 ÷ 6 = 2.67 (**derived**). For events spread evenly in time the *expected* wait is half an interval, 5 ÷ 2 = 2.5 units, and the worst case a full interval (**derived**; assumes an instant poll response and evenly spread events; the demo's six events give 2.67). The long-polling "7" counts six requests that were answered with an event and one request still held when the script ends; the demo's final request would only end at its 30-unit timeout, at t = 57.

**What the zeros mean.** The 0.00 for long polling, SSE and WebSocket is **a property of the model**: events are delivered at the instant they happen, with no network transit and no gap between a long-poll response and the next request. The source says real long polling averages about one transit and can exceed three (`rfc6202polling`, §2.2). The demo shows the *shape* (short polling pays up to an interval; push shapes do not), not real latencies. The demo models short polling as a fresh connection per poll, the worst case; persistent connections avoid that cost (`rfc6202polling`, §2.2). Its poll semantics: each poll returns the events since the previous poll, and an event at the same instant as a poll is visible to it. The three empty polls are at t = 0, 20 and 35. The event at t = 14 is delivered at t = 15 because the poll at t = 15 is the first one after it. The long-polling demo sends its first request at t = 0.

### Polling at the scale of the web

Fielding's dissertation is explicit that the pull style trades efficiency for scale: components in REST usually pull; "although this is less efficient when viewed as a single client wishing to monitor a single resource, the scale of the Web makes an unregulated push model infeasible" (`fielding2000rest`, §5.4). A pulled response is a normal HTTP response, so it can be cached and shared: a shared cache that holds a fresh copy answers every client without troubling the origin (`rfc9111caching`, §5.2.2.1 and the HTTP caching model). That is the design alternative to push for something that thousands of people watch identically, such as the seat map: see [the worked example](#worked-example-the-on-sale-spine). It does not work for per-user data.

### Rules people get wrong

* **"Long polling has zero latency."** The source gives one transit on average and over three at worst, because of the gap between a response and the next request (`rfc6202polling`, §2.2).
* **"Every poll opens a new TCP connection."** Persistent connections are the default in HTTP/1.1 and polling works well on them (`rfc9112http11`, §9.3; `rfc6202polling`, §2.2). The real per-poll cost is the request and its headers, and the work behind the request.
* **"Polling is mostly empty, so conditional `GET` fixes it."** Only while changes are rare. In the on-sale, 50 changes a second against a 2-second poll means every poll sees changes (see the worked example); a `304` helps off-peak and not at the peak.
* **"Set the long-poll timeout as high as possible."** The source says 30 seconds is safer than the 120 seconds that worked in some experiments (`rfc6202polling`, §5.5). The source also says a timeout set too high can draw a `408` from the server or a `504` from a proxy (§5.5).
* **"Retry on timeout is free."** Retrying immediately doubles the request rate (opening scene), and the abandoned request may still be running (F3, F4).

> **Tradeoff (the ledger entry):** polling costs latency (short) or held requests and re-request gaps (long) and a request rate proportional to clients ÷ interval; accepted when the data is shared and cacheable, or updates are rare, because it needs nothing but HTTP and holds nothing per idle client.

---

## 7. Choosing a paradigm

```mermaid
flowchart TD
    S["Two programs must exchange data"] --> A{"Does the client need to be told things the moment they happen?"}
    A -->|"no, client asks when it wants"| R{"Who is the caller?"}
    R -->|"browsers, mobile apps, third parties"| REST["Resource-oriented HTTP API, cacheable GET"]
    R -->|"your own services, typed contract, deadlines"| GRPC["gRPC unary"]
    A -->|"yes, and push works in the path"| B{"Does the client also send, as often and as fast, on the same channel?"}
    B -->|"yes, both directions"| WS["WebSocket"]
    B -->|"no, server to client only"| C{"Is the data identical for many clients and a few seconds old is fine?"}
    C -->|"yes"| PC["Short poll a cached resource"]
    C -->|"no"| SSE["SSE, with REST for client actions"]
    A -->|"yes, but push is blocked or an old client must be supported"| LP["Long polling, 30 s hold"]
```

Between your own services the flowchart's client question does not apply: choose gRPC, with bidirectional streams where both services must send.

| Signal in the requirements | Choose | Not this, because |
| :--- | :--- | :--- |
| public API, browsers, third parties, read-heavy pages | resource-oriented HTTP API with cacheable `GET` | gRPC needs a proxy and has no client streaming in browsers (`grpcwebdocs2026readme`) |
| service to service inside the platform, typed contract, deadlines | gRPC (bidirectional streams where both services must send) | REST: a request per resource; the HTTP semantics cited here define no deadline propagation (inference) |
| both sides push at will (chat, collaborative editing) | WebSocket | SSE cannot send; two-way polling needs a request per direction |
| server pushes updates, client acts through ordinary requests | SSE | WebSocket: a second protocol and an `Origin` policy for no gain |
| many clients, identical data, a few seconds of staleness is acceptable | short polling of a cached `GET` | push: a held connection per client and per-client fan-out |
| push is blocked in the path, or an old client must be supported | long polling | short polling with a 2 s interval (average wait 1 s, derived) needs 200,000 ÷ 2 = 100,000 requests/s |

Two combinations are worth recognising. **SSE down plus REST up** covers most "live feed with actions" screens (the seat map). **A small push that says "something changed" plus a cached `GET`** keeps the payload in the cacheable path. Both are this module's synthesis, not named in a source.

> **Tradeoff (the ledger entry):** choosing per traffic shape instead of one paradigm everywhere costs several protocols to operate, monitor and secure; accepted because each paradigm holds a different thing per client and fails differently under the same incident.

---

## Failure modes

The course-wide codes F1 to F10 are this course's own taxonomy, listed in the Unsupported entry of the [Sources](#sources).

| Code | Where it appears here | Symptom on the on-sale | Guard |
| :-: | :--- | :--- | :--- |
| F1 | one fan-out bus carrying every seat update | its restart blinds every connected map | resync-from-snapshot path; more than one bus node ([HLD 11](../../distributed-systems-theory/03-distributed-transactions-consensus/README.md) for coordination) |
| F2 | an L4 balancer may pin a busy orders instance's gRPC calls on one inventory instance (inference from `grpcblog2017balancing`) | one inventory pod saturates while others idle | L7 balancing or client-side balancing ([HLD 4](../../scalability-building-blocks/01-load-balancing/README.md)) |
| F3 | immediate retry after a poll timeout; every client reconnecting at once after a drop (`rfc6455websocket` §7.2.3) | the restarted service is knocked over again | randomised first delay, then exponential backoff ([HLD 15](../../resiliency-reliability-observability/01-resilience-patterns/README.md)); gRPC retry throttling (not configured in the chosen policy) |
| F4 | gRPC call with no deadline; slow dependency holds orders threads (`grpcdocs2026deadlines`) | `POST /orders` hangs, payments starve | deadline on every call, propagated downstream |
| F6 | the seat map lags by its staleness bound (≤ 0.5 s plus transit in design (c)); an SSE client missed events across a reconnect | a fan clicks a seat shown free that has sold | the server's `POST /holds` is authoritative and returns a conflict; resync on gap |
| F7 | a pub/sub bus that is at-most-once, as Redis Pub/Sub is, drops a seat update (`redisdocs2026pubsub`); `DEADLINE_EXCEEDED` after a charge succeeded (`grpcdocs2026status`); a retried `POST /orders` | map shows a stale seat; double charge or double order | event ids and gap detection; idempotency keys ([HLD 13](../../asynchronous-processing/02-delivery-semantics/README.md)) |
| F8 | a slow WebSocket client's buffer (`mdn2026websockets`); an SSE replay buffer with no cap | memory grows until the node dies | bounded ring buffer; drop slow clients to a snapshot |
| F9 | absolute deadlines compared across machines with unsynchronised clocks | calls cut short or kept alive wrongly | gRPC propagates the remaining *timeout* (`grpcdocs2026deadlines`) |
| F10 | `EventSource` stops after a non-200 reply (`whatwgdocs2026sse` §9.2.3); a proxy buffers or times out a stream | the map silently freezes | watch the `error` event and recreate after a random delay if the stream closed; answer 200, never 503, while the bus is down; periodic comment lines |

F5 (split brain) is not owned by this module: nothing here replicates state; see [HLD 9](../../distributed-systems-theory/01-fundamental-theorems/README.md) and [HLD 11](../../distributed-systems-theory/03-distributed-transactions-consensus/README.md).

---

## Worked example: the on-sale (spine)

**The setup.** A 20,000-seat show goes on sale at 10:00. The platform has the event page, seat inventory, orders, payments, notifications and search. This module decides four conversations: the event page and search, the live seat map, its failure behaviour, and the orders chain.

**Every number below is labelled.** "Given" is from a cited source or from a demo run in this module; "derived" shows its arithmetic; "assumption (ours)" is invented for this example and is not a measurement.

| Label | Value | Status |
| :-: | :--- | :--- |
| A1 | 200,000 browsers on the seat map at peak | assumption (ours) |
| A2 | 50 seat-state changes per second at peak | assumption (ours) |
| A3 | a full seat-map snapshot is 20 KB (20,000 B) | assumption (ours) |
| A4 | one change event, with its framing, is 40 B | assumption (ours) |
| A5 | 20,000 connections held per fan-out node | assumption (ours) |
| A6 | 50 cache locations in front of the origin | assumption (ours) |
| A7 | a browser gets 3 s to complete `POST /orders` | assumption (ours) |
| A8 | a sold seat must show as sold within 1 s of the sale | assumption (ours) |

Units are decimal throughout: 1 KB = 1,000 B and 1 GB = 10^9 B. Figures exclude TLS, handshake and CPU costs. Transit means one-way network time.

### Decision 1: the event page and search → REST

Both are public, browser-facing and read-heavy: REST with cacheable `GET` ([§2](#2-rest)). Search and the event page are cached at the edge ([HLD 3](../03-edge-infrastructure/README.md)); `POST /orders` is never cached.

> **Tradeoff (the ledger entry):** a cacheable `GET` costs a staleness bound (max-age plus the poll interval) and a stricter verb and URL discipline; accepted because the public reads can be cached at the edge while `POST /orders` stays uncached.

### Decision 2: the live seat map → one of three ways

**(a) Short polling, every 2 s, uncached.**

* requests per second = 200,000 ÷ 2 = **100,000/s** (derived from A1)
* bytes out per second = 100,000 × 20,000 B = **2 × 10^9 B/s = 2 GB/s** (derived from A3)
* changes between two polls of one client = 50/s × 2 s = **100**, so every poll sees changes and a `304` never fires at the peak (derived from A2; the entity tag changes with every seat change, assumed)
* with an immediate retry after a 1 s timeout (opening scene; assumes each request is still pending at its timeout) each client sends one request per second, so the rate is 200,000 ÷ 1 = **200,000/s**, double (derived)

**(b) Short polling of a cached `GET`, `Cache-Control: max-age=1`.** A cache holding a fresh copy answers without the origin (`rfc9111caching`).

* the cache serves a copy up to `max-age` = 1 s old, and the client's next poll can come up to 2 s after its previous one, so the copy it shows can be up to **1 + 2 = 3 s stale** (one cache layer; a supremum, reached when the event follows the cache's fetch and the client polls just before expiry; derived: staleness ≤ max-age + poll interval, because an event can follow the cache's fetch, so the copy lasts up to max-age, and the client's next poll can come one interval after the refresh; ignores network time)
* origin load is at most one fetch per cache per second: 50 ÷ 1 s = **50 requests/s** against 100,000/s, a factor of 100,000 ÷ 50 = **2,000** (derived from A6; assumes one origin fetch per expiry, with no stampede (many clients refetching an expired entry at once) — that failure is owned by [HLD 5](../../scalability-building-blocks/02-distributed-caching/README.md))
* edge egress is unchanged at 2 GB/s: the bytes still leave the caches (derived)

**(c) SSE with batched deltas** (assumes HTTP/2 to the browser and through the SSE tier's load balancer, so the six-connection limit above does not apply, and the default of 100 concurrent streams per connection, `mdn2026sse`).

* connections held = **200,000** (A1); at 20,000 per node (A5), 200,000 ÷ 20,000 = **10 nodes**; **12 nodes** hold 16,667 each, one loss leaves 18,182 each, and two losses leave exactly 20,000, the A5 cap (derived; the rule is that the tier survives two losses at A5)
* unbatched, each change goes to every client: 50 × 200,000 = **10,000,000 writes/s** (derived); the bytes are the same 400 MB/s, since each change still carries its 40 B, so batching cuts writes, not bytes
* batched into 500 ms flushes: 2 flushes/s, each carrying 50 × 0.5 = 25 changes = 25 × 40 B = **1,000 B**; writes = 200,000 × 2 = **400,000/s**; bytes = 400,000 × 1,000 B = **4 × 10^8 B/s = 400 MB/s** (derived from A2, A4)
* against (a): 2,000 MB/s ÷ 400 MB/s = **5×** less egress (derived)
* an update reaches a client at most **0.5 s** after it happens plus transit (derived from the flush interval)
* each node needs the delta stream once (50 events/s) from the bus, not 20,000 times

**(d) WebSocket.** Declined. Nothing in the seat-map screen needs the client to send faster than an ordinary `POST /holds`, so a socket would add frames, ping handling and an `Origin` policy ([§4](#4-websockets)) for no gain.

**Choice.** Use **(c)** for the live map, with **(b)** as the snapshot and the fallback, and `POST /holds` for the client's action (a separate REST call that the browser makes when a fan picks seats; the holds handler calls inventory's `HoldSeat` over gRPC, see Decision 4; the hold is taken before `POST /orders`, an assumption of ours). Why (c) over (b): staleness ≤ 0.5 s plus transit against ≤ 3 s, and 400 MB/s of stream egress against 2 GB/s for (a) or (b) (above; this excludes each new connection's snapshot). This choice holds only if A8 is a requirement and transit stays under 0.5 s (assumption, ours); if a few seconds is acceptable, (b) is enough and needs no held connection. It breaks A8 (up to 3 s stale), so it is the degraded mode the design accepts while the SSE tier is down. The costs of (c) are the 200,000 held connections, the 12 nodes and the replay buffer of Decision 3.

> **Tradeoff (the ledger entry):** the live map costs a held connection per fan (12 nodes at the A5 cap) and a 10-second replay buffer per node; accepted because it cuts egress to 400 MB/s and keeps staleness under 0.5 s plus transit, inside A8.

### Decision 3: SSE under failure

**Gap detection and replay.** Each flush carries an `id` that increases by one. Ids come from one flush counter that every node advances on the same bus-driven flush clock, so they are global across nodes (assumption, ours; with per-node timers every flush would look like a gap). The flush's id is the `Last-Event-ID` a client resumes from. A reconnecting client sends `Last-Event-ID` ([§5](#5-server-sent-events-sse)). Replay costs bytes, a snapshot costs a fixed 20 KB, so replay stops being worth it at the gap `T*` where they are equal:

`T* = snapshot ÷ (flushes per second × bytes per flush) = 20,000 B ÷ (2/s × 1,000 B) = 10 s` (derived from A2, A3, A4).

Replaying a gap of *g* seconds sends *g* × 2 flushes/s × 1,000 B = 2,000 *g* B, so setting that equal to the 20,000 B snapshot gives 10 s. So each node keeps a **10-second ring buffer** (fixed at 20 flushes; it overwrites its oldest entries): 10 s × 2 flushes/s = **20 flushes** (500 changes at 25 per flush), 20 × 1,000 B = **20,000 B = 20 KB** (derived); under a burst above 50 changes/s the buffer still holds 20 flushes, so it still covers 10 s but holds more than 20 KB; the design caps it by flush count, and a client behind it gets `resync`, bounded (the F8 guard). A client whose `Last-Event-ID` is older than the buffer receives a `resync` event and fetches the cached snapshot from (b). The `resync` event carries the id the snapshot was taken at, so the client resumes from it (assumption, ours). The bus that carries each change from inventory to the nodes (not named in the source; assumption, ours) can also drop. (The `WatchSeats` call in §3 shows the call shape only; this design does not use it.) A node that loses its bus connection stops receiving events, so its clients see silence rather than a gap. So the node closes its SSE responses when it loses the bus. Each `EventSource` then reconnects on its own with `Last-Event-ID` (the spec's reconnect after a dropped connection), and the node answers `resync` to every client whose id predates the bus loss. That resync is priced by the reconnect arithmetic below: 400 MB in total, 40 MB/s over the 10 s window (derived). During failure A8 is relaxed to the reconnect window, which the design accepts (ours).

**The reconnect storm.** A node at the A5 cap dies and its 20,000 clients reconnect (the worst case; the 12-node layout holds 16,667 per node). The browser's default delay is "a few seconds" for everyone (`whatwgdocs2026sse`), so the first seconds see close to all 20,000. The server can send each connection a different `retry:` value chosen at random (our design: the spec lets the server set it per stream; the 10 s window is our choice; set equal to T*, every replay the buffer can serve costs at most one snapshot; a client away longer than the buffer gets `resync`). With values uniform over 0 to 10 s:

* average reconnect rate = 20,000 ÷ 10 = **2,000/s** (derived)
* with the RFC 6455 example window of 0 to 5 s, 20,000 ÷ 5 = **4,000/s** (derived)
* each reconnecting client gets at most 20 KB (replay or snapshot, equal at `T*`), so the reconnect bandwidth is 2,000 × 20 KB = **40 MB/s** against 20,000 × 20 KB = **400 MB** if all arrive together (derived)

If the **whole** tier drops (all 12 nodes), the same 0 to 10 s window gives 200,000 ÷ 10 = **20,000 reconnects/s** (derived), which is why the load balancer in front of the SSE tier needs its own connection-rate limit and why the snapshot (b) must be served from caches, not the origin.

**Client and server rules.** On an `error` event with a closed `EventSource`, recreate it after a random delay that grows with each failed attempt, starting within the 0 to 10 s window (the browser does not reopen a closed stream, [§5](#5-server-sent-events-sse)), passing the last id in a `since` query parameter, since a recreated `EventSource` sends no `Last-Event-ID` (ours); send a comment line every 15 s or so; on a jump in flush ids, recreate with `since` set to the last id seen; the server answers `resync` when that id is older than its buffer, gives a connection with no id the snapshot (b) first, and while the bus is down answers 200 with comment lines, never 503 (ours; F10).

> **Tradeoff (the ledger entry):** SSE under failure costs a reconnect burst that the load balancer must absorb and a random wait of up to 10 s for each client; accepted because a random `retry:` spreads the burst and the snapshot caps the bytes each client costs.

### Decision 4: orders → inventory → payments → gRPC with timeouts

**Timeout budget.** The browser gives `POST /orders` 3 s (A7). The seat is already held by `POST /holds` (Decision 2, with its own 0.8 s timeout), so `POST /orders` calls only payments:

| Step | Timeout | Source of the number |
| :--- | :-: | :--- |
| `Inventory.HoldSeat`, inside `POST /holds` | 0.8 s | assumption (ours) |
| `Payments.Charge`, inside `POST /orders` | 2.0 s | assumption (ours) |
| outcome query after a timed-out charge, inside `POST /orders` | 0.5 s | assumption (ours) |
| slack for orders' own work and the edge, inside `POST /orders` | 0.5 s | derived: 3.0 − 2.0 − 0.5 |

With propagation each downstream call receives the caller's *remaining* time as a timeout (`grpcdocs2026deadlines`; this assumes orders is written in Go or Java, where propagation is on by default), so a slow step before the charge shortens the time left for it instead of silently overrunning the 3 s; the charge's timeout is then the smaller of its own 2.0 s and the time left.

**Retries.**

* `HoldSeat` is idempotent in design (the request carries the seat and order ids), so allow `maxAttempts` 2 with `initialBackoff` 0.1 s: one retry after 80 to 120 ms (0.1 s ± 20% jitter, `grpcdocs2026retry`). The other fields are this module's choice: `backoffMultiplier` 2, `maxBackoff` 0.4 s, and retryable code `UNAVAILABLE` only (assumption, ours). A slow first attempt gets no retry inside the window, because the timeout covers all attempts; the retry helps only for fast failures (inference). The rejected alternative, `maxAttempts` 4, would wait three times (0.1, 0.2 and 0.4 s, with a backoff multiplier of 2) for 0.7 s in total with no jitter (derived; with ±20% jitter, 0.56 to 0.84 s), which would use most of the 0.8 s timeout on waiting and can exceed it.
* `Charge` gets **no retry policy** of its own in this design (ours); the library's transparent retry is not disabled, and this design does not rely on it for `Charge`. After a timed-out charge, orders asks Payments for the outcome under the same idempotency key before it releases the seat or reports failure (design choice, ours; Payments is reached over gRPC; the outcome query has its own 0.5 s timeout in the table above, so a timed-out charge ends by 2.0 + 0.5 = 2.5 s, inside A7, derived). A call that gRPC is certain never reached a server may be retried transparently (`grpcdocs2026retry`); anything else could repeat a charge. A retry is gated on an idempotency key (a client-generated identifier that lets the server recognise a repeated request; [HLD 13](../../asynchronous-processing/02-delivery-semantics/README.md)).
* **Amplification and the throttle.** With `maxAttempts` 4 a failing dependency can see up to 1 + 3 = **4×** its normal call rate (derived; the bound is reached only if every attempt fails). With the throttle values of the gRPC retry guide's example (`maxTokens` 10, `tokenRatio` 0.1; examples, not defaults; reference only, since throttling is not adopted), retries pause while tokens are below 5. Suppose a fraction `f` of attempts fail (the drift is per attempt, whatever `maxAttempts` is) and each failure takes 1 token and each success returns 0.1: the count has no downward drift when 0.1 × (1 − f) = f, so `f = 0.1 ÷ 1.1 ≈ 9.1%` (derived from `grpcdocs2026retry`; assumes every failed attempt counts once (in gRPC terms, a retry is a new RPC) and the count is not capped at `maxTokens`). At a sustained failure rate above about 9% the bucket drains and retries stop.

> **Tradeoff (the ledger entry):** the seat hold and the charge cost a 2.0 s ceiling on the charge and a 0.5 s outcome query on a timed-out charge; accepted because a timed-out charge is reconciled under the same idempotency key instead of being retried blind.

### What the two demos contribute

* [rest-vs-grpc](code/rest-vs-grpc/main.go): 70 B of JSON against 38 B of binary for one message, and a hand-decodable layout. It supports the claim that the schema, not the wire, carries the names. It does **not** support a speed claim.
* [websockets-vs-polling](code/websockets-vs-polling/main.go): short polling's latency and wasted requests on a scripted stream (2.67 units, 3 of 8 polls empty), and one connection for SSE and WebSocket against 7 or 8 for the polling shapes. It does **not** model the re-request gap, packet loss, proxies, reconnect storms or fan-out; those are argued in the text from the cited sources and the arithmetic above, not from the demo.

---

## Design exercise

> *Paper-based. Think, then write.*

**Task.** The platform adds a **virtual waiting room** for the on-sale. 200,000 fans arrive at 10:00 and are admitted to the purchase flow at 100 per second (assumption). Each fan gets a **ticket number** `n` when they join, and sees their **position** on the page, which should be no more than 5 seconds out of date. The waiting room will run for about 33 minutes. Decide how the page learns its position and how a fan learns they are admitted.

1. Compare **short polling every 5 s**, **SSE**, and **WebSocket** for the position display. For each, state the rate of requests or writes per second, how many connections the platform holds, and one failure it has on the disaster path. Choose one and name the alternative you rejected.
2. Position is `n − c`, where `c` is a "now serving" counter that moves 100 per second. Does that change your answer? What becomes **cacheable**, and what is the origin load if the counter is cached with `max-age=2` at 50 cache locations?
3. The **admission** itself ("you may buy now") must not be lost. Do you push it, or does the client fetch it? Say what happens if a push is dropped during a node restart, and give the request rate your design puts on the origin.
4. Write a **five-line architecture decision record (ADR)**: decision, rejected alternative, reconnect or retry policy with its window, what you watch, and one ledger line in the form *"X costs Y; accepted because Z."*
5. A cache outage sends every poll to the origin. State what the client does on a non-2xx reply and compute the origin rate with and without a randomised delay over 5 seconds.

<details>
<summary>Check your answers after writing them</summary>

1. **Short poll, 5 s:** 200,000 ÷ 5 = **40,000 requests/s**, no held connections; failure: a slow origin plus an immediate retry doubles the rate (F3). **SSE:** 200,000 held connections (12 nodes, 16,667 each under A5); a push of each fan's own position every 5 s is 200,000 ÷ 5 = **40,000 writes/s**, the same number as the polls; failure: a node loss reconnects that node's clients at once (about 16,667 with 12 nodes; F3) and a non-200 stops an `EventSource` (F10). **WebSocket:** the same connections and writes as SSE, plus a handshake and an `Origin` policy, for a screen where the client never sends. Reject WebSocket outright. Between the other two, **SSE buys nothing at 5-second freshness** here: it has the same 40,000 messages per second and 200,000 held connections that polling does not need. Choose short polling at the 3 s interval used in Question 2 (any interval up to 4 s with `max-age=1` meets the bound; 3 s leaves room for transit), and say you would change to SSE if the requirement became "under a second". The 5 s interval in this comparison leaves no room for transit inside a 5 s bound.
2. Yes. `c` is **the same number for everyone**, so the response to `GET /waiting-room/now-serving` is shared and cacheable (`rfc9111caching`); the client computes `n − c` itself. With `max-age=2` at 50 caches the origin sees at most 50 ÷ 2 = **25 requests/s** instead of 40,000 (derived). The 40,000/s now lands on the caches, at about 100 B per reply, 4 MB/s (assumption: 100 B). The staleness is at most 2 + 5 = **7 s** (derived), which breaks the 5-second requirement, so use `max-age=1` (1 + 5 = 6 s, still over) or poll every 3 s with `max-age=1` (1 + 3 = **4 s**, derived), which raises edge requests to 200,000 ÷ 3 ≈ 66,667/s and origin requests to 50/s. Say which you choose and why; the point is that the sum of the cache age and the poll interval is the staleness bound. Question 1's SSE costing is per fan; with one shared counter, an SSE broadcast would cost one message per node per tick, so Question 1's answer changes only if the requirement needs per-fan push. Short polling stays.
3. **Fetch it.** When `c ≥ n` the client calls `POST /me/admission` with an idempotency key, a per-user, uncacheable request that mints the purchase token once and returns the same token on repeats. A dropped push would leave a fan waiting forever (F7); a fetch that fails can be retried safely, because the idempotency key makes a repeat return the same token (a POST is not idempotent by the spec, so the key is what makes it safe). Rate: 200,000 fans over 2,000 s (200,000 ÷ 100) is **100 calls/s** (derived), spread by the admission rate itself. The origin also serves the cached counter at 50/s (Question 2).
4. A good ADR names: *decision:* short poll of the cached counter every 3 s with `max-age=1`; *rejected:* SSE push of per-user position (same message rate, plus 200,000 held connections); *policy:* on a non-2xx reply double the interval from 3 s up to 30 s, and add a random initial delay drawn uniformly from 0 to 5 s; freshness is relaxed only while errors last; give up after the waiting room closes; *watch:* cache hit ratio, origin requests/s, `POST /me/admission` rate, poll error rate; *ledger:* "Polling costs up to 4 s of staleness and a request rate of clients ÷ interval; accepted because the shared counter is cacheable and it holds no per-client state."
5. The client doubles its interval after each error up to a 30 s cap, and its first retry waits a random initial delay drawn uniformly from 0 to 5 s. Without the random delay, all 200,000 clients retry in lockstep: at a 3 s interval that is 200,000 ÷ 3 s ≈ **66,667 requests/s** as an average over the 3 s interval, with all clients in step (a burst, not a steady rate). The random delay spreads the arrivals over 5 s (200,000 ÷ 5 = 40,000/s of first attempts during that window, derived) but does not lower the steady rate. The steady rate is set by the interval (at 3 s it is 66,667/s with or without the delay, derived): 200,000 ÷ 6 ≈ **33,333/s** at 6 s and about **16,667/s** at 12 s (derived). Spreading removes the synchronised spike; the interval growth lowers the average. You need both.

</details>

**Why this exercise matters.** The reflex answer is "WebSocket, it is real-time". The marks are in the arithmetic that shows push buys nothing when the update is slow, shared and small, and in noticing that the *cheapest message is the one the cache answers*. It also forces the disaster path: a dropped push, a cache outage and a reconnect window are the three places this design either holds or does not.

---

## Where the literature disagrees

* **What "REST" means.**
  * *This module says:* REST is the set of constraints in the dissertation; an HTTP API that follows only the verbs and URLs is "resource-oriented", not REST.
  * *The sources say:* "if the engine of application state (and hence the API) is not being driven by hypertext, then it cannot be RESTful and cannot be a REST API. Period." (`fielding2008hypertext`). The dissertation lists "hypermedia as the engine of application state" as one of four interface constraints (`fielding2000rest`, §5.1.5). Common usage calls any JSON-over-HTTP API "REST" (an observation, not a source).
  * *Resolution:* use the precise term when it matters; accept the loose one when the interviewer uses it.
* **Long polling latency.**
  * *Common statement:* "near-zero latency".
  * *The source says:* "the average latency of long polling is close to one network transit, the maximal latency is over three network transits" (`rfc6202polling`, §2.2).
  * *This module says:* about one transit on average; up to three or more at worst; the demo's 0.00 is a property of its model.
* **Short polling opens a connection each time.**
  * *Common statement:* every poll is a brand-new TCP connection.
  * *The sources say:* "both polling mechanisms work well with persistent HTTP connections that can be reused for many poll requests" (`rfc6202polling`, §2.2); "HTTP/1.1 defaults to the use of 'persistent connections'" (`rfc9112http11`, §9.3).
  * *This module says:* a poll is a request; connection reuse is the default and the demo's connection-per-poll is a labelled worst case.
* **SSE "resumes with no missed events".**
  * *Common statement:* the client reconnects and resumes from the last event id.
  * *The source says:* the client sends the last id in `Last-Event-ID` "to the server when the user agent is to reestablish the connection" (`whatwgdocs2026sse`, §9.2.4); nothing in the section requires the server to resend.
  * *This module says:* the id lets the server resume; the server must keep the events.
* **SSE "just works through proxies".**
  * *Common statement:* plain HTTP passes everywhere.
  * *The source says:* "Legacy proxy servers are known to, in certain cases, drop HTTP connections after a short timeout", and chunking by an unaware layer "can have unexpected negative effects on the reliability of this protocol" (`whatwgdocs2026sse`, §9.2.7).
  * *This module says:* send periodic comments and test through your proxy chain.
* **gRPC "typed contracts fail at compile time".**
  * *Common statement:* mismatched types are caught at build time.
  * *The source says:* "Clients and servers are never updated at exactly the same time", so you cannot assume a breaking change is safe because both sides ship together (`protobufdocs2026practices`).
  * *This module says:* compile-time checks cover one `.proto`; deployed versions are protected by the compatibility rules.
* **WebSockets "need sticky sessions".**
  * *Common statement:* WebSocket load balancing requires session affinity.
  * *The source says:* for Socket.IO, requests of a session must reach the process that originated them; the document lists sticky sessions, disabling HTTP long-polling and client-side load balancing as ways to achieve this, and says Socket.IO "could technically work without sticky sessions by synchronizing the session state between servers" (`socketiodocs2026nodes`).
  * *This module says:* the stickiness is a property of fallback transports; a pure WebSocket is one connection to one node, and the real need is cross-node forwarding.
* **Push versus pull.**
  * *One source says:* REST components usually pull, and "the scale of the Web makes an unregulated push model infeasible" (`fielding2000rest`, §5.4).
  * *Another says:* WebSocket "is designed to supersede existing bidirectional communication technologies that use HTTP as a transport layer" (`rfc6455websocket`, §1.1).
  * *This module says:* the two answer different questions: Fielding is about shared, cacheable resources at web scale, RFC 6455 about interactive two-way applications. Pick by who can share the response, not by which is newer.

---

## Sources

Every source below was fetched on the access date shown. Titles and authors were read off the fetched copy; years are the ones the page itself shows (a copyright, last-updated or publication line), and `n.d.` marks a page that shows none. Citation keys follow `<firstAuthorSurname><year><topic>`, or the RFC or product and topic.

### Papers, RFCs and specifications

* [Architectural Styles and the Design of Network-based Software Architectures](https://ics.uci.edu/~fielding/pubs/dissertation/top.htm) — Roy Thomas Fielding. Doctoral dissertation, University of California, Irvine, 2000. `fielding2000rest` · accessed: 2026-12-10 · owns the definition of REST, its constraints and their stated costs, and the pull-versus-push remark (chapter 5, [rest_arch_style.htm](https://ics.uci.edu/~fielding/pubs/dissertation/rest_arch_style.htm))
* [RFC 9110: HTTP Semantics](https://www.rfc-editor.org/rfc/rfc9110.html) — R. Fielding (Ed.), M. Nottingham (Ed.), J. Reschke (Ed.). IETF, Standards Track (STD 97), June 2022. `rfc9110semantics` · accessed: 2026-12-10 · owns safe and idempotent methods, method meanings, entity tags, conditional requests and `304`
* [RFC 9111: HTTP Caching](https://www.rfc-editor.org/rfc/rfc9111.html) — R. Fielding (Ed.), M. Nottingham (Ed.), J. Reschke (Ed.). IETF, Standards Track (STD 98), June 2022. `rfc9111caching` · accessed: 2026-12-10 · owns freshness and `max-age`
* [RFC 5789: PATCH Method for HTTP](https://www.rfc-editor.org/rfc/rfc5789.html) — L. Dusseault, J. Snell. IETF, Standards Track, March 2010. `rfc5789patch` · accessed: 2026-12-10 · owns `PATCH` as a partial modification that is neither safe nor idempotent
* [RFC 6455: The WebSocket Protocol](https://www.rfc-editor.org/rfc/rfc6455.html) — I. Fette, A. Melnikov. IETF, Standards Track, December 2011. `rfc6455websocket` · accessed: 2026-12-10 · owns the handshake, framing, ping and pong, the reconnect-backoff recommendation, origin checking and the connection-count note
* [RFC 8441: Bootstrapping WebSockets with HTTP/2](https://www.rfc-editor.org/rfc/rfc8441.html) — P. McManus. IETF, Standards Track, September 2018. `rfc8441websocket` · accessed: 2026-12-10 · owns WebSocket over a single HTTP/2 stream
* [RFC 6202: Known Issues and Best Practices for the Use of Long Polling and Streaming in Bidirectional HTTP](https://www.rfc-editor.org/rfc/rfc6202.html) — S. Loreto, P. Saint-Andre, S. Salsano, G. Wilkins. IETF, Informational, April 2011. `rfc6202polling` · accessed: 2026-12-10 · owns the definitions and costs of short and long polling, the latency figures, the 30-second timeout advice
* [RFC 9112: HTTP/1.1](https://www.rfc-editor.org/rfc/rfc9112.html) — R. Fielding (Ed.), M. Nottingham (Ed.), J. Reschke (Ed.). IETF, Standards Track (STD 99), June 2022. `rfc9112http11` · accessed: 2026-12-10 · owned by [HLD 1](../01-network-protocols/README.md); cited here only for persistent connections as the HTTP/1.1 default (§9.3)
* [RFC 9113: HTTP/2](https://www.rfc-editor.org/rfc/rfc9113.html) — M. Thomson (Ed.), C. Benfield (Ed.). IETF, Standards Track, June 2022. `rfc9113http2` · accessed: 2026-12-10 · owned by [HLD 1](../01-network-protocols/README.md); cited here only for stream concurrency (§5.1.2) and multiplexing
* [HTML Living Standard, section 9.2 Server-sent events](https://html.spec.whatwg.org/multipage/server-sent-events.html) — WHATWG (the page names no individual authors; page header "Last Updated 10 December 2026"). WHATWG HTML Living Standard, 2026. `whatwgdocs2026sse` · accessed: 2026-12-10 · owns the `EventSource` interface, the `text/event-stream` format, reconnection and `Last-Event-ID`, and the authoring notes on proxies

### Official product and platform documentation

* [Encoding](https://protobuf.dev/programming-guides/encoding/) — Protocol Buffers documentation, Google LLC, 2026. `protobufdocs2026encoding` · accessed: 2026-12-10 · owns the wire format: keys, wire types, varints, repeated fields
* [Overview](https://protobuf.dev/overview/) — Protocol Buffers documentation, Google LLC, 2026. `protobufdocs2026overview` · accessed: 2026-12-10 · owns "smaller and faster" as the project's own claim, compatibility behaviour, and when Protobuf is a poor fit
* [Proto Best Practices](https://protobuf.dev/best-practices/dos-donts/) — Protocol Buffers documentation, Google LLC, 2026. `protobufdocs2026practices` · accessed: 2026-12-10 · owns never reusing field numbers, reserving them, not changing types, and "never updated at exactly the same time"
* [Introduction to gRPC](https://grpc.io/docs/what-is-grpc/introduction/) — gRPC Authors, 2026. `grpcdocs2026intro` · accessed: 2026-12-10 · owns "by default gRPC uses Protocol Buffers" and the service and stub model
* [Core concepts, architecture and lifecycle](https://grpc.io/docs/what-is-grpc/core-concepts/) — gRPC Authors, 2026. `grpcdocs2026concepts` · accessed: 2026-12-10 · owns the four call kinds, message ordering within a call, deadlines, independent client and server outcomes
* [gRPC over HTTP/2](https://github.com/grpc/grpc/blob/master/doc/PROTOCOL-HTTP2.md) — gRPC Authors, protocol specification in the grpc/grpc repository, n.d. `grpcdocs2026http2` · accessed: 2026-12-10 · owns the HTTP/2 mapping: `POST`, `application/grpc`, length-prefixed messages, trailers
* [Deadlines](https://grpc.io/docs/guides/deadlines/) — gRPC Authors, 2026. `grpcdocs2026deadlines` · accessed: 2026-12-10 · owns no default deadline and deadline propagation as a timeout
* [Retry](https://grpc.io/docs/guides/retry/) — gRPC Authors, 2026. `grpcdocs2026retry` · accessed: 2026-12-10 · owns retry policy fields, transparent retry, jitter and retry throttling
* [Status codes and their use in gRPC](https://grpc.io/docs/guides/status-codes/) — gRPC Authors, 2026. `grpcdocs2026status` · accessed: 2026-12-10 · owns the meaning of `DEADLINE_EXCEEDED` and `UNAVAILABLE`
* [gRPC Web](https://github.com/grpc/grpc-web) — gRPC Authors, README of the grpc/grpc-web repository, n.d. `grpcwebdocs2026readme` · accessed: 2026-12-10 · owns the proxy requirement and the supported call modes (the README text was read from its raw source, the repository page was also fetched)
* [Redis Pub/sub](https://redis.io/docs/latest/develop/pubsub/) — Redis documentation (no individual author named on the page), n.d. `redisdocs2026pubsub` · accessed: 2026-12-10 · owns at-most-once delivery for Pub/Sub and persisted streams as the alternative
* [Using multiple nodes](https://socket.io/docs/v4/using-multiple-nodes/) — Socket.IO documentation (no individual author named; "Last updated on Oct 20, 2026"). `socketiodocs2026nodes` · accessed: 2026-12-10 · owns the two multi-node requirements and the reason for sticky sessions
* [Using server-sent events](https://developer.mozilla.org/en-US/docs/Web/API/Server-sent_events/Using_server-sent_events) — MDN contributors, MDN Web Docs (page last modified 3 September 2026). `mdn2026sse` · accessed: 2026-12-10 · owns the browser connection limit for SSE on HTTP/1.1 and the HTTP/2 default
* [The WebSocket API (WebSockets)](https://developer.mozilla.org/en-US/docs/Web/API/WebSockets_API) — MDN contributors, MDN Web Docs (page last modified 12 November 2026). `mdn2026websockets` · accessed: 2026-12-10 · owns the browser `WebSocket` interface having no backpressure

### Engineering write-ups (the author named on each page)

* [REST APIs must be hypertext-driven](https://roy.gbiv.com/untangled/2008/rest-apis-must-be-hypertext-driven) — Roy T. Fielding. Untangled (personal blog), 20 October 2008. `fielding2008hypertext` · accessed: 2026-12-10 · owns the statement that an API not driven by hypertext is not REST (used because the dissertation's author clarifies his own definition; no paper states it)
* [gRPC Load Balancing](https://grpc.io/blog/grpc-load-balancing/) — makdharma (Google). gRPC blog, 15 June 2017. `grpcblog2017balancing` · accessed: 2026-12-10 · owns the L3/L4 versus L7 behaviour for gRPC and the recommendation when RPC load varies among connections

### Further reading (not cited inline)

Books and talks whose landing page was fetched but whose chapters were **not** read for this module; no claim in the module rests on them.

* [High Performance Browser Networking](https://hpbn.co/) — Ilya Grigorik. O'Reilly Media, year not shown on the fetched page (n.d.). · accessed: 2026-12-10. Landing page fetched; title and author read from it. Not read for this module.

### Unsupported — this module's own synthesis (no located source)

* **The failure-mode codes F1 to F10** (single point of failure, hot spot, retry storm, cascading failure, split brain, stale or lost write, duplicate or lost message, unbounded growth, time and clock assumptions, silent failure) are this course's own taxonomy, not a published one.
* **The ticketing platform** and every assumption A1 to A8 in the worked example, and the design exercise's numbers, are invented and are not measurements.
* **Conventions and guidance:** the CRUD reading of the HTTP verbs; "REST for public APIs, gRPC for internal calls"; the decision flowchart and the "signal → choice" table; the pairings "SSE down plus REST up" and "a small push plus a cached `GET`".
* **Derived designs:** batching SSE deltas into 500 ms flushes; the replay-versus-snapshot break-even `T* = snapshot ÷ (flushes per second × bytes per flush)`; a per-connection random `retry:` value to spread reconnects; the `maxAttempts` 2 choice for `HoldSeat`; the ≈ 9.1% throttle break-even; the deadline budget.
* **Inferences, marked in the text where made:** an L4 balancer pins one client's gRPC calls on one backend; a pure WebSocket needs no sticky routing; RFC 6455 defines no acknowledgement or resume; `EventSource` cannot set an `Authorization` header; a malicious page can use a visitor's cookies against a socket server that skips the `Origin` check; SSE replay depends on the server storing events.
* **Real-world magnitudes** such as per-connection memory, per-node connection capacity (A5) and the share of traffic that is empty polls were not located in a source, so none is stated as fact.

---

**Verification note:** Status **🟡 written, not fully verified.** Gates that ran:

- **Sources (survey).** All 26 cited keys were fetched on 2026-12-10 and checked against the saved copies: titles, authors, dates, quoted phrases (by grep), and the RFC, WHATWG and RFC 6202 section numbers. The survey made 13 corrections, including the PATCH idempotency wording, the `GET` `do=cancel` example, the Envoy claim, the hpbn year and chapters, the gRPC deadline quote, and product-doc years marked n.d. The saved copies were not fetched again for the final pass.
- **Fresh-reader rounds.** Six memory-less Haiku verifier rounds, each run on the byte-identical prompt against a dump of the text. Round 1 findings were fixed in 41 edits, round 2 in 39, round 3 in 25 and round 4 in 23. Round 5 findings were fixed in 28 edits: one seat-hold path, a definition of "idle", the shared-counter check in Question 1, the 12-node rule, the buffer cap and the timeout arithmetic. Round 6 findings were fixed in the final pass: the timed-out charge budget, the flush-id counter, the ledger lines for each decision, the reconnect mechanics (`since`), the single-node storm labelled as the A5 worst case, the §2 diagram path and the flowchart's service branch. Round 6's verdict was that a reader still had to assume some things. No round ran after round 6.
- **Demos.** `gofmt` and `go vet` are clean, and both demos run. Their output is checked against the numbers in the text.
- **Left unchecked or unresolved.**
  - Question 5's lockstep burst is not computed, and the waiting-room exercise reuses A5 and the 12-node tier without restating them.
  - The throttle break-even assumes a fixed attempt stream and does not model the pause regime.
  - The long-polling connection count is not stated.
  - `bus` is defined only inside F1. `transit` is used before its definition, and `backpressure` and `truncated binary exponential backoff` are undefined.
  - CORS for SSE with credentials and the 100-stream limit do not enter the calculations, and HTTP/2 to every browser is assumed.
  - Real-world magnitudes (per-connection memory, A5, the empty-poll share) are unsourced and sit in the Unsupported bucket.
  - The retry policy, the flush clock, the `since` parameter, the 0.5 s outcome-query timeout and the 10 s buffer are our designs. They are labelled ours and no system has run them.
  - The internal HLD links were not run through a link checker in this pass.

**Previous module:** [HLD 1 · Network Protocols](../01-network-protocols/README.md)
**Next module:** [HLD 3 · Edge Infrastructure](../03-edge-infrastructure/README.md)
