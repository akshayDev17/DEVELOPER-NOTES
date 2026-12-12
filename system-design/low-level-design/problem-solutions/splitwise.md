# Splitwise — Thought Tree (with LLD-tool retrieval)

🔙 [Back to LLD Problem Solutions](./README.md) · [Back to the tool catalog](../tool-catalog.md)

> **Problem (verbatim, thin)**: "Design Splitwise (an expense sharing app)."

---

## Seed — observe, don't abstract

> "Before a single class, what *does* Splitwise do? A group of friends shares one expense — a ₹1200 dinner paid by Alice — and each owes a different amount: Bob 400, Carol 300, Alice the rest. The app records the **expense** (who paid, who participated, and how the amount is **split**), folds each split into a running **balance** per person (Alice is +700, Bob −400, Carol −300), and at settlement time **simplifies** the tangle of pairwise IOUs into the fewest cash transfers. So the verbs are **add expense**, **split**, **compute balances**, and **simplify debts**. Two objects stand out: the **expense** (an amount plus a *rule for how to divide it*) and the **balance sheet** (a map from each user to their net balance, positive for creditors, negative for debtors). Nothing else is given."

Two things to hold: the **expense** carries a *swappable rule for how it divides* — equal, exact, or percentage — and the **balance sheet** is a `user → net balance` map whose settle verb must collapse the debt graph to the fewest transfers.

---

## The thought stream (with tool retrieval)

### Thought 1 — "how much does each person owe" is not one rule → strategy

> "Splitting '₹1200 three ways' is not one rule. Three friends split a dinner *equally*; a group trip splits the hotel bill *exactly* (Alice paid for rooms, Bob for fuel); a shared flat splits rent *by percentage* (40/35/25 by room size). Each is a different way to turn 'one amount' into 'a share per person', and the caller ('add this expense') should not care which one runs."

**Clarifying question #1 — "Is the split rule fixed, or does it vary by expense (equal / exact / percentage)?"**

*Observation that birthed it:* "split" is a policy that differs per expense and grows over time; a new split type must not mean editing the manager.

**The fork:** hardcode `total / n` → breaks on exact and percentage splits; swappable → one interface with pluggable implementations.

🧰 **Retrieve: Strategy [L4]** — a `SplitStrategy` interface with `EqualSplitStrategy` / `ExactSplitStrategy` / `PercentageSplitStrategy`. A family of swappable algorithms behind one interface, picked per expense at runtime.

### Thought 2 — money is exact, not a floating-point number → value object

> "'₹1200' is not a `double`. A `double` cannot represent ₹0.10 exactly (`0.1 + 0.2 ≠ 0.3`), and splitting ₹100 three ways is 33.33… recurring — *someone* must take the rounding remainder. Money is a value: an integer number of cents plus a currency, equal by value, identity-less, and impossible to construct as a negative or `NaN` amount."

**Clarifying question #2 — "Are amounts raw `double`s, or a money type that can't be built invalid?"**

*Observation that birthed it:* floating-point drift and recurring thirds make "how much does Bob owe" non-exact; the answer must be an integer number of cents.

**The fork:** `double amount` → `0.1 + 0.2 ≠ 0.3` and negative money slips in; a money type → exact integer-cents arithmetic, value equality, and a defined rounding rule.

🧰 **Retrieve: value object [L5] (via immutable object [L3])** — `Money(long cents, Currency)` with `add`/`subtract`. Equal split computes `base = total / n` and hands the leftover cents to one participant, so the shares always sum exactly to the total.

### Thought 3 — an expense, once added, is history → immutable

> "Alice adds the dinner and settles it. A week later she 'fixes' the amount in place — and silently rewrites Bob's and Carol's balances, which already fed a settlement. An expense is a *recorded fact*: every later balance and transfer is derived from it, so it must not be edited after creation. A correction is a *new* entry, never a mutation of the old one."

**Clarifying question #3 — "Can a recorded expense be edited in place, or is it fixed once written?"**

*Observation that birthed it:* the balance sheet is a fold over the expense list; mutating a past expense rewrites the ledger behind the users' backs.

**The fork:** edit in place → a past correction silently re-derives everyone's balance; immutable → a correction is a new adjustment entry and history stays put.

