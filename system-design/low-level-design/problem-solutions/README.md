# LLD Problem Solutions & Tool Retrieval

🔙 [Back to LLD master](../README.md)

> **What this is**: LLD problems solved as a **tree of thought**, where each fork *retrieves a tool from the [LLD tool catalog](../tool-catalog.md)*. The tree surfaces the sub-problem; the catalog supplies the part; the final class diagram is the tools **composed**.

> **Home for**: one walkthrough per LLD problem (parking lot, chat server, cache, rate limiter, …).

---

## The method — tree → retrieve → compose

1. **Seed** — observe the concrete thing and name its verbs (`park`/`unpark`; `connect`/`send`/`disconnect`).
2. **Thought** — each observation surfaces a sub-problem; ask the *load-bearing* clarifying question.
3. **Fork** — the answer chooses a branch.
4. **🧰 Retrieve** — the branch lands on a specific tool in [`tool-catalog.md`](../tool-catalog.md), tagged with its level `[L#]`.
5. **Compose** — the final class diagram is the retrieved tools wired together.

The whole trick: you never *recite* "use Strategy here" — you **arrive** at Strategy because the spot-finding rule turned out to be swappable, and the catalog tells you Strategy is the named tool for *"a family of swappable algorithms behind one interface."*

---

## From branches to tools (the lld-tool vocabulary)

A **lld-tool** is a named, reusable design building block you *choose among alternatives* — State, Strategy, Observer, Factory, `ConcurrentHashMap`, `enum`, Composition vs Aggregation. Every branch of a thought tree terminates in a tool decision; the final class diagram is the tools **composed**.

Across the **31 solved problems**, the tools sort by how often a fork retrieves them *(counts are approximate "retrieve-mentions": a tool retrieved twice in one problem counts twice)*:

| Tool | Level | Mentions | What it's always for |
|---|---|---|---|
| **L1 — Primitive** | | | |
| [`synchronized` / `ReentrantLock`](../curriculum/04-concurrency/02-synchronization-primitives/README.md) | L1 | ~16 | every shared mutable state |
| [`abstract class`](../curriculum/00-oop-foundations/README.md) | L1 | ~10 | every hierarchy that shares state |
| [`condition variable`](../curriculum/04-concurrency/02-synchronization-primitives/README.md) | L1 | ~6 | block until a state predicate holds (notFull / notEmpty) |
| [`ExecutorService`](../curriculum/04-concurrency/01-thread-fundamentals/README.md) | L1 | ~2 | a reusable thread-pool manager |
| [`ReentrantReadWriteLock`](../curriculum/04-concurrency/02-synchronization-primitives/README.md) | L1 | ~1 | shared-read / exclusive-write lock |
| **L2 — Data structure** | | | |
| [`HashMap` / `ConcurrentHashMap`](../curriculum/04-concurrency/04-concurrent-data-structures/README.md) | L2 | ~47 | every lookup, registry, index |
| [`TreeMap` / `Min-Heap`](../curriculum/04-concurrency/05-classic-concurrency-patterns/README.md) | L2 | ~12 | every ordered/range index and "next-due" pick |
| [`queue` / `stack` (BlockingQueue · Deque)](../curriculum/04-concurrency/04-concurrent-data-structures/README.md) | L2 | ~26 | every FIFO/LIFO ordering (turns, BFS/DFS, hand-off) |
| [`PriorityQueue` / `PriorityBlockingQueue`](../curriculum/04-concurrency/04-concurrent-data-structures/README.md) | L2 | ~8 | every priority-ordered "next-due" pick |
| [`doubly-linked list`](../curriculum/04-concurrency/05-classic-concurrency-patterns/README.md) | L2 | ~3 | every recency-order list (LRU) |
| **L3 — Technique / idiom** | | | |
| [`immutable object`](../curriculum/04-concurrency/01-thread-fundamentals/README.md) | L3 | ~18 | every value that must not change (order, money, message, event) |
| [`registry` / lookup table](../curriculum/03-design-patterns/01-creational/README.md) | L3 | ~6 | every type → implementation wiring map |
| [`TTL`](../curriculum/04-concurrency/05-classic-concurrency-patterns/README.md) | L3 | ~5 | every expiring hold / reservation |
| [`validation at the boundary`](../curriculum/05-schema-api-architecture/02-api-contracts/README.md) | L3 | ~5 | every input checked at the edge, not in the domain |
| [`thread pool` / worker pool](../curriculum/04-concurrency/01-thread-fundamentals/README.md) | L3 | ~4 | every fixed set of workers draining a queue |
| **L4 — Pattern** | | | |
| [**Strategy**](../curriculum/03-design-patterns/03-behavioral/README.md) | L4 | ~35 | every swappable policy (allocation, pricing, matching, split, routing, eviction) |
| [**State**](../curriculum/03-design-patterns/03-behavioral/README.md) | L4 | ~27 | every stateful machine (spot, trip, order, shipment, cell, task, transaction) |
| [**Repository**](../curriculum/05-schema-api-architecture/03-clean-architecture/README.md) | L4 | ~10 | every storage-behind-a-port |
| [**Factory**](../curriculum/03-design-patterns/01-creational/README.md) | L4 | ~9 | every type → concrete creation switch |
| [**Observer**](../curriculum/03-design-patterns/03-behavioral/README.md) | L4 | ~8 | every fan-out / notify |
| [**Facade**](../curriculum/03-design-patterns/02-structural/README.md) | L4 | ~6 | every fixed orchestration sequence |
| [**Decorator**](../curriculum/03-design-patterns/02-structural/README.md) · [**Command**](../curriculum/03-design-patterns/03-behavioral/README.md) · [**Chain of Resp**](../curriculum/03-design-patterns/03-behavioral/README.md) | L4 | ~4 each | the situational patterns |
| **L5 — Architecture** | | | |
| [`value object`](../curriculum/05-schema-api-architecture/03-clean-architecture/README.md) | L5 | ~7 | every amount/interval/location that can't be built invalid |
| **N — Not a tool** | | | |
| [Composition vs Aggregation](../curriculum/00-oop-foundations/README.md) (lifetime test) | N / L3 | ~15 | every "who owns whom" |

