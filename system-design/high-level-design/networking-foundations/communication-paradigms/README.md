# Communication Paradigms (REST, gRPC, WebSockets, SSE, Polling)

> **Objective**: Contrast the five ways two systems exchange data — **REST** (request/response over HTTP), **gRPC** (binary RPC), **WebSockets** (bidirectional push), **SSE** (one-way push), and **polling** (short vs long) — and pick the right one on the spot for any interview system.

🔙 [Back to Distributed Systems & Networking Foundations](../README.md)

---

## 1. REST — Request/Response over HTTP

- **Architectural style over HTTP**, not a protocol: client and server exchange **representations** of resources.
- **Stateless**: each request carries **all context** (headers, auth, params) — **no server-side session** per request; any server can serve any request (easy horizontal scaling).
- **CRUD over HTTP verbs**: `GET` (read), `POST` (create), `PUT` (full update/replace), `PATCH` (partial update), `DELETE` (delete) map onto resources.
- **Resources identified by URIs**, represented as **JSON/XML** — the URI names the thing, the verb says what to do to it.
- **Cacheable responses**: `GET` responses can be cached (`ETag`, `Cache-Control`) to cut latency and server load.
- **Used for**: **public APIs** and web apps — anything consumed by browsers or third parties.
- **Trade-offs**: human-readable and ubiquitous, but **text overhead** (verbose JSON, repeated headers per request) and **chatty** for many small resources — N resources often means N round-trips.

### Analogy

- *Mailing a letter for each action*: every letter is **self-contained** (address, stamp, message) and the post office keeps **no memory** of your previous letters — send "create order", get "order created"; send "get order", get the order. Simple and universal, but each letter carries overhead, and a dozen small actions means a dozen letters.

## 2. gRPC & Protocol Buffers — Binary RPC

- **Binary RPC framework** (Google): a client calls a remote method as if it were a local function.
- **Protocol Buffers** = schema-defined **compact binary serialization**; the contract lives in a `.proto` file (`message`, `service`, numbered fields with types).
- **Runs over HTTP/2**: **multiplexing** (many calls share one connection) + **streaming** — **unary**, **server-streaming**, **client-streaming**, **bidirectional**.
- **Strongly typed contracts**: codegen generates client/server **stubs** from the `.proto` — mismatched types fail at compile time, not runtime.
- **High performance**: small payloads + low overhead → ideal for **inter-service (internal) communication** in microservices.
- **Trade-offs**: **not human-readable** (binary), needs **schema management/versioning** (field numbers must never be reused), **tooling-heavy**; **poor fit for browsers** (gRPC-Web exists but is limited).

### Analogy

- *A courier with a compact, pre-printed standardized form*: both sides agree on the form layout (`.proto` schema) beforehand, so the courier just ticks numbered boxes — tiny and fast to fill and read. It rides a **fast highway** (HTTP/2) where many couriers share one lane. Blazing fast, but you can't read the form with the naked eye, and every new form version must be agreed on by everyone.

## 3. WebSockets — Full-Duplex Persistent Connection

- **Full-duplex, persistent** connection: both **client and server push anytime** over one open connection.
- **Upgraded from HTTP** via the `Upgrade: websocket` handshake (**RFC 6455**) — starts as HTTP, then the protocol switches.
- **Use for real-time interactive apps**: chat, multiplayer, live collaboration, trading dashboards — anywhere the server must react instantly and both sides talk.
- **Cost**: the server holds a **long-lived connection per client** (state + memory); **scaling** needs sticky sessions or **Redis pub/sub** fan-out so any node can reach any connected client.
- **One-liner**: the modern answer when **both** directions need instant push.

### Analogy

- *A phone call that stays open*: both people talk **anytime** — no dialing per message, no waiting for the other to finish. But the line is held for the whole conversation: a call center with 10,000 open calls needs 10,000 open lines.

## 4. Server-Sent Events (SSE) — One-Way Push

- **Unidirectional push (server → client)** over a **single long-lived HTTP connection**; the client only listens.
- **Text-based** `text/event-stream` — plain HTTP, **no upgrade handshake**.
- **Auto-reconnect + event IDs**: if the connection drops, the client reconnects and **resumes from the last event ID** — no missed updates.
- **Use for live feeds** where the client only reads: news tickers, notifications, live scores, stock tickers.
- **Simpler than WebSockets**: plain HTTP **works through proxies** and needs no extra infra — but **one-way only** (no client → server streaming).

### Analogy

- *A radio station broadcasting*: the station pushes the signal and you just **listen** — if you tune out and back in, the station tells you where you left off (event ID). Perfect for one-way live feeds; useless if you need to talk back.

## 5. Short Polling vs Long Polling

- **Short polling**: client asks "any updates?" every **T seconds** — dead simple, but **latency up to T** and **connection overhead** (a brand-new request each time) → wasteful at scale.
- **Long polling**: client sends a request and the **server holds it open** until an event occurs (or a timeout, e.g. **30s**), then responds; the client **immediately re-requests**. **Near-zero latency**, but every waiting client holds a **pending connection** (server connection consumption) — the classic pre-WebSocket chat technique.
- **Trade-off summary**: **latency vs connection consumption vs server complexity**:
  - Short poll = dumb + high latency + high request rate.
  - Long poll = low latency + one held connection per client.
  - SSE/WebSocket = persistent connection + real push (the modern answers).

### Analogy

- *Short polling — calling the restaurant every 5 minutes*: "Table ready?" … *click* … call again 5 minutes later. Simple, but you burn a phone call each time and still wait up to 5 minutes in the worst case.
- *Long polling — call once, they call you back*: you call and the hostess says "I'll call you when the table is ready" and **holds your line** — you hear the moment it's free, but the restaurant ties up one phone line per waiting customer.

## 6. Choosing — Interview One-Liner

- **Request/response CRUD** (public APIs, browsers) → **REST**.
- **Internal high-performance binary RPC** (microservice-to-microservice) → **gRPC**.
- **Bidirectional real-time** (chat, multiplayer) → **WebSocket**.
- **One-way live feed** (news, notifications, scores) → **SSE**.
- **Quick-and-dirty updates** (low effort, no infra) → **polling** — **long poll** when latency matters.

## Code Demos

- **`rest-vs-grpc`** — [`code/rest-vs-grpc/main.go`](code/rest-vs-grpc/main.go): encodes the same logical message as JSON (REST-style, text) vs a compact binary tag-length-value encoding (gRPC/protobuf-style) and compares encoded sizes + simulated transfer time over a fixed-bandwidth link.
- **`websockets-vs-polling`** — [`code/websockets-vs-polling/main.go`](code/websockets-vs-polling/main.go): simulates short polling, long polling, SSE, and WebSocket delivery of the same scripted live events — comparing event-delivery latency and connection counts.
- Run: `cd code && go run ./rest-vs-grpc` and `go run ./websockets-vs-polling`.

# Appendix

- **Roy T. Fielding** (2000). *Architectural Styles and the Design of Network-based Software Architectures* (PhD dissertation — REST). https://www.ics.uci.edu/~fielding/pubs/dissertation/top.htm
- **gRPC documentation**. https://grpc.io/docs/
- **Protocol Buffers documentation**. https://protobuf.dev/
- **RFC 6455** (2011). *The WebSocket Protocol*. https://www.rfc-editor.org/rfc/rfc6455
- **MDN Web Docs**. *Server-Sent Events*. https://developer.mozilla.org/en-US/docs/Web/API/Server-sent_events
- **Ilya Grigorik** (2013). *High Performance Browser Networking* (O'Reilly). https://hpbn.co/
