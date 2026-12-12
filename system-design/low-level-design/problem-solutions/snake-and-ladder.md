# Snake and Ladder — Thought Tree (with LLD-tool retrieval)

🔙 [Back to LLD Problem Solutions](./README.md) · [Back to the tool catalog](../tool-catalog.md)

> **Problem (verbatim, thin)**: "Design a snake and ladder game."

---

## Seed — observe, don't abstract

> "Before a single class, what *does* a snake-and-ladder game do? A player rolls a die, moves that many cells forward along a board of numbered cells, and if the cell she lands on is the foot of a ladder she climbs up, or the head of a snake she slides down — then the next player rolls, and this repeats until someone lands on the last cell. So the verbs are **roll**, **move**, **jump** (climb a ladder / slide down a snake), and **check** (did someone win) — and the core stateful thing is the **board of numbered cells**, some of which secretly *redirect* you to a different cell. Nothing else is given."

Two things to hold: **roll → move → jump → check** is the whole turn, and the **board of numbered cells** is the stateful thing.

---

## The thought stream (with tool retrieval)

### Thought 1 — the board is numbered cells, some of which jump

> "A board is not a blank grid. It is a fixed sequence of numbered cells, 1 to N, and a handful of them — the foot of a ladder, the head of a snake — redirect you to a *different* cell. So the board is a container, and each cell carries its own 'does landing here move me?' answer."

**Clarifying question #1 — "What does the board actually contain — a bare cell count, or cells?"**

*Observation that birthed it:* "cell 42 is a ladder to 57" is *per-cell* data, not global data.

**The fork:** model the board as a bare `N` plus a separate jump map → two sources of truth; model it as an ordered list of cells → each cell owns its own jumper.

🧰 **Retrieve: `list` [L2]** — `Board` holds an ordered `List<Cell>`; a cell's number is its position, and each `Cell` knows whether it carries a jumper. One container, one truth.

### Thought 2 — a snake and a ladder are the same thing

> "A ladder moves you from cell 3 to cell 22; a snake moves you from cell 16 to cell 6. Mechanically those are identical — both just *teleport you from a start cell to an end cell*, differing only in direction (up vs down). There is no reason to write 'climb' logic and 'slide' logic twice."

**Clarifying question #2 — "Are a snake and a ladder two concepts, or two kinds of one concept?"**

*Observation that birthed it:* both answer the same single question — "given my start, where do I land?" — and the only difference is whether end > start.

**The fork:** two unrelated classes `Snake` and `Ladder` → duplicated `start`/`end` and duplicated move logic; one `Jumper` concept with two subtypes → shared state, one method.

🧰 **Retrieve: `abstract class` [L1] + Inheritance (IS-A) [N]** — `Jumper` is abstract with `start` and `end`; `Snake` and `Ladder` extend it. Inheritance is justified because the subtypes share start/end state and differ only in direction.

### Thought 3 — the dice roll is a policy → strategy

> "'Roll the dice' is not one fixed behavior. A fair game uses a uniform 1–6 die, but a test wants a die that always rolls 4, and a product might want a loaded die that favors 6. The roll is an algorithm, and the caller should not care which one runs."

**Clarifying question #3 — "Is the roll a fixed random 1–6, or must it vary?"**

*Observation that birthed it:* the roll is a policy that differs by product need and by test need.

**The fork:** hardcode `1 + random.nextInt(6)` inside the game → the jump and win logic become untestable; make it swappable → an interface with pluggable implementations.

🧰 **Retrieve: Strategy [L4]** — a `Die` interface with `roll(): int`; `NormalDie` / `LoadedDie` (and, for tests, `FixedDie`). A family of swappable algorithms behind one interface, picked at runtime.

### Thought 4 — players take turns in a fixed rotation → a turn queue

> "Players do not move at once — one rolls and moves, then the next, and the order comes back around. The turn order is a circle, and whoever just played goes to the back of the line."

**Clarifying question #4 — "How is 'whose turn is it?' advanced?"**

*Observation that birthed it:* turns rotate in a fixed order, and "the next player" is always the front of an ordered line.

**The fork:** an integer index into a list with modular arithmetic → turn logic leaks everywhere and off-by-one; a queue where you pop-and-re-enqueue → the rotation is one data structure's job.

🧰 **Retrieve: `queue` [L2]** — a `Queue<Player>` (the player turn queue). Each turn: `poll()` the front, play it, `offer()` it to the back. The rotation falls out of the structure with no index bookkeeping.

### Thought 5 — one turn is a fixed choreography, and winning ends it

> "A turn is always the same four steps — roll, advance, resolve the jumper (if any), then ask 'did that player just win?' Winning is not a player's private opinion; it is a predicate the *game* owns: `position == last cell`. The same object must own the loop *and* the terminal check, or nothing stops the game."

**Clarifying question #5 — "Who decides the game is over — the player, or the game?"**

