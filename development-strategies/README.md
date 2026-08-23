# Development Strategies

> A taxonomy of software engineering practices — the **process** of building software (how teams write, verify, and organize the work), as opposed to the **structure** of the software itself. These concepts run **parallel to** (not inside) [System Design](../system-design/README.md): system design covers *what the code looks like*, these cover *how we work while writing it*.

## 🗺️ The 4-family map

```mermaid
flowchart TD
    DS["<b>Development Strategies</b>"]

    DS --> F1["<b>1. Test-First / Quality-Driven</b><br/>• TDD (unit-level, red-green-refactor)<br/>• BDD (behavior scenarios, Given-When-Then)<br/>• ATDD (acceptance criteria, agreed up front)<br/><br/>👉 <b><a href='test-first/README.md'>Open Test-First Coursework</a></b>"]

    DS --> F2["<b>2. Workflow / Process</b><br/>• Waterfall (sequential, planned up front)<br/>• Agile: Scrum (sprints) / Kanban (flow)<br/>• Extreme Programming (XP) — birthed TDD<br/>• Delivery: CI/CD, trunk-based, feature flags<br/><br/>👉 <b><a href='workflow/README.md'>Open Workflow Coursework</a></b>"]

    DS --> F3["<b>3. Verification</b><br/>• Test pyramid (unit ≫ integration ≫ E2E)<br/>• Property-based testing (random inputs + invariants)<br/>• Mutation testing (test quality)<br/>• Contract testing (consumer/provider)<br/><br/>👉 <b><a href='verification/README.md'>Open Verification Coursework</a></b>"]

    DS -.-> F4["<b>4. Design (different axis)</b><br/>• DDD (strategic + tactical)<br/>• Design for Testability<br/>• SOLID, Clean Architecture & Patterns → in system-design/<br/><br/>👉 <b><a href='design/README.md'>Open Design Coursework</a></b>"]
```

---

## 🗂️ Directory Structure

```
development-strategies/
├── README.md           <-- Root Master Navigation Hub (This file)
├── test-first/         <-- Family 1: TDD, BDD, ATDD Coursework
│   └── README.md
├── workflow/           <-- Family 2: Waterfall, Agile, XP & Delivery Coursework
│   └── README.md
├── verification/       <-- Family 3: Test Pyramid, Property-Based, Mutation & Contract Coursework
│   └── README.md
└── design/             <-- Family 4: Design Axis (DDD, Design for Testability) Coursework
    └── README.md
```

---

## Family 1: Test-first / quality-driven strategies (where TDD lives)

All share the core idea: *define the expected behavior before writing the implementation.* They differ in *what* you're specifying and *who* you're specifying it for.

| Strategy | What you write first | Level / audience | Typical tools |
| :--- | :--- | :--- | :--- |
| **TDD** | A failing **unit test** (red → green → refactor) | Code-level, developer | JUnit, pytest, Go test |
| **BDD** | **Behavior scenarios** in `Given-When-Then` language | Feature/story level, business-readable | Cucumber, SpecFlow, Ginkgo |
| **ATDD** | **Acceptance criteria** agreed with the customer | Feature level, dev + QA + business together | FitNesse, JBehave |

The mental spectrum: **TDD** = *"this method should do X"* → **BDD** = *"when a user does Y, the system does Z"* → **ATDD** = *"we all agreed what 'done' means before we start."* BDD and ATDD were both born as fixes to TDD's blind spot — TDD tests *code*, but doesn't guarantee you're building the *right thing*.

---

## Family 2: Workflow / process strategies (how the work is organized)

- **Waterfall** — sequential phases (requirements → design → build → test → ship), everything planned up front, changes are expensive.
- **Agile** — iterative delivery with working software every cycle:
    - **Scrum** — fixed-length sprints, roles (PO / Scrum Master / devs), ceremonies (planning, standup, retro).
    - **Kanban** — continuous flow, work-in-progress limits, no sprints.
- **Extreme Programming (XP)** — the methodology that **invented TDD**. It's a bundle of mutually reinforcing practices: TDD, pair programming, continuous integration, small releases, refactoring, collective ownership. Worth knowing: TDD was never meant to stand alone — it's one practice in the XP bundle.
- **Delivery practices** — CI/CD (every commit builds and ships automatically), trunk-based development, feature flags, canary releases.

---

## Family 3: Verification strategies (the rest of the testing toolkit)

These are complementary *to* TDD, not replacements:

- **Test pyramid** — mostly fast unit tests, fewer integration tests, fewest end-to-end tests. TDD drives the bottom layer.
- **Property-based testing** — instead of hand-written cases, generate hundreds/thousands of random inputs and assert *invariants* (e.g., "sorting always preserves length"). Tools: QuickCheck, Hypothesis.
- **Mutation testing** — deliberately inject bugs into your code to check whether your tests actually catch them; measures *test quality*, not just coverage.
- **Contract testing** — consumer/provider agreement tests (e.g., Pact) so microservices can evolve independently.

---

## Family 4: Design strategies — a different axis entirely

This is the key point connecting back to the original question: **design strategies are not development-process strategies.** DDD (Domain-Driven Design), clean architecture, SOLID, design patterns — these answer *"what should the code look like?"* while everything above answers *"how should we work while writing it?"* That's why TDD and system design are parallel concepts: they live on different axes of the same project. 📖 Head over to [System Design](../system-design/README.md) for that axis.

The coursework for this axis lives in [design/](design/README.md) and covers what system-design does *not* — **DDD (strategic + tactical) and Design for Testability** — while SOLID, GoF patterns, Clean Architecture, and concurrency are taught in full in [system-design/low-level-design/README.md](../system-design/low-level-design/README.md).

---

## 📌 The one-paragraph summary

> **TDD** (code-level test-first) → **BDD** (behavior-level) → **ATDD** (agreement-level) form the test-first family. That family was born inside **XP**, which is a workflow strategy alongside **Agile/Scrum/Kanban** and **Waterfall**. Around them sit **verification tools** (test pyramid, property-based, mutation, contract testing) and **delivery practices** (CI/CD, feature flags). All of these are *process* — the *design* axis (DDD, clean architecture, patterns) runs perpendicular to it, which is why "does TDD belong to system design?" gets a no.
