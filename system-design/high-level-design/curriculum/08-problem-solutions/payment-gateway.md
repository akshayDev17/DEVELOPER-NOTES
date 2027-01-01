# Payment Gateway (Stripe-scale) — Thought Tree (with tool retrieval)

🔙 [Back to Problem Solutions & Thought Trees](./README.md) · [Back to HLD master](../../README.md)

> **Problem (verbatim, thin)**: "Design a payment gateway (Stripe-scale processing)."

---

## Contents

1. [Seed](#seed)
2. [The thought stream (with tool retrieval)](#the-thought-stream-with-tool-retrieval)
   - [Thought 1 — "charge" is a handoff to someone else's system → there are several PSPs to route across](#thought-1--charge-is-a-handoff-to-someone-elses-system--there-are-several-psps-to-route-across)
   - [Thought 2 — a PSP can fail mid-flight → the routed charge must survive a dead PSP](#thought-2--a-psp-can-fail-mid-flight--the-routed-charge-must-survive-a-dead-psp)
   - [Thought 3 — a retry must never double-charge → exactly-once by idempotency](#thought-3--a-retry-must-never-double-charge--exactly-once-by-idempotency)
   - [Thought 4 — the money must be provable → double-entry, append-only ledger](#thought-4--the-money-must-be-provable--double-entry-append-only-ledger)
   - [Thought 5 — a payment is a multi-step flow that can break partway → saga, not one commit](#thought-5--a-payment-is-a-multi-step-flow-that-can-break-partway--saga-not-one-commit)
   - [Thought 6 — our books and the PSP's books must agree → reconcile asynchronously](#thought-6--our-books-and-the-psps-books-must-agree--reconcile-asynchronously)
   - [Thought 7 — the hot path touches money records → ACID on the synchronous path](#thought-7--the-hot-path-touches-money-records--acid-on-the-synchronous-path)
3. [The collapse: tree → diagram](#the-collapse-tree--diagram)
4. [Tool-composition summary](#tool-composition-summary)
5. [Rote traps](#rote-traps)

---

## Seed

> "Before a single box, what *is* this thing? A buyer taps *pay* and money must move from their card to the merchant, but the gateway never touches that money itself — it takes one request and hands the movement to one of several **payment service providers (PSPs)** that can fail mid-flight, and in every direction the one unforgivable bug is a **double charge** while the one non-negotiable requirement is that every movement be **double-entry auditable** and later **reconciled** against the PSP's own books — so the core is not the happy path but the **idempotency key** that turns a retry into a no-op, the **append-only ledger** that makes the money provable, and the **failover + reconciliation** that make a half-failed charge safe."

Two things to hold: a payment is a **money movement** that must be **exactly-once** (never double-charge) and **double-entry auditable**, and it is routed to one of several **PSPs that can fail mid-flight** — the core is the idempotency key + the append-only ledger + the failover/reconciliation, not the happy path.

---

## The thought stream (with tool retrieval)

### Thought 1 — "charge" is a handoff to someone else's system → there are several PSPs to route across

> "The gateway does not actually move money. To charge a card you must reach the card networks, and you do that through an **acquirer or PSP** — a third party that holds the rails, the licenses and the liability. And you never have just one: different PSPs cover different regions, card types and fee structures. So 'charge the card' secretly means 'pick a PSP and hand it the charge.'"

**Clarifying question #1 — "Do we integrate a single PSP, or route across several?"**

*Observation that birthed it:* the gateway sits in front of other companies' payment rails, and those companies differ by region, card type and price — so "charge" is a *routing* decision, not a single integration.

**The fork:** one PSP → a single point of failure with one fee schedule and one geography; several → the gateway picks a PSP per charge by card bin, currency, region and cost.

🧰 **Retrieve: client-side load balancing [L4]** — the gateway (the "client" of the PSPs) picks the backend itself per charge rather than pinning every payment to one provider; the routing rule is a policy chosen among alternatives, not a fixed wire.

### Thought 2 — a PSP can fail mid-flight → the routed charge must survive a dead PSP

> "A PSP times out, declines spuriously, or goes down in the middle of an authorization. Money is on the line, so 'route to PSP A' cannot mean 'if A hiccups, the payment dies.' The gateway must notice A is unhealthy, stop sending it work, and hand the charge to B — then let A back in when it recovers."

**Clarifying question #2 — "When a PSP fails or degrades, do we fail over to another, and how do we stop hammering a dead one?"**

*Observation that birthed it:* PSPs are external systems that fail and flap, yet a payment must still settle — so routing must be *resilient*, not just diverse.

**The fork:** fail hard → a single PSP outage takes the whole gateway down; failover → re-route to a healthy PSP and open a circuit breaker so a flapping PSP stops absorbing retries until it recovers.

🧰 **Retrieve: failover [L4] + circuit breaker [L4] (+ health checks [L4])** — the dead PSP is skipped and the rest absorb its load; a three-state circuit breaker fast-fails calls to an unhealthy PSP and probes it half-open before reopening, while health checks decide who counts as "up" in the first place.

### Thought 3 — a retry must never double-charge → exactly-once by idempotency

> "The customer double-clicks *pay*, or the client retries on a timeout, or the network re-delivers the same request. A duplicate chat message is noise; a duplicate charge is money taken by accident — the one bug a payment gateway may not ship. So 'charge once' must hold even when the request arrives twice."

**Clarifying question #3 — "Can a retried or duplicated request produce a second charge?"**

*Observation that birthed it:* a payment request is delivered at-least-once (network retries, client re-sends), but its effect must be exactly-once — and the PSP cannot be trusted to dedup on our behalf.

**The fork:** no guard → the second attempt charges again; idempotency → the client sends a key, the gateway stores it, and a repeated request returns the original result instead of charging again.

🧰 **Retrieve: idempotency key [L1] + Atomic transaction (effect + dedup) [L3]** — the client-generated key is stored, and the charge side-effect plus the "already processed" marker commit in one transaction so the two can never split (at-least-once delivery + idempotent consumer = exactly-once effect).

### Thought 4 — the money must be provable → double-entry, append-only ledger

> "'Charged $100 to the buyer, paid $99 to the merchant' is a claim that must survive an audit, a dispute and a regulator. A mutable balance cannot prove that claim — you can only trust it. What can prove it is a journal: every movement written once, as a matched **debit and credit**, never edited, so the balance is just the running sum of what actually happened."

**Clarifying question #4 — "Is the money a mutable balance, or an append-only double-entry journal?"**

*Observation that birthed it:* payments are auditable by law and by the merchant's books, so the store's job is *proof*, not *speed* — and proof means history you cannot rewrite.

**The fork:** a mutable balance → history is lost, a bug silently corrupts it, and you cannot reconstruct who owes whom; an append-only double-entry journal → every movement is two balanced entries (debit one account, credit another), nothing is edited, and the balance falls out as the sum.

🧰 **Retrieve: Event log [L2]** — an append-only, ordered, immutable stream of entries that is the source of truth; *double-entry* is the invariant we impose on each movement (every transfer is a balanced debit + credit pair), and the balance is a projection of the log. (Deep-dive: Write-Ahead Log (WAL) [L2] for durability, Event Sourcing [L4] for replay.)

### Thought 5 — a payment is a multi-step flow that can break partway → saga, not one commit

> "A payment is not one step: it is **authorize → capture → (maybe) refund/void**, each its own call to the PSP, and a later step can fail after an earlier one committed. You cannot roll back an authorization that already happened — the money left the card. You can only issue a **reversal**. So 'undo' here means a compensating call, not an abort."

**Clarifying question #5 — "Is a payment one atomic transaction, or a sequence of steps each needing its own undo?"**

*Observation that birthed it:* the flow spans several PSP calls with real, already-applied effects between them — an authorization cannot be un-done, only reversed — so all-or-nothing commit is off the table.

**The fork:** 2PC across the gateway and the PSP → impossible, because the PSP is a third party that will not join our commit; a saga → each step is a local transaction with a compensating transaction that undoes its observable effect.

🧰 **Retrieve: Saga pattern [L4] + Orchestrated saga [L4] + Compensating transaction [L4]** — a central orchestrator drives authorize → capture → settle as a state machine, and a failure appends the matching reversal (void / refund) instead of trying to roll back.

### Thought 6 — our books and the PSP's books must agree → reconcile asynchronously

> "Our ledger says *charged $100*; the PSP's settlement report says *$99.70 net, settled 03:12, then one charge reversed*. Two parties wrote two versions of the same movement, at different times, and they drift — batch settlement, a fee, a reversal done on their side. Agreeing them is a comparison job that must run over and over, and it belongs off the hot path, not inside the charge."

**Clarifying question #6 — "Do we reconcile settlement on the synchronous charge path, or asynchronously?"**

*Observation that birthed it:* settlement is a second, independent source of truth that arrives later and disagrees in small ways, so the gateway must continuously diff its ledger against each PSP's report.

**The fork:** synchronous → the charge path blocks on every PSP's batch schedule and slows to the slowest one; asynchronous → a background job compares the ledger to each PSP's settlement report and appends corrections (fees, reversals, mismatches) as new entries.

🧰 **Retrieve: Event Sourcing [L4] + Event log / message queue (Kafka + consumer) [L4]** (as Apache Kafka [L5]) — the ledger is the replayable source of truth, and a scheduled consumer reconciles it against PSP reports off the critical path. (Deep-dive: Anti-entropy / Merkle tree [L3] for diffing divergent ranges efficiently.)

### Thought 7 — the hot path touches money records → ACID on the synchronous path

> "The authorize/capture path is the hot path — thousands of requests a second — and everything it writes is money: the payment row, the idempotency key, the two journal entries. A torn write between 'the PSP charged the card' and 'we recorded the charge' is a real financial bug, not a cosmetic one. So these writes must commit together or not at all."

**Clarifying question #7 — "Where do the money records live, and do they need ACID?"**

*Observation that birthed it:* the payment, the dedup marker and the journal entry are one atomic unit of money, and splitting them is how a gateway leaks or double-charges.

**The fork:** a loosely-consistent store → a charge that happened but wasn't recorded, or recorded twice; a relational store → the payment, the idempotency key and the journal entries commit in one ACID transaction.

🧰 **Retrieve: Relational database (SQL) [L4]** — money/orders is the textbook relational case; **ACID transactions [N]** is the guarantee that justifies it, binding the charge row, the dedup marker and the double-entry pair into one commit.

---

## The collapse: tree → diagram

```mermaid
flowchart TD
    Seed["<b>Design a payment gateway</b><br/>a money movement that must be exactly-once<br/>and double-entry auditable, routed to one of<br/>several PSPs that can fail mid-flight"]

    Seed --> O1["the gateway hands the charge to a PSP<br/>→ and there are <b>several</b>"]
    Seed --> O2["a PSP can <b>fail mid-flight</b>"]
    Seed --> O3["a retry must <b>never double-charge</b>"]
    Seed --> O4["the money must be <b>provable</b> (audit)"]
    Seed --> O5["a payment is <b>several steps</b> that can<br/>break partway"]
    Seed --> O6["our books and the PSP's<br/>books must <b>agree</b>"]
    Seed --> O7["the hot path writes <b>money records</b>"]

    O1 --> Q1{"Q1: one PSP<br/>or several?"}
    Q1 -->|"one"| T1b["single point of failure,<br/>one fee schedule"]
    Q1 -->|"several"| T1["client-side load balancing [L4]<br/>gateway picks a PSP per charge"]

    O2 --> Q2{"Q2: fail hard,<br/>or fail over?"}
    Q2 -->|"fail hard"| T2b["one PSP outage takes<br/>the gateway down"]
    Q2 -->|"failover"| T2["failover + circuit breaker [L4]<br/>skip the dead PSP, probe it half-open"]

    O3 --> Q3{"Q3: can a retry<br/>charge twice?"}
    Q3 -->|"no guard"| T3b["double charge —<br/>the unforgivable bug"]
    Q3 -->|"idempotency"| T3["idempotency key [L1]<br/>+ Atomic transaction (effect + dedup) [L3]"]

    O4 --> Q4{"Q4: mutable balance,<br/>or append-only journal?"}
    Q4 -->|"balance"| T4b["history lost, corruption silent,<br/>nothing provable"]
    Q4 -->|"journal"| T4["Event log (double-entry) [L2]<br/>every movement = debit + credit, never edited"]

    O5 --> Q5{"Q5: atomic,<br/>or compensate?"}
    Q5 -->|"2PC with the PSP"| T5b["a third party that won't<br/>join our commit"]
    Q5 -->|"saga"| T5["Saga + Orchestrated saga + Compensating [L4]<br/>reversal / void / refund"]

    O6 --> Q6{"Q6: reconcile on the<br/>hot path, or async?"}
    Q6 -->|"synchronous"| T6b["charge path blocks on<br/>every PSP's batch schedule"]
    Q6 -->|"async"| T6["Event Sourcing + Kafka consumer [L4]<br/>diff ledger vs settlement reports off-path"]

    O7 --> Q7{"Q7: does the money<br/>record need ACID?"}
    Q7 -->|"loose store"| T7b["charge happened but<br/>not recorded (or twice)"]
    Q7 -->|"relational"| T7["Relational database (SQL) [L4]<br/>charge + dedup + journal in one commit"]
```

Every box exists because a branch required it: the PSP routing and failover because the gateway moves no money and the PSPs can die mid-flight; the idempotency key because at-least-once delivery must become exactly-once; the append-only double-entry ledger because money must be provable; the saga because a payment has several already-applied steps; the reconciliation job because two books drift; the relational store because the hot path writes money.

---

## Tool-composition summary

| Fork | Tool retrieved | Level | Why *this* tool |
|---|---|---|---|
| one PSP or several | client-side load balancing | L4 | the gateway picks a PSP per charge (routing is a policy, not a wire) |
| a PSP fails mid-flight | failover + circuit breaker (+ health checks) | L4 | skip the dead PSP and stop hammering a flapping one |
| a retry must not double-charge | idempotency key + Atomic transaction (effect + dedup) | L1 / L3 | exactly-once effect from at-least-once delivery |
| the money must be provable | Event log (double-entry) | L2 | append-only journal; debit + credit is the invariant, the balance is a projection |
| a payment breaks partway | Saga pattern + Orchestrated saga + Compensating transaction | L4 | reversal / void / refund, not a rollback the PSP can't do |
| our books vs the PSP's books | Event Sourcing + Event log / message queue (Kafka + consumer) | L4 / L5 | replayable ledger, reconciled off the hot path |
| the hot path writes money | Relational database (SQL) + ACID transactions | L4 / N | charge + dedup + journal in one commit |

---

## Rote traps

- ❌ Opening with "we'll use Stripe + Kafka + Postgres" before observing that the gateway moves no money itself and the core is exactly-once + audit + failover/reconciliation.
- ❌ Designing the happy path (authorize → capture → 200 OK) and treating the PSP failure as an edge case — the *mid-flight failure* is the center of the design, not a footnote.
- ❌ Trusting the PSP to dedup for you, or skipping the idempotency key "because the client won't double-send" — network retries make at-least-once delivery the default, and the gateway must own exactly-once.
- ❌ Modeling the money as a mutable `balance` column — you lose the history and the proof; the ledger is append-only and double-entry.
- ❌ Reaching for 2PC to make authorize + capture atomic — the PSP is a third party that won't join your commit; it is a saga with reversals.
- ❌ Reconciling settlement on the synchronous charge path — settlement arrives later and drifts, so it is a background job, not a hot-path step.
- ❌ Treating the gateway as "a database with a card number" — it is a router (PSP selection + failover) in front of a ledger (double-entry) under an idempotency guarantee (exactly-once), with settlement reconciled asynchronously.
