# Payment Gateway — Thought Tree (with LLD-tool retrieval)

🔙 [Back to LLD Problem Solutions](./README.md) · [Back to the tool catalog](../tool-catalog.md)

> **Problem (verbatim, thin)**: "Design a payment gateway aggregator (Stripe / Razorpay-lite)."

---

## Seed — observe, don't abstract

> "Before a single class, what *does* a payment gateway do? A customer submits a payment, and the gateway must **route** it to exactly one of many banks, **adapt** the payment into that bank's own API, and **charge** the customer's card — then make sure a retried payment is **deduped**, never charged twice. So the verbs are **route**, **adapt**, **charge**, and **dedupe**, and the core object is a **payment request** that flows from a customer into one bank's format — with every bank speaking a different dialect. Nothing else is given."

Two things to hold: **route**, **adapt**, **charge**, and **dedupe** are the verbs, and the **payment request** is the thing that flows from a customer into one bank's format.

---

## The thought stream (with tool retrieval)

### Thought 1 — each bank speaks its own dialect → one interface

> "A payment has to be *charged* at a bank — but every bank exposes a different API: HDFC wants `makePayment(amount, card, txnId)`, PayPal wants `capture(orderId, currency)`. The gateway cannot know or care about those details; it only wants to say 'charge this payment' and get a result back."

**Clarifying question #1 — "Do all banks expose the same interface, or does each speak its own dialect?"**

*Observation that birthed it:* charging means talking to a *foreign* system whose surface we do not own, and there is more than one such surface.

**The fork:** call each bank's raw API directly → every caller couples to every bank; wrap each behind one common interface → the gateway sees a single shape.

🧰 **Retrieve: Adapter [L4]** (via **object adapter [L3]**) — `BankAdapter` interface with `charge(PaymentRequest) → TransactionResult`; `HdfcAdapter` and `PaypalAdapter` each hold their vendor SDK by composition and translate the gateway's call into the vendor's. The foreign API becomes an implementation detail the gateway never sees.

### Thought 2 — which bank to route to is a policy → strategy

> "The gateway does not charge *one* bank — it must pick *which* bank for each payment. That pick is a rule: route to the bank with the best **success rate**, or the cheapest, or round-robin. The rule is an algorithm, and the caller should not care which one runs."

**Clarifying question #2 — "Is the bank-selection rule fixed, or must it vary?"**

*Observation that birthed it:* "pick a bank" is a *policy*, independent of *how* the chosen bank is then charged.

**The fork:** hardcode the rule → brittle; make it swappable → an interface with pluggable implementations.

🧰 **Retrieve: Strategy [L4]** — `RoutingStrategy` interface with `selectBank(PaymentRequest, List<BankAdapter>) → BankAdapter`; `SuccessRateStrategy`, `LowestFeeStrategy`, `RoundRobinStrategy`. A family of swappable policies behind one interface, picked at runtime.

### Thought 3 — making the right adapter is construction → factory

> "'Given a bank, make the right adapter' is a *creation* decision, and it appears in more than one place (routing, refunds, tests). Scattering `new HdfcAdapter(...)` couples every caller to the concrete vendor classes."

**Clarifying question #3 — "Where does adapter construction live?"**

*Observation that birthed it:* the bank → concrete-adapter mapping is a repeated `switch` that should live in exactly one place.

**The fork:** scattered `new` → brittle; centralize → a factory owns the bank switch.

🧰 **Retrieve: Factory [L4]** — `BankAdapterFactory.create(BankId)` maps a bank id to `HdfcAdapter` / `PaypalAdapter`. The single tolerated place that maps a type to a concrete implementation (add a bank by touching only the factory — the OCP-friendly shape).

### Thought 4 — a retried payment must not double-charge → idempotency key

> "A payment is charged over a network, and networks fail: the gateway times out *after* charging, the client retries the *same* payment. If the gateway charges again, the customer is double-charged. The gateway must recognize 'I have seen this logical payment before' and replay the stored result instead of charging again."

**Clarifying question #4 — "If the same payment arrives twice, is that one charge or two?"**

*Observation that birthed it:* a retry is the *same* logical operation replayed, not a new operation — but by default the gateway cannot tell the two arrivals apart.

