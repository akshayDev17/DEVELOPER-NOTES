# Cricbuzz / ESPN Scoreboard — Thought Tree (with LLD-tool retrieval)

🔙 [Back to LLD Problem Solutions](./README.md) · [Back to the tool catalog](../tool-catalog.md)

> **Problem (verbatim, thin)**: "Design a Cricbuzz / ESPN live scoreboard system."

---

## Seed — observe, don't abstract

> "Before a single class, what *does* a live scoreboard do? A cricket match is a **sequence of balls**; every ball changes the score, and the instant it changes, thousands of viewers must see it. So the verbs are **bowl a ball**, **update the score**, **broadcast** the update, and **aggregate stats**; and the central object is the **match** — a *stateful* thing that passes through phases (first innings → break → second innings) — while the **ball**, a single immutable fact, is the atom that drives every one of those verbs. Nothing else is given."

Two things to hold: the **ball** is the atom (each delivery is a recorded fact the score and stats are *derived* from), and the **match** is a stateful thing that **broadcasts** every ball to whoever is watching.

---

## The thought stream (with tool retrieval)

### Thought 1 — the score is derived from balls, not overwritten → the ball is an immutable fact

> "A match is a sequence of balls, and 'update the score' is *caused* by one ball. So the score is never a number I overwrite — it is *derived* from a stream of recorded deliveries. Each ball is a fact: who faced, who bowled, how many runs, was it a wicket? If I keep a mutable `int score` and add to it, I have thrown away the one thing every replay, stat, and broadcast needs: the ball-by-ball history."

**Clarifying question #1 — "Is the score a mutable counter, or a value derived from an append-only stream of deliveries?"**

*Observation that birthed it:* "bowl a ball" fires once per delivery and must accumulate, not replace — the score is a projection of the balls.

**The fork:** a scalar `int score` → the trail is lost and "how did we get here" is unanswerable; an immutable list of balls → every score, stat, and replay is recomputable.

🧰 **Retrieve: `record` [L1] / immutable object [L3] + `List` [L2] (of `Ball`)** — each `Ball` is a record carrying delivery index, `DeliveryOutcome`, runs, striker, bowler, and a timestamp; the match holds an ordered `List<Ball>`. The list may grow, but no ball already bowled ever changes.

### Thought 2 — a delivery's outcome is a closed set → enum

> "What can happen on a single delivery is a small, closed set: a legal ball scoring runs, a wide, a no-ball, a bye, a leg-bye, or a wicket. These are not free text, and they differ in a load-bearing way — a wide or no-ball does not count toward the over's six, and a wicket replaces the striker. The outcome of a delivery is a vocabulary the whole system shares."

**Clarifying question #2 — "Is a delivery's outcome a closed known set, or free-form input?"**

*Observation that birthed it:* the outcome vocabulary is fixed by the rules of cricket; no scorer types a novel outcome.

**The fork:** a `String` → `"wide"` vs `"Wide"` vs `"wd"` all compile; a closed type → compiler-checked and exhaustive, and each outcome knows whether it counts as a legal delivery.

🧰 **Retrieve: `enum` [L1]** — `DeliveryOutcome { BALL, WIDE, NO_BALL, BYE, LEG_BYE, WICKET }`. The closed set becomes a type shared by `Ball`, the over bookkeeping, and the broadcast, so a typo cannot compile and the "does this count toward the over?" rule lives on the value.

### Thought 3 — balls nest inside overs, overs inside innings → composition

> "Balls do not float loose. Six *legal* deliveries make an over, a set of overs makes an innings, and a match is two innings. That is a strict containment chain — a ball belongs to exactly one over, an over to one innings, an innings to one match — and the parts have no independent life. Delete a match and its balls go with it."

**Clarifying question #3 — "Do balls exist independently, or do they live and die inside their over/innings/match?"**

*Observation that birthed it:* the lifetime test — a ball has no meaning detached from the match it belongs to.

**The fork:** loose references → a ball can outlive its match (wrong); ownership → a nested chain where the whole owns the parts.

🧰 **Retrieve: Composition [N] (via the lifetime test [L3])** — `Match *-- Innings *-- Over *-- Ball`. Each level owns the lifecycle of the level below; the over also counts its legal deliveries, which is what ends it at six.

### Thought 4 — a match is a life, not a flag → state

> "A match is not a boolean 'live or not'. It is `NOT_STARTED → FIRST_INNINGS → INNINGS_BREAK → SECOND_INNINGS → COMPLETED`. Each phase makes different verbs legal: you cannot bowl a ball during the innings break, and you cannot start the second innings before the first ends. The same `Match` object accepts *different* verbs in *different* phases."

**Clarifying question #4 — "Is a match a flag, or a machine whose phase decides what is legal next?"**

*Observation that birthed it:* the verbs arrive in a strict order, and "bowl a ball" is legal only inside an innings phase.

