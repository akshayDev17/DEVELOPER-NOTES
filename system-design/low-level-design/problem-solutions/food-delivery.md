# Food Delivery — Thought Tree (with LLD-tool retrieval)

🔙 [Back to LLD Problem Solutions](./README.md) · [Back to the tool catalog](../tool-catalog.md)

> **Problem (verbatim, thin)**: "Design a food delivery system (Swiggy / Zomato)."

---

## Seed — observe, don't abstract

> "Before a single class, what *does* a food-delivery system do? A customer opens a restaurant's **menu**, picks a dish and **customizes** it — extra cheese, extra topping — then **adds it to the cart**; when they check out they **place an order**, the restaurant cooks, a **delivery partner is assigned**, and the order **advances through phases** until it reaches the customer. So the verbs are **customize**, **add to cart**, **place order**, **assign partner**, and **advance status**; and the central stateful thing is the **order** — a lifecycle that progresses from placed to delivered. But there is a second thing I cannot miss: a dish is never just *the dish*. It is a **base menu item plus optional stacked add-ons**, each of which wraps the base and adds to the price. Nothing else is given."

Two things to hold: **customize / add to cart / place order / assign partner / advance status** are the verbs, and there are two stateful cores — the **cart** (line items the customer is assembling) and the **order** (a lifecycle that progresses through phases) — plus the customization insight that a **dish is a base menu item wrapped in optional add-ons**.

---

## The thought stream (with tool retrieval)

### Thought 1 — customization wraps a menu item → decorator

> "A dish is not a flat price. A customer can take the plain base — a pizza, say — or the pizza plus extra cheese, or the pizza plus extra cheese and extra topping. The add-ons *stack*, each one adds to the cost, and every combination is a legal order item. I cannot enumerate them as separate classes."

**Clarifying question #1 — "Can a dish be customized by stacking optional add-ons, each of which adds its own charge?"**

*Observation that birthed it:* "customize" is a verb that layers extras onto a base item — the menu item is a base price plus an open-ended *stack* of modifiers, not a fixed menu of finished variants.

**The fork:** one subclass per combination → combinatorial explosion (`PizzaWithExtraCheese`, `PizzaWithCheeseAndTopping`, …); wrap → each add-on is a same-shaped wrapper that adds its own charge and forwards the rest to the thing it wraps.

🧰 **Retrieve: Decorator [L4]** — a base `MenuItem` (a `Dish`) wrapped by `ExtraCheeseDecorator` / `ExtraToppingDecorator`. Each decorator implements the same `MenuItem` contract, adds its own line item to `cost()`, and delegates the rest to the item it wraps — so any stack of add-ons is just nested wrappers.

### Thought 2 — the wrapper and the wrapped answer the same verbs → interface

> "The whole point of an add-on is that the cart should not care whether it holds a bare dish or a dish wrapped in three extras. The bare item and every wrapper must answer the same verbs — `cost()`, `description()`, `name()` — so they are interchangeable."

**Clarifying question #2 — "What single contract do the bare menu item and all its wrappers share?"**

*Observation that birthed it:* a wrapped item must be indistinguishable from a bare one to its caller (the cart) — that is the contract, not any one implementation.

**The fork:** the cart reaches the concrete decorator classes → every new add-on ripples into the cart; a contract → the cart depends only on the shape.

🧰 **Retrieve: `interface` [L1] (+ program to interface [N])** — `MenuItem` as an interface with `cost()` / `description()` / `name()`; the bare `Dish` and every decorator realize it. The cart asks a `MenuItem` for its price and never knows how many wrappers are in the stack.

### Thought 3 — states come in closed sets → enum

> "A dish is either on the menu or it is not; a delivery partner is available, on a trip, or offline. Those are *closed vocabularies*, and a typo'd string must not be a valid state."

**Clarifying question #3 — "Are dish / order / partner states a fixed allow-list, or an open string?"**

*Observation that birthed it:* "AVAILABLE", "SOLD_OUT", "PLACED", "PREPARING" are a closed set of named constants — anything outside the list is a bug, not a state.

**The fork:** an open `String` → `"soldout"` and `"SOLD-OUT"` are silently valid and `if`-chains drift; a closed `enum` → the compiler rejects anything off the list.

🧰 **Retrieve: `enum` [L1]** — `DishStatus { AVAILABLE, SOLD_OUT }`, `Category { VEG, NON_VEG, … }`, and `PartnerStatus { AVAILABLE, ON_TRIP, OFFLINE }`. The enum is the *primitive*; when a state must also carry phase-specific behaviour, it graduates to the State pattern (Thought 5).

