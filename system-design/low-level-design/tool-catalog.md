# LLD Tool Catalog — the building blocks for low-level design

🔙 [Back to LLD master](./README.md)

> **What this is**: the complete inventory of every **LLD tool** in the LLD coursework — extracted and leveled from the OOP, SOLID, Threads, design-patterns, concurrency, and architecture modules. **234 tools** (+ 81 principles/concepts, flagged `[N]`).

> **Companion**: [`tool-levels.md`](tool-levels.md) is the *level* view; this file is the *module* view.

---

## The levels (grain size)

| Tag | What it is | Examples |
|---|---|---|
| **L1 Primitive** | a single language/runtime construct | `synchronized`, `Semaphore`, `interface`, `abstract class`, `enum`, `AtomicInteger`, `record` |
| **L2 Data structure** | a container | `ConcurrentHashMap`, `BlockingQueue`, `doubly-linked list`, `TreeMap`, `Trie`, `Min-Heap` |
| **L3 Technique / idiom** | a small reusable recipe | double-checked locking, copy-on-write, immutability, DI, thread confinement, striped locking |
| **L4 Pattern** | a named GoF/enterprise solution | Factory, Builder, Singleton, Adapter, Decorator, Strategy, Observer, State, Repository, DTO |
| **L5 Architecture style / layer** | whole-codebase organization | layered, onion, hexagonal, clean, dependency rule, ports & adapters |
| **N** | principle / concept / phenomenon (not applied as a unit) | SOLID, OOP pillars, class relationships, deadlock, race condition, normalization |

---

## 1. OOP

#### Abstraction & encapsulation
- **Access modifier** — private/package-private/protected/public gate who may touch state or methods. [L1]
- **Static method / static field** — class-level member with no `this`, resolved at compile time, never dispatched dynamically. [L1]
- **Getter/setter** — the single choke point that validates and owns a field instead of exposing it raw. [L3]
- **final** — keyword that freezes a variable, method, or class from reassignment/override/extension. [L1]
- **Abstraction** — deciding what surface a caller sees. [N]
- **Encapsulation** — enforcing that surface so invariants stay true. [N]

#### Inheritance
- **Inheritance** — a subclass acquires a superclass's members, forming an IS-A relationship. [N]
- **@Override** — annotation making the compiler verify a real override and flag signature drift. [L1]
- **Method overriding** — a subtype replacing a parent's method body, dispatched at runtime. [N]
- **Method overloading** — same name with different parameters, chosen at compile time. [N]
- **Fragile base class** — the failure mode where a superclass change silently breaks subclasses. [N]

#### Composition
- **Composition** — strong HAS-A where the part is owned by and dies with the whole. [N]
- **Composition over inheritance** — reuse by holding-and-delegating rather than extending. [N]
- **Delegation** — forwarding calls to a held instance so its internals stop mattering. [L3]
- **Program to interface** — declare a field as its interface, not its concrete class. [N]

#### Polymorphism
- **Polymorphism** — code written against a supertype works with any subtype's own behaviour. [N]
- **Dynamic dispatch** — the JVM picks the overriding method from the object's runtime type. [N]
- **Virtual method** — a method (C++) that dispatches dynamically through a pointer/reference. [L1]
- **Cast (downcast)** — narrowing a declared type to reach subtype-only members, throwing on failure. [L1]
- **instanceof** — runtime type test that guards a downcast. [L1]

#### Interfaces & abstract classes
- **Interface** — a contract of what a type can do, without how. [L1]
- **Default method** — an interface method with a body (Java 8+). [L1]
- **Marker interface** — an empty interface used purely as a flag (e.g. `Cloneable`). [L3]
- **Abstract class** — a partially built class with some bodies and some declared-only methods. [L1]
- **Abstract method** — a declared method subclasses must implement. [L1]
- **Template Method** — a fixed skeleton in the base with varying steps filled by subclasses. [L4]

#### Class relationships
- **Realization** — a class implementing a contract (implements). [N]
- **Aggregation** — weak HAS-A where the part outlives the whole. [N]
- **Association** — one object holds a reference to / calls another. [N]
- **Dependency** — using another type temporarily for one call. [N]
- **Lifetime test** — ask "if the whole is deleted, does the part go with it?" to pick the relationship. [L3]

