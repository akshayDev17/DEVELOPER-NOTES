# E-Commerce Cart & Checkout — Thought Tree (with LLD-tool retrieval)

🔙 [Back to LLD Problem Solutions](./README.md) · [Back to the tool catalog](../tool-catalog.md)

> **Problem (verbatim, thin)**: "Design an e-commerce shopping cart and checkout (Amazon / Flipkart)."

---

## Seed — observe, don't abstract

> "Before a single class, what *does* an e-commerce cart and checkout do? A user **adds** products to a **cart**, quantities accumulate into a running total, then at **checkout** the system **applies** discounts/coupons/tax to that total, **reserves** the stock so the items can't sell out from under the user, and **places** an order that later moves through payment and fulfillment. So the verbs are **add to cart**, **apply discount**, **reserve stock**, **place order**. Three objects stand out: the **cart** (a cluster of items whose total the pricing rules transform), the **order** (a thing with a *lifecycle* the status word must capture), and **stock** — the shared, contended resource the *reserve* verb must not oversell. Nothing else is given."

Two things to hold: the **cart** is a cluster of items whose total a *family of swappable pricing rules* (discount, coupon, tax) transforms, and the **order** is the *lifecycle* object whose status cycles `placed → paid → shipped → delivered → cancelled`; the **stock** is the shared, contended resource whose **reserve** verb is a check-then-act race.

---

## The thought stream (with tool retrieval)

### Thought 1 — order status is a closed vocabulary, not open text → enum

> "An order is placed, then paid, then shipped, then delivered — or it is cancelled, or refunded. A payment is pending, succeeded, or failed. None of these is user-authored prose; they are a small, fixed list I keep comparing and `switch`-ing over."

**Clarifying question #1 — "Is order status (and payment status) free-form text, or a closed known set?"**

*Observation that birthed it:* the order carries a fixed vocabulary, and `"shipped"` vs `"SHIPPED"` both compile and silently diverge.

**The fork:** a `String` → typos, no exhaustiveness, no compile-time guard; a closed type → the compiler rejects a bad status.

🧰 **Retrieve: `enum` [L1]** — `OrderStatus { PLACED, PAID, SHIPPED, DELIVERED, CANCELLED, REFUNDED }`, `PaymentStatus { PENDING, SUCCESS, FAILED }`. The closed set becomes a type, so a bad status cannot compile and a `switch` over it can be exhaustive.

### Thought 2 — a cart owns its items, which reference a product → aggregate

> "A cart *is* its items — an item (product + quantity) has no meaning outside *some* cart, and 'which cart does this line belong to?' is part of the line's identity. The cart owns its lines; the lines merely *reference* a product, which lives on its own in the catalog. If the cart is abandoned, the lines go with it — but the product does not."

**Clarifying question #2 — "Does a cart item die with its cart, or does it outlive it?"**

*Observation that birthed it:* the *lifetime test* — if the whole is deleted, does the part go with it? The line dies with its cart; the referenced product does not.

**The fork:** a flat list of items keyed anywhere → orphan lines and broken identity; an owned cluster → the cart is the unit you load and save, and its lines die with it.

🧰 **Retrieve: aggregate [L5] (via the lifetime test [L3], Composition [N] vs Association [N])** — `Cart` is the aggregate root owning its `CartItem`s (composition: `Cart *-- CartItem`), while `CartItem o-- Product` is a looser reference — the product outlives any cart. The aggregate is loaded and saved as one unit, so an item can't exist without its cart.

### Thought 3 — the cart captures the price at add time → snapshot

> "I add a laptop to the cart on Tuesday. If the catalog's price drops on Wednesday, my cart total must *not* silently change — I agreed to a price when I added it. The cart line is a record of 'what was true at add time', not a live pointer to today's catalog price."

**Clarifying question #3 — "Does a cart line re-read the catalog price at checkout, or capture the price when the item is added?"**

*Observation that birthed it:* a line item is a stored "as-of" value; pointing it at the live catalog lets a later price change rewrite a decision the user already made.

**The fork:** re-read at checkout → the total shifts under the user between add and buy; snapshot at add → the line is frozen and the checkout total is stable.

