# Digital Wallet — Thought Tree (with LLD-tool retrieval)

🔙 [Back to LLD Problem Solutions](./README.md) · [Back to the tool catalog](../tool-catalog.md)

> **Problem (verbatim, thin)**: "Design a digital wallet (Paytm / PayPal-lite)."

---

## Seed — observe, don't abstract

> "Before a single class, what *does* a digital wallet do? A user keeps money in an **account**, **deposits** it in, **withdraws** it out, and **transfers** it to someone else's account — money leaving one account and arriving in another as a single all-or-nothing, exactly-once move whose every step is **recorded** as a ledger entry, so any balance can later be explained."

Two things to hold: the **account** is the stateful holder whose **balance** changes only through recorded moves, and a **transfer** must be all-or-nothing and exactly-once; the verbs are **deposit**, **withdraw**, **transfer**, **record**.

---

## The thought stream (with tool retrieval)

### Thought 1 — a balance is derived, not stored → the double-entry ledger of immutable entries

> "A wallet's first temptation is a `balance` field you add to and subtract from. But a balance is not a thing the system stores — it is the *sum* of everything that happened to the account. If I deposit ₹100 and the balance later reads ₹150, a stored number cannot tell me *why*; only a record of each movement can. So money is not a variable, it is a sequence of recorded facts, and each fact is written once and never edited."

**Clarifying question #1 — "Is the balance a stored number, or is it derived from an append-only record of every movement?"**

*Observation that birthed it:* a wallet is accountable money — the balance must always be reconstructable, and a mutable number erases the audit trail.

**The fork:** a single mutable `balance` → no history, no audit, no way to reverse or reconcile; an append-only ledger → the balance is a derived sum and the story is intact.

🧰 **Retrieve: `immutable object` [L3] + `record` [L1]** — a `LedgerEntry` is an immutable record `(id, accountId, amount, direction, transactionId, timestamp)`, written once and never mutated. And the shape is *double-entry*: every transfer writes **two** entries — **debit** the sender, **credit** the receiver (`enum` Direction `DEBIT`/`CREDIT` [L1]) — so the books always balance to a zero net change and a balance is `sum(credits) − sum(debits)`.

### Thought 2 — money is not a float → a Money value object

> "'How much' is not a `double`. ₹100.50 is an *amount* plus a *currency*, and money arithmetic must be exact — a floating-point `0.1 + 0.2` balance is a real bug, and ₹100 and $100 are not the same thing. The amount is an identity-less value, not an object with an id, and it must not be buildable in an invalid state."

**Clarifying question #2 — "Is the amount a raw number, or an exact (amount, currency) value that can't be built invalid?"**

*Observation that birthed it:* money has two parts — magnitude and currency — and needs exact arithmetic; a bare primitive leaks both.

**The fork:** `double amount` → float error and currency confusion; an immutable value type → exact, self-validating, and equal-by-value.

🧰 **Retrieve: `value object` [L5] + `record` [L1]** — a `Money(amount, currency)` built on `BigDecimal` and an exact currency code (an `enum` [L1]); `Money` is immutable and value-equal, and the constructor rejects a negative or wrong-scale amount so an invalid `Money` can never exist.

### Thought 3 — a transfer has a lifecycle, not a boolean → enum / State

> "A transfer does not go from nothing to done in one step. While money is in flight the transaction is PENDING; then it either SUCCEEDS or FAILS. Those are the only phases, and each phase allows only certain moves — a PENDING transaction may become SUCCESS or FAILED, a SUCCESS one may not 'fail', and a FAILED one may not silently 'succeed'. That is a small, closed, ordered set, not free text and not a pair of booleans."

**Clarifying question #3 — "Does a transfer have phases (pending → success/failed) with phase-specific rules, or is it a flag?"**

*Observation that birthed it:* a transaction has a *lifecycle* — the same object behaves differently per phase, and the phase set is closed and known up front.

**The fork:** `boolean success` → can't express PENDING or the allowed moves; a closed phase type → the compiler guards the transitions.

🧰 **Retrieve: `enum` [L1]** — `TransactionStatus { PENDING, SUCCESS, FAILED }`, with the transitions guarded in the transaction's own methods (`markSuccess()`, `markFailed()` reject illegal moves). (`State` [L4] is the honest tool when each phase carries real behaviour — e.g. a refund is legal only from SUCCESS — but for a machine-coding round the enum + guarded transitions collapses it.)

### Thought 4 — three verbs, three use-cases → the service layer

> "Deposit, withdraw, and transfer are three different *intents*, and each does different work: deposit credits one account, withdraw debits one, transfer debits one *and* credits another as one unit. They are not one method with a `type` flag, and the caller should not assemble the steps itself — 'move money correctly' is exactly the business rule a wallet is trusted to own."