🧰 **Retrieve: immutable object [L3] + `final` [L1]** — `Expense` freezes `paidBy`, `amount`, and `splits` at construction. The ledger is append-only, so re-running the fold over expenses always reaches the same balances.

### Thought 4 — who owes whom lives in a map → the balance sheet

> "After the dinner, 'who owes whom' is just one number per user: Alice +700, Bob −400, Carol −300. The balance sheet is not a list of pairwise edges — it is a *fold*: for every expense, credit the payer the full amount and debit each participant their share, accumulated into one `user → net balance` map."

**Clarifying question #4 — "Do we store pairwise debts, or one net balance per user?"**

*Observation that birthed it:* pairwise debts are redundant and mutually cancellable; the net balance per user is the lossless summary that settlement needs.

**The fork:** store every IOU edge → O(n²) edges that cancel; a net-balance map → one signed number per user, exact and minimal.

🧰 **Retrieve: HashMap [L2]** — `BalanceSheet` holds `Map<User, Money> balances`; `addExpense` does `balances.merge(payer, +amount)` and `balances.merge(participant, −share)` for each split.

### Thought 5 — settlement collapses the debt graph → min-cash-flow

> "The balances still imply redundant transfers: Bob owes Alice 700 and Carol owes Bob 300, so Bob's net is only −400 and Carol could pay Alice directly, skipping the middle hop. 'Settle' is not 'pay every IOU as written'; it is *minimize the number of transfers*, which the net balances already determine: repeatedly cancel the biggest creditor against the biggest debtor."

**Clarifying question #5 — "Do we settle every pairwise debt, or minimize the number of transfers?"**

*Observation that birthed it:* the balance sheet is a weighted directed graph (users are nodes, balances are edges), and paying it literally produces n² transfers where n−1 would do.

**The fork:** pay every recorded IOU → up to n² transfers; minimize → greedy min-cash-flow, at most n−1 transfers.