🧰 **Retrieve: snapshot [L3]** — `CartItem` stores the `unitPrice` captured at add time, and an `OrderLine` stores the same snapshot later; the stored value must *not* change with the source. (Carry the amount as an immutable value object [L5] so it can't be built invalid.)

### Thought 4 — discount, coupon, and tax are a family of swappable rules → strategy

> "'How much does this cart cost?' has no single answer. A flat 10% off, a `SAVE50` coupon, a festival sale, and a GST/tax rule all *adjust* the same base total, and they are interchangeable in kind — each is a rule that takes a total and returns a new total. The caller should not care which rule runs, but the set must be swappable and combinable, because a new coupon must not mean editing the checkout."

**Clarifying question #4 — "Is pricing one fixed formula, or a family of rules (discount, coupon, tax) that vary and combine?"**

*Observation that birthed it:* "apply discount" is a policy that differs by campaign and changes weekly; the same "price the cart" call must resolve differently.

**The fork:** hardcode one formula → each new coupon edits working checkout code; swappable → a pricing rule behind one interface, picked and composed at runtime.

🧰 **Retrieve: Strategy [L4]** — a `PricingRule` interface with `PercentageDiscount`, `FlatCoupon`, and `TaxRule` each as a strategy; the checkout holds an ordered `List<PricingRule>` applied to the cart subtotal. Each coupon/discount is a strategy — a family of interchangeable algorithms behind one interface.

### Thought 5 — two checkouts reserve the last unit → the race

> "One laptop is left in stock. User A and User B both check out, both read `stock == 1`, both place an order. If 'read stock, then decrement' are two separate steps, both succeed and the warehouse oversells the last unit. 'Reserve stock' is a **check-then-act** hazard on shared inventory."

**Clarifying question #5 — "Single-threaded, or many users checking out at once?"**

*Observation that birthed it:* `check(stock > 0) → act(stock--)` is the classic race shape, and checkout is inherently concurrent — a flash sale hammers the same SKU.

**The fork:** no guard → two users both win the last unit; an atomic check-then-decrement → exactly one wins, the other gets "sold out".

🧰 **Retrieve: `synchronized` / `ReentrantLock` [L1] + `ConcurrentHashMap` [L2]** — an `InventoryService` whose `reserve(sku, qty)` makes "is there enough → decrement" one atomic step (a per-SKU lock, or a `ConcurrentHashMap<SKU, Integer>` with an atomic compound op), so the read and the decrement cannot interleave.

### Thought 6 — a reservation cannot last forever → TTL

> "I reserve the last laptop while the user pays. If the user abandons checkout, or the browser dies, that unit must come back into stock — otherwise it is dead inventory. The reservation is a *lease*, not a permanent subtraction: it has a lifetime, and after it the stock returns on its own."

**Clarifying question #6 — "If a user reserves stock and never pays, when does the stock become buyable again?"**

*Observation that birthed it:* a decrement with no expiry leaks inventory; the reservation needs a deadline, and nobody should have to remember to release it.

**The fork:** subtract until an explicit release → an abandoned checkout leaks the unit forever; a lease with an expiry → the reservation auto-expires and the stock returns.

🧰 **Retrieve: `TTL` [L3]** — the `InventoryService` stores `reservationId → (sku, qty, expiry)` and *expires on access*: before answering "how many are left?" it releases every reservation whose deadline has passed, inside the same lock hold. Expiry is checked lazily, so no background sweeper is needed.

### Thought 7 — an order's behavior follows its phase → state

> "An order is not a single status string. It is `Placed → Paid → Shipped → Delivered`, or it forks to `Cancelled`/`Refunded`. Each phase allows different actions: you can cancel a placed order, but not a shipped one; you can't ship an unpaid order; you can't refund an order that was never paid. The same object must accept or reject an action *depending on its phase*."

**Clarifying question #7 — "Is an order a flag, or does it have phases with phase-specific rules?"**

*Observation that birthed it:* the order has a *lifecycle*, and the legal transitions are phase-specific; a bare status field lets you `ship()` an unpaid order.

**The fork:** a `status` string + scattered `if` checks → invalid transitions slip through; phases → each phase is its own state that decides which actions are legal.

🧰 **Retrieve: State [L4]** — `Order` holds an `OrderState` (interface) and delegates to `PlacedState` / `PaidState` / `ShippedState` / `DeliveredState`; `order.cancel()` forwards to the current state, which transitions or refuses. (For a machine-coding round you may collapse this to an **enum + guarded transition table [L1]/[L3]**, but State is the honest tool for phase-specific behavior.)

### Thought 8 — where do carts and orders live → repository

> "Where does an order live after checkout? If the answer is 'a `HashMap` today, Postgres tomorrow', then the domain classes (`Cart`, `Order`, `OrderLine`) must not know about storage — they express 'add to cart' and 'place order', not `INSERT INTO orders`."

**Clarifying question #8 — "Is storage in-memory only, or swappable?"**

*Observation that birthed it:* storage is an implementation detail that changes; the business rules (reserve, price, place order) don't.

**The fork:** domain classes hold a DB handle → every storage swap rewrites the domain; a port → the domain depends on an interface it owns.

🧰 **Retrieve: Repository [L4] + layered architecture [L5]** — an `OrderRepository` (and `CartRepository`) interface with an `InMemoryOrderRepository`; the checkout depends on the port, not the storage, so Postgres tomorrow is a new adapter, not a domain rewrite.

---

## The collapse: tree → class diagram

```mermaid
classDiagram
    class Cart {
        -String id
        -List~CartItem~ items
        +addItem(Product, int) void
        +subtotal() double
    }
    class CartItem {
        -Product product
        -int quantity
        -double unitPrice
        +lineTotal() double
    }
    class Product {
        -String sku
        -String name
        -double price
    }
    Cart *-- CartItem
    CartItem o-- Product

    class PricingRule {
        <<interface>>
        +apply(double) double
    }
    class PercentageDiscount
    class FlatCoupon
    class TaxRule
    PricingRule <|.. PercentageDiscount
    PricingRule <|.. FlatCoupon
    PricingRule <|.. TaxRule

    class CheckoutService {
        -InventoryService inventory
        -List~PricingRule~ rules
        -PaymentGateway payment
        -OrderRepository orders
        +checkout(Cart, PaymentMethod) Order
    }
    CheckoutService o-- PricingRule
    CheckoutService ..> InventoryService
    CheckoutService ..> PaymentGateway
    CheckoutService ..> OrderRepository

    class InventoryService {
        -ConcurrentHashMap~String, Integer~ stock
        -ConcurrentHashMap~String, Reservation~ reservations
        +reserve(String sku, int qty) boolean
        +release(String reservationId) void
    }
    class Reservation {
        -String id
        -String sku
        -int qty
        -Instant expiry
    }
    InventoryService *-- Reservation

    class Order {
        -String id
        -List~OrderLine~ lines
        -OrderState state
        -double amount
        +cancel() void
        +pay() void
        +ship() void
    }
    class OrderState {
        <<interface>>
        +cancel(Order) void
        +pay(Order) void
        +ship(Order) void
    }
    class PlacedState
    class PaidState
    class ShippedState
    class DeliveredState
    OrderState <|.. PlacedState
    OrderState <|.. PaidState
    OrderState <|.. ShippedState
    OrderState <|.. DeliveredState
    Order o-- OrderState

    class OrderLine {
        -Product product
        -int quantity
        -double unitPrice
    }
    Order *-- OrderLine
    OrderLine o-- Product

    class OrderStatus {
        <<enumeration>>
        PLACED
        PAID
        SHIPPED
        DELIVERED
        CANCELLED
        REFUNDED
    }
    Order --> OrderStatus

    class Payment {
        -String id
        -double amount
        -PaymentStatus status
    }
    class PaymentStatus {
        <<enumeration>>
        PENDING
        SUCCESS
        FAILED
    }
    Payment --> PaymentStatus
    Order o-- Payment

    class PaymentGateway {
        <<interface>>
        +charge(double, PaymentMethod) Payment
    }
    class StripePaymentGateway
    class MockPaymentGateway
    PaymentGateway <|.. StripePaymentGateway
    PaymentGateway <|.. MockPaymentGateway

    class OrderRepository {
        <<interface>>
        +save(Order) void
        +findById(String) Order
    }
    class InMemoryOrderRepository
    OrderRepository <|.. InMemoryOrderRepository
```

---

## Tool-composition summary

| Fork | Tool retrieved | Level | Why *this* tool |
|---|---|---|---|
| order status is a closed set | `enum` | L1 | fixed vocabulary, compiler-checked |
| cart owns its items | **aggregate** (lifetime test) | L5 / L3 | loaded/saved as one unit; the part dies with the whole |
| price captured at add time | **snapshot** | L3 | stored "as-of" value that must not change with the source |
| discount/coupon/tax vary | **Strategy** | L4 | family of swappable rules behind one interface |
| two checkouts, one unit | `synchronized` / `ReentrantLock` + `ConcurrentHashMap` | L1 / L2 | make check-then-act atomic |
| a reservation must expire | `TTL` | L3 | expire on access, in the same lock hold |
| order has phase-specific rules | **State** | L4 | behavior varies by lifecycle phase |
| in-memory now, DB later | **Repository** + layered architecture | L4 / L5 | storage behind a port |

---

## Rote traps to avoid

- ❌ Opening with "we'll use Strategy + State + Repository" before observing *why* (swappable pricing rules, phase-specific order actions, swappable storage).
- ❌ Modeling order status as a bare `String` (or an `enum` with scattered `if` checks) before noticing that each phase has its own legal transitions — `ship()` on an unpaid order slips through.
- ❌ Decrementing stock with an unguarded check-then-act — two checkouts oversell the last unit; the reservation must be atomic *and* must expire (`TTL`).
- ❌ Pointing a `CartItem` at the live catalog price and re-reading it at checkout — the total silently changes between add and buy; snapshot the price at add time.
- ❌ A flat list of items instead of a `Cart` aggregate — orphan lines, broken identity, and no single unit to load and save.