**Clarifying question #4 — "Does the caller run the debit/credit steps itself, or does one use-case class own each money movement as a transaction?"**

*Observation that birthed it:* each verb is an atomic business action that must hold its own rules (sufficient funds, one ledger write, one status change); exposing raw steps lets callers skip them.

**The fork:** callers mutate accounts directly → broken invariants; a use-case per intent → the rule is enforced in one place.

🧰 **Retrieve: Service Layer [L4]** — a `WalletService` exposing `deposit`, `withdraw`, `transfer` as use-case methods, and a `TransferManager` owning the debit+credit pair for transfers. Each use-case method owns its transaction boundary.

### Thought 5 — two threads, one balance → atomic transfer

> "A transfer is three steps: check the sender has enough, debit the sender, credit the receiver. Run that concurrently — or interleave it with a withdrawal — and two operations read the same balance and both spend it, or money is debited but never credited. 'Move money' is a read-modify-write on shared account state, and the whole debit+credit must be one atomic step."

**Clarifying question #5 — "Single-threaded demo, or concurrent deposits/withdrawals/transfers on the same accounts?"**

*Observation that birthed it:* `check(balance ≥ amount) → debit → credit` is the classic check-then-act / lost-update race, and a wallet is inherently concurrent (many transfers at once).

**The fork:** no guard → double-spend and half-moved money; an atomic critical section → the debit+credit cannot interleave.

🧰 **Retrieve: `synchronized` / `ReentrantLock` [L1]** — the transfer runs under a lock (per-account, or one wallet-wide lock) so *re-read balance → check → debit → credit* is one indivisible move, with the balance re-read *inside* the guard. For a transfer between two accounts, acquire both locks in a fixed `global lock order` [L3] (e.g. by account id) so A→B and B→A cannot deadlock; with a real database this becomes a transaction / `Unit of Work` [L4].

### Thought 6 — a retry must not double-debit → idempotency

> "A double-click, a network retry, or a client that times out and resends can submit the *same* transfer twice. 'Transfer ₹100' is meant to happen once; if the second copy debits again, the user loses ₹200. The operation must be exactly-once even though the caller may retry."

**Clarifying question #6 — "Can the same logical transfer arrive twice, and must the second arrival be a no-op?"**

*Observation that birthed it:* idempotency (property) [N] — a retry is indistinguishable from a new request unless the caller supplies an identity for the logical operation.

**The fork:** naive → a replay debits twice; a keyed operation → the replay is recognized and returns the original result.

🧰 **Retrieve: `idempotency key` [L3]** — the client sends a unique `idempotencyKey` per logical transfer; `WalletService` stores a `key → transaction` mapping and, on a duplicate key, returns the original transaction instead of debiting again.

### Thought 7 — the payment rail varies → a contract, not a concrete gateway

> "Whether the money actually moves over UPI, a bank, a card network, or the wallet's own internal balance is an implementation detail. The wallet service should not care which rail moves the money — it only needs to know *what* 'move money' can do, not *how* each provider does it."

**Clarifying question #7 — "Is there one fixed payment provider, or must the provider be swappable without touching the wallet logic?"**

*Observation that birthed it:* the caller should be coupled to a shape, not to a concrete class; a swapped provider must not ripple into the transfer logic.

**The fork:** call a concrete gateway → every swap ripples in; a contract → the service depends only on the interface.

🧰 **Retrieve: `interface` [L1] (+ program to interface [N])** — a `PaymentProvider` interface with `debit`/`credit`; `WalletService` and `TransferManager` hold references typed to the interface, so `UPIProvider`, `BankProvider`, `CardProvider`, or an internal `WalletProvider` are interchangeable.

### Thought 8 — in-memory now, DB later → repository

> "Where do accounts, the ledger, and transactions live? If the answer is 'a `HashMap` today, a durable store tomorrow', then the domain classes (Account, LedgerEntry, Transaction) must not know about storage — and a wallet, of all systems, must survive a restart without losing the ledger."

**Clarifying question #8 — "Is storage in-memory only, or swappable (and durable)?"**

*Observation that birthed it:* storage is an implementation detail that changes, and the ledger is the one thing that must never be lost.

**The fork:** domain classes touch a map directly → the storage decision leaks everywhere; a port → the domain depends on the contract, not the store.

🧰 **Retrieve: `Repository` [L4] + layered/clean architecture [L5]** — `AccountRepository`, `LedgerRepository`, and `TransactionRepository` as interfaces with `InMemory*` (later `Postgres*`) implementations; the domain depends on the port, not the storage.

---

## The collapse: tree → class diagram