#### equals, hashCode & clone
- **equals() / hashCode()** — the two `Object` methods that define value equality and hashing. [L1]
- **equals–hashCode contract** — equal objects must share a hash code; override both or neither. [N]
- **Aliasing** — two references naming the same object. [N]
- **clone()** — `Object` method that copies via `super.clone()`, shallow by default. [L1]
- **Checked exception** — a failure the compiler forces you to handle. [L1]
- **Shallow copy** — a copy that shares referenced sub-objects. [N]
- **Copy constructor** — an explicit constructor that builds a copy, preferred over `clone()`. [L3]
- **Static factory method** — a static method that returns instances, preferred over `clone()`. [L3]

---

## 2. SOLID

- **SOLID** — the five OO design principles treated as tradeoffs, not rules. [N]
- **Single Responsibility Principle (SRP)** — one reason to change, i.e. one stakeholder per class. [N]
- **Open/Closed Principle (OCP)** — add behaviour by adding code, not editing working code. [N]
- **Strategy** — encapsulate a family of behaviours behind one interface, picked at runtime. [L4]
- **Factory** — the single tolerated place that maps a type to a concrete implementation. [L4]
- **Registry** — a map/lookup that wires a variant to its implementation in one place. [L4]
- **Liskov Substitution Principle (LSP)** — a subtype must honour the base's behavioural contract. [N]
- **Design by Contract** — writing down preconditions, postconditions and invariants. [L3]
- **Precondition / postcondition / invariant** — the requires / guarantees / never-changes terms of a contract. [N]
- **Contract test** — one suite written against the base type and run unchanged on every subtype. [L3]
- **Immutable object** — fields fixed at construction so no shared mutable state can break a contract. [L3]
- **Record** — a Java carrier type for immutable data. [L1]
- **Repository** — the pattern behind the "repository contract tests" cross-reference. [L4]
- **Interface Segregation Principle (ISP)** — no client should depend on methods it does not use. [N]
- **Role interface** — a small interface sized to one client's capability (e.g. `Printable`). [L3]
- **Structural typing** — typing by shape rather than declared hierarchy (Go interfaces, `Protocol`). [N]
- **Protocol** — Python `typing.Protocol` for structural, consumer-side interfaces. [L1]
- **Dependency Inversion Principle (DIP)** — high-level and low-level both depend on an owned abstraction. [N]
- **Dependency injection** — passing a dependency in from outside instead of `new`-ing it inside. [L3]
- **Constructor injection** — handing the dependency through the constructor. [L3]
- **Inversion of Control (IoC)** — the principle of surrendering wiring control to something external. [N]
- **IoC container** — a framework that performs the injection for you. [L4]
- **Dependency Rule** — the architecture-level rule that dependencies may only point inward. [L5]
- **Layered architecture** — the layered form of the dependency rule. [L5]
- **Clean Architecture** — the whole-codebase organization behind the dependency rule. [L5]

---

## 3. Threads

- **Process** — a running program with its own memory space. [N]
- **Thread** — the fundamental unit of execution sharing a process's memory. [L1]
- **Shared memory** — the memory space threads of one process contend over. [N]
- **Inter-process communication (IPC)** — cross-process data exchange, costlier than shared memory. [N]
- **Thread pool** — a fixed set of workers that reuse threads to run queued tasks. [L3]
- **Runnable** — an interface whose `run()` does work with no return value. [L1]
- **Callable** — an interface whose `call()` returns a value (via `Future`) and may throw. [L1]
- **Future** — a handle on an async result you block on with `get()`. [L1]
- **goroutine** — Go's lightweight thread launched with `go`. [L1]
- **WaitGroup** — a Go counter that lets one goroutine block until others finish. [L1]
- **Channel** — a Go value queue whose send/receive doubles as a synchronization point. [L2]
- **ExecutorService** — a pool manager owning thread creation, lifecycle, reuse and cleanup. [L1]
- **Task queue** — where submitted tasks wait while every worker is busy. [L2]
- **Worker pool** — the Go idiom: fixed goroutines pulling jobs off a channel. [L3]
- **Thread safety** — the property that shared state stays consistent under concurrency. [N]
- **Race condition** — corruption from concurrent access to the same data. [N]
- **Torn read/write** — a value read mid-write, observed in an inconsistent state. [N]
- **Lost update** — one thread's write silently overwritten by another's. [N]
- **Mutual exclusion** — only one thread at a time touching shared data. [N]
- **synchronized** — keyword/lock enforcing mutual exclusion on a block or method. [L1]
- **Lock** — a mechanism granting exclusive access to shared state. [L1]
- **Concurrent collection** — a ready-made thread-safe structure with internal locking. [L2]
- **ConcurrentHashMap** — a thread-safe map. [L2]
- **CopyOnWriteArrayList** — a thread-safe list that copies on write. [L2]
- **Atomic variable** — `AtomicInteger`/`AtomicReference`: lock-free single-variable updates. [L1]
- **CAS** — compare-and-swap, the primitive behind lock-free atomic updates. [L1]
- **Lock-free** — the property of updating without acquiring a lock. [N]
- **ThreadLocal** — a construct giving each thread its own private copy of a value. [L1]
- **Thread confinement** — the technique of removing sharing so no race is possible. [L3]

