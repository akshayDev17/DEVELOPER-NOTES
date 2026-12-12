# Vending Machine — Thought Tree (with LLD-tool retrieval)

🔙 [Back to LLD Problem Solutions](./README.md) · [Back to the tool catalog](../tool-catalog.md)

> **Problem (verbatim, thin)**: "Design a vending machine."

---

## Seed — observe, don't abstract

> "Before a single class, what *does* a vending machine do? A customer inserts a coin, presses a button to select an item, and the machine either pushes the item out or refuses and gives the money back. So the verbs are **insert coin**, **select item**, **dispense**, and **return change**. And the machine is not a stateless function: the same 'select' means nothing while the machine is idle, but means 'give me a Coke' once money is in, and means 'too late' while an item is already dropping. The machine's behavior depends on its **phase** — idle vs. has-money vs. dispensing vs. sold-out — and every input (the coin, the selection) must be **validated**. Nothing else is given."

Two things to hold: **insert coin / select item / dispense / return change** are the verbs, and the **phase** (idle → has-money → dispensing → sold-out) is the stateful thing the machine lives in.

---

## The thought stream (with tool retrieval)

### Thought 1 — behavior depends on the phase → state

> "A button press is meaningless with no money in, and a coin is meaningless while an item is already dropping. The verbs don't change — `insertCoin`, `selectItem`, `dispense` — but what each one *does* is decided by the phase the machine is in."

**Clarifying question #1 — "Is the machine a flag (`boolean hasMoney`), or does it live in phases with phase-specific rules?"**

*Observation that birthed it:* insert/select/dispense behave differently depending on whether money is in, whether an item is stocked, and whether a dispense is already in progress.

