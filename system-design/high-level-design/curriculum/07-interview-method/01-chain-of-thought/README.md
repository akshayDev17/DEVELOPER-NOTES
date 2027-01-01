# HLD 17 · The HLD Interview Chain of Thought

> **Module question:** What exact sequence of questions and artifacts takes an engineer from an unfamiliar HLD prompt to a defended design in 45 minutes, and how does each step stay honest about its numbers and claims?
> **Cross-cutting threads:** Failure modes · Tradeoff ledger
> **Domain spine:** The concert-ticketing platform: the event page (read-heavy), seat inventory, orders, payments, notifications, search. Its size and traffic are our own assumptions, labelled as such.
> **Prerequisites:** Modules 1 to 16, which supply the vocabulary each step borrows. [1 Network Protocols](../../00-networking-foundations/01-network-protocols/README.md) · [2 Communication Paradigms](../../00-networking-foundations/02-communication-paradigms/README.md) · [3 Edge Infrastructure](../../00-networking-foundations/03-edge-infrastructure/README.md) · [4 Load Balancing](../../01-scalability-building-blocks/02-load-balancing/README.md) · [5 Distributed Caching](../../01-scalability-building-blocks/03-distributed-caching/README.md) · [6 Storage Engines](../../02-database-architectures-storage-partitioning/02-storage-engines/README.md) · [7 Database Types](../../02-database-architectures-storage-partitioning/03-database-types/README.md) · [8 Scaling and Partitioning](../../02-database-architectures-storage-partitioning/04-scaling-partitioning/README.md) · [9 Fundamental Theorems](../../03-distributed-systems-theory/01-fundamental-theorems/README.md) · [10 Consistency Models](../../03-distributed-systems-theory/02-consistency-models/README.md) · [11 Distributed Transactions and Consensus](../../03-distributed-systems-theory/03-distributed-transactions-consensus/README.md) · [12 Message Brokers](../../04-asynchronous-processing/01-message-brokers/README.md) · [13 Delivery Semantics](../../04-asynchronous-processing/02-delivery-semantics/README.md) · [14 Event-Driven Patterns](../../04-asynchronous-processing/03-event-driven-patterns/README.md) · [15 Resilience Patterns](../../05-resiliency-reliability-observability/01-resilience-patterns/README.md) · [16 Telemetry and Observability](../../05-resiliency-reliability-observability/02-telemetry-observability/README.md)
> **Runnable code:** None. This module has no `code/` folder and no demo; every derived number is shown with its arithmetic in the text, except the sums of the Zipf table, which are shown by hand for one row and computed by a script kept outside the repository for the others.

This is the procedure that the next four modules ([news feed](../02-news-feed/README.md), [ticket booking](../03-ticket-booking/README.md), [ride dispatch](../04-ride-dispatch/README.md), [observability platform](../05-observability-platform/README.md)) walk four different problems through. It owns three things the rest of the course reuses: the interview procedure, the estimation numbers (powers, time constants, the latency table), and the disaster-path question that every step carries. It does not re-teach a building block; each step names the module that does. Numbers such as 5 or 16 in a vocabulary line are the course-wide module numbers of the Prerequisites list.

Terms used without further explanation: **DAU** daily active users; **QPS** queries (requests) per second; **TTL** time to live; **SPOF** single point of failure; **SLI** and **SLO** service level indicator and objective (module 16 owns them); **p99** the 99th percentile; **ADR** architecture decision record, a short note of context, decision and consequence; **origin** the servers behind an edge cache; **egress** bytes leaving a server or link; **shard** one partition of a partitioned store; **SSD** and **NVMe** flash storage devices; **Zippy** the slide's name for its compression routine; **(ours)** a figure this course invented.

---

## Contents

