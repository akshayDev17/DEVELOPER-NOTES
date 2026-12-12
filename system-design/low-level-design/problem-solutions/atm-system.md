# ATM System — Thought Tree (with LLD-tool retrieval)

🔙 [Back to LLD Problem Solutions](./README.md) · [Back to the tool catalog](../tool-catalog.md)

> **Problem (verbatim, thin)**: "Design an ATM."

---

## Seed — observe, don't abstract

> "Before a single class, what *does* an ATM do? A card goes in, a PIN is verified, an amount is chosen, cash comes out — so the verbs are **insert card**, **enter PIN**, **select amount**, **dispense cash**, and each is legal only in its own phase, which makes the machine a **stateful session** (card in? PIN verified? cash out?); and cash never comes out as one lump, it is dispensed in **denominations** — a ladder of note handlers. Nothing else is given."

Two things to hold: the **session-phase machine** (behavior depends on phase) and the **denomination chain** (cash is dispensed note-by-note).

---

## The thought stream (with tool retrieval)

### Thought 1 — the ATM's behavior depends on the session phase → state

> "After I insert the card, 'insert card' is no longer a valid action and 'enter PIN' becomes valid. After the PIN is verified, 'select amount' opens up; only after that may cash be dispensed. The same ATM object accepts *different* actions in *different* phases — and most actions are simply illegal in the wrong phase."

**Clarifying question #1 — "Is the ATM a pile of flags, or a machine whose phase decides what is legal next?"**

*Observation that birthed it:* the verbs arrive in a strict order, and each verb is valid in exactly one phase.

**The fork:** booleans (`cardIn`, `pinOk`) + scattered `if`s → cannot forbid illegal sequences; phases → each phase is its own object that implements only the actions legal in it.

🧰 **Retrieve: State [L4]** — an `ATMState` contract with `IdleState` / `CardInsertedState` / `PinAuthenticatedState` / `CashDispensingState`; the `ATM` delegates the current action to its current state, and each state performs the transition to the next. (For a machine-coding round you may collapse this to an **enum + guarded transitions [L1]**, but State is the honest tool for phase-gated behaviour.)

### Thought 2 — phases, transaction kinds, and note values are a closed set → enum

> "The phases I just named — and the transaction kinds, and the note values — are not open text. 'Withdraw' vs 'balance check' vs 'deposit', and 2000 / 500 / 100: these are a small, closed, known list that should not be a `String`."

**Clarifying question #2 — "Are these values a closed known set, or free-form input?"**

*Observation that birthed it:* transaction kinds and note denominations are a fixed vocabulary, not user-authored text.

**The fork:** `String` → typos, no exhaustiveness, `"withdrawl"` compiles; a closed type → compiler-checked.

🧰 **Retrieve: `enum` [L1]** — `TransactionType { WITHDRAW, CHECK_BALANCE, DEPOSIT }` and `Denomination { TWO_THOUSAND, FIVE_HUNDRED, HUNDRED }`. The closed set becomes a type, so a typo cannot compile and a `switch` over it can be exhaustive.

### Thought 3 — the ATM calls through a contract it doesn't own the details of → interface

> "The ATM shouldn't care *which* phase it's in to call the action — it just calls `enterPin()` on the current phase and lets the phase behave. Likewise, whoever asks for cash shouldn't care which handler serves it. Both are 'what you can do, not how'."

**Clarifying question #3 — "What single contract does the ATM call through, regardless of phase?"**

*Observation that birthed it:* the caller (the ATM) and the receiver (the phase / the handler) should be coupled only to a contract.

**The fork:** call concrete classes directly → every new phase/handler ripples into the caller; a contract → the caller depends on the shape only.

🧰 **Retrieve: `interface` [L1] (+ program to interface [N])** — `ATMState` and `DispenseHandler` as interfaces; the ATM holds a field typed `ATMState`, never `IdleState`. A new state or denomination is added without touching the caller.

### Thought 4 — every handler shares the same skeleton → abstract class

> "Every dispenser handler needs the same plumbing: a slot for the next handler and a `setNext()`. That body is identical whether the handler serves 2000s or 100s, so it belongs in a shared, partially-built base — not re-typed in each concrete handler."

**Clarifying question #4 — "Do the handlers share enough body to justify a partial base, or is the contract all there is?"**

*Observation that birthed it:* the `next` reference + `setNext()` is duplicated across every denomination handler.

**The fork:** pure interface only → each handler re-implements `next`/`setNext`; a partial base → the shared skeleton lives once.

🧰 **Retrieve: `abstract class` [L1]** — an abstract `DispenseHandler` with a `next` field, a `setNext()`, and an abstract `dispense(amount)`; `TwoThousandDispenser` / `FiveHundredDispenser` / `HundredDispenser` extend it and fill only their own dispense step.

### Thought 5 — cash is dispensed in denominations → chain of responsibility

> "'Dispense cash' is not one action. ₹2600 is not a single lump — it is 1×2000 + 1×500 + 1×100, and each note type knows only its own pile. A hardcoded `if (amount >= 2000) … else if (amount >= 500) …` bakes the ladder in and breaks the moment a new note is introduced."

**Clarifying question #5 — "How do we break an amount into notes without hardcoding the denomination ladder?"**

*Observation that birthed it:* denominations form an ordered ladder, and each rung handles what it can and forwards the rest.

