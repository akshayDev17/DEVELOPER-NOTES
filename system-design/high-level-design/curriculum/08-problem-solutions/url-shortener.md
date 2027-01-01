# URL Shortener — Thought Tree

🔙 [Back to Problem Solutions & Thought Trees](./README.md) · [Back to HLD master](../../README.md)

> **Problem (verbatim)**: "Design a URL shortener."

That is the whole brief. No scale, no features, no constraints. Three words. Here is the thinking, from nothing.

---

## Contents

1. [The thought stream](#the-thought-stream)
   - [Seed — observe, don't abstract](#seed--observe-dont-abstract)
   - [Thought 1 — "resolve" has a hidden side-effect → first clarifying question](#thought-1--resolve-has-a-hidden-side-effect--first-clarifying-question)
   - [Thought 2 — where does the code come from? → second clarifying question](#thought-2--where-does-the-code-come-from--second-clarifying-question)
   - [Thought 3 — the link is read forever, written never → scale & lifetime](#thought-3--the-link-is-read-forever-written-never--scale--lifetime)
   - [Thought 4 — the redirect itself is a wire decision → networking, colliding with two branches](#thought-4--the-redirect-itself-is-a-wire-decision--networking-colliding-with-two-branches)
   - [Thought 5 — who's allowed to mint? → abuse → resiliency again](#thought-5--whos-allowed-to-mint--abuse--resiliency-again)
   - [Thought 6 — the mapping's concrete shape → database branch](#thought-6--the-mappings-concrete-shape--database-branch)
   - [Thought 7 — two things at once → consistency branch](#thought-7--two-things-at-once--consistency-branch)
2. [The tree](#the-tree)
3. [Branch → module cross-map](#branch--module-cross-map)
4. [The collapse: tree → diagram](#the-collapse-tree--diagram)
5. [Rote traps to avoid (the anti-checklist)](#rote-traps-to-avoid-the-anti-checklist)

---

## The thought stream

*Written in first person, in the order the thoughts actually arrive — not the order they'll appear in the final answer.*

### Seed — observe, don't abstract

> "Before I draw a single box, what *is* this thing? I use bit.ly. I paste a long ugly URL, it hands back a short one like `bit.ly/xK7p`. Later I click `bit.ly/xK7p` and my browser lands on the long URL. So at its core this product is a **mapping** — short string → long string — and exactly two verbs: **create** it and **resolve** it."

That sentence is the seed. Everything below grows from poking at it.

### Thought 1 — "resolve" has a hidden side-effect → first clarifying question

> "Look at *resolve*. When someone clicks, the service must at minimum redirect. But does it also *remember* the click? Because if the person who made the link wants to see 'how many clicks did I get', then every resolve carries a hidden side-effect — and a side-effect that must not slow the redirect down."

**Clarifying question #1 — "Is this a pure redirect, or does the owner want click analytics?"**

*Observation that birthed it:* "resolve" does something, and someone might be watching.

**The fork:**
- **Pure redirect** → lean path: two endpoints, read-heavy, cache hard, done.
- **Analytics** → a new requirement is born: capture every click *without* slowing the redirect. That is, almost by definition, what **asynchronous processing** exists for. One observation just gave birth to a whole new domain (message queue → stream → analytics store).

> Note the birth: *"does anyone observe the click?"* (rule 2) turned a one-liner into an async pipeline. The question was never "should we use Kafka?" — Kafka is the *answer* that fell out later.

### Thought 2 — where does the code come from? → second clarifying question

> "Now the key. The short code. Where does it come from? I need: unique, short, and — the sneaky part — I'd rather not ask one central counter for every code, because that counter becomes a bottleneck and a single point of failure. But if many machines mint codes independently, how do two of them avoid minting the same one?"

**Clarifying question #2 — "At what scale are codes minted — one writer or many independent writers?"**

*Observation that birthed it:* the short code is *generated* somewhere, and "who generates it" is a coordination question.

**The fork:**
- **Tiny scale** → a central auto-increment counter (even a DB sequence) is fine. Dead simple, fully correct. Do not over-engineer.
- **Many writers** → mint codes **without coordination**: Snowflake-style IDs (time + machine + sequence) → base62. This is the **distributed-systems-theory** branch (ID generation without a coordinator), plus a consistency edge-case: *"create then immediately click must not 404"* → **read-your-write consistency**.

<details>
<summary>How to actually satisfy read-your-write</summary>

- Serve reads for a just-created code from the **primary** for a short window, then fall back to replicas.
- Or have the **create response return the mapping**, so the client already has it cached.
- In practice: read from the primary for *your own* recent writes; everyone else keeps hitting the replicas.

</details>

### Thought 3 — the link is read forever, written never → scale & lifetime

> "Real-life observation: I've made maybe ten short links in my life, and clicked hundreds. I didn't memorise that number — it's just true of me. So the system is **massively read-heavy**, and each link is **written once, read forever**."

Two consequences fall out of this one observation:

- **Caching (scalability branch):** the mapping is immutable and read-heavy → cache it aggressively. But "immutable" is an *assumption* I have not confirmed:

  **Clarifying question #3 — "Once created, is a link editable/deletable, or immutable?"**

  *Observation that birthed it:* "written once, read forever" — is "once" actually true?

  - **Immutable** → a cache's dream: cache forever, no invalidation.
  - **Mutable** → invalidation appears, which is where caches get genuinely hard. This one answer changes the whole caching story.

- **Availability (resiliency branch):** the short link is now permanently embedded in someone's tweet, email, or print ad. If my server is down, that link is **dead forever** — a broken promise I cannot retract. So the #1 non-functional requirement is **availability, not consistency**. *(Born from noticing *where the artifact lives* and *for how long* — rule 5 — not from "Phase 3 says CAP".)*

### Thought 4 — the redirect itself is a wire decision → networking, colliding with two branches

> "What actually happens on the wire when I redirect? The status code matters in a way that collides with two other branches:
> - **301 Permanent** → the browser caches the redirect, never hits me again. *Great* for my load (fewer hits) — but if I promised click analytics, my counter never sees repeat clicks from the same browser.
> - **302 Temporary** → the browser always comes back → accurate analytics, but more load."

This one choice — a **networking** detail — simultaneously touches **scale** (caching) and **analytics** (async). This is the clearest proof that the tree is real: three branches that looked separate actually cross at a single node. *(Rule 4 — "what's the concrete wire shape?" — landed me here.)*

### Thought 5 — who's allowed to mint? → abuse → resiliency again

> "Short links are also a spammer's best friend: you can hide a phishing URL behind a cute short link. So before I let anyone mint codes, I need to know who can."

**Clarifying question #4 — "Can anyone create a link, or only authenticated users — and do we need to rate-limit creation?"**

*Observation that birthed it:* a short link *conceals* its destination (rule 7 — "who's allowed, and how much?").

**The fork:**
- **Anonymous, unthrottled** → spammers/phishers abuse it → the service becomes a malware vector.
- **Auth + rate limit** → creation is throttled (token bucket at the API layer) → **resiliency branch** (rate limiting) + an auth decision in the API.

### Thought 6 — the mapping's concrete shape → database branch

> "What *is* the data? Two short strings. What's the only access pattern? 'Given code X, return the long URL' — a point lookup. No joins, no range scans, no updates (if immutable). A relational DB *can* do it, but a **key-value store is the natural shape**. And when one box can't hold all mappings, the short code — which is already random — **shards beautifully**, spreading evenly with no hot shard. Consistent hashing if I want smooth re-sharding on node churn."

This is the **database** branch, but note it was reached by *following the data* (rule 3) — asking what the value is and how it is accessed — not by reciting "SQL vs NoSQL".

### Thought 7 — two things at once → consistency branch

> "Two edge cases, both born from 'what if two things happen at once' (rule 6):
> - I create a link and click it immediately → must not 404 → **read-your-write consistency**.
> - Two people shorten the *same* long URL at the same time → do they get the *same* code (nice — dedup) or *different* codes (simpler — no coordination)?"

**Clarifying question #5 — "Is dedup of identical URLs required, or is one-code-per-creation fine?"**

*Observation that birthed it:* two concurrent "create" calls could target the same input.

**The fork:**
- **Dedup required** → need a uniqueness check on the long URL → a secondary index → collision handling → complexity up.
- **One code per creation** → trivially independent → no coordination → simplest correct thing. *(Usually the right default for a first design.)*

---

## The tree

*Every leaf is tagged with the module it lands in. The diamond nodes are the clarifying questions — the forks.*

```mermaid
flowchart TD
    Seed["<b>Design a URL shortener</b><br/>it's a mapping, short → long"]

    Seed --> V1["verb: <b>create</b>"]
    Seed --> V2["verb: <b>resolve</b>"]

    V2 --> Q1{"Q1: do we track<br/>clicks?"}
    Q1 -->|"no — pure redirect"| Lean["read-heavy, cache hard<br/>[scalability]"]
    Q1 -->|"yes — analytics"| Async["capture clicks without slowing redirect<br/>→ message queue → stream → analytics<br/>[async]"]
    Async --> Code["redirect status 301 vs 302<br/>[networking] × [scalability] × [async]"]

    V1 --> Q2{"Q2: where does the<br/>code come from?"}
    Q2 -->|"one writer"| Counter["central counter / DB sequence<br/>simplest correct thing"]
    Q2 -->|"many writers"| Snow["mint without coordination<br/>Snowflake → base62<br/>[distributed-theory]"]
    Snow --> RYW["create-then-click must not 404<br/>read-your-write<br/>[distributed-theory]"]

    V1 --> Map["the mapping lives where?<br/>KV store → shard by short code<br/>[database]"]
    Map --> CH["random codes spread evenly<br/>consistent hashing on node churn<br/>[database]"]

    Seed --> Life["link lives in a tweet forever<br/>→ availability &gt; consistency<br/>[resiliency]"]
    Life --> Cache{"Q3: immutable?"}
    Cache -->|"yes"| Immut["cache forever, no invalidation<br/>[scalability]"]
    Cache -->|"no"| Inval["invalidation → hard<br/>[scalability]"]

    Seed --> Abuse{"Q4: who can create?"}
    Abuse -->|"anyone"| Rate["rate-limit creation (token bucket)<br/>[resiliency]"]

    Seed --> Dedup{"Q5: dedup identical URLs?"}
    Dedup -->|"no — one code per create"| Simple["no coordination<br/>simplest correct thing"]
    Dedup -->|"yes"| Uniq["secondary index on long URL<br/>collision handling<br/>[distributed-theory]"]
```

---

## Branch → module cross-map

| HLD module | Where the tree touched it |
|---|---|
| **networking-foundations** | 301 vs 302 redirect semantics (Thought 4) |
| **scalability-building-blocks** | read-heavy → aggressive cache; immutability → no invalidation (Thoughts 1, 3) |
| **database-architectures-storage-partitioning** | KV store choice, shard by short code, consistent hashing (Thought 6) |
| **distributed-systems-theory** | Snowflake ID minting, read-your-write, dedup vs no-coordination (Thoughts 2, 7) |
| **asynchronous-processing** | click analytics off the hot path (Thought 1) |
| **resiliency-reliability-observability** | availability > consistency, rate limiting abuse (Thoughts 3, 5) |

All six modules — reached from a three-word prompt, by observation, not recall.

---

## The collapse: tree → diagram

The whole trick is that the *diagram is the conclusion of the tree, not its start*. Once the branches above are decided (assume: analytics = yes, many writers, immutable, rate-limited, no dedup), the final architecture is just the tree collapsed into boxes:

```mermaid
flowchart LR
    User["User"] --> CDN["CDN"]
    CDN --> LB["Load Balancer"]
    LB --> App["URL Service"]
    App --> Cache[("Redis Cache")]
    App --> KV[("Key-Value Store<br/>(sharded by short code)")]
    App --> Queue[("Message Queue (Kafka)")]
    Queue --> Analytics[("Click Analytics")]
    App --> ID["ID Minting (Snowflake)"]
```

Every box in that diagram exists *because* a branch of the tree required it. That is the difference between "I recalled a diagram" and "I grew a diagram".

---

## Rote traps to avoid (the anti-checklist)

- ❌ Opening with "What's the read/write ratio?" — ask "do we track clicks?" and let the ratio *fall out*.
- ❌ "We'll use Kafka for analytics" before establishing that analytics is even wanted.
- ❌ "Shard by short code using consistent hashing" before noticing the code is already random (that *is* the reason it shards well).
- ❌ Naming Redis/Postgres before you've said what the data *is* and how it's *accessed*.