*Observation that birthed it:* winning means "reached the last cell", which is only checkable against the board's end, and the turn is a fixed order of collaborators.

**The fork:** put the loop and the win check in the driver/test → every caller re-implements roll-move-jump-check; put them in one orchestrator → one entry point, one fixed order, one terminal predicate.

🧰 **Retrieve: Facade [L4]** — `Game` is the single entry point over `Board`, `Die`, `Queue<Player>`, and `Jumper`; `playTurn()` runs roll → move → jump → check in that order and stops on `position == board.lastCell`.

### Thought 6 — who owns whom → relationships

> "The board contains cells; a cell *references* a jumper; the game *uses* a die and a queue of players. These are different strengths of 'has-a': a cell dies with its board, but a jumper is board furniture that outlives any single cell, and the die outlives the game (a test swaps it in)."

**Clarifying question #6 — "Does the part die with the whole?"**

*Observation that birthed it:* the *lifetime test* — if the whole is deleted, does the part go with it?

**The fork:** yes → ownership; no → a looser reference.

🧰 **Retrieve: Composition [N] vs Aggregation [N] (via the lifetime test [L3])** — `Board *-- Cell` (a cell dies with its board); `Cell o-- Jumper` (a cell points at its jumper, which is shared board furniture, not owned by the cell); `Game o-- Die` and `Game o-- Player` (swapped/rotated, they outlive the game).

### Thought 7 — the die must be injectable, or the jump logic is untestable

> "To test 'land on snake 16 → slide to 6' I must force the die to land on 16. If the game `new`s its own `NormalDie` internally, no test can ever reach that cell deterministically. The roll must be handed in from outside."

**Clarifying question #7 — "Can a test control the roll?"**

*Observation that birthed it:* randomness inside the game makes the jump and win logic unobservable — the die is a dependency, not an internal detail.

**The fork:** `new NormalDie()` inside `Game` → tests can only assert statistics; inject the `Die` → a test passes a `FixedDie` and asserts exact movement.

🧰 **Retrieve: dependency injection [L3] (constructor injection [L3])** — `Game(Board, Die, Queue<Player>)`; the `Die` arrives through the constructor, so a `FixedDie`/`LoadedDie` can drive deterministic tests. This is the seam Strategy opens, now wired.

---

## The collapse: tree → class diagram

```mermaid
classDiagram
    class Board {
        -List~Cell~ cells
        +getCell(int) Cell
        +getLastCell() Cell
        +isLastCell(Cell) boolean
    }
    class Cell {
        -int number
        -Jumper jumper
        +getNumber() int
        +getJumper() Jumper
        +hasJumper() boolean
    }
    Board *-- Cell

    class Jumper {
        <<abstract>>
        -int start
        -int end
        +getStart() int
        +getEnd() int
    }
    class Snake
    class Ladder
    Jumper <|-- Snake
    Jumper <|-- Ladder
    Cell o-- Jumper : optional

    class Die {
        <<interface>>
        +roll() int
    }
    class NormalDie
    class LoadedDie
    class FixedDie
    Die <|.. NormalDie
    Die <|.. LoadedDie
    Die <|.. FixedDie

    class Player {
        -String name
        -int position
        +getPosition() int
        +move(int) void
    }

    class Game {
        -Board board
        -Die die
        -Queue~Player~ players
        +playTurn() void
        +isWon() boolean
        +getWinner() Player
    }
    Game *-- Board
    Game o-- Die
    Game o-- Player
```

---

## Tool-composition summary

| Fork | Tool retrieved | Level | Why *this* tool |
|---|---|---|---|
| the board is a sequence of numbered cells | `list` | L2 | one ordered container; position = the number |
| a snake and a ladder both just move you | `abstract class` + Inheritance | L1 / N | two subtypes of one start→end concept |
| the roll must vary | **Strategy** | L4 | swappable algorithm behind one interface |
| turns rotate in a fixed order | `queue` | L2 | poll front, offer back = the rotation |
| one turn is a fixed order ending in a win check | **Facade** | L4 | one entry point over Board + Die + Queue + Jumper |
| who owns whom | **Composition vs Aggregation** (lifetime test) | N / L3 | part-dies-with-whole? |
| tests must force a roll | **dependency injection** (constructor) | L3 | the `Die` is handed in, not `new`-ed inside |

---

## Rote traps to avoid

- ❌ Opening with "we'll use Strategy + a Queue" before observing *why* (the roll varies, turns rotate).
- ❌ Modeling `Snake` and `Ladder` as two unrelated classes when both just carry `start → end` — that is the same concept written twice.
- ❌ Hardcoding the roll inside the game (`1 + random.nextInt(6)`) — then the jump and win logic can never be tested deterministically.
- ❌ Forgetting who owns the win check — winning is `position == lastCell`, a game-level predicate, not a player flag or a cell's job.
- ❌ A bare `int[]` jump-map next to a separate cell list — two sources of truth for the same board, and no way to tell a plain cell from a jump cell without a lookup.
