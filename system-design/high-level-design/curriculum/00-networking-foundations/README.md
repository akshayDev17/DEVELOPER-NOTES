# Phase 0: Distributed Systems & Networking Foundations

🔙 [Back to High-Level Design master](../../README.md)

> **Objective**: Understand how client-server communication, network protocols, and perimeter edge infrastructures operate under high throughput.

> **Source phase**: [Phase 0 of the HLD coursework](../../README.md#phase-0-distributed-systems--networking-foundations)

---

## Why this phase exists

Every system design — from a URL shortener to a streaming platform — is built on the same plumbing: how bytes move between clients and servers (TCP/UDP, HTTP/1.1→2→3), how services talk to each other (REST, gRPC, WebSockets, polling), and what sits in front of your infrastructure (DNS, CDN, API gateways). Phase 0 is the vocabulary layer: interviews assume you can reason about protocol trade-offs, pick the right communication paradigm, and explain what the edge does before a request ever reaches your servers.

```mermaid
flowchart TD
    Client["Client"] --> DNS["DNS (Geo-DNS / Anycast)"]
    DNS --> CDN["CDN Edge (PoP)"]
    CDN --> GW["API Gateway / Reverse Proxy"]
    GW --> L7["Layer 7 (HTTP / gRPC / WebSocket)"]
    L7 --> L4["Layer 4 (TCP / UDP)"]
```

---

## Core Topics (one directory each)

| # | Core Topic | Directory | Notes + Go demos |
|---|------------|-----------|------------------|
| 1 | **Network Protocols & Transport** | [`01-network-protocols/`](01-network-protocols/README.md) | OSI L4 vs L7, TCP vs UDP (HOL blocking, congestion control), sockets from scratch (ports, framing, `epoll`), HTTP/1.1 → HTTP/2 → HTTP/3/QUIC |
| 2 | **Communication Paradigms** | [`02-communication-paradigms/`](02-communication-paradigms/README.md) | REST, gRPC & Protocol Buffers, WebSockets, SSE, Long vs Short Polling |
| 3 | **Edge & Perimeter Infrastructure** | [`03-edge-infrastructure/`](03-edge-infrastructure/README.md) | DNS (Geo-DNS, Anycast, TTL), CDN (PoPs, caching), API Gateways & Reverse Proxies |

Each core-topic directory contains:
- a `README.md` — dense, exam-ready bullets with analogies for every subtopic in the phase's "Core Topics to Master" list;
- a `code/` directory — runnable **Go** demonstrations (stdlib only), e.g. `cd 01-network-protocols/code && go run ./tcp-vs-udp`.

---

## Suggested reading order

1. **Network Protocols & Transport** first — the *pipe* (TCP/UDP, HTTP evolution).
2. **Communication Paradigms** — the *shapes of conversation* you can put on that pipe (REST/gRPC/WebSocket/polling).
3. **Edge & Perimeter Infrastructure** — everything that stands *between* the client and your origin (DNS, CDN, gateways).
