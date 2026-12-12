# Stock Brokerage — Thought Tree (with LLD-tool retrieval)

🔙 [Back to LLD Problem Solutions](./README.md) · [Back to the tool catalog](../tool-catalog.md)

> **Problem (verbatim, thin)**: "Design a stock brokerage / trading exchange (Zerodha-lite)."

---

## Seed — observe, don't abstract

> "Before a single class, what *does* a trading exchange do? A trader sends an order — 'buy 100 RELIANCE at ₹2,500' — and the exchange must match it against someone else's resting order on the *opposite* side: a buy is matched against the best sell, a sell against the best buy, and at each price the *oldest* order fills first. When the two sides agree on a price, the trade executes and both traders' holdings change. So the verbs are **place order**, **match**, **execute**, and **update portfolio**; and the central object is the **order** — an instruction that is either filled against the book or *rests* in it until a match arrives. Nothing else is given."

Three things to hold: the verbs are **place order / match / execute / update portfolio**; every order matches against the **opposite side**; and **price-time priority** — best price first, oldest first — decides both who matches and who rests.

---

## The thought stream (with tool retrieval)

### Thought 1 — an order's side and type are a closed set → enum

> "An order is a *buy* or a *sell*, and it is a LIMIT order ('at ₹2,500 or better') or a MARKET order ('whatever the best price is right now'). Those are two closed, known-up-front axes — a side and a type — and each axis changes what matching does, so neither can be a free-form string."

**Clarifying question #1 — "What order sides and types do we support?"**

*Observation that birthed it:* the "same" noun (an order) is secretly the product of two closed axes, and matching must branch on both.

**The fork:** open strings → typo-prone, unbounded, silent bugs; a closed set → an enum per axis.

🧰 **Retrieve: `enum` [L1]** — `Side { BUY, SELL }` and `OrderType { LIMIT, MARKET }`. The closed allow-list: in-process a plain enum (the schema world would map it to `CHECK IN` or a lookup table).

### Thought 2 — an order is frozen at placement → record

> "Price-time priority only stays well-defined if a resting order keeps the price and the arrival order it entered with. An order you can mutate after placement can be silently re-ranked — a ₹2,500 buy edited to ₹2,510 just jumped the queue. So an order is a *value* captured at the moment of placement, not a stateful object that evolves."

**Clarifying question #2 — "Does an order change after it is placed?"**

*Observation that birthed it:* the matching rule ranks orders by two fixed attributes (price, then time), so an order must be frozen the instant it is admitted.

**The fork:** mutable fields → re-ranking mid-flight and no trustworthy priority; freeze at construction → a value.

🧰 **Retrieve: `record` [L1] + immutability / `immutable object` [L3]** — `Order` is a record carrying `id`, `stock`, `side`, `type`, `price` (absent for MARKET), `quantity`, and a `timestamp`/sequence number. The book only ever *adds* or *removes* whole orders; it never edits one.

### Thought 3 — best price first, oldest first is a total order → the book is a sorted structure

> "'Match against the best opposite price, and at that price the oldest order' is a *total order* over resting orders: rank by price, then by arrival time. A `HashMap` or a flat list cannot hand me 'the best' cheaply — the structure itself must keep orders sorted, and every incoming order has to find that extremum fast."

**Clarifying question #3 — "How do we find the best price, and the oldest order at it, quickly?"**

*Observation that birthed it:* matching is a repeated find-the-extremum, keyed by *two* attributes (price, then time) — the definition of a sorted structure.

**The fork:** a flat collection → O(n) scan on every incoming order; a sorted map keyed by price with a FIFO queue per level → the best price and its oldest order fall out in O(log n)/O(1).

🧰 **Retrieve: `TreeMap` [L2]** (the sorted structure; a **`Min-Heap` / `Max-Heap` [L2]** per side is the alternative) **+ a `queue` / `doubly-linked list` [L2] per price level** — `TreeMap<Price, Queue<Order>>` is the price-time book: the map sorts by price, each level's queue preserves arrival order, and the matcher takes from the head. Because the exchange trades many stocks, books themselves live in a `HashMap<Stock, OrderBook>` [L2].

### Thought 4 — the two sides are mirror extrema, and matching crosses to the opposite book → the rule is a strategy