---

## 4. Design Patterns (GoF)

#### creational
- **Factory Method** — a creator subclass overrides one creation step; "which class" is chosen by the subclass. [L4]
- **Abstract Factory** — one interface with a creation method per product kind; hands out a consistent family. [L4]
- **Builder (GoF)** — a director drives one construction process through a builder interface. [L4]
- **Singleton** — exactly one instance plus a global access point. [L4]
- **Prototype** — copy a configured instance instead of rebuilding. [L4]
- **Simple factory** — one method/class with a switch/map resolves which class to build. [L3]
- **Static factory method** — a named constructor (`List.of`, `Integer.valueOf`). [L3]
- **Dependency injection** — pass collaborators in from outside. [L3]
- **Composition root** — the single wiring location where the object graph is assembled. [L3]
- **Lazy initialization** — delay construction until first use. [L3]
- **Eager initialization** — build at startup so it fails fast. [L3]
- **Double-checked locking** — lock only while null, re-read under lock; correct only with `volatile`. [L3]
- **Initialization-on-demand holder (Bill Pugh)** — nested class static field, lazy + thread-safe. [L3]
- **Enum singleton** — an enum constant as the instance; serialization/reflection immune. [L3]
- **readResolve / __reduce__** — serialization fix returning the existing singleton. [L3]
- **Object pool** — reuse expensive instances instead of constructing anew. [L3]
- **Multiton** — one instance per key, a map of singletons. [L3]
- **Fluent builder (fluent interface)** — named chained setters + one `build()` validation point. [L3]
- **Functional options** — Go idiom: variadic option functions configure a struct. [L3]
- **Copy constructor** — copies a prototype's fields; preferred over `Cloneable`. [L3]
- **Shallow copy** — copy references only. [L3]
- **Deep copy** — copy contents recursively. [L3]
- **Registry (lookup table)** — store named prototypes/factories in a map, create by key. [L3]

#### structural
- **Adapter** — wrap a foreign interface and translate it into the interface your code expects. [L4]
- **Decorator** — wrap an object in another of the same interface that forwards and adds behaviour. [L4]
- **Facade** — one simple entry point over several collaborators in a fixed order. [L4]
- **Proxy** — a same-interface stand-in that controls access and may decline to forward. [L4]
- **Composite** — compose objects into a tree; treat one item and a group through the same interface. [L4]
- **Bridge** — split an abstraction from its implementation so each axis varies independently. [L4]
- **Flyweight** — share the immutable, repeated part of many tiny objects. [L4]
- **Object adapter** — holds the vendor by composition. [L3]
- **Class adapter** — extends the vendor, leaking its whole API. [L3]
- **Virtual proxy** — controls when the real object is built (lazy loading). [L3]
- **Protection proxy** — controls who may call. [L3]
- **Remote proxy** — controls where the call runs. [L3]
- **Caching proxy (smart reference)** — answers from memory, skipping repeated work. [L3]

