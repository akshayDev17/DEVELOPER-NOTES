# Live Streaming Platform (Twitch / YouTube Live) — Thought Tree

🔙 [Back to Problem Solutions & Thought Trees](./README.md) · [Back to the catalog](./tool-catalog.md) · [Back to tool levels](./tool-levels.md) · [Back to HLD master](../../README.md)

> **Problem (verbatim, thin)**: "Design a live streaming platform (Twitch / YouTube Live)."

---

## Contents

1. [Seed — observe, don't abstract](#seed--observe-dont-abstract)
2. [The thought stream (with tool retrieval)](#the-thought-stream-with-tool-retrieval)
   - [Thought 1 — the streamer's feed is a source, not a viewer → ingest](#thought-1--the-streamers-feed-is-a-source-not-a-viewer--ingest)
   - [Thought 2 — one bitrate cannot serve a million viewers → transcode a ladder](#thought-2--one-bitrate-cannot-serve-a-million-viewers--transcode-a-ladder)
   - [Thought 3 — "almost instantly" is the hard part → segment granularity](#thought-3--almost-instantly-is-the-hard-part--segment-granularity)
   - [Thought 4 — a million viewers cannot pull from one origin → CDN fan-out](#thought-4--a-million-viewers-cannot-pull-from-one-origin--cdn-fan-out)
   - [Thought 5 — chat is a second pipeline with the opposite shape → WebSocket fan-out](#thought-5--chat-is-a-second-pipeline-with-the-opposite-shape--websocket-fan-out)
   - [Thought 6 — "1M watching" is a number we cannot count exactly → approximate](#thought-6--1m-watching-is-a-number-we-cannot-count-exactly--approximate)
   - [Thought 7 — a live moment cannot be retried → the pipeline must fail over](#thought-7--a-live-moment-cannot-be-retried--the-pipeline-must-fail-over)
3. [The collapse: tree → diagram](#the-collapse-tree--diagram)
4. [Tool-composition summary](#tool-composition-summary)
5. [Rote traps to avoid](#rote-traps-to-avoid)

---

## Seed — observe, don't abstract

> "Before a single box, what *is* this thing? A streamer plays and a million people watch the **same moment** — what they do on screen must reach every one of them **almost instantly** (sub-second glass-to-glass), not a few seconds late, so the whole product is a **low-latency pipeline** — **ingest** the streamer's feed, **transcode** it into a ladder of qualities, cut it into **segments**, and **fan those segments out** to a million concurrent viewers — with a **chat side-channel** running alongside it."

A few things to hold: **sub-second glass-to-glass** is the load-bearing requirement (what the streamer does must reach viewers almost instantly); the core is **ingest → transcode → segment → fan-out**; and **chat** is a separate pipeline with the *opposite* shape from video.

---

## The thought stream (with tool retrieval)

### Thought 1 — the streamer's feed is a *source*, not a viewer → ingest

> "The streamer's camera is not a viewer — it is the **one source of truth**. Its feed must enter the platform *continuously*, and 'continuously' is not a request/response: it is a long-lived, one-way push of audio and video. The first fork is *which transport that push rides on* — because 'reliable' and 'instant' pull in opposite directions."

**Clarifying question #1 — "How does the streamer's feed reach the platform — a TCP-based push (RTMP) that never loses a byte, or a UDP-based one (WebRTC) that trades reliability for sub-second delivery?"**

*Observation that birthed it:* the streamer's encoder is the sole origin of the broadcast, and the transport it uses sets the **latency floor** for everything downstream.

**The fork:**
- **RTMP (TCP)** → reliable and ordered, every byte arrives — but retransmission and head-of-line blocking add latency; fine for a broadcast a few seconds behind.
- **WebRTC (UDP)** → sub-second, tolerates loss — but the platform must now absorb reordering and dropped packets itself.

🧰 **Retrieve: `TCP` [L3] / `UDP` [L3] (+ `TLS 1.3` [L3] for the RTMP leg) — the ingest edge.** The encoder pushes over **RTMP** (rides TCP: reliable, retransmit-heavy) or **WebRTC** (rides UDP: loss-tolerant, sub-second); the platform's first box is a fleet of **ingest servers** that terminate the streamer's protocol. Both are L3 protocols — the fork is *which transport the live push rides on*.

### Thought 2 — one bitrate cannot serve a million viewers → transcode a ladder

> "The streamer pushes **one** high-quality feed, but viewers are on a phone on 3G, a laptop on WiFi, a TV on fiber. One bitrate cannot serve all of them. So the platform must produce **several renditions** of the same live moment — 1080p, 720p, 480p — and each viewer's player picks the one its bandwidth can sustain. Producing renditions means **re-encoding live video**, which is CPU-heavy and must happen in real time."

**Clarifying question #2 — "Do we serve the streamer's single original quality to everyone, or transcode it into a ladder of renditions?"**

*Observation that birthed it:* viewer bandwidth varies wildly, so a single bitrate either starves the mobile viewer or wastes the fiber one — the feed must exist in many sizes at once.

**The fork:**
- **Single quality** → simplest, but every viewer gets the same bitrate — too heavy for mobile, too low for TV.
- **Transcode a ladder** → workers re-encode the feed into several renditions in real time; each player adaptively switches (ABR) as its bandwidth moves.

🧰 **Retrieve: `Message broker` [L5] + `Fan-out (pub/sub, SNS → SQS)` [L4] + `scale-out` [L4] — the live transcoding workers [L5].** The ingest feed is fanned out to a horizontally-scaled fleet of CPU-bound workers, each re-encoding the stream into one rung of the rendition ladder in real time; the broker decouples ingest from transcode and absorbs backpressure when the fleet lags.

### Thought 3 — "almost instantly" is the hard part → segment granularity

> "Now the seed's hardest word. If the platform buffers the feed into six-second segments and publishes a segment only once it is *complete* (classic HLS), every viewer sits six-to-thirty seconds behind the streamer — a delay that breaks live chat, live betting, and any 'react in real time' feel. Sub-second glass-to-glass means the segments must be **smaller, and published while they are still being written**."

**Clarifying question #3 — "Do we publish complete, coarse segments (classic HLS, high latency), or low-latency segments that stream out as partial chunks (LL-HLS)?"**

*Observation that birthed it:* the latency is set by the **segment granularity plus buffering**, so "almost instantly" is a decision about the segment format, not the network.

**The fork:**
- **Classic HLS (whole segments)** → simple and CDN-friendly, but seconds of latency baked in.
- **LL-HLS (partial segments / chunked)** → the player renders a chunk before the whole segment is complete; sub-second latency at the cost of a more complex manifest and more requests.

🧰 **Retrieve: low-latency segment delivery — LL-HLS [L3]** (partial segments over `HTTP/1.1` [L3] + `persistent connections (keep-alive)` [L3]) — the segmenter publishes a segment's chunks *while it is still being written*, so the player renders before the segment completes; the latency win is a granularity change in the delivery protocol, not a new network.

### Thought 4 — a million viewers cannot pull from one origin → CDN fan-out

> "One stream, a million concurrent viewers — and every viewer is pulling the **same** segments at roughly the **same** time. No single origin can hold a million connections, and even if it could, those viewers are in different cities. So the segment must be **published once and served from the edge**, one cached copy per region."

**Clarifying question #4 — "Do viewers pull segments straight from the origin, or from a CDN edge that caches the live segment once per region?"**

*Observation that birthed it:* a live audience is a one-to-many fan-out of a million readers over one object — the exact shape a CDN exists for.

**The fork:**
- **Direct origin** → a million connections hit one box; it collapses instantly.
- **CDN** → live segments are cached at edge PoPs; viewers pull from the nearest one, and the origin sees ~one fetch per segment instead of a million.

🧰 **Retrieve: `CDN` [L5] + `point of presence (PoP / edge location)` [L5] + `pull (on-demand) caching` [L4]** (optional `Origin Shield` [L5]) — each live segment is one object replicated to every edge PoP; viewers read it from the nearest PoP, and the origin is spared the million-connection stampede.

### Thought 5 — chat is a *second* pipeline with the opposite shape → WebSocket fan-out

> "A live stream is not just video — there is a live **chat** alongside, and chat has the **opposite shape** from video. Video is one big object, read-only, many readers of one thing. Chat is a firehose of tiny messages, written by many and delivered to **everyone in the room right now**. It is not segments over a CDN; it is a persistent two-way channel fanned out to every viewer."

**Clarifying question #5 — "Does chat run over the same delivery path as video, or a separate persistent-connection fan-out (WebSocket)?"**

*Observation that birthed it:* chat is small, two-way, and latency-critical — the inverse of video's large, one-way, cacheable segments — so it needs its own transport and its own fan-out.

**The fork:**
- **Same path as video** → chat gets segmented and delayed, losing the "live" feel; the wrong shape.
- **WebSocket fan-out** → each viewer holds a persistent socket to a chat service; one message fans out to every socket in the room.

🧰 **Retrieve: `WebSocket` [L3] + `Fan-out (pub/sub, SNS → SQS)` [L4] + `Redis Pub/Sub` [L4]** (`Redis Streams` [L4] if chat must replay) — the **chat service** holds one socket per viewer and fans each message to the room; Redis Pub/Sub broadcasts across chat-server instances, and its at-most-once drop-on-overflow is acceptable for ephemeral chat.

### Thought 6 — "1M watching" is a number we cannot count exactly → approximate

> "The UI shows a live viewer count — but with a million viewers, 'exactly how many right now' is a coordination nightmare: every join and leave is a write, a million heartbeats a minute, and the number is stale the instant it is printed anyway. What a viewer count actually needs is a **good-enough estimate that tracks trends**, not an exact ledger."

**Clarifying question #6 — "Do we maintain an exact per-viewer count, or an approximate, decaying estimate?"**

*Observation that birthed it:* the count is displayed, never used for billing or correctness — so exactness is pure waste, and approximation is the honest tool.

**The fork:**
- **Exact count** → track every join/leave as a write; a million viewers hammer the counter, and the number is wrong on arrival.
- **Approximate** → increment on join, decay on a TTL or heartbeat rescan; sub-second freshness without a per-viewer ledger.

🧰 **Retrieve: `Counter` [L2] + `INCR / EXPIRE (atomic counter + TTL)` [L1] + `TTL-based eviction` [L4]** — an **approximate** viewer count: a join increments an atomic counter and expiry (or a heartbeat rescan) decays it, so the number tracks trends without ever counting each viewer exactly.

### Thought 7 — a live moment cannot be retried → the pipeline must fail over

> "A live stream is the opposite of a batch job: if a transcoder or an edge PoP dies mid-broadcast, a million viewers see a spinner — and there is no 'retry tomorrow', because the moment is already gone. So every stage in the pipeline must survive a box dying **without the stream going dark**."

**Clarifying question #7 — "Is the pipeline a single chain (one box per stage), or a redundant, self-healing fleet that fails over transparently?"**

*Observation that birthed it:* the stream is live and unrepeatable, so any single-box stage turns one failure into a broadcast outage.

**The fork:**
- **Single box per stage** → one transcoder crash ends the stream; one PoP outage darkens a region.
- **Redundant fleet + failover** → health-checked workers and PoPs; a dead worker's work is taken over, a dead PoP is routed around.

🧰 **Retrieve: `health checks` [L4] + `failover` [L4] + `recovery` [L4] + `load balancer` [L5]** — every stage (ingest, transcode, chat) is a redundant pool behind a load balancer; a failed worker or PoP is health-checked out and its traffic failed over while the stream keeps flowing.

---

## The collapse: tree → diagram

First the tree of forks — the thought stream as a graph:

```mermaid
flowchart TD
    Seed["<b>Design a live streaming platform</b><br/>sub-second glass-to-glass<br/>ingest → transcode → segment → fan-out<br/>plus a chat side-channel"]

    Seed --> O1["the streamer's feed is a source,<br/>not a viewer"]
    Seed --> O2["one bitrate cannot serve<br/>a million viewers"]
    Seed --> O3["'almost instantly' is the hard part"]
    Seed --> O4["a million viewers of one segment"]
    Seed --> O5["chat has the opposite shape<br/>from video"]
    Seed --> O6["a viewer count cannot be exact"]
    Seed --> O7["a live moment cannot be retried"]

    O1 --> Q1{"Q1: TCP push (RTMP),<br/>or UDP push (WebRTC)?"}
    Q1 -->|"RTMP (TCP)"| Rel["reliable, ordered<br/>retransmit adds latency"]
    Q1 -->|"WebRTC (UDP)"| Low["sub-second, loss-tolerant<br/>platform absorbs loss"]

    O2 --> Q2{"Q2: one quality for all,<br/>or transcode a ladder?"}
    Q2 -->|"one quality"| One["starves mobile,<br/>wastes fiber"]
    Q2 -->|"transcode"| Lad["fleet of workers re-encode<br/>a rendition ladder (ABR)"]

    O3 --> Q3{"Q3: whole segments,<br/>or low-latency (LL-HLS)?"}
    Q3 -->|"classic HLS"| Coarse["6s+ of latency baked in<br/>breaks live feel"]
    Q3 -->|"LL-HLS"| Partial["partial segments stream out<br/>sub-second glass-to-glass"]

    O4 --> Q4{"Q4: serve from origin,<br/>or CDN edge?"}
    Q4 -->|"origin"| Collapse["a million connections<br/>hit one box"]
    Q4 -->|"CDN"| Edge["one cached copy per PoP<br/>viewers pull from nearest edge"]

    O5 --> Q5{"Q5: chat on the video path,<br/>or a WebSocket fan-out?"}
    Q5 -->|"video path"| Seg["chat segmented and delayed<br/>loses the live feel"]
    Q5 -->|"WebSocket"| Ws["socket per viewer<br/>fan each message to the room"]

    O6 --> Q6{"Q6: exact count,<br/>or approximate?"}
    Q6 -->|"exact"| Exact["a million join/leave writes<br/>stale on arrival"]
    Q6 -->|"approximate"| Approx["atomic counter + TTL decay<br/>tracks trends, not a ledger"]

    O7 --> Q7{"Q7: single chain,<br/>or redundant fleet?"}
    Q7 -->|"single chain"| Dark["one crash = the stream<br/>goes dark"]
    Q7 -->|"redundant"| Fail["health-checked pools<br/>fail over transparently"]
```

Then the collapse — each surviving branch becomes a box:

```mermaid
flowchart LR
    S["Streamer (encoder)"] -->|"RTMP (TCP) / WebRTC (UDP)"| In["Ingest Server<br/>(edge, per-region)"]
    In -->|"publish feed"| T["Transcoder Fleet<br/>(rendition ladder)"]
    T -->|"renditions"| P["Segmenter / Packager<br/>(LL-HLS partial segments)"]
    P -->|"publish segments"| CDN["CDN<br/>(edge PoPs)"]
    CDN -->|"pull segments"| V["Viewer (player)"]

    V -->|"chat (WebSocket)"| CS["Chat Service<br/>(socket per viewer)"]
    CS -->|"fan-out"| R["Redis Pub/Sub<br/>(room broadcast)"]
    R -->|"broadcast to room"| CS
    CS -->|"push"| V

    V -->|"join / heartbeat"| Ctr[("Viewer Count<br/>approximate (INCR / EXPIRE)")]
```

Every box exists because a branch required it: the ingest server because the streamer's feed is a pushed *source*; the transcoder fleet because one bitrate cannot serve a million viewers; the LL-HLS segmenter because "almost instantly" is the product; the CDN because a million viewers read one segment; the chat service because chat is a second, opposite-shaped pipeline; the approximate counter because the viewer count must track trends, not hold a ledger.

---

## Tool-composition summary

| Fork | Tool retrieved | Level | Why *this* tool |
|---|---|---|---|
| streamer's feed is a pushed source | `TCP` / `UDP` (+ `TLS 1.3`) — RTMP / WebRTC ingest edge | L3 | transport sets the latency floor; reliable vs instant |
| one bitrate cannot serve all | `Message broker` + `Fan-out (pub/sub, SNS → SQS)` + `scale-out` | L5 / L4 / L4 | decouple ingest → transcode, fan out to a CPU-bound worker fleet |
| "almost instantly" is the product | LL-HLS (partial segments over `HTTP/1.1` + `persistent connections`) | L3 | latency is a segment-granularity decision, not a network |
| a million readers of one segment | `CDN` + `point of presence (PoP)` + `pull (on-demand) caching` | L5 / L5 / L4 | replicate the live object to the edge, spare the origin |
| chat is the inverse of video | `WebSocket` + `Fan-out (pub/sub)` + `Redis Pub/Sub` | L3 / L4 / L4 | socket per viewer, fan each message to the room |
| the count cannot be exact | `Counter` + `INCR / EXPIRE` + `TTL-based eviction` | L2 / L1 / L4 | approximate count with atomic increment + decay |
| a live moment cannot be retried | `health checks` + `failover` + `recovery` + `load balancer` | L4 / L4 / L4 / L5 | redundant pools that fail over without going dark |

---

## Rote traps to avoid

- ❌ Opening with "we'll use WebRTC + HLS + a CDN" before observing that the hard part is **sub-second glass-to-glass latency** at a **million viewers**.
- ❌ Treating the video pipeline and chat as one system — they are two pipelines with **opposite shapes**: one big cacheable object vs a fan-out of tiny two-way messages.
- ❌ Publishing whole six-second segments and calling it "live" — the latency is set by **segment granularity**, and "almost instantly" forces LL-HLS partial segments.
- ❌ Serving a million viewers from the origin because "we have a load balancer" — one live segment is a **single object**; it belongs on a CDN edge, one copy per region.
- ❌ Building an **exact** viewer-count ledger — a displayed count that is stale on arrival should be an **approximate** counter, not a per-viewer write.
- ❌ One transcoder per stream — re-encoding live video is CPU-bound and must be a **horizontally-scaled worker fleet** behind a broker, not a single box.
- ❌ Forgetting that the stream is **unrepeatable** — a batch job can retry, a live moment cannot; every stage needs health-checked redundancy, not a single chain.