**The fork:** a `String status`/boolean + scattered `if`s → bowling during the break slips through; phases → each phase implements only its legal moves.

🧰 **Retrieve: State [L4]** — a `MatchState` contract with `NotStartedState` / `FirstInningsState` / `InningsBreakState` / `SecondInningsState` / `CompletedState`; `Match` delegates the current verb to its current state. (For a machine-coding round you may collapse this to an **enum + guarded transitions [L1]**, but State is the honest tool for phase-gated behaviour.)

### Thought 5 — who is live rotates with every ball → state, on a second axis

> "'Which batsman is on strike and which bowler is bowling' is *also* state, and it rotates with almost every ball: odd runs swap the strike, a wicket brings in a new batsman, and the sixth legal ball changes ends and ends the bowler's over. If the live participants were plain mutable fields updated by scattered `if`s, the rotation rules would be smeared across the code and easy to get wrong."

**Clarifying question #5 — "Are the live participants fixed, or do they rotate by rule on every delivery?"**

*Observation that birthed it:* the state machine has a second axis — alongside *which phase*, there is *who is live* — and both change ball by ball.

**The fork:** mutable striker/bowler fields → the rules live in the caller; transitions on the state machine → the machine owns the rotation.

🧰 **Retrieve: State [L4] (again)** — the `Innings` machine owns the transitions that advance striker, non-striker, and bowler after each `Ball`. Note this is a *second* axis of the one State tool (match phase + live participants), the same way a design can hold two Strategy axes.

### Thought 6 — every ball must reach many viewers instantly → observer

> "When a ball is bowled, the moment matters: every viewer's screen must reflect it *now*. But *who* is watching and *how* they are shown the update (app push, web socket, TV feed) is not the match's business — and it changes. If `Match.bowlBall()` calls `app.push()` and `website.refresh()` directly, the domain is welded to the transport and to a hardcoded audience."

**Clarifying question #6 — "Does the match hardcode who gets notified and how, or publish each ball to interested parties?"**

*Observation that birthed it:* "broadcast" is a verb whose recipients and channels vary, and the match should not know them.

**The fork:** direct calls into channels → a new consumer ripples into `Match`; a subject-and-listeners → `Match` only publishes a ball, listeners subscribe.

🧰 **Retrieve: Observer [L4]** — `Match` holds a list of `ScoreBroadcastObserver` and calls `onBallBowled(match, ball)` / `onScoreUpdate(match, scorecard)` on each; live viewers, TV feeds, and the stats pipeline implement the interface. Add a channel or a consumer by adding an observer, never by editing `Match`.

### Thought 7 — per-player stats are a projection keyed by player → map

> "Every ball must fold into per-player numbers: the striker's runs and balls faced, the bowler's runs conceded and wickets. 'Aggregate stats' is a read performed constantly ('show me his average'), and it is answered by folding each ball into the right player's entry — not by re-scanning the whole match on every request. The natural shape is a lookup from player to their stats."

**Clarifying question #7 — "Is per-player stats a derived aggregate, and how is it looked up?"**

*Observation that birthed it:* stats are a projection of the ball stream keyed by player — a map, not a re-scan.

**The fork:** recompute by walking all balls every read → O(n) per lookup; a per-player accumulator → one fold per ball, O(1) reads.

🧰 **Retrieve: `HashMap` [L2]** — `Scorecard` holds a `Map<Player, BattingStats>` and a `Map<Player, BowlingStats>`; each `Ball` updates exactly the striker's and bowler's entries. The map is the in-memory index, and the scorecard is a *projection* of the ball list — the balls stay the source of truth.

### Thought 8 — "show me match #X" is a lookup behind a port → repository

> "'Show me match #X' is the entry point of the whole product. Where that match lives — a `HashMap` today, a database tomorrow — is a storage detail the domain classes (`Match`, `Ball`, `Scorecard`) must not know about."

**Clarifying question #8 — "Is storage in-memory only, or swappable behind a port?"**

*Observation that birthed it:* the match lookup is the system's core read, and storage is an implementation detail that changes.

**The fork:** domain classes reaching into a `HashMap` directly → coupled to storage; a port → the domain depends on an interface only.

🧰 **Retrieve: Repository [L4] + `HashMap` index [L2] (+ layered architecture [L5])** — a `MatchRepository` interface with `findById(String)` and `save(Match)`, backed by an `InMemoryMatchRepository` over a `HashMap<String, Match>` keyed by match id. The domain depends on the port, not the storage.

---

## The collapse: tree → class diagram