#### behavioral
- **Strategy** — put each interchangeable algorithm behind one interface. [L4]
- **Observer** — a subject publishes events to any number of listeners known only by interface. [L4]
- **State** — same object behaves differently per lifecycle phase; each phase is a class. [L4]
- **Command** — turn a request into an object so it can be stored, queued, retried, undone. [L4]
- **Chain of Responsibility** — pass a request along a line of handlers until one handles it. [L4]
- **Template Method** — base class owns step order in one final method; subclasses fill differing steps. [L4]
- **Iterator** — visit a collection's elements without exposing its storage. [L4]
- **Mediator** — put the interaction among many objects into one object. [L4]
- **Memento** — capture state to restore later without breaking encapsulation. [L4]
- **Visitor** — add an operation over a hierarchy without editing the classes (double dispatch). [L4]
- **Interpreter** — represent a small grammar as classes and evaluate sentences. [L4]
- **Pub/Sub** — producers and consumers decoupled through a broker/topic. [L4]
- **Transition table** — encode allowed state→state moves in a table. [L3]
- **Macro command** — a command grouping several commands; one undo reverts the group. [L3]
- **Snapshot (state capture)** — restore-by-capturing-state alternative to inverse commands. [L3]
- **Double dispatch** — resolve a call on two runtime types (element + visitor). [L3]

---

## 5. Concurrency

#### thread-fundamentals
- **synchronized** — built-in monitor mutex; one thread at a time per monitor. [L1]
- **volatile** — keyword giving cross-thread visibility and ordering for one variable, never atomicity. [L1]
- **AtomicInteger** — lock-free primitive whose read-modify-write is one indivisible step. [L1]
- **ReentrantLock** — explicit reentrant mutex. [L1]
- **ReentrantReadWriteLock** — shared-read / exclusive-write lock. [L1]
- **Semaphore** — permit counter for "at most N at once". [L1]
- **CountDownLatch** — one-shot latch used to stage deterministic race interleavings. [L1]
- **Thread.join** — happens-before edge publishing a finished thread's writes. [L1]
- **record** — immutable data carrier. [L1]
- **ConcurrentHashMap** — thread-safe map; individual calls atomic, sequences not. [L2]
- **HashMap** — plain non-thread-safe map. [L2]
- **double-checked locking** — lazy-init idiom that also needs `volatile` to be correct. [L3]
- **lazy initialization** — check-then-act hazard shape. [L3]
- **immutable object** — final fields / records that need no guard once published. [L3]
- **thread confinement** — confine state to one thread so nothing needs fixing. [L3]
- **global lock order** — fixed multi-lock ordering that breaks the deadlock cycle. [L3]
- **back-off with jitter** — randomised retry delay that breaks livelock symmetry. [L3]
- **aging** — deadline/priority promotion that bounds starvation wait. [L3]
- **Singleton** — lazy-singleton variants as the double-checked-locking case. [L4]

#### synchronization-primitives
- **synchronized** — built-in monitor; lock a private object, keep it short. [L1]
- **ReentrantLock** — explicit reentrant mutex adding tryLock/timeout/interrupt/fairness/Conditions. [L1]
- **ReentrantReadWriteLock** — shared read + exclusive write over one resource. [L1]
- **Semaphore** — permit counter (acquire/release), no owner, "at most N". [L1]
- **CountDownLatch** — one-shot countdown latch for "wait for N events". [L1]
- **CyclicBarrier** — reusable barrier: N parties wait for each other each round. [L1]
- **condition variable** — `wait/notify`/`Condition` block until a state predicate holds. [L1]
- **StampedLock** — optimistic-read lock (referenced). [L1]
- **Phaser** — barrier for a changing number of parties (referenced). [L1]
- **mutex** — cross-language non-reentrant mutex (`std::mutex`, `sync.Mutex`, `threading.Lock`). [L1]
- **reentrant mutex** — `RLock` / `std::recursive_mutex`. [L1]
- **channel (Go)** — buffered channel used as a semaphore / hand-off. [L1]
- **BlockingQueue** — higher-level structure when "queue not empty/full" is the predicate. [L2]

