# Network Protocols & Transport (OSI, TCP/UDP, HTTP Evolution)

> **Objective**: Explain how data actually moves across a network — OSI transport (L4) vs application (L7), the TCP-vs-UDP reliability trade-off, and how HTTP evolved from serial requests to multiplexed to independent streams.

🔙 [Back to Distributed Systems & Networking Foundations](../README.md)

---

## OSI Model — focus on L4 vs L7

- **L4 Transport** — `TCP`/`UDP`: **port-to-port delivery** of **segments** (application data split into chunks). This is the layer where "which *process* on which *host*" matters: **IP addresses name the machine, port numbers name the process**.
- **L7 Application** — `HTTP`, `gRPC`, `WebSocket`: **end-to-end application semantics** (request/response, RPC calls, message framing) running *on top of* whatever transport provides.
- **Layers in between** (know the one-liners): **L3 Network** — `IP` routing, packets hop router-to-router; **L2 Data Link** — **frames** on the local wire (Ethernet, MAC); **L1 Physical** — raw **bits** (cables, radio).
- **The interview distinction**: L4 = transport of segments (how bytes get there reliably, port-to-port); L7 = application protocols on top (what those bytes mean, end-to-end). TCP/UDP decide *delivery semantics*; HTTP/gRPC/WebSocket decide *message semantics*.

> **Analogy**: The stack is a courier service — L7 writes the letter's meaning, L4 addresses it to a specific person in the building (port), L3 routes it city-to-city (IP), L2 loads it onto a truck for the street (frames), L1 is the road itself (bits).

---

## TCP vs UDP

### TCP — the reliable, connection-oriented transport

- **3-way handshake** (`SYN → SYN-ACK → ACK`) establishes a **connection** before any data flows — costs ~1 RTT of setup.
- **Reliable**: **sequence numbers** + **ACKs** + **retransmission** of lost segments → no loss, no corruption (checksums), **in-order delivery**.
- **Congestion control**: **slow start**, **AIMD** (additive increase / multiplicative decrease), `cwnd` (congestion window) — the sender paces itself so it doesn't flood the network.
- **Head-of-line (HOL) blocking**: one lost/retransmitted segment **stalls every later segment** behind it — the receiver can't deliver out of order.
- **Use for**: banking, web requests, file transfer — anything where **loss/corruption is unacceptable**.

### UDP — the fast, connectionless datagram transport

- **Connectionless**: no handshake, **no connection state** — just fire datagrams at the destination.
- **Unreliable**: **no retransmission**, **no ordering guarantee** — datagrams may arrive out of order or be dropped silently.
- **Low overhead**: no ACK bookkeeping, no sequence tracking → tiny header, minimal per-connection state.
- **No HOL blocking**: each datagram is independent — a dropped one never stalls the ones after it.
- **Use for**: video streaming, gaming, `DNS` (single query/response), VoIP — where **a dropped packet is preferable to waiting**.

> **Interview framing**: TCP trades **latency/overhead for reliability**; UDP trades **reliability for low latency**.

> **Analogy**: TCP = registered mail with a numbered receipt system — every letter is numbered, acknowledged, and re-sent if lost, and the post office delivers in number order (a missing letter stalls everything behind it = HOL). UDP = throwing ping-pong balls — no receipts, some drop, and they may arrive out of order, but each throw is instant.

---

## HTTP Evolution

### HTTP/1.1 — one request at a time

- **Keep-Alive**: reuse **one TCP connection** for many requests (instead of opening a new connection per request — the pre-1.1 cost).
- **Pipelining**: send multiple requests without waiting — but responses **must come back in order** → **HOL blocking at the HTTP layer**; browsers mostly disabled it in practice.

### HTTP/2 — multiplexing over one connection

- **Binary framing**: messages become **frames** instead of text lines.
- **Multiplexing**: many concurrent **streams** interleaved over ONE TCP connection → **no application-level HOL** (no waiting for an earlier response).
- **Header compression**: **HPACK** (reduces repeated header bytes).
- **Server push**: predicted resources pushed proactively — **deprecated in practice**.
- **Remaining weakness**: a lost TCP segment still blocks *all* streams → **transport-level HOL** (the shared TCP connection is the bottleneck).

### HTTP/3 — QUIC, independent streams

- **QUIC** runs over **UDP** with independent streams → a lost packet on one stream does **NOT** block others (kills transport-level HOL).
- **Faster handshake**: **0-RTT / 1-RTT** with **TLS 1.3** built in (crypto + transport handshake combined).
- **Connection migration**: streams survive IP changes — e.g., a phone switching **Wi-Fi → cellular** keeps the connection alive.

> **Analogy**: HTTP/1.1 → HTTP/3 = a **single-lane road** (one car at a time) → a **multi-lane highway with one shared bridge** (HTTP/2 — many concurrent lanes, but one stalled car clogs the single bridge for everyone) → **each lane getting its own bridge** (HTTP/3/QUIC — one lane's accident never blocks the others).

---

## Code Demos

- **`tcp-vs-udp`** — [`code/tcp-vs-udp/main.go`](code/tcp-vs-udp/main.go): simulates a TCP-like reliable ordered stream (handshake, retransmission, head-of-line blocking) vs a UDP-like datagram channel (no handshake, loss/out-of-order, no HOL) over a scripted lossy link.
- **`http-evolution`** — [`code/http-evolution/main.go`](code/http-evolution/main.go): simulates HTTP/1.1 (serial, keep-alive), HTTP/2 (multiplexed streams over one connection) and HTTP/3/QUIC (independent streams) delivering the same 6 requests — showing latency and head-of-line blocking differences.
- Run: `cd code && go run ./tcp-vs-udp` and `go run ./http-evolution`.

---

# Appendix

- **RFC 793** (1981). *Transmission Control Protocol*. https://www.rfc-editor.org/rfc/rfc793
- **RFC 768** (1980). *User Datagram Protocol*. https://www.rfc-editor.org/rfc/rfc768
- **RFC 7540** (2015). *Hypertext Transfer Protocol Version 2 (HTTP/2)*. https://www.rfc-editor.org/rfc/rfc7540
- **RFC 9000** (2021). *QUIC: A UDP-Based Multiplexed and Secure Transport*. https://www.rfc-editor.org/rfc/rfc9000
- **Ilya Grigorik** (2013). *High Performance Browser Networking* (O'Reilly). https://hpbn.co/
- **Roberto Vitillo** (2021). *Understanding Distributed Systems* — Part 1 (Communication).
