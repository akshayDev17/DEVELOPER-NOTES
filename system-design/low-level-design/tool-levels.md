# LLD Tool Levels — the grain-size hierarchy

🔙 [Back to LLD master](./README.md) · [Back to the catalog](./tool-catalog.md)

> **What this is**: the same tools as [`tool-catalog.md`](tool-catalog.md), re-sorted by **level** (grain size). The catalog answers *"what does each tool do?"*; this file answers *"what is each tool made of, and what do I compose with?"*

---

## The levels

A tool's level = where it sits in the **built-from** hierarchy. `Strategy` (L4) is *built from* an interface + polymorphism (L1); `ConcurrentHashMap` (L2) is *built from* locks/CAS (L1); `Clean Architecture` (L5) is *built from* layers + the dependency rule.

| Tag | What it is | Question it answers |
|---|---|---|
| **L1 Primitive** | a single language/runtime construct | *what do I instantiate?* |
| **L2 Data structure** | a container | *how do I hold this?* |
| **L3 Technique / idiom** | a small reusable recipe | *what move do I use?* |
| **L4 Pattern** | a named GoF/enterprise solution | *which pattern do I apply?* |
| **L5 Architecture style / layer** | whole-codebase organization | *how do I structure the whole thing?* |
| **N** | principle / concept / phenomenon | *(guides, but you don't apply it as a unit)* |

> **Composition rule of thumb**: you *compose* at **L4–L5** (Strategy + Factory + Repository inside Clean Architecture), and reach down to **L1–L3** (the exact lock, the exact structure) only when you actually code a step. The `N` shelf is the vocabulary you cite to *justify* a choice.

---

## L1 — Primitive (language / runtime construct)

access modifier, static method/field, `final`, `@Override`, cast (downcast), `instanceof`, virtual method, `interface`, `abstract class`, `abstract method`, `default method`, `equals()`/`hashCode()`, `clone()`, checked exception, `record`, `Protocol`, `enum`, lambda/closure, `Thread`, `Runnable`, `Callable`, `Future`, `ExecutorService`, goroutine, `WaitGroup`, `synchronized`, `Lock`, `ReentrantLock`, `ReentrantReadWriteLock`, mutex, reentrant mutex, `Semaphore`, `CountDownLatch`, `CyclicBarrier`, condition variable, `StampedLock`, `Phaser`, channel (Go), `Thread.join`, `volatile`, atomic / CAS (`AtomicInteger`, `AtomicReference`, `std::atomic`), `LongAdder`, `AtomicStampedReference`, `AtomicMarkableReference`, `ThreadLocal`, exception, SQL trigger, primary key, foreign key, UNIQUE constraint, CHECK constraint, NOT NULL constraint

## L2 — Data structure (container)

task queue, channel, concurrent collection, `ConcurrentHashMap`, `synchronizedMap`, `CopyOnWriteArrayList`, map, list, tree, stack, queue, `BlockingQueue`, `ArrayBlockingQueue`, `LinkedBlockingQueue`, `PriorityBlockingQueue`, `SynchronousQueue`, `DelayQueue`, `ConcurrentLinkedQueue`, `ConcurrentLinkedDeque`, `ConcurrentSkipListSet`, `ConcurrentSkipListMap`, `HashMap`, `TreeMap`, `TreeSet`, `Trie`, doubly-linked list, LRU cache, LFU cache, Treiber stack, B-tree index, Min-Heap, `sync.Map` (Go)

## L3 — Technique / idiom (small reusable recipe)

getter/setter, marker interface, delegation, lifetime test, copy constructor, static factory method, immutable object, design by contract, contract test, role interface, dependency injection, constructor injection, thread pool, worker pool, thread confinement, simple factory, composition root, lazy initialization, eager initialization, double-checked locking, initialization-on-demand holder (Bill Pugh), enum singleton, `readResolve`/`__reduce__`, object pool, multiton, fluent builder (fluent interface), functional options, shallow copy, deep copy, registry (lookup table), object adapter, class adapter, virtual proxy, protection proxy, remote proxy, caching proxy (smart reference), transition table, macro command, double dispatch, snapshot (state capture), copy-on-write, striped locking, global lock order, back-off with jitter, aging, CAS retry loop, poison pill, in-flight future, TTL, surrogate key, denormalization, lookup table, cursor (keyset) pagination, offset pagination, idempotency key, expand-and-contract, additive-only versioning, tolerant reader, validation at the boundary, error model (problem+json), safe memory reclamation (hazard pointers / epoch / ref-counting)

## L4 — Pattern (named GoF / enterprise solution)

Factory Method, Abstract Factory, Builder, Singleton, Prototype, Adapter, Decorator, Facade, Proxy, Composite, Bridge, Flyweight, Strategy, Observer, State, Command, Chain of Responsibility, Template Method, Iterator, Mediator, Memento, Visitor, Interpreter, Pub/Sub, Factory, Registry, Repository, IoC container, producer-consumer, readers-writers, DTO, Service Layer, Unit of Work, Single Table Inheritance, Class Table Inheritance, Concrete Table Inheritance

## L5 — Architecture style / layer (whole-codebase organization)

Dependency Rule, Layered architecture, Onion architecture, Hexagonal architecture, Clean architecture, Vertical slice architecture, Ports & adapters, Domain layer, Application layer, Infrastructure layer, API/controller layer, Bootstrap layer, entity (domain entity), value object, aggregate, REST, GraphQL, RPC (gRPC)

## N — Not a tool (principle / concept / phenomenon)

Abstraction, Encapsulation, Inheritance, Composition, Realization, Aggregation, Association, Dependency, Polymorphism, Dynamic dispatch, Method overriding/overloading, Composition over inheritance, Program to interface, Fragile base class, Aliasing, Shallow copy, equals–hashCode contract, SOLID (SRP / OCP / LSP / ISP / DIP), Precondition/postcondition/invariant, Inversion of Control, Structural typing, Process, Shared memory, IPC, Thread safety, Race condition, data race, Torn read/write, Lost update (read-modify-write), Mutual exclusion, Lock-free, check-then-act, critical section, atomicity, visibility, ordering, happens-before, deadlock, livelock, starvation, ABA problem, progress guarantees, reentrancy, fairness, invariant, backpressure, cohesion/coupling, normalization (1NF–5NF), functional dependency, cardinality, resource modelling, status codes, pagination (concept), idempotency (property), safe/idempotent (HTTP), anemic domain model, mass assignment, use-after-free, contract (concept), idempotence

---

## Reading this with `tool-catalog.md`

- **`tool-catalog.md`** = the *module* view (what a tool does, grouped by OOP / SOLID / Threads / design-patterns / concurrency / architecture).
- **`tool-levels.md`** (this file) = the *level* view (what a tool is made of / what you compose with).

Cross-cutting tools (`Strategy`, `Factory`, `Repository`, `Singleton`, `immutable object`, `HashMap`, `record`) appear once per level here but are taught by multiple modules in the catalog — the same tool retrieved by different cues in different problems.