**The fork:** treat every arrival as new → double-charge; key each logical operation → replay the first result.

🧰 **Retrieve: idempotency key [L3] + `ConcurrentHashMap` [L2]** — the client supplies a unique key per logical payment; the gateway stores `key → Transaction` and, on a repeat key, returns the stored `Transaction` without re-charging. Because many payments arrive concurrently, the key store is a `ConcurrentHashMap`, and the first charge is installed with `computeIfAbsent`/`putIfAbsent` so two racing retries of the same key cannot both charge.

### Thought 5 — a transaction has phases → state

> "A transaction is not a single 'charged' flag. It moves `Created → Authorized → Captured / Failed → Refunded`, and each phase allows different actions — you cannot capture a failed transaction, or refund one that never authorized. The behaviour depends on the phase."

**Clarifying question #5 — "Is a transaction a flag, or does it have phases with phase-specific rules?"**

*Observation that birthed it:* the transaction has a *lifecycle* — the same object behaves differently per phase.

**The fork:** a `status` string + scattered `if`s → invalid transitions slip through; phases → each phase is its own state.

🧰 **Retrieve: State [L4]** — `Transaction` holds a `TransactionState` and delegates to `CreatedState` / `AuthorizedState` / `CapturedState` / `FailedState`; illegal transitions are simply absent from a state, so a failed transaction physically cannot capture. (For a machine-coding round this may collapse to an **enum + guarded transitions [L1]**, but State is the honest tool for phase-specific behaviour.)

### Thought 6 — the incoming payment is boundary data → DTO + validation

> "The payment arrives from *outside* — a customer or another service — as a raw shape: amount, currency, card, idempotency key. That shape is not the domain object (the `Transaction`); it is a boundary record that must be validated at the edge — amount > 0, card present, currency supported — before any bank is touched."

**Clarifying question #6 — "Does the domain `Transaction` cross the boundary, or does a separate data shape?"**

*Observation that birthed it:* the incoming shape is owned by the caller and changes for the caller's reasons; the domain object changes for the gateway's reasons.

**The fork:** let the wire shape into the core → domain churns with every API change; a separate record → they vary independently, validated once at the edge.

🧰 **Retrieve: DTO [L4] + validation at the boundary [L3]** — `PaymentRequest` is a plain record crossing the boundary, checked at the edge (shape/type/range); the `Transaction` entity stays behind the boundary and is built only from a validated request.

### Thought 7 — money is amount + currency together → value object

> "A payment is an *amount of money*, and money is never a bare `double` — it is an amount *and* a currency that travel together, compare by value, and cannot be half-formed (₹0, or an amount with no currency). Floating-point arithmetic on money is exactly the bug that quietly loses paise."

**Clarifying question #7 — "Is money a primitive number, or a value that amount and currency must always share?"**

*Observation that birthed it:* an amount without a currency is meaningless, and two equal money values are interchangeable.

**The fork:** a `double amount` field → floating-point drift and orphaned amounts; a small immutable value → one coherent unit.

🧰 **Retrieve: value object [L5]** (+ **immutable object [L3]**, `record` [L1]) — `Money` is an immutable `record(amount, currency)` with no identity, value equality, and a constructor that refuses invalid money (negative or currency-less). Every `PaymentRequest` carries a `Money`, never a bare number.

### Thought 8 — a failure is not one kind → error model

> "A charge can fail three different ways: the bank *declines* (a business outcome — insufficient funds), the *network* fails (a timeout — retryable), or the request is *invalid* (a bad card — the client's fault). Those demand different responses: a decline is a result, a timeout is a retry, a bad card is a 4xx. Collapsing them into one 'failed' string loses all three."

**Clarifying question #8 — "Are all failures the same, or must the caller tell a decline from a timeout from a bad request?"**

*Observation that birthed it:* 'failed' hides three causally different outcomes, and the caller's next move depends on which one it was.

**The fork:** one `"failed"` status → the caller cannot know whether to retry; a typed failure → each kind carries its meaning.

🧰 **Retrieve: error model [L3]** — one `TransactionResult` with a stable machine-readable `code` (`DECLINED` / `NETWORK_ERROR` / `VALIDATION_ERROR`), so the retry decision becomes data, not guesswork.