> "A buy wants the *lowest* sell, a sell wants the *highest* buy — so the book is really two mirror structures, and matching is 'cross to the opposite side and take from its best end'. And 'price-time priority' is not the only way to split a match: an exchange might instead allocate *pro-rata* across the best level, or favour the *largest* order first. The rule that decides *who gets filled, in what order* is an algorithm the caller shouldn't be pinned to."

**Clarifying question #4 — "Is the matching rule fixed, or must it vary?"**

*Observation that birthed it:* "which resting orders get filled, in what order" is a policy that differs by venue and product, independent of the book's mechanics.

**The fork:** hardcode price-time → the engine edits itself to add pro-rata; make it swappable → one interface, several algorithms.

🧰 **Retrieve: Strategy [L4]** — a `MatchingStrategy` interface with `PriceTimeMatchingStrategy` (and, later, `ProRataMatchingStrategy`); the `MatchingEngine` holds the strategy and asks it "against this incoming order, who fills?" while the strategy reads the sorted book.

### Thought 5 — a MARKET order can't rest, a LIMIT order can → the type drives construction

> "The two order types don't even carry the same fields: a LIMIT order has a price and can rest when it can't fully fill; a MARKET order has *no* price and must consume the best liquidity right now or be rejected. Building 'the right order for the type' is a *creation* decision with a validation rule attached — you cannot construct a MARKET order with a price, or a LIMIT order without one."

**Clarifying question #5 — "Who builds the order, and how does the type shape it?"**

*Observation that birthed it:* the type→construction mapping is a repeated decision (API boundary, tests) with per-type validity, and it should live in exactly one place.

**The fork:** scattered `new Order(...)` → callers hand-validate and drift; centralize → a factory owns the type switch and the price-presence rule.

🧰 **Retrieve: Factory [L4]** — `OrderFactory.create(side, type, price?, qty, stock)` refuses a MARKET-with-price or a LIMIT-without-price. The single tolerated place that maps a type to a concrete, valid instance.

### Thought 6 — executing a trade changes two people's holdings → the portfolio is a position map

> "A fill is a real exchange of value: the buyer's quantity of a stock goes up, the seller's goes down. Each trader's book of holdings is a per-stock position, looked up by the stock the trade touched — an exact-key lookup, never a scan or a range."

**Clarifying question #6 — "What does a trade mutate, and how is it looked up?"**

*Observation that birthed it:* a fill mutates *positions keyed by stock*, and "update my holdings for RELIANCE" is an exact-key access.

**The fork:** a list of positions → O(n) to find the stock; a map keyed by stock → O(1) position lookup and update.

🧰 **Retrieve: `HashMap` [L2]** — `Portfolio` holds `HashMap<Stock, Position>`, where a `Position` is quantity (and optionally average price). The engine updates both counterparties' portfolios as the last step of a match.

### Thought 7 — many traders, one book → the match is shared, mutable state

> "Orders arrive from many traders at once, and every match reads *and* mutates the same book. 'Take the best price, then the oldest order, then write both portfolios' is one atomic check-then-act: two threads matching the same resting order would double-fill it."

**Clarifying question #7 — "Single-threaded, or concurrent?"**

*Observation that birthed it:* the book is shared mutable state and matching is an atomic read-modify-write; trading is inherently concurrent.

**The fork:** no guard → lost updates and double-fills; guard → either lock the book, or confine matching to one thread.

🧰 **Retrieve: `synchronized` / `ReentrantLock` [L1] (+ `ConcurrentHashMap` [L2] for the books map) — or `thread confinement` [L3]** — real matching cores are often single-threaded per book: one thread owns a book, so the whole match is atomic by confinement and needs no lock.

### Thought 8 — in-memory now, a ledger later → storage behind a port

> "Where do orders, fills, and portfolios live? If the answer is 'a `HashMap` today, Postgres (or an event log) tomorrow', then the domain classes — `Order`, `OrderBook`, `Portfolio` — must not know about storage, and the engine must not reach into a map directly."

**Clarifying question #8 — "Is storage in-memory only, or swappable?"**

*Observation that birthed it:* storage is an implementation detail that changes (and a trading system *will* need a durable ledger); the matching rules don't.

**The fork:** the engine talks to `HashMap`/DB directly → the domain leaks storage; hide it → the engine depends on a port.