🧰 **Retrieve: Min-Heap [L2]** — `settle()` keeps a max-heap of creditors (positive balances) and a max-heap of debtors (negative balances, negated); it pops both tops, transfers `min(credit, debt)`, and re-inserts any remainder, repeating until both are empty. (This is the greedy min-cash-flow graph algorithm; the catalog's heap is the structure that makes "largest creditor, largest debtor" O(log n) per pick.)

### Thought 6 — the expense owns its splits; a split references a user → lifetime test

> "An expense *is* its splits — a `Split` (user + share) means nothing outside *some* expense, and 'which expense does this share belong to?' is part of its identity. But a split merely *references* a `User`, who lives on across many expenses. Delete the expense and its splits die with it; the user does not."

**Clarifying question #6 — "Does a split die with its expense, or outlive it?"**

*Observation that birthed it:* the *lifetime test* — if the whole is deleted, does the part go with it? The split dies with its expense; the referenced user does not.

**The fork:** splits floating independently → orphan shares and broken identity; an owned cluster → the expense is the unit, and its splits die with it.

🧰 **Retrieve: aggregate [L5] via the lifetime test [L3], Composition [N] vs Association [N]** — `Expense *-- Split` (composition: the split is owned by and dies with the expense), while `Split o-- User` and `Expense o-- User : paidBy` are looser references — the user outlives any expense.

### Thought 7 — two friends add an expense at once → the shared sheet is a race

> "Bob and Carol both record expenses against the group at the same moment. Both read Alice's balance, both add to it, and one of the writes is lost — the sheet is shared mutable state, and 'read balance → add share' is a check-then-act hazard."

**Clarifying question #7 — "Single-writer, or many users mutating the same group sheet at once?"**

*Observation that birthed it:* `read(balance) → act(merge)` on the shared `Map<User, Money>` is the classic lost-update shape, and a group is inherently concurrent.

**The fork:** unguarded map → one user's expense silently vanishes; guarded → each fold is atomic.

🧰 **Retrieve: `synchronized` / `ReentrantLock` [L1] + `ConcurrentHashMap` [L2]** — `addExpense` locks the fold (or uses `ConcurrentHashMap`'s atomic `merge`) so `read → add` cannot interleave and drop an update.

### Thought 8 — in-memory now, DB later → repository

> "Where do expenses live? If the answer is 'a `HashMap` today, Postgres tomorrow', then the domain classes (`Expense`, `BalanceSheet`) must not know about storage — they express 'add expense' and 'settle up', not `INSERT INTO expenses`."

**Clarifying question #8 — "Is storage in-memory only, or swappable?"**

*Observation that birthed it:* storage is an implementation detail that changes; the business rules (split, fold, settle) don't.

**The fork:** domain classes hold a DB handle → every storage swap rewrites the domain; a port → the domain depends on an interface it owns.

🧰 **Retrieve: Repository [L4] + layered architecture [L5]** — an `ExpenseRepository` interface with an `InMemoryExpenseRepository`; `ExpenseManager` depends on the port, not the storage, so Postgres tomorrow is a new adapter, not a domain rewrite.

---

## The collapse: tree → class diagram

```mermaid
classDiagram
    class User {
        -String id
        -String name
        -String email
    }

    class Money {
        -long cents
        -String currency
        +add(Money) Money
        +subtract(Money) Money
    }

    class Expense {
        -String id
        -User paidBy
        -Money amount
        -List~Split~ splits
        -String description
        -Instant createdAt
    }
    class Split {
        -User user
        -Money amount
    }
    Expense *-- Split
    Expense o-- User : paidBy
    Split o-- User

    class SplitStrategy {
        <<interface>>
        +computeSplits(Money total, List~User~ participants, Map~User, Money~ shares) List~Split~
    }
    class EqualSplitStrategy
    class ExactSplitStrategy
    class PercentageSplitStrategy
    SplitStrategy <|.. EqualSplitStrategy
    SplitStrategy <|.. ExactSplitStrategy
    SplitStrategy <|.. PercentageSplitStrategy

    class BalanceSheet {
        -Map~User, Money~ balances
        +record(Expense) void
        +netBalance(User) Money
        +settle() List~Transaction~
    }
    class Transaction {
        -User from
        -User to
        -Money amount
    }
    BalanceSheet ..> Transaction

    class ExpenseManager {
        -BalanceSheet sheet
        -ExpenseRepository expenses
        +addExpense(User paidBy, Money amount, List~User~ participants, SplitStrategy) Expense
        +showBalances() Map~User, Money~
        +settleUp() List~Transaction~
    }
    ExpenseManager *-- BalanceSheet
    ExpenseManager o-- SplitStrategy
    ExpenseManager ..> ExpenseRepository

    class ExpenseRepository {
        <<interface>>
        +save(Expense) void
        +findByUser(User) List~Expense~
    }
    class InMemoryExpenseRepository
    ExpenseRepository <|.. InMemoryExpenseRepository
```

---

## Tool-composition summary

| Fork | Tool retrieved | Level | Why *this* tool |
|---|---|---|---|
| split rule varies per expense | **Strategy** | L4 | family of swappable split algorithms behind one interface |
| amounts must be exact | **value object** (+ immutable object) | L5 / L3 | integer cents, value-equal, can't be built invalid |
| an expense is history | **immutable object** (+ `final`) | L3 / L1 | append-only ledger; a correction is a new entry |
| who owes whom | **HashMap** | L2 | one signed net balance per user |
| settle the fewest transfers | **Min-Heap** | L2 | greedy min-cash-flow: always cancel the biggest creditor vs debtor |
| expense owns its splits | **aggregate** (lifetime test, Composition vs Association) | L5 / L3 / N | the split dies with the expense; the user does not |
| two users, one sheet | `synchronized`/`ReentrantLock` + `ConcurrentHashMap` | L1 / L2 | make the read→merge fold atomic |
| in-memory now, DB later | **Repository** + layered architecture | L4 / L5 | storage behind a port |

---

## Rote traps to avoid

- ❌ Opening with "we'll use Strategy + HashMap + Min-Heap" before observing *why* (swappable split rule, net-balance fold, debt-graph minimization).
- ❌ Modeling amounts as `double` — `0.1 + 0.2 ≠ 0.3` and ₹100/3 never closes; money must be integer cents in a value object.
- ❌ Allowing an expense to be edited in place after it has fed a settlement — a correction is a new entry, never a mutation of the old one.
- ❌ Settling by replaying every pairwise IOU instead of collapsing the debt graph — redundant hops cancel, and min-cash-flow settles in at most n−1 transfers.
- ❌ Storing pairwise debt edges when one `user → net balance` map is the lossless, minimal summary.
- ❌ Composition vs Association chosen by habit instead of the lifetime test (splits die with the expense; users do not).