---

## The collapse: tree → class diagram

```mermaid
classDiagram
    class PaymentRequest {
        <<record>>
        -String idempotencyKey
        -Money money
        -String cardToken
    }
    class Money {
        <<record>>
        -BigDecimal amount
        -String currency
    }
    PaymentRequest *-- Money

    class BankAdapter {
        <<interface>>
        +charge(PaymentRequest) TransactionResult
    }
    class HdfcAdapter
    class PaypalAdapter
    BankAdapter <|.. HdfcAdapter
    BankAdapter <|.. PaypalAdapter

    class RoutingStrategy {
        <<interface>>
        +selectBank(PaymentRequest, List~BankAdapter~) BankAdapter
    }
    class SuccessRateStrategy
    class LowestFeeStrategy
    RoutingStrategy <|.. SuccessRateStrategy
    RoutingStrategy <|.. LowestFeeStrategy

    class BankAdapterFactory {
        +create(BankId) BankAdapter
    }
    BankAdapterFactory ..> BankAdapter

    class PaymentService {
        -BankAdapterFactory factory
        -RoutingStrategy strategy
        -Map~String, Transaction~ transactions
        +pay(PaymentRequest) Transaction
    }
    PaymentService o-- RoutingStrategy
    PaymentService o-- BankAdapterFactory
    PaymentService ..> BankAdapter
    PaymentService *-- Transaction

    class Transaction {
        -String id
        -PaymentRequest request
        -TransactionState state
        -TransactionResult result
    }
    class TransactionState {
        <<interface>>
    }
    class CreatedState
    class AuthorizedState
    class CapturedState
    class FailedState
    TransactionState <|.. CreatedState
    TransactionState <|.. AuthorizedState
    TransactionState <|.. CapturedState
    TransactionState <|.. FailedState
    Transaction o-- TransactionState
```

---

## Tool-composition summary

| Fork | Tool retrieved | Level | Why *this* tool |
|---|---|---|---|
| each bank speaks its own dialect | **Adapter** (+ object adapter) | L4 / L3 | translate a foreign API behind one interface |
| which bank to route to | **Strategy** | L4 | swappable routing policy behind one interface |
| bank → concrete adapter creation | **Factory** | L4 | one place owns the bank switch |
| retried payment must not double-charge | **idempotency key** (+ `ConcurrentHashMap`) | L3 / L2 | replay the first result, never re-charge |
| transaction has phases | **State** | L4 | behavior varies by lifecycle phase |
| incoming shape crosses the boundary | **DTO** + validation at the boundary | L4 / L3 | validated data shape; entity stays behind the boundary |
| money is amount + currency | **value object** (+ immutable/record) | L5 / L3 / L1 | one coherent, valid-by-construction unit |
| failures differ | **error model** | L3 | typed, machine-readable failure codes |

---

## Rote traps to avoid

- ❌ Opening with "we'll use Adapter + Strategy + Factory + idempotency key" before observing *why* (a foreign API per bank, a swappable routing rule, centralized creation, a retry that must replay).
- ❌ Calling each bank's raw API from `PaymentService` — the foreign surfaces leak into the caller; wrap each behind one `BankAdapter` interface.
- ❌ Hardcoding the bank choice (a `switch` on bank id inside `pay`) — routing is a swappable policy; the success-rate rule and the fee rule are different `RoutingStrategy` implementations.
- ❌ Treating a retried payment as a new charge — a retry is the same logical operation; key it and replay the stored `Transaction`.
- ❌ Storing the idempotency map in a plain `HashMap` when payments are concurrent — two racing retries of the same key both charge; use `ConcurrentHashMap` with `computeIfAbsent`/`putIfAbsent`.
- ❌ Modeling a transaction as a `status` string with scattered `if`s — a failed transaction can't be captured, and a string can't stop that; phases (State) do.
- ❌ Modeling money as a `double`/`float` — floating-point arithmetic loses paise, and an amount without a currency is meaningless; a `Money` value object carries both.
- ❌ Collapsing decline / network-timeout / validation into one `"failed"` string — the caller's retry decision depends on which one; a typed error model carries the code.
