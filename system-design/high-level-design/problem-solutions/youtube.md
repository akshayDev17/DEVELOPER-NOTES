# YouTube / Video Sharing Platform — Thought Tree (with tool retrieval)

🔙 [Back to Problem Solutions & Thought Trees](./README.md) · [Back to the tool catalog](./tool-catalog.md)

> **Problem (verbatim, thin)**: "Design a YouTube / video sharing platform."

---

## Contents

1. [Seed — observe, don't abstract](#seed--observe-dont-abstract)
2. [The thought stream (with tool retrieval)](#the-thought-stream-with-tool-retrieval)
   - [Thought 1 — a video is a blob, not a record → where do the bytes live?](#thought-1--a-video-is-a-blob-not-a-record--where-do-the-bytes-live)
   - [Thought 2 — one source must become many variants → transcode off the upload path](#thought-2--one-source-must-become-many-variants--transcode-off-the-upload-path)
   - [Thought 3 — variants must be delivered close to every viewer → CDN](#thought-3--variants-must-be-delivered-close-to-every-viewer--cdn)
   - [Thought 4 — which variant does this viewer get, right now? → adaptive bitrate streaming](#thought-4--which-variant-does-this-viewer-get-right-now--adaptive-bitrate-streaming)
   - [Thought 5 — title / views / channel are records, not bytes → a separate, sharded metadata store](#thought-5--title--views--channel-are-records-not-bytes--a-separate-sharded-metadata-store)
   - [Thought 6 — "views" is a write-heavy, eventually-consistent number → async aggregation](#thought-6--views-is-a-write-heavy-eventually-consistent-number--async-aggregation)
3. [The collapse: tree → diagram](#the-collapse-tree--diagram)
4. [Tool-composition summary](#tool-composition-summary)
5. [Rote traps to avoid](#rote-traps-to-avoid)

---

## Seed — observe, don't abstract

> "Before a single box, what *is* this thing? I upload one video from my phone, and minutes later it plays — instantly, at the right quality — on a laptop in Tokyo, a TV in São Paulo, and a phone on patchy 3G. So one uploaded **source file** must become **many variants** (bitrates, resolutions), those variants must sit **close to every viewer**, and the **metadata** (title, channel, view count) rides alongside the bytes as something entirely different."

Three things in that seed are load-bearing: **one source → many variants**; **bytes served close to the viewer**; and **bytes vs metadata** are different shapes.

---

## The thought stream (with tool retrieval)

### Thought 1 — a video is a blob, not a record → where do the bytes live?

> "Follow the data. An uploaded video is tens of megabytes to gigabytes of binary. It is not a row with a title and a timestamp — it is a **blob**. If I try to store it in a database, I pay for it on every read and I drag a binary behemoth through a store built for small records. And uploads are huge and flaky: a 1 GB upload that dies at 90% must not restart from zero."

**Clarifying question #1 — "Is the uploaded video a database record, or a blob in a dedicated object store?"**

*Observation that birthed it:* a video is large, binary, and written-once / read-many — the exact opposite of a metadata record, and resumable upload needs a chunk-friendly store.

**The fork:**
- **Store it in the metadata DB** → a relational row carrying gigabytes of binary; every read drags the whole blob, and the store is sized for the wrong thing.
- **Object/blob store (S3)** → the bytes live in a dedicated object store, addressed by an ID; upload is **resumable and chunked** (each chunk acknowledged), and the DB only ever sees the object key.

🧰 **Retrieve: `object/blob store (S3)` [L4]** — the bytes go to an object store; the metadata DB holds only a reference. Reached because "upload" is *large binary write-once*, not a record.

### Thought 2 — one source must become many variants → transcode off the upload path

> "One source file cannot serve everyone. A 4K master cannot stream to a phone on 3G, and a 240p file looks broken on a TV. So the single upload must fan out into **many variants** before it is playable. And 'many variants' is *work*: transcoding a one-hour video is slow, CPU-bound, and must not block the uploader."

**Clarifying question #2 — "Do we transcode synchronously during upload, or asynchronously off the upload path?"**

*Observation that birthed it:* one source → many variants is a long CPU job, and the uploader is waiting — so the job must not sit on the request path.

**The fork:**
- **Synchronous transcode** → the upload request blocks for minutes; timeouts, retries, and a frustrated uploader.
- **Asynchronous transcode** → the upload completes, a **job is enqueued**, and a **worker farm** transcodes in the background; the video is published once variants are ready.

🧰 **Retrieve: `async transcoding worker farm on a message queue` [L5]** — a message broker (Kafka / SQS) absorbs each upload as a job, and a pool of workers consumes jobs and writes variants back to the object store. The queue is the shock absorber between "video arrived" and "variants ready."

### Thought 3 — variants must be delivered close to every viewer → CDN

> "The viewer's 'play' must not round-trip to one origin datacenter. A user in São Paulo streaming from a single origin in Virginia pays intercontinental latency on every segment, and the origin melts under a viral video. So the *bytes* must be served from **the edge** — copies parked near where viewers are."

**Clarifying question #3 — "Do viewers fetch video from the origin, or from edge caches close to them?"**

*Observation that birthed it:* the audience is global and the content is immutable-by-version, so the same bytes are requested millions of times from many places.

**The fork:**
- **Serve from the origin** → global latency and a single point of collapse under load.
- **CDN** → transcoded variants are pushed/pulled into edge caches, and each viewer is served from the nearest point of presence; the origin sees roughly one fetch per cold object.

🧰 **Retrieve: `CDN` [L5]** — edge caches near users serve the video bytes; the origin only serves the first miss per variant.

### Thought 4 — which variant does this viewer get, right now? → adaptive bitrate streaming

> "A viewer's network is not fixed: they walk from Wi-Fi to the street. If the player requests one fixed file, it either buffers on a bad network or burns data on a good one. So 'stream' cannot mean 'download one file' — it must mean **adapt**: the client picks, segment by segment, the bitrate its network can currently bear."

**Clarifying question #4 — "Is playback one fixed file, or adaptive — the client switching quality per segment?"**

*Observation that birthed it:* bandwidth varies per viewer and per second, and the transcoder already produced many variants — so *which one to play* is a runtime, per-segment decision.

**The fork:**
- **Single fixed file** → stalls on slow networks, wastes data on fast ones; no way to switch mid-stream.
- **Adaptive bitrate streaming (HLS/DASH)** → the video is cut into short segments, a **manifest** lists the variants, and the player fetches the best-fitting segment each time — switching up/down as the network changes.

🧰 **Retrieve: `adaptive bitrate streaming (HLS/DASH)` [L3]** — the protocol that turns "many variants" into "one adaptive stream": a manifest + short segments + client-side bitrate selection.

### Thought 5 — title / views / channel are records, not bytes → a separate, sharded metadata store

> "The bytes are one thing; the **metadata** is another. A title, description, uploader, duration, view count are small records read constantly — on search, on the watch page, on every recommendation. They are *queried* and *updated* in ways a blob never is. And they scale as records: hot reads, many writes, growing fast."

**Clarifying question #5 — "Do we keep metadata with the bytes, or in its own queryable, sharded store?"**

*Observation that birthed it:* metadata is small, relational, and read/updated at high frequency — a different access pattern from write-once bytes — so it belongs in a store that can index and scale independently.

**The fork:**
- **With the bytes** → no way to query, join, or index; every metadata read pays blob-storage semantics.
- **Separate sharded metadata DB** → a relational (or key-value) store of video records, **sharded by video ID** so one video's metadata lives on one shard and reads/writes spread evenly.

🧰 **Retrieve: `sharded metadata DB` [L4]** — the video record (id, title, uploader, status, duration, view count) lives in a database **sharded by video ID** (hash partitioning), separate from the object store. Reached by *following the access pattern* (lookup-by-id, hot reads), not recited.

### Thought 6 — "views" is a write-heavy, eventually-consistent number → async aggregation

> "Every play is a *write* — 'someone watched this.' If each play increments the video's row in the metadata store synchronously, a viral video becomes a single hot row hammered by thousands of writes per second. And the number shown to users ('1.2M views') doesn't need to be exact to the second."

**Clarifying question #6 — "Do we increment the view counter synchronously on every play, or aggregate asynchronously?"**

*Observation that birthed it:* view count is high-frequency, write-heavy, and only eventually-consistent — the classic shape for an **async write path** instead of a synchronous per-request update.

**The fork:**
- **Synchronous per-play increment** → a hot row under thousands of writes/sec; exact but collapses under load.
- **Async view-count aggregation** → each play is a lightweight event into a **message queue**; an aggregator batches and flushes counts to the metadata store periodically. Cheap, and "eventually correct" is fine for a view counter.

🧰 **Retrieve: `async view-count aggregation` (message queue [L5] + `batching / async write path` [L4])** — play events flow through a queue and are folded into the counter in batches, off the request path.

---

## The collapse: tree → diagram

```mermaid
flowchart LR
    U["Uploader"] -->|"resumable chunked upload"| OS[("Object / Blob Store (S3)<br/>source + transcoded variants")]
    U -->|"title, channel (metadata)"| MD[("Metadata DB<br/>sharded by video ID")]
    OS -->|"upload event"| MQ["Message Queue<br/>(Kafka / SQS)"]
    MQ -->|"job"| W["Transcode Worker Farm"]
    W -->|"write variants"| OS
    OS -->|"variants"| CDN["CDN (edge caches)"]
    MD -->|"video record"| CDN
    CDN -->|"HLS/DASH segments<br/>(adaptive bitrate)"| V["Viewer"]
    V -->|"play event"| VQ["Message Queue<br/>(view events)"]
    VQ -->|"batch"| AG["View-count Aggregator"]
    AG -->|"flush periodically"| MD
```

Every box traces to a thought: the object store to Thought 1, the worker farm to Thought 2, the CDN to Thought 3, the manifest + segments to Thought 4, the metadata DB to Thought 5, and the aggregator to Thought 6.

---

## Tool-composition summary

| Fork | Tool retrieved | Level | Why *this* tool |
|---|---|---|---|
| video is a blob, not a record | `object/blob store (S3)` | L4 | large binary write-once bytes live outside the DB |
| one source → many variants | async transcode worker farm on a message queue | L5 | long CPU job decoupled from the upload path |
| deliver bytes close to viewers | `CDN` | L5 | immutable variants served from edge caches |
| which variant, right now | `adaptive bitrate streaming (HLS/DASH)` | L3 | client picks bitrate per segment as the network changes |
| metadata is records, not bytes | `sharded metadata DB` | L4 | queryable records, sharded by video ID |
| views are write-heavy | async view-count aggregation (queue + batching) | L5 / L4 | offload a hot counter to an async write path |

---

## Rote traps to avoid

- ❌ Opening with "S3 + CDN + Kafka + HLS" before observing that one upload must become many variants served close to viewers.
- ❌ Stuffing the video bytes into the metadata database — a video is a blob, not a record; bytes and metadata are different shapes.
- ❌ Transcoding synchronously on the upload path — a multi-minute CPU job must be a background worker, not a request-time step.
- ❌ Serving video from the origin — the audience is global and the content immutable-by-version; bytes belong on the CDN.
- ❌ "One file per upload" — a 4K master can't stream to a phone; the transcode fan-out plus adaptive bitrate selection are what make "stream" work.
- ❌ Incrementing the view counter synchronously on every play — a hot row under write load; views are write-heavy and only eventually consistent.
