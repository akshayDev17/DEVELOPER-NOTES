# Comprehensive Workflow & Process Coursework (Waterfall, Agile, XP, Delivery)

🔙 [Back to Development Strategies hub](../README.md)

> A structured, ground-up curriculum on **how engineering work is organized** — written for software engineering interviews (SDE-2 through Staff/Principal) at top-tier companies (FAANG, Uber, Netflix, Stripe, Datadog, etc.). One-line goal: become fluent in the workflow-process axis — Waterfall, Scrum, Kanban, XP, and modern delivery — so you can explain *how a team ships* as confidently as you explain *what the code does*.

---

## 📑 Table of Contents

1. [Deconstruction & Self-Inquiry (First Principles)](#1-deconstruction--self-inquiry-first-principles)
2. [Pedagogical Learning Progression](#2-pedagogical-learning-progression)
3. [Coursework Modules](#3-coursework-modules)
   - [Phase 0: Delivery Lifecycle Foundations](#phase-0-delivery-lifecycle-foundations)
   - [Phase 1: Waterfall & Plan-Driven Delivery](#phase-1-waterfall--plan-driven-delivery)
   - [Phase 2: Agile & Scrum](#phase-2-agile--scrum)
   - [Phase 3: Kanban & Flow](#phase-3-kanban--flow)
   - [Phase 4: Extreme Programming (XP)](#phase-4-extreme-programming-xp)
   - [Phase 5: Modern Delivery Practices](#phase-5-modern-delivery-practices)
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
    WF["<b>Workflow / Process Strategies</b><br/>How the work is organized — the process axis"]

    WF --> WATER["<b>Waterfall</b><br/>• Sequential phases with gates<br/>• Everything planned up front<br/>• Changes are expensive (cost-of-change curve)"]
    WF --> AGILE["<b>Agile</b><br/>• Iterative, working software every cycle<br/>• Scrum: sprints, roles, ceremonies, backlog<br/>• Kanban: continuous flow, WIP limits"]
    WF --> XP["<b>Extreme Programming (XP)</b><br/>• The methodology that invented TDD<br/>• Bundle: pairing, CI, small releases, refactoring<br/>• Technical excellence as a first-class value"]
    WF --> DELIV["<b>Modern Delivery</b><br/>• CI/CD pipelines<br/>• Trunk-based development, feature flags<br/>• Canary & blue-green deploys, DORA metrics"]
```

### Q1: What is a workflow/process strategy, and why does it matter?
* A **workflow/process strategy** is the set of rules a team uses to **organize, sequence, and verify the work of building software** — how requirements become shipped code. It runs perpendicular to design: system design answers *what the code looks like*; process answers *how we work while writing it*.
* It matters because **process determines feedback latency** — the time between writing a line of code and learning it's wrong. Short feedback loops (TDD, CI, small releases) catch defects while they cost minutes; big-bang waterfall releases surface them when they cost weeks.
* Interviewers probe process to gauge **senior judgment**: they want you to articulate *trade-offs* (plan vs adapt, batch vs flow) rather than recite a framework's ceremony.

### Q2: Plan-driven vs adaptive — what is the core distinction?
* **Plan-driven (predictive)** approaches — Waterfall — assume requirements are knowable up front and lock the plan early; quality comes from **gates and sign-offs** between phases, and change is treated as an exception (change-control boards, ECRs).
* **Adaptive (empirical)** approaches — Scrum, Kanban, XP — assume requirements are discovered; quality comes from **inspect-and-adapt loops** (sprints, standups, retros) and from making change cheap (small batches, automated tests, CI).
* The nuance interviewers reward: the choice is a **risk calculation, not a religion** — fixed-scope, regulated work (flight controls, medical devices) may justify plan-driven; uncertain, competitive product work favors adaptive.

### Q3: Where do TDD and delivery practices fit in this family?
* **XP invented TDD** — it is one practice inside a bundle, never meant to stand alone; knowing this connects the test-first family (Family 1) to this workflow family.
* **Delivery practices** (CI/CD, feature flags, canary releases) are the *mechanisms* that make adaptive process cheap — they shrink the cost of the deploy step, which is exactly why DORA metrics measure *delivery outcomes*, not process ceremony.

---

## 2. Pedagogical Learning Progression

```mermaid
flowchart TD
    P0["<b>Phase 0</b><br/>Delivery Lifecycle Foundations"] --> P1["<b>Phase 1</b><br/>Waterfall & Plan-Driven Delivery"]
    P1 --> P2["<b>Phase 2</b><br/>Agile & Scrum"]
    P2 --> P3["<b>Phase 3</b><br/>Kanban & Flow"]
    P3 --> P4["<b>Phase 4</b><br/>Extreme Programming (XP)"]
    P4 --> P5["<b>Phase 5</b><br/>Modern Delivery Practices"]
```

---

## 3. Coursework Modules

---

### Phase 0: Delivery Lifecycle Foundations
> **Objective**: Internalize the software development lifecycle and the economic logic that every workflow strategy is responding to.

#### Core Topics to Master
1. **The SDLC (Software Development Lifecycle)**: the classic phase sequence — requirements → design → implementation → testing → deployment → maintenance — and how *every* workflow strategy is a different way of sequencing, overlapping, or looping through these phases.
2. **The cost-of-change curve**: defects found in production cost roughly **100× more** than defects found in design; process choices are fundamentally a trade between up-front planning cost and late-stage change cost.
3. **Plan-driven vs adaptive**: predictive methods lock scope and let time/cost vary; adaptive methods lock the time-box and let scope vary; hybrids (e.g., Water-Scrum-Fall) are what most real orgs actually run.

#### Primary Study Resources
* 📺 **YouTube**: *(YouTube links to be added once the YouTube MCP server is connected)*
* 📖 **Reading**: *The Mythical Man-Month* by Fred Brooks — the classic on why plan-driven schedules fail.

---

### Phase 1: Waterfall & Plan-Driven Delivery
> **Objective**: Understand the sequential, gate-based model — including when it is the right call and why it usually isn't for software.

#### Core Topics to Master
1. **The sequential model**: requirements → design → implementation → verification → maintenance, each phase ending in a **gate/review** (e.g., Preliminary Design Review / Critical Design Review) with formal sign-off before the next phase starts.
2. **Planning artifacts**: Gantt charts, Work Breakdown Structures (WBS), critical-path scheduling; estimates frozen at kickoff and tracked against baseline (earned value management in large programs).
3. **When it fits — and its failure modes**: stable, contractually specified requirements in regulated domains (aerospace, defense, medical); the classic failure modes are late discovery of integration risk, requirements volatility, and the **big-bang delivery** where nothing works until everything works.

#### Primary Study Resources
* 📺 **YouTube**: *(YouTube links to be added once the YouTube MCP server is connected)*
* 📖 **Reading**: *Rapid Development* by Steve McConnell — the definitive catalog of schedule-risk practices.

---

### Phase 2: Agile & Scrum
> **Objective**: Master the Agile Manifesto and the complete Scrum mechanics — roles, artifacts, ceremonies, and estimation — at interview depth.

#### Core Topics to Master
1. **The Agile Manifesto & 12 principles**: the 4 values (individuals & interactions, working software, customer collaboration, responding to change) and principles like "satisfy the customer through early and continuous delivery," "welcome changing requirements," and "working software is the primary measure of progress."
2. **Scrum mechanics**: roles — **Product Owner** (owns product-backlog prioritization), **Scrum Master** (process coach), **development team** (self-organizing); artifacts — **product backlog, sprint backlog, increment**; ceremonies — **sprint planning, daily standup, sprint review, sprint retrospective**.
3. **Estimation & planning**: **story points** (relative units of effort+complexity+risk, deliberately not hours), **planning poker** (Fibonacci-ish scale to defeat anchoring bias), **velocity** (points delivered per sprint — a forecasting tool, never a punishment metric), and **definition of done** (the shared contract that makes an increment *potentially releasable*).

#### Primary Study Resources
* 📺 **YouTube**: *(YouTube links to be added once the YouTube MCP server is connected)*
* 📖 **Reading**: *Agile Software Development: Principles, Patterns, and Practices* by Robert C. Martin; *Scrum: The Art of Doing Twice the Work in Half the Time* by Jeff Sutherland.

---

### Phase 3: Kanban & Flow
> **Objective**: Think in flow — pull systems, WIP limits, and the quantitative metrics (Little's Law, lead/cycle time, CFDs) that govern throughput.

#### Core Topics to Master
1. **Pull systems**: Kanban makes work **pull-based** — downstream capacity pulls new work only when it can handle it, unlike push-based sprint commitments; work is visualized on a board (To Do → Doing → Review → Done) and managed as *flow*, not batches.
2. **WIP limits & why they work**: capping work-in-progress reduces context-switching and **cycle time** while exposing bottlenecks; the quantitative heart is **Little's Law** — *L = λ × W* (items in system = arrival rate × time in system) — so lowering WIP lowers cycle time.
3. **Metrics**: **lead time** (request → delivered) vs **cycle time** (work started → delivered), **throughput** (items completed per unit time), and **cumulative flow diagrams (CFDs)** — stacked area charts that show WIP, throughput, and cycle time trends at a glance.
4. **Kanban vs Scrum**: Kanban = continuous flow, no fixed iterations, optional roles, changes allowed anytime; Scrum = time-boxed sprints with defined roles/ceremonies and per-sprint commitments. Know the decision drivers (demand stability, interruption rate, team maturity) and the Scrumban blend.

#### Primary Study Resources
* 📺 **YouTube**: *(YouTube links to be added once the YouTube MCP server is connected)*
* 📖 **Reading**: *Kanban: Successful Evolutionary Change for Your Technology Business* by David J. Anderson; *The Goal* by Eliyahu Goldratt — the Theory of Constraints novel that flow thinking derives from.

---

### Phase 4: Extreme Programming (XP)
> **Objective**: Learn the full XP practice bundle — the methodology that invented TDD — and understand why its practices only work as a system.

#### Core Topics to Master
1. **The XP bundle**: a set of mutually reinforcing practices — **TDD, pair programming, continuous integration, small releases, simple design, refactoring, collective code ownership, coding standards, on-site customer, sustainable pace**. They amplify each other: tests enable refactoring, refactoring keeps design simple, CI keeps integration cheap.
2. **TDD's birthplace**: Kent Beck formalized **red → green → refactor** on the Chrysler C3 project (late 1990s) as the engine of XP; in interviews, treat TDD as *one practice inside a system*, never a standalone ritual.
3. **The human practices**: pair programming (continuous code review, knowledge diffusion, fewer defects), collective ownership (anyone can edit any code — no bus factor), on-site customer (the business sits with the team, not behind a ticket queue), sustainable pace (quality is a function of human capacity, not heroics).
4. **What XP optimizes for**: **technical risk reduction through short feedback loops** — it trades ceremony for engineering discipline and shines when requirements are volatile and code-quality decay is the dominant risk.

#### Primary Study Resources
* 📺 **YouTube**: *(YouTube links to be added once the YouTube MCP server is connected)*
* 📖 **Reading**: *Extreme Programming Explained* by Kent Beck; *Test-Driven Development: By Example* by Kent Beck.

---

### Phase 5: Modern Delivery Practices
> **Objective**: Master the deployment layer — CI/CD, trunk-based development, feature flags, rollout strategies, and the DORA metrics that separate elite from low performers.

#### Core Topics to Master
1. **CI/CD**: **Continuous Integration** — every commit merges to a shared trunk and triggers an automated build + test; **Continuous Delivery** — every change is *potentially releasable* through an automated pipeline; **Continuous Deployment** — every change that passes goes to production automatically. The deployment pipeline runs build → unit → integration → staging → canary → prod.
2. **Trunk-based development & feature flags**: short-lived branches (hours–days) merged into a single trunk, gated by CI — versus long-lived feature branches that create merge hell; **feature flags** decouple *deploy* from *release* (dark launches, gradual rollouts, instant kill-switches).
3. **Deployment strategies**: **canary releases** (route a small % of traffic to the new version, compare error rates/latency, ramp up), **blue-green** (two identical environments; flip the router for instant rollback), plus rolling and A/B variants — each trading cost, speed, and rollback granularity.
4. **DORA metrics & the elite-performer model**: **deployment frequency, lead time for changes, mean time to restore (MTTR), change failure rate** — the "Four Keys" from *Accelerate*; elite performers deploy on demand with lead times under a day and change-failure rates under 15%, proving *fast and stable are correlated, not opposed*.

#### Primary Study Resources
* 📺 **YouTube**: *(YouTube links to be added once the YouTube MCP server is connected)*
* 📖 **Reading**: *Continuous Delivery* by Jez Humble & David Farley; *Accelerate* by Nicole Forsgren, Jez Humble & Gene Kim; *The Phoenix Project* by Gene Kim, Kevin Behr & George Spafford (the narrative companion).

---

## 4. Practice Taxonomy

1. **Process-mapping exercises**: take a messy team-workflow description and (a) draw it as a Kanban board with defensible WIP limits per column, (b) derive the implied cycle time via Little's Law, (c) identify the bottleneck column and argue for one WIP change — aloud, like a whiteboard session.
2. **DORA-metrics computation drills**: from a fake delivery dataset (e.g., "12 deploys last month, median lead time 6 days, 3 rollbacks of 12, MTTR 4 hours"), compute all four DORA metrics, bucket the team into elite/high/medium/low, and recommend two concrete changes to move the weakest metric.
3. **Ceremony-facilitation simulations**: role-play a sprint retrospective (what went well / went wrong / what we'll try next), a planning session that right-sizes a fuzzy backlog item into points, and a daily standup that surfaces a blocker in under 15 minutes — practice the *facilitator* voice, not just the attendee voice.
4. **Agile-transition case-study analysis**: given a failing waterfall org adopting Scrum/Kanban/XP, name the anti-patterns (e.g., "Scrum-but" — standups with no review, velocity used as a punishment metric, no DoD) and produce a phased transition plan with measurable adoption signals.

---

## 5. Master Curated Resource Directory

### Top YouTube Channels & Playlists
*(to be added once the YouTube MCP server is connected)*

### Authoritative Textbooks
- *Extreme Programming Explained: Embrace Change* — Kent Beck (2nd ed. with Cynthia Andres)
- *Agile Software Development: Principles, Patterns, and Practices* — Robert C. Martin
- *Kanban: Successful Evolutionary Change for Your Technology Business* — David J. Anderson
- *The Phoenix Project* — Gene Kim, Kevin Behr & George Spafford
- *Accelerate: The Science of Lean Software and DevOps* — Nicole Forsgren, Jez Humble & Gene Kim
- *Continuous Delivery* — Jez Humble & David Farley

### Top GitHub Repositories & Portals
*(to be curated)*

---

## 6. Study Schedule & Milestone Tracker

| Week | Phase | Milestone | Self-Check |
| :--- | :--- | :--- | :--- |
| 1 | Phase 0: Delivery Lifecycle Foundations | Can draw the SDLC and the cost-of-change curve from memory | ✅ Can I explain why plan-driven vs adaptive is a *risk trade-off*, with one example each? |
| 2 | Phase 1: Waterfall & Plan-Driven Delivery | Can describe phase gates (PDR/CDR), Gantt baselines, and WBS | ✅ Can I name two situations where waterfall fits and two where it fails — and why? |
| 3 | Phase 2: Agile & Scrum | Can list the 3 roles, 3 artifacts, 4 ceremonies, and 2 values from memory | ✅ Could I run a planning-poker session and defend story points vs hours? |
| 4 | Phase 3: Kanban & Flow | Can define WIP limits, lead vs cycle time, and read a cumulative flow diagram | ✅ Can I state Little's Law and use it to argue for lowering a WIP limit? |
| 5 | Phase 4: Extreme Programming (XP) | Can enumerate the full practice bundle and connect TDD to XP | ✅ Can I explain why TDD, refactoring, and CI are mutually reinforcing? |
| 6 | Phase 5: Modern Delivery Practices | Can name all four DORA metrics and two deployment strategies cold | ✅ Can I compute DORA metrics from raw delivery data and recommend improvements? |
