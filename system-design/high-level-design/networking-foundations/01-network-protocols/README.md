# HLD 1 · Network Protocols and Transport

> **Status:** 🟡 written, not fully verified (see the Verification note).

> **Module question:** When a request crosses the network to the ticketing platform, which layer guarantees what (delivery, order, sending rate, message meaning), and which layer still stalls you when one packet is lost?
> **Cross-cutting threads:** Failure modes · Tradeoff ledger
> **Domain spine:** The concert-ticketing platform's **event page** (read-heavy, mobile-heavy), with **seat inventory**, **orders**, **payments**, **notifications** and **search** behind it. The on-sale morning is the stress case.
> **Prerequisites:** basic networking vocabulary (IP address, packet, request and response). This is the first module; the course overview is the [HLD root README](../../README.md).
> **Runnable code:** two Go demos (standard library only). From this module's folder: `cd code && go run ./tcp-vs-udp` and `cd code && go run ./http-evolution`.

Part of [Phase 0 · Networking foundations](../README.md). The next module, [HLD 2 · Communication Paradigms](../02-communication-paradigms/README.md), builds REST, gRPC and Protocol Buffers, WebSockets, SSE and polling on top of what this one settles.

---

## Contents

1. [Opening scene](#opening-scene-the-on-sale-morning)
2. [Layers: L4 vs L7](#1-layers-l4-vs-l7)
3. [TCP](#2-tcp)
4. [TCP congestion control](#3-tcp-congestion-control)
5. [UDP](#4-udp)
6. [HTTP/1.1](#5-http11)
7. [HTTP/2](#6-http2)
8. [QUIC and HTTP/3](#7-quic-and-http3)
9. [Head-of-line blocking: which layer, which version](#8-head-of-line-blocking-which-layer-which-version)
10. [Failure modes](#failure-modes)
11. [Worked example: the on-sale morning](#worked-example-the-on-sale-morning)
12. [Design exercise](#design-exercise)
13. [Where the literature disagrees](#where-the-literature-disagrees)
14. [Sources](#sources)

*Failure codes F1 to F10 are this course's own list, named in the [Failure modes](#failure-modes) section, and listed under Unsupported.*

---

## Opening scene: the on-sale morning

The ticketing platform moves its event page from HTTP/1.1 to HTTP/2 the week before a big on-sale. The reasoning is sound: a browser opens several connections per host under HTTP/1.1, each one costs the server memory, and HTTP/2 puts every request on one connection. The load test, run from wired machines with no packet loss, shows the page load time falling by more than half.

At 10:00 the sale opens. Server-side dashboards stay green: the event-page service answers in tens of milliseconds, and CPU is flat. But the support queue fills with "the seat map spins forever", and almost every complaint comes from phones on the cellular network around the venue. Real-user monitoring shows a mobile page-load p99 (the 99th-percentile load time) several times the desktop one.

The engineers who built the migration are puzzled. HTTP/2 multiplexes, so one slow response cannot hold up the others; that was the whole point. They are right about that, and it is not the problem. The phones sit on a lossy link. Every request from a phone shares one TCP connection, so when one segment is lost, TCP holds back every byte that arrived after the gap until the lost segment is retransmitted. The seat-map call is a victim of an image that happened to be in flight at the same moment. In the load test there was no loss, so the stall never appeared.

The next morning the team enables HTTP/3, expecting the fix. A share of clients sit behind networks that drop UDP, so, in this incident, their browsers fall back to HTTP/2 over TCP (section 7 describes the fallback). The dashboard says "HTTP/3 enabled", the complaints from those users do not change, and nothing alerts.

*The incident is invented for the spine; its numbers are illustrations, not measurements.*

> **Core mistake (the module in one line):** treating "multiplexed" as "no head-of-line blocking", instead of asking which layer still delivers bytes in order, and what happens when the layer below the one you upgraded drops a packet.

---

## 1. Layers: L4 vs L7

**Two models, one vocabulary.** The OSI Basic Reference Model has seven layers: Application (7), Presentation (6), Session (5), Transport (4), Network (3), Data Link (2), Physical (1) (`itux200osi`). The Internet protocol suite, as specified for hosts, has four: application, transport, internet and link (`rfc1122hosts`). RFC 1122 says the Internet application layer "essentially combines the functions of the top two layers -- Presentation and Application -- of the OSI reference model" (`rfc1122hosts`). So "L7" in everyday speech labels everything above the transport protocol, and this module names no separate L5 or L6 protocol. The numbers L4 and L7 come from OSI; the protocols come from the Internet suite. Using them together is a naming convention.

| OSI layer | What the standard says it does | Internet-suite examples |
| :--- | :--- | :--- |
| 7 Application | "the sole means for the application process to access the OSIE" (`itux200osi`) | HTTP, DNS, and the protocols in [HLD 2](../02-communication-paradigms/README.md) |
| 4 Transport | "transparent transfer of data between session-entities" that "relieves them from any concern with the detailed way in which reliable and cost effective transfer of data is accomplished"; its protocols have "end-to-end significance" (`itux200osi`) | TCP, UDP (`rfc1122hosts`); QUIC, a transport carried in UDP datagrams, listed here because the module treats it as transport (`rfc9000quic`) |
| 3 Network | "provides to the transport-entities independence of routing and relay considerations" (`itux200osi`) | IP (`rfc1122hosts`) |
| 2 Data Link | "detects and possibly corrects errors which may occur in the Physical Layer" (`itux200osi`) | link-layer protocols (`rfc1122hosts`) |
| 1 Physical | "provides the mechanical, electrical, functional and procedural means to activate, maintain, and de-activate physical-connections for bit transmission" (`itux200osi`) | wire, radio |

**Why L4 exists.** IP gives no end-to-end guarantee: "IP datagrams may arrive at the destination host damaged, duplicated, out of order, or not at all. The layers above IP are responsible for reliable delivery service when it is required" (`rfc1122hosts`). IP addresses hosts, not processes. A transport protocol adds port numbers to "identify application services and to multiplex distinct flows between hosts", and a TCP connection is "identified by a pair of sockets" (`rfc9293tcp`). The consequence, derived from those two sentences: many clients can hold connections to the same server port at once, because each connection is a different pair of sockets.

**What L7 adds.** HTTP semantics (methods, status codes, fields) are defined once, in a document that "defines aspects of the protocol that are shared by all versions" (`rfc9110http`). HTTP/1.1, HTTP/2 and HTTP/3 are three ways to carry those same semantics: HTTP/2 is "an optimized expression of the semantics" of HTTP (`rfc9113http2`), and HTTP/3 is "a mapping of HTTP semantics over QUIC" (`rfc9114http3`). Keep that split in mind for the whole module. The **L4 protocol decides how bytes get there** (reliability, order, pacing). The **L7 protocol decides what the bytes mean and how request messages map onto the transport's connections and streams**.

```mermaid
flowchart TB
    subgraph H1["HTTP/1.1"]
        A1["HTTP/1.1 messages"] --> T1["TLS"] --> C1["TCP"] --> I1["IP"]
    end
    subgraph H2["HTTP/2"]
        A2["HTTP/2 frames and streams"] --> T2["TLS"] --> C2["TCP"] --> I2["IP"]
    end
    subgraph H3["HTTP/3"]
        A3["HTTP/3 frames"] --> Q3["QUIC: streams, loss recovery, congestion control, TLS 1.3 handshake"] --> U3["UDP"] --> I3["IP"]
    end
```

*TLS is drawn between HTTP and TCP because that is where it runs for HTTP/1.1 and HTTP/2; for HTTP/3, QUIC "integrates the TLS handshake" (`rfc9000quic`).*

### Rules people get wrong

* **"TCP/IP is the seven-layer model."**
  * The host requirements RFC defines four layers and folds OSI's top two into one (`rfc1122hosts`).
  * Which OSI number TLS gets is a naming convention. RFC 8446's abstract says "TLS allows client/server applications to communicate over the Internet in a way that is designed to prevent eavesdropping, tampering, and message forgery" (`rfc8446tls13`). The RFC does not mention OSI, so any OSI number for TLS is our inference.
* **"QUIC is L7 because it runs on UDP."**
  * RFC 9000 calls QUIC "a secure general-purpose transport protocol" whose packets are "carried in UDP datagrams" (`rfc9000quic`).
  * It is a transport protocol carried inside UDP datagrams. The module treats it as transport; no OSI number fits it cleanly (see the tradeoff above).
* **"A frame is a frame."**
  * HTTP/2 has frames (`rfc9113http2`). QUIC has frames inside packets (`rfc9000quic`). The data-link layer has its own frames, by convention.
  * A TCP unit is a "segment", sent "as an Internet Protocol (IP) datagram" (`rfc9293tcp`). Say which layer when you use a unit name.
* **"The port identifies the process."**
  * RFC 9293 says ports identify application services and multiplex flows; RFC 768's source port "indicates the port of the sending process" (`rfc9293tcp`, `rfc768udp`). A server port names a service endpoint, not a process: several processes can sit behind one service, and one process can hold many ports. Use "service endpoint" and you are right under both.

> Where L4 vs L7 matters for **load balancers** (what each can see and route on) is owned by [HLD 4 · Load Balancing](../../scalability-building-blocks/01-load-balancing/README.md). Where DNS and CDNs sit before any of this starts is owned by [HLD 3 · Edge Infrastructure](../03-edge-infrastructure/README.md). This module only fixes the vocabulary.

> **Tradeoff (the ledger entry):** Speaking in OSI numbers (L4, L7) while reasoning in Internet-suite terms costs precision (QUIC and TLS fit no number cleanly); accepted because the transport-versus-application split is the one that drives every design decision here.

---

## 2. TCP

RTT (round-trip time) is the time for a packet to reach the peer and come back.

**What it provides.** "TCP provides a reliable, in-order, byte-stream service to applications." Reliability is "detecting packet losses (via sequence numbers) and errors (via per-segment checksums), as well as correction via retransmission." It is connection oriented, bidirectional, and multiplexes flows by port (`rfc9293tcp`).

Two consequences follow directly. First, the service is a **byte stream**: TCP defines no message boundaries, so the application protocol on top (HTTP framing, for example) must mark where one message ends (derived from `rfc9293tcp`). Second, **in-order delivery is a promise to the application**: the receiver cannot hand bytes 2000 onward to the application while bytes 1000 to 1999 are missing (derived from `rfc9293tcp`).

**The handshake.** A connection starts with the three-way handshake. The simplest case in RFC 9293 is SYN, then SYN-ACK, then an ACK; line 5 of its Figure 6 shows that third segment carrying data (`rfc9293tcp`). The RFC gives the principal reason for the handshake as "to prevent old duplicate connection initiations from causing confusion" (`rfc9293tcp`).

```mermaid
sequenceDiagram
    participant C as Client (Peer A)
    participant S as Server (Peer B)
    C->>S: SYN (seq=100)
    S->>C: SYN, ACK (seq=300, ack=101)
    C->>S: ACK (seq=101, ack=301) + first data
    Note over C,S: Client can send data after 1 RTT; the server receives it 1.5 RTT after the client started
```

*The figure follows RFC 9293's Figure 6 (`rfc9293tcp`); the timing note is derived from it.*

A fresh connection therefore costs a request-response exchange one extra round trip: the request leaves after the SYN-ACK arrives (1 RTT), reaches the server at 1.5 RTT, and the response is back at 2 RTT (derived). TCP Fast Open can place data in the SYN and save up to a round trip, but RFC 7413 is Experimental and warns that "the data in the SYN could be replayed to an application in some rare circumstances", so applications "should not use TFO unless they can tolerate this issue" (`rfc7413tfo`).

**Recovering from loss.** A receiver that gets an out-of-order segment SHOULD send an immediate duplicate ACK, and the sender's fast retransmit (RFC 5681 section 3.2) acts on the arrival of 3 duplicate ACKs; without them the sender waits for its retransmission timer (`rfc5681congestion`). The timer starts at 1 second until an RTT has been measured, and a computed timeout shorter than 1 second SHOULD be rounded up to 1 second (`rfc6298rto`). Put those together (derived, with zero server time and zero spacing between segments; section B lists the assumptions): a loss with at least three segments behind it is repaired in about one round trip, measured from when the lost segment would have arrived (section B), and a **tail loss with fewer than three segments behind it waits for the timer, which is at least a second under the RFC 6298 floor**. While the gap exists, the receiver holds every later segment; that is head-of-line (HOL) blocking at the transport layer.

**Giving up.** TCP does not retry forever. Past a threshold R2 of retransmissions of the same segment, it closes the connection, and implementations SHOULD inform the application already at the lower threshold R1 (`rfc9293tcp`). So TCP's contract is in-order delivery of what it acknowledges, or a closed connection the application can detect; it does not guarantee delivery (inference from R1 and R2, where the RFC states the notification only as a SHOULD at R1).

| TCP gives you | TCP does not give you |
| :--- | :--- |
| reliable, in-order byte stream (`rfc9293tcp`) | message boundaries (derived from "byte-stream") |
| detection of loss and corruption, repaired by retransmission (`rfc9293tcp`) | independence between data: a gap holds back all later bytes (derived) |
| sending rate against the network (next section) | delivery when the path is dead: the connection is closed after R2 (`rfc9293tcp`) |

### Rules people get wrong

* **"TCP guarantees delivery."** It guarantees in-order delivery or a failure report. A write the local TCP accepted can still end in a closed connection (`rfc9293tcp`).
* **"The handshake delays every request by two round trips."** The client's first data leaves after one RTT, in the third segment (`rfc9293tcp`, Figure 6), so a first request-response on a fresh connection takes 2 RTT, one more than on an open connection.
* **"Head-of-line blocking means a slow server."** Here it means the receiver reordering bytes. The server could have answered instantly.
* **"A lost packet only delays its own data."** Under TCP it delays every byte behind it in the same connection (derived from in-order delivery).

> **Tradeoff (the ledger entry):** Defaulting request/response traffic to TCP costs a setup round trip and stalls of everything behind a lost segment; accepted because the application receives an ordered, complete byte stream without writing its own recovery.

---

## 3. TCP congestion control

**Why it exists.** In October 1986 the Internet had the first of a series of "congestion collapses": throughput from LBL to UC Berkeley, "sites separated by 400 yards and two IMP hops", "dropped from 32 Kbps to 40 bps" (`jacobson1988revision`). The fix was algorithms in the sender, standardized as four: slow start, congestion avoidance, fast retransmit and fast recovery (`rfc5681congestion`). The table below covers the two growth phases and the timer loss; fast retransmit and fast recovery are named but not tabulated. RFC 5681 says they "were devised in [Jac88] and [Jac90]" (it cites Jac90, which this module does not fetch) and that a TCP "MUST NOT be more aggressive" than they allow (`rfc5681congestion`). Its reference [Jac88] is Jacobson's 1988 paper (`jacobson1988congestion`).

**Two windows.** The sender may have at most min(cwnd, rwnd) bytes outstanding. `rwnd` is the receiver's advertised window (what the receiver can buffer); `cwnd` is the sender's own congestion window (what the network seems to carry) (`rfc5681congestion`). They answer different questions: flow control protects the receiver, congestion control protects the path.

| Phase or event | Rule (from the RFC) | Shape |
| :--- | :--- | :--- |
| Slow start | while cwnd < ssthresh, increase cwnd by at most SMSS (one full-sized segment) for each ACK that acknowledges new data (`rfc5681congestion`) | window opens "exponentially in time" (`jacobson1988revision`); at most doubling per RTT (derived); when cwnd equals ssthresh, either algorithm may run (`rfc5681congestion`) |
| Congestion avoidance | while cwnd > ssthresh, increase cwnd by roughly one full-sized segment per RTT (`rfc5681congestion`) | linear |
| Loss by timer | `ssthresh` (slow-start threshold) MUST be set to no more than `max(FlightSize / 2, 2*SMSS)`, where FlightSize is the data outstanding in the network (`rfc5681congestion`) | ssthresh is about half of FlightSize (not below 2 segments), then cwnd is set to the loss window of 1 segment (`rfc5681congestion`) |

Linear increase plus a multiplicative cut is what the paper calls "additive increase / multiplicative decrease" (the abbreviation **AIMD** is ours). Jacobson's implementation used the constants 0.5 (decrease) and 1 (increase), and warned that a symmetric multiplicative increase "will oscillate wildly" (`jacobson1988revision`). The signal is loss: RFC 5681 says the algorithms work "in terms of using loss as the signal of congestion", and that Explicit Congestion Notification "could also be used" (`rfc5681congestion`).

### Rules people get wrong

* **"Congestion control is a TCP-only concern."**
  * QUIC specifies its own, "similar to TCP NewReno", and begins every connection in slow start (`rfc9002quicrecovery`).
  * An application using raw UDP SHOULD control its sending rate itself (`rfc8085udpusage`).
* **"Flow control and congestion control are the same thing."** Different windows, different owners (`rfc5681congestion`).
* **"A reused connection keeps its window."** After an idle period the window falls to the restart window, which RFC 5681 defines as min(IW, cwnd) (`rfc5681congestion`). Keeping a connection open saves the handshake; it does not keep the ramp-up.

> **Tradeoff (the ledger entry):** Congestion control costs ramp-up time on every new connection and a cut on every loss (a timer loss sets cwnd to one segment; ssthresh is about half of FlightSize); accepted because without it, senders that respond to loss by sending harder collapse the network, as the 1986 measurement shows (`jacobson1988revision`).

---

## 4. UDP

**What it is.** RFC 768 defines a datagram service "with a minimum of protocol mechanism", "transaction oriented", where "delivery and duplicate protection are not guaranteed", and points applications that need ordered reliable streams to TCP (`rfc768udp`). The header has four fields (source port, destination port, length, checksum) and the minimum length is eight octets (`rfc768udp`). There is no connection setup, acknowledgement or ordering in the document.

**What you inherit.** RFC 8085 spells out what falls to the application (`rfc8085udpusage`):

* applications that need reliable delivery "MUST implement an appropriate mechanism themselves";
* UDP "does not protect against datagram duplication", and duplicates can arrive much later than the first copy;
* applications that need ordered delivery "MUST reestablish datagram ordering themselves", and the delay by which a datagram can be reordered or duplicated has no well-defined upper bound (RFC 8085 says there is "no well-defined upper boundary"), so the RFC sets a working target instead: applications "SHOULD be robust to the reception of delayed or duplicate packets that are received within this 2-minute interval" (`rfc8085udpusage`, the TCP maximum segment lifetime, which RFC 8085 says "SHOULD be used by other protocols, including UDP");
* retransmission "can increase network load in response to congestion, worsening that congestion".

And the congestion-control obligation does not disappear: "If an application or protocol chooses not to use a congestion-controlled transport protocol, it SHOULD control the rate at which it sends UDP datagrams" (`rfc8085udpusage`). Applications that exchange only a few UDP datagrams with a destination "SHOULD still control their transmission behavior by not sending on average more than one UDP datagram per RTT to a destination" (`rfc8085udpusage`).

| | TCP | UDP | QUIC (section 7) |
| :--- | :--- | :--- | :--- |
| Connection setup | three-way handshake (`rfc9293tcp`) | none (`rfc768udp`) | combined transport and TLS 1.3 handshake (`rfc9000quic`) |
| Delivery | reliable, in order (`rfc9293tcp`) | not guaranteed, may duplicate or reorder (`rfc768udp`, `rfc8085udpusage`) | reliable per stream (`rfc9000quic`) |
| Congestion control | RFC 5681 says a TCP MUST NOT be more aggressive than its algorithms allow (`rfc5681congestion`) | none inherent; application SHOULD (`rfc8085udpusage`) | built in (`rfc9002quicrecovery`) |
| Blocks later data behind a loss | yes, whole connection (derived) | no | only streams with data in the lost packet (`rfc9000quic`) |
| Fits | request/response APIs, anything where loss or reordering is unacceptable and you do not want to write recovery | single-datagram exchanges such as DNS, whose "strict request-response communication pattern ... typically completes within seconds" (`rfc8085udpusage`); media where the application chooses what to do about loss (RFC 8085 names RTP/RTCP among the UDP protocols it discusses, `rfc8085udpusage`); building a new transport (QUIC) | HTTP/3 (`rfc9114http3`) |

### Rules people get wrong

* **"UDP has no head-of-line blocking, so it is the low-latency choice."** The transport does not hold datagrams back, but an application that needs order must rebuild it (`rfc8085udpusage`), and then the hold-back reappears in the application. UDP moves the decision; it does not remove the need.
* **"UDP is unreliable, so it has no rules."** The congestion-control duty applies (`rfc8085udpusage`).
* **"Lost UDP datagrams are reported."** Nothing in RFC 768 reports a drop; the sender learns only if the application adds acknowledgements (`rfc768udp`).

> **Tradeoff (the ledger entry):** Choosing UDP costs writing and owning your own loss recovery, ordering, deduplication and rate control; accepted only where a late or missing datagram is better handled by the application than by a transport that stalls, or where a new transport such as QUIC is being built on it.

---

## 5. HTTP/1.1

* **One request in flight per connection, by default.** HTTP/1.1 "defaults to the use of 'persistent connections', allowing multiple requests and responses to be carried over a single connection" (`rfc9112http11`). Persistence saves the TCP (and TLS) setup per request; it is not concurrency. That clients send one request at a time on a persistent connection is the module's default reading (inference): the quoted text does not state a one-at-a-time default.
* **Pipelining sends requests early but returns responses in order.** A client "MAY 'pipeline' its requests (i.e., send multiple requests without waiting for each response)", but the server "MUST send the corresponding responses in the same order that the requests were received" (`rfc9112http11`). A slow first response therefore delays every response behind it: HOL blocking at the HTTP layer. RFC 9113 says pipelining "only partially addressed request concurrency and still suffers from application-layer head-of-line blocking" and that "HTTP/1.0 and HTTP/1.1 clients use multiple connections to a server to make concurrent requests" (`rfc9113http2`).
* **In practice pipelining is off.** MDN states that "HTTP pipelining is not activated by default in modern browsers", citing buggy proxies and implementation complexity (`mdndocs2026connections`).
* **Multiple connections are the workaround, and they cost.** RFC 9112 says a client "ought to limit the number of simultaneous open connections", that the specification sets no number, that each connection "consumes server resources", and that many parallel connections can cause congestion "that would not have been present if fewer parallel connections had been used" (`rfc9112http11`).

### Rules people get wrong

* **"Keep-alive is pipelining."** Keep-alive (persistence) reuses a connection one request at a time; pipelining sends several requests before the first response (`rfc9112http11`).
* **"HTTP/1.1 clients are limited to six connections."** The standard names no number (`rfc9112http11`); any specific figure is a client's choice.

> **Tradeoff (the ledger entry):** Serving HTTP/1.1 clients over several parallel connections costs server memory and aggregate congestion; accepted for clients that cannot speak HTTP/2, because a loss on one parallel connection does not stall requests on the others.

---

## 6. HTTP/2

* **Same semantics, new framing.** HTTP/2 keeps HTTP semantics and changes how messages travel: "binary message framing" and a "stream", defined as "an independent, bidirectional sequence of frames exchanged between the client and server within an HTTP/2 connection". A single connection can hold many concurrently open streams, with either endpoint interleaving frames from multiple streams (`rfc9113http2`).
* **One connection per host and port pair.** Clients "SHOULD NOT open more than one HTTP/2 connection to a given host and port pair" (`rfc9113http2`). That is what makes a single lost segment matter: every stream rides it.
* **Header compression.** HPACK compresses header fields (`rfc7541hpack`); RFC 9113 motivates it by noting that fields are "repetitive and verbose" (`rfc9113http2`).
* **Concurrency is a setting, and the default is unlimited.** `SETTINGS_MAX_CONCURRENT_STREAMS` has no limit initially, and "it is recommended that this value be no smaller than 100" (`rfc9113http2`). A server that never sets it leaves stream count unbounded (F8).
* **What it fixed and what it did not.** HTTP/2 removes the response-order queue of pipelined HTTP/1.1, because frames from different streams interleave. RFC 9113 states the limit in one line: "TCP head-of-line blocking is not addressed by this protocol" (`rfc9113http2`). It also says that using streams "introduces contention over use of the TCP connection, resulting in blocked streams", which flow control at stream and connection level is there to manage (`rfc9113http2`).
* **Priority and push.** RFC 9113 deprecates the priority signalling of RFC 7540. Server push remains in the specification as an optional mode, which a client can switch off with `SETTINGS_ENABLE_PUSH` (`rfc9113http2`). Chrome announced in 2022 that it would disable it by default from Chrome 106; this module does not check whether that shipped (see [Where the literature disagrees](#where-the-literature-disagrees)).

```mermaid
flowchart LR
    S1["Stream 1: seat map"] --> TCP
    S2["Stream 2: hero image"] --> TCP
    S3["Stream 3: price API"] --> TCP
    TCP["ONE TCP byte stream<br/>(in order)"] --> NET["network: one segment lost"]
    NET -. "gap: later bytes of ALL streams wait" .-> TCP
```

### Rules people get wrong

* **"HTTP/2 solved head-of-line blocking."** It solved the HTTP-message layer. The transport layer still serializes (`rfc9113http2`).
* **"More HTTP/2 connections would fix the stall."** The RFC says clients SHOULD NOT open more than one per host and port (`rfc9113http2`); the escape is a different transport, not more of the same.
* **"HTTP/2 push is deprecated."** The RFC retains it; priority signalling is what RFC 9113 deprecates (`rfc9113http2`).

> **Tradeoff (the ledger entry):** HTTP/2 on one TCP connection costs a shared fate between all streams when a segment is lost; accepted because it removes the response-order queue of pipelined HTTP/1.1 and the cost of many connections, and on low-loss paths the stall is rare (assumption: our paths between data-centre services have low loss; no fetched source measures this).

---

## 7. QUIC and HTTP/3

**QUIC in one paragraph.** QUIC is a transport that runs in UDP datagrams. It provides streams (ordered byte sequences, bidirectional or unidirectional, with credit-based limits on stream creation and data), reliable delivery, congestion control, a handshake that combines transport and TLS 1.3 negotiation, and connection identifiers that let a connection move between network paths (`rfc9000quic`). Its loss detection and congestion control are specified in RFC 9002 (`rfc9002quicrecovery`) and its TLS use in RFC 9001 (`rfc9001quictls`).

**Where head-of-line blocking goes.** "One of the benefits of QUIC is avoidance of head-of-line blocking across multiple streams. When a packet loss occurs, only streams with data in that packet are blocked waiting for a retransmission to be received, while other streams can continue making progress. Note that when data from multiple streams is included in a single QUIC packet, loss of that packet blocks all those streams from making progress" (`rfc9000quic`). Three qualifications apply to that quote:

* **Packets can carry several streams**, so the blocked set is "streams in the lost packet", not "one stream". The RFC advises implementations to include as few streams as necessary in outgoing packets (`rfc9000quic`).
* **Within a stream the order is kept.** Endpoints "MUST be able to deliver stream data to an application as an ordered byte stream" and must buffer out-of-order data up to the flow-control limit (`rfc9000quic`).
* **Header compression can bring it back.** HTTP/3 does not use HPACK, because "it would induce head-of-line blocking for field sections due to built-in assumptions of a total ordering across frames on all streams". QPACK lets the encoder choose: references to the dynamic table (the table of field entries both sides keep) "risk head-of-line blocking" until the entry is acknowledged, while static-table and literal references "never risk head-of-line blocking" (`rfc9204qpack`).

**Loss recovery and congestion control.** QUIC declares a packet lost when a later packet has been acknowledged and either the packet is 3 packets behind (recommended `kPacketThreshold`) or it was sent more than 9/8 of an RTT (recommended `kTimeThreshold`) before a later packet was acknowledged, with the larger of the smoothed and latest RTT as the RTT (both are 80 ms in the model) (`rfc9002quicrecovery`). A packet not yet declared lost stays on a loss timer set 9/8 RTT after it was sent (our reading of RFC 9002's loss-time rule, `rfc9002quicrecovery`); if no later packet is acknowledged, a probe timeout (PTO) fires, whose value this module does not derive. The congestion controller is sender-side, "similar to TCP NewReno", per path, and every connection starts in slow start, with an initial window of ten times the maximum datagram size as a SHOULD, limited to the larger of 14,720 bytes or twice the maximum datagram size (`rfc9002quicrecovery`).

**Handshake.** QUIC integrates the TLS handshake and is "structured to permit the exchange of application data as soon as possible" (`rfc9000quic`). In the 1-RTT handshake of RFC 9000's Figure 5 the client sends application data in its second flight; in the 0-RTT handshake of Figure 6 the client sends it in its first flight (`rfc9000quic`). 0-RTT "requires some form of prior communication or configuration" (`rfc9000quic`) and is replayable: the application data "can be replayed by an attacker, so 0-RTT is not suitable for carrying instructions that might initiate any action that could cause unwanted effects if replayed" (`rfc9001quictls`). TLS 1.3 itself says that for 0-RTT data "there are no guarantees of non-replay between connections" (`rfc8446tls13`). Replay by an attacker and a client's own automatic retry are different risks: the first is the 0-RTT concern above, the second is the retry rule for non-idempotent methods in `rfc9110http`.

**Migration.** Connection identifiers let a connection "survive changes to endpoint addresses (IP address and port)". Only clients are able to migrate in this version of QUIC, an endpoint MUST NOT initiate connection migration before the handshake is confirmed, and a changed peer address requires path validation (`rfc9000quic`). RFC 9000 names NAT rebinding (a NAT changing the address and port it maps for a client) as one of the address-mapping changes a connection can survive (`rfc9000quic`); the endpoint did not choose that change.

**HTTP/3.** HTTP/3 maps HTTP semantics onto QUIC streams (`rfc9114http3`). A client learns of HTTP/3 from an `Alt-Svc` advertisement (a response header that names another endpoint for the same origin); the `h3` token of ALPN (the TLS extension that picks the application protocol) then selects HTTP/3 on the QUIC connection. "Connectivity problems (e.g., blocking UDP) can result in a failure to establish a QUIC connection; clients SHOULD attempt to use TCP-based versions of HTTP in this case" (`rfc9114http3`). That fallback is, in our reading (inference), what makes HTTP/3 deployable, and what makes a silent loss of HTTP/3 possible (F10).

```mermaid
sequenceDiagram
    participant B as Browser
    participant E as Event-page origin
    B->>E: HTTP/2 over TCP + TLS (first visit)
    E-->>B: response + Alt-Svc: h3=":443"
    B->>E: QUIC handshake over UDP (next visit)
    alt UDP reachable
        E-->>B: HTTP/3 streams
    else UDP blocked
        B->>E: stay on HTTP/2 over TCP (RFC 9114 SHOULD)
    end
```

*The `Alt-Svc` header is in RFC 9114 section 3.1.1, and the TCP fallback sentence is in section 3.2 (`rfc9114http3`); the port in the figure is our example.*

### Rules people get wrong

* **"QUIC/HTTP/3 removes head-of-line blocking."** It removes it across streams that do not share a lost packet. It keeps it inside each stream, inside a shared lost packet, and, depending on the encoder, in the header-compression state (`rfc9000quic`, `rfc9204qpack`).
* **"UDP-based means unreliable and unpaced."** QUIC is reliable and congestion controlled (`rfc9000quic`, `rfc9002quicrecovery`).
* **"0-RTT is a free latency win."** It is replayable and needs prior contact; do not put state-changing requests in it (`rfc9001quictls`).
* **"HTTP/3 is faster."** The mechanisms above are specified; this module cites no measurement of HTTP/3 against HTTP/2, so it makes no measured speed claim; the model figures in the worked example are derived from flight counts and assumptions, not measured. Measure it on your own traffic.
* **"Either side can migrate."** In version 1, only clients (`rfc9000quic`).

> **Tradeoff (the ledger entry):** Offering HTTP/3 alongside HTTP/2 costs running and observing two transport paths (UDP and TCP) and a fallback that can hide a failure; accepted because a lost packet then stalls only the streams in it, and the TCP path keeps clients behind UDP-blocking networks working.

---

## 8. Head-of-line blocking: which layer, which version

The same two words describe four different mechanisms. Settle which one you mean before arguing about versions.

| Blocking mechanism | HTTP/1.1 | HTTP/2 | HTTP/3 |
| :--- | :--- | :--- | :--- |
| **(a) Response order at the HTTP layer** | present when pipelining: responses must return in request order; otherwise one request in flight (`rfc9112http11`) | removed relative to pipelined HTTP/1.1: frames of different streams interleave (`rfc9113http2`) | removed: each request-response pair uses its own QUIC stream, and streams are independent (`rfc9114http3`, `rfc9000quic`) |
| **(b) Transport in-order delivery shared by several requests** | present only with pipelining; by default one request per connection, and clients open several connections to limit it (`rfc9112http11`) | **present**: all streams share one TCP connection; "TCP head-of-line blocking is not addressed" (`rfc9113http2`) | **removed across streams**: only streams with data in the lost packet wait, and a packet that carries several streams stalls them together (`rfc9000quic`) |
| **(c) Order inside one stream** | not applicable | present: stream data rides TCP's ordered bytes (derived) | present: a stream is an ordered byte stream (`rfc9000quic`) |
| **(d) Header-compression state** | not applicable; HPACK compresses HTTP/2 fields (`rfc7541hpack`) | present: HPACK assumes a total order across frames on all streams (`rfc9204qpack`); on one TCP connection TCP supplies that order (inference) | QPACK: dynamic-table references can block until acknowledged; the encoder chooses (`rfc9204qpack`) |

Reading the table by version: **HTTP/1.1 has (a) only when pipelining is used; by default each connection carries one request, so (b) concerns one request per connection. HTTP/2 removes (a) (relative to pipelined HTTP/1.1) and introduces (b), because every request now shares one TCP connection; it also has (d) through HPACK. HTTP/3 removes (b) across streams except when a lost packet is shared, and keeps (c) and an encoder-controlled (d).** Under the default model the step to HTTP/2 removes nothing HTTP/1.1 has and introduces (b), so the demo's closing line, "each evolution step removes one layer of head-of-line blocking", holds for that step only if pipelining is assumed; for the step to HTTP/3 it needs the shared-packet caveat above.

```mermaid
flowchart LR
    L["one packet lost<br/>carrying data of stream 2"] --> T{"transport"}
    T -->|"TCP (HTTP/1.1, HTTP/2)"| A["every byte behind the gap waits:<br/>streams 1..N on that connection"]
    T -->|"QUIC (HTTP/3)"| B["only streams with data in that packet wait<br/>(stream 2; more if the packet was shared)"]
```

The demo [`code/http-evolution/main.go`](code/http-evolution/main.go) shows (a) and (b) with scripted timelines; see the [worked example](#worked-example-the-on-sale-morning) for what it does and does not model.

---

## Failure modes

The F-codes are this course's own list (see the Unsupported section). This module's mapping:

| Code | How it shows up here | Source or derivation | What to do |
| :--- | :--- | :--- | :--- |
| **F1** single point of failure | one HTTP/2 connection carries every stream, so one lost segment is a shared fate | `rfc9113http2`, `rfc9293tcp` | offer HTTP/3, whose lost packet stalls only its own streams; keep a TCP path for UDP-blocked clients (the F10 row covers its silent failure) |
| **F3** retry storm | senders that retransmit into a congested path make it worse; TCP doubles its retransmission timer on each timeout (RFC 6298 section 5.5), UDP applications must back off themselves | `rfc8085udpusage`, `rfc6298rto` | rely on congestion control; give UDP applications the same duty |
| **F4** cascading failure | congestion collapse took a link from 32 Kbps to 40 bps; at the application level a stalled connection stalls all its streams | `jacobson1988revision`, `rfc9113http2` | congestion control; per-request timeouts above the transport |
| **F7** duplicate or lost message | UDP duplicates and late copies; 0-RTT and TCP Fast Open replay | `rfc8085udpusage`, `rfc9001quictls`, `rfc7413tfo` | keep state-changing requests out of early data; make handlers idempotent (see [HLD 13](../../asynchronous-processing/02-delivery-semantics/README.md)) |
| **F8** unbounded growth | HTTP/2 stream limit is unbounded until set; receivers buffer out-of-order data up to the flow-control limit; every connection costs the server memory | `rfc9113http2`, `rfc9000quic`, `rfc9112http11` | set `SETTINGS_MAX_CONCURRENT_STREAMS`; cap connections per client |
| **F9** time and clock assumptions | retransmission timers (1 s floor), 2-minute delayed-duplicate window, TIME-WAIT (the state the closing side holds after the close) of 2 MSL (MSL is 2 minutes in RFC 8085, so 4 minutes; the 2-minute robustness target of section 4 is separate) | `rfc6298rto`, `rfc8085udpusage`, `rfc9293tcp` | treat timers as the cost of a tail loss; do not assume a lost segment is repaired in one RTT |
| **F10** silent failure | UDP drops are not reported; HTTP/3 falls back to TCP without telling the user; TCP informs the application at R1, before R2 (SHOULD) | `rfc768udp`, `rfc9114http3`, `rfc9293tcp` | record the negotiated protocol per request and alert on the HTTP/3 share |

F2 (hot spot), F5 (split brain) and F6 (stale or lost write) do not arise at this layer in a way this module's sources support; they belong to later modules.

---

## Worked example: the on-sale morning

**Assumptions (ours), used throughout.** Round-trip time between a phone and the event-page origin: RTT = 80 ms (smoothed and latest RTT both equal it). One page load issues 30 requests, all on one connection; the model counts only the seat-map transfer, and the other 29 are assumed to send nothing during it. A segment carries 1,460 bytes of payload, the SMSS of section 3. The seat-map payload is 200,000 bytes. The phone and the origin share the same RTT (assumption). Server processing time, transmission time, queueing and spacing between segments are ignored (zero spacing); the server starts responding as soon as the request arrives; the receive window is not a limit; time 0 is when the client starts the connection; for TCP, loss detection is duplicate ACKs or the retransmission timer only (no tail-loss probes or selective acknowledgements). The path is one direct hop with no proxy or CDN, one-way delay is RTT/2 in each direction, the request fits in one segment, the 200,000 bytes are TCP payload (TLS and HTTP overhead ignored), and a loss is a single event whose retransmission is not lost, and ACKs are never lost. None of these is a measurement.

### A. What a fresh connection costs before the first response byte

Counting flights from the protocol figures (a flight is the set of handshake messages sent together in one leg; each round trip is two legs): TCP handshake `rfc9293tcp` Figure 6 (1 RTT before the client can send), TLS 1.3 full handshake of 1 RTT then the request (`rfc8446tls13`), QUIC 1-RTT and 0-RTT handshakes in Figures 5 and 6 (`rfc9000quic`). TLS 1.3 resumption with early data rides in the first TLS flight (`rfc8446tls13`). Rows with 0-RTT assume a resumed session with prior contact (for QUIC, `rfc9000quic`; for TLS 1.3 resumption, `rfc8446tls13`).

| Setup | Request leaves the client at | First response byte arrives at | At RTT = 80 ms (derived) |
| :--- | :--- | :--- | :--- |
| HTTP/2: TCP + TLS 1.3, full | 2 RTT | 3 RTT | 240 ms |
| HTTP/2: TCP + TLS 1.3 with 0-RTT data | 1 RTT | 2 RTT | 160 ms |
| HTTP/3: QUIC 1-RTT | 1 RTT | 2 RTT | 160 ms |
| HTTP/3: QUIC 0-RTT | 0 | 1 RTT | 80 ms |

Derivation of the first row: the SYN-ACK reaches the client at 1 RTT; the TLS flights add 1 RTT before the client's Finished and request can leave (2 RTT); the request reaches the server at 2.5 RTT and the response returns at 3 RTT. Row 2 keeps TCP's one-RTT handshake and sends the request in 0-RTT data at 1 RTT, so its first byte comes at 2 RTT. Row 3 has the same timing because QUIC 1-RTT also sends the request after one RTT. Row 4 sends at 0 and gets its first byte at 1 RTT. These are lower bounds, because the model ignores everything in the assumptions above.

### B. What one lost segment costs on HTTP/2 over TCP

The page makes 30 requests on one connection (assumption, ours); the other 29 are idle during this transfer. A segment is lost.

* **Streams affected.** Every stream with bytes after the gap in the connection's byte stream waits, not only the stream the segment belonged to (derived from `rfc9113http2`: "TCP head-of-line blocking is not addressed", and `rfc9293tcp`: in-order service). Streams already complete are unaffected.
* **Stall if at least 3 segments follow the loss.** The receiver sends a duplicate ACK for each later segment (`rfc5681congestion`); the third duplicate ACK reaches the sender about half an RTT after it left the receiver, and the retransmission needs another half RTT. Stall, measured from when the lost segment would have arrived to when its retransmission arrives, is about one RTT, 80 ms, if we treat the spacing between segments as zero (derived; assumption: spacing is negligible).
* **Stall if fewer than 3 segments follow (a tail loss).** Fast retransmit is not triggered; the timer decides. With the RFC floor of 1 second (`rfc6298rto`, a SHOULD), the stall is at least 1,000 ms, which is 12.5 times the 80 ms above (derived: 1,000 / 80 = 12.5; the stall equals the RTO, which is at least 1,000 ms (the timer restarts only on ACKs of new data, RFC 6298 §5.3), since the timer starts when the lost segment is sent and the stall is measured from when it would have arrived). The floor is a SHOULD, so an implementation may depart from it for a stated reason.
* **On HTTP/3.** The streams that share no lost packet keep going (`rfc9000quic`). The stream or streams with data in the lost packet wait for loss detection (the packet threshold of 3 or the 9/8 RTT time threshold, `rfc9002quicrecovery`) and then for the retransmission. With a later packet acknowledged the stall is about 9/8 RTT (derived in design answer 2); with none, the PTO decides, which this module does not derive.

### C. How slow start bounds a cold connection

Assumption, ours: TCP initial window 10 segments of 1,460 bytes (our assumption: RFC 5681 gives 3 segments at this segment size, and a larger window such as 10 is not fetched or checked here; RFC 9002 sets the QUIC initial window at 10 maximum datagram sizes, `rfc9002quicrecovery`, which matches only if QUIC's maximum datagram size is 1,460 bytes); the receive window is not the limit (the round-4 window is 80 segments, about 117 KB, and round 4 sends the remaining 67); ssthresh is not reached (assumed not to bind); no loss and no delayed ACKs; the first segment leaves when the server starts sending, and each round's segments all leave at the round's start; one ACK per segment, so the window at most doubles each RTT (derived from `rfc5681congestion`'s increase rule).

| Round trip | Window (segments) | Segments sent in the round | Cumulative |
| :---: | :---: | :---: | :---: |
| 1 | 10 | 10 | 10 |
| 2 | 20 | 20 | 30 |
| 3 | 40 | 40 | 70 |
| 4 | 80 | 67 | 137 |

The 200,000-byte seat map is 200,000 / 1,460 = 137 segments (rounded up; derived). Round 4 sends the last 67 segments (137 − 70). The last one leaves 3 RTT after the first and reaches the client half an RTT later, so the transfer takes 3.5 RTT: 280 ms at RTT 80 ms (derived, under the assumptions above). The server starts sending at 2.5 RTT (200 ms, table A's request arrival), so under this model the last byte arrives at about 480 ms from the connection start. That figure omits loss, delayed ACKs and the ACK clock, and it is not a measurement. Delayed ACKs and any loss make it longer. Within this model, which excludes transmission time, the transfer time comes from how many round trips the window needs, so payload size and window growth set it; the model says nothing about bandwidth.

### D. Protocol per component (assumptions, ours)

| Component | Choice | Reason |
| :--- | :--- | :--- |
| Event page (browser, mobile) | HTTP/2 over TCP, HTTP/3 advertised via `Alt-Svc`; early data only for safe requests such as page reads | read-heavy, loss-prone clients benefit from the HTTP/3 path; `rfc9001quictls` warns against replayable state changes; safe methods are "essentially read-only" (`rfc9110http`); the inference that replaying them is harmless is ours |
| Seat inventory (service to service) | HTTP/2 over TCP, long-lived connections | low-loss data-centre paths (assumption), so the shared-fate stall is rare |
| Orders | HTTP/2 over TCP; no early data; requests carry an idempotency key (a client-chosen token the server stores so a retry is recognised; our design, owned by [HLD 13](../../asynchronous-processing/02-delivery-semantics/README.md)) | an order is not safe to replay (`rfc9110http`: an idempotent request "can be repeated automatically"; a client "SHOULD NOT automatically retry a request with a non-idempotent method"); keys are owned by [HLD 13](../../asynchronous-processing/02-delivery-semantics/README.md) |
| Payments | whatever the processor offers, over TCP; no early data; bounded retries | same reason; retries are owned by [HLD 15](../../resiliency-reliability-observability/01-resilience-patterns/README.md) |
| Notifications | server-initiated channels | owned by [HLD 2](../02-communication-paradigms/README.md) |
| Search (type-ahead) | HTTP/2 over TCP | many small requests multiplex on one connection; RFC 9113's RST_STREAM frame, which "allows for immediate termination of a stream" (`rfc9113http2`), so a cancelled request need not close the connection (inference) |

> **Tradeoff (the ledger entry):** Keeping all state-changing calls out of early data costs one round trip on those calls (rows 1 vs 2 and 3 vs 4 of table A, 80 ms at RTT 80 ms); accepted because a replayed order or payment is worse than 80 ms.

> **Tradeoff (the ledger entry):** Orders on HTTP/2 over TCP take the shared-fate stall of section 6 on a lost segment: about one RTT with three segments behind the loss, and the RFC 6298 floor with fewer (section B). Accepted because the order path needs complete, in-order delivery; this module does not measure loss on the paths order requests take (assumption: low loss on service paths; if order requests come over the lossy phone path of the opening, the stall is not rare there, and this module does not measure it).

### E. What the demos print

Run from this folder: `cd code && go run ./tcp-vs-udp` and `cd code && go run ./http-evolution`. Both finish in well under a second and print the same text every run. Both are **scripted timelines in abstract time units**: the losses, the retransmission timer and the freeze windows are written into the programs, not computed from a network.

**`tcp-vs-udp`** (one-way delay 1 unit, so the handshake of 2 units is one RTT):

* The TCP-like side starts data at t=2 with window 4 and a retransmission timeout of 6. It sends segment 0 at t=2, segment 1 at t=3, segment 2 at t=4 (lost on the wire), segment 3 at t=5 and segment 4 at t=6; the window does not bind in this run. Segments 3 and 4 arrive out of order at t=6 and t=7 and are buffered; the program prints "HEAD-OF-LINE blocking starts at t=6".
* The timer fires at t=10 (sent at 4, plus 6), the retransmission arrives at t=11, and segments 2, 3 and 4 are delivered together. The stall is 5 units (t=6 to t=11, the demo's definition: from the first out-of-order arrival) and the total is 11 units from t=0, including the 2-unit handshake. Section B measures from when the lost segment would have arrived (t=5 here), which gives 6 units.
* Only two segments (3 and 4) follow the loss. By the rule in section 2, the receiver would send two duplicate ACKs; that is below the threshold of 3 in `rfc5681congestion`, so fast retransmit would not trigger either. The demo prints no ACKs and implements only the timer path. This is a tail loss, but the demo's RTO is 6 units, not section B's 1-second floor, so its stall is not section B's figure.
* The UDP-like side sends datagram i at t=i for i = 0 to 4 and prints their arrivals. Datagram 2 is lost for good, datagram 3 arrives at t=5 after datagram 4 at t=4 (the demo scripts datagram 3's delay to force reordering), and four of five are delivered with no stall; the total is 5 units. The demo's final summary table's "TCP 11 vs UDP 5 units" compares a repaired stream with an unrepaired one, so it is not a speed comparison of equal outcomes.

**`http-evolution`** (six requests, request 2 slow at 5 units because of a lost packet in every model, the others 1):

| Model | Total (units) | Mean completion (units) | Requests delayed by another request's loss |
| :--- | :---: | :---: | :---: |
| HTTP/1.1 serial | 10 | 6.17 | 3 (requests 3, 4, 5) |
| HTTP/2, one TCP connection | 5 | 3.67 | 3 (requests 3, 4, 5) |
| HTTP/3, independent streams | 5 | 1.67 | 0 |

Mean completion is the sum of finish times over 6: 37/6 = 6.17, 22/6 = 3.67, 10/6 = 1.67 (derived from the printed finish times, which are: HTTP/1.1 1, 2, 7, 8, 9, 10; HTTP/2 1, 1, 5, 5, 5, 5; HTTP/3 1, 1, 5, 1, 1, 1 for requests 0 to 5). In the HTTP/2 model the freeze starts at t=1, when stream 2's packet is lost; requests 0 and 1 finish at t=1, as the freeze begins, and requests 2 to 5 finish at t=5. In the serial column a later request waits for earlier responses on the same connection: that queue has the shape of (a), which section 8 assigns to pipelining, and the demo does not separate the two. The comparison is against serial HTTP/1.1, not parallel HTTP/1.1 connections; with parallel connections a loss stalls one request, not every request on a connection. The demo also runs six requests where the worked example has 30, so its numbers show the mechanisms, not the page. What the model leaves out: **pipelining and extra connections for HTTP/1.1** (RFC 9112 allows pipelining, with responses in order, and clients open several connections), **packets** (the HTTP/2 freeze and the 4 extra units are scripted, and requests 0 and 1 are hard-coded to finish at t=1), and **shared packets in QUIC** (the HTTP/3 timeline assumes no lost packet carries data of two streams, which `rfc9000quic` says is not guaranteed). Treat the demo as a picture of (a) and (b) from section 8, not as a measurement.

The `tcp-vs-udp` summary also prints a "best for" row (banking, web, files, email; video, gaming, DNS, VoIP). Only DNS and RTP-style media have a fetched source (section 4); the rest repeats common use cases and is listed under Unsupported.

**Sections with no demo.** Congestion control (section 3), the QUIC handshake and migration (section 7) and TCP Fast Open have no demo; their numbers in this module come from the arithmetic above.

---

## Design exercise

> *Paper-based. Think, then write.*

**Task.** Write a one-page ADR (architecture decision record) for the event page and the order endpoint on the next on-sale. Use the module's assumptions: RTT 80 ms, 30 requests per page, 200,000-byte seat map, 1,460-byte segments, initial window of 10 segments.

1. For a first-time mobile visitor, compute the time to the first response byte over HTTP/2 (TCP + TLS 1.3). Then do the same for a returning visitor who already holds an `Alt-Svc` record, over HTTP/3 (QUIC 1-RTT), assuming UDP is reachable (section 7 covers the fallback). State which flights you counted.
2. A segment carrying part of the seat-map response is lost, and only two segments follow it. Estimate the stall on HTTP/2, and say which of the 30 streams wait. Then say what changes on HTTP/3.
3. The team proposes sending `POST /orders` in 0-RTT to save a round trip. Accept or reject, name the failure it creates (F-code), and give the replacement design.
4. Ten percent of your mobile traffic sits behind networks that drop UDP. Say what the client does, what the dashboard must show so the failure is not silent, and what you alert on.
5. Name the one number you would measure on your own traffic before claiming HTTP/3 is better.

<details>
<summary>Answers</summary>

1. HTTP/2 over TCP + TLS 1.3: the request leaves at 2 RTT and the first byte returns at 3 RTT, so 3 × 80 = **240 ms**. HTTP/3 with QUIC 1-RTT: the request leaves at 1 RTT, first byte at 2 RTT, so 2 × 80 = **160 ms**. Not part of the answer: with 0-RTT for the read-only page request (table A row 4; section D allows early data for reads), the first byte comes at 1 RTT, 80 ms. Counted flights: SYN, SYN-ACK, ClientHello, server flight, client Finished with request, response (TCP path); Initial, server flight, client Finished with request, response (QUIC path). ClientHello is the client's first TLS message, Finished completes a side's TLS handshake, and Initial is QUIC's first packet type. Both ignore server time and loss.
2. Fewer than three segments follow the loss, so fast retransmit's threshold of 3 duplicate ACKs is not reached and the timer decides. With the RFC 6298 floor of 1 second the stall is **at least 1,000 ms**, against 80 ms if three or more segments had followed (the TCP figure assumes timer-only loss detection, as section B states, so the comparison is between modelled mechanisms). All streams with bytes after the gap wait, not only the seat-map stream; the model gives the other requests no bytes during the transfer, so in the model only the seat-map stream has bytes after the gap and waits; on a live page, every request with bytes after the gap would wait (the model does not track per-request bytes). On HTTP/3, streams that share no lost packet continue. With two packets after the loss (one segment per packet, our assumption), the packet threshold of 3 is not reached, so RFC 9002's time threshold decides: a later packet is acknowledged at about 1 RTT; the two packets were sent together, so their send-time gap is zero and the time threshold cannot declare the lost one on that ACK; the loss timer for the lost packet fires at about 9/8 RTT after it was sent (`rfc9002quicrecovery`). Its retransmission leaves then and arrives half an RTT later, so the stall, measured from when the lost packet would have arrived (0.5 RTT), is about 9/8 RTT: 90 ms at RTT 80 ms. This is derived from the RFC 9002 constants and the zero-spacing assumption, not measured. If no later packet is acknowledged, the probe timeout decides; this module does not derive its value.
3. **Reject.** 0-RTT data can be replayed, and RFC 9001 says it is not suitable for instructions that could cause unwanted effects if replayed. A replayed order is a duplicate order (F7). Replacement: send `POST /orders` after the handshake completes, with an idempotency key. The client repeats the request with the same key only on a deliberate retry, RFC 9110's no-automatic-retry rule applies to a non-idempotent method such as POST, and a key does not change the method, so this design keeps retries deliberate (`rfc9110http`); the server stores the key and returns the original result on a repeat, so a repeat after a lost response creates no second order (our design, owned by HLD 13). Allow early data only for safe reads of the event page.
4. The client SHOULD fall back to TCP-based HTTP (RFC 9114 section 3.2); users stay served on HTTP/2. The silent-failure risk (F10) is that "HTTP/3 enabled" hides the share that cannot use it. Record the negotiated protocol per request, chart the HTTP/3 share, and alert when the HTTP/3 share falls by more than 5 percentage points in a day (our threshold), or when the p99 page-load time of the fallback group moves away from the HTTP/3 group's (our definition: p99 of real-user page-load time per group).
5. The p99 page-load time of mobile clients on HTTP/3 versus HTTP/2, under real loss, for the same population. This module cites no measurement, so the claim must come from your data.

</details>

**Why this exercise matters.** Interviewers ask "why HTTP/3?" and "why not 0-RTT everywhere?" to test whether you know which layer a guarantee lives in. Each question here forces a number and a named failure instead of a slogan.

---

## Where the literature disagrees

Each entry is a claim that circulates widely, what the primary sources say (quoted), and what this module says.

* **Common claim: HTTP/2 server push is "deprecated in practice".**
  * What the specification says: RFC 9113 keeps push as an optional mode, "a new, optional interaction mode whereby a server can push responses to a client", and lets a client disable it with `SETTINGS_ENABLE_PUSH` (`rfc9113http2`). What it deprecates is the RFC 7540 priority scheme: "The priority scheme defined in RFC 7540 is deprecated" (`rfc9113http2`).
  * What the Chrome team says: "support of HTTP/2 Server Push will be disabled by default in Chrome 106", because the benefits "were often difficult to realize", and only 1.25% of HTTP/2 sites used it (`pollard2022pushremoval`).
  * What this module says: push is not deprecated by the standard; Chrome announced in 2022 that it would disable it by default; this module does not check the shipped state.
* **Common claim: a lost packet on one QUIC stream does not block the others.**
  * What the specification says: "when data from multiple streams is included in a single QUIC packet, loss of that packet blocks all those streams from making progress" (`rfc9000quic`).
  * What this module says: independence holds across streams that share no lost packet; the demo's HTTP/3 timeline assumes that case and says so.
* **Common claim: HTTP/2 multiplexing removes head-of-line blocking.**
  * What the specification says: "TCP head-of-line blocking is not addressed by this protocol" (`rfc9113http2`).
  * What this module says: it removes the HTTP-layer form (section 8, row a) only.
* **Common claim: 0-RTT / 1-RTT makes the QUIC handshake faster, full stop.**
  * What the specification says: 0-RTT "requires some form of prior communication or configuration", and is "not suitable for carrying instructions that might initiate any action that could cause unwanted effects if replayed" (`rfc9000quic`, `rfc9001quictls`).
  * What this module says: 0-RTT is a latency feature for requests whose replay is harmless; "safe" in RFC 9110 means essentially read-only, and harmless replay is our inference.
* **Common claim: HTTP/1.1 sends one request at a time.**
  * What the specification says: a client "MAY 'pipeline' its requests", and the server "MUST send the corresponding responses in the same order that the requests were received" (`rfc9112http11`).
  * What this module says: the one-at-a-time reading is the module's default model (inference from the quoted text); HTTP/1.1 permits pipelining, which keeps the response-order queue, and the demo models the one-at-a-time case.
* **Common claim: UDP datagrams may arrive out of order or be dropped silently.**
  * What the specification says: RFC 8085 says it SHOULD be robust to delayed or duplicate packets within a 2-minute interval (`rfc8085udpusage`).
  * What this module says: the common claim is right about silent drops and reordering, and incomplete: UDP can also duplicate datagrams, and a duplicate can arrive much later (`rfc8085udpusage`).
* **Widely cited references.** Older RFCs are still cited.
  * What the specification says: RFC 9293 obsoletes RFC 793 (`rfc9293tcp`), and RFC 9113 obsoletes RFC 7540 and RFC 8740 (`rfc9113http2`).
  * What this module says: it cites the current documents.

---

## Sources

### (a) Papers, RFCs and specifications

- [X.200: Information technology – Open Systems Interconnection – Basic Reference Model: The basic model](https://www.itu.int/rec/T-REC-X.200-199407-I/en) — ITU-T (identical text published as ISO/IEC 7498-1). ITU-T Recommendation, 07/1994. `itux200osi` · accessed: 2026-12-10 · owns the seven OSI layers and the purposes of the transport, application, network, data-link and physical layers
- [RFC 1122: Requirements for Internet Hosts -- Communication Layers](https://www.rfc-editor.org/info/rfc1122) — R. Braden, Ed. IETF, October 1989. `rfc1122hosts` · accessed: 2026-12-10 · owns the four-layer Internet suite, its mapping to OSI's top layers, and IP's lack of end-to-end guarantees
- [RFC 768: User Datagram Protocol](https://www.rfc-editor.org/info/rfc768) — J. Postel. IETF, 28 August 1980. `rfc768udp` · accessed: 2026-12-10 · owns the UDP header, the "not guaranteed" delivery statement and the minimum length
- [RFC 9293: Transmission Control Protocol (TCP)](https://www.rfc-editor.org/info/rfc9293) — W. Eddy, Ed. IETF, August 2022. `rfc9293tcp` · accessed: 2026-12-10 · owns TCP's service, handshake, connection identity, connection-failure thresholds and the obsoletion of RFC 793
- [RFC 5681: TCP Congestion Control](https://www.rfc-editor.org/info/rfc5681) — M. Allman, V. Paxson, E. Blanton. IETF, September 2009. `rfc5681congestion` · accessed: 2026-12-10 · owns slow start, congestion avoidance, fast retransmit, duplicate-ACK handling, cwnd and rwnd
- [RFC 6298: Computing TCP's Retransmission Timer](https://www.rfc-editor.org/info/rfc6298) — V. Paxson, M. Allman, J. Chu, M. Sargent. IETF, June 2011. `rfc6298rto` · accessed: 2026-12-10 · owns the 1-second initial value and floor of the retransmission timer
- [RFC 7413: TCP Fast Open](https://www.rfc-editor.org/info/rfc7413) — Y. Cheng, J. Chu, S. Radhakrishnan, A. Jain. IETF (Experimental), December 2014. `rfc7413tfo` · accessed: 2026-12-10 · owns data in the SYN and its replay caveat
- [RFC 8085: UDP Usage Guidelines](https://www.rfc-editor.org/info/rfc8085) — L. Eggert, G. Fairhurst, G. Shepherd. IETF (BCP 145), March 2017. `rfc8085udpusage` · accessed: 2026-12-10 · owns the duties UDP applications inherit: reliability, ordering, duplicates, congestion control
- [Congestion avoidance and control](https://doi.org/10.1145/52324.52356) — V. Jacobson. ACM SIGCOMM '88, Symposium proceedings on Communications architectures and protocols, August 1988, pp. 314–329. `jacobson1988congestion` · accessed: 2026-12-10 · owns the paper's title, venue and pages, which RFC 5681 cites as [Jac88].
- [Congestion Avoidance and Control (author-hosted PDF)](https://ee.lbl.gov/papers/congavoid.pdf) — V. Jacobson, M. J. Karels. Lawrence Berkeley Laboratory and University of California, Berkeley, November 1988. `jacobson1988revision` · accessed: 2026-12-10 · owns the 1986 collapse measurement, the 0.5 and 1 constants, the oscillation argument and the exponential window growth, as worded in this revision. Its first page carries the title, authors and date.
- [RFC 9110: HTTP Semantics](https://www.rfc-editor.org/info/rfc9110) — R. Fielding, Ed., M. Nottingham, Ed., J. Reschke, Ed. IETF (STD 97), June 2022. `rfc9110http` · accessed: 2026-12-10 · owns HTTP semantics shared by all versions, safe and idempotent methods
- [RFC 9112: HTTP/1.1](https://www.rfc-editor.org/info/rfc9112) — R. Fielding, Ed., M. Nottingham, Ed., J. Reschke, Ed. IETF (STD 99), June 2022. `rfc9112http11` · accessed: 2026-12-10 · owns persistence, pipelining with in-order responses, and connection concurrency guidance
- [RFC 9113: HTTP/2](https://www.rfc-editor.org/info/rfc9113) — M. Thomson, Ed., C. Benfield, Ed. IETF, June 2022. `rfc9113http2` · accessed: 2026-12-10 · owns HTTP/2 streams, one-connection rule, concurrency setting, TCP HOL statement, push and priority status
- [RFC 7541: HPACK: Header Compression for HTTP/2](https://www.rfc-editor.org/info/rfc7541) — R. Peon, H. Ruellan. IETF, May 2015. `rfc7541hpack` · accessed: 2026-12-10 · owns HPACK as HTTP/2's header compression
- [RFC 9000: QUIC: A UDP-Based Multiplexed and Secure Transport](https://www.rfc-editor.org/info/rfc9000) — J. Iyengar, Ed., M. Thomson, Ed. IETF, May 2021. `rfc9000quic` · accessed: 2026-12-10 · owns QUIC streams, per-stream HOL behaviour, handshake figures, connection migration
- [RFC 9001: Using TLS to Secure QUIC](https://www.rfc-editor.org/info/rfc9001) — M. Thomson, Ed., S. Turner, Ed. IETF, May 2021. `rfc9001quictls` · accessed: 2026-12-10 · owns 0-RTT replay exposure in QUIC
- [RFC 9002: QUIC Loss Detection and Congestion Control](https://www.rfc-editor.org/info/rfc9002) — J. Iyengar, Ed., I. Swett, Ed. IETF, May 2021. `rfc9002quicrecovery` · accessed: 2026-12-10 · owns QUIC loss thresholds, NewReno-like controller, initial window
- [RFC 9114: HTTP/3](https://www.rfc-editor.org/info/rfc9114) — M. Bishop, Ed. IETF, June 2022. `rfc9114http3` · accessed: 2026-12-10 · owns the HTTP-over-QUIC mapping, discovery, UDP-blocking fallback
- [RFC 9204: QPACK: Field Compression for HTTP/3](https://www.rfc-editor.org/info/rfc9204) — C. Krasic, M. Bishop, A. Frindell, Ed. IETF, June 2022. `rfc9204qpack` · accessed: 2026-12-10 · owns why HPACK cannot be reused and QPACK's residual HOL
- [RFC 8446: The Transport Layer Security (TLS) Protocol Version 1.3](https://www.rfc-editor.org/info/rfc8446) — E. Rescorla. IETF, August 2018. `rfc8446tls13` · accessed: 2026-12-10 · owns TLS 1.3 handshake and 0-RTT replay weakness

### (b) Official product documentation

None cited. HTTP and transport behaviour here is owned by the RFCs above.

### (c) Engineering write-ups by the builders

- [Remove HTTP/2 Server Push from Chrome](https://developer.chrome.com/blog/removing-push) — Barry Pollard. Chrome for Developers blog, last updated 18 August 2022. `pollard2022pushremoval` · accessed: 2026-12-10 · owns Chrome's announced disabling of HTTP/2 push by default from Chrome 106 and its usage figures
- [Connection management in HTTP/1.x](https://developer.mozilla.org/en-US/docs/Web/HTTP/Guides/Connection_management_in_HTTP_1.x) — MDN contributors. MDN Web Docs (Mozilla), undated page; the key's year is the access year. `mdndocs2026connections` · accessed: 2026-12-10 · owns the statement that browsers do not enable pipelining by default

### Further reading (not cited inline)

- [High Performance Browser Networking](https://hpbn.co/) — Ilya Grigorik. O'Reilly, 2013. Landing page fetched; chapters not read for this module. No claim above rests on it.

### Unsupported — this module's own synthesis (no located source)

* The course failure codes **F1 to F10** and the choice of which apply here are this course's own list.
* The **tradeoff ledger lines** and the recommendations in the worked example and exercise (protocol per component, early-data policy, what to alert on) are our judgement.
* **"L4/L7" as interview and load-balancer vocabulary**, and the claim that TLS has no fixed OSI number (the sources define neither a number nor a rule).
* **"Frame" as the data-link unit's name** and the naming of the layer units; X.200 does not name them.
* **Typical workloads in the demo's "best for" row** (banking, web, files, email; video, gaming, VoIP), beyond DNS and RTP-style media: widely stated, no fetched source.
* **Low loss on data-centre paths** and every number in the worked example's assumptions block.
* **Replaying a safe request is harmless**: inferred from RFC 9110's definition of safe methods, not stated there.
* **A direct performance comparison of HTTP/3 and HTTP/2**: none located; the module makes no such claim.
* **The four-way split of head-of-line blocking** in section 8 (response order, transport delivery, order within a stream, header-compression state): this module's own taxonomy; the sources name the layers, not these four categories.

---

**Verification note:** Status **🟡 written, not fully verified.**

- **Sources.** 52 files were saved under the task's `src/` folder: RFC texts and RFC Editor pages, X.200, the author-hosted Jacobson PDF text, the Chrome blog, MDN, the HPBN landing page, and a Crossref record. Three saved pages are bot-check pages (the ACM DOI page and two Jacobson/QUIC pages) and are not cited. Every inline citation key in the body has a bibliography entry. The HPBN entry is further reading only and supports no claim.
- **Survey (step 7): ran.** Quotes and paraphrases were checked by script against the saved text. The survey changed 39 places where a paraphrase had been presented as a quote, and split the Jacobson citation into the DOI record (title, venue, pages) and the author-hosted revision.
- **Verification (step 8), memory-less Haiku verifiers: five rounds ran.** Round 1 reported about 24 substantive findings and many line-level ones (50 edits). Round 2 reported about 21 substantive findings (30 edits). Round 3 reported about 23 items (33 edits, including a wrong slow-start boundary caught and corrected). Round 4 reported about 23 items (38 edits, covering the QUIC layer, the HTTP/1.1 default, the loss timer and the initial window). Round 5 reported about 16 items; the wrap-up applied the cheap ones listed in the next bullet.
- **Round 5 applied in the wrap-up:** the zero-spacing and no-ACK-loss assumptions, the RTT both-equal assumption, the 30-request idle assumption, the RFC 6298 §5.3 timer rule behind "stall equals the RTO", the scripted reordering in the UDP demo, the QUIC time-threshold reasoning, the freeze boundary, the TIME-WAIT gloss and the design answer 3 rationale.
- **Demos (step 3):** `gofmt -l` and `go vet ./...` were run on `code/`, and both demos were run with `go run`. Their printed values are the figures the text cites (TCP total 11 and stall 5 from t=6 to t=11; UDP total 5 with 4 of 5 delivered; HTTP/1.1, HTTP/2 and HTTP/3 means 6.17, 3.67 and 1.67).
- **Not checked or not resolved (residuals):**
  - Undefined terms remain: R1 and R2 have no values, the initial ssthresh is not given, IW and RTO are glossed only inline, and "ACK clock" and "freeze" are used without a definition.
  - The HTTP/2 demo's stream numbers are not mapped to request numbers.
  - One reference says "the paper" where two Jacobson texts are cited; the reader must infer which.
  - Design question 5 asks for "the one number", and its answer gives a comparison.
  - The ADR task does not specify a structure.
  - Failure code F4 is illustrated with congestion collapse, and F2, F5 and F6 are named without a row.
  - The TCP initial window of 10 segments is an assumption. RFC 5681 gives 3 at this segment size; RFC 6928, which permits 10, was not fetched.
  - QUIC's maximum datagram size is taken as 1,460 bytes, which is conditional.
  - HTTP/2 early-data replay handling at the server is not addressed.
  - Whether a shipped Chrome change followed the 2022 announcement was not checked.
  - Every timing number is a model output under the stated assumptions, not a measurement. No HTTP/3-against-HTTP/2 measurement is cited.
  - Jacobson's 1986 numbers come from the survey's checks of the saved text, not from an independent source.

**Previous module:** none; this is the first module. Course overview: [HLD course overview](../../README.md).

**Next module:** [HLD 2 · Communication Paradigms](../02-communication-paradigms/README.md): REST, gRPC and Protocol Buffers, WebSockets, SSE and polling, built on the transports settled here.
