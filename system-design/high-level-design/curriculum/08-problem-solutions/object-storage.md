# Object Storage Service (S3-like Blob Store) — Thought Tree

🔙 [Back to Problem Solutions & Thought Trees](./README.md) · [Back to HLD master](../../README.md)

> **Problem (verbatim, thin)**: "Design an object storage service (S3-like blob store)."

---

## Contents

1. [Seed](#seed)
2. [The thought stream (with tool retrieval)](#the-thought-stream-with-tool-retrieval)
   - [Thought 1 — "put under a name, get by name" is a flat namespace](#thought-1--put-under-a-name-get-by-name-is-a-flat-namespace)
   - [Thought 2 — the bytes and the index are different shapes → the two-tier split](#thought-2--the-bytes-and-the-index-are-different-shapes--the-two-tier-split)
   - [Thought 3 — a 50 GB object is not one PUT → multipart upload](#thought-3--a-50-gb-object-is-not-one-put--multipart-upload)
   - [Thought 4 — "never lose the bytes" at eleven nines → erasure coding, not three copies](#thought-4--never-lose-the-bytes-at-eleven-nines--erasure-coding-not-three-copies)
   - [Thought 5 — the client wants the bytes, not my credentials → presigned URLs](#thought-5--the-client-wants-the-bytes-not-my-credentials--presigned-urls)
   - [Thought 6 — identical bytes get stored again and again → content-addressing](#thought-6--identical-bytes-get-stored-again-and-again--content-addressing)
   - [Thought 7 — "never change" + "years later" = bit rot → scrub and repair](#thought-7--never-change--years-later--bit-rot--scrub-and-repair)
3. [The collapse: tree → diagram](#the-collapse-tree--diagram)
4. [Tool-composition summary](#tool-composition-summary)
5. [Rote traps](#rote-traps)

---

## Seed

> "Before a single box, what *is* this thing? I put an object in under a name, and years later I get exactly those bytes back under that same name — so the verbs are **put** and **get**, and the whole product is one promise: **trillions of objects, written once and never changing, that must survive with eleven nines of durability** — which means the bytes cannot live on one disk, so they are shredded into **content-addressed chunks** and **erasure-coded across many disks and nodes**, while a separate **sharded metadata index** remembers, for every key, where its chunks are — the one failure mode being a hot key prefix melting a single shard."

Three things to hold: **put** and **get** are the verbs; the **durability promise** is what forces erasure coding; and the **key → chunk-location map** is a separate sharded index, not part of the bytes.

---

## The thought stream (with tool retrieval)

### Thought 1 — "put under a name, get by name" is a flat namespace

> "Follow the address. I PUT an object under `bucket/key` and GET it back by that same `bucket/key`. There is no folder to walk and no hierarchy *inside the bytes* — the name is the address, and it is a **flat** name. With trillions of objects, that flat namespace cannot sit on one node, so the moment I say 'trillions', the namespace itself becomes a sharding problem."

**Clarifying question #1 — "Is the object addressed by a flat `bucket/key`, or does the store model folders/hierarchy?"**

*Observation that birthed it:* the address *is* the key — a flat namespace — and "trillions" means that namespace must be split across nodes.

**The fork:**
- **Hierarchy / folders** → a directory tree that must be walked, listed, and sharded; the bytes inherit the tree's structure — hard at trillions.
- **Flat key namespace** → one `bucket/key → object` mapping with no ordering, sharded by hashing the full key. Trivially split, and each shard holds a disjoint slice of the namespace.

🧰 **Retrieve: `Key-Value store (KV)` [L4] + `Hash-based partitioning` [L4]** — a flat `bucket/key → object` mapping, sharded by hashing the *full* key. Hashing — not the key's *prefix* — is what stops a single hot bucket (or a hot prefix like `logs/2026-01-`) from melting one shard.

### Thought 2 — the bytes and the index are different shapes → the two-tier split

> "Now follow the data (rule 3). The object itself can be gigabytes; the *name* plus the list of *where its chunks live* is a few hundred bytes. And the access patterns refuse to share a shape: bytes are written once and read whole — nobody asks 'give me bytes 400–500 of this video'; the metadata is small, mutable, and constantly *traversed* — I list a bucket, I HEAD an object for its size/ETag, I overwrite by adding a new version. So the map `key → chunk locations` must be a separate, queryable, *sharded* index, and the bytes live in a dumb block layer underneath."

**Clarifying question #2 — "Do the bytes and the `key → chunk-location` index live in one store, or two tiers?"**

*Observation that birthed it:* the object is huge/immutable/whole-read; the index is small/mutable/traversed — two access patterns pulling in opposite directions (the same shape split as Google Drive's blob-vs-record).

**The fork:**
- **One store** → a filesystem-ish database holds both bytes and metadata; fine small, painful the moment objects get huge or buckets get deep.
- **Two tiers** → a **metadata index** (key → chunk locations, sharded by key hash) fronts a **block/data tier** (content-addressed chunks). The control path hits the index; the bytes path hits the block layer.

🧰 **Retrieve: metadata vs data tier separation — a sharded metadata index [L4]** — built from **`Sharding` [L4]** (partition the index by key hash) over a **`Key-Value store (KV)` [L4]** for the index rows. The index is the *control plane*; the block layer is the *data plane*.

### Thought 3 — a 50 GB object is not one PUT → multipart upload

> "Look at the concrete wire shape (rule 4). Putting a fifty-gigabyte object as a single PUT over flaky Wi-Fi will break mid-flight and restart from zero. So 'put' cannot be one request; it must be *chunked* — split the object into parts, upload them in parallel, and remember which parts already landed so a dropped connection **resumes** instead of restarts."

**Clarifying question #3 — "Is upload a single request, or chunked / parallel / resumable?"**

*Observation that birthed it:* a large transfer breaks in the middle, and restarting from zero makes big objects effectively unuploadable.

**The fork:**
- **Single PUT** → one request for the whole object; breaks at scale and re-ships everything on retry.
- **Multipart** → the object is split into independently uploaded parts (each with its own checksum/ETag), uploaded in parallel, then assembled atomically by a final "complete" call.

🧰 **Retrieve: multipart upload [L4]** — the object is split into parts; each part uploads independently via **`parallel connections` [L4]** and is retried with an **`idempotency key` [L1]**, then a final call assembles the parts in order. (Naming each part by its content hash is what Thought 6 will lean on.)

### Thought 4 — "never lose the bytes" at eleven nines → erasure coding, not three copies

> "Now the promise itself. Eleven nines of durability — the bytes must effectively *never* be lost — and there are trillions of them. Triple replication buys durability at **three times** the cost of every byte, and at trillions of objects that cost is the whole business. But I do not need three full *copies*; I need the bytes to survive many *simultaneous* failures. So I shred the object into `k` data fragments, compute `m` parity fragments (Reed-Solomon), and spread all `k+m` across different disks, nodes, and racks — any `k` of them reconstruct the whole."

**Clarifying question #4 — "Do we buy durability with full replication, or with erasure coding?"**

*Observation that birthed it:* extreme durability + trillions of objects makes per-byte cost the binding constraint — full replication multiplies it; the promise is about surviving failures, not about having copies.

**The fork:**
- **Full replication (3×)** → simple, but every byte costs three times; at this scale that is untenable.
- **Erasure coding** → `k` data + `m` parity fragments spread across failure domains; any `k` survive to reconstruct. The same (or better) durability for a fraction of the storage.

🧰 **Retrieve: erasure coding (Reed-Solomon) [L3]** — the deterministic algorithm that turns `k` data fragments into `k+m` coded fragments so any `k` reconstruct the original; the CPU-and-storage trade that makes eleven nines affordable.

### Thought 5 — the client wants the bytes, not my credentials → presigned URLs

> "Reads dominate — every object is written once but read many times. If every GET routes through my API, my API becomes a proxy for *every byte in the store*: the hot path of the entire system. But I cannot hand clients my storage credentials either. The escape: the store *signs* a short-lived URL that lets the client GET exactly that one object directly from the data tier, for a bounded time."

**Clarifying question #5 — "Does the API proxy every byte, or does the client read the object directly via a signed URL?"**

*Observation that birthed it:* reads dominate and the bytes must flow client ↔ storage without the API in the middle — yet access must stay authorized and bounded.

**The fork:**
- **Proxy every byte** → the API moves all data; it becomes the bottleneck *and* a needless cost per byte.
- **Presigned URL** → a signed, expiring, scope-limited URL authorizes a direct, unmediated download (or upload) for one object.

🧰 **Retrieve: presigned URL [L4]** — a short-lived URL signed with the service's private key, scoped to one object and one verb; the client hits the data tier directly, and the API never touches the bytes.

### Thought 6 — identical bytes get stored again and again → content-addressing

> "A real-world observation about what people actually store: the same bytes are uploaded many times — the same image, the same video, the same container layer. If a chunk is *named by the hash of its content*, then 'store this chunk' is idempotent: a chunk that already exists just gets another reference. And the block layer from Thought 2 wants content-addressing anyway, because an immutable chunk *is* its hash."

**Clarifying question #6 — "Do we store identical bytes once, or store every copy?"**

*Observation that birthed it:* popular bytes are re-uploaded constantly; naming a chunk by its content hash collapses identical chunks into one.

**The fork:**
- **No dedup** → pay for every copy; storage grows with *popularity*, not with distinct content.
- **Content-addressing** → the chunk's name is its hash, so a re-upload is a no-op and two different objects can share common chunks.

🧰 **Retrieve: content-addressing / dedup [L4]** — the block layer names each chunk by its content hash; a **`Bloom filter` [L2]** in front answers "have I seen this hash?" without a disk lookup.

### Thought 7 — "never change" + "years later" = bit rot → scrub and repair

> "'Written once, never changing, years later' is a promise disks do not keep on their own: sectors silently flip, disks fail without warning, and at trillions of chunks some corruption is a *certainty*, not a risk. So the store must keep proving the bytes are still what was written — a checksum per chunk, recomputed on a background sweep, and any corrupt chunk **repaired** by re-deriving it from its surviving erasure-coded fragments."

**Clarifying question #7 — "Do we trust the disks, or continuously verify and repair?"**

*Observation that birthed it:* durability is a *background* property — silent corruption accumulates over years and only surfaces at read time, by which point a naive store would happily serve the wrong bytes.

**The fork:**
- **Trust the disks** → corrupted bytes get served back, breaking the one promise the product makes.
- **Verify and repair** → every chunk stores a checksum; a periodic sweep recomputes it and re-derives any corrupt chunk from the surviving `k` fragments.

🧰 **Retrieve: checksum scrubbing / repair [L3]** (an **`Anti-entropy / Merkle tree` [L3]** pattern) — each chunk carries a checksum; a background sweep verifies by comparing recomputed hashes and repairs by reconstructing from parity.

---

## The collapse: tree → diagram

The diagram is the *conclusion* of the tree, not its start. Once the branches above are decided (flat namespace, two tiers, multipart, erasure coding, presigned reads, content-addressing, scrubbing), the architecture is just the tree collapsed into boxes:

```mermaid
flowchart LR
    Client["Client<br/>(SDK / CLI / S3 API)"]

    Client -->|"PUT — multipart upload"| API["Object API<br/>(control plane)"]
    Client -->|"GET — presigned URL"| Data["Block / Data Tier<br/>(content-addressed chunks,<br/>erasure-coded across disks & nodes)"]

    API --> Meta[("Metadata Index<br/>key → chunk locations<br/>sharded by key hash")]
    Meta -->|"chunk map"| Data
    API -->|"returns presigned URL"| Client

    Scrub["Background Scrubber<br/>(checksum verify + repair)"] -->|"verify + re-derive from parity"| Data
```

Every box exists *because* a branch of the tree required it: the flat namespace because the address is the key; the two tiers because bytes and index are different shapes; the presigned path because reads dominate and must not proxy through the API; the scrubber because durability is a background promise, not a one-time write.

---

## Tool-composition summary

| Fork | Tool retrieved | Level | Why *this* tool |
|---|---|---|---|
| addressed by a flat name, trillions of keys | `Key-Value store (KV)` + `Hash-based partitioning` | L4 | flat `bucket/key`, no ordering; hash the full key so no hot prefix |
| bytes vs `key → chunk` map are different shapes | metadata vs data tier separation (sharded metadata index) | L4 | immutable whole-read bytes vs traversed/mutable index; shard the index by key hash |
| a big object is not one PUT | multipart upload | L4 | chunked, parallel, resumable; assembled atomically |
| eleven nines without 3× cost | erasure coding (Reed-Solomon) | L3 | `k` data + `m` parity; any `k` reconstruct |
| bytes must flow without proxying | presigned URL | L4 | signed, expiring, scope-limited direct access |
| identical bytes re-stored | content-addressing / dedup | L4 | chunk name = content hash; re-upload is a no-op (`Bloom filter` front) |
| bits rot over years | checksum scrubbing / repair (anti-entropy) | L3 | per-chunk checksum; background sweep re-derives from parity |

---

## Rote traps

- ❌ Opening with "S3 uses erasure coding + presigned URLs" before observing that *durability* is the promise ("never lose the bytes, years later") — erasure coding is the answer that *falls out* of that promise, not the opening line.
- ❌ "Replicate three copies for durability" before noticing that replication multiplies per-byte cost at trillions of objects — erasure coding wins on *cost per durable byte*, not on being clever.
- ❌ "Shard by bucket name / key prefix" — a flat namespace has hot prefixes; a single popular bucket melts one shard. Hash the full key.
- ❌ Modeling the store as one filesystem-ish database holding both bytes and metadata — the bytes (huge, immutable, whole-read) and the index (small, mutable, traversed) are different shapes that refuse to share a store.
- ❌ Routing every GET through the API before noticing that reads dominate — presigned URLs let the client hit the data tier directly.
- ❌ Trusting the disks — durability is a *background* property; checksum scrubbing is what makes "never lose the bytes" true, not a single careful write.