### Thought 4 — a cart holds line items → composition

> "A cart is not a bare `List<MenuItem>`. Each thing the customer added has a *quantity*, and it points at a menu item that may itself be decorated. 'Add to cart' creates a **line item** — a menu item pinned to a count — and the cart owns those line items."

**Clarifying question #4 — "Does the cart own its line items, and is each line more than just the item?"**

*Observation that birthed it:* a line item has its own identity (item + quantity + subtotal), and it dies with the cart that holds it — the *lifetime test* decides the relationship.

**The fork:** a `List<MenuItem>` → loses quantity and cannot bill two extra-cheese pizzas; a `CartItem` type owned by the cart → quantity and subtotal live where they belong.

🧰 **Retrieve: Composition [N] (via the lifetime test [L3])** — `Cart *-- CartItem`: the line item dies with its cart, so it is a part (composition), while `CartItem --> MenuItem` is a looser association — the shared menu item outlives the line that references it.

### Thought 5 — an order progresses through phases → state

> "An order is not a label you overwrite. It is **PLACED → PREPARING → OUT_FOR_DELIVERY → DELIVERED** (with a CANCELLED branch). Each phase allows different actions: you can cancel while it is PLACED, but not once it is OUT_FOR_DELIVERY; you cannot mark a PREPARING order delivered. The behaviour depends on the phase."

**Clarifying question #5 — "Is an order a flag, or does it have phases with phase-specific rules?"**

*Observation that birthed it:* "advance status" is a verb over a *lifecycle* — the same object behaves differently per phase, and most actions are illegal in the wrong phase.

**The fork:** a `String status` overwritten by `if`-chains → rules scatter and illegal transitions slip through; phases → each phase is its own state that allows only its own transitions.

🧰 **Retrieve: State [L4]** — `Order` holds an `OrderState` (interface) and delegates to `PlacedState` / `PreparingState` / `OutForDeliveryState` / `DeliveredState` / `CancelledState`; the order moves itself between states. (For a machine-coding round you may collapse this to an **enum + guarded transitions [L1]**, but State is the honest tool for phase-specific behaviour.)

### Thought 6 — assigning a partner is a policy → strategy

> "'Who delivers this order' is not one rule. It could be the *nearest* partner, the *least busy*, or the *highest rated*. That rule is an algorithm, and the dispatcher should not care which one runs."

**Clarifying question #6 — "Is the partner-assignment rule fixed, or must it vary (nearest / least-busy / rating)?"**

*Observation that birthed it:* "assign partner" is a policy that differs by product need and changes over time, independent of the order's own lifecycle.

**The fork:** hardcode `sort by distance` → brittle and impossible to run a rating preference; swappable → an interface with pluggable implementations.

🧰 **Retrieve: Strategy [L4]** — a `PartnerAssignmentStrategy` interface with `NearestPartnerStrategy` / `LeastBusyPartnerStrategy` / `RatingBasedStrategy`. The dispatcher asks its strategy for a partner; swapping the strategy changes who delivers without touching the order.

### Thought 7 — two dispatchers, one partner → concurrency

> "Two orders can be assigned at the same instant, and both dispatchers can read 'this partner is free' and hand them out — a double assignment. 'Assign partner' is a **check-then-act** hazard: the read (`partner.status == AVAILABLE`) and the write (`status = ON_TRIP`) must be one atomic step."

**Clarifying question #7 — "Single-threaded, or concurrent?"**

*Observation that birthed it:* `check(available) → act(assign)` is the classic race shape, and order flow is inherently concurrent (many restaurants, many dispatchers).

**The fork:** single-threaded → no guard; concurrent → guard the shared partner pool (and the order map).

🧰 **Retrieve: `synchronized` / `ReentrantLock` [L1] + `ConcurrentHashMap` [L2]** — lock the assignment (or use a concurrent structure with an atomic compound op) so `isAvailable? → assign` cannot interleave between two dispatchers.

---

## The collapse: tree → class diagram

