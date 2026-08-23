# Comprehensive Test-First Development Coursework (TDD, BDD, ATDD)

🔙 [Back to Development Strategies hub](../README.md)

> A structured, ground-up curriculum for software engineering interviews (SDE-1, SDE-2, SDE-3) that teaches how to write code by defining the expected behavior *before* the implementation — mastering TDD, BDD, and ATDD so you can code with confidence and narrate your process during machine-coding rounds.

---

## 📑 Table of Contents

1. [Deconstruction & Self-Inquiry (First Principles)](#1-deconstruction--self-inquiry-first-principles)
2. [Pedagogical Learning Progression](#2-pedagogical-learning-progression)
3. [Coursework Modules](#3-coursework-modules)
   - [Phase 0: Foundations of the Test-First Mindset](#phase-0-foundations-of-the-test-first-mindset)
   - [Phase 1: TDD Core Craft](#phase-1-tdd-core-craft)
   - [Phase 2: Refactoring Under the Safety Net](#phase-2-refactoring-under-the-safety-net)
   - [Phase 3: Behavior-Driven Development](#phase-3-behavior-driven-development)
   - [Phase 4: Acceptance Test-Driven Development](#phase-4-acceptance-test-driven-development)
   - [Phase 5: Test-First in the Interview](#phase-5-test-first-in-the-interview)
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
    TF["<b>Test-First / Quality-Driven</b><br/>Define the expected behavior BEFORE writing the implementation"]

    TF --> TDD["<b>1. TDD — Test-Driven Development</b><br/>• Red → Green → Refactor loop<br/>• Unit-level, developer-centric<br/>• Tools: JUnit, pytest, Go test"]
    TF --> BDD["<b>2. BDD — Behavior-Driven Development</b><br/>• Given-When-Then scenarios<br/>• Behavior-level, business-readable<br/>• Tools: Cucumber, SpecFlow, Ginkgo"]
    TF --> ATDD["<b>3. ATDD — Acceptance Test-Driven Development</b><br/>• Acceptance criteria agreed with the customer before coding<br/>• Dev + QA + Business together (Three Amigos)<br/>• Specification by example, living documentation"]
```

### Q1: What is test-first development, fundamentally?
* It is a **discipline of ordering**: you write a failing test that expresses the desired behavior *first*, watch it fail for the right reason, then write the minimum implementation that makes it pass, then clean up. The test is not a verification afterthought — it is the **specification** the code is built against.
* It inverts the natural instinct to "code first, test later," converting requirements into an executable, repeatable contract that survives refactoring.

### Q2: Why does test-first matter for interviews (and real work)?
* **Immediate feedback**: red-green-refactor gives you a 30-second safety net, so every change is verified and regressions are caught the moment they appear.
* **Design pressure**: writing the test first forces you to think about the *interface* (what the caller needs) before the implementation, naturally producing decoupled, dependency-injected, testable designs.
* **Confidence to refactor**: a green suite is what makes large-scale refactoring safe — which is exactly what interviewers probe with "now make it handle X."

### Q3: What is the mental spectrum TDD → BDD → ATDD?
* **TDD** asks *"this method should do X"* — code-level, written by the developer, for the developer.
* **BDD** asks *"when a user does Y, the system does Z"* — behavior-level, written in business-readable Given-When-Then language, bridging developers, QA, and non-technical stakeholders.
* **ATDD** asks *"we all agreed what 'done' means before we start"* — feature-level acceptance criteria agreed by dev + QA + business up front, captured as executable examples that double as living documentation.

---

## 2. Pedagogical Learning Progression

```mermaid
flowchart TD
    P0["<b>Phase 0</b><br/>Foundations of the Test-First Mindset<br/>(FIRST principles, isolation, coverage vs confidence)"] --> P1["<b>Phase 1</b><br/>TDD Core Craft<br/>(red-green-refactor, katas, test doubles)"]
    P1 --> P2["<b>Phase 2</b><br/>Refactoring Under the Safety Net<br/>(refactoring catalog, test smells)"]
    P2 --> P3["<b>Phase 3</b><br/>Behavior-Driven Development<br/>(Given-When-Then, Gherkin, Cucumber/SpecFlow)"]
    P3 --> P4["<b>Phase 4</b><br/>Acceptance Test-Driven Development<br/>(Three Amigos, spec by example, living docs)"]
    P4 --> P5["<b>Phase 5</b><br/>Test-First in the Interview<br/>(machine-coding narration, testability, concurrency)"]
```

---

## 3. Coursework Modules

---

### Phase 0: Foundations of the Test-First Mindset
> **Objective**: Internalize what makes a *good* test before writing any — the FIRST principles, isolation, and what coverage actually buys you.

#### Core Topics to Master
1. **The FIRST Principles of unit tests**: **F**ast (milliseconds, not seconds), **I**solated (no shared state or ordering dependencies), **R**epeatable (same result everywhere, every time), **S**elf-validating (boolean pass/fail, no manual inspection), **T**imely (written before or with the code, not after).
2. **Test Isolation & the Test Pyramid**: each test constructs its own fixtures (`@BeforeEach`/`setUp`), never depends on execution order or leftover state, and you can name which level you're testing — unit (one class/function) vs integration vs end-to-end.
3. **Coverage vs Confidence**: line/branch coverage is a proxy, not a guarantee — 100% coverage can still miss behavior; what builds confidence is asserting *observable behavior and edge cases* (boundaries, empty inputs, exceptions), not counting lines.

#### Primary Study Resources
* 📺 **YouTube**: *(YouTube links to be added once the YouTube MCP server is connected)*
* 📖 **Reading**: Roy Osherove, *The Art of Unit Testing* (Chapters 1–3); Martin Fowler, "Test Pyramid" essay (martinfowler.com).

---

### Phase 1: TDD Core Craft
> **Objective**: Master the red-green-refactor loop at unit level and the test doubles you'll reach for when collaborators get in the way.

#### Core Topics to Master
1. **The Three Laws of TDD** (Uncle Bob): write one failing test; write just enough production code to make it pass; repeat — you never write production code without a failing test in front of you.
2. **Red → Green → Refactor mechanics**: *Red* — test fails for the right reason (assertion, not compile error); *Green* — the simplest code that passes (fake it, triangulate, obvious implementation); *Refactor* — remove duplication while staying green. Take **baby steps** — one assertion at a time.
3. **Kata practice**: FizzBuzz, String Calculator, Bowling Game, Roman Numerals — each forces a different muscle (parameterization, state machines, lookup tables, recursion).
4. **Test doubles — stubs, mocks, fakes, spies**: a **stub** returns canned data; a **mock** verifies interactions (e.g., "send() was called once"); a **fake** is a lightweight working implementation (in-memory repository); a **spy** records calls for later assertions — prefer fakes and real collaborators, use mocks sparingly to avoid overspecifying.

#### Primary Study Resources
* 📺 **YouTube**: *(YouTube links to be added once the YouTube MCP server is connected)*
* 📖 **Reading**: Kent Beck, *Test-Driven Development: By Example* (Part I — the Money example); Steve Freeman & Nat Pryce, *Growing Object-Oriented Software, Guided by Tests* (Chapters 1–6).

---

### Phase 2: Refactoring Under the Safety Net
> **Objective**: Learn to restructure code fearlessly because the test suite catches every regression — and to keep tests from becoming the thing that blocks change.

#### Core Topics to Master
1. **Refactoring catalog basics**: **Rename** (method/variable) for clarity, **Extract Method** to isolate a behavior into its own unit, **Replace Conditional with Polymorphism** to eliminate `if/switch` sprawl — each is a small, behavior-preserving transformation, not a rewrite.
2. **The safety-net loop**: refactoring is only "safe" refactoring when it's *behavior-preserving* — run the suite after every micro-step; if green, the refactor is done; if red, revert the last step (your version control + tests are the undo mechanism).
3. **Test smells to avoid**: **overspecified tests** (asserting on mocks' every call, internal state, or private implementation) and **asserting implementation details** (pinning exact method call sequences or string formatting) — these couple tests to internals and break on any legitimate refactor.

#### Primary Study Resources
* 📺 **YouTube**: *(YouTube links to be added once the YouTube MCP server is connected)*
* 📖 **Reading**: Martin Fowler, *Refactoring: Improving the Design of Existing Code* (Chapters 1, 6–9); Gerard Meszaros, *xUnit Test Patterns* (the test-smell catalog and "Refactoring Test Code" chapter).

---

### Phase 3: Behavior-Driven Development
> **Objective**: Describe system behavior in business-readable Given-When-Then scenarios and drive development from those executable specs.

#### Core Topics to Master
1. **Given-When-Then structure**: **Given** the preconditions/context, **When** the action/trigger occurs, **Then** the observable outcomes — a scenario must read like a sentence a product person can approve.
2. **Outside-in development**: start from the failing acceptance scenario, then drive the unit-level implementation from it — the scenarios are the requirements, and the glue code (step definitions) wires them to your application.
3. **Gherkin feature files & runner tools**: `.feature` files with `Feature/Scenario/Scenario Outline/Examples` keywords, wired through **Cucumber** (Java/JS), **SpecFlow** (.NET), or **Ginkgo** (Go, with a spec-style DSL); shared step definitions keep scenarios DRY.

#### Primary Study Resources
* 📺 **YouTube**: *(YouTube links to be added once the YouTube MCP server is connected)*
* 📖 **Reading**: Matt Wynne & Aslak Hellesøy, *The Cucumber Book: Behaviour-Driven Development for Testers and Developers*; Dan North, "Introducing BDD" essay (dannorth.net).

---

### Phase 4: Acceptance Test-Driven Development
> **Objective**: Agree on acceptance criteria with the customer *before* coding, and turn examples into executable specs that stay alive as living documentation.

#### Core Topics to Master
1. **Acceptance criteria from user stories**: every story gets concrete, testable criteria ("As a… I want… so that…" + scenarios that define *done*) — if a criterion can't be tested, it isn't a criterion.
2. **Three Amigos**: developer + QA + business representative meet to align on the story — each contributes a different view (feasibility, edge cases, intent) so the acceptance tests encode a shared understanding, not one person's guess.
3. **Specification by example & living documentation**: capture requirements as a small set of concrete, representative examples (not exhaustive rules); automate them into the suite so the spec *is* the executable documentation that can never drift from the code.

#### Primary Study Resources
* 📺 **YouTube**: *(YouTube links to be added once the YouTube MCP server is connected)*
* 📖 **Reading**: Gojko Adzic, *Specification by Example: How Successful Teams Deliver the Right Software*; Gojko Adzic, *Bridging the Communication Gap* (optional companion).

---

### Phase 5: Test-First in the Interview
> **Objective**: Turn test-first from a habit into a *visible, narratable skill* that wins machine-coding rounds — design for testability and handle concurrency without shooting yourself in the foot.

#### Core Topics to Master
1. **Narrating red-green-refactor during machine coding**: say it out loud — *"I'm writing this test first so it fails: it defines the contract. Now the minimum code to green. Now I'll refactor to remove duplication."* Interviewers score the *process*: tests written before code, failing then passing, and a green suite at the end.
2. **Designing for testability**: depend on abstractions (inject collaborators rather than `new`-ing them), keep pure logic separated from I/O, prefer small single-responsibility units — this makes the tests you *must* write in 45 minutes fast and meaningful.
3. **Testing concurrency safely**: avoid shared mutable state in tests; when you must test threaded code, use latches/barriers and bounded waits with timeouts (never `Thread.sleep`), test invariants under interleavings, and keep concurrency assertions deterministic rather than flaky.

#### Primary Study Resources
* 📺 **YouTube**: *(YouTube links to be added once the YouTube MCP server is connected)*
* 📖 **Reading**: Steve Freeman & Nat Pryce, *Growing Object-Oriented Software, Guided by Tests* (Chapters 7–10, testability); Michael Feathers, *Working Effectively with Legacy Code* (seams and dependency injection for testability).

---

## 4. Practice Taxonomy

**Tier 1 — Beginner Katas (get the loop in your fingers)**
* FizzBuzz, Leap Year, String Calculator (v1: comma-separated sums) — repeat until red-green-refactor is muscle memory with JUnit/pytest/Go test.

**Tier 2 — Intermediate Katas (edge cases & state)**
* String Calculator (custom delimiters, negatives throw), Roman Numerals, Bowling Game, Bank OCR — practice parameterized tests, boundary tables, and incremental examples.

**Tier 3 — Design-Heavy Problems (TDD + OOD together)**
* Parking Lot, Vending Machine, Library Management, ATM — write tests first to *drive* the object model; use test doubles for clock, database, and printer collaborators.

**Tier 4 — Full Timed Machine Coding with TDD Narration (interview simulation)**
* 45–90 minute mock rounds on a fresh problem: clarify → write the first failing test → narrate the loop → refactor → summarize. Record yourself; check that the *narration* of the process is as clear as the code.

---

## 5. Master Curated Resource Directory

### Top YouTube Channels & Playlists
*(to be added once the YouTube MCP server is connected)*

### Authoritative Textbooks
* Kent Beck, *Test-Driven Development: By Example* — the canonical TDD book; the Money example is the definitive walkthrough of the red-green-refactor loop.
* Martin Fowler, *Refactoring: Improving the Design of Existing Code* — the behavior-preserving transformation catalog that TDD's safety net exists to enable.
* Gojko Adzic, *Specification by Example* — the ATDD/spec-by-example playbook with real team case studies.
* Gerard Meszaros, *xUnit Test Patterns* — the encyclopedic reference on test structure, test doubles, and test smells.
* Steve Freeman & Nat Pryce, *Growing Object-Oriented Software, Guided by Tests* — outside-in TDD for real systems, with London-school mockist perspective.
* Roy Osherove, *The Art of Unit Testing* — the practical, language-agnostic guide to writing maintainable unit tests.

### Top GitHub Repositories & Portals
* [junit-team/junit5](https://github.com/junit-team/junit5) — the de-facto Java test framework (JUnit 5 / Jupiter).
* [pytest-dev/pytest](https://github.com/pytest-dev/pytest) — the leading Python testing framework with fixtures, parametrize, and plugins.
* [cucumber/cucumber](https://github.com/cucumber/cucumber) — the open-source BDD tooling monorepo (Gherkin parser + runners across languages).

---

## 6. Study Schedule & Milestone Tracker

| Week | Phase | Focus | Milestone & Self-Check |
| :--- | :--- | :--- | :--- |
| **Week 1** | Phase 0 | Test-first mindset, FIRST principles, isolation | ✅ Write a deliberately bad test and fix it; explain the FIRST acronym cold; articulate coverage-vs-confidence in one sentence. |
| **Week 2** | Phase 1 | TDD core craft, katas, test doubles | ✅ FizzBuzz + String Calculator via strict red-green-refactor; justify stub vs mock vs fake for a given collaborator. |
| **Week 3** | Phase 2 | Refactoring under the safety net, test smells | ✅ Refactor a messy class through Extract Method + Replace Conditional with Polymorphism with a green suite at every step; spot 2 test smells in a sample suite. |
| **Week 4** | Phase 3 | BDD, Given-When-Then, Gherkin | ✅ Convert 2 user stories into `.feature` files wired to real step definitions that pass in Cucumber or SpecFlow. |
| **Week 5** | Phase 4 | ATDD, Three Amigos, spec by example | ✅ Run a mock Three Amigos session: produce acceptance criteria + executable examples for one story; demo the living-documentation loop. |
| **Week 6** | Phase 5 | Test-first in the interview | ✅ Complete 3 timed machine-coding rounds with narrated red-green-refactor; replay recordings and score your narration clarity. |

---

*This coursework is part of the [Development Strategies hub](../README.md) — Family 1: Test-First / Quality-Driven (TDD, BDD, ATDD).*