```mermaid
classDiagram
    class Wallet {
        -String id
        -String ownerId
        -List~Account~ accounts
    }
    class Account {
        -String id
        -String ownerId
        -Currency currency
        +balance() Money
    }
    Wallet *-- Account

    class Money {
        -BigDecimal amount
        -Currency currency
    }

    class Ledger {
        -List~LedgerEntry~ entries
        +record(accountId, Money, Direction, transactionId) LedgerEntry
        +balanceOf(accountId) Money
    }
    class LedgerEntry {
        <<record>>
        -String id
        -String accountId
        -Money amount
        -Direction direction
        -String transactionId
        -Instant timestamp
    }
    class Direction {
        <<enumeration>>
        DEBIT
        CREDIT
    }
    Ledger *-- LedgerEntry
    LedgerEntry --> Money
    LedgerEntry --> Direction
    Account ..> Ledger

    class Transaction {
        -String id
        -String idempotencyKey
        -Money amount
        -TransactionStatus status
        +markSuccess() void
        +markFailed() void
    }
    class TransactionStatus {
        <<enumeration>>
        PENDING
        SUCCESS
        FAILED
    }
    Transaction --> TransactionStatus
    Transaction --> Money
    Transaction --> LedgerEntry

    class WalletService {
        -AccountRepository accounts
        -LedgerRepository ledger
        -TransactionRepository transactions
        -PaymentProvider provider
        -TransferManager transferManager
        +deposit(accountId, Money, idempotencyKey) Transaction
        +withdraw(accountId, Money, idempotencyKey) Transaction
        +transfer(fromId, toId, Money, idempotencyKey) Transaction
    }
    class TransferManager {
        -ReentrantLock lock
        +transfer(fromId, toId, Money, idempotencyKey) Transaction
    }
    WalletService o-- TransferManager

    class PaymentProvider {
        <<interface>>
        +debit(accountId, Money) void
        +credit(accountId, Money) void
    }
    class UPIProvider
    class BankProvider
    class InternalWalletProvider
    PaymentProvider <|.. UPIProvider
    PaymentProvider <|.. BankProvider
    PaymentProvider <|.. InternalWalletProvider
    WalletService o-- PaymentProvider

    class AccountRepository {
        <<interface>>
        +findById(id) Account
        +save(Account) void
    }
    class LedgerRepository {
        <<interface>>
        +append(LedgerEntry) void
        +entriesOf(accountId) List~LedgerEntry~
    }
    class TransactionRepository {
        <<interface>>
        +findByIdempotencyKey(key) Transaction
        +save(Transaction) void
    }
    class InMemoryLedgerRepository
    LedgerRepository <|.. InMemoryLedgerRepository
    WalletService ..> AccountRepository
    WalletService ..> LedgerRepository
    WalletService ..> TransactionRepository
```

---

## Tool-composition summary

| Fork | Tool retrieved | Level | Why *this* tool |
|---|---|---|---|
| balance is derived, not stored | `immutable object` + `record` (+ `enum`) | L3 / L1 | append-only ledger entries, debit+credit as a matched pair |
| money is not a float | `value object` + `record` | L5 / L1 | exact, currency-aware, un-buildable-invalid amount |
| a transfer has phases | `enum` (or **State**) | L1 / L4 | PENDING → SUCCESS / FAILED with guarded transitions |
| three verbs, three intents | **Service Layer** | L4 | one use-case per intent owning the transaction |
| two threads, one balance | `synchronized` / `ReentrantLock` (+ `global lock order`) | L1 / L3 | make check-then-act / debit+credit atomic |
| a retry must not double-debit | `idempotency key` | L3 | replay returns the original transaction |
| the payment rail varies | `interface` (+ program to interface) | L1 / N | provider is a swappable contract |
| in-memory now, DB later | **Repository** + layered/clean architecture | L4 / L5 | storage behind a port, ledger durable |

---

## Rote traps to avoid

- ❌ Opening with "we'll use a ledger + State + idempotency" before observing *why* (accountable money, a transaction lifecycle, an exactly-once retry).
- ❌ Modeling the balance as a stored `double`/field you add to and subtract from — the balance is the *sum* of immutable ledger entries, and money is an exact `Money` value, not a float.
- ❌ Treating a transfer as two independent operations (debit here, credit there) — it is one double-entry: two entries written as a single all-or-nothing move.
- ❌ Debit + credit outside a lock, or checking the balance *before* acquiring the guard — the balance must be re-read inside the same critical section, else two transfers double-spend it.
- ❌ `HashMap` for shared account/ledger state when the wallet is concurrent, and ignoring the two-account deadlock (A→B vs B→A) — lock in a fixed order.
- ❌ Forgetting idempotency — a retried `transfer` debits twice unless the operation is keyed.
- ❌ Collapsing deposit / withdraw / transfer into one method with a flag — they are distinct use-cases with distinct debit/credit shapes.