* [Opening scene](#opening-scene--the-on-sale-sized-from-an-average-day)
* [1. The chain at a glance](#1-the-chain-at-a-glance)
* [2. The seven steps](#2-the-seven-steps): [Frame](#step-1-frame) · [Size](#step-2-size) · [Contract](#step-3-contract) · [Sketch](#step-4-sketch) · [Attack](#step-5-attack) · [Break](#step-6-break) · [Defend](#step-7-defend)
* [3. The estimation toolkit](#3-the-estimation-toolkit)
* [4. Keeping your own answer honest](#4-keeping-your-own-answer-honest)
* [Failure modes](#failure-modes)
* [Worked example: the ticketing platform through the chain](#worked-example-the-ticketing-platform-through-the-chain)
* [Design exercise](#design-exercise)
* [Where the literature disagrees](#where-the-literature-disagrees)
* [Sources](#sources)

---

## Opening scene — the on-sale sized from an average day

The platform's team sizes its first big on-sale in one meeting. Two million daily users each open about ten event pages a day: twenty million page views, about 230 requests a second. Two app servers, one cache, one database. "Comfortable," says the sheet.

The sheet has a network line copied from a latency table: moving a megabyte over a gigabit link takes ten microseconds. The real figure is eight milliseconds, eight hundred times more. Nothing on the sheet says which of its numbers were measured, which were computed and which were guesses, so nobody can tell that this one is wrong.

On Saturday at 10:00 a million fans arrive within ten minutes. Each keeps the seat map open for about five minutes and refreshes it every five seconds. Half a million are present at once, so the seat map is read 100,000 times a second: 432 times the average request rate the sheet was built on.

Then the payment provider slows from two seconds to twenty per call. Holds and payments share one pool of workers; every payment now holds a worker ten times longer, the workers run out, and every hold call starts timing out. Phones retry three times each, so the load on the hold service is four times what it was. Holds last ten minutes, so ten minutes later the holds taken in the first burst expire in a burst, and the fans who were refused come back all at once.

The postmortem finds the arithmetic right everywhere except the copied network line. Every load number was an average, nobody asked what happens when the provider is slow, and the sheet gave no way to tell a known number from an invented one.

> **Failure mode (the module in one line):** designing from the happy path and unlabelled numbers, so the first real burst or failure finds the one assumption nobody checked.

---

## 1. The chain at a glance

The chain has seven steps. Each asks one question, ends in an artifact you can show on the whiteboard (some artifacts have parts), and carries one **disaster-path question**, because the rule of this chain is to design for failure, not the happy path. The **done-when** test says what finished means for each artifact; the minutes are the limit. If the budget runs out first, say aloud what is unfinished and use the cut order below.

| # | Step | Question | Artifact | Minutes (of which disaster path) | Clock |
| :-: | :--- | :--- | :--- | :-: | :-: |
| 1 | **Frame** | What am I building, for whom, and what may never be violated? | Requirements sheet and survival list | 5 (1) | 0–5 |
| 2 | **Size** | How big is the worst minute, and which numbers bind? | Estimation card | 5 (1) | 5–10 |
| 3 | **Contract** | Which nouns, which calls, which keys, how often? | Entities, API, access-pattern table | 5 (1) | 10–15 |
| 4 | **Sketch** | Which boxes does a request cross, and who owns each piece of state? | One diagram with labelled arrows and stores | 8 (1) | 15–23 |
| 5 | **Attack** | How does the design survive the number that binds? | Deep dive with a flip value | 10 (3) | 23–33 |
| 6 | **Break** | What fails first, what does the user see, how do we know? | Failure-walk table | 7 (7) | 33–40 |
| 7 | **Defend** | What did I trade away, what changes at 10×, how will we know it is wrong? | Ledger, 10× note, assumption list | 5 (1) | 40–45 |

**Derived:** the budgets sum to 5 + 5 + 5 + 8 + 10 + 7 + 5 = 45 minutes; the disaster-path minutes sum to 1 + 1 + 1 + 1 + 3 + 7 + 1 = 15, one third of the clock. For a loop of T minutes scale each budget by T ÷ 45: at 30 minutes the budgets are 3.3, 3.3, 3.3, 5.3, 6.7, 4.7, 3.3; at 60 minutes, 6.7, 6.7, 6.7, 10.7, 13.3, 9.3, 6.7.

```mermaid
flowchart LR
    P["Unfamiliar prompt"] --> F1["1 Frame<br/>requirements sheet<br/>and survival list"]
    F1 --> S2["2 Size<br/>estimation card and<br/>binding constraint"]
    S2 --> C3["3 Contract<br/>entities, API,<br/>access-pattern table"]
    C3 --> K4["4 Sketch<br/>one diagram,<br/>labelled arrows"]
    K4 --> A5["5 Attack<br/>deep dive on the<br/>binding number"]
    A5 --> B6["6 Break<br/>failure walk"]
    B6 --> D7["7 Defend<br/>ledger, 10x note,<br/>assumption list"]
    A5 -.->|"a number contradicts the design"| S2
    B6 -.->|"a failure has no answer"| K4
```

Each artifact feeds the next, and later steps reuse earlier ones. The access-pattern table (step 3) uses the rates from the estimation card (step 2); every box in the diagram (step 4) must trace to a row of the card or of that table; the deep dive (step 5) attacks the number the card named; the failure walk (step 6) crosses out the boxes of the diagram. A step that cannot be filled in from the one before it means an earlier artifact is wrong: go back, as the dotted arrows show.

A step back to an earlier artifact (the dotted arrows) is paid for from the budget of the step you are in.

**When you are behind.** Shrink in this order, from the top.

| Order | Step | Shrink it to |
| :-: | :--- | :--- |
| 1 | Defend | three ledger lines and the flip values of the assumptions that bind |
| 2 | Contract | the two calls that carry the core action, each with its key |
| 3 | Sketch | the critical path only |
| 4 | Frame | the core action and the invariants |
| 5 | Attack | one mechanism, its capacity against the binding number, and the invariant; the rejected alternative in one sentence |
| 6 | Size | the binding-constraint lines and the numbers they divide |

Never cut: the binding-constraint lines (step 2), and the failure walk of the three most critical boxes (step 6), which may shrink to those three but is not skipped.

### Rules people get wrong

* **"The chain is a script to recite."** It is a set of questions. When the interviewer redirects, finish the current artifact in one sentence and say which step you are returning to.
* **"Estimate everything up front."** Compute the numbers that choose between designs. Dean's own framing is that the skill is estimating the performance of a design "without actually having to build it" (`dean2009designs`), and one published procedure advises telling the interviewer you will "skip on estimations upfront" and "do math while designing when/if necessary" (`hellointerview2026delivery`). Size is a step so the binding number is named early; if the interviewer prefers just-in-time arithmetic, build the same card at the first decision it would change.
* **"Failure comes last."** In this chain every step asks its disaster-path question; step 6 is where the answers are walked together.

> **Tradeoff (the ledger entry):** a fixed seven-step order costs flexibility when the interviewer leads the conversation; accepted because a default order you can leave and rejoin is cheaper than inventing structure under time pressure.

---

## 2. The seven steps

Each step is a card: question, artifact, done-when, time, disaster-path question, vocabulary. Vocabulary links point to the module that owns the idea; this module does not re-teach it.

### Step 1: Frame

| | |
| :--- | :--- |
| **Question** | What am I building, for whom, and what may never be violated? |
| **Artifact** | **Requirements sheet:** 3 to 5 functional requirements as *actor verb object*; the **core action** (the write, or the short run of writes, whose correctness defines the product); non-functional requirements each written as a measurement, a threshold and a window; an out-of-scope list; the **sphere**, the group in the sphere table of step 2 that the prompt belongs to. Plus the **survival list**: *invariants* that must hold in the worst failure, and *degradable* behaviours allowed to be stale, slow or dropped. |
| **Done when** | The interviewer has confirmed or corrected the sheet; every non-functional requirement has a number, a unit and a window, written down even when it is only an assumption, which then carries the label *assumption*; the survival list has at least one invariant. |
| **Time** | 5 min, 1 of them on the disaster path. Clock 0–5. |
| **Disaster-path question** | Which behaviours must survive the worst failure, and which may degrade? |
| **Vocabulary from** | [16 Telemetry and Observability](../../05-resiliency-reliability-observability/02-telemetry-observability/README.md) (SLI, SLO); [9 Fundamental Theorems](../../03-distributed-systems-theory/01-fundamental-theorems/README.md) and [10 Consistency Models](../../03-distributed-systems-theory/02-consistency-models/README.md) (what you give up when consistency or availability must yield) |

**Writing a non-functional requirement.** Module 16 owns this: an SLO is "a target value or range of values for a service level that is measured by an SLI", with the natural shape *SLI ≤ target* (`jones2017slo`). Write latency as a percentile, not a mean: the same source states a preference for percentiles because an average "can obscure these tail latencies" (`jones2017slo`). "Fast" is not a requirement. "The 99th-percentile latency of seat-map reads, per minute, is at most 300 ms" is.

**Common mistakes**

* listing features instead of verbs and invariants
* adjectives as requirements ("scalable", "low latency")
* a latency target with no percentile and no window
* no survival list: the design has nothing to protect when it fails

> **Tradeoff (the ledger entry):** five minutes of scoping costs five minutes of design; accepted because a good design for the wrong problem cannot be repaired later in the hour.

### Step 2: Size

| | |
| :--- | :--- |
| **Question** | How big is the worst minute, and which numbers bind? |
| **Artifact** | **Estimation card:** a table of quantity, value, label (**given**, **derived**, **assumption**), and the arithmetic or source. Its last lines: the **worst-minute row** (the rate of the busiest minute of the worst day, in per-second units, retries included) and each **binding constraint**, written "the design is shaped by ___ because ___ is ___× ___" (the average, a capacity or a per-row limit). A prompt can bind in more than one box; write one line per box. A number **binds** when the simplest design cannot carry it: the load divided by what one box, row or link can do exceeds 1, or the load is at least ten times the average the simple design assumed (a rule of thumb, ours). |
| **Done when** | Every number carries a label and a unit (for example bytes or bits, per second or per day); one sanity check passes (two independent routes within a factor of 3, or a physical bound); each binding constraint is named with the ratio that makes it binding. |
| **Time** | 5 min, 1 on the disaster path. Clock 5–10. |
| **Disaster-path question** | What is the load in the worst minute: the peak, the retries, and the burst that other people's failures cause, not the average day? |
| **Vocabulary from** | [5 Distributed Caching](../../01-scalability-building-blocks/03-distributed-caching/README.md), [8 Scaling and Partitioning](../../02-database-architectures-storage-partitioning/04-scaling-partitioning/README.md), [12 Message Brokers](../../04-asynchronous-processing/01-message-brokers/README.md); the formulas are in [the estimation toolkit](#3-the-estimation-toolkit) |

**First hypotheses by sphere.** A sphere is a row of the table below: a family of problems that tend to bind on the same quantity. These are guesses to be falsified by the first number, not facts; the next four modules test four of them: by their titles, news feed tests social and feed, ticket booking tests e-commerce and high throughput, ride dispatch tests geolocation and logistics, and the observability platform tests infrastructure and telemetry.

| Sphere | What probably binds | First number to compute | The characteristic disaster |
| :--- | :--- | :--- | :--- |
| Social and feed | read fan-out of one write | follower count × posts per day | one celebrity post (hot key) |
| Streaming and media | egress and large-object storage | bytes per view × views | cold edge caches send everything to origin |
| Storage and search | volume, index size, metadata operations | 5-year bytes × replicas | a hot prefix or partition |
| Messaging and collaboration | concurrent connections, per-recipient fan-out | arrival rate × session length | reconnect storm after an outage |
| Geolocation and logistics | location-update write rate, hot cells | actors ÷ update interval | a dense downtown cell |
| E-commerce and high throughput | contention on hot rows and shards, correctness of money | attempts per second per row and per shard | double sale, duplicate charge |
| Infrastructure and telemetry | ingest rate and cardinality | events per second at incident peak | load that rises when *customers'* systems fail |

The last row's disaster is this chain's standing example of correlated load: a logging provider whose client has an outage at 3 a.m. receives a barrage of that client's error logs at the moment the client most needs them. Ask of any system: **is my load correlated with other people's failures?** If yes, the worst minute is set by their worst minute, not by your average day.

**Common mistakes**

* sizing from the average only
* computing every number in the toolkit instead of the ones that choose between designs (a row that does not bind earns one line saying so)
* unit slips: bits against bytes, 2^10 against 10^3, per day against per second
* quoting a famous constant with no label and no way to check it

> **Tradeoff (the ledger entry):** naming the binding numbers costs the breadth of a full capacity plan; accepted because the interview rewards the number that changes the design over the table that changes nothing.

### Step 3: Contract

| | |
| :--- | :--- |
| **Question** | Which nouns, which calls, which keys, how often? |
| **Artifact** | Entity list; 3 to 6 API calls (name, request and response essentials); the **access-pattern table**: operation, read or write, key, rate from the card (the nominal rate, and the storm rate where it differs), consistency needed, idempotent or not. |
| **Done when** | Every functional requirement maps to a call; every call has a row with a key and a rate; every write is either naturally idempotent or carries an idempotency key; the core action's invariant is stated as a condition on one key. |
| **Time** | 5 min, 1 on the disaster path. Clock 10–15. |
| **Disaster-path question** | If this call times out, can the caller retry without a second effect, and what does the caller see during the worst failure? |
| **Vocabulary from** | [2 Communication Paradigms](../../00-networking-foundations/02-communication-paradigms/README.md), [7 Database Types](../../02-database-architectures-storage-partitioning/03-database-types/README.md), [13 Delivery Semantics](../../04-asynchronous-processing/02-delivery-semantics/README.md), [10 Consistency Models](../../03-distributed-systems-theory/02-consistency-models/README.md) |

**Common mistakes**

* a schema before the access patterns
* tables with every column listed and no key
* a payment or booking call that is not safe to retry
* an API that mixes the read model and the write model with no reason

> **Tradeoff (the ledger entry):** declaring keys and idempotency up front costs time before any box is drawn; accepted because the key decides the partitioning and the idempotency decides what a retry does, and both are expensive to change after the diagram is agreed.

### Step 4: Sketch

| | |
| :--- | :--- |
| **Question** | Which boxes does a request cross, and who owns each piece of state? |
| **Artifact** | One diagram. Each arrow is labelled synchronous or asynchronous; each store names its owning service, its family and a one-line reason from the access-pattern table; the write path and the read path are each traced once aloud, with the card's numbers on the arrows that matter. |
| **Done when** | Every functional requirement is a path on the diagram; every store has exactly one owner; every box is justified by a requirement, a row of the card or a row of the table (a box that cannot be is deleted); the interviewer agrees the picture matches the prompt. |
| **Time** | 8 min, 1 on the disaster path. Clock 15–23. |
| **Disaster-path question** | Cross out each box in turn: what does the user see, and is any box a single point of failure? |
| **Vocabulary from** | [3 Edge Infrastructure](../../00-networking-foundations/03-edge-infrastructure/README.md), [4 Load Balancing](../../01-scalability-building-blocks/02-load-balancing/README.md), [5 Distributed Caching](../../01-scalability-building-blocks/03-distributed-caching/README.md), [12 Message Brokers](../../04-asynchronous-processing/01-message-brokers/README.md) |

**Common mistakes**

* naming technologies before the flow of a request is clear
* one service per noun, or one shared database under every service
* every arrow synchronous
* a read path that skips the edge and the cache
* boxes with no number behind them

> **Tradeoff (the ledger entry):** deleting boxes that no number justifies costs apparent completeness; accepted because every extra box is another thing to fail and another thing to defend.

### Step 5: Attack

| | |
| :--- | :--- |
| **Question** | How does the design survive the number that binds? |
| **Artifact** | **Deep dive on a binding constraint,** chosen by the card, not by taste, and among several the one that step 4 has not already answered with a standard building block: the problem as a number; at least two candidate mechanisms with their costs; the choice with its **flip value** (the value of one assumption at which a different choice wins); how the core action's invariant holds under concurrent callers, duplicate requests and a crash between two writes. |
| **Done when** | The chosen mechanism's capacity (labelled) exceeds the binding number with stated headroom; one alternative is rejected with a number-based reason; one assumption is flagged with its flip value; the invariant is argued for all three cases. |
| **Time** | 10 min, 3 on the disaster path. Clock 23–33. |
| **Disaster-path question** | Crash this mechanism between its two writes and replay the request: what state remains, and who notices? |
| **Vocabulary from** | [11 Distributed Transactions and Consensus](../../03-distributed-systems-theory/03-distributed-transactions-consensus/README.md), [13 Delivery Semantics](../../04-asynchronous-processing/02-delivery-semantics/README.md), [14 Event-Driven Patterns](../../04-asynchronous-processing/03-event-driven-patterns/README.md), [8 Scaling and Partitioning](../../02-database-architectures-storage-partitioning/04-scaling-partitioning/README.md) (hot shards) |

**Common mistakes**

* deep-diving what you know instead of what binds
* a product name in place of a capacity ("use Kafka")
* "exactly once" with no idempotency key behind it
* a partition key that sends the whole hot event to one shard

> **Tradeoff (the ledger entry):** spending ten minutes on one mechanism costs breadth across the other boxes; accepted because a design is only as defensible as the part that carries the binding load.

### Step 6: Break

| | |
| :--- | :--- |
| **Question** | What fails first, what does the user see, how do we know? |
| **Artifact** | **Failure-walk table,** one row per scenario: what fails, its **blast radius** (what else stops), containment, degraded behaviour, the detection signal, and the recovery with its rate and its **replay hazard** (what goes wrong if the recovery repeats work). At least three scenarios, taken from the survival list and the boxes crossed out in step 4, including one in which the load rises (retry amplification, or another party's incident). |
| **Done when** | Every box crossed out in step 4 has a row or is named as an accepted risk; every row names the signal that moves, so the failure is not silent; the step 1 invariants hold in every row; every recovery has a rate (backlog ÷ drain rate), or is stated to need none because no state accumulates. |
| **Time** | 7 min, all 7 on the disaster path. Clock 33–40. |
| **Disaster-path question** | Pick the worst plausible day: what is the load, what fails first, and what does the system refuse to do? |
| **Vocabulary from** | [15 Resilience Patterns](../../05-resiliency-reliability-observability/01-resilience-patterns/README.md), [16 Telemetry and Observability](../../05-resiliency-reliability-observability/02-telemetry-observability/README.md), [9 Fundamental Theorems](../../03-distributed-systems-theory/01-fundamental-theorems/README.md) |

**Scenario generators.** Take at least three that apply to the boxes you drew; the last column is the arithmetic, and [the estimation toolkit](#3-the-estimation-toolkit) has the formulas.

| Generator | Ask | Arithmetic |
| :--- | :--- | :--- |
| A slow dependency | Calls take 10× longer: how many are in flight? | in flight = rate × latency (Little's law) |
| Retry amplification | Every failed call is retried r times: what is the offered load? | (1 + r) × first-attempt load |
| Synchronized expiry or restart | Do many timers or caches expire in the same second? | count expiring ÷ spread window |
| Another party's incident | Does their failure become your burst? | their failure rate × the requests each failure sends you |
| A partition | Which side may still write, and what diverges? | modules 9 and 10 |
| Recovery | After the outage, can the backlog drain? | drain time = Q ÷ (μ − λ), needs μ > λ |

Here Q is the backlog, μ the rate the system can process and λ the rate at which new work arrives; Q shrinks at μ − λ per second, so if μ ≤ λ it never empties. Availability targets are arithmetic too: 99.99% of a 365-day year (525,600 minutes) allows 0.0001 × 525,600 = 52.56 minutes of downtime.

**Common mistakes**

* "add replicas" as the only answer
* forgetting the load that arrives *after* recovery
* a failure row with no detection signal
* a retry policy with no budget

> **Tradeoff (the ledger entry):** seven minutes on the failure walk costs depth on the happy path; accepted because the happy path is the part every candidate draws, and the failure walk is the part that shows whether the design survives contact.

### Step 7: Defend

| | |
| :--- | :--- |
| **Question** | What did I trade away, what changes at 10×, how will we know it is wrong? |
| **Artifact** | A ledger of at most five lines, each "decision costs X; accepted because Y"; one **10× note** naming the first number to move and the first box to break; the **assumption list** with each flip value; at least one SLI per invariant. |
| **Done when** | Every ledger line names a cost; the 10× note names the first thing to break; every assumed number that changes a decision is on the list with its flip value; no invariant lacks a signal. |
| **Time** | 5 min, 1 on the disaster path. Clock 40–45. |
| **Disaster-path question** | What is the one failure I chose not to handle, and who is told when it happens? |
| **Vocabulary from** | [16 Telemetry and Observability](../../05-resiliency-reliability-observability/02-telemetry-observability/README.md) |

**Common mistakes**

* a summary that restates the diagram
* a ledger line with no cost in it
* "future work" in place of a decision
* ending on a list of technologies

> **Tradeoff (the ledger entry):** publishing the assumption list costs looking less certain; accepted because the interviewer can only correct a number you have exposed.

---

## 3. The estimation toolkit

Every constant is **given** (attributed to a fetched source) or **derived** (the arithmetic is shown). Anything else is an **assumption**, and the worked example labels it so. In the room, a number the interviewer states also counts as given, as the next section says.

```mermaid
flowchart TD
    DAU["DAU x actions per user per day"] --> AVG["average QPS = per day / 86,400"]
    AVG --> PK["peak QPS = peak factor x average"]
    PK --> RT["worst-minute rate = peak x (1 + retries)"]
    PK --> BW["bandwidth = QPS x bytes x 8"]
    PK --> CONC["concurrency = arrival rate x time in system"]
    W["writes per day x bytes"] --> ST["5-year storage = x 365 x 5 x replicas"]
    U["unique items read per window"] --> CA["cache = hot fraction x unique bytes"]
```

### Constants

| Constant | Value | Label | Basis |
| :--- | :--- | :--- | :--- |
| Bits per byte | 8 | **given** | NIST's reference page lists "1 B = 2^3 bit = 8 bit" (`iec60027binary`) |
| kilo, mega, giga, tera, peta | 10^3, 10^6, 10^9, 10^12, 10^15 | **given** | SI prefixes, Table 7 (`bipm2019si`) |
| kibi, mebi, gibi, tebi, pebi | 2^10, 2^20, 2^30, 2^40, 2^50 | **given** | IEC binary prefixes (`iec60027binary`) |
| Seconds per day | 86,400 | **given** | "1 d = 24 h = 86 400 s" (`bipm2019si`); also 24 × 3,600 |
| Seconds per 30-day month | 2,592,000 | **derived** | 30 × 86,400 |
| Seconds per 365-day year | 31,536,000 | **derived** | 365 × 86,400; π × 10^7 = 31,415,927 is 0.38% lower, so "a year is about π × 10^7 seconds" is good enough |
| Speed of light in vacuum | 299,792,458 m/s | **given** | `bipm2019si` |
| 1 Gbps in bytes per second | 125 MB/s | **derived** | 10^9 bit/s ÷ 8 bit per byte |
| Default replicas in one large file system | 3 | **given** (for that system only) | "By default, we store three replicas" (`ghemawat2003gfs`); we use 3 as a storage multiplier by choice |

**Decimal against binary.** 2^10 is 1,024, not 1,000, so the two systems of prefixes drift apart as the exponent grows. **Derived:** 2^10 ÷ 10^3 = 1.024 (2.4% high), 2^20 ÷ 10^6 = 1.049 (4.9%), 2^30 ÷ 10^9 = 1.074 (7.4%), 2^40 ÷ 10^12 = 1.100 (10.0%), 2^50 ÷ 10^15 = 1.126 (12.6%). In an estimate use decimal for bytes and for bits per second, say so, and never write "KB = 2^10". NIST's page records that when discussing computer memory most manufacturers use megabyte for 2^20 bytes, that storage-device manufacturers usually mean 1,000,000 bytes, and that "all telecommunications engineers" use megabit per second for 10^6 bit/s (`iec60027binary`).

**Rounding a day to 10^5 seconds.** 10^5 is 15.7% above 86,400, so any QPS computed with it is 13.6% too low (86,400 ÷ 10^5 = 0.864). That is fine when the answer's error band is a factor of two, and wrong when you are about to compare two numbers within 20% of each other.

### Formulas

| Quantity | Formula | Notes |
| :--- | :--- | :--- |
| Average QPS | DAU × actions per user per day ÷ 86,400 | DAU is daily active users |
| Peak factor p | (share of one cycle's traffic in the busiest window) ÷ (window length ÷ cycle length) | the cycle is a day for daily traffic and 2 s in the toy case below; derive it from the shape you assume; do not quote "2 to 3×" |
| Peak QPS | p × average QPS | p assumes traffic is uniform inside its window; take the window as short as you can justify, one minute for the worst minute |
| Worst-minute rate | peak QPS × (1 + r) | the offered load of the busiest minute in per-second units, retries included; r retries per failed call, all failing; r is an assumption |
| Concurrency | L = λ × W | λ arrival rate, W mean time in the system |
| Bandwidth | QPS × bytes per response × 8 | bits per second; compare with link capacity in bit/s |
| Storage, flat | records per day × bytes × 365 × 5 × replicas | assumes a constant daily rate and a five-year horizon |
| Storage, growing | first-year volume × ((1 + g)^5 − 1) ÷ g | g is yearly growth; year k is the first year × (1 + g)^(k−1), summed |
| Cache size | hot fraction × unique bytes read in the window | skew decides the hot fraction, see below |
| Drain time | Q ÷ (μ − λ) | needs μ > λ |

**Deriving a peak factor.** If 50% of a day's traffic arrives in the busiest 4 hours, p = 0.5 ÷ (4 ÷ 24) = **3**. The SRE book gives a toy case: a system serving 200 requests/s in even seconds and none in odd seconds has the same average as one serving 100 constantly, but "an instantaneous load that is twice as large as the average one" (`jones2017slo`). Here the cycle is 2 s and all its traffic arrives in half of it, so p = 1 ÷ (1 ÷ 2) = **2**, which is also 200 ÷ 100. A one-off event is far above both: in the worked example the seat-map read rate is 432× the average page-view rate.

**Little's law.** L = λW holds for the long-run averages of a queueing system under the conditions in the original proof: finite means, strictly stationary processes and an arrival process that is metrically transitive with nonzero mean (`little1961law`). Its author later showed a sample-path form: for a system observed over an interval that is empty at the start and at the end, L = λW holds exactly, and stationarity is not required (`little2011law`). In that form L, λ and W are averages over the whole interval, not instantaneous values. An on-sale is not stationary, but it starts and ends empty, so the second form applies to its whole duration. For the plateau of an arrival burst, count directly: if arrivals come at a constant rate λ and each person stays W seconds, the number present after the first W seconds is the arrivals of the last W seconds, λ × W.

**Storage with growth.** At g = 30% a year the five-year factor is (1.3^5 − 1) ÷ 0.3 = 9.04 against 5 for a flat rate (9.04 ÷ 5 = 1.81× larger); at g = 50% it is 13.19 (13.19 ÷ 5 = 2.64×). A flat five-year number silently assumes zero growth.

**Cache sizing and skew.** "Cache 20% of the data to serve 80% of the traffic" holds only for one particular skew. Web-proxy request popularity does not follow Zipf's law exactly but "a Zipf-like distribution with the exponent varying from trace to trace" (`breslau1999zipf`). Take that form, P(rank i) ∝ 1 ÷ i^α over N items, so the share of requests going to the k most popular items is (1^-α + 2^-α + … + k^-α) ÷ (1^-α + 2^-α + … + N^-α). **Derived** by direct summation (a script kept outside the repository) for N = 10^6 items; N and α are assumptions (ours). The share equals the hit ratio of a cache that already holds exactly those k items, when all items are the same size, references are independent and first-touch misses are ignored:

| α | share of requests to the top 20% of items | share to the top 1% |
| :-: | :-: | :-: |
| 0.6 | 52.4% | 15.6% |
| 0.8 | 70.8% | 36.2% |
| 1.0 | 88.8% | 68.0% |
| 1.2 | 97.7% | 91.0% |

A hand check for α = 1, where the sum of 1 ÷ i up to k is about ln k + 0.5772 (0.5772 is the Euler–Mascheroni constant): the full sum for 10^6 items is 14.393; the top 20% (k = 200,000) is 12.783, a share of 88.8%; the top 1% (k = 10,000) is 9.788, a share of 68.0%. The other rows use the same sums, computed by script. The top 20% reach 80% of requests at α ≈ 0.894 for this N; a different N moves that value. Read N as the number of unique items read in the window, so the table's "top 20%" is the hot fraction of the cache formula. Say which α you assumed and what hit ratio it implies. Size the cache from the **unique** bytes read in the window, not from the total bytes served: repeated reads of one item add traffic but not working set.

### The latency table

**Given.** The table below is the slide "Numbers Everyone Should Know" (slide 24 of `dean2009designs`). The rightmost column is the same row in Norvig's earlier table (`norvig2001teach`), where the row exists.

| Operation | ns | Human | Norvig's table |
| :--- | --: | :--- | :--- |
| L1 cache reference | 0.5 | 0.5 ns | 0.5 ns |
| Branch mispredict | 5 | 5 ns | 5 ns |
| L2 cache reference | 7 | 7 ns | 7 ns |
| Mutex lock/unlock | 25 | 25 ns | 25 ns |
| Main memory reference | 100 | 100 ns | 100 ns |
| Compress 1K bytes with Zippy | 3,000 | 3 µs | no row |
| Send 2K bytes over 1 Gbps network | 20,000 | 20 µs | 20,000 ns |
| Read 1 MB sequentially from memory | 250,000 | 250 µs | 250,000 ns |
| Round trip within same datacenter | 500,000 | 0.5 ms | no row |
| Disk seek | 10,000,000 | 10 ms | 8,000,000 ns ("fetch from new disk location (seek)") |
| Read 1 MB sequentially from disk | 20,000,000 | 20 ms | 20,000,000 ns |
| Send packet CA→Netherlands→CA | 150,000,000 | 150 ms | "send packet US to Europe and back", 150 ms |

Norvig's table also has "execute typical instruction", 1 ns, which Dean's does not. (The essay is dated 2001–2014; the table's numbers are from 2002 by the account quoted next.) Where the two tables share a row they agree, except the disk seek (8 ms against 10 ms); both predate current hardware: the page that plots the table over time notes that "all of Norvig's original numbers were from 2002" and extrapolates the rest by assumed hardware trends, while holding the same-datacenter round trip at 500,000 ns and the wide-area round trip at 150 ms (`scott2012latency`). Neither original source has an SSD or NVMe row.

**Derived.** Check the table by arithmetic, and use it only for orders of magnitude and ratios.

| Quantity | Value | Arithmetic |
| :--- | :--- | :--- |
| 1 MB over 1 Gbps | **8 ms** | 8 × 10^6 bit ÷ 10^9 bit/s = 8 × 10^-3 s (8.39 ms if the megabyte is 2^20 bytes) |
| 2K bytes over 1 Gbps | 16 µs | 2,000 B × 8 ÷ 10^9 = 16 µs (16.4 µs if 2K is 2,048 B); the table's 20 µs is that rounded up (1.25×). Scaling the row by 10^6 ÷ 2,000 = 500 gives 20 µs × 500 = 10 ms, which agrees with 8 ms to within the rounding |
| Memory bandwidth implied by "1 MB in 250 µs" | 4 GB/s | 10^6 B ÷ 250 µs |
| Disk bandwidth implied by "1 MB in 20 ms" | 50 MB/s | 10^6 B ÷ 20 ms |
| Random disk reads per second | 100 | 1 ÷ 10 ms |
| Same-datacenter round trip in memory references | 5,000 | 500 µs ÷ 100 ns |
| Wide-area round trip in same-datacenter round trips | 300 | 150 ms ÷ 500 µs |
| Disk seek in memory references | 100,000 | 10 ms ÷ 100 ns |
| A megabyte over 1 Gbps against a megabyte from memory | 32× | 8 ms ÷ 250 µs |
| Light-in-vacuum floor for a round trip over 9,000 km each way | 60.0 ms | 2 × 9,000 km ÷ 299,792 km/s; the distance is an assumption, and light in glass is slower, so the real floor is higher; 150 ms is 2.5× this floor |

**Dean's own use of the table.** The next three slides cost two designs for a page of 30 thumbnails (`dean2009designs`). Serial reads: 30 seeks × 10 ms + 30 × 256 KB ÷ 30 MB/s = 300 + 256 = 556 ms (562 ms if 256 KB is 262,144 B), which the slide rounds to 560 ms. Parallel reads: 10 ms + 256 KB ÷ 30 MB/s = 18.5 ms, which the slide gives as 18 ms. Both designs use the slide's own 30 MB/s disk rate, slower than the 50 MB/s the table implies, and the slide says the parallel figure "ignores variance, so really more like 30-60 ms, probably". The method is the lesson: price two designs with the table, then take the cheaper.

If you need an SSD or NVMe number, state the device bandwidth as an assumption and divide: at an assumed 3 GB/s, 1 MB takes 10^6 ÷ (3 × 10^9) = 333 µs.

### Rules people get wrong

* **"Send 1 MB over 1 Gbps takes 10 µs."** It takes 8 ms, 800 times more; the two source tables list 2K bytes at 20 µs. A megabyte over a gigabit link is slower than a megabyte from local memory, not faster.
* **"Peak is 2 to 3× the average."** Derive it from the daily shape; a one-off event is not part of the daily shape, so compute its rate directly (in the worked example the seat-map read rate is 432× the average page-view rate).
* **"Cache 20% of the daily read volume."** The 20% rule needs a stated skew, and the size comes from unique bytes, not bytes served.
* **"A kilobyte is 1,024 bytes."** In the SI prefixes it is 1,000; 1,024 is a kibibyte.
* **"The latency table is current."** Its CPU and memory values are from 2002, repeated in 2009 slides. Use ratios and orders of magnitude, and label any modern device number as an assumption.

> **Tradeoff (the ledger entry):** decimal prefixes and 86,400 in place of 10^5 cost a little mental arithmetic; accepted because a 13.6% error in a rate you are about to compare against a capacity is the difference between two nearly equal numbers and a wrong decision.

---

## 4. Keeping your own answer honest

The estimation card in step 2 is where honesty is enforced on derived numbers; the same rules apply to the numbers in your requirements sheet and to every claim you make aloud.

**Three labels, one propagation rule.**

* **Given:** a value attributed to a named source. In the room, "the interviewer said two million daily users"; in print, a published number whose source you can name.
* **Derived:** computed from labelled inputs, with the arithmetic available. A derived number is only as strong as its weakest input: if an input is an assumption, say "derived from my assumption of …".
* **Assumption:** a value you chose. Say it aloud with its flip value. A fourth state, *I do not know*, is not a label of its own: give the range you would use, and treat it as an assumption.

**Say it aloud.** Short spoken forms:

* "I am assuming two million daily users. If it is twenty million, every rate that comes from daily users is ten times higher, and I would recompute those rows before going on."
* "That is derived: twenty million views over 86,400 seconds is 231 a second."
* "I believe the default is three replicas; I am not certain. The design works with two or three."

**Telling an invented fact from a known one.** Run the tests that fit the number's label (Source for a given, Derivation for a derived, Second route and Physical bound for either); a *no* means the number is an assumption or wrong, and the first *no* names the repair. The fifth, Consequence, ranks which numbers are worth pinning down. A second route checks the arithmetic, not the inputs.

| Test | Question (for the first four, yes is a pass) | Example |
| :--- | :--- | :--- |
| Source | Can I say whose number it is? | "a famous table" is not a source; a named slide is |
| Derivation | Can I re-derive it from a labelled constant in a minute? | 1 MB × 8 ÷ 1 Gbps = 8 ms |
| Second route | Do two routes land within a factor of 3? (routes with different inputs test the inputs; the same inputs test only the arithmetic) | 8 ms by division and 10 ms by scaling the 2K row agree; "10 µs" agrees with neither |
| Physical bound | Does it stay inside a limit of the medium? | a 20 ms round trip over 9,000 km each way would beat the 60.0 ms light-in-vacuum floor (derived above), so it is wrong |
| Consequence (ranks effort) | If this were 10× off, would the design change? | if no, move on; if yes, pin it with the interviewer |

A claim about a named product ("this database does N writes a second") is known only if you can point to its documentation. Otherwise say "I believe …; if not, then …" and say what you would do in each case.

### Rules people get wrong

* **"Confidence reads as competence."** An unlabelled guess stated firmly is the one an interviewer cannot correct and a reviewer cannot trust.
* **"An assumption declared is an assumption defended."** Declaring it is half. The other half is its flip value: the value at which a different choice wins.
* **"Three significant figures show care."** 231.48 requests a second derived from a guessed 10 pages per user is false precision; round the number you say aloud to what the weakest input supports; the arithmetic column may keep the digits.
* **"A famous number is a given."** It is given only when you can name the source; a number can be famous and wrong, as the 10 µs row shows.

> **Tradeoff (the ledger entry):** labelling every number costs a few seconds per line and a less polished surface; accepted because a labelled estimate can be corrected in one sentence and an unlabelled one hides its error until production.

---

## Failure modes

The course codes are in the [Sources](#sources) Unsupported list: F1 single point of failure; F2 hot spot; F3 retry storm; F4 cascading failure; F5 split brain; F6 stale or lost write; F7 duplicate or lost message; F8 unbounded growth; F9 time and clock assumptions; F10 silent failure. These are failures *of the procedure*, and the step that catches each.

| Failure | Code | Caught at | Where it shows in this module |
| :--- | :-: | :--- | :--- |
| One unreplicated box nobody crossed out | F1 | step 4, 6 | the SPOF pass of step 4 |
| An average hides a hot key or hot row | F2 | step 2, 5 | 5,000 hold attempts a second land on one event's 60,000 rows |
| Retries not in the load model | F3 | step 2, 6 | worst-minute rate = peak × (1 + r) |
| A slow dependency exhausts the workers | F4 | step 6 | in flight = rate × latency |
| The design never asked what a partition does | F5 | step 6 | the partition generator |
| Two writers race on one record and one write is lost or stale | F6 | step 3, 5 | the core-action invariant: one conditional write per seat |
| A retried call has a second effect, or a message is dropped | F7 | step 3, 5 | idempotent or not, per call |
| A queue, log or table grows with no bound and no drain rate | F8 | step 2, 6 | the growth factor 1.81× at 30% a year; drain time Q ÷ (μ − λ) |
| An expiry or deadline computed on the wrong clock | F9 | step 5, 6 | hold expiry judged by the store, not the client |
| A wrong number nothing flags | F10 | step 2, 4 | the 10 µs row, and every unlabelled number |

---

## Worked example: the ticketing platform through the chain

The prompt: **"Design a concert-ticketing platform."** It is too large for 45 minutes, which the first step handles. Every number is labelled; invented sizes are **assumptions (ours)**. A **derived** number rests on the assumptions named in its last column, so it is only as firm as they are.

### 1 · Frame

* **Sphere:** e-commerce and high throughput. **Core action:** hold a seat. This is the write whose correctness defines the product: at most one fan holds a seat at a time. Payment is the step after it. **Out of scope:** search, the refund workflow, resale, notification content.
* **Functional requirements:** a fan views an event and its seat map; holds seats for a limited time (a hold is one seat; an order pays for exactly two holds, an assumption); pays; receives tickets.
* **Non-functional requirements (all assumption (ours)):** the 99th-percentile latency of seat-map reads, per minute, is at most 300 ms; in each minute 99% of seat-map responses are at most 2 s stale, the age measured from a seat changing state to the edge sending the response; in each minute the 99th-percentile latency of hold calls is at most 200 ms, a hold call counting as answered when it is accepted, rejected or told the fan is in line; the booking path is available 99.9% of a 30-day month, counted on hold calls only (payment availability is out of scope), where a minute is unavailable if fewer than 99% of its hold calls are answered, which allows 0.001 × 30 × 24 × 60 = **43.2 minutes** of downtime (derived).
* **Survival list.** *Invariants:* a seat has at most one holder (an active hold, a paying hold or a sale); a payment is captured only against holds marked paying. *Degradable:* notification delay, event images, seat-map freshness beyond 2 s, payment confirmation delay, a shard's sections being unavailable.
* **Disaster-path answer:** the worst failure is the payment provider slowing during an on-sale. The invariants must hold; holds may be extended and tickets may arrive late.

### 2 · Size

The card holds the numbers that exist before the design (demand, product rules, sizes); the numbers a design chooses (nodes, TTL, shard capacity, pool sizes) come in steps 4 to 6.

| # | Quantity | Value | Label | Arithmetic or basis | Rests on |
| :-: | :--- | :--- | :--- | :--- | :-: |
| A1 | Daily active users | 2,000,000 | assumption (ours) | invented platform size | |
| A2 | Event-page views per user per day | 10 | assumption (ours) | | |
| D1 | Event-page views per day | 20,000,000 | derived | A1 × A2 | A1, A2 |
| D2 | Average event-page rate | 231/s | derived | 20,000,000 ÷ 86,400 = 231.48 (86,400 given, `bipm2019si`) | A1, A2 |
| A3 | Share of daily views in the busiest 4 h | 50% | assumption (ours) | traffic uniform within those 4 h | |
| D3 | Peak factor; peak page rate | 3; 694/s | derived | 0.5 ÷ (4 ÷ 24) = 3; 231.48 × 3 = 694.4 | A1–A3 |
| A4 | Flagship on-sale: seats; fans; arrival window | 60,000; 1,000,000; 600 s | assumption (ours) | one event in one region; fans arrive at a constant rate, on top of the ordinary day of A1 to A3 | |
| A5 | Stay per fan | 300 s | assumption (ours) | every fan stays exactly this long, refreshing the seat map throughout, even after winning seats, to watch for released seats | |
| D4 | Arrival rate λ | 1,667/s | derived | 1,000,000 ÷ 600 | A4 |
| D5 | Fans present on the plateau | 500,000 | derived | the arrivals of the last 300 s, counted directly: 1,000,000 × 300 ÷ 600; the window (600 s) exceeds the stay (300 s), so a plateau exists; the count equals λ × W | A4, A5 |
| A6 | Seat-map refresh interval per fan | 5 s | assumption (ours) | refresh times spread evenly; a failed refresh is not retried before the next one | |
| D6 | Seat-map reads per second | **100,000** | derived | 500,000 ÷ 5 | A4–A6 |
| D7 | Seat-map reads against the average event-page rate | **432×** | derived | 100,000 ÷ 231.48; the sheet of the opening scene counted page views only, so this compares two different requests; against the peak page rate of 694 it is 144× | A1, A2, A4–A6 |
| A7 | Seat-map snapshot | 2 bits per seat | assumption (ours) | four states (free, held, paying, sold) need 2 bits; the client fetches the whole snapshot on every refresh and the seat numbering fixes each seat's slot; payload only, headers ignored | |
| D8 | Snapshot size | 15,000 B | derived | 60,000 × 2 ÷ 8 | A4, A7 |
| D9 | Egress if every read hits one origin | **12 Gbps** | derived | 100,000 × 15,000 B × 8 = 1.2 × 10^10 bit/s | A4–A7 |
| A8 | Hold attempts per fan, each a single-seat call made on arrival | 3 | assumption (ours) | made in the first seconds after arrival, the fan then watching the map | |
| D10 | Hold attempts per second over the window | **5,000** | derived | 1,000,000 × 3 ÷ 600 = 5,000; second route: 1,666.7 arrivals/s × 3 = 5,000 (it checks the arithmetic, not the inputs) | A4, A8 |
| D11 | Attempts per seat; share rejected | 50; 98% | derived | 3,000,000 ÷ 60,000; if no hold is ever released at most 60,000 succeed, so (3,000,000 − 60,000) ÷ 3,000,000 = 0.98 are rejected; releases lower the share | A4, A8 |
| D12 | Earliest time to hold every seat | 12 s | derived | 60,000 ÷ 5,000, if every attempt succeeded | A4, A8 |
| A9 | Extra automatic retries after a timed-out call | 3 | assumption (ours) | on top of A8; a timeout can come from any cause (the shared pool of the opening scene is gone in this design) | |
| D13 | Hold attempts per second in a retry storm | 20,000 | derived | 5,000 × (1 + 3), every attempt failing | A4, A8, A9 |
| A10 | Holds (seats) per order | exactly 2 | assumption (ours) | a fan's order uses two holds won by that fan's own attempts | |
| A11 | Hold lifetime; holders pay at a constant rate across it, whether or not still browsing | 600 s | assumption (ours) | | |
| D14 | Orders; orders per second | 30,000; 50 | derived | 60,000 ÷ 2 (every seat sells: the worst case for payments); 30,000 ÷ 600 | A4, A10, A11 |
| A12 | Payment call latency, normal; degraded | 2 s; 20 s | assumption (ours) | | |
| D15 | Payments in flight | 100; 1,000 | derived | 50 × 2; 50 × 20 (arrivals per second × seconds in the system, counted directly while the rate is constant) | A4, A10–A12 |
| A13 | Orders per year; bytes per order; replicas | 10,000,000; 2,000 B; 3 | assumption (ours) | three is our choice; the default in one large file system is also three (`ghemawat2003gfs`) | |
| D16 | Order storage over 5 years, replicated | **300 GB** | derived | 10^7 × 2,000 B = 20 GB a year; × 5 = 100 GB; × 3 = 300 GB; at 30% yearly growth, 20 × 9.043 = 180.9 GB, × 3 = 542.6 GB replicated (from the unrounded 180.86) | A13 |

**Worst-minute row:** a minute inside the flagship on-sale plateau (arrivals constant over the window, A4): 100,000 seat-map reads and 5,000 hold attempts a second, 20,000 in a retry storm.

**Binding constraints (two, in different boxes):** the design is shaped by seat-map egress, because 100,000 reads a second at 15,000 B is 12 Gbps, 1.2× the 10 Gbps egress link of the origin site (assumption (ours)) and 432× the average request rate the opening sheet assumed; and by hold contention, because 5,000 attempts a second land on 60,000 rows that can each succeed once: 50 attempts per seat, 98% rejected. **Not binding, one line each:** storage, 300 GB (D16), under the 1 TB of one commodity disk (assumption (ours)); the ordinary-day page rate, 694/s at peak (D3), which one cache tier carries. **Checks:** a second route to D6 groups the same inputs differently, 1,666.7 arrivals/s × (300 s ÷ 5 s) = 100,000/s, so it checks the arithmetic, not A4 to A6; a physical bound: 12 Gbps ÷ 8 = 1.5 GB/s is below the 4 GB/s of memory bandwidth the latency table implies (an order of magnitude only), so one server can read the snapshot that fast and it is the link that fails.

### 3 · Contract

Entities: `Event`, `Seat(event, section, seat, state, hold_id, hold_expires, order_key)` (a hold is a state of one seat row; `hold_id` is the request key of the winning attempt, one key per attempt on one seat), `Order`, `Ticket`.

| Operation | R/W | Key | Rate | Needs | Idempotent |
| :--- | :-: | :--- | :--- | :--- | :--- |
| `GET /events/{id}` | R | event | 231/s average, 694/s peak (D2, D3) | cacheable | yes |
| `GET /events/{id}/seatmap` | R | event | 100,000/s (D6) | at most 2 s stale | yes |
| `POST /holds` | W | (event, section, seat) | 5,000/s (D10); 20,000/s in a retry storm (D13) | at most one holder per seat | request key, stored as `hold_id` |
| `POST /orders` | W | client-supplied order key | 50/s (D14) | one charge per order key | the order key |
| `GET /orders/{id}` (returns the tickets) | R | order | 50/s (D14; one read per order is an assumption (ours)) | sees its own write | yes |

Essentials: `POST /holds {event, section, seat, request_key}` returns `{hold_id, expires_at}`, or `409 taken`, or `429 in line`; `POST /orders {order_key, hold_ids (2), payment_token}` returns `{order_id, status}`; `GET /events/{id}/seatmap` returns the snapshot (2 bits per seat, D8); `GET /orders/{id}` returns the order and its tickets.

Disaster-path answer: a client whose `POST /orders` times out retries with the same order key and gets the original result. The payment provider is assumed to accept an idempotency key (assumption (ours)); if it does not, the order service records the attempt before calling the provider and reconciles an unknown result after a timeout.

### 4 · Sketch

```mermaid
flowchart LR
    Fan["Fan"] -->|"seat map, 100,000/s"| Edge["Edge cache<br/>event pages, seat-map snapshot, TTL 1 s"]
    Edge -->|"page miss"| Cat["Event service<br/>catalogue store"]
    Edge -->|"seat-map miss, 50/s"| SeatMap["Seat-map builder"]
    Inv -.->|"change events"| SeatMap
    Fan -->|"POST /holds, 5,000/s"| Gate["Admission gate<br/>the waiting room"]
    Gate -->|"at most 5,000/s"| Hold["Hold service"]
    Hold --> Inv[("Seat inventory<br/>sharded by event and section")]
    Fan -->|"POST /orders, 50/s"| Order["Order service"]
    Order -->|"mark paying"| Hold
    Order --> Pay["Payment adapter<br/>own worker pool"]
    Pay --> Prov["Payment provider"]
    Order --> Ords[("Orders, order keys and tickets")]
    Order -.->|"async"| Q["Queue"]
    Q -.-> Notif["Notifications"]
```

Solid arrows are synchronous, dotted ones asynchronous.

| Box | Justified by | State it owns |
| :--- | :--- | :--- |
| Edge cache | D2, D3, D6, D9 | none (copies of event pages and of the snapshot) |
| Event service | the `GET /events/{id}` row | the event catalogue, a read-mostly relational store |
| Seat-map builder | the `GET /events/{id}/seatmap` row | an in-memory snapshot rebuilt from inventory change events (assumption (ours): it keeps up with 5,000 changes a second), so an edge miss costs no inventory read |
| Admission gate | D10, D13 | none; "the waiting room" is the gate telling fans above the cap that they are in line |
| Hold service | the `POST /holds` row | the seat inventory: the only writer of seat rows; the order service asks it to mark holds paying |
| Seat inventory | the `POST /holds` row | owned by the hold service; seat rows in a relational row store with an atomic single-row conditional update (assumption (ours): one exists), one row per seat because the core action is a per-seat write |
| Order service, payment adapter | the `POST /orders` row; D15 | order records, order keys and tickets in a relational store owned by the order service, because an order is a small record with a unique key; the adapter owns a separate worker pool |
| Queue, notifications | "receives tickets" (tickets are also readable at `GET /orders/{id}`) | the queue, a durable log or broker, because a notification may be delayed but not lost |

**Edge arithmetic.** A15 (assumption (ours)): 50 edge nodes, each able to serve 1 Gbps, demand spread evenly over them, concurrent misses at a node turned into one fetch, node expiries not synchronised; TTL 1 s; builder lag at most 1 s, so a seat-map response is at most 2 s stale (a budget, checked by the staleness signal of step 7). **Derived:** origin fetches are 50 nodes ÷ 1 s = 50/s, so origin egress is 50 × 15,000 B × 8 = 6 Mbps, 2,000× below D9 (12 Gbps ÷ 6 Mbps); each node serves 12 Gbps ÷ 50 = 240 Mbps, 24% of its 1 Gbps. **Flip values:** the seat-map constraint binds only while the origin's egress link is under 12 Gbps and the snapshot is over 10^10 ÷ (100,000 × 8) = 12,500 B; origin egress stays below one 10 Gbps link until nodes ÷ TTL reaches 10^10 ÷ (15,000 × 8) = 83,333 fetches a second; 50 nodes carry the seat map while each serves at least 240 Mbps.

**SPOF pass.** The payment provider is a single external dependency: an accepted risk, handled in step 6. The inventory and orders stores have a primary and replicas per shard (assumption (ours): one writer per shard); the edge, builder and services have replicas; the gate's replicas each enforce their share of the cap, so no shared counter is a single point.

### 5 · Attack

The seat-map constraint is answered at the edge in step 4; the deep dive is hold contention: 5,000 attempts a second on 60,000 rows.

* **Per-seat conditional write:** set a seat to held if it is free, one atomic update on one row, rows partitioned by (event, section). **Event-wide lock:** one lock per event. Even a lock held for a single same-datacenter round trip, 0.5 ms (`dean2009designs`), serializes at most 1 ÷ 0.5 ms = 2,000 acquisitions a second, 2.5× short of 5,000; halving the lock time to 0.25 ms still gives only 4,000/s, 1.25× short. Rejected.
* **A16 (assumption (ours), not a measurement):** one inventory shard sustains 2,000 single-row conditional writes a second, failed ones included, and writes spread evenly over the (event, section) partitions. **Derived:** the shards take the 5,000 attempts, 100 "paying" marks and 100 "sold" marks a second (50 orders × 2 holds each) = 5,200/s, so ⌈5,200 ÷ 2,000⌉ = 3 shards, capacity 6,000/s, utilisation 5,200 ÷ 6,000 = 87%, headroom 13%, only as firm as A16. Expiry is not a write: a conditional write treats a hold whose `hold_expires` has passed as free, and the seat-map builder reads `hold_expires` too, so expiry adds no load. The gate cap is a decision, not a result: it must stay below the capacity less the marks, 6,000 − 200 = 5,800/s, and we choose 5,000/s, the first-attempt rate (D10), so the gate rejects only retries and returning fans; without the gate the storm needs ⌈20,200 ÷ 2,000⌉ = 11 shards.
* **Flip values.** The busiest shard saturates if it takes more than 2,000 ÷ 5,200 = 38.5% of the writes (an even split is 33.3%), so skew toward front rows is the risk. At 1 attempt per fan (A8) the shards take 1,667 + 200 = 1,867/s and one shard serves it; the event-wide lock, which sees only the attempts (1,667/s), would also do, so the choice is no longer forced; the lock and one shard tie at 2,000 ÷ 1,667 = 1.2 attempts per fan. At 2 attempts per fan the shards take 3,333 + 200 = 3,533/s and two shards serve it. One shard serves the plateau if it sustains 5,200/s or more (A16).
* **Invariant.** The conditional write is the only path that sets a seat held, so two concurrent callers cannot both succeed. The request key is stored as `hold_id` in the same update, so a duplicate request finds its own key on the row and returns the first result. An order pays for two holds, each its own row and possibly its own shard, so no transaction spans shards: the order service asks the hold service to mark each hold "paying" (one conditional write each, idempotent per order key) and captures payment only if both are marked, which is how a payment is captured only against holds marked paying.
* **Disaster-path answer.** Crash between "seat held" and the response: the hold has no separate record; the seat row carries `hold_id` and `hold_expires` written in the same conditional update, so a plain hold never outlives its expiry (only a "paying" hold is kept longer, on purpose, in step 6). Crash between the two "paying" marks, or between capture and the "sold" mark: the order record with its key is written first, so a retry with the same key resumes from the marks already set; a "paying" hold whose order never captures reverts to held once the breaker is closed and then expires on the normal clock. Expiry is judged by the shard that owns the row, one clock per row, never the client's. Who notices: the monitor of orders that name a seat another live order also names, and the shard error rate.

### 6 · Break

| Scenario (generator) | Fails; blast radius | Containment | User sees | Signal | Recovery (rate) | Replay hazard |
| :--- | :--- | :--- | :--- | :--- | :--- | :--- |
| Payment provider slows 2 s → 20 s for 10 min (slow dependency; the 10 min is an assumption (ours)) | a pool of 200 (a design choice) completes 200 ÷ 20 = 10 orders/s against 50/s arriving, though 1,000 would be in flight (D15); hold calls are untouched, so none of the 43.2 monthly minutes is spent | payments in their own pool; circuit breaker; pending orders wait in the orders store; "paying" holds are kept while the breaker is open, up to 30 minutes (a design choice) | "payment pending, your seats are kept" | payment p99, in-flight gauge, breaker state | backlog Q = (50 − 10) × 600 = 24,000 orders at the end of the 10 min; once the provider is back at 2 s the pool completes 200 ÷ 2 = 100/s, so with no new arrivals it drains in 24,000 ÷ 100 = 240 s, and if orders still arrive at 50/s, in 24,000 ÷ (100 − 50) = 480 s | a replayed order charges twice unless the order key is kept |
| Retry storm (retry amplification) | attempts 5,000 → 20,000/s (D13); the inventory shards | the gate rejects above 5,000/s before inventory is touched; clients back off with jitter (assumption (ours): they obey) | "you are in line" | gate reject rate | none: a rejected call leaves no state | none: a repeated hold request carries its key |
| Synchronized expiry (herd) | holds taken as fast as the gate admits, 5,000 seats/s, expire 600 s later at the same rate; if nobody pays (the worst case for the herd), up to 60,000 seats taken within about 12 s (D12) show free within about 12 s, and the refused fans return at once | expiry time = taken time + 600 s + a random 0 to 60 s (a design choice), so a hold lasts 600 to 660 s, shown as "about ten minutes", and seats free at 60,000 ÷ 60 = 1,000/s; expiry is a check, not a write; the gate caps the return | seats re-appear gradually | seats freed per second | the herd ends within the 60 s | a seat re-held while its old payer's capture is in flight; capture only on "paying" holds prevents it |
| Shard unreachable (partition) | its sections; no section accepts writes on two sides, so nothing diverges | those sections show "unavailable" | unavailable sections | shard-health SLI | on return its expired holds show free together, the herd of the row above, spread by the same 60 s | none |
| Edge tier lost (a box crossed out) | all 100,000 reads/s reach the origin: 12 Gbps against a 10 Gbps link, which carries at most 10^10 ÷ (15,000 × 8) = 83,333 reads/s, so (100,000 − 83,333) ÷ 100,000 = 17% of reads fail | the client doubles its refresh interval to 10 s when reads fail (assumption (ours): clients obey), halving the load to 6 Gbps | an older map, or an error on some refreshes | edge hit ratio, origin egress | after the edge returns, origin fetches fall back to 50/s | none |

**Boxes not in a row.** The event service and its catalogue serve pages the edge also caches; losing them fails only cache misses, which is degradable. The seat-map builder keeps only a snapshot it can rebuild from the inventory; its loss shows a stale or unavailable seat map, which is degradable. Queue and notifications lose only timeliness; tickets stay readable. Hold and order services keep no durable state and run as replicas. The orders store has a primary and replicas; an accepted risk is that losing its primary stops new orders until failover. The admission gate failing open sends the 20,000/s storm to the shards (11 needed against 3): an accepted risk, signalled by the gate reject rate falling to zero while shard queue depth rises. In every row the invariants hold: one conditional write per seat, and capture only on holds marked "paying". Each invariant has a signal: a monitor counting orders that name a seat another live order also names (must read 0), and one counting captured payments without both holds marked "paying" (must read 0).

### 7 · Defend

* **Ledger.** A seat map up to 2 s stale costs fans clicking seats already taken; accepted because it cuts origin egress 2,000×. An admission cap of 5,000/s costs fans a "you are in line" answer; accepted because inventory then never sees a retry storm that would need 11 shards. Keeping "paying" holds through a provider outage costs seats held without a sale for the length of the outage; accepted because releasing a seat a fan is paying for is the worse failure.
* **10× note.** 10× the fans offers 50,000 hold attempts a second. The edge exceeds its assumed 50 Gbps first, at 50 ÷ 12 = 4.2× the fans; at 10× it needs at least 120 Gbps ÷ 1 Gbps = 120 nodes, with origin fetches of 120/s, 14.4 Mbps. The inventory does not move while the gate holds 5,000/s, at the cost of a waiting room ten times longer; without the gate it needs (50,000 + 2,000) ÷ 2,000 = 26 shards. The gate's own capacity is not on the card, so whether it breaks before the edge is not established. Here "break" means the load exceeds an assumed capacity.
* **Assumption list with flip values.** A16: at 5,200/s per shard or more, one shard. A8: at 1 attempt per fan, one shard, and the lock ties at 1.2. A15: 50 nodes carry the seat map while each serves at least 240 Mbps. A6: the origin link carries the reads unaided at a refresh interval of 6 s or more (500,000 ÷ 6 = 83,333 reads/s). A7: a snapshot of 12,500 B or less (50,000 seats at 2 bits) fits one link. A12: the pool of 200 saturates at a degraded latency of 200 ÷ 50 = 4 s. A11: at a hold life of 300 s the order rate doubles to 100/s and so does the pool needed. A1 and A3 change no decision (they set the page rows, D1 to D3, and the page peak of 694/s does not bind); A9 only sizes the storm the gate absorbs; A4, A5, A10 and A13 set magnitudes and move the rows linearly.
* **Signals.** Hold p99 against 200 ms; orders naming a seat another live order names (0); captures without both holds "paying" (0); payment in-flight and breaker state; seat-map staleness against 2 s. The 300 ms and 200 ms targets are verified by their p99 signals; they are not derived on the card.
* **Disaster-path answer.** The failure not handled: a provider outage longer than the 30-minute patience for "paying" holds (step 6), after which holds are released and fans are told; the breaker state pages the on-call.

---

## Design exercise

> *Paper-based. Think, then write.*

**Task.** The platform must send every ticket holder a reminder before an event. **Given by the prompt:** on a peak Saturday 40 events open doors at 19:00, each with 50,000 holders; every reminder is one message to one holder, sent between 17:30 and 18:00 and dropped after 18:00; the SMS provider accepts at most 500 messages a second per account, and all accounts at one provider fail together; the product team wants every reminder sent when nothing fails and tolerates losing at most 20% of all reminders to a 15-minute provider outage that starts at 17:30. Everything else is yours to assume.

Three designs: **option 1**, three accounts at the same SMS provider, SMS only; **option 2**, push first and SMS only for holders without push, one account; **option 3**, option 2 plus a standby second SMS provider that takes over at once, also 500 a second. Assume 60% of holders have push enabled, that push has no rate limit, is independent of the SMS provider, and is instant and always delivered; option 3's standby is idle until the primary fails, and both providers send once the primary recovers.

1. List every number in the prompt and every number you add. Label each **given**, **derived** or **assumption**.
2. Compute the required send rate and the drain time with one SMS account. Name the binding constraint.
3. For each option compute the drain time with no failure and the share of all reminders lost in the outage. Choose one, and write a short ADR (context, decision, consequence) ending in one ledger line.
4. State what happens to reminders still queued at 18:00.
5. Write three "I am assuming" sentences you would say aloud, each with its flip value.

<details>
<summary>Check your answers after writing them</summary>

* **1.** *Given:* 40 events, 50,000 holders, the 30-minute window, 500 messages a second per account, the 20% tolerance, the 15-minute outage. *Assumption:* 60% push, push independent of the SMS provider, instant and always delivered, no push rate limit, an instant standby at 500/s. *Derived:* everything below.
* **2.** Messages: 40 × 50,000 = 2,000,000. Window: 30 × 60 = 1,800 s. Required rate: 2,000,000 ÷ 1,800 = 1,111/s, 2.2× one account's 500. One account drains 2,000,000 ÷ 500 = 4,000 s = 66.7 min, more than twice the window. **The binding constraint is the provider's per-account rate.**
* **3.** *Option 1:* drain 2,000,000 ÷ 1,500 = 1,333 s = 22.2 min. In the outage the 900 s left deliver 900 × 1,500 = 1,350,000, so 650,000 (650,000 ÷ 2,000,000 = 32.5%) are lost: it **fails the 20%**, because three accounts at one provider are one failure domain. *Option 2:* SMS messages are 2,000,000 × 0.4 = 800,000; required rate 800,000 ÷ 1,800 = 444/s; drain 1,600 s = 26.7 min, 1,600 ÷ 1,800 = 89% of the window. In the outage 900 × 500 = 450,000 are deliverable, so 350,000 are lost, 350,000 ÷ 2,000,000 = **17.5%: it passes, by 2.5 points**. *Option 3:* with no failure it equals option 2 (26.7 min, standby idle). In the outage the standby sends 900 × 500 = 450,000, then both providers send 900 × 1,000 = 900,000: 1,350,000 ≥ 800,000, **0% lost**, at the cost of a second integration and a dedupe key so no holder gets both providers' copy (F7). A defensible choice is 2 or 3; the ADR must name which margin it buys. Ledger line for 3: "a standby provider costs an integration and a dedupe key; accepted because option 2 passes the loss tolerance by only 2.5 points."
* **4.** Dropped, not sent late, and the dropped count is reported.
* **5.** Examples. "I am assuming 60% push. One account's SMS drain fits the window only while the SMS share is at most 1,800 × 500 ÷ 2,000,000 = 0.45 (push at least 55%), and option 2 meets the 20% tolerance only while the share is at most 0.2 + 450,000 ÷ 2,000,000 = 0.425 (push at least 57.5%)." "I am assuming no outage longer than the 15 minutes in the prompt. Option 2 keeps its loss at or below 20% only up to a 1,000 s outage: the loss is 800,000 − (1,800 − 1,000) × 500 = 400,000 = 20%; at 1,200 s it is 500,000 = 25%." "I am assuming a hard limit of 500/s per account. The flip value is 1,111/s, 2.2× higher: at that limit one account alone carries the SMS-only load."

</details>

**Why this exercise matters.** The decision is not the arithmetic; it is noticing that three accounts at one provider are one failure domain, that a deadline turns a late message into a dropped one, and that the numbers that decide the design (the 60% push share and the standby's instant takeover) are ones you invented, and the outage length, though given, is a planning number; flag each with its flip value.

---

## Where the literature disagrees

* **"Send 1 MB over 1 Gbps network: 10,000 ns = 10 µs"** (a variant that appears in unattributed copies of the table; no source is named for it, so it is a claim to test, not a given). This module says 8 ms. The sources list a smaller transfer: "Send 2K bytes over 1 Gbps network 20,000 ns" (`dean2009designs`), "send 2K bytes over 1Gbps network 20,000 nanosec" (`norvig2001teach`). 1 MB × 8 ÷ 10^9 bit/s = 8 ms. *Change:* use 8 ms; the variant is wrong by 800× against 8 ms, or by 1,000× against the 10 ms obtained by scaling the 2K row.
* **"Read 1 MB sequentially from NVMe SSD: 250 µs"** (same variant). The sources have no SSD row; 250,000 ns is their row "Read 1 MB sequentially from memory" (`dean2009designs`, `norvig2001teach`). *Change:* do not quote it as an SSD figure; use bandwidth division with a stated assumption.
* **Disk seek: 8 ms or 10 ms.** Norvig's table says "fetch from new disk location (seek) 8,000,000 nanosec" (`norvig2001teach`); Dean's slide says "Disk seek 10,000,000 ns" (`dean2009designs`). *Change:* the module quotes 10 ms (Dean) and says the two disagree.
* **A static table against hardware that moves.** The two tables hold the same CPU and memory values seven years apart; the page that plots them over time says "All of Norvig's original numbers were from 2002" and models a doubling of network-interface bandwidth every two years from an assumed trend, while leaving the datacenter round trip at 500,000 ns ("Assume this doesn't change much?") (`scott2012latency`). *Change:* the table is used for ratios and orders of magnitude, and modern device figures are labelled assumptions.
* **"20% of the data serves 80% of the traffic."** Applied universally, this contradicts "a Zipf-like distribution with the exponent varying from trace to trace" (`breslau1999zipf`); the summation above gives 52% to 98% of requests to the top 20% as α goes from 0.6 to 1.2. *Change:* assume an α and say it.
* **Decimal or binary prefixes.** NIST's page: "most manufacturers use megabyte to mean 2^20 = 1 048 576 bytes, but the manufacturers of computer storage devices usually use the term to mean 1 000 000 bytes" (`iec60027binary`); the SI table defines kilo as 10^3 (`bipm2019si`). *Change:* decimal in estimates, stated.
* **Mean or percentile.** The SRE chapter's first SLO example uses an average ("our average search request latency should be less than 100 milliseconds") and then states "We generally prefer to work with percentiles rather than the mean" (`jones2017slo`). *Change:* write latency requirements as percentiles.
* **Estimate up front or on demand.** One published procedure suggests telling the interviewer "that you would like to skip on estimations upfront and that you will do math while designing when/if necessary" (`hellointerview2026delivery`). This module makes Size a step, but allows the same card to be built just-in-time at the first decision it would change. The same page budgets requirements about 5 minutes, core entities about 2, API about 5, an optional data-flow step about 5, high-level design 10 to 15 and deep dives about 10, which sum to 32 minutes (without the optional step and with high-level design at 10) to 42 minutes (with the optional step and high-level design at 15), by our arithmetic, and it has no separate failure step. This module's 5, 5, 5, 8, 10, 7, 5 add a Size step and give the failure walk its own 7 minutes.

---

## Sources

(a) Papers, standards and specifications

* [A Proof for the Queuing Formula: L = λW](https://doi.org/10.1287/opre.9.3.383) — John D. C. Little. Operations Research 9(3), 383–387, 1961. `little1961law` · accessed: 2026-12-10 · owns the formula L = λW and the conditions of its original proof
* [Little's Law as Viewed on Its 50th Anniversary](https://doi.org/10.1287/opre.1110.0940) — John D. C. Little. Operations Research 59(3), 536–549, 2011. `little2011law` · accessed: 2026-12-10 · owns the sample-path form (empty at both ends, no stationarity needed)
* [Web Caching and Zipf-like Distributions: Evidence and Implications](https://doi.org/10.1109/INFCOM.1999.749260) — Lee Breslau, Pei Cao, Li Fan, Graham Phillips, Scott Shenker. IEEE INFOCOM 1999, 126–134. `breslau1999zipf` · accessed: 2026-12-10 · owns request popularity at web proxies being Zipf-like with a trace-dependent exponent
* [The Google File System](https://research.google/pubs/the-google-file-system/) — Sanjay Ghemawat, Howard Gobioff, Shun-Tak Leung. SOSP 2003 (19th ACM Symposium on Operating Systems Principles), 20–43. `ghemawat2003gfs` · accessed: 2026-12-10 · owns the default replication of three in that system
* [Designs, Lessons and Advice from Building Large Distributed Systems (keynote slides)](https://www.cs.cornell.edu/projects/ladis2009/program.htm) — Jeffrey Dean. LADIS 2009, Oct 10–11, 2009 (the program lists this keynote under another title, "Large-Scale Distributed Systems at Google: Current Systems and Future Directions"). `dean2009designs` · accessed: 2026-12-10 · owns the "Numbers Everyone Should Know" table (slide 24) and the thumbnail-page estimate (slides 25 to 27)
* [The International System of Units (SI), 9th edition](https://www.bipm.org/en/publications/si-brochure) — Bureau International des Poids et Mesures. 2019 (v4.01, June 2026, as fetched). `bipm2019si` · accessed: 2026-12-10 · owns the SI prefixes, the day as 86,400 s and the speed of light in vacuum
* [Prefixes for binary multiples](https://physics.nist.gov/cuu/Units/binary.html) — NIST reference page reproducing IEC 60027-2 (second edition, 2000-11); the standard is by IEC Technical Committee 25. `iec60027binary` · accessed: 2026-12-10 · owns the binary prefixes, the byte as 8 bits and the competing megabyte definitions

(b) Official product documentation

* None. No claim is made about a commercial product's behaviour; the one named-system fact, the default of three replicas, is cited to its paper in (a).

(c) Write-ups by the authors of the method or system (no paper exists for these)

* [Service Level Objectives, chapter 4 of Site Reliability Engineering](https://sre.google/sre-book/service-level-objectives/) — Chris Jones, John Wilkes, Niall Murphy with Cody Smith; edited by Betsy Beyer. O'Reilly Media, © 2017 Google as printed on the page. `jones2017slo` · accessed: 2026-12-10 · owns SLO as SLI against a target, percentiles over means, and bursts hidden by averages; [module 16](../../05-resiliency-reliability-observability/02-telemetry-observability/README.md) owns the topic
* [Teach Yourself Programming in Ten Years](https://norvig.com/21-days.html) — Peter Norvig. Essay, © 2001–2014 as printed on the page; the timing table is under "Answers". `norvig2001teach` · accessed: 2026-12-10 · owns the earlier PC-era timing table
* [Latency Numbers Every Programmer Should Know (interactive)](https://colin-scott.github.io/personal_website/research/interactive_latency.html) — Colin Scott. Web page, source repository created 2012-12-25 (https://github.com/colin-scott/interactive_latencies). `scott2012latency` · accessed: 2026-12-10 · owns the extrapolation of Norvig's 2002 numbers by assumed hardware trends
* [Delivery Framework](https://www.hellointerview.com/learn/system-design/in-a-hurry/delivery) — Hello Interview (no named author; undated page). `hellointerview2026delivery` · accessed: 2026-12-10 · owns one published interview procedure: its steps, minute estimates and advice to defer estimation

(d) Further reading (not cited inline)

* None.

### Unsupported — this module's own synthesis (no located source)

* The seven-step chain: the steps, their questions, artifacts, done-when tests, and the survival-list and flip-value devices.
* The minute budgets, the one-third disaster-path share, scaling by T ÷ 45, and the cut order for a late interview.
* The sphere table: which quantity probably binds in each sphere. It is a hypothesis; the next four modules test four of its rows.
* The labelling discipline (given, derived, assumption), the weakest-input rule, the five tests, and the spoken forms.
* The failure-walk scenario generators, and the framing "is my load correlated with other people's failures?".
* Elementary arithmetic stated without a source: the peak-factor definition, the drain-time formula Q ÷ (μ − λ), the geometric-sum storage formula, and the plateau count λ × W; sizing a cache from unique bytes rather than bytes served; light in glass being slower than in vacuum; the 9,000 km distance; the 3 GB/s device bandwidth used as an example.
* Every invented figure in the worked example and the exercise (the platform's size, traffic, per-shard rates), which are assumptions (ours), and the design choices made with them.
* The failure-mode codes: **F1** single point of failure; **F2** hot spot (hot key, partition or shard); **F3** retry storm or thundering herd; **F4** cascading failure (overload or slowness spreading); **F5** split brain or divergence under partition; **F6** stale or lost write; **F7** duplicate or lost message; **F8** unbounded growth (queue, cache, log, metadata, cardinality); **F9** time and clock assumptions; **F10** silent failure (nothing signals it). These are this course's own synthesis.

---

**Verification note:** Status **🟡 written, not fully verified**. The survey gate ran; the logic gate did not converge.

* **Survey gate (ran, 2026-12-10).** All 11 cited sources were fetched in this run, and title, authors and year were read off the fetched page or document. Two were read through a substitute because the publisher refused the fetch client: Little 1961 (the INFORMS and JSTOR pages refused it; the paper's text was read from a hosted copy and its metadata checked against the Crossref record; the 2011 retrospective was read from the author's university-hosted PDF) and Breslau et al. 1999 (the IEEE page returned no content; only the abstract on the authors' page and the Crossref record were read, so only abstract-level claims are used). The latency table, the 8 ms transfer time, the 8 ms against 10 ms seek, the units and prefixes, and the SRE chapter's wording were checked against the fetched pages and by arithmetic.
* **Logic gate (partial).** Memory-less verifier rounds were run on a dump of this module with a byte-identical prompt. The launch brief names no verifier model: rounds 1 to 3 ran on the session's default model; the second dispatch of round 4 ran on Haiku, as steering instructed.
  * **Round 1.** Every checkable number reproduced except a display rounding on the card (231.5 × 3 shown as 694.4). Findings: undeclared assumptions in the worked example, design decisions sitting on the Size card, an example that failed the chain's own done-when tests, section-numbering collisions, undefined terms. Fixed by rewriting the worked example and the exercise and adding definitions, the cut-order table and the glossary.
  * **Round 2.** Every number reproduced. Findings: an "upper bound" in the wrong direction on orders, an earliest time used as a latest time, an edge-node capacity set equal to its own load, a sketch missing the order-to-inventory path and the event and ticket stores, single store ownership, one binding number against two, non-independent sanity checks, an incomplete assumption list. Fixed in the example, the Sketch and the Defend lists.
  * **Round 3.** Every derived number reproduced. Findings: a shard-write basis that left out the order marks, a wrong time basis in a second-route check, release timing, a page-rate model that contradicted the on-sale model, a Break recovery that contradicted the card, a peak-factor formula that did not fit its own toy case, a symbol collision, forward references. Fixed: expiry as a check rather than a write, a 5,200 writes-a-second basis, the event-page rows removed, the recovery rebuilt on the card, the formula generalised to a cycle, the backlog symbol renamed, a glossary and a code key added.
  * **Round 4: not completed.** The first dispatch ran for over two hours across a usage-limit stop and a machine sleep and was stopped. A fresh dispatch on Haiku did not report within the time limit and was stopped. No findings were received.
* **Result.** The last completed round, round 3, was not cosmetic-only, so the stopping rule was not met. The fixes made after round 3 were not read by any verifier, so the text is not verified end to end.
* **Residuals, stated plainly.**
  * The worked example's invented figures interlock; a fresh reader may still find a model inconsistency this audit did not.
  * Round-3 items not acted on: the overview table uses step terms before the step that defines them; no solo-practice substitute for the interviewer is given; the admission gate's own capacity is not sized (the 10× note says so).
  * The Zipf sums other than the α = 1 row come from a script kept outside the repository; Breslau is read at abstract level; there is no modern SSD or NVMe measurement.
  * The links to other modules carry no section anchors, because those modules are not written yet; the final pass reconciles them.
* **Mechanical checks (ran on the final text).** All 3 Mermaid blocks parse (mermaid 12.4.1, parse only, not rendered); all 17 in-page anchors resolve; all 20 relative links match the course's final paths (most targets are modules not yet written); the citation graph is one-to-one (11 keys, one entry each, each cited inline).
* **Demos.** None: the module has no `code/` folder. Every derived number was recomputed by scripts kept outside the repository, including the figures added after round 3, and each matched the text.

**Previous module:** [HLD 16 — Telemetry and Observability](../../05-resiliency-reliability-observability/02-telemetry-observability/README.md)
**Next module:** [HLD 18 — News Feed](../02-news-feed/README.md)
