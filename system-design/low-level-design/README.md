# Comprehensive Low-Level Design (LLD) & Object-Oriented Design Coursework

> A structured, ground-up curriculum designed for software engineering interviews (SDE-1, SDE-2, SDE-3) at top-tier tech companies (FAANG, Uber, Stripe, Atlassian, Swiggy, Flipkart, etc.).

---

## 📑 Table of Contents

1. [Deconstruction & Self-Inquiry (First Principles)](#1-deconstruction--self-inquiry-first-principles)
2. [Pedagogical Learning Progression](#2-pedagogical-learning-progression)
3. [Coursework Modules](#3-coursework-modules)
   - [Phase 0: OOP Foundations & Class Relationships](#phase-0-oop-foundations--class-relationships)
   - [Phase 1: SOLID Principles & Clean Code](#phase-1-solid-principles--clean-code)
   - [Phase 2: UML Modeling & Visual Architecture](#phase-2-uml-modeling--visual-architecture)
   - [Phase 3: Gang of Four (GoF) Design Patterns](#phase-3-gang-of-four-gof-design-patterns)
   - [Phase 4: Concurrency, Thread-Safety & State Synchronization](#phase-4-concurrency-thread-safety--state-synchronization)
   - [Phase 5: Schema Design, API Contracts & Clean Architecture](#phase-5-schema-design-api-contracts--clean-architecture)
   - [Phase 6: The 7-Step LLD Interview Execution Blueprint](#phase-6-the-7-step-lld-interview-execution-blueprint)
4. [Master Problem Taxonomy (30+ Tiered Interview Problems)](#4-master-problem-taxonomy-30-tiered-interview-problems)
5. [Master Curated Resource Directory](#5-master-curated-resource-directory)
   - [Top YouTube Channels & Playlists](#top-youtube-channels--playlists)
   - [Authoritative Textbooks](#authoritative-textbooks)
   - [Top GitHub Repositories & Portals](#top-github-repositories--portals)
6. [12-Week Structured Study Schedule & Milestone Tracker](#6-12-week-structured-study-schedule--milestone-tracker)

---

## 1. Deconstruction & Self-Inquiry (First Principles)

```mermaid
flowchart TD
    LLD["<b>What is Low-Level Design (LLD)?</b><br/>Object-Oriented Design & Machine Coding"]
    
    LLD --> OOP["<b>1. Object-Oriented Pillars & UML</b><br/>• Abstraction & Encapsulation<br/>• Composition vs Inheritance<br/>• Class & Sequence Diagrams"]
    LLD --> SOLID["<b>2. SOLID & Clean Principles</b><br/>• SRP, OCP, LSP, ISP, DIP<br/>• DRY, KISS & YAGNI<br/>• Clean Architecture"]
    LLD --> DP["<b>3. Design Patterns & Modularity</b><br/>• Creational (Factory, Builder)<br/>• Structural (Adapter, Decorator)<br/>• Behavioral (Strategy, Observer, State)"]
    LLD --> CONC["<b>4. Concurrency & State Safety</b><br/>• Race Conditions & Critical Sections<br/>• Reentrant & ReadWrite Locks<br/>• Thread-Safe Collections"]
```

### Q1: What makes LLD distinct from HLD and DSA?
* **Data Structures & Algorithms (DSA)** asks: *"Can you optimize CPU time complexity and memory space for an algorithmic problem?"*
* **High-Level Design (HLD)** asks: *"Can you design distributed architectures, microservices, databases, load balancers, caching layers, and partition strategies at scale?"*
* **Low-Level Design (LLD / OOD / Machine Coding)** asks: *"Can you convert ambiguous business requirements into maintainable, modular, extensible, and thread-safe object-oriented code within 45–90 minutes?"*

### Q2: What are interviewers evaluating during an LLD / Machine Coding round?
1. **Requirements Clarification**: Asking the right questions to resolve ambiguity, scoping core use cases, and identifying boundary conditions.
2. **Entity & Relationship Modeling**: Identifying the right classes and distinguishing *Inheritance vs Composition vs Aggregation vs Association*.
3. **Design Principles (SOLID)**: Ensuring classes have single responsibilities and are open for extension without modifying existing tested code.
4. **Pattern Recognition**: Applying GoF design patterns organically to decouple components without over-engineering.
5. **Code Hygiene & Readability**: Naming conventions, modular directory layouts, clean interfaces, and proper exception handling.
6. **Concurrency & Thread Safety**: Handling race conditions, locks, mutexes, synchronized blocks, and atomic primitives where shared state is accessed.

---

## 2. Pedagogical Learning Progression

```mermaid
flowchart TD
    P0["<b>Phase 0</b><br/>OOP Foundations & Class Relationships"] --> P1["<b>Phase 1</b><br/>SOLID Principles & Clean Code"]
    P1 --> P2["<b>Phase 2</b><br/>UML Modeling (Class, Sequence & State Diagrams)"]
    P2 --> P3["<b>Phase 3</b><br/>Gang of Four (GoF) Design Patterns"]
    P3 --> P4["<b>Phase 4</b><br/>Concurrency, Locks & State Synchronization"]
    P4 --> P5["<b>Phase 5</b><br/>Schema Design & Clean Architecture"]
    P5 --> P6["<b>Phase 6</b><br/>The 7-Step LLD Interview Blueprint"]
    P6 --> P7["<b>Phase 7</b><br/>Classic Domain Problem Mastery (30+ Systems)"]
    P7 --> P8["<b>Phase 8</b><br/>Timed Machine Coding & Mock Drills"]
```

---

## 3. Coursework Modules

---

### Phase 0: OOP Foundations & Class Relationships
> **Objective**: Understand objects, classes, and interactions from a structural design perspective rather than basic syntax.

📘 **Modules**:
* [OOP Foundations & Class Relationships](OOP/README.md): the 4 pillars, composition, interfaces vs abstract classes, class relationships
* [OOP practice problems](OOP/problems/README.md): five interview-style prompts with solutions in Python, Java, C++ and Go

#### Core Topics to Master
1. **The 4 Pillars in Practice**:
   - **Abstraction**: Exposing minimal interfaces, hiding internal implementation details.
   - **Encapsulation**: Guarding object state via access modifiers and validation invariants.
   - **Inheritance**: The `"IS-A"` relationship, code reuse vs hierarchy rigidity.
   - **Polymorphism**: Dynamic method dispatch, virtual tables, runtime vs compile-time polymorphism.
2. **Class Relationships & Coupling**:
   - **Association**: General connection (`Teacher` uses `Book`).
   - **Aggregation**: Weak `"HAS-A"` relationship where children survive parent deletion (`Department` has `Professors`).
   - **Composition**: Strong `"HAS-A"` relationship where child lifetime is bound to the parent (`House` has `Rooms`).
   - **Dependency**: A method depends on another class parameter or local instance.
3. **Abstract Classes vs Interfaces**:
   - When to use interfaces (behavior contracts, multiple inheritance of type) vs abstract classes (shared state, default skeleton implementations).

#### Primary Study Resources
* 📺 **YouTube**: [Kunal Kushwaha - Complete Object Oriented Programming (OOP) in Java Masterclass](https://www.youtube.com/playlist?list=PL9gnSGHSqcno1G3XjUbwzXHL8_EttOuKk) *(100% Free, Public, ~1M+ views, covers memory, classes, 4 pillars, abstract classes & interfaces)*
* 📺 **YouTube**: [freeCodeCamp.org - Object Oriented Programming (OOP) Full Course](https://www.youtube.com/results?search_query=freecodecamp+object+oriented+programming+full+course) *(100% Free, millions of views)*
* 📺 **YouTube**: [Christopher Okhravi - OOP Basics & Design Philosophy](https://www.youtube.com/playlist?list=PLrhzvIcii6GNjpARdnO4ueTUAVR9eMBpc) *(100% Free conceptual breakdown)*
* 📖 **Reading**: *Head First Object-Oriented Analysis and Design* (Chapters 1–3).

---

### Phase 1: SOLID Principles & Clean Code
> **Objective**: Write flexible, decoupled code that accommodates evolving business requirements with minimal refactoring.

📘 **Module**: [SOLID Principles & Clean Code](SOLID/README.md): SRP, OCP, LSP, ISP, DIP with worked examples

```mermaid
flowchart LR
    subgraph SOLID["SOLID Principles"]
        direction TB
        S["<b>S</b> - Single Responsibility"] --> S_DESC["A class should have only one reason to change"]
        O["<b>O</b> - Open-Closed"] --> O_DESC["Open for extension, closed for modification"]
        L["<b>L</b> - Liskov Substitution"] --> L_DESC["Subtypes must be substitutable for base types"]
        I["<b>I</b> - Interface Segregation"] --> I_DESC["Clients shouldn't depend on unused interfaces"]
        D["<b>D</b> - Dependency Inversion"] --> D_DESC["Depend on abstractions, not concretions"]
    end
```

#### Core Topics to Master
* **SRP**: Separating domain logic, data persistence, and notification dispatching into dedicated classes.
* **OCP**: Using interfaces/strategies so introducing a new payment provider or pricing algorithm requires zero edits to existing classes.
* **LSP**: Avoiding subclasses that throw `UnsupportedOperationException` or violate base class contracts (e.g., Square-Rectangle violation).
* **ISP**: Breaking down fat interfaces into cohesive, client-specific role interfaces.
* **DIP**: Inversion of Control (IoC), Constructor Dependency Injection, avoiding hardcoded `new` instantiations inside business services.
* **Composition over Inheritance**: Avoiding fragile base class hierarchies by composing behaviors.

#### Primary Study Resources
* 📺 **YouTube**: [Alex Hyett - SOLID Principles: Do You Really Understand Them?](https://www.youtube.com/watch?v=kF7rQmSRlq0) *(100% Free, ~450k+ views)*
* 📺 **YouTube**: [Coder Army - SOLID Design Principles: Complete Guide with Code Examples](https://www.youtube.com/watch?v=UsNl8kcU4UA) *(100% Free, verified walkthroughs)*
* 📖 **Reading**: *Clean Code* & *Clean Architecture* by Robert C. Martin (Uncle Bob).

---

### Phase 2: UML Modeling & Visual Architecture
> **Objective**: Quickly sketch class diagrams, entity relationships, and execution flows within 5–10 minutes during interviews.

#### 1. UML Class Relationship Notation Cheatsheet (Mermaid)

```mermaid
classDiagram
    direction LR
    class BaseClass
    class SubClass
    BaseClass <|-- SubClass : Inheritance (IS-A)

    class Interface {
        <<interface>>
    }
    class Implementation
    Interface <|.. Implementation : Realization (Implements)

    class WholeComposition
    class PartComposition
    WholeComposition *-- PartComposition : Composition (Owns Lifecycle)

    class WholeAggregation
    class PartAggregation
    WholeAggregation o-- PartAggregation : Aggregation (Weak HAS-A)

    class Client
    class Service
    Client --> Service : Association (Knows / Calls)

    class Consumer
    class Dependency
    Consumer ..> Dependency : Dependency (Uses as parameter)
```

#### 2. Representative LLD Class Diagram (Parking Lot System)

Below is an interview-grade UML class diagram showing how entities, strategies, factories, and relationships fit together:

```mermaid
classDiagram
    direction TB

    %% Enums
    class VehicleType {
        <<enumeration>>
        CAR
        BIKE
        TRUCK
    }

    class SpotType {
        <<enumeration>>
        COMPACT
        LARGE
        MOTORBIKE
    }

    %% Vehicle Hierarchy
    class Vehicle {
        <<abstract>>
        -String licenseNumber
        -VehicleType vehicleType
        +getLicenseNumber() String
        +getVehicleType() VehicleType
    }
    class Car {
        +Car(String licenseNumber)
    }
    class Bike {
        +Bike(String licenseNumber)
    }
    class Truck {
        +Truck(String licenseNumber)
    }
    Vehicle <|-- Car
    Vehicle <|-- Bike
    Vehicle <|-- Truck

    %% Parking Spot Hierarchy
    class ParkingSpot {
        <<abstract>>
        -int spotId
        -SpotType spotType
        -boolean isFree
        -Vehicle parkedVehicle
        +assignVehicle(Vehicle v) boolean
        +vacateVehicle() void
        +isAvailable() boolean
    }
    class CompactSpot {
        +assignVehicle(Vehicle v) boolean
    }
    class LargeSpot {
        +assignVehicle(Vehicle v) boolean
    }
    class MotorbikeSpot {
        +assignVehicle(Vehicle v) boolean
    }
    ParkingSpot <|-- CompactSpot
    ParkingSpot <|-- LargeSpot
    ParkingSpot <|-- MotorbikeSpot
    ParkingSpot o-- Vehicle : hosts

    %% Parking Floor & Lot
    class ParkingFloor {
        -int floorNumber
        -Map~SpotType, List~ParkingSpot~~ spotsMap
        +addSpot(ParkingSpot spot) void
        +getAvailableSpot(SpotType type) ParkingSpot
    }
    class ParkingLot {
        -String name
        -List~ParkingFloor~ floors
        -ParkingStrategy strategy
        -static ParkingLot instance
        +static getInstance() ParkingLot
        +parkVehicle(Vehicle v) Ticket
        +unparkVehicle(Ticket t) double
    }

    %% Parking Strategy Interface & Implementations
    class ParkingStrategy {
        <<interface>>
        +findSpot(List~ParkingFloor~ floors, VehicleType type) ParkingSpot
    }
    class NearestToEntranceStrategy {
        +findSpot(List~ParkingFloor~ floors, VehicleType type) ParkingSpot
    }
    class LowestFloorFirstStrategy {
        +findSpot(List~ParkingFloor~ floors, VehicleType type) ParkingSpot
    }
    ParkingStrategy <|.. NearestToEntranceStrategy
    ParkingStrategy <|.. LowestFloorFirstStrategy

    %% Ticket & Payment
    class Ticket {
        -String ticketId
        -Vehicle vehicle
        -ParkingSpot spot
        -Instant entryTime
        +getDurationHours() double
    }
    class PaymentService {
        +calculateAmount(Ticket t) double
        +processPayment(Ticket t, double amount) boolean
    }

    %% Relationships
    ParkingLot *-- ParkingFloor : owns (Composition)
    ParkingFloor *-- ParkingSpot : owns (Composition)
    ParkingLot o-- ParkingStrategy : uses (Aggregation)
    ParkingLot ..> Ticket : creates (Dependency)
    ParkingLot ..> PaymentService : coordinates (Dependency)
    Ticket --> Vehicle : associates
    Ticket --> ParkingSpot : associates
```

#### 3. Sequence Diagram: Vehicle Parking Workflow

```mermaid
sequenceDiagram
    autonumber
    actor Driver
    participant Gate as EntryGateController
    participant PL as ParkingLot (Singleton)
    participant Strategy as ParkingStrategy
    participant Spot as ParkingSpot
    participant TicketRepo as TicketRepository

    Driver->>Gate: scanAndPark(Vehicle)
    Gate->>PL: parkVehicle(Vehicle)
    PL->>Strategy: findSpot(floors, vehicle.getType())
    Strategy-->>PL: targetSpot
    alt Spot Found
        PL->>Spot: assignVehicle(Vehicle)
        Spot-->>PL: true (Locked & Assigned)
        PL->>TicketRepo: createTicket(Vehicle, Spot, timestamp)
        TicketRepo-->>PL: Ticket (ID: T-101)
        PL-->>Gate: Ticket
        Gate-->>Driver: issueTicket(T-101) & openBarrier()
    else No Spot Available
        PL-->>Gate: ParkingFullException
        Gate-->>Driver: display "Lot Full"
    end
```

#### 4. State Machine Diagram: Parking Spot Lifecycle

```mermaid
stateDiagram-v2
    [*] --> Available : System Start

    Available --> Reserved : Request Parking Lock (TTL 5 mins)
    Reserved --> Available : Lock Expired / Timeout
    Reserved --> Occupied : Vehicle Sensed / Parked

    Occupied --> PaymentPending : Exit Gate Scanned
    PaymentPending --> Available : Payment Successful & Spot Vacated
    PaymentPending --> Occupied : Payment Failed / Retrying

    Available --> OutOfService : Maintenance / Fault
    OutOfService --> Available : Maintenance Resolved
```

#### Primary Study Resources
* 📺 **YouTube**: [Lucid Software - UML Class Diagram Tutorial](https://www.youtube.com/watch?v=UI6lqHOVHic)
* 📺 **YouTube**: [Christopher Okhravi - UML Class Relationships Explained](https://www.youtube.com/playlist?list=PLrhzvIcii6GNjpARdnO4ueTUAVR9eMBpc)
* 🛠️ **Practice Tool**: [Mermaid.js Live Editor](https://mermaid.live) / [PlantUML](https://plantuml.com).

---

### Phase 3: Gang of Four (GoF) Design Patterns
> **Objective**: Master the 23 GoF design patterns with deep focus on the 12 most frequently evaluated patterns in tech interviews.

📘 **Modules**:
* [Creational](design-patterns/01-creational/README.md): Factory Method, Abstract Factory, Builder, Singleton, Prototype
* [Structural](design-patterns/02-structural/README.md): Adapter, Decorator, Facade, Proxy, Composite
* [Behavioral](design-patterns/03-behavioral/README.md): Strategy, Observer, State, Command, Chain of Responsibility, Template Method

```mermaid
flowchart TD
    DPS["<b>Gang of Four (GoF) Design Pattern Suite</b>"]
    
    DPS --> C["<b>Creational</b><br/>• Factory Method<br/>• Abstract Factory<br/>• Builder<br/>• Singleton<br/>• Prototype"]
    DPS --> B["<b>Behavioral</b><br/>• Strategy<br/>• Observer<br/>• State<br/>• Command<br/>• Chain of Responsibility<br/>• Template Method"]
    DPS --> S["<b>Structural</b><br/>• Adapter<br/>• Decorator<br/>• Facade<br/>• Proxy<br/>• Composite"]
```

#### 1. Creational Patterns
* **Factory Method & Abstract Factory**: Encapsulating object creation logic (e.g., Vehicle Factory, Notification Factory, Cross-Platform UI Factory).
* **Builder Pattern**: Step-by-step object construction with fluent method chaining (e.g., HTTP Request Builder, SQL Query Builder, Meal Builder).
* **Singleton Pattern**: Ensuring a single shared instance with thread safety (Double-Checked Locking, Bill Pugh Holder idiom, Enum Singleton).
* **Prototype Pattern**: Cloning expensive pre-configured objects.

#### 2. Structural Patterns
* **Adapter Pattern**: Translating one interface to another (e.g., Integrating third-party payment gateways like Stripe/PayPal into a common `PaymentProcessor`).
* **Decorator Pattern**: Dynamically adding responsibilities to objects without subclass explosion (e.g., Pizza toppings, Coffee addons, Java I/O streams).
* **Facade Pattern**: Exposing a simplified top-level interface over a complex internal subsystem.
* **Proxy Pattern**: Controlling access to an object for lazy initialization, caching, logging, or authorization (Virtual, Protection, Remote Proxy).
* **Composite Pattern**: Treating individual objects and object hierarchies uniformly (e.g., File System: Files and Folders).

#### 3. Behavioral Patterns
* **Strategy Pattern**: Defining a family of swappable algorithms selected at runtime (e.g., Route calculation, Dynamic pricing, Matching algorithms).
* **Observer Pattern**: 1-to-many subscription notification model (e.g., Pub-Sub event bus, Stock ticker, Live score updates).
* **State Pattern**: Encapsulating state-specific behavior into separate classes to eliminate complex `if-else` / `switch` cascades (e.g., Vending Machine, ATM, Order State).
* **Command Pattern**: Encapsulating actions as objects to support undo/redo, queues, and task scheduling (e.g., Remote Control, Transaction processing).
* **Chain of Responsibility**: Passing requests along a handler pipeline until handled (e.g., Middleware, Logging levels, ATM cash dispenser).
* **Template Method**: Defining the invariant skeleton of an algorithm in an abstract base class while letting subclasses override specific steps.

#### Primary Study Resources
* 📺 **YouTube (Best Conceptual Intuition)**: [Christopher Okhravi - Design Patterns in OOP](https://www.youtube.com/playlist?list=PLrhzvIcii6GNjpARdnO4ueTUAVR9eMBpc) *(100% Free, ~18 videos, gold standard for patterns)*
* 📺 **YouTube**: [Derek Banas - Java Design Patterns Video Series](https://www.youtube.com/playlist?list=PLF206E906175C7E07) *(100% Free, ~27 videos)*
* 📺 **YouTube**: [Coder Army - Ultimate Design Patterns in LLD](https://youtube.com/playlist?list=PLQEaRBV9gAFvzp6XhcNFpk1WdOcyVo9qT) *(100% Free, step-by-step Java/C++ code)*
* 📺 **YouTube**: [codeWithAryan - Low Level Design & Design Patterns](https://www.youtube.com/playlist?list=PLpxM6m39X_t-Rk9lZVVD4U6JycAAIIEDW) *(100% Free course)*
* 🌐 **Interactive Portal**: [Refactoring.Guru - Design Patterns](https://refactoring.guru/design-patterns)
* 📖 **Reading**: *Head First Design Patterns* (2nd Edition).

---

### Phase 4: Concurrency, Thread-Safety & State Synchronization
> **Objective**: Guard shared in-memory state against race conditions and deadlocks in multi-threaded environments.

📘 **Modules**:
* [1. Thread Fundamentals](concurrency/01-thread-fundamentals/README.md): race conditions, atomicity, visibility, deadlock, livelock, starvation
* [2. Synchronization Primitives](concurrency/02-synchronization-primitives/README.md): `synchronized`, `ReentrantLock`, read-write locks, `Semaphore`, latches, `Condition`
* [3. Lock-Free Concurrency](concurrency/03-lock-free-concurrency/README.md): atomics, CAS, the ABA problem
* [4. Concurrent Data Structures](concurrency/04-concurrent-data-structures/README.md): `ConcurrentHashMap`, `BlockingQueue`, `CopyOnWriteArrayList`
* [5. Classic Concurrency Patterns](concurrency/05-classic-concurrency-patterns/README.md): producer-consumer, readers-writers, thread-safe cache

#### Core Topics to Master
* **Thread Fundamentals**: Race conditions, critical sections, atomicity, visibility (`volatile`), deadlocks, livelocks, starvation.
* **Synchronization Primitives**: Mutexes, `synchronized`, `ReentrantLock`, `ReentrantReadWriteLock`, `Semaphore`, `CountDownLatch`.
* **Lock-Free Concurrency**: Atomic primitives (`AtomicInteger`, `AtomicReference`), Compare-And-Swap (CAS).
* **Concurrent Data Structures**: `ConcurrentHashMap`, `BlockingQueue`, `CopyOnWriteArrayList`.
* **Classic Concurrency Patterns**:
  * Producer-Consumer (Bounded buffer with condition variables).
  * Readers-Writers problem (ReadWriteLock optimization).
  * Thread-safe In-Memory Cache (LRU/LFU with locks).

#### Cross-Language Primitive Mapping

> The topic bullets above use Java naming. The same concepts exist in every language, but **not one-to-one** — use this table to translate before picking a track.

| Concept | Java | C++ | Python | Go |
| :--- | :--- | :--- | :--- | :--- |
| Basic mutual exclusion | `synchronized`, `ReentrantLock` | `std::mutex`, `std::recursive_mutex` | `threading.Lock`, `RLock` | `sync.Mutex` |
| Read-write lock | `ReentrantReadWriteLock` | `std::shared_mutex` | *(none built-in)* | `sync.RWMutex` |
| Semaphore | `Semaphore` | `std::counting_semaphore` | `threading.Semaphore` | buffered `chan struct{}` |
| Latch / barrier | `CountDownLatch`, `CyclicBarrier` | `std::latch`, `std::barrier` | `threading.Event`, `Barrier` | `sync.WaitGroup` |
| Condition variable | `Object.wait/notify`, `Condition` | `std::condition_variable` | `threading.Condition` | `sync.Cond` *(channels preferred)* |
| Atomics / CAS | `AtomicInteger`, `AtomicReference` | `std::atomic<T>`, `compare_exchange_strong` | ⚠️ GIL makes this largely moot | `sync/atomic`, `atomic.CompareAndSwap*` |
| Concurrent map | `ConcurrentHashMap` | *(no std equivalent; use `shared_mutex`)* | `dict` + explicit `Lock` | `sync.Map` |
| Blocking queue | `BlockingQueue` | *(hand-rolled with `condition_variable`)* | `queue.Queue` | `chan T` |
| Thread pool | `ExecutorService` | `std::jthread` + custom pool | `concurrent.futures.ThreadPoolExecutor` | goroutines + worker pool |

**Track selection guidance**:
* **C++** maps ~1:1 onto every bullet above (including CAS and a real memory model) — pick this if you want the closest Java substitute.
* **Python** is **GIL-constrained**: threads give correctness-under-shared-state, *not* CPU parallelism. The lock-free/CAS bullet is largely inapplicable.
* **Go** is **channel-first (CSP)**: a Go answer to "thread-safe cache" is structurally unlike the Java one. Communicate by sharing memory → share memory by communicating.

---

#### Primary Study Resources

##### ☕ Java

| Resource | Length / Views | Covers |
| :--- | :--- | :--- |
| 📺 [Defog Tech - Java Concurrency & ExecutorService Series](https://www.youtube.com/watch?v=6Oo-9Can3H8) | ~471k views | Thread safety, locks, atomics, concurrent collections |
| 📺 [codeWithAryan - Concurrency & Multithreading Complete LLD Course](https://www.youtube.com/watch?v=Rot2QnaUqBU) | ~7.5 hrs | Comprehensive LLD-shaped crash course |

##### ⚙️ C++

> Closest match to Java in rigor — has a real memory model, so it covers visibility/ordering *better* than Java does.

| Resource | Length / Views | Covers |
| :--- | :--- | :--- |
| 📺 [Sahil Batra - Multi-Threading & Concurrency in C++ (Interview Prep)](https://www.youtube.com/playlist?list=PL5AvXwmzg5S1DrsLiTH2HLnim0fiKXcQC) | 8 videos, all free | Explicitly LLD-interview-scoped; highest signal-per-minute |
| 📺 [Anthony Williams - An Introduction to Multithreading in C++20 (CppCon)](https://www.youtube.com/watch?v=A7sVFJLJM-A) | 1h 07m · ~102k | Modern C++20: `jthread`, `latch`, `barrier`, `counting_semaphore` |
| 📺 [Fedor Pikus - C++ atomics, from basic to advanced (CppCon)](https://www.youtube.com/watch?v=ZQFzMfHIxng) | 1h 14m · ~280k | **Directly covers the Lock-Free / CAS bullet** |

##### 🐍 Python

> ⚠️ Watch the GIL talk **first** — without it, the rest of the Python track is cargo-culted.

| Resource | Length / Views | Covers |
| :--- | :--- | :--- |
| 📺 [David Beazley - Understanding the Python GIL](https://www.youtube.com/watch?v=Obt-vMVdM8s) | 46m · ~126k | The canonical GIL talk; why Python concurrency differs |
| 📺 [Corey Schafer - Python Threading Tutorial](https://www.youtube.com/watch?v=IEEhzQoKtQU) | 36m · ~918k | `threading`, `ThreadPoolExecutor`, race conditions |
| 📺 [Corey Schafer - AsyncIO Complete Guide to Async Programming](https://www.youtube.com/watch?v=oAkLSJNr5zY) | 1h 43m · ~166k | Full async/await + event loop, animated |

##### 🐹 Go

> Different paradigm — CSP/channels rather than shared-memory locks.

| Resource | Length / Views | Covers |
| :--- | :--- | :--- |
| 📺 [Rob Pike - Concurrency is not Parallelism](https://www.youtube.com/watch?v=oV9rvDllKEg) | 31m · ~186k | **Language-agnostic** — worth watching on any track |
| 📺 [Rob Pike - Go Concurrency Patterns (Google I/O 2012)](https://www.youtube.com/watch?v=f6kdp27TYZs) | 51m · ~887k | Foundational CSP talk; producer-consumer via channels |
| 📺 [Hitesh Choudhary - Race Condition in Golang](https://www.youtube.com/watch?v=4TCNUa-5wmI) | 19m · ~31k | `-race` detector + `sync.Mutex` fixes (Pike's talks skip locking) |

---

### Phase 5: Schema Design, API Contracts & Clean Architecture
> **Objective**: Structure code into clean architectural layers that cleanly translate to both in-memory machine coding and persistent backend microservices.

📘 **Modules**:
* [1. Schema Design](architecture/01-schema-design/README.md): entities, keys, normalisation, indexes, in-memory indexing
* [2. API Contracts](architecture/02-api-contracts/README.md): resource modelling, status codes, idempotency, pagination, DTOs
* [3. Clean Architecture & Layering](architecture/03-clean-architecture/README.md): the Dependency Rule, repository/service/controller layers

#### Core Topics to Master
* **Layered / Onion Architecture**:
  * **Domain Layer (Entities & Value Objects)**: Pure business models, zero external dependencies.
  * **Repository Layer**: Abstraction over storage (In-memory `Map` / `ConcurrentHashMap` for interviews, SQL/NoSQL in production).
  * **Service / Manager Layer**: Business logic workflows, transactions, and domain event orchestration.
  * **Controller / API Layer**: Request parsing, parameter validation, and DTO conversion.
* **Data Transfer Objects (DTOs)** vs **Domain Entities**.
* **In-Memory Indexing**: Using HashMaps, TreeMaps, and Tries for sub-millisecond querying in machine coding rounds.

#### The Dependency Rule (Why Layering Matters)

> Source code dependencies must point **inward only**. The domain layer knows nothing about the database, the framework, or the transport protocol. This is what makes a machine-coding solution swappable from an in-memory `Map` to Postgres without touching business logic — and it is the single most common thing interviewers probe when they ask *"what if we moved this to a real database?"*

```mermaid
flowchart LR
    C["<b>Controller / API</b><br/>Parses requests, validates<br/>input, maps DTO to domain"] --> S["<b>Service / Manager</b><br/>Business workflows,<br/>transactions, orchestration"]
    S --> R["<b>Repository (Interface)</b><br/>Storage abstraction —<br/>defined in the domain"]
    S --> D["<b>Domain Entities</b><br/>Pure business models,<br/>zero external dependencies"]
    R -.implemented by.-> IMPL["<b>InMemoryRepository</b> (interview)<br/><b>SqlRepository</b> (production)"]
```

**Interview payoff**: when asked to add persistence, you point at the `Repository` interface and say *"only the implementation changes"* — that is a live demonstration of DIP from Phase 1.

#### Architecture & Layering

| Resource | Length / Views | Covers |
| :--- | :--- | :--- |
| 📺 [Drawing Boxes - Hexagonal, Onion & Clean Architecture](https://www.youtube.com/watch?v=JubdZIdLQ4M) | 5m · ~99k | **Start here.** All three variants contrasted in one diagram |
| 📺 [Amichai Mantinband - Understand Clean Architecture in 7 Minutes](https://www.youtube.com/watch?v=1OLSE6tX71Y) | 7m · ~217k | The dependency rule and layer responsibilities |
| 📺 [Alex Hyett - Hexagonal Architecture: What You Need To Know](https://www.youtube.com/watch?v=bDWApqAUjEI) | 8m · ~189k | Ports & adapters framing |
| 📺 [Robert C. Martin - Clean Architecture and Design](https://www.youtube.com/watch?v=Nsjsiz2A9mg) | 59m · ~284k | The original argument from Uncle Bob himself |
| 📺 [CodeOpinion - Vertical Slice Architecture, not Layers!](https://www.youtube.com/watch?v=L2Wnq0ChAIA) | 46m · ~149k | **The counter-argument** — when layering is over-engineering |

#### Repository, Service & DTO Layers

| Resource | Length / Views | Covers |
| :--- | :--- | :--- |
| 📺 [Daniel Smidstrup - Controller-Service-Repository in Spring Boot](https://www.youtube.com/watch?v=D44si7o4ndg) | 8m · ~37k | The exact three-layer split, with code |
| 📺 [Patrick God - The Repository Pattern Explained](https://www.youtube.com/watch?v=Wiy54682d1w) | 13m · ~92k | Storage abstraction with code examples |
| 📺 [Java Guides - Understanding the DTO Pattern in 4 Minutes](https://www.youtube.com/watch?v=MAIkC9KctVw) | 4m · ~94k | DTO vs entity, and why you separate them |
| 📺 [CodeSnippet - Layered Architecture in Spring Boot](https://www.youtube.com/watch?v=Kzrm-BdLckE) | 22m · ~69k | Longer walkthrough of the same stack |

#### API Contract Design

| Resource | Length / Views | Covers |
| :--- | :--- | :--- |
| 📺 [Hello Interview - API Design in System Design Interviews (Meta Staff)](https://www.youtube.com/watch?v=DQ57zYedMdQ) | 29m · ~265k | **Interview-framed**: REST vs GraphQL vs RPC, pagination |
| 📺 [ByteByteGo - Good APIs vs Bad APIs: 7 Tips for API Design](https://www.youtube.com/watch?v=_gQaygjm_hg) | 6m · ~335k | Naming, idempotency, versioning in brief |
| 📺 [ByteMonk - 9 Must-Know REST API Design Principles](https://www.youtube.com/watch?v=pJ83mmqcvoQ) | 10m · ~120k | Resource modelling and status-code discipline |

#### Schema Design & Normalization

| Resource | Length / Views | Covers |
| :--- | :--- | :--- |
| 📺 [Decomplexify - Learn Database Normalization (1NF → 5NF)](https://www.youtube.com/watch?v=GFQaEYEc8_8) | 29m · ~3.17M | The clearest normalization explanation on YouTube |
| 📺 [Gate Smashers - Introduction to the ER Model](https://www.youtube.com/watch?v=gbVev8RuZLg) | 9m · ~3.24M | Entity-relationship modelling basics |
| 📺 [freeCodeCamp - Database Design Full Course](https://www.youtube.com/watch?v=ztHopE5Wnpc) | 8h 07m · ~3.25M | Reference course — dip in by chapter, don't watch linearly |

---

### Phase 6: The 7-Step LLD Interview Execution Blueprint
> **Objective**: A repeatable, time-tested strategy to pace and deliver complete, high-quality designs in 45–60 minute interviews.

```mermaid
timeline
    title 45-60 Minute LLD Interview Timeline
    00 - 05 min : 1. Clarify Scope & NFRs : Resolve ambiguities & edge cases
    05 - 12 min : 2. Identify Actors & Entities : Nouns to domain classes & state
    12 - 20 min : 3. Class Relationships & UML : Association, Composition, Inheritance
    20 - 25 min : 4. Map Design Patterns : Strategy, Factory, Observer, State
    25 - 45 min : 5. Code Core Logic & Services : Models, Interfaces, Repositories, Managers
    45 - 50 min : 6. Concurrency & Edge Cases : Locks, Atomic types, Custom Exceptions
    50 - 60 min : 7. Extensibility Walkthrough : Demonstrate OCP adherence & refactor
```

#### Step-by-Step Breakdown
1. **Clarification (00–05 min)**: Define in-scope vs out-of-scope functional requirements. Establish scale, concurrency needs, and interface type (CLI, in-memory API, REST).
2. **Entity Discovery (05–12 min)**: Extract nouns from requirements to create core domain models (e.g., `User`, `ParkingLot`, `Vehicle`, `Ticket`, `Gate`).
3. **Class Relationships (12–20 min)**: Establish inheritance, composition, and associations. Produce a clear class diagram.
4. **Pattern Mapping (20–25 min)**: Choose appropriate patterns (e.g., Strategy for parking allocation, Factory for vehicle creation, Observer for notifications). State *why* you chose them.
5. **Core Implementation (25–45 min)**: Write clean, runnable code starting from Interfaces and Models, then Services and Managers. Keep methods short and well-named.
6. **Concurrency & Edge Cases (45–50 min)**: Protect shared resources with appropriate locks/atomic types. Add custom domain exceptions (e.g., `SeatAlreadyBookedException`).
7. **Extensibility Walkthrough (50–60 min)**: Demonstrate how a new requirement (e.g., adding Electric Vehicle charging spots) can be introduced without modifying existing classes (OCP proof).

---

## 4. Master Problem Taxonomy (30+ Tiered Interview Problems)

```mermaid
mindmap
  root((LLD Problem Taxonomy))
    State & Games
      Tic-Tac-Toe
      Snake & Ladder
      Chess Game
      Minesweeper
      Battleship
    Booking & Assets
      Parking Lot
      Movie Booking (BookMyShow)
      Hotel Room Reservation
      Airline Reservation
    Commerce & Rides
      Food Delivery (Swiggy / Zomato)
      Cab Booking (Uber / Lyft)
      E-Commerce Cart & Checkout
      Courier Tracking Service
    System Utilities
      Rate Limiter (Token Bucket / Leaky Bucket)
      In-Memory LRU / LFU Cache
      Pub-Sub Message Queue (Kafka-lite)
      Logging Framework (Log4j-lite)
    Hardware & Machines
      Elevator System
      Vending Machine
      ATM System
    Finance & Social
      Splitwise (Expense Sharing)
      Payment Gateway Aggregator
      Notification Engine
```

### Problem Deep Dives (30 Classic LLD Interview Problems with Video Evidence)

> Every problem below includes key architectural patterns, core classes, and verified top-tier YouTube lectures with **>10,000 views** (many with 50,000 to 500,000+ views).

---

#### 1. Hardware & State Machines (3 Problems)

* **1. Elevator System**:
  * *Patterns*: **State Pattern** (Idle, MovingUp, MovingDown), **Strategy Pattern** (Dispatching algorithms: LOOK, SCAN, FCFS), Request Queue with Multithreading.
  * *Core Classes*: `ElevatorController`, `ElevatorCar`, `InternalButton`, `ExternalButton`, `DispatchStrategy`, `Floor`.
  * 📺 **YouTube**: [codeWithAryan - Elevator System Low-Level Design (LLD)](https://www.youtube.com/watch?v=gV4NeR4Ms9Y) *(~22k+ views, 100% Free)*
  * 📺 **YouTube**: [Think Software - Elevator System Design | Grokking the OOD](https://www.youtube.com/watch?v=siqiJAJWUVg) *(~194k+ views, 100% Free)*

* **2. Vending Machine**:
  * *Patterns*: **State Pattern** (`IdleState`, `HasMoneyState`, `DispenseState`, `SoldOutState`), **Chain of Responsibility** (Coin/Note validation), Inventory Management.
  * *Core Classes*: `VendingMachine`, `State` (Interface), `Coin`, `Item`, `ItemShelf`, `Inventory`.
  * 📺 **YouTube**: [Riddhi Dutta - Design a Vending Machine | State Design Pattern in Java](https://www.youtube.com/watch?v=8CcB3xAt9p4) *(~29k+ views, 100% Free)*
  * 📺 **YouTube**: [Coder Army - Vending Machine LLD using State Design Pattern](https://www.youtube.com/watch?v=bJPmvie_p4w) *(~16k+ views, 100% Free)*

* **3. ATM System**:
  * *Patterns*: **State Pattern** (`IdleState`, `CardInsertedState`, `PinAuthenticatedState`, `CashDispensingState`), **Chain of Responsibility** (Cash Dispenser: 2000 $\rightarrow$ 500 $\rightarrow$ 100 notes).
  * *Core Classes*: `ATM`, `Card`, `BankAccount`, `CardReader`, `CashDispenser`, `CashWithdrawalProcessor`.
  * 📺 **YouTube**: [Coder Army - Cash Dispenser ATM (Chain of Responsibility Pattern)](https://www.youtube.com/watch?v=LXVKB6deQMo) *(~16k+ views, 100% Free)*
  * 📺 **YouTube**: [codeWithAryan - ATM Machine System Design Explained](https://www.youtube.com/watch?v=2hr3z7VUh4Y) *(~8k+ views, 100% Free)*

---

#### 2. Games & Board Simulations (5 Problems)

* **4. Tic-Tac-Toe**:
  * *Patterns*: **Strategy Pattern** (Player Piece symbol, Board Grid $N \times N$), Deque for player turn rotation, $\mathcal{O}(1)$ or $\mathcal{O}(N)$ win condition validator.
  * *Core Classes*: `TicTacToeGame`, `Board`, `PlayingPiece` (`PieceX`, `PieceO`), `Player`.
  * 📺 **YouTube**: [codeWithAryan - Complete Tic-Tac-Toe System Design & LLD](https://www.youtube.com/watch?v=0-TIqvK6sh8) *(~40k+ views, 100% Free)*
  * 📺 **YouTube**: [Coder Army - Build Tic Tac Toe Game | UML + Code](https://www.youtube.com/watch?v=BGFzYjGtRP4) *(~16k+ views, 100% Free)*

* **5. Snake and Ladder**:
  * *Patterns*: Entity Modeling, Composite Jumpers (Snakes & Ladders), Strategy Pattern (Dice rolling strategy), Player Turn Queue.
  * *Core Classes*: `Game`, `Board`, `Cell`, `Jumper` (`Snake`, `Ladder`), `Dice`, `Player`.
  * 📺 **YouTube**: [The Tech Granth - Snake and Ladder Low Level System Design](https://www.youtube.com/watch?v=zRz1GPSH50I) *(~120k+ views, 100% Free)*
  * 📺 **YouTube**: [Coder Army - Build Snake and Ladder Game | UML + Code](https://www.youtube.com/watch?v=1NJB54UB8nE) *(~11k+ views, 100% Free)*

* **6. Chess Game**:
  * *Patterns*: **Polymorphism & Strategy** (`Piece` base $\rightarrow$ King, Queen, Rook, Knight, Bishop, Pawn), Move Validation Engine, Board State Tracker, Check/Checkmate detector.
  * *Core Classes*: `ChessBoard`, `Cell`, `Piece`, `Move`, `Player`, `GameStatus`, `MoveValidator`.
  * 📺 **YouTube**: [Concept && Coding - Design CHESS GAME LLD Mock Interview](https://www.youtube.com/watch?v=kk6QkWxz5jM) *(~70k+ views, 100% Free)*
  * 📺 **YouTube**: [Coder Army - Build Chess Game | UML + Code](https://www.youtube.com/watch?v=eULHvaMZUks) *(~13k+ views, 100% Free)*

* **7. Battleship Game**:
  * *Patterns*: Matrix Grid Representation, Fleet Placement Strategy, Coordinate Targeting, State Tracking (`HIT`, `MISS`, `SUNK`).
  * *Core Classes*: `BattleshipGame`, `Grid`, `Ship` (`Carrier`, `Destroyer`, `Submarine`), `Coordinate`, `Player`.
  * 📺 **YouTube**: [Udit Agarwal - Battleship Game Low Level Design | Machine Coding](https://www.youtube.com/watch?v=yGXzJrBr-3s) *(~15k+ views, 100% Free)*

* **8. Minesweeper / 2048 / Tetris Game**:
  * *Patterns*: Recursive BFS/DFS Reveal Engine, Board Matrix State, Command Pattern (Undo/Redo moves), Win/Loss evaluation rules.
  * *Core Classes*: `MinesweeperGame`, `Board`, `Cell`, `CellState` (`COVERED`, `UNCOVERED`, `FLAGGED`), `GameScoreTracker`.
  * 📺 **YouTube**: [javidx9 - Code-It-Yourself! Tetris Programming from Scratch](https://www.youtube.com/watch?v=8OK8_tHeCIA) *(~1.5M+ views, 100% Free game design)*
  * 📺 **YouTube**: [Subhahu Jain - Design Minesweeper Game Machine Coding](https://www.youtube.com/watch?v=1DsZYh4dtHs) *(~1.8k views, 100% Free)*

---

#### 3. Booking & Resource Allocation Systems (4 Problems)

* **9. Parking Lot System**:
  * *Patterns*: **Factory Pattern** (Vehicle & Spot creation), **Strategy Pattern** (Spot Allocation: Nearest entrance, lowest floor; Pricing Strategy: Hourly, flat), Gate Concurrency.
  * *Core Classes*: `ParkingLot`, `ParkingFloor`, `ParkingSpot`, `Vehicle`, `ParkingTicket`, `ParkingStrategy`, `PaymentProcessor`.
  * 📺 **YouTube**: [codeWithAryan - Parking Lot Design | System Design + LLD](https://www.youtube.com/watch?v=NU16qSPUmus) *(~57k+ views, 100% Free)*

* **10. Movie Ticket Booking (BookMyShow / Cinema)**:
  * *Patterns*: Concurrency & Distributed Locking (Seat lock with TTL to prevent double-booking), **Strategy Pattern** (Dynamic pricing), **Observer Pattern** (Seat status updates).
  * *Core Classes*: `Cinema`, `Screen`, `Show`, `Seat`, `Booking`, `Payment`, `SeatLockManager`.
  * 📺 **YouTube**: [codeWithAryan - Design Movie Ticket Booking System](https://www.youtube.com/watch?v=dX5iHM2jlZw) *(~24k+ views, 100% Free)*

* **11. Hotel Room Reservation System**:
  * *Patterns*: Date-Range Availability Indexing, Room Type Hierarchy (`Standard`, `Deluxe`, `Suite`), Search Filter Specifications, Cancellation Policy Engine.
  * *Core Classes*: `Hotel`, `Room`, `RoomType`, `Reservation`, `Guest`, `SearchCriteria`, `BookingService`.
  * 📺 **YouTube**: [Exponent - Design a Hotel Booking Service Mock Interview](https://www.youtube.com/watch?v=kO0EQNfE2x4) *(~70k+ views, 100% Free)*
  * 📺 **YouTube**: [InterviewWithBunny - Hotel Booking Low Level System Design](https://www.youtube.com/watch?v=6zZALeDMFew) *(~15k+ views, 100% Free)*

* **12. Car Rental System (Zoomcar / Hertz)**:
  * *Patterns*: Inventory Lifecycle, Reservation Timeline Conflict Resolver, **Decorator Pattern** (Add-ons: GPS, Insurance, Child Seat), Pricing Strategy.
  * *Core Classes*: `CarRentalSystem`, `Store`, `Vehicle`, `VehicleReservation`, `AddonDecorator`, `Bill`.
  * 📺 **YouTube**: [InterviewWithBunny - Car Rental Low Level Design](https://www.youtube.com/watch?v=AXa6jCfziRY) *(~26k+ views, 100% Free)*
  * 📺 **YouTube**: [codeWithAryan - Car Rental System LLD with UML & Classes](https://www.youtube.com/watch?v=uj6fMmjRkUk) *(~9k+ views, 100% Free)*

---

#### 4. Delivery, Logistics & Ride-Hailing (4 Problems)

* **13. Cab Booking / Ride-Sharing (Uber / Lyft / Ola)**:
  * *Patterns*: **Strategy Pattern** (Driver Matching: Nearest driver, highest rating; Pricing: Surge, Night charges), Geolocation Tracking, State Transitions (`REQUESTED` $\rightarrow$ `ACCEPTED` $\rightarrow$ `IN_TRIP` $\rightarrow$ `COMPLETED`).
  * *Core Classes*: `Rider`, `Driver`, `Trip`, `Location`, `MatchingStrategy`, `PricingStrategy`, `TripManager`.
  * 📺 **YouTube**: [Keerti Purswani - Uber/Ola Low Level System Design with CODE](https://www.youtube.com/watch?v=a-F45Jov0Ck) *(~118k+ views, 100% Free)*
  * 📺 **YouTube**: [codeKarle - Airbnb & Booking.com System Design (Cab Booking/Uber equivalent LLD reference)](https://www.youtube.com/watch?v=YyOXt2MEkv4) *(~225k+ views, 100% Free)*

* **14. Food Delivery System (Swiggy / Zomato / DoorDash)**:
  * *Patterns*: Menu Customization (**Decorator Pattern**), Cart Calculation Engine, Delivery Partner Assignment Strategy, Order State Machine.
  * *Core Classes*: `Customer`, `Restaurant`, `MenuItem`, `Cart`, `Order`, `DeliveryPartner`, `OrderManager`.
  * 📺 **YouTube**: [Coder Army - Build Zomato Food Delivery App | System Design](https://www.youtube.com/watch?v=2SAUqTn3TrU) *(~89k+ views, 100% Free)*
  * 📺 **YouTube**: [Gaurav Sen & Keerti Purswani - Food Delivery Low Level Design](https://www.youtube.com/watch?v=nHh3DnjnPig) *(~72k+ views, 100% Free)*

* **15. E-Commerce Shopping Cart & Checkout (Amazon / Flipkart)**:
  * *Patterns*: **Strategy Pattern** (Discounts, Coupons, Tax calculation), Inventory Locking, Order Lifecycle, Payment Integration.
  * *Core Classes*: `User`, `Product`, `Inventory`, `Cart`, `CartItem`, `Order`, `CouponStrategy`, `PaymentService`.
  * 📺 **YouTube**: [Coder Army - Build Discount Coupon Engine | System Design](https://www.youtube.com/watch?v=jbVevoGN_pM) *(~14k+ views, 100% Free)*

* **16. Courier & Package Tracking System**:
  * *Patterns*: Route Checkpoint Logging, **Observer Pattern** (Status notifications to sender/receiver), State Pattern (`BOOKED` $\rightarrow$ `IN_TRANSIT` $\rightarrow$ `OUT_FOR_DELIVERY` $\rightarrow$ `DELIVERED`).
  * *Core Classes*: `Package`, `Hub`, `Route`, `Shipment`, `TrackingEvent`, `CourierService`.
  * 📺 **YouTube**: [Gaurav Sen & Keerti Purswani - Courier/Delivery Low Level Design](https://www.youtube.com/watch?v=nHh3DnjnPig) *(~72k+ views, 100% Free)*

---

#### 5. Infrastructure & System Utilities (6 Problems)

* **17. In-Memory Cache with Eviction (LRU / LFU / TTL)**:
  * *Patterns*: Doubly Linked List + HashMap (LRU in $\mathcal{O}(1)$), Frequency Map + Min-Heap (LFU), Thread-safe access with `ReentrantReadWriteLock`.
  * *Core Classes*: `Cache`, `EvictionPolicy` (`LRUEvictionPolicy`, `LFUEvictionPolicy`), `DoublyLinkedList`, `Node`, `Storage`.
  * 📺 **YouTube**: [NeetCode - LRU Cache Design Explained (O(1) Get & Put)](https://www.youtube.com/watch?v=7ABFKPK2hD4) *(~529k+ views, 100% Free)*
  * 📺 **YouTube**: [codeWithAryan - Low Level Design of Cache (Write/Eviction Policies)](https://www.youtube.com/watch?v=8qcxn7eJdw4) *(~36k+ views, 100% Free)*

* **18. Rate Limiter**:
  * *Patterns*: Algorithms (Token Bucket, Leaky Bucket, Sliding Window Counter), **Decorator / Middleware Pattern**, Concurrency locks & atomics.
  * *Core Classes*: `RateLimiter`, `RateLimitStrategy`, `TokenBucket`, `SlidingWindow`, `UserRequestInfo`.
  * 🎬 **LLD video**: *planned* (own walkthrough). Until then: [OOP problem 3](OOP/problems/03_rate_limiter.md) (sliding-window log with an injected clock, solutions in `OOP/*/examples/03_rate_limiter/`) and [classic concurrency patterns](concurrency/05-classic-concurrency-patterns/README.md) (thread-safe designs).
  * 📘 **Algorithms & distributed background** (Token Bucket, Leaky Bucket, sliding window, distributed race conditions): see problem 28 in the [HLD README](../high-level-design/README.md), which carries the Tech Dummies video.

* **19. Pub-Sub / Message Broker (Kafka-lite / Event Bus)**:
  * *Patterns*: **Observer Pattern**, Topic Partitioning, Consumer Groups, Offset Tracking, Concurrent Worker Thread Pool.
  * *Core Classes*: `Topic`, `Partition`, `Message`, `Publisher`, `Subscriber`, `ConsumerGroup`, `Broker`.
  * 📺 **YouTube**: [codeWithAryan - Design Pub-Sub Model like Kafka | LLD + Concurrency](https://www.youtube.com/watch?v=_7Ft2GzR2tY) *(~12k+ views, 100% Free)*

* **20. Logging Framework (Log4j-lite)**:
  * *Patterns*: **Chain of Responsibility** (Debug $\rightarrow$ Info $\rightarrow$ Warn $\rightarrow$ Error), **Strategy Pattern** (ConsoleAppender, FileAppender, DBAppender), **Singleton Pattern**.
  * *Core Classes*: `Logger`, `LogManager`, `AbstractLogProcessor`, `LogSink` / `Appender`, `LogMessage`.
  * 📺 **YouTube**: [Concept && Coding - Design Logging System (Chain of Responsibility)](https://www.youtube.com/watch?v=gvIn5QBdGDk) *(~129k+ views, 100% Free)*
  * 📺 **YouTube**: [codeWithAryan - Logging System Design](https://www.youtube.com/watch?v=ZkCOa00WPMk) *(~10k+ views, 100% Free)*

* **21. Task Scheduler / Cron Job Execution Engine (Quartz-lite)**:
  * *Patterns*: PriorityQueue / Min-Heap for task execution times, Worker Thread Pool, Recurring cron interval parser, Task cancellation.
  * *Core Classes*: `TaskScheduler`, `Task`, `ScheduledTask`, `ExecutionThreadPool`, `CronExpressionParser`.
  * 📺 **YouTube**: [Defog Tech - Java ExecutorService Introduction](https://www.youtube.com/watch?v=6Oo-9Can3H8) *(~471k+ views, 100% Free concurrency resource)*

* **22. In-Memory File System (Linux / Unix-lite)**:
  * *Patterns*: **Composite Pattern** (`FileSystemNode` $\rightarrow$ `File`, `Directory`), Path Parsing (`/a/b/c`), Directory Hierarchy Traversal.
  * *Core Classes*: `FileSystemNode`, `File`, `Directory`, `FileSystemService`, `PathParser`.
  * 📺 **YouTube**: [Coder Army - Composite Design Pattern | Build File System](https://www.youtube.com/watch?v=xaaiMGmyDJk) *(~22k+ views, 100% Free)*
  * 📺 **YouTube**: [codeWithAryan - File System LLD with Classes & UML](https://www.youtube.com/watch?v=yTgXFgL1BK0) *(~10k+ views, 100% Free)*

---

#### 6. Finance, Payments & Trading (4 Problems)

* **23. Splitwise (Expense Sharing App)**:
  * *Patterns*: **Strategy Pattern** (EqualSplit, ExactSplit, PercentageSplit), User Balance Sheet, Graph-based Debt Simplification Algorithm (Min-Cash-Flow).
  * *Core Classes*: `User`, `Expense`, `Split` (`EqualSplit`, `ExactSplit`, `PercentageSplit`), `ExpenseManager`, `BalanceSheet`.
  * 📺 **YouTube**: [Coder Army - Build Splitwise Clone | Expense Splitting App](https://www.youtube.com/watch?v=cWtBZUAQpcc) *(~18k+ views, 100% Free)*
  * 📺 **YouTube**: [Concept && Coding - Splitwise Debt Simplification Algorithm](https://www.youtube.com/watch?v=6UeDb7ORVPI) *(~70k+ views, 100% Free)*

* **24. Payment Gateway Aggregator (Stripe / Razorpay-lite)**:
  * *Patterns*: **Adapter Pattern** (Adapting banking APIs like HDFC, ICICI, PayPal to a unified interface), **Strategy Pattern** (Dynamic routing by success rate), **Factory Pattern**.
  * *Core Classes*: `PaymentService`, `BankAdapter` (`HdfcAdapter`, `PaypalAdapter`), `RoutingStrategy`, `PaymentRequest`, `Transaction`.
  * 📺 **YouTube**: [Coder Army - Build Payment Gateway System | System Design](https://www.youtube.com/watch?v=36FDqIRBGRg) *(~43k+ views, 100% Free)*

* **25. Digital Wallet System (Paytm / PayPal-lite)**:
  * *Patterns*: Double-Entry Bookkeeping Ledger, Thread-Safe Atomic Balance Transfer, Transaction Lifecycle State Machine (`PENDING` $\rightarrow$ `SUCCESS` $\rightarrow$ `FAILED`).
  * *Core Classes*: `Wallet`, `Account`, `Ledger`, `Transaction`, `WalletService`, `TransferManager`.
  * 📺 **YouTube**: [System Design Fight Club - Google Interview: Digital Wallet Design](https://www.youtube.com/watch?v=4ijjIUeq6hE) *(~33k+ views, 100% Free)*

* **26. Stock Brokerage / Trading Exchange (Zerodha-lite)**:
  * *Patterns*: Order Book Matching Engine (Limit Order vs Market Order), Price-Time Priority Matching Algorithm, User Portfolio Manager.
  * *Core Classes*: `Stock`, `OrderBook`, `Order` (`BuyOrder`, `SellOrder`), `OrderType`, `Portfolio`, `MatchingEngine`.
  * 📺 **YouTube**: [Gaurav Sen & Keerti Purswani - Zerodha Stock Broker System Design](https://www.youtube.com/watch?v=DH2-vDPFiE4) *(~69k+ views, 100% Free)*
  * 📺 **YouTube**: [Keerti Purswani - Machine Coding: Zerodha like Stock Broker App](https://www.youtube.com/watch?v=OVkxdFJLgwE) *(~41k+ views, 100% Free)*

---

#### 7. Communication, Scheduling & Productivity (4 Problems)

* **27. Notification Service (Multi-Channel Engine)**:
  * *Patterns*: **Strategy Pattern** (Channel dispatch: Email, SMS, Push), **Observer Pattern** (Status hooks), Template Parsing Engine, Priority Queue.
  * *Core Classes*: `NotificationService`, `NotificationChannel` (`EmailChannel`, `SmsChannel`, `PushChannel`), `NotificationPayload`, `TemplateManager`.
  * 📺 **YouTube**: [Coder Army - Build Your Own Notification Engine | System Design](https://www.youtube.com/watch?v=t-4r2AsJz_Q) *(~43k+ views, 100% Free)*

* **28. Meeting Scheduler (Google Calendar-lite)**:
  * *Patterns*: Interval Conflict Detection (TreeMap / Range Search), Room Capacity Matching Strategy, Invite Status Tracking (`ACCEPTED`, `DECLINED`, `TENTATIVE`).
  * *Core Classes*: `MeetingScheduler`, `Meeting`, `Calendar`, `MeetingRoom`, `User`, `Interval`.
  * 📺 **YouTube**: [Concept && Coding - Design Meeting Scheduler LLD Mock Interview](https://www.youtube.com/watch?v=MRx40JVmmF4) *(~117k+ views, 100% Free)*

* **29. Cricbuzz / ESPN Live Scoreboard System**:
  * *Patterns*: Ball-by-Ball Match Event Generator, Match State Machine, **Observer Pattern** for Live Score Broadcasting, Player Stats Aggregator.
  * *Core Classes*: `Match`, `Innings`, `Over`, `Ball`, `Player`, `Scorecard`, `ScoreBroadcastObserver`.
  * 📺 **YouTube**: [Tech Dummies - Sports Score Update System Design | Cricbuzz](https://www.youtube.com/watch?v=exSwQtMxGd4) *(~85k+ views, 100% Free)*

* **30. URL Shortener (TinyURL LLD & Machine Coding)**:
  * *Patterns*: Base62 Hash Encoding/Decoding, In-Memory Storage Repository, Custom Alias Conflict Resolver, Click Analytics Collector.
  * *Core Classes*: `UrlShortenerService`, `UrlMapping`, `Base62Encoder`, `UrlRepository`, `AnalyticsTracker`.
  * 📺 **YouTube**: [Tech Dummies - URL Shortener / TinyURL System Design](https://www.youtube.com/watch?v=JQDHz72OA3c) *(~520k+ views, 100% Free)*

---

## 5. Master Curated Resource Directory

### Top YouTube Channels & Playlists

| Channel / Creator | Playlist & Link | Focus & Highlights |
| :--- | :--- | :--- |
| **Concept && Coding (Shrayansh Jain)** | [Complete LLD Playlist](https://www.youtube.com/playlist?list=PL6W8uoQQ2c61X_9e6Net0WdYZidm7zooW) | SOLID, GoF Patterns with live Java code, 25+ real-world LLD problems |
| **Christopher Okhravi** | [Design Patterns in OOP](https://www.youtube.com/playlist?list=PLrhzvIcii6GNjpARdnO4ueTUAVR9eMBpc) | Deep conceptual intuition for every GoF pattern based on *Head First Design Patterns* |
| **SudoCODE (Keerti Purswani)** | [Low Level Design Series](https://www.youtube.com/playlist?list=PLinedj3B30sDAw3yPrbZ1fB_r0h3Bw_T4) | Interview preparation, SOLID principles, and clean machine coding |
| **Defog Tech** | [Java Concurrency & Multithreading](https://www.youtube.com/playlist?list=PLinedj3B30sDEU_g_VaaERb6mPq_T_B9z) | Thread safety, Locks, Atomic types, Concurrent data structures |
| **Derek Banas** | [Java Design Patterns Series](https://www.youtube.com/playlist?list=PLF206E906175C7E07) | Rapid visual code walkthroughs for all 23 GoF patterns |
| **Gaurav Sen (GKCS)** | [System Design Basics & LLD](https://www.youtube.com/@gkcs) | High-level to low-level bridge, database choices, and system trade-offs |

### Authoritative Textbooks
1. **Head First Design Patterns** (2nd Edition) by Eric Freeman & Elisabeth Robson — *Best starting point for intuitive visual learning*.
2. **Clean Code** & **Clean Architecture** by Robert C. Martin — *Essential for code hygiene, naming, and modularity*.
3. **Design Patterns: Elements of Reusable Object-Oriented Software** by Gang of Four (GoF) — *The definitive reference*.
4. **Java Concurrency in Practice** by Brian Goetz — *Gold standard for thread safety and concurrent design*.

### Top GitHub Repositories & Portals
* 🌟 [ashishps1/awesome-low-level-design](https://github.com/ashishps1/awesome-low-level-design) (26k+ stars): Curated solutions, class diagrams, and design pattern implementations.
* 🌟 [prasadgujar/low-level-design-primer](https://github.com/prasadgujar/low-level-design-primer) (8k+ stars): Step-by-step problem walkthroughs for SDE-1 and SDE-2 interviews.
* 🌐 [Refactoring.Guru](https://refactoring.guru/design-patterns): Interactive diagrams, multi-language code snippets, and anti-pattern refactoring.

---

## 6. 12-Week Structured Study Schedule & Milestone Tracker

```mermaid
gantt
    title 12-Week LLD & System Design Study Roadmap
    dateFormat  X
    axisFormat Week %s
    section Foundations
    OOP & SOLID Principles           :active, 1, 2
    section Patterns & Modeling
    Creational & Structural Patterns : 3, 4
    Behavioral Patterns & UML        : 5, 6
    section Deep Dive
    Concurrency & Thread-Safety      : 7, 7
    section Problem Solving
    Classic Domain Problems (Tier 1-2): 8, 10
    section Interview Prep
    Advanced Systems & Mock Drills   : 11, 12
```

### Action Checklist
- [ ] **Week 1-2**: Complete OOP pillars, Association vs Composition, and all 5 SOLID principles with code refactoring exercises.
- [ ] **Week 3-4**: Implement Factory, Builder, Singleton, Strategy, Decorator, and Adapter patterns from scratch.
- [ ] **Week 5-6**: Implement Observer, State, Command, Chain of Responsibility, and practice drawing UML Class & Sequence diagrams.
- [ ] **Week 7**: Build a thread-safe LRU Cache and Producer-Consumer queue using `ReentrantReadWriteLock` and `Condition`.
- [ ] **Week 8-10**: Complete complete machine coding implementations for:
  - [ ] Tic-Tac-Toe
  - [ ] Parking Lot
  - [ ] Vending Machine
  - [ ] Movie Ticket Booking (BookMyShow)
  - [ ] Elevator System
- [ ] **Week 11-12**: Complete advanced implementations and 60-min timed mock drills:
  - [ ] Splitwise
  - [ ] Rate Limiter
  - [ ] Pub-Sub Message Queue
  - [ ] Cab Booking (Uber)
