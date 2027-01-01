# WebSocket — Thought Tree (with LLD-tool retrieval)

🔙 [Back to LLD Problem Solutions](./README.md) · [Back to the tool catalog](../tool-catalog.md) · [Ref: Communication Paradigms (HLD)](../../high-level-design/curriculum/00-networking-foundations/02-communication-paradigms/README.md)

> **Problem (verbatim, thin)**: "Design a WebSocket server — connection handling, frame parsing, and fan-out."

---

## Seed — observe, don't abstract

> "Before any class, what *is* a WebSocket server? A client makes an HTTP request that says `Upgrade: websocket`; the server answers `101 Switching Protocols`; and from then on the two sides exchange **frames** — text, binary, close, ping, pong — over one held TCP connection, each side sending whenever it wants. So the verbs are **upgrade** (the handshake), **send/receive** (frames), **keepalive** (ping/pong), and **close** — and the core is a **held connection per client**, the one thing that makes a WebSocket server fail differently from an HTTP server."

That last clause is the whole problem. HTTP holds *nothing* between requests; WebSocket holds a socket per client, forever, which is where every disaster-path failure lives (the module's §4 "What the server pays").

---

## The thought stream (with tool retrieval)

### Thought 1 — the handshake is an HTTP request before it's a socket → validate at the boundary

> "A WebSocket connection *begins* as an HTTP `GET` with `Upgrade: websocket`, a `Sec-WebSocket-Key`, and an `Origin` header. So the server must parse the upgrade, derive `Sec-WebSocket-Accept`, and switch to frames. But the handshake can carry cookies, and a page on *any* origin can ask the browser to open the socket — so the server must check `Origin` and answer `403` unless it means to take input from any page."

**Clarifying question #1 — "Do we accept sockets from any web page, or only our own origin?"**

*Observation that birthed it:* the handshake is an HTTP request (cookies included), and the RFC says a server not meant to take input from any page SHOULD check `Origin`.

**The fork:**
- **Accept any origin** → a malicious page talks to the server as the logged-in visitor (the module's "any web page can't hurt my socket server" trap).
- **Check `Origin`** → refuse unknown origins with `403`, before the socket is granted.

🧰 **Retrieve: validation at the boundary [L3]** — the Origin check sits *on* the handshake seam, the first gate before the connection object is born.

### Thought 2 — a connection has phases → state

> "A connection is not one thing. It is `CONNECTING` (handshake in flight) → `OPEN` (frames flow) → `CLOSING` (close frame sent) → `CLOSED`. What is legal depends on the phase: you cannot send on a connecting socket, and a frame after `CLOSED` is an error."

**Clarifying question #2 — "Is a connection a flag, or does it have phases with phase-specific rules?"**

*Observation that birthed it:* the socket passes through phases, and each phase allows different actions.

**The fork:**
- **A `boolean isOpen`** → too weak; can't distinguish "connecting" from "closing" from "closed".
- **Phases** → each phase is its own object.

🧰 **Retrieve: State [L4]** — a `ConnectionState` interface with `ConnectingState` / `OpenState` / `ClosingState` / `ClosedState`; the `Connection` delegates to its current state.

### Thought 3 — after the `101`, bytes are frames, and each opcode is a different job → a chain of handlers

> "After the handshake the stream is WebSocket frames, not HTTP. A frame carries an opcode: text `0x1`, binary `0x2`, close `0x8`, ping `0x9`, pong `0xA`. Each opcode means a different action — a text frame is a message, a ping must be answered with a pong, a close must tear the socket down. A monolithic `if opcode == …` is a switch that grows every time a new opcode matters."

**Clarifying question #3 — "How is a frame routed to the right handling?"**

*Observation that birthed it:* one byte stream, many frame kinds, each needing different work.

**The fork:**
- **A big `switch(opcode)`** → brittle; adding an opcode edits the dispatcher.
- **A chain of handlers** → each handler owns one opcode, handles it or forwards.

🧰 **Retrieve: Chain of Responsibility [L4]** — `FrameHandler` interface with `TextHandler` / `BinaryHandler` / `CloseHandler` / `PingHandler` / `PongHandler`, each `handle(frame)` returns "mine" or passes it down.

### Thought 4 — to reach client B, the server must remember B → a concurrent registry

> "A message for client B can only be delivered over B's socket. So the server keeps a shared map `sessionId → connection`, written by every thread that runs an upgrade, a message, or a close — concurrently."

**Clarifying question #4 — "One connection at a time, or many concurrent ones?"**

*Observation that birthed it:* connections arrive and die constantly, from many clients at once — the registry is shared mutable state.

**The fork:**
- **A plain `HashMap`** → races on concurrent `put`/`remove`.
- **A thread-safe map** → atomic single operations.

🧰 **Retrieve: `ConcurrentHashMap` [L2]** — the registry; `put`/`get`/`remove` are atomic, and `remove(key, value)` removes only the *expected* connection (no tearing down someone else's reconnected socket).

### Thought 5 — one message reaches many → observer / pub-sub

> "A seat-map update or a chat message goes from one source to many connections. The source must not know who is listening, and the listeners must not know about each other."

**Clarifying question #5 — "Who receives a message — one peer, or a set?"**

*Observation that birthed it:* delivery is one-to-many and decoupled.

**The fork:**
- **Hardcode recipients** → coupling.
- **A subscription model** → publish to a topic; subscribers get it.

🧰 **Retrieve: Observer [L4]** (in-process) / **Pub/Sub [L4]** (cross-node). For LLD, a `Topic` holds its subscriber `Connection`s and `publish()` fans out. *The cross-node half is the HLD altitude:* Redis Pub/Sub is at-most-once, Redis Streams at-least-once — the module's §4 "Fanning out to the right node."

### Thought 6 — the browser has no backpressure → a bounded outbound queue

> "The browser `WebSocket` interface gives the app no way to say 'slow down.' If messages arrive faster than the client drains them, memory grows without bound (the module's failure code F8). So the *server* must cap each connection's outbound queue and drop a slow client to a snapshot instead of buffering forever."

**Clarifying question #6 — "Is the outbound buffer unbounded, or capped?"**

*Observation that birthed it:* the browser can't backpressure the server, so the server must backpressure itself.

**The fork:**
- **Unbounded queue** → a slow client's queue grows until the node dies.
- **Bounded queue + snapshot** → cap the queue; on overflow, drop the slow client and hand it a snapshot to resync.

🧰 **Retrieve: bounded buffer [L2]** — a `BlockingQueue` with a fixed capacity; overflow is the trigger to demote a client to snapshot-resync.

### Thought 7 — the reconnect storm → random backoff

> "When the server restarts, every client notices the drop and reconnects *at once* — the RFC calls a herd of immediate reconnects 'what amounts to a denial-of-service attack.' Clients SHOULD delay the first attempt a random amount, then grow later delays."

**Clarifying question #7 — "Do we reconnect immediately, or back off?"**

*Observation that birthed it:* a restart turns N clients into N simultaneous reconnects (the module's F3).

**The fork:**
- **Immediate retry** → the restarted service is knocked over again.
- **Random first delay, then backoff** → the herd spreads out.

🧰 **Retrieve: back-off with jitter [L3]** — random first delay (the RFC's 0–5 s example), then truncated binary exponential backoff.

### Thought 8 — ordered within a connection, nothing replayed across a reconnect → gap detection

> "TCP delivers frames in order *within* one connection. But RFC 6455 has no acknowledgement and no resume — if a connection drops and reconnects, the server has no idea what the client missed. 'Missed message' recovery is yours to build."

**Clarifying question #8 — "Do we replay missed messages across a reconnect?"**

*Observation that birthed it:* the protocol gives ordering, not resumption — the module's "WebSocket guarantees delivery" trap.

**The fork:**
- **Nothing** → a reconnected client silently misses whatever happened while it was gone.
- **Event ids + gap detection** → each message carries a monotonic id; on reconnect the client reports its last id and the server resends (or sends a snapshot if the gap is too old).

🧰 **Retrieve: event id + gap detection [L3]** — the same `Last-Event-ID`-style resync the SSE shape uses; the WebSocket must build it because RFC 6455 won't.

---

## The collapse: tree → class diagram

```mermaid
classDiagram
    class WebSocketServer {
        -ConnectionRegistry registry
        -FrameHandler firstHandler
        +accept(socket) void
    }
    class HandshakeHandler {
        +handle(req) Connection
        -checkOrigin(req) boolean
        -computeAccept(key) string
    }

    class Connection {
        -String id
        -ConnectionState state
        -BlockingQueue~Frame~ outbound
        +send(Message) void
        +receive(Frame) void
        +close() void
    }
    class ConnectionState {
        <<interface>>
        +onFrame(Connection, Frame) void
        +onClose(Connection) void
    }
    class ConnectingState
    class OpenState
    class ClosingState
    class ClosedState
    ConnectionState <|.. ConnectingState
    ConnectionState <|.. OpenState
    ConnectionState <|.. ClosingState
    ConnectionState <|.. ClosedState
    Connection o-- ConnectionState

    class FrameHandler {
        <<interface>>
        +handle(Connection, Frame) boolean
    }
    class TextFrameHandler
    class BinaryFrameHandler
    class CloseFrameHandler
    class PingFrameHandler
    class PongFrameHandler
    FrameHandler <|.. TextFrameHandler
    FrameHandler <|.. BinaryFrameHandler
    FrameHandler <|.. CloseFrameHandler
    FrameHandler <|.. PingFrameHandler
    FrameHandler <|.. PongFrameHandler
    WebSocketServer o-- FrameHandler : "chain"

    class ConnectionRegistry {
        -ConcurrentHashMap~String, Connection~ connections
        +register(Connection) void
        +unregister(String) void
        +get(String) Connection
    }
    WebSocketServer *-- ConnectionRegistry

    class Topic {
        -List~Connection~ subscribers
        +subscribe(Connection) void
        +publish(Message) void
    }
    Topic o-- Connection : notifies
```

---

## Tool-composition summary

| Fork | Tool retrieved | Level | Why *this* tool |
|---|---|---|---|
| handshake carries cookies; any origin can open it | **validation at the boundary** | L3 | the Origin check gates the seam before the socket exists |
| a connection has phases | **State** | L4 | legal actions differ per phase (connecting/open/closing/closed) |
| one byte stream, many frame opcodes | **Chain of Responsibility** | L4 | each handler owns one opcode; new opcodes append, don't edit |
| the server must remember every peer | **`ConcurrentHashMap`** | L2 | shared sessionId→connection map, atomic ops |
| one message reaches many | **Observer** (in-process) | L4 | decoupled subject→subscribers; cross-node is Pub/Sub (HLD) |
| the browser can't backpressure | **bounded buffer** | L2 | cap the outbound queue; overflow → drop to snapshot |
| a restart herds every client | **back-off with jitter** | L3 | random first delay + truncated exponential backoff |
| RFC 6455 has no resume | **event id + gap detection** | L3 | resync across reconnect is yours to build |

---

## Rote traps to avoid

- ❌ Opening with "we'll use Observer + a `ConcurrentHashMap`" before observing *why* (one-to-many delivery, a shared registry of held connections).
- ❌ "WebSocket is HTTP" — only the handshake is HTTP; after the `101` the bytes are frames, so frame parsing is a *separate* concern from the handshake.
- ❌ Forgetting the `Origin` check — the handshake is an HTTP request with cookies, and any page can open a socket.
- ❌ Assuming delivery across a reconnect — RFC 6455 orders within one connection and replays nothing; resumption is your code.
- ❌ An unbounded outbound queue — the browser has no backpressure, so the server must cap it or a slow client kills the node.