#### lock-free-concurrency
- **atomic / CAS** — `AtomicInteger`…, `compareAndSet`, `std::atomic`. [L1]
- **LongAdder** — contention-friendly split-cell counter. [L1]
- **AtomicStampedReference** — reference + stamp pair that defeats ABA. [L1]
- **AtomicMarkableReference** — reference + boolean (logical deletion). [L1]
- **VarHandle** — JDK acquire/release atomic modes (referenced). [L1]
- **Treiber stack** — lock-free LIFO stack: one CAS on an `AtomicReference` head. [L2]
- **ConcurrentLinkedQueue** — JDK lock-free queue (referenced). [L2]
- **ConcurrentLinkedDeque** — JDK lock-free deque (referenced). [L2]
- **CAS retry loop** — read-compute-CAS-retry recipe with a pure update function. [L3]
- **immutable object** — `AtomicReference` to an immutable record snapshot swaps two fields in one CAS. [L3]
- **safe memory reclamation** — hazard pointers / epoch reclamation / ref-counting for C++ lock-free code. [L3]
- **Strategy** — slot-allocation strategy (referenced). [L4]

#### concurrent-data-structures
- **ConcurrentHashMap** — bucket-level locking; compound methods are the atomic unit. [L2]
- **synchronizedMap** — one lock for everything. [L2]
- **BlockingQueue** — queue whose put/take wait. [L2]
- **ArrayBlockingQueue** — bounded array queue, one lock. [L2]
- **LinkedBlockingQueue** — optionally bounded node queue. [L2]
- **PriorityBlockingQueue** — unbounded ordered queue (referenced). [L2]
- **SynchronousQueue** — zero-capacity pure hand-off (referenced). [L2]
- **DelayQueue** — elements available after a delay (referenced). [L2]
- **CopyOnWriteArrayList** — every write copies the array; readers iterate a fixed snapshot lock-free. [L2]
- **ConcurrentSkipListSet** — ordered concurrent set; `pollFirst` = atomic take-lowest. [L2]
- **ConcurrentSkipListMap** — ordered concurrent map (referenced). [L2]
- **ConcurrentLinkedQueue** — non-blocking unbounded queue (referenced). [L2]
- **HashMap** — plain map (contrast). [L2]
- **TreeMap** — sorted backing map and in-memory range index. [L2]
- **sync.Map (Go)** — Go's specialised concurrent map. [L2]
- **copy-on-write** — immutable snapshot per write. [L3]
- **immutable snapshot** — copy-and-swap for a consistent whole-map view. [L3]
- **Observer** — listener-list pattern `CopyOnWriteArrayList` is built for (referenced). [L4]

#### classic-concurrency-patterns
- **producer-consumer** — bounded buffer handing work from fast to slow threads with backpressure. [L4]
- **readers-writers** — many consistent long reads, rare writes, via a read-write lock. [L4]
- **ReentrantReadWriteLock** — the textbook readers-writers primitive. [L1]
- **condition variable** — `Condition` (notFull/notEmpty) in the hand-built bounded buffer. [L1]
- **Semaphore** — "at most N in a section". [L1]
- **BlockingQueue** — delegated producer-consumer buffer. [L2]
- **ArrayBlockingQueue** — bounded buffer with a chosen capacity. [L2]
- **LRU cache** — HashMap + doubly-linked list where `get` is a write. [L2]
- **LFU cache** — frequency buckets + minFreq (or map + Min-Heap). [L2]
- **doubly-linked list** — eviction-order list of the LRU. [L2]
- **HashMap** — key→node index of the cache. [L2]
- **Min-Heap** — the LFU eviction structure. [L2]
- **poison pill** — sentinel item that shuts consumers down after the last real item. [L3]
- **in-flight future** — one `Future` per key so a miss loads exactly once. [L3]
- **striped locking** — sharded cache: N caches each with its own lock. [L3]
- **TTL** — expire on get in the same lock hold. [L3]
- **thread confinement** — actor-LRU: one goroutine owns the core, no lock. [L3]
- **immutable object** — cache immutable values so the cache needn't fix element races. [L3]

---

## 6. Architecture

