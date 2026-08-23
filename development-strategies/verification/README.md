# Comprehensive Software Verification Coursework (Test Pyramid, Property-Based, Mutation, Contract Testing)

🔙 [Back to Development Strategies hub](../README.md)

> A structured, ground-up curriculum for software engineering interviews (SDE-1 through SDE-3) at top-tier tech companies (FAANG, Uber, Stripe, Atlassian, etc.). Goal: master the verification toolkit that complements TDD — the test pyramid, property-based testing, mutation testing, and contract testing — so you can design, critique, and harden any test suite on demand.

---

## 📑 Table of Contents

1. [Deconstruction & Self-Inquiry (First Principles)](#1-deconstruction--self-inquiry-first-principles)
2. [Pedagogical Learning Progression](#2-pedagogical-learning-progression)
3. [Coursework Modules](#3-coursework-modules)
   - [Phase 0: Testing Strategy Foundations](#phase-0-testing-strategy-foundations)
   - [Phase 1: Unit & Integration Testing Craft](#phase-1-unit--integration-testing-craft)
   - [Phase 2: Property-Based Testing](#phase-2-property-based-testing)
   - [Phase 3: Mutation Testing](#phase-3-mutation-testing)
   - [Phase 4: Contract Testing](#phase-4-contract-testing)
   - [Phase 5: E2E & Non-Functional Verification](#phase-5-e2e--non-functional-verification)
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
    V["<b>What is Verification?</b><br/>The testing toolkit that complements TDD<br/>— it places, generates, measures, and proves behavior"]

    V --> TP["<b>1. Test Pyramid</b><br/>• Many fast unit tests<br/>• Fewer integration tests<br/>• Fewest E2E tests<br/>• Optimize speed + confidence"]
    V --> PB["<b>2. Property-Based Testing</b><br/>• Random generated inputs<br/>• Invariant assertions<br/>• Shrinking to minimal failures<br/>• Tools: QuickCheck, Hypothesis"]
    V --> MT["<b>3. Mutation Testing</b><br/>• Inject bugs (mutants)<br/>• Killed vs surviving mutants<br/>• Mutation score = test quality<br/>• Tool: PIT"]
    V --> CT["<b>4. Contract Testing</b><br/>• Consumer-driven contracts<br/>• Provider verification in CI<br/>• Matchers for flexibility<br/>• Tool: Pact"]
    V --> NF["<b>5. E2E & Non-Functional</b><br/>• E2E journeys (Playwright, Cypress)<br/>• Load, stress, soak testing<br/>• Chaos engineering"]
```

### Q1: What is a verification strategy?
* Verification strategies are the testing toolkit that complements TDD: they answer *what to test, at which level, and how to know the tests are any good*. TDD writes tests first; verification is the broader discipline of proving behavior — the test pyramid decides *where* tests live, property-based testing decides *how much of the input space* you cover, mutation testing checks *whether the tests would actually catch a bug*, and contract testing keeps *cross-service promises* honest.

### Q2: Why does this matter for interviews and production?
* Interviewers probing testing depth will ask about the pyramid, how you'd de-flake an E2E suite, and how you know a coverage number means anything. In production, teams that rely only on E2E tests or only chase coverage ship slow, blind suites; a pyramid-shaped, property-hardened, mutation-measured suite catches regressions in seconds instead of after deploy.

### Q3: Coverage vs confidence?
* **Coverage** answers "which lines of code ran during tests"; **confidence** answers "would the suite catch a real bug if one were introduced?" Mutation testing measures the second directly — it injects bugs on purpose and checks whether the tests notice. High coverage with weak or missing assertions is a false sense of safety.

---

## 2. Pedagogical Learning Progression

```mermaid
flowchart TD
    P0["<b>Phase 0</b><br/>Testing Strategy Foundations"] --> P1["<b>Phase 1</b><br/>Unit & Integration Testing Craft"]
    P1 --> P2["<b>Phase 2</b><br/>Property-Based Testing"]
    P2 --> P3["<b>Phase 3</b><br/>Mutation Testing"]
    P3 --> P4["<b>Phase 4</b><br/>Contract Testing"]
    P4 --> P5["<b>Phase 5</b><br/>E2E & Non-Functional Verification"]
```

---

## 3. Coursework Modules

---

### Phase 0: Testing Strategy Foundations
> **Objective**: Build the strategic lens for the whole family — the test pyramid, the full taxonomy of test types, and why confidence matters more than raw coverage.

#### Core Topics to Master
1. **The Test Pyramid**: many fast, isolated unit tests at the base; fewer integration tests in the middle; a thin slice of end-to-end tests at the top. Each level trades speed and cost for realism — the exact ratio (e.g., 70/20/10) is a guideline, not a law.
2. **Taxonomy of test types**: unit, integration, end-to-end, and manual/exploratory — and where property-based, mutation, and contract testing plug in (they are *techniques*, not pyramid levels).
3. **Coverage vs confidence**: line/branch coverage measures what code *ran*, not whether behavior was *asserted*. Two suites can both hit 90% coverage while one never asserts anything.
4. **Test the right things at the right level**: business-critical rules at the unit level, integrations at the integration level, happy-path journeys at E2E — the fastest suite that still catches regressions wins.

#### Primary Study Resources
* 📺 **YouTube**: *(YouTube links to be added once the YouTube MCP server is connected)*
* 📖 **Reading**: *Unit Testing Principles, Practices, and Patterns* — Vladimir Khorikov (Chapters 1–3: the definition of a good unit test, coverage vs confidence).

---

### Phase 1: Unit & Integration Testing Craft
> **Objective**: Write fast, isolated, trustworthy tests by mastering seams, test doubles, and testable design — and integrate with real dependencies the right way.

#### Core Topics to Master
1. **Test isolation and seams**: a test should exercise one unit with a controlled environment; seams (constructor injection, interfaces, ports) let you swap real collaborators for doubles without touching production code.
2. **Test doubles taxonomy**: dummy, fake, stub, spy, mock — and when each fits; prefer fakes and real collaborators where cheap, reserve mocks for interactions you must verify (e.g., "send exactly one email").
3. **Testable design via dependency injection**: inject dependencies, eliminate hidden `new` and static/singleton access, and keep pure core logic separated from I/O so the core is trivially testable.
4. **Integration test strategies**: real DB vs in-memory fakes vs Testcontainers — spin up real PostgreSQL/Redis containers for true contract fidelity, use fakes for speed, and never mock the thing you're integrating with.

#### Primary Study Resources
* 📺 **YouTube**: *(YouTube links to be added once the YouTube MCP server is connected)*
* 📖 **Reading**: *The Art of Unit Testing* — Roy Osherove; *Growing Object-Oriented Software, Guided by Tests* — Steve Freeman & Nat Pryce (test doubles, seams, port-adapter design).

---

### Phase 2: Property-Based Testing
> **Objective**: Replace hand-picked examples with randomized input generation and invariant assertions — and master shrinking (Hypothesis, QuickCheck).

#### Core Topics to Master
1. **Generators / arbitraries**: instead of hard-coding cases, specify *generators* of valid (and invalid) inputs — Hypothesis strategies, QuickCheck arbitraries — and combine, filter, and map them to model real domains (lists, dates, Unicode strings).
2. **Example-based vs property-based**: example tests pin specific cases (`sort([3,1,2]) == [1,2,3]`); property tests assert invariants over hundreds of generated cases (e.g., "sorted output is a permutation of the input").
3. **Invariants and shrinking**: the heart of PBT is universal properties — idempotence, round-tripping, commutativity, model-vs-implementation equality. On failure, **shrinking** reduces the counterexample to a minimal, debuggable case.
4. **Stateful property testing**: generate *sequences of operations* against a stateful system (stack, cache, wallet) and compare against a reference model — Hypothesis stateful testing, QuickCheck state machines.

#### Primary Study Resources
* 📺 **YouTube**: *(YouTube links to be added once the YouTube MCP server is connected)*
* 📖 **Reading**: *Property-Based Testing with PropEr, Erlang, and Elixir* — Fred Hebert (the canonical deep dive into generators, invariants, and shrinking).

---

### Phase 3: Mutation Testing
> **Objective**: Measure and improve *test quality* by injecting bugs into your code and hunting surviving mutants with PIT.

#### Core Topics to Master
1. **Mutation operators**: small syntactic bug injections — flipping `>` to `>=`, negating a condition, deleting a statement, replacing a constant. Each mutant is a "would-be bug".
2. **Killed vs surviving mutants**: run the suite against every mutant; a *killed* mutant means tests caught the change, a *surviving* mutant means a bug of that shape would ship unnoticed — surviving mutants expose weak assertions and untested branches that coverage cannot see.
3. **Mutation score**: `killed / (killed + survived)`; ~70–80%+ is a strong target for critical modules — track it in CI to trend test quality over time.
4. **PIT workflow (pitest.org)**: run PIT against a module, inspect the survivor report, strengthen assertions or add cases, re-run — each cycle hardens the suite exactly where it is weak.

#### Primary Study Resources
* 📺 **YouTube**: *(YouTube links to be added once the YouTube MCP server is connected)*
* 📖 **Reading**: *Effective Software Testing* — Maurício Aniche (mutation testing chapter); *xUnit Test Patterns* — Gerard Meszaros (for the pattern vocabulary behind test quality).

---

### Phase 4: Contract Testing
> **Objective**: Let consumers and providers evolve independently behind machine-checked API contracts (consumer-driven contracts with Pact).

#### Core Topics to Master
1. **Consumer-driven contracts (CDC)**: the *consumer* defines the contract — the exact request/response shapes it depends on — and the *provider* verifies it. This inverts the old "provider publishes a big spec" model and keeps evolution consumer-led.
2. **Provider verification**: the provider runs the published contracts against its real code in CI (Pact verification), catching breaking changes at build time instead of in production.
3. **Matchers and flexibility**: contracts use matchers (Pact `like()`, `eachLike()`, `term()`) so response *values* can vary while the *structure* stays pinned — providers can change data without breaking consumers.
4. **Contract vs E2E in microservice evolution**: contracts give fast, per-service feedback and allow independent deploys; E2E tests cover true cross-service journeys but are slow and flaky — put a thin E2E slice on top of a broad contract layer.

#### Primary Study Resources
* 📺 **YouTube**: *(YouTube links to be added once the YouTube MCP server is connected)*
* 📖 **Reading**: *Building Microservices* — Sam Newman (contract testing chapter); *Microservices Patterns* — Chris Richardson (service evolution and testing strategies).

---

### Phase 5: E2E & Non-Functional Verification
> **Objective**: Verify the whole system end-to-end and under pressure — E2E journeys, load/stress/soak testing, and chaos engineering principles.

#### Core Topics to Master
1. **E2E frameworks and flakiness**: Playwright, Cypress, Selenium — full user journeys through the real stack. Fight flakiness with stable selectors, explicit waits and retries, and by keeping the E2E slice small and high-value.
2. **Load / stress / soak testing**: *load* = behavior at expected traffic (latency percentiles, throughput); *stress* = find the breaking point; *soak* = long-duration stability (memory leaks, connection exhaustion). Tools: k6, JMeter, Gatling.
3. **Chaos engineering principles**: inject real failures (kill a pod, add latency, partition a network) in a controlled, observable way; start with a small blast radius, run in production-like environments, and keep hypotheses explicit — "we believe X survives Y".
4. **Non-functional budget**: NFR verification is a separate axis from the pyramid — it doesn't replace functional tests, it complements them with performance, reliability, and security checks.

#### Primary Study Resources
* 📺 **YouTube**: *(YouTube links to be added once the YouTube MCP server is connected)*
* 📖 **Reading**: *Chaos Engineering* — Casey Rosenthal & Nora Jones (O'Reilly); *The Art of Application Performance Testing* — Ian Molyneaux (load/stress/soak methodology).

---

## 4. Practice Taxonomy

Tiered drills — work top to bottom, each tier builds on the previous:

1. **Tier 1 — Property tests for core utilities**: Write property-based tests for a sorting function and a string utility (reverse, trim, URL encoding). Assert invariants (permutation + order for sort; round-trip for encode/decode), then deliberately break the implementation and watch the property fail and *shrink* to a minimal counterexample.
2. **Tier 2 — Mutation testing on a sample suite**: Take a small suite (example-based or property-based), run PIT, record the initial mutation score, then raise it to ≥ 80% by strengthening assertions and adding cases. Write up which surviving mutants were the most revealing and why.
3. **Tier 3 — Design a test pyramid for a sample service**: Given an order API with a database, a cache, and a payment provider, place every behavior at the correct pyramid level — what belongs in unit, integration, and E2E tests, what stays manual/exploratory, and justify each placement (speed, fidelity, cost).
4. **Tier 4 — Consumer-driven contract for two services**: For an `orders` service consuming an `inventory` service, write a Pact contract: choose matchers, define provider states, and describe the verification flow — how a breaking change surfaces in the provider's CI and how the consumer can deploy independently.

---

## 5. Master Curated Resource Directory

### Top YouTube Channels & Playlists
*(to be added once the YouTube MCP server is connected)*

### Authoritative Textbooks
* *Unit Testing Principles, Practices, and Patterns* — Vladimir Khorikov (the modern reference for what makes a unit test good, and coverage vs confidence).
* *Property-Based Testing with PropEr, Erlang, and Elixir* — Fred Hebert (generators, invariants, shrinking, stateful properties).
* *Chaos Engineering* — Casey Rosenthal & Nora Jones (the O'Reilly book that defined the discipline).
* *xUnit Test Patterns* — Gerard Meszaros (the canonical catalog of test smells and the patterns that fix them).

### Top GitHub Repositories & Portals
* [HypothesisWorks/hypothesis](https://github.com/HypothesisWorks/hypothesis) — property-based testing for Python (strategies, stateful testing, shrinking).
* [pact-foundation/pact](https://github.com/pact-foundation/pact) — contract testing across languages and frameworks.
* [pitest/pitest](https://github.com/pitest/pitest) — mutation testing for the JVM (PIT).
* [junit-team/junit5](https://github.com/junit-team/junit5) — the JUnit 5 platform that hosts unit and integration tests.

---

## 6. Study Schedule & Milestone Tracker

Six weeks — one phase per week. Finish a week only when the milestone is demonstrable and you can pass the self-check out loud.

| Week | Phase | Milestone | Self-Check |
| :--- | :--- | :--- | :--- |
| 1 | Phase 0: Testing Strategy Foundations | Diagram your current project's test distribution against the pyramid; explain it to a peer | Can you defend why an E2E-only suite is both slow *and* blind? |
| 2 | Phase 1: Unit & Integration Testing Craft | Refactor one service for dependency injection; swap a fake DB for a Testcontainers integration test | Can you name each test-double type and state when to use it? |
| 3 | Phase 2: Property-Based Testing | Ship a property suite for a sort utility; force a failure and walk through the shrink | Can you state three invariants any sort must satisfy? |
| 4 | Phase 3: Mutation Testing | Run PIT on a sample suite and raise the mutation score to ≥ 80% | Can you explain why coverage does not equal confidence? |
| 5 | Phase 4: Contract Testing | Publish a Pact contract and run provider verification in CI | Can you explain how contracts let two services deploy independently? |
| 6 | Phase 5: E2E & Non-Functional Verification | Add one E2E journey; run a load test and a small chaos experiment | Can you lay out a full NFR plan: load, stress, soak, and chaos? |
