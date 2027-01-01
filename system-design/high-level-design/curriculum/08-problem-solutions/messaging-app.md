# Messaging App (WhatsApp-style) — Thought Tree

🔙 [Back to Problem Solutions & Thought Trees](./README.md) · [Back to HLD master](../../README.md)

> **Problem (verbatim, thin)**: "Design a messaging app." — built up in **four stages**, each adding exactly one feature.

> **The four stages**: (1) pure text DM between two authenticated users, addressed by phone number; (2) add media; (3) add groups; (4) add 24-hour stories.

---

## Contents

1. [How to read this (the staged build)](#how-to-read-this-the-staged-build)
2. [Stage 1 — pure text DM (two users, by phone number)](#stage-1--pure-text-dm-two-users-by-phone-number)
   - [Seed — observe, don't abstract](#seed--observe-dont-abstract)
   - [Thought 1 — "receive" means the server initiates → first clarifying question](#thought-1--receive-means-the-server-initiates--first-clarifying-question)
   - [Thought 2 — phones go offline → the message must wait somewhere → second clarifying question](#thought-2--phones-go-offline--the-message-must-wait-somewhere--second-clarifying-question)
   - [Thought 3 — a conversation is a timeline → ordering → third clarifying question](#thought-3--a-conversation-is-a-timeline--ordering--third-clarifying-question)
   - [Thought 4 — did they get it? → receipts → fourth clarifying question](#thought-4--did-they-get-it--receipts--fourth-clarifying-question)
   - [Thought 5 — "by phone number" is the identity AND the address → fifth clarifying question](#thought-5--by-phone-number-is-the-identity-and-the-address--fifth-clarifying-question)
   - [Thought 6 — where does the message live, and how does it shard? → sixth clarifying question](#thought-6--where-does-the-message-live-and-how-does-it-shard--sixth-clarifying-question)
   - [Stage 1 — the tree](#stage-1--the-tree)
   - [Stage 1 — the collapse: tree → diagram](#stage-1--the-collapse-tree--diagram)
3. [Stage 2 — add media](#stage-2--add-media)
   - [What media collides with](#what-media-collides-with)
   - [Thought 7 — text is a record, media is a blob → upload-once, send a reference](#thought-7--text-is-a-record-media-is-a-blob--upload-once-send-a-reference)
   - [Thought 8 — the recipient shouldn't download 50 MB just to see a bubble → a preview](#thought-8--the-recipient-shouldnt-download-50-mb-just-to-see-a-bubble--a-preview)
   - [Thought 9 — download now or later? → media delivery is lazy](#thought-9--download-now-or-later--media-delivery-is-lazy)
   - [Stage 2 — the delta (boxes added to Stage 1)](#stage-2--the-delta-boxes-added-to-stage-1)
4. [Stage 3 — add groups](#stage-3--add-groups)
   - [What groups collide with](#what-groups-collide-with)
   - [Thought 10 — a group message is a fan-out problem](#thought-10--a-group-message-is-a-fan-out-problem)
   - [Thought 11 — membership changes must propagate](#thought-11--membership-changes-must-propagate)
   - [Thought 12 — "read by whom?" explodes with group size](#thought-12--read-by-whom-explodes-with-group-size)
   - [Stage 3 — the delta (boxes added to Stage 2)](#stage-3--the-delta-boxes-added-to-stage-2)
5. [Stage 4 — add stories (24h)](#stage-4--add-stories-24h)
   - [What stories collide with](#what-stories-collide-with)
   - [Thought 13 — a story is a broadcast, not a message](#thought-13--a-story-is-a-broadcast-not-a-message)
   - [Thought 14 — "24 hours" is a TTL, the opposite of durability](#thought-14--24-hours-is-a-ttl-the-opposite-of-durability)
   - [Thought 15 — "who viewed my story?" is high-cardinality](#thought-15--who-viewed-my-story-is-high-cardinality)
   - [Stage 4 — the delta (boxes added to Stage 3)](#stage-4--the-delta-boxes-added-to-stage-3)
6. [Branch → module cross-map (cumulative)](#branch--module-cross-map-cumulative)
7. [Rote traps to avoid (the anti-checklist)](#rote-traps-to-avoid-the-anti-checklist)

---

## How to read this (the staged build)

Most problems are solved once. This one is solved four times — and that is the point. Each new feature is **not** a bolt-on box; it *re-enters the tree* and collides with a decision you already made. Watching **where the new feature collides** is the whole lesson:

- **Media** collides with *"a message is a small record"* (Stage 1's message store).
- **Groups** collide with *"one sender, one recipient"* (Stage 1's delivery path).
- **Stories** collide with *"messages are durable and pushed"* (Stage 1's entire model).

So the seed below keeps growing; nothing from an earlier stage is ever "finished" — it just gets re-opened.

---

## Stage 1 — pure text DM (two users, by phone number)

> **Stage-1 brief (verbatim)**: "Two authenticated users can DM each other directly. A user finds the other by their contact number (like a phone number). Text only — no groups, no media."

### Seed — observe, don't abstract

> "Before a single box, what *is* this thing? I open the app, tap a contact, type 'hey', hit send. It appears on their phone almost instantly — without them doing anything. So the verbs are **send** and **receive** — but 'receive' is the interesting one: their phone did not *ask* for my message. It just arrived. Which means the server had to *reach out* to their phone and deliver it. A message is not something you go and fetch; it is something that is **pushed at you**. And the address I use to reach them is their **phone number** — the number is the identity *and* the address."

Two things in that seed are load-bearing: **push, not pull**; and **phone number = address**.

### Thought 1 — "receive" means the server initiates → first clarifying question

> "How does the message physically get to User2? They didn't ask for it, so the server must hold a line open to their device and shove the message down it the moment it arrives. That is a **persistent connection** — the device stays connected for the whole session, and the server uses that connection to push."

**Clarifying question #1 — "Push over a persistent connection, or poll?"**

*Observation that birthed it:* a message arrives without the recipient asking — so either the server pushes, or the client polls constantly.

**The fork:**
- **Poll** → the client asks "anything new?" every N seconds. Simple and stateless — but messages arrive *late* by up to N, and a phone polling every second kills its battery and hammers the server.
- **Push (persistent connection, e.g. WebSocket)** → the server keeps a socket per online device and delivers instantly. Instant and battery-friendly — but the server now holds **state** (millions of open sockets), a **networking** and **scalability** problem in its own right.

> Note the birth: *"look at the verb 'receive'"* (rule 1) forced the whole persistent-connection architecture. The question was never "should we use WebSockets?" — WebSocket is the answer that fell out.

### Thought 2 — phones go offline → the message must wait somewhere → second clarifying question

> "User2's phone is off. It's on a plane. No signal. My message can't be pushed — but I still expect it to arrive when they're back. So 'send' cannot mean 'deliver now or fail'; it must mean **store it, and deliver when the recipient is reachable**."

**Clarifying question #2 — "Is a message delivered only if the recipient is online right now, or stored-and-forwarded until they return?"**

*Observation that birthed it:* recipients are frequently offline, yet messages reliably arrive later — so "send" is secretly store-and-forward.

**The fork:**
- **Deliver-now-or-drop** → trivial, but loses messages the moment someone is offline. Useless for a real chat app.
- **Store-and-forward** → the server **persists** the message in a message store, marks it undelivered, and flushes it on reconnect. This is the **database** branch (a durable message store) *and* the **asynchronous** branch (the offline queue is, structurally, a message queue).

### Thought 3 — a conversation is a timeline → ordering → third clarifying question

> "Look at what a conversation *is*. A vertical timeline of messages, in order. So order matters — my 'hey' must appear above their 'hi'. If two of my messages go out in quick succession and take different paths (different servers, a retry), they must still arrive **in the order I sent them**."

**Clarifying question #3 — "Does the system guarantee per-conversation ordering, or is arrival order best-effort?"**

*Observation that birthed it:* a chat reads as an ordered timeline, so reordering is visibly wrong.

**The fork:**
- **Best-effort** → simpler, but a late-arriving message appears in the wrong place — visibly broken in chat.
- **Guaranteed order** → each message carries a **per-conversation sequence number** (or timestamp); the recipient reorders. This is a **distributed-systems** concern (ordering across concurrent senders).

### Thought 4 — did they get it? → receipts → fourth clarifying question

> "I can see the ticks: sent, delivered, read. Those ticks are *not* the message — they are **state about the message**, updated as it travels. So 'send' has a hidden side-effect: tracking delivery status, and telling the *sender* about it."

**Clarifying question #4 — "Do we track and show delivery/read receipts, or is a send fire-and-forget?"**

*Observation that birthed it:* the ticks in the UI — a message carries status that must be tracked and echoed back to the sender.

**The fork:**
- **Fire-and-forget** → simplest; the sender never knows if it arrived.
- **Receipts** → the server tracks per-message status (sent → delivered → read) and pushes updates back to the sender. More state, more traffic — but a core product expectation.

### Thought 5 — "by phone number" is the identity AND the address → fifth clarifying question

> "User1 finds User2 'by contact number'. So the phone number does double duty: it is *who you are* (identity) and *where you are* (address). Convenient — but it has a consequence: to prove a number is really yours, you must verify it."

**Clarifying question #5 — "How is a user authenticated and identified — by a verified phone number (OTP), or some other identity?"**

*Observation that birthed it:* the address *is* the identity, so "authenticated users only" reduces to "prove you own this number."

**The fork:**
- **Unverified number** → anyone can impersonate any number. Broken.
- **Verified (OTP)** → the server sends a one-time code to the number; the user proves possession. Identity = the number; authentication = OTP.

### Thought 6 — where does the message live, and how does it shard? → sixth clarifying question

> "Follow the data (rule 3). Every message is a small record: sender, recipient, body, timestamp, sequence. The access pattern is 'give me the messages of this one conversation, in order' — a **per-conversation timeline**. So messages shard beautifully by **conversation ID**: all messages of one conversation live together, and different conversations live on different shards. No cross-shard joins, because a message is never read across two conversations at once."

This is the **database** branch — but note I reached the shard key (conversation ID) by *following the access pattern*, not by reciting "shard by user ID". (Connection gateways, by contrast, shard by **user ID**, because a socket belongs to one user.)

### Stage 1 — the tree

```mermaid
flowchart TD
    Seed["<b>Design a messaging app</b><br/>'send' + 'receive', where receive = the server pushes<br/>address = phone number"]

    Seed --> V1["verb: <b>send</b>"]
    Seed --> V2["verb: <b>receive</b> (server must reach out)"]
    Seed --> V3["address = phone number<br/>(identity + address)"]

    V2 --> Q1{"Q1: push (persistent<br/>connection) or poll?"}
    Q1 -->|"poll"| Poll["stateless, simple<br/>messages late + kills battery<br/>[networking]"]
    Q1 -->|"push (WebSocket)"| Conn["server holds a socket per online device<br/>instant, but stateful at scale<br/>[networking] × [scalability]"]

    V2 --> Q2{"Q2: deliver-now-or-drop,<br/>or store-and-forward?"}
    Q2 -->|"now-or-drop"| Drop["loses messages the moment<br/>someone is offline"]
    Q2 -->|"store-and-forward"| Store["persist in a message store,<br/>flush on reconnect<br/>[database] × [async]"]

    V1 --> Q3{"Q3: guarantee<br/>per-conversation order?"}
    Q3 -->|"best-effort"| Best["reordered chat — visibly broken"]
    Q3 -->|"guaranteed"| Seq["per-conversation sequence number<br/>recipient reorders<br/>[distributed-theory]"]

    V1 --> Q4{"Q4: delivery / read<br/>receipts?"}
    Q4 -->|"fire-and-forget"| FF["sender never knows if it arrived"]
    Q4 -->|"receipts"| Receipt["per-message status sent → delivered → read<br/>echoed to the sender<br/>[scalability]"]

    V3 --> Q5{"Q5: how is identity<br/>proven?"}
    Q5 -->|"unverified"| Imp["anyone impersonates any number"]
    Q5 -->|"OTP verified"| Auth["identity = number, auth = OTP<br/>[resiliency]"]

    Seed --> Shape["follow the data: a message is a small record<br/>read as a per-conversation timeline"]
    Shape --> Shard["shard the message store by <b>conversation ID</b><br/>[database]"]
```

### Stage 1 — the collapse: tree → diagram

```mermaid
flowchart LR
    A["User1 (phone)"] -->|"WebSocket (persistent)"| G1["Connection Gateway<br/>(sharded by user ID)"]
    G1 --> MS["Message Service"]
    MS --> Store[("Message Store<br/>(sharded by conversation ID)")]
    MS -->|"deliver if online"| G2["Connection Gateway<br/>(sharded by user ID)"]
    G2 -->|"push"| B["User2 (phone)"]
    Store -->|"offline → flush on reconnect"| G2
```

Every box here exists because a Stage-1 branch required it: the gateway because "receive" is a push; the message store because recipients go offline; the shard keys because a conversation is read as a timeline and a socket belongs to one user.

---

## Stage 2 — add media

> **Stage-2 brief (verbatim)**: "Now users can send images and videos, not just text."

### What media collides with

> "Stage 1 quietly assumed a message is a *small record* — a few hundred bytes of text that fits in the message store. Media breaks that assumption: a 50 MB video is not a record, it is a **blob**. If I stuff it into the message store, I pay for it on every read, and I push 50 MB through a chat pipeline built for 200-byte text."

### Thought 7 — text is a record, media is a blob → upload-once, send a reference

> "So the bytes and the message must split. The media is **uploaded once** to a blob/object store; the chat message then carries only a **reference** (a media ID / URL), and the recipient fetches the bytes from the blob store when they need them."

**Clarifying question #7 — "Do we push raw bytes through the chat, or upload once and send a reference?"**

*Observation that birthed it:* a 50 MB blob does not fit the message-store record shape (the same asymmetry as Google Drive's blob-vs-record).

**The fork:**
- **Raw push** → broken at 50 MB: the chat pipeline and every retry re-ships the whole file.
- **Upload-once + reference** → media goes to an **object store** (resumable, chunked upload → **networking**), and the message carries the ID. The message store stays small.

### Thought 8 — the recipient shouldn't download 50 MB just to see a bubble → a preview

> "When the message arrives, the recipient sees a chat bubble — not the full video. So somebody must generate a small **thumbnail/preview** when the media is uploaded, so the bubble renders instantly and the full bytes load only if the user taps."

**Clarifying question #8 — "Do we generate thumbnails/previews, and when?"**

*Observation that birthed it:* the chat UI shows a preview, but the full bytes are huge — so a derived small image must exist.

**The fork:**
- **No preview** → the recipient downloads blind, or sees a generic placeholder.
- **Preview** → an **async** worker generates a thumbnail on upload (this is off the send path — a background job, not a synchronous step).

### Thought 9 — download now or later? → media delivery is lazy

> "A phone on mobile data should not silently eat 50 MB per message. So delivery of the *bytes* is decoupled from delivery of the *message*."

**Clarifying question #9 — "Is media auto-downloaded, or fetched on demand?"**

*Observation that birthed it:* mobile data is expensive and slow, so downloading full media must be the user's choice, not a side-effect.

**The fork:**
- **Auto-download** → the full blob streams with every message; kills mobile data.
- **Lazy / on-demand** → message + thumbnail arrive instantly; the full bytes are fetched when opened (often via a **CDN** to offload the chat servers → **networking** + **scalability**).

### Stage 2 — the delta (boxes added to Stage 1)

```mermaid
flowchart LR
    MS["Message Service"] -->|"upload once"| Blob[("Object Store<br/>(media blobs)")]
    Blob -->|"async"| Thumb["Thumbnail Worker<br/>[async]"]
    Blob --> CDN["CDN<br/>(serves full bytes)"]
    MS -->|"message carries media ID"| Store[("Message Store")]
    CDN -->|"fetch on demand"| Client["Recipient"]
```

The message store never sees the bytes — it sees an ID. That is the entire point of Stage 2: media changed *what a message is* (a reference to a blob), not just "added a box".

---

## Stage 3 — add groups

> **Stage-3 brief (verbatim)**: "Now messages can go to a group of users, not just one person."

### What groups collide with

> "Stage 1 built delivery as **one sender → one recipient**. A group is **one sender → N recipients**. That single change breaks the cleanest assumption in the whole design: 'deliver' no longer means 'hand to one socket'."

### Thought 10 — a group message is a fan-out problem

> "One message must reach many people. The classic fork is *when* the multiplication happens: at send time, or at read time."

**Clarifying question #10 — "How is one message delivered to N members — fan-out on write, or fan-out on read?"**

*Observation that birthed it:* a group message is one write with N reads, so "deliver" now has a fan-out cost that scales with group size.

**The fork:**
- **Fan-out on write** → at send time, write the message into every member's inbox (or push to every online member). Reads are cheap; the write multiplies by N. Fine for small groups.
- **Fan-out on read** → write once to the group's timeline; each member pulls on open. Writes are cheap; reads are expensive. Fine for huge groups.
- **Hybrid** → small groups fan out on write; huge groups (or inactive members) fan out on read. This is the **scalability**/**distributed** tradeoff — the same fan-out fork a news feed faces.

### Thought 11 — membership changes must propagate

> "A group is not just messages — it has a **membership** (who is in it) and **metadata** (name, admin). And membership changes over time: someone joins, someone is removed."

**Clarifying question #11 — "Who manages membership, and how does a change reach every member?"**

*Observation that birthed it:* a group message goes to *current* members, so membership is state that must be stored and its changes fanned out.

**The fork:**
- **Static membership** → simpler, but no joins/removals.
- **Dynamic membership** → a **membership store** plus a change event fanned out to members (→ **async**), so delivery always targets the right set.

### Thought 12 — "read by whom?" explodes with group size

> "In a 1:1 chat, 'read' has one meaning. In a 500-person group, 'read by whom?' is a per-member fact — and tracking it per member per message is N state updates for one message."

**Clarifying question #12 — "Do group messages carry per-member read receipts?"**

*Observation that birthed it:* read receipts multiply by N in a group, so the receipt cost can dwarf the message itself.

**The fork:**
- **Per-member receipts** → one status row per member per message — explodes with group size.
- **Simplified** → "delivered to the server" only, or no read receipts for large groups. Prevents the receipts from stampeding the store (a **scalability**/**resiliency** call).

### Stage 3 — the delta (boxes added to Stage 2)

```mermaid
flowchart LR
    MS["Message Service"] -->|"one message → N members"| Fanout["Fan-out Service<br/>[async]"]
    Fanout -->|"write once"| GroupTL[("Group Timeline")]
    Fanout -->|"per-member inbox"| Store[("Message Store")]
    MS --> Member[("Membership Store")]
    Member -->|"membership change event"| Fanout
```

"Deliver" has been redefined a second time: from "hand to one socket" (Stage 1) to "multiply to N members, decided by group size" (Stage 3).

---

## Stage 4 — add stories (24h)

> **Stage-4 brief (verbatim)**: "Users can post a story that their contacts can view for 24 hours, then it disappears."

### What stories collide with

> "Stories are the first feature that is *not a message at all*. A message is **durable** and **pushed**. A story is **ephemeral** and **pulled**. Adding stories means admitting the app is now two products: a chat and a feed."

### Thought 13 — a story is a broadcast, not a message

> "A story is not urgent and it is not directed at one person — it is posted once and viewed by whoever opens it. So it should not be pushed down a WebSocket like a DM; it should be **stored and pulled** when contacts open the app."

**Clarifying question #13 — "Is a story pushed to each contact (like a chat), or stored and pulled (like a feed)?"**

*Observation that birthed it:* a story is broadcast, not addressed — urgency is low, audience is broad.

**The fork:**
- **Push** → fan out to every contact like a DM; wrong, because it's not urgent and you'd fan out to hundreds.
- **Pull (feed model)** → store once; contacts read it when they open the app. **Fan-out on read**, the opposite of chat's push.

### Thought 14 — "24 hours" is a TTL, the opposite of durability

> "Stage 1 made messages durable forever. A story is the opposite: it must **die after 24 hours**. So the story store needs an expiry mechanism that the chat store never needed."

**Clarifying question #14 — "How is the 24h expiry enforced — lazy (drop on read after TTL) or eager (a background sweeper)?"**

*Observation that birthed it:* "24 hours" is a hard deadline on existence — durability and expiry are now both requirements.

**The fork:**
- **Lazy** → drop a story when someone reads it after its TTL; cheap, but expired stories linger until touched.
- **Eager** → a **background sweeper** deletes expired stories on schedule (→ **async**), keeping the store honest.

### Thought 15 — "who viewed my story?" is high-cardinality

> "Stories have view tracking: the poster wants to see who saw it. That's a write-heavy, high-cardinality append — one list per story, appended by every viewer."

**Clarifying question #15 — "Do we track story views, and how do we store them?"**

*Observation that birthed it:* a story is consumed by many, and the poster observes *who* — so every view is a write.

**The fork:**
- **No tracking** → simplest; poster sees only a count (if anything).
- **Per-story view log** → an append-only list of viewers per story, written by every viewer. Write-heavy and high-cardinality → a **database**/**scalability** decision (denormalized counts vs a log).

### Stage 4 — the delta (boxes added to Stage 3)

```mermaid
flowchart LR
    Poster["Poster"] -->|"post (broadcast)"| StoryStore[("Story Store<br/>(ephemeral, 24h TTL)")]
    StoryStore --> Sweep["Expiry Sweeper<br/>[async]"]
    Viewer["Viewer"] -->|"pull"| StoryStore
    Viewer -->|"view event"| ViewLog[("View Log<br/>per story")]
```

The app has grown a second, feed-like product — and its entire contract (ephemeral, pulled, view-tracked) is the *inverse* of the chat's (durable, pushed, receipted). That inversion is the lesson: Stage 4 didn't extend the chat, it forked it.

---

## Branch → module cross-map (cumulative)

| HLD module | Where the tree touched it (stage) |
|---|---|
| **networking-foundations** | persistent WebSocket connection (S1); resumable upload + CDN for media bytes (S2) |
| **scalability-building-blocks** | gateway sharding by user ID (S1); receipt fan-out (S1); fan-out-on-write vs on-read for groups (S3); CDN offload of media (S2) |
| **database-architectures-storage-partitioning** | message store sharded by conversation ID (S1); blob object store for media (S2); membership store + group timeline (S3); ephemeral story store + view log (S4) |
| **distributed-systems-theory** | per-conversation ordering (S1); read-your-write (my sent message appears in my own thread); fan-out tradeoff (S3) |
| **asynchronous-processing** | offline store-and-forward queue (S1); thumbnail generation (S2); fan-out worker (S3); story expiry sweeper (S4) |
| **resiliency-reliability-observability** | OTP auth/security (S1); reconnection + delivery retries (S1); TTL expiry enforcement (S4) |

All six modules — and each one entered through a *specific* collision, not a checklist.

---

## Rote traps to avoid (the anti-checklist)

- ❌ Opening with "we'll use WebSocket + Cassandra" before observing that "receive" means the server must *push*.
- ❌ "Fan-out on write" before asking how big groups can get — the answer *is* a function of group size.
- ❌ Treating media as "just a bigger message" — it's a blob + a reference, which changes *what a message is*.
- ❌ Building stories as "another message type" — they are ephemeral + pull-based, the exact inverse of a durable pushed message.
- ❌ "Shard by user ID" for the message store — the access pattern (a per-conversation timeline) is what forces conversation ID.