> **The skeleton of an LLD answer**: a **State** machine for each lifecycle, a **Strategy** for each swappable policy, an **`enum`** for each closed set, a **lock + map** for each shared state, and an **`interface`/`abstract class`** for each hierarchy — then a **Repository** when storage must swap. Six tools do most of the work; the rest are situational.

The full vocabulary (with descriptions) is in [`tool-catalog.md`](../tool-catalog.md); the grain-size view is in [`tool-levels.md`](../tool-levels.md).

---

## Index

| Problem | File | Seed observation |
|---|---|---|
| Parking Lot | [`parking-lot.md`](parking-lot.md) | "A spot is a finite, stateful resource that cycles free → occupied → free." |
| WebSocket server | [`websocket.md`](websocket.md) | "A held connection per client; frames after a handshake; fan-out to peers." |
| Elevator System | [`elevator-system.md`](elevator-system.md) | "A car that cycles through phases while draining a queue of requests." |
| Vending Machine | [`vending-machine.md`](vending-machine.md) | "Behavior depends on phase; every input must be validated." |
| ATM System | [`atm-system.md`](atm-system.md) | "A stateful session; each verb legal only in its phase; cash as a ladder of note handlers." |
| Movie Ticket Booking | [`movie-ticket-booking.md`](movie-ticket-booking.md) | "A seat is shared contended state cycling free → held → booked; the race is two users clicking the same seat." |
| Hotel Room Reservation | [`hotel-room-reservation.md`](hotel-room-reservation.md) | "A room's availability is a set of date ranges; overlap = conflict." |
| Car Rental System | [`car-rental-system.md`](car-rental-system.md) | "A reservation is a non-overlapping time window; a rental is a base + stacked add-ons." |
| Tic-Tac-Toe | [`tic-tac-toe.md`](tic-tac-toe.md) | "Two players alternate placing a piece; after each move, check win or draw." |
| Snake and Ladder | [`snake-and-ladder.md`](snake-and-ladder.md) | "A board of numbered cells, some secretly redirecting you up or down." |
| Chess | [`chess.md`](chess.md) | "Six piece kinds, each with its own move rule; detect check and checkmate." |
| Battleship | [`battleship.md`](battleship.md) | "Place a fleet, then guess coordinates; cells flip hidden → hit/miss, ships sink." |
| Minesweeper | [`minesweeper.md`](minesweeper.md) | "Reveal a hidden cell; empty floods outward, a mine loses, flag marks a suspect." |
| Cab Booking | [`cab-booking.md`](cab-booking.md) | "A rider requests, a driver is matched, the trip runs and completes." |
| Food Delivery | [`food-delivery.md`](food-delivery.md) | "A dish is a base item + stacked add-ons; an order advances through phases." |
| E-Commerce Cart & Checkout | [`ecommerce-cart.md`](ecommerce-cart.md) | "Add to cart, apply discounts, reserve stock, place order." |
| Courier Tracking | [`courier-tracking.md`](courier-tracking.md) | "A shipment cycles BOOKED → … → DELIVERED, keeping an append-only scan history." |
| In-Memory Cache | [`in-memory-cache.md`](in-memory-cache.md) | "get/put/evict, all O(1); a full cache evicts the least-useful entry." |
| Rate Limiter | [`rate-limiter.md`](rate-limiter.md) | "May this request through? A per-user budget that refills over time." |
| Pub-Sub Broker | [`pub-sub-broker.md`](pub-sub-broker.md) | "Publish to a topic; subscribers read at their own pace, offsets track replay." |
| Logging Framework | [`logging-framework.md`](logging-framework.md) | "log(level, message); the level decides write-or-drop and which sink." |
| Task Scheduler | [`task-scheduler.md`](task-scheduler.md) | "Pick the next-due task and run it; recurring tasks re-arm." |
| In-Memory File System | [`in-memory-file-system.md`](in-memory-file-system.md) | "A tree of files (leaves) and directories (composites), resolved by path." |
| Splitwise | [`splitwise.md`](splitwise.md) | "Share an expense, fold splits into balances, simplify debts." |
| Payment Gateway | [`payment-gateway.md`](payment-gateway.md) | "Route, adapt, charge, dedupe — one gateway over many bank APIs." |
| Digital Wallet | [`digital-wallet.md`](digital-wallet.md) | "Money moves account-to-account, all-or-nothing, exactly-once, ledger-recorded." |
| Stock Brokerage | [`stock-brokerage.md`](stock-brokerage.md) | "An order matches the opposite side best-price, oldest-first, then executes." |
| Notification Service | [`notification-service.md`](notification-service.md) | "Compose, render, dispatch to channels; track status." |
| Meeting Scheduler | [`meeting-scheduler.md`](meeting-scheduler.md) | "Find a room free across a range and big enough; no overlap." |
| Cricbuzz Scoreboard | [`cricbuzz-scoreboard.md`](cricbuzz-scoreboard.md) | "Each ball updates the score and broadcasts to thousands." |
| URL Shortener | [`url-shortener.md`](url-shortener.md) | "Shorten and resolve; same long URL, no conflicting codes." |