#### schema-design
- **entity** — a thing with identity, mapped to a table. [L5]
- **value object** — no identity, value-equal, immutable (DateRange, money). [L5]
- **aggregate** — composition boundary used in the SQL/NoSQL choice. [L5]
- **primary key** — column set identifying a row. [L1]
- **foreign key** — declarative reference enforcing the "one" side. [L1]
- **UNIQUE / CHECK / NOT NULL constraint** — schema-enforced rules. [L1]
- **SQL trigger** — procedural guard for rules a declarative constraint can't say. [L1]
- **enum** — mapped to CHECK IN or a lookup table. [L1]
- **B-tree index** — sorted second copy enabling seek over scan. [L2]
- **partial index** — unique index scoped to open rows. [L2]
- **covering index** — answers the query without reading the table. [L2]
- **composite index** — multi-column; equality columns before the range column. [L2]
- **HashMap** — in-memory exact/unique index. [L2]
- **TreeMap / TreeSet** — in-memory ordered/range/nearest index. [L2]
- **Trie** — in-memory prefix index. [L2]
- **ConcurrentHashMap / ConcurrentSkipListMap** — thread-safe map/ordered index. [L2]
- **surrogate key** — invented immutable id, with UNIQUE still on the natural key. [L3]
- **denormalization** — store a derivable value and own its sync. [L3]
- **snapshot** — stored "as-of" value that must NOT change with the source. [L3]
- **lookup table** — table-backed open enum carrying attributes. [L3]
- **Repository** — interface hiding the index/store behind one class. [L4]
- **Single / Class / Concrete Table Inheritance** — three ways to map a type hierarchy to tables. [L4]

#### api-contracts
- **REST** — resources + HTTP semantics as the default API style. [L5]
- **GraphQL** — typed schema where the client picks fields. [L5]
- **RPC (gRPC)** — typed IDL methods for internal service-to-service. [L5]
- **entity** — domain object with behaviour/invariants that stays behind the boundary. [L5]
- **DTO** — plain data shape crossing the boundary; the entity never leaves. [L4]
- **State** — a lifecycle state machine (ACTIVE → PAID → EXITED). [L4]
- **interface / record / exception / enum** — in-process contract, DTO carrier, failure type, allow-list. [L1]
- **idempotency key** — client key per logical op so a retry replays instead of repeating. [L3]
- **cursor (keyset) pagination** — filter on a stable sort key. [L3]
- **offset pagination** — slice by position; duplicates/skips under change. [L3]
- **expand-and-contract / additive-only versioning** — compatible migration. [L3]
- **tolerant reader** — ignore unknown fields, map unknown enums to "unknown". [L3]
- **validation at the boundary** — shape/type/range checked at the edge. [L3]
- **error model** — one problem+json shape with a stable machine-readable code. [L3]

#### clean-architecture
- **layered architecture** — UI→business→data stack whose arrows follow the calls. [L5]
- **onion architecture** — domain model at the centre, all dependencies inward. [L5]
- **hexagonal architecture** — ports & adapters; adapters depend on ports the app owns. [L5]
- **clean architecture** — inward-only dependencies across rings. [L5]
- **dependency rule** — source dependencies point inward only. [L5]
- **vertical slice architecture** — cut by feature for change locality. [L5]
- **ports & adapters** — driving adapters call in; driven adapters implement out through ports. [L5]
- **domain / application / infrastructure / api / bootstrap layer** — the five layers. [L5]
- **entity** — identity + guarded state (Spot, Ticket). [L5]
- **value object** — identity-less immutable value that can't be built invalid. [L5]
- **aggregate** — lifetime-tested cluster saved as one unit. [L5]
- **Repository** — collection-like port for loading/saving aggregates. [L4]
- **Service Layer** — one use-case class per intent owning the transaction. [L4]
- **Unit of Work** — transaction boundary port with per-adapter rollback. [L4]
- **DTO** — boundary record; entity and wire shape change independently. [L4]
- **Factory** — factory method in wiring selecting the adapter. [L4]
- **dependency injection** — use cases receive ports and Clock via constructor. [L3]
- **interface / enum / exception / record** — port/role interface, domain enum, domain exception, value object. [L1]

---

## Note on cross-cutting tools

Several tools recur across modules (e.g. `Strategy`, `Factory`, `Repository`, `Singleton`, `immutable object`, `thread confinement`, `HashMap`, `record`) — the same tool reached from OOP, SOLID, concurrency, and architecture angles. That is the point: an LLD answer *composes* these tools, and the same tool is retrieved by different cues in different problems.