🧰 **Retrieve: Repository [L4] + clean/layered architecture [L5]** — `OrderBookRepository` / `PortfolioRepository` interfaces with `InMemory*` implementations; the engine depends on the port, not the storage.

---

## The collapse: tree → class diagram

```mermaid
classDiagram
    class Order {
        <<record>>
        -String id
        -Stock stock
        -Side side
        -OrderType type
        -double price
        -int quantity
        -Instant timestamp
    }
    class Side {
        <<enumeration>>
        BUY
        SELL
    }
    class OrderType {
        <<enumeration>>
        LIMIT
        MARKET
    }
    Order --> Side
    Order --> OrderType
    Order --> Stock

    class OrderBook {
        -TreeMap~double, Queue~Order~~ bids
        -TreeMap~double, Queue~Order~~ asks
        +add(Order) void
        +bestBid() Order
        +bestAsk() Order
    }
    OrderBook *-- Order

    class MatchingEngine {
        -MatchingStrategy strategy
        +placeOrder(Order) List~Trade~
    }
    class MatchingStrategy {
        <<interface>>
        +match(Order, OrderBook) List~Trade~
    }
    class PriceTimeMatchingStrategy
    class ProRataMatchingStrategy
    MatchingStrategy <|.. PriceTimeMatchingStrategy
    MatchingStrategy <|.. ProRataMatchingStrategy
    MatchingEngine o-- MatchingStrategy
    MatchingEngine ..> OrderBook

    class OrderFactory {
        +create(side, type, price, qty, stock) Order
    }
    OrderFactory ..> Order

    class Stock

    class Portfolio {
        -HashMap~Stock, Position~ positions
        +apply(Trade) void
    }
    class Position {
        -Stock stock
        -int quantity
    }
    Portfolio *-- Position
    Portfolio --> Stock

    class Trade {
        -Order buy
        -Order sell
        -int quantity
        -double price
    }
    MatchingEngine ..> Trade

    class PortfolioRepository {
        <<interface>>
    }
    class InMemoryPortfolioRepository
    PortfolioRepository <|.. InMemoryPortfolioRepository
    MatchingEngine ..> PortfolioRepository
```

---

## Tool-composition summary

| Fork | Tool retrieved | Level | Why *this* tool |
|---|---|---|---|
| side + type are a closed set | `enum` | L1 | closed allow-list; matching branches on it |
| an order is frozen at placement | `record` + immutability | L1 / L3 | a value that can't be re-ranked |
| best price first, oldest first | `TreeMap` (+ `Min-Heap` alt) + per-level queue | L2 | sorted structure = price-time priority |
| matching rule varies | **Strategy** | L4 | swappable allocation behind one interface |
| type shapes construction | **Factory** | L4 | one place owns the type switch + validity |
| a fill mutates holdings | `HashMap` | L2 | positions keyed by stock, O(1) |
| many traders, one book | `synchronized`/`ReentrantLock` + `ConcurrentHashMap` (or thread confinement) | L1 / L2 / L3 | make the match atomic |
| in-memory now, ledger later | **Repository** + clean layering | L4 / L5 | storage behind a port |

---

## Rote traps to avoid

- ❌ Opening with "TreeMap + record + HashMap" before observing *why* (price-time priority is a total order, an order is a frozen value, a fill mutates positions keyed by stock).
- ❌ Modeling an order with mutable fields — price-time priority silently breaks the moment a resting order is edited; the order must be a `record`/immutable value.
- ❌ Modeling BUY/SELL (or LIMIT/MARKET) as subclasses (`BuyOrder`/`SellOrder`) — each is a closed two-value discriminator, not a family with different behaviour; an `enum` is the honest tool (and strings are worse).
- ❌ A `HashMap<Order>` as the book — "the best price, oldest first" can't fall out of an unordered map; the book needs a sorted structure (`TreeMap`/heap) plus per-price FIFO order.
- ❌ Forgetting the opposite side — matching is symmetric across two mirror books (a buy book's best is the highest bid, a sell book's best the lowest ask); one book with one comparator serves neither.
- ❌ Giving a MARKET order a price field, or letting it rest — a market order carries no price and cannot rest; the type drives construction (Factory) and the rest-vs-consume branch.
- ❌ Ignoring concurrency — two threads matching the same resting order double-fill it; the match is an atomic check-then-act on shared state (lock it, or confine matching to one thread).
