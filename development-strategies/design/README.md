# Comprehensive Design Axis Coursework (DDD, Design for Testability)

🔙 [Back to Development Strategies hub](../README.md)

> Family 4 — the **design axis**: it answers *"what should the code look like?"* (structure, boundaries, dependencies), running perpendicular to the process families that answer *"how should we work while writing it?"* (test-first, workflow, verification).
>
> **What lives here (unique to this track):** Domain-Driven Design — strategic and tactical — and Design for Testability.
> **What does NOT live here:** SOLID, GoF patterns, Clean Architecture, and concurrency design already have full coursework in the sibling repo — [system-design/low-level-design/README.md](../../system-design/low-level-design/README.md). Phase 1 below is a pure bridge to it, so nothing gets duplicated.

---

## 📑 Table of Contents

1. [Deconstruction & Self-Inquiry (First Principles)](#1-deconstruction--self-inquiry-first-principles)
2. [Pedagogical Learning Progression](#2-pedagogical-learning-progression)
3. [Coursework Modules](#3-coursework-modules)
   - [Phase 0: The Design Axis](#phase-0-the-design-axis)
   - [Phase 1: Bridge — SOLID, Clean Architecture & Patterns](#phase-1-bridge--solid-clean-architecture--patterns)
   - [Phase 2: DDD — Strategic Design](#phase-2-ddd--strategic-design)
   - [Phase 3: DDD — Tactical Design](#phase-3-ddd--tactical-design)
   - [Phase 4: Design for Testability](#phase-4-design-for-testability)
4. [Practice Taxonomy](#4-practice-taxonomy)
5. [Master Curated Resource Directory](#5-master-curated-resource-directory)
   - [Top YouTube Channels & Playlists](#top-youtube-channels--playlists)
   - [Authoritative Textbooks](#authoritative-textbooks)
   - [Top GitHub Repositories & Portals](#top-github-repositories--portals)
6. [Study Schedule & Milestone Tracker](#6-study-schedule--milestone-tracker)

---

## 1. Deconstruction & Self-Inquiry (First Principles)

```mermaid
flowchart TD
    DA["<b>Design Axis (Family 4)</b><br/>What the code looks like — perpendicular to process"]

    DA --> DDS["<b>1. DDD — Strategic</b><br/>• Ubiquitous Language & Bounded Contexts<br/>• Context Mapping Patterns<br/>• Core / Supporting / Generic Subdomains<br/>• Event Storming"]
    DA --> DDT["<b>2. DDD — Tactical</b><br/>• Entities vs Value Objects<br/>• Aggregates & Aggregate Roots<br/>• Repositories, Domain Services, Domain Events"]
    DA --> TST["<b>3. Design for Testability</b><br/>• Dependency Injection & Seams<br/>• GOOS — growing systems guided by tests<br/>• Testability as a first-class constraint"]
    DA -.-> BR["<b>Already covered in system-design/</b><br/>SOLID • GoF Patterns • Clean Architecture • Concurrency<br/>👉 <b><a href='../../system-design/low-level-design/README.md'>Open LLD Coursework</a></b>"]
```

### Q1: What is the "design axis", and how does it differ from the other three families?
* The **process axis** (Families 1–3) is about *how we work*: TDD/BDD/ATDD define behavior before implementation, workflow strategies organize the work, verification strategies measure test quality. The **design axis** is about *what the code looks like*: module boundaries, dependency direction, object modeling, and the seams that make testing cheap.
* They are **perpendicular**: you can TDD a badly coupled monolith (the process is fine, the design is hostile) or hand-write an elegant hexagonal design with no tests.

### Q2: Why does a test-first process *demand* a testable design?
* Red-green-refactor is only sustainable when the unit under test can be **isolated** — no real DB, no real network, no real clock. That requires **seams** (injected dependencies, ports, interfaces), which are a *design* property, not a process one.
* Test-first therefore acts as a **design forcing function**: if a test is painful to write, that's a design smell (too many collaborators, hidden dependencies, logic fused to infrastructure).

### Q3: What belongs here vs in system-design?
* SOLID, GoF patterns, Clean Architecture, and concurrency design are **taught in full** in [system-design/low-level-design/README.md](../../system-design/low-level-design/README.md) — treat that repo as the foundational vocabulary.
* What only this track teaches: **DDD** (strategic + tactical) and **Design for Testability** — the design concerns interviewers probe with *"how would you test this?"* and *"where do your bounded contexts split?"*

---

## 2. Pedagogical Learning Progression

```mermaid
flowchart TD
    P0["<b>Phase 0</b><br/>The Design Axis"] --> P1["<b>Phase 1</b><br/>Bridge: SOLID, Clean Arch & Patterns<br/>(complete in system-design/)"]
    P1 --> P2["<b>Phase 2</b><br/>DDD — Strategic Design"]
    P2 --> P3["<b>Phase 3</b><br/>DDD — Tactical Design"]
    P3 --> P4["<b>Phase 4</b><br/>Design for Testability"]
```

---

## 3. Coursework Modules

---

### Phase 0: The Design Axis
> **Objective**: Internalize the design-vs-process distinction and the fundamental design currency — coupling and cohesion — before studying any named architecture.

#### Core Topics to Master
- **Design vs Process**: process = *how we work* (TDD, Agile, CI/CD); design = *what the code looks like* (structure, boundaries, dependency direction). Perpendicular axes of the same project, each constraining the other.
- **Coupling & Cohesion**: aim for high cohesion (things that change together live together) and low coupling (modules depend on stable abstractions, not concrete details). Coupling is the enemy of change and testability; cohesion is its antidote.
- **Why Test-First Demands Testable Design**: a failing test must be able to run in isolation and in milliseconds — that forces seams, small units, and injected dependencies *before* the architecture hardens around them.
- **YAGNI / KISS / DRY as Design Heuristics**: YAGNI (no speculative generality), KISS (simplest structure that satisfies the behavior), DRY (single source of truth — but applied to *knowledge*, not to incidental duplication).

#### Primary Study Resources
* 📺 **YouTube**: *(YouTube links to be added once the YouTube MCP server is connected)*
* 📖 **Reading**: *Clean Code: A Handbook of Agile Software Craftsmanship* by Robert C. Martin (function and class organization chapters); *Refactoring* by Martin Fowler.

---

### Phase 1: Bridge — SOLID, Clean Architecture & Patterns
> **Objective**: Route the foundational design vocabulary to its home coursework — this is a checkpoint, not a teaching module.

#### Core Topics to Master
- **The one-line recap**: **S**ingle Responsibility — one reason to change. **O**pen/Closed — open for extension, closed for modification. **L**iskov Substitution — subtypes substitutable for base types. **I**nterface Segregation — no client depends on methods it doesn't use. **D**ependency Inversion — depend on abstractions, not concretions.
- **Where each topic is taught in full**: SOLID & Clean Code → system-design LLD **Phase 1**; GoF Design Patterns → LLD **Phase 3**; Concurrency & Thread Safety → LLD **Phase 4**; Clean Architecture, the Dependency Rule, Hexagonal/Onion → LLD **Phase 5**.
- **The rule of this track**: if a topic has coursework in system-design, learn it there — this directory only holds what that repo does not.

#### Primary Study Resources
* 📺 **YouTube**: *(YouTube links to be added once the YouTube MCP server is connected)*
* 📖 **Reading**: [system-design/low-level-design/README.md](../../system-design/low-level-design/README.md) (Phases 1, 3, 4, 5); *Clean Architecture* by Robert C. Martin (Part III, the dependency rule).

---

### Phase 2: DDD — Strategic Design
> **Objective**: Find where the domain actually splits into models, give each a shared language, and map the relationships between them.

#### Core Topics to Master
- **Ubiquitous Language**: a single vocabulary shared by domain experts and developers, used in conversation, docs, and code — no translation layer between business terms and implementation terms.
- **Bounded Contexts**: a model has an explicit boundary; the same word (e.g., "Customer", "Order") can mean different things in different contexts, and that's fine — each context owns its own model and language.
- **Context Mapping Patterns**: Partnership, Shared Kernel, Customer-Supplier, Conformist, **Anticorruption Layer** (protect your model from a foreign one), Open-Host Service, Published Language. Pick the pattern by the power relationship and integration cost between teams.
- **Subdomains**: **Core** (competitive advantage — build in-house, invest here), **Supporting** (needed but not differentiating — customize), **Generic** (e.g., auth, payments — buy off the shelf).
- **Event Storming**: a facilitated workshop that walks a business timeline (trigger → command → domain event → policy) with sticky notes to discover domain events, aggregates, and bounded-context boundaries collaboratively.

#### Primary Study Resources
* 📺 **YouTube**: *(YouTube links to be added once the YouTube MCP server is connected)*
* 📖 **Reading**: *Domain-Driven Design: Tackling Complexity in the Heart of Software* by Eric Evans (Parts I–III); *Implementing Domain-Driven Design* by Vaughn Vernon (Chapters 1–3).

---

### Phase 3: DDD — Tactical Design
> **Objective**: Translate strategic boundaries into concrete building blocks — entities, value objects, aggregates, repositories, services, and events — that preserve invariants.

#### Core Topics to Master
- **Entities vs Value Objects**: an **entity** has identity and a lifecycle (two `Order`s with the same fields are different orders); a **value object** is immutable, defined entirely by its attributes, and interchangeable (`Money(5, USD)` equals `Money(5, USD)`).
- **Aggregates & Aggregate Roots**: an **aggregate** is a cluster of objects treated as one unit; the **root** is the only member reachable from outside and the sole enforcer of the cluster's invariants — all mutations enter through it, keeping consistency boundaries explicit.
- **Repositories**: a collection-like interface for retrieving *aggregates* (never entities directly) from persistence; the domain defines the interface, infrastructure implements it.
- **Domain Services**: stateless operations that don't fit naturally on an entity or value object (e.g., "transfer money between two accounts" spans multiple aggregates).
- **Domain Events**: immutable records of something that *happened* in the domain (past tense); used to decouple aggregates within a context and to integrate across contexts, enabling eventual consistency.

#### Primary Study Resources
* 📺 **YouTube**: *(YouTube links to be added once the YouTube MCP server is connected)*
* 📖 **Reading**: *Implementing Domain-Driven Design* by Vaughn Vernon (Chapters 5–8: entities, value objects, aggregates, repositories); *Domain-Driven Design* by Eric Evans (Part IV).

---

### Phase 4: Design for Testability
> **Objective**: Make testability a first-class design constraint — and use test feedback to reshape the design, not fight it.

#### Core Topics to Master
- **Dependency Injection & Seams**: a **seam** is a place where you can substitute behavior without changing the production code (an interface, an injected collaborator, a port). DI is the mechanism; seams are the goal.
- **Ports & Adapters Enable Tests**: test the domain with in-memory fakes behind ports; test adapters in isolation against the real technology; never start a database to test a use case.
- **GOOS — Growing Object-Oriented Software, Guided by Tests**: outside-in TDD — write a failing acceptance test, watch it drive the design of collaborating objects, and **mock roles, not objects** (mock the *interface* the collaborator plays, not concrete classes).
- **Using Test Feedback to Reshape Design**: painful tests are design signals — too many constructor arguments (fat interfaces), hidden dependencies (`new` inside methods), logic fused with I/O, and slow tests all point to structural changes, not more mocking.

#### Primary Study Resources
* 📺 **YouTube**: *(YouTube links to be added once the YouTube MCP server is connected)*
* 📖 **Reading**: *Growing Object-Oriented Software, Guided by Tests* by Steve Freeman & Nat Pryce; *Test-Driven Development: By Example* by Kent Beck (pair it with the test-first family coursework).

---

## 4. Practice Taxonomy

1. **Tier 1 — Bounded-Context Mapping (Strategic DDD)**: Take a sample business (e.g., an e-commerce marketplace with orders, inventory, payments, and logistics teams). Draw the bounded contexts, name the ubiquitous language of each, classify each subdomain as core/supporting/generic, and choose a context-mapping pattern for each integration — justify each choice out loud.
2. **Tier 2 — Aggregate Design (Tactical DDD)**: For one bounded context, extract all candidate entities, value objects, and aggregates from a written scenario; identify each aggregate root, state its invariants, and decide which operations belong on entities vs. domain services vs. domain events.
3. **Tier 3 — Design-for-Testability Review**: Given a sample codebase, produce a written review: identify hidden dependencies, missing seams, and logic fused with I/O; propose a minimal refactor that makes each unit testable in isolation; then TDD one of the refactored units red-green-refactor.
4. **Note**: SOLID, pattern, and hexagonal-refactor drills already live in system-design LLD's problem taxonomy — do those there; this track's drills focus only on what this track teaches.

---

## 5. Master Curated Resource Directory

### Top YouTube Channels & Playlists
*(to be added once the YouTube MCP server is connected)*

### Authoritative Textbooks
- *Domain-Driven Design: Tackling Complexity in the Heart of Software* — Eric Evans (the Blue Book; strategic + tactical DDD).
- *Implementing Domain-Driven Design* — Vaughn Vernon (the Red Book; practical, aggregate-first implementation).
- *Growing Object-Oriented Software, Guided by Tests* — Steve Freeman & Nat Pryce (GOOS; outside-in TDD as a design discipline).
- 📖 **Cross-reference**: SOLID, GoF patterns, and Clean Architecture textbooks (e.g., *Clean Architecture* by Robert C. Martin) are listed in [system-design/low-level-design/README.md](../../system-design/low-level-design/README.md) — read them alongside Phase 1.

### Top GitHub Repositories & Portals
- [ddd-crew](https://github.com/ddd-crew) — the DDD community's canonical organization of open-source DDD tools and templates.
- [ddd-crew/bounded-context-canvas](https://github.com/ddd-crew/bounded-context-canvas) — one-page canvas template for capturing a bounded context (name, responsibilities, ubiquitous language, relationships).
- [ddd-crew/eventstorming](https://github.com/ddd-crew/eventstorming) — printable event-storming glossary and workshop templates (commands, events, actors, policies).

---

## 6. Study Schedule & Milestone Tracker

| Week | Phase | Milestone | Self-Check |
| :--- | :--- | :--- | :--- |
| 1 | Phase 0 + 1 (Axis + Bridge) | Write a 1-page essay: "design vs process, and why test-first forces testable design"; fast-pass system-design LLD Phases 1 & 5 | Can I name all five SOLID letters, the dependency rule, and where each topic's full coursework lives? |
| 2 | Phase 2: DDD — Strategic | Produce a bounded-context map + context-mapping choices for the sample business (Tier 1) | Can I articulate a context map and subdomain classification in an interview in 3 minutes? |
| 3 | Phase 3: DDD — Tactical | Complete the aggregate design exercise (Tier 2) and defend every root/invariant choice | Can I distinguish entity vs value object, and state when a domain event is warranted? |
| 4 | Phase 4: Design for Testability | Run the design-for-testability review (Tier 3); refactor one real module to be fully testable | Can I answer "how would you test this?" for any design I produce, using seams, not infrastructure? |
| 5 | Consolidation + Mock Round | One full timed design round: bounded contexts → aggregates → testability answers, narrated aloud | Can I connect DDD boundaries and testability to a single design end-to-end without notes? |