**The fork:** `boolean hasMoney` → too weak (can't express dispensing-in-progress or per-item sold-out); phases → each phase is its own object with its own rules.

🧰 **Retrieve: State [L4]** — `IdleState` / `HasMoneyState` / `DispensingState` / `SoldOutState` behind one `VendingMachineState` contract; the machine delegates each verb to its current state, and the state decides and advances itself.

### Thought 2 — a coin must be identified and verified → chain of responsibility

> "'Insert coin' is not 'add to a running total'. The thing inserted might be a nickel, a dime, a quarter — or a slug. Before it is accepted it must be *identified*, and each denomination needs different physical checks."

**Clarifying question #2 — "How is a coin validated — one monolithic check, or a chain where each validator owns one denomination and forwards the rest?"**

*Observation that birthed it:* there is no single test for "a coin"; there is a line of denomination-specific checks ending in a reject.

**The fork:** one big `if/else` over coin properties → brittle and coupled; a chain → each validator accepts its own denomination and passes unrecognized coins along.

🧰 **Retrieve: Chain of Responsibility [L4]** — `NickelValidator → DimeValidator → QuarterValidator → RejectValidator`, each handler returning the recognized `Coin` or delegating to its `next`.

### Thought 3 — "what's in stock" is a key→count lookup → map

> "'Select item' has to know whether the item is actually there, and 'dispense' has to make that count go down. That is a lookup from item to a remaining count, hit on every single selection."

**Clarifying question #3 — "How do we track what's in stock?"**

*Observation that birthed it:* stock is a key→count relationship (item → how many left), read and decremented on every dispense.

**The fork:** a list of items → O(n) scan and fragile counts; a map `item → count` → O(1) lookup and one decrement site.

🧰 **Retrieve: HashMap [L2]** — `Map<ItemType, Integer> inventory`; `dispense` decrements, and a count reaching zero is what flips that item into sold-out.

### Thought 4 — coins and items are closed, known sets → enum

> "Coins are NICKEL, DIME, QUARTER — a fixed, known set, each with a value. Items are COKE, PEPSI, WATER — a fixed set, each with a price. Neither is an open-ended string."

**Clarifying question #4 — "Are coins and items open-ended strings, or a closed, known set?"**

*Observation that birthed it:* the valid denominations and products are fixed at build time and each carries a value/price; a string invites typos and lets invalid values in.

**The fork:** open strings → invalid coins and items slip through; a closed `enum` → a compile-time set where each constant carries its value/price.

🧰 **Retrieve: `enum` [L1]** — `enum Coin { NICKEL(5), DIME(10), QUARTER(25) }` and `enum ItemType { COKE(25), PEPSI(35), WATER(20) }`; the value/price rides the constant, so no separate lookup table is needed.

### Thought 5 — every phase answers the same verbs → interface vs abstract class

> "All four phases answer the same four verbs — `insertCoin`, `selectItem`, `dispense`, `returnChange` — but each phase allows only some of them. The machine calls one contract; the current phase decides what actually happens."

**Clarifying question #5 — "Do the phases share a pure interface, or an abstract base that holds the shared context and defaults the disallowed actions?"**

*Observation that birthed it:* every state needs a handle back on the machine, and mostly *no-ops* the verbs it disallows; a pure interface forces every state to rewrite that boilerplate.

**The fork:** pure interface → each state reimplements boilerplate and stores its own context; abstract class → one shared context field plus default "refuse this action" bodies, subclasses override only the legal transitions.

🧰 **Retrieve: `interface` [L1] / `abstract class` [L1]** — `VendingMachineState` as an abstract class holding the `VendingMachine` reference and defaulting disallowed verbs to "return the coin / do nothing"; `IdleState` overrides `insertCoin`, `HasMoneyState` overrides `selectItem`, and so on.

### Thought 6 — sold-out is per-item, not per-machine → map + state compose

> "'Sold out' is not a fact about the whole machine. It can be out of water and still vend Coke. Sold-out is one item's count hitting zero."

**Clarifying question #6 — "Is sold-out a machine-wide state, or a per-item condition read at selection time?"**

*Observation that birthed it:* the sold-out decision happens when a specific item is selected — it is a lookup result, not a global mode.

**The fork:** a global `soldOut` flag → blocks items that are still stocked; a per-item count checked at selection → correct, and it routes only that selection into `SoldOutState`.

🧰 **Retrieve: HashMap [L2] (again) + State [L4]** — `inventory.get(item) == 0` decides whether `selectItem` advances to `DispensingState` or `SoldOutState`; the map and the state machine *compose* rather than duplicate each other.

### Thought 7 — change comes out of a coin pool → a second map

> "After the item drops, the machine must return the excess — inserted 50, item is 35, give back 15. That change comes out of a physical pool of coins the machine holds, and the pool itself depletes as change is given."

**Clarifying question #7 — "Where does change come from, and can the machine promise coins it doesn't hold?"**

*Observation that birthed it:* returning change is a second coin flow — a coin inventory, read and decremented, distinct from the product inventory.

**The fork:** treat change as an afterthought → the machine can promise coins it doesn't have; a coin pool → the machine returns real coins and knows when it's out.

🧰 **Retrieve: HashMap [L2] (again)** — `Map<Coin, Integer> coinPool`, decremented as change is handed back; change is computed in integer cents, never floats. This is the *second* inventory map — the same tool reached by a different cue, exactly what the catalog predicts.

---

## The collapse: tree → class diagram

```mermaid
classDiagram
    class VendingMachine {
        -VendingMachineState state
        -Map~ItemType, Integer~ inventory
        -Map~Coin, Integer~ coinPool
        -int insertedAmount
        +insertCoin(Coin) void
        +selectItem(ItemType) void
        +dispense() void
        +returnChange() void
        +setState(VendingMachineState) void
    }

    class VendingMachineState {
        <<abstract>>
        #VendingMachine machine
        +insertCoin(Coin) void
        +selectItem(ItemType) void
        +dispense() void
        +returnChange() void
    }
    class IdleState
    class HasMoneyState
    class DispensingState
    class SoldOutState
    VendingMachineState <|-- IdleState
    VendingMachineState <|-- HasMoneyState
    VendingMachineState <|-- DispensingState
    VendingMachineState <|-- SoldOutState
    VendingMachine o-- VendingMachineState : current phase

    class CoinValidator {
        <<abstract>>
        -CoinValidator next
        +validate(Coin) Coin
        +setNext(CoinValidator) void
    }
    class NickelValidator
    class DimeValidator
    class QuarterValidator
    class RejectValidator
    CoinValidator <|-- NickelValidator
    CoinValidator <|-- DimeValidator
    CoinValidator <|-- QuarterValidator
    CoinValidator <|-- RejectValidator
    VendingMachine ..> CoinValidator : validates coin

    class Coin {
        <<enum>>
        NICKEL
        DIME
        QUARTER
    }
    class ItemType {
        <<enum>>
        COKE
        PEPSI
        WATER
    }
    VendingMachine ..> Coin
    VendingMachine ..> ItemType
```

---

## Tool-composition summary

| Fork | Tool retrieved | Level | Why *this* tool |
|---|---|---|---|
| behavior depends on phase | **State** | L4 | same object, phase-specific rules |
| coin must be identified & verified | **Chain of Responsibility** | L4 | denomination-specific checks with fallthrough |
| track what's in stock | `HashMap` | L2 | item → count, O(1) lookup + decrement |
| coins/items are closed sets | `enum` | L1 | compile-time set carrying value/price |
| phases share one contract | `interface` / `abstract class` | L1 | shared context + default no-ops |
| sold-out is per-item | `HashMap` + **State** (compose) | L2 / L4 | `count == 0` routes into `SoldOutState` |
| change from a coin pool | `HashMap` (2nd) | L2 | second inventory: coin → count |

---

## Rote traps to avoid

- ❌ Opening with "we'll use State + Chain of Responsibility" before observing *why* (phase-dependent behavior, denomination-specific validation).
- ❌ Modeling the machine as `boolean hasMoney` — it can't express dispensing-in-progress or per-item sold-out.
- ❌ One big `if/else` coin validator — denominations need different checks and will grow; that's a chain, not a branch.
- ❌ Tracking money in `double`/`float` — change must be computed in integer cents.
- ❌ Reaching for `ConcurrentHashMap`/locks on a single-user machine — one customer at a time; there is no shared-state race to guard.