```mermaid
classDiagram
    class Customer {
        -String id
        -String name
        -String address
        -Cart cart
    }
    class Restaurant {
        -String id
        -String name
        -String address
        -Menu menu
    }
    Customer *-- Cart
    Restaurant *-- Menu

    class Menu {
        -List~MenuItem~ items
        +addItem(MenuItem) void
        +removeItem(MenuItem) void
    }
    Menu *-- MenuItem

    class MenuItem {
        <<interface>>
        +cost() double
        +description() String
        +name() String
    }
    class Dish {
        -String name
        -double basePrice
        -Category category
        -DishStatus status
        +cost() double
        +description() String
    }
    MenuItem <|.. Dish

    class AddOnDecorator {
        <<abstract>>
        #MenuItem wrapped
        +AddOnDecorator(MenuItem)
        +cost() double
        +description() String
    }
    class ExtraCheeseDecorator
    class ExtraToppingDecorator
    MenuItem <|.. AddOnDecorator
    AddOnDecorator <|-- ExtraCheeseDecorator
    AddOnDecorator <|-- ExtraToppingDecorator
    AddOnDecorator o-- MenuItem : wrapped

    class Category {
        <<enumeration>>
        VEG
        NON_VEG
        VEGAN
    }
    class DishStatus {
        <<enumeration>>
        AVAILABLE
        SOLD_OUT
    }
    Dish --> Category
    Dish --> DishStatus

    class Cart {
        -List~CartItem~ items
        +addItem(MenuItem, int) void
        +removeItem(CartItem) void
        +total() double
    }
    class CartItem {
        -MenuItem item
        -int quantity
        +subtotal() double
    }
    Cart *-- CartItem
    CartItem --> MenuItem

    class Order {
        -String id
        -Customer customer
        -Restaurant restaurant
        -List~CartItem~ items
        -String deliveryAddress
        -OrderState state
        -DeliveryPartner partner
        +advance() void
        +cancel() void
    }
    Order --> Customer
    Order --> Restaurant
    Order --> CartItem
    Order o-- OrderState
    Order --> DeliveryPartner

    class OrderState {
        <<interface>>
        +advance(Order) void
        +cancel(Order) void
    }
    class PlacedState
    class PreparingState
    class OutForDeliveryState
    class DeliveredState
    class CancelledState
    OrderState <|.. PlacedState
    OrderState <|.. PreparingState
    OrderState <|.. OutForDeliveryState
    OrderState <|.. DeliveredState
    OrderState <|.. CancelledState

    class DeliveryDispatcher {
        -List~DeliveryPartner~ partners
        -PartnerAssignmentStrategy strategy
        +assignPartner(Order) DeliveryPartner
    }
    class DeliveryPartner {
        -String id
        -String name
        -String location
        -PartnerStatus status
        -double rating
    }
    class PartnerStatus {
        <<enumeration>>
        AVAILABLE
        ON_TRIP
        OFFLINE
    }
    DeliveryDispatcher o-- PartnerAssignmentStrategy
    DeliveryDispatcher --> DeliveryPartner
    DeliveryPartner --> PartnerStatus

    class PartnerAssignmentStrategy {
        <<interface>>
        +assign(Order, List~DeliveryPartner~) DeliveryPartner
    }
    class NearestPartnerStrategy
    class LeastBusyPartnerStrategy
    class RatingBasedStrategy
    PartnerAssignmentStrategy <|.. NearestPartnerStrategy
    PartnerAssignmentStrategy <|.. LeastBusyPartnerStrategy
    PartnerAssignmentStrategy <|.. RatingBasedStrategy
```

---

## Tool-composition summary

| Fork | Tool retrieved | Level | Why *this* tool |
|---|---|---|---|
| customization stacks add-ons | **Decorator** | L4 | stack extras as wrappers, not subclasses |
| wrapper and wrapped share one contract | `interface` (+ program to interface) | L1 / N | the caller sees only the `MenuItem` shape |
| states are closed allow-lists | `enum` | L1 | closed set of dish / partner states, no typos |
| cart holds line items | **Composition** (lifetime test) | N / L3 | part dies with the whole |
| order progresses through phases | **State** | L4 | behaviour varies by lifecycle phase |
| partner assignment is a policy | **Strategy** | L4 | swappable nearest / least-busy / rating rule |
| two dispatchers, one partner | `synchronized`/`ReentrantLock` + `ConcurrentHashMap` | L1 / L2 | make check-then-act atomic |

---

## Rote traps to avoid

- ❌ Opening with "we'll use Decorator + Strategy + State + enum" before observing *why* (stacked customization, swappable assignment, order lifecycle, closed states).
- ❌ Modeling add-ons as a subclass per combination (`PizzaWithExtraCheese`, `PizzaWithCheeseAndTopping`) — combinatorial explosion; wrap instead.
- ❌ A `String status` on the order ("placed", "preparing") — typos are silently valid and phase-specific rules scatter into `if`-chains; a State machine (or at least an enum + guarded transitions) owns them.
- ❌ Collapsing the cart into a `List<MenuItem>` — a line item has a quantity and a (possibly decorated) item; model `CartItem`.
- ❌ Hardcoding one partner-assignment rule (`sort by distance`) — assignment is a policy that changes (nearest, least busy, rating); make it a Strategy.