```mermaid
classDiagram
    class Match {
        -String id
        -MatchState state
        -List~Innings~ innings
        -List~ScoreBroadcastObserver~ observers
        +startMatch() void
        +bowlBall(DeliveryOutcome, int) void
        +addObserver(ScoreBroadcastObserver) void
        -notifyObservers(Ball) void
    }

    class MatchState {
        <<interface>>
        +start(Match) void
        +bowlBall(Match, DeliveryOutcome, int) void
        +endInnings(Match) void
    }
    class NotStartedState
    class FirstInningsState
    class InningsBreakState
    class SecondInningsState
    class CompletedState
    MatchState <|.. NotStartedState
    MatchState <|.. FirstInningsState
    MatchState <|.. InningsBreakState
    MatchState <|.. SecondInningsState
    MatchState <|.. CompletedState
    Match o-- MatchState : current phase

    class MatchPhase {
        <<enumeration>>
        NOT_STARTED
        FIRST_INNINGS
        INNINGS_BREAK
        SECOND_INNINGS
        COMPLETED
    }
    MatchState ..> MatchPhase : reports

    class Innings {
        -int number
        -Player striker
        -Player nonStriker
        -Player currentBowler
        -List~Over~ overs
        +bowlBall(DeliveryOutcome, int) void
        +rotateStrike() void
    }

    class Over {
        -int number
        -List~Ball~ balls
        -int legalDeliveries
        +isComplete() boolean
    }

    class Ball {
        -int index
        -DeliveryOutcome outcome
        -int runs
        -Player striker
        -Player bowler
        -Instant timestamp
    }

    class DeliveryOutcome {
        <<enumeration>>
        BALL
        WIDE
        NO_BALL
        BYE
        LEG_BYE
        WICKET
    }
    Ball ..> DeliveryOutcome : outcome

    class Player {
        -String id
        -String name
    }

    class Scorecard {
        -Map~Player, BattingStats~ batting
        -Map~Player, BowlingStats~ bowling
        +apply(Ball) void
        +battingOf(Player) BattingStats
        +bowlingOf(Player) BowlingStats
    }

    class BattingStats {
        -int runs
        -int ballsFaced
        -int fours
        -int sixes
        -boolean out
    }
    class BowlingStats {
        -int ballsBowled
        -int runsConceded
        -int wickets
    }

    Match *-- Innings
    Innings *-- Over
    Over *-- Ball
    Match o-- Scorecard : projection
    Scorecard ..> Player : keyed by
    Innings --> Player : striker / nonStriker / bowler

    class ScoreBroadcastObserver {
        <<interface>>
        +onBallBowled(Match, Ball) void
        +onScoreUpdate(Match, Scorecard) void
    }
    class LiveViewer
    ScoreBroadcastObserver <|.. LiveViewer
    Match --> ScoreBroadcastObserver : notifies

    class MatchRepository {
        <<interface>>
        +findById(String) Match
        +save(Match) void
    }
    class InMemoryMatchRepository
    MatchRepository <|.. InMemoryMatchRepository
    Match ..> MatchRepository
```

---

## Tool-composition summary

| Fork | Tool retrieved | Level | Why *this* tool |
|---|---|---|---|
| score is derived, not overwritten | `record` / immutable object + `List` | L1 / L3 / L2 | each ball is a frozen fact; the history is the source of truth |
| a delivery's outcome is a closed set | `enum` | L1 | closed vocabulary, and each outcome knows if it counts toward the over |
| balls nest inside overs/innings/match | **Composition** (lifetime test) | N / L3 | part dies with the whole |
| match has phases | **State** | L4 | same object acts differently per phase |
| who is live rotates each ball | **State** (2nd) | L4 | striker/bowler are transitions of the same machine |
| a ball must reach many viewers now | **Observer** | L4 | subject publishes to interface-only listeners |
| per-player stats aggregate | `HashMap` | L2 | fold each ball into the right player's entry, O(1) reads |
| "show match #X" lookup | **Repository** + `HashMap` index | L4 / L2 | storage behind a port, keyed lookup |

---

## Rote traps to avoid

- ❌ Opening with "we'll use State + Observer + HashMap" before observing *why* (a lifecycle, a fan-out to viewers, a per-player aggregate).
- ❌ Modeling the score as a mutable `int`/`String` on `Match` that gets overwritten each ball — the ball-by-ball history is the source of truth; derive the score, don't store it.
- ❌ Modeling a delivery's outcome as a `String` (`"wide"` vs `"Wide"`) — the closed set, and the "does it count toward the over?" rule, need a typed `enum`.
- ❌ Making `Match` a Singleton — there are many live matches at once; the shared resource is the *repository* of matches, not one match.
- ❌ Hardcoding the broadcaster (`app.push()`, `tvFeed.render()`) inside `Match` — that welds the domain to a transport; publish to `ScoreBroadcastObserver`s instead.
- ❌ Collapsing "which batsman/bowler is live" into plain mutable fields updated by scattered `if`s — the rotation (odd runs swap strike, wicket brings a new bat, over-end changes ends) is a state machine's transitions.
- ❌ Recomputing a player's stats by re-scanning the whole ball list on every read — fold each ball into a `HashMap<Player, …>` once and read O(1).