**The fork:** a single method with nested denomination `if`s → order and set hardcoded; a chain → each handler tries its note and passes the remainder to the next.

🧰 **Retrieve: Chain of Responsibility [L4]** — `TwoThousandDispenser → FiveHundredDispenser → HundredDispenser`; each `dispense(amount)` takes what it can (`amount / note`) and calls `next.dispense(amount % note)`. Add a new denomination by splicing one more link, never by editing a ladder of `if`s.

### Thought 6 — the ATM reaches the account it does not own → association

> "To verify the PIN and debit the balance, the ATM must reach the customer's `BankAccount`. But that account lives in the bank and outlives the session — if the ATM is switched off, the account must not vanish with it. The ATM *uses* the account; it does not *own* it."

**Clarifying question #6 — "Does the ATM own the account, or merely hold a reference to it?"**

*Observation that birthed it:* the lifetime test — the account survives the session (and the machine), so it cannot be a part of the ATM.

**The fork:** composition → the ATM would create/destroy the account (wrong); association → a reference the account's lifecycle outlives.

🧰 **Retrieve: Association [N] (via the lifetime test [L3])** — `ATM --> BankAccount`: the ATM holds a reference and calls `verifyPin()` / `debit()` on it, but the account's lifecycle is owned by the bank, not the machine.

### Thought 7 — debit-then-dispense must not half-complete → atomicity

> "'Select amount' triggers two steps that must happen together: debit the account, then dispense the cash. If the machine jams *after* debiting, the customer loses money; if it dispenses *before* the debit commits and the debit fails, the bank does. And the account balance is shared — a teller or an online transfer could race the same balance."

**Clarifying question #7 — "Must the debit and the dispense commit as one unit, against a shared balance?"**

*Observation that birthed it:* debit→dispense is a two-step, and the account balance is shared mutable state (a check-then-act hazard).

**The fork:** independent steps → a half-completed transaction loses someone's money; one atomic unit → both or neither.

🧰 **Retrieve: `synchronized` [L1] (or a transaction / Unit of Work [L4])** — guard the balance check-and-debit so it cannot interleave with another transaction, and treat debit+dispense as one critical section (or transaction) that rolls back on failure.

---

## The collapse: tree → class diagram

```mermaid
classDiagram
    class ATM {
        -ATMState state
        -DispenseHandler dispenser
        -BankAccount account
        -int enteredAmount
        +insertCard() void
        +enterPin(int) void
        +selectAmount(int) void
        +dispenseCash() void
        +setState(ATMState) void
    }

    class ATMState {
        <<interface>>
        +insertCard() void
        +enterPin(int) void
        +selectAmount(int) void
        +dispenseCash() void
    }
    class IdleState
    class CardInsertedState
    class PinAuthenticatedState
    class CashDispensingState
    ATMState <|.. IdleState
    ATMState <|.. CardInsertedState
    ATMState <|.. PinAuthenticatedState
    ATMState <|.. CashDispensingState
    ATM o-- ATMState : current phase

    class DispenseHandler {
        <<abstract>>
        -DispenseHandler next
        +setNext(DispenseHandler) void
        +dispense(int) void
    }
    class TwoThousandDispenser
    class FiveHundredDispenser
    class HundredDispenser
    DispenseHandler <|-- TwoThousandDispenser
    DispenseHandler <|-- FiveHundredDispenser
    DispenseHandler <|-- HundredDispenser
    DispenseHandler o-- DispenseHandler : next
    ATM o-- DispenseHandler : first link

    class BankAccount {
        -String accountNumber
        -int balance
        +verifyPin(int) boolean
        +debit(int) void
    }
    ATM --> BankAccount : association

    class TransactionType {
        <<enumeration>>
        WITHDRAW
        CHECK_BALANCE
        DEPOSIT
    }
    class Denomination {
        <<enumeration>>
        TWO_THOUSAND
        FIVE_HUNDRED
        HUNDRED
    }
```

---

## Tool-composition summary

| Fork | Tool retrieved | Level | Why *this* tool |
|---|---|---|---|
| behavior depends on session phase | **State** | L4 | same object acts differently per phase |
| phases/kinds/note values are a closed set | `enum` | L1 | closed vocabulary, compiler-checked |
| caller programs against a shape | `interface` (+ program to interface) | L1 / N | phase & handler contracts |
| handlers share identical plumbing | `abstract class` | L1 | partially-built base with shared `next` skeleton |
| amount → notes of 2000/500/100 | **Chain of Responsibility** | L4 | each handler serves its note, forwards the remainder |
| ATM reaches an account it doesn't own | **Association** (lifetime test) | N / L3 | reference, not ownership |
| debit + dispense must commit together | `synchronized` (or transaction / Unit of Work) | L1 / L4 | make check-then-act atomic |

---

## Rote traps to avoid

- ❌ Opening with "we'll use State + Chain of Responsibility + enum" before observing *why* (session phase, denomination ladder, closed set).
- ❌ Modeling the session as booleans `cardIn` / `pinOk` / `cashOut` instead of phases that *forbid* illegal transitions.
- ❌ A single `dispense(amount)` method with nested `if (amount >= 2000) …` — hardcodes the denomination ladder; use a chain.
- ❌ Making the ATM *own* the `BankAccount` (composition) when it only references it for PIN verification and debit.
- ❌ Treating debit and dispense as two independent steps — a jam after debiting loses the customer's money; the two must be atomic.
