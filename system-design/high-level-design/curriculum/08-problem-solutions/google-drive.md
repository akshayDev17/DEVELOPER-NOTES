# Google Drive (File Storage & Sync) — Thought Tree

🔙 [Back to Problem Solutions & Thought Trees](./README.md) · [Back to HLD master](../../README.md)

> **Problem (verbatim)**: "Design a file storage & sync service like Google Drive (or Dropbox)."

That is the whole brief. No scale, no features, no constraints. Nine words. Here is the thinking, from nothing.

---

## Contents

1. [The thought stream](#the-thought-stream)
   - [Seed — observe, don't abstract](#seed--observe-dont-abstract)
   - [Thought 1 — the blob is huge, the record is tiny → first clarifying question](#thought-1--the-blob-is-huge-the-record-is-tiny--first-clarifying-question)
   - [Thought 2 — the blob and the record are different shapes → second clarifying question](#thought-2--the-blob-and-the-record-are-different-shapes--second-clarifying-question)
   - [Thought 3 — "appears everywhere" is a push problem → third clarifying question](#thought-3--appears-everywhere-is-a-push-problem--third-clarifying-question)
   - [Thought 4 — two edits at once → conflict → the deepest branch](#thought-4--two-edits-at-once--conflict--the-deepest-branch)
   - [Thought 5 — a save is secretly an append → versioning/history](#thought-5--a-save-is-secretly-an-append--versioninghistory)
   - [Thought 6 — the same bytes uploaded a thousand times → dedup](#thought-6--the-same-bytes-uploaded-a-thousand-times--dedup)
   - [Thought 7 — who may see my file → sharing/permissions](#thought-7--who-may-see-my-file--sharingpermissions)
2. [The tree](#the-tree)
3. [Branch → module cross-map](#branch--module-cross-map)
4. [The collapse: tree → diagram](#the-collapse-tree--diagram)
5. [Rote traps to avoid (the anti-checklist)](#rote-traps-to-avoid-the-anti-checklist)

---

## The thought stream

*Written in first person, in the order the thoughts actually arrive — not the order they'll appear in the final answer.*

### Seed — observe, don't abstract

> "Before I draw a single box, what *is* this thing? I use Drive every day. I drag a file into a folder on my laptop, and by the time I glance at my phone it is there. A colleague drops a file into a folder we share, and it shows up on my machine without me asking. So this is not really a 'storage' product at all — it is a **replication** product. There is a **blob** (the bytes of the file) and a **record** (its name, which folder it sits in, who may see it), and the entire product is the promise that this pair stays *identical* everywhere that cares. Two things I notice straight away: the blob is *huge* compared to its record, and 'appears everywhere' is a verb I have not actually explained yet."

That sentence is the seed. Everything below grows from poking at it.

### Thought 1 — the blob is huge, the record is tiny → first clarifying question

> "Look at the actual thing on the wire. The record of a file — `report.pdf`, `My Drive / Work / Q3` — is a few dozen bytes. The file itself might be two gigabytes. So the expensive half of every operation is moving **bytes**, not moving records. And moving two gigabytes over a flaky home Wi-Fi is not the same operation as moving twenty bytes: it will get interrupted, it will need to resume, and it cannot block my whole machine while it runs."

**Clarifying question #1 — "Are files small enough for a single PUT, or large enough to need chunked, resumable uploads?"**

*Observation that birthed it:* the record is tiny but the blob is gigabytes — the wire cost is asymmetric, and a big transfer breaks in the middle.

**The fork:**
- **Small files only** → a single `PUT` is enough; the whole upload API is a few lines.
- **Large files** → the upload must be **chunked** (split into blocks, upload in parallel, reassemble), **resumable** (keep a cursor of what already arrived so a dropped connection doesn't restart from zero), and it must run **in the background** off the user's hot path. One observation just gave birth to an **asynchronous** upload pipeline, plus a **networking** question about how chunks are addressed.

> Note the birth: *"what's the concrete wire shape?"* (rule 4) turned "upload a file" into a chunked, resumable, background pipeline. The question was never "should we use a CDN?" — that is the *answer* that may fall out later.

### Thought 2 — the blob and the record are different shapes → second clarifying question

> "Now follow the data (rule 3). What am I storing, really? Two objects that refuse to live in the same table. The **blob** is huge, immutable, written once, and read as a whole — nobody asks 'give me bytes 400–500 of this video'. The **record** is small, mutable, and constantly *traversed* — I list a folder, I rename, I move a file between folders, I check 'who can see this'. A relational DB cannot hold a two-gigabyte blob comfortably, and an object store cannot answer 'list every file in this folder'. They are different shapes with different access patterns, pulling in opposite directions."

**Clarifying question #2 — "Do the bytes and the metadata live in one store, or in two separate stores?"**

*Observation that birthed it:* the blob is huge/immutable/whole-read; the record is small/mutable/traversed — two access patterns that refuse to share a shape.

**The fork:**
- **One store** → a single filesystem-ish database holds both. Fine at small scale; painful the moment blobs get big or folders get deep.
- **Two stores** → the bytes go to an **object store keyed by content** (immutable, append-only, cheap), and the metadata goes to a **queryable database** that stores a *pointer* to the blob. This is the single biggest structural decision in the whole design, and it is the **database** branch.

### Thought 3 — "appears everywhere" is a push problem → third clarifying question

> "Back to that unexplained verb. 'A file dropped in appears on my phone' — *how*? My phone did not ask for the file. So the server must reach out and tell my phone 'something changed, come get it'. That turns sync from a pull-only problem into a **push** problem, and push is where servers get genuinely harder: the server must now hold a connection (or remember to poll) to every device that cares about a folder."

**Clarifying question #3 — "How does a device learn a change happened — poll, or push?"**

*Observation that birthed it:* the file "appears" without the device asking — so the server must initiate contact.

**The fork:**
- **Poll** → each client asks "anything new?" on an interval. Dead simple, fully stateless — but changes arrive *late* by up to the interval, and every idle device still hammers the server.
- **Push** → the server holds a long-lived connection (WebSocket / long-poll) and fans the change out instantly. Instant sync — but now the server tracks connection state for millions of devices, which is a **scalability** and **networking** problem in its own right.

> A second consequence of the same observation, born from *where the artifact lives* (rule 5): the file already lives on my laptop. So when the server is down, sync is not "broken" — it is just **delayed**, because the local copy is still there. This is the opposite of the URL shortener, whose artifact lived *only* on the server and had to be up *now*. That one difference quietly sets the availability posture of the entire system.

### Thought 4 — two edits at once → conflict → the deepest branch

> "Now the hard one. I promised the pair stays *identical* everywhere. But what does 'identical' even mean when I edit `report.pdf` on my laptop while my colleague edits the *same* `report.pdf` on hers at the same moment? We now have two different 'correct' versions. A sync service that cannot answer this question is a data-destroyer: one of those two edits is going to be silently overwritten."

**Clarifying question #4 — "What happens when two edits reach the same file at once — last-writer-wins, or merge?"**

*Observation that birthed it:* a shared folder means *two devices can write the same file simultaneously* — the "sync" promise collides with concurrency (rule 6).

**The fork:**
- **Last-writer-wins** → keep a timestamp, newest replaces older. Simple, but silently *loses* the other edit — acceptable for some products, fatal for collaboration.
- **Merge / versioning** → track each device's change history (**version vectors**), detect divergence, and either merge (text) or keep both copies and make the user choose (binary). This is the **distributed-systems-theory** branch — the deepest one in the tree.

<details>
<summary>How version vectors actually detect a conflict</summary>

Each device keeps a counter of edits per device — a vector like `{A: 3, B: 2}`. When a device sends a change it ships its vector with it. The server compares two vectors:

- **One dominates** (every entry ≤ the other, at least one strictly less) → one is simply an ancestor of the other → fast-forward, no conflict.
- **Neither dominates** → the two edits *diverged* from a common ancestor → conflict → merge (text) or keep-both (binary).

The whole machinery exists only because two devices can write *concurrently*. If sync were single-writer, none of this would be needed — which is exactly why the fork is load-bearing.
</details>

### Thought 5 — a save is secretly an append → versioning/history

> "Look at what actually happens when I 'save' a file in Drive. I overwrite it — and yet I can open 'version history' and bring back last week's copy. So 'write a file' is *not* an overwrite; it is secretly an **append** — a new immutable version is added, and the metadata's pointer moves to it. The old bytes are never destroyed; they just become unreferenced (or snapshot-kept)."

**Clarifying question #5 — "Do we keep old versions of a file, or is every save a destructive overwrite?"**

*Observation that birthed it:* the "version history" button — a save visibly does *not* destroy the previous bytes.

**The fork:**
- **No history** → each write overwrites; cheap and simple, but one bad save — or one ransomware-encrypted sync — loses the file forever.
- **History** → every version is an **immutable blob** in the object store, and the metadata points at the current head. Notice how cleanly this falls out of the two-store split from Thought 2 — the object store was *already* append-only, so versioning is nearly free. This is the **database/storage** branch again, and it is what makes sync *safe*.

### Thought 6 — the same bytes uploaded a thousand times → dedup

> "A real-world observation about what people actually store: the same file is uploaded many times. Every person on a team 'uploads' the same `company-logo.png`, the same 500 MB installer, the same shared PDF. If I store each upload as fresh bytes, I am paying for the same bytes a thousand times over."

**Clarifying question #6 — "Do we store identical bytes once (dedup), or store every copy?"**

*Observation that birthed it:* the same bytes get uploaded by many people — storage cost grows with *popularity*, not with the number of distinct files.

**The fork:**
- **No dedup** → simple, but you pay for every copy.
- **Dedup** → hash the bytes (content-addressing — which the object store from Thought 2 already wants); if the hash exists, just add a metadata reference. **Full-file** dedup catches re-uploads; **block-level** dedup (chunk the file, hash each chunk) also lets two *different* files share common blocks. This is the **storage** branch colliding with **scalability** — and it reuses the same chunking idea that Thought 1 forced for resumable uploads.

### Thought 7 — who may see my file → sharing/permissions

> "Finally: whose file is this, and who else may touch it? I can share a file with one person, with a whole group, or with 'anyone who has the link'. That last one is the interesting case — it means the bytes must be servable to someone who has *never logged in*, from a bare URL. So access control is not one check; it is a whole spectrum, and it lives in the metadata, not in the bytes."

**Clarifying question #7 — "What is the sharing model — private-only, named users/groups, or public link?"**

*Observation that birthed it:* the "anyone with the link" toggle — access must sometimes be granted to people the system has never met (rule 7 — "who's allowed, and how much?").

**The fork:**
- **Private / named** → a per-file ACL checked against the logged-in user or group. Simple.
- **Public link** → serve the bytes to anonymous users via a **signed, revocable URL**, and push hot public bytes out through a **CDN**. This is the **resiliency/security** branch (authn/authz, revocation, abuse) plus a **networking** decision (where the public bytes come from).

---

## The tree

*Every leaf is tagged with the module it lands in. The diamond nodes are the clarifying questions — the forks.*

```mermaid
flowchart TD
    Seed["<b>Design Google Drive</b><br/>a blob + its record, kept identical<br/>across every device that cares"]

    Seed --> V1["verb: <b>put a file in</b> (write)"]
    Seed --> V2["verb: <b>it appears everywhere</b> (sync)"]
    Seed --> V3["verb: <b>let someone else in</b> (share)"]

    V1 --> Q1{"Q1: one PUT, or<br/>chunked + resumable?"}
    Q1 -->|"small files"| Put1["single PUT, done<br/>[networking-foundations]"]
    Q1 -->|"big files"| Chunk["chunk + resume + parallel,<br/>uploaded in the background<br/>[networking-foundations] × [asynchronous-processing]"]

    Seed --> Shape["the blob and the record<br/>have different shapes"]

    Shape --> Q2{"Q2: bytes and metadata<br/>in one store, or two?"}
    Q2 -->|"one store"| Mono["one filesystem-ish store<br/>fine small, painful big"]
    Q2 -->|"two stores"| Split["bytes → object store keyed by content<br/>metadata → queryable DB pointing at it<br/>[database-architectures-storage-partitioning]"]

    V2 --> Q3{"Q3: how does a device<br/>learn a change — poll or push?"}
    Q3 -->|"poll"| Poll["stateless, simple,<br/>changes arrive late<br/>[networking-foundations]"]
    Q3 -->|"push"| Push["long-lived connection, fan-out<br/>instant but stateful at scale<br/>[networking-foundations] × [scalability-building-blocks]"]
    Push --> Queue["change notification via a queue<br/>[asynchronous-processing]"]

    V2 --> Q4{"Q4: two edits to the<br/>same file at once?"}
    Q4 -->|"last-writer-wins"| LWW["simple, silently loses<br/>the other edit"]
    Q4 -->|"merge"| Merge["version vectors, detect divergence<br/>merge or keep-both<br/>[distributed-systems-theory]"]

    V2 --> Q5{"Q5: keep old versions?"}
    Q5 -->|"no"| Overwrite["each save destroys<br/>the previous bytes"]
    Q5 -->|"yes"| History["every version = immutable blob<br/>metadata points at the current head<br/>[database-architectures-storage-partitioning]"]

    V1 --> Q6{"Q6: dedup identical bytes?"}
    Q6 -->|"no"| Dup["store every copy,<br/>pay N times for the same bytes"]
    Q6 -->|"content hash"| Dedup["content-addressed store,<br/>full-file or block-level dedup<br/>[database-architectures-storage-partitioning] × [scalability-building-blocks]"]

    V3 --> Q7{"Q7: sharing model —<br/>private, named, or link?"}
    Q7 -->|"private / named"| ACL["per-file ACL in the metadata<br/>[resiliency-reliability-observability]"]
    Q7 -->|"anyone with the link"| Link["signed, revocable URL + CDN<br/>[networking-foundations] × [resiliency-reliability-observability]"]
```

---

## Branch → module cross-map

| HLD module | Where the tree touched it |
|---|---|
| **networking-foundations** | chunked/resumable upload (Thought 1); poll vs push transport (Thought 3); signed public links + CDN (Thought 7) |
| **scalability-building-blocks** | background upload off the hot path (Thought 1); connection state under push fan-out (Thought 3); dedup storage efficiency (Thought 6) |
| **database-architectures-storage-partitioning** | two-store split — object store vs metadata DB (Thought 2); immutable versioned blobs (Thought 5); content-addressed dedup (Thought 6) |
| **distributed-systems-theory** | concurrent-edit conflict resolution, version vectors vs last-writer-wins (Thought 4) |
| **asynchronous-processing** | chunked background upload (Thought 1); change-notification fan-out via a queue (Thought 3) |
| **resiliency-reliability-observability** | sharing/ACL/revocation/abuse (Thought 7); local copy survives server outage → eventual, non-fatal sync (Thought 3) |

All six modules — reached from a nine-word prompt, by observation, not recall. One honest note: **distributed-systems-theory** is reached through a single branch (concurrent edits), because that is the one place in this product where coordination genuinely bites.

---

## The collapse: tree → diagram

The whole trick is that the *diagram is the conclusion of the tree, not its start*. Once the branches above are decided (assume: chunked upload, two stores, push, merge-on-conflict, history, dedup, link sharing), the final architecture is just the tree collapsed into boxes:

```mermaid
flowchart LR
    Client["Client<br/>(watch folder, sync agent)"] --> LB["Load Balancer"]
    LB --> API["Upload / Download API<br/>(chunked, resumable)"]
    API --> Object[("Object Store<br/>content-addressed, deduped<br/>current + past versions")]
    API --> Meta[("Metadata DB<br/>name / folder / ACL / version head")]
    API --> Queue[("Message Queue")]
    Queue --> Notify["Change Notification<br/>(WebSocket / long-poll)"]
    Notify -->|"push: something changed"| Client
    Client -->|"pull: the new bytes"| API
    LB --> Auth["Auth + Link Sharing<br/>(signed, revocable URLs)"]
    Auth --> CDN["CDN<br/>(hot / public bytes)"]
    CDN --> Object
```

Every box in that diagram exists *because* a branch of the tree required it. That is the difference between "I recalled a diagram" and "I grew a diagram".

---

## Rote traps to avoid (the anti-checklist)

- ❌ Opening with "what's the read/write ratio?" — ask "how does a dropped file reach my other devices?" and the ratio *falls out* of the sync model.
- ❌ "We'll use Kafka for sync notifications" before establishing that "appears everywhere" is a push at all (the queue exists because a change must be fanned out).
- ❌ "Object store + metadata DB" before noticing the blob and the record are *different shapes* — that shape difference is the *reason* for the split.
- ❌ Naming S3/Postgres/Redis before saying what the bytes are, how they're read (whole), and how the record is traversed (folder listings, renames, permissions).
- ❌ Reciting "eventual consistency" as a buzzword instead of observing that the file already lives on the laptop, so a delayed sync is harmless by construction.
