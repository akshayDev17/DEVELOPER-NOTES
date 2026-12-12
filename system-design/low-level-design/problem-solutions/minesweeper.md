# Minesweeper — Thought Tree (with LLD-tool retrieval)

🔙 [Back to LLD Problem Solutions](./README.md) · [Back to the tool catalog](../tool-catalog.md)

> **Problem (verbatim, thin)**: "Design a Minesweeper game."

---

## Seed — observe, don't abstract

> "Before any class, what *does* Minesweeper do? There is a **grid of hidden cells**; a few hide a mine, the rest hide a number. I **reveal** a cell — if it is a mine I **lose**; if it is empty the reveal **floods outward** through the connected empty cells until it reaches the numbered border; if I suspect a mine I **flag** it instead of revealing it. I **win** when every non-mine cell is revealed, and lose the instant a mine is. So the verbs are **reveal**, **flag**, **expand** (the flood), and **lose/win** — and the central object is the **cell**: a hidden, *stateful* thing whose truth is fixed but whose exposure is the whole game."

Two things to hold: **reveal** and **flag** are the only two moves, and the **cell** is the stateful atom whose exposure — not its contents — is what changes.

---

## The thought stream (with tool retrieval)

### Thought 1 — the board is a grid, not a bag → the 2D container

> "Minesweeper is not a bag of cells; it is a fixed rectangular grid. Every cell is addressed by `(row, col)`, has a bounded set of neighbours (up to 8, fewer on an edge), and the whole thing is sized up front (`rows × cols`). So the board is a 2D structure with geometry, not an unordered collection."

**Clarifying question #1 — "Is the play area a fixed rectangular grid, or something looser?"**

*Observation that birthed it:* every mechanic — neighbour counting, the flood, win detection — depends on a cell's *position and its (up to 8) neighbours*.

**The fork:** an unordered list → you'd search for neighbours on every click; a fixed 2D grid → `board[row][col]` and neighbour offsets `(±1, ±1)` are direct.

🧰 **Retrieve: `list` (2D array) [L2]** — `Board` holds a `Cell[][]`, the container that gives `(row, col)` indexing and turns "the 8 neighbours" into a fixed set of offsets instead of a search.

### Thought 2 — a cell is covered, uncovered, or flagged, not a boolean → state

> "A cell is not `boolean isRevealed`. It is **covered** (hidden), **uncovered** (its number or mine shows), or **flagged** (marked suspected mine). What a click may do depends on the phase: you cannot reveal a flagged cell, you cannot flag an uncovered cell, and only a covered cell can be revealed."

**Clarifying question #2 — "Is a cell a flag, or does it have phases with phase-specific rules?"**

*Observation that birthed it:* the same cell behaves differently per phase — the two verbs **reveal** and **flag** are legal or illegal depending on the current phase.

**The fork:** `boolean revealed` + `boolean flagged` → too weak (both can be true at once, an impossible state); phases → each phase is its own object.

🧰 **Retrieve: State [L4]** — `CellState` interface with `CoveredState` / `UncoveredState` / `FlaggedState`; the `Cell` delegates `reveal()`/`flag()` to its current state. (For a machine-coding round you may collapse this to an **`enum` + guarded transitions [L1]**, but State is the honest tool for phase-specific behaviour.)

### Thought 3 — the number on a cell is derived from its neighbours → store it, don't recompute

> "When I reveal a non-mine cell it shows a number — how many of its (up to 8) neighbours are mines. That number is not entered by the player; it is *derived* from the mine layout. It must be computed once, when mines are placed, and it must not drift afterwards."

**Clarifying question #3 — "Is the adjacency count computed on every reveal, or fixed once?"**

*Observation that birthed it:* the count is a derivable value that many reveals read, and it depends only on the (fixed) mine positions.

**The fork:** recompute per reveal → wasteful, and re-derives the same answer; fix it once → compute and store it on the cell.

🧰 **Retrieve: denormalization [L3]** — each `Cell` stores `adjacentMines`, computed once after mines are placed. You store the derivable value and own its sync: it can only change when the mine layout is (re)placed.

### Thought 4 — an empty cell floods → BFS/DFS traversal

> "Reveal a covered cell with zero adjacent mines and it does not stop there: every connected zero-cell reveals at once, out to the numbered frontier. That is a flood-fill — a graph traversal over the grid, starting at the clicked cell, expanding to zero-neighbours, and stopping at numbered cells."

**Clarifying question #4 — "Does revealing one cell cascade, and if so how far?"**

*Observation that birthed it:* the verb **expand** is not optional — an empty reveal *must* flood, or the player is stuck clicking every blank one by one.

**The fork:** reveal only the clicked cell → wrong; cascade → traverse the connected component of zero-cells, revealing the numbered border as you go.

🧰 **Retrieve: `queue` [L2] (BFS) or `stack` [L2] (DFS)** — the flood-fill engine. Recursion is the implicit-stack (DFS) form, but a large board can overflow the call stack; an explicit `queue` (BFS) or `stack` (DFS) of `(row, col)` is the honest, bounded structure. `Board.reveal` seeds it with the clicked cell and drains it.

### Thought 5 — the game itself ends → a second, game-level state

> "The cells have phases, but so does the whole game: **not started → playing → won / lost**. You lose the moment a mine is revealed; you win when every non-mine cell is uncovered. 'Is it over?' is not a per-cell question, and once over, further reveal/flag are refused."

**Clarifying question #5 — "Does the game as a whole have a lifecycle, distinct from any one cell?"**

*Observation that birthed it:* **lose/win** is a terminal condition on the aggregate, not on a single cell — and it gates every subsequent move.

**The fork:** a `boolean gameOver` → too weak to distinguish won from lost from not-started; phases → each is its own object.

🧰 **Retrieve: State [L4] (again)** — `GameState` with `NotStartedState` / `PlayingState` / `WonState` / `LostState`. This is the *second* State in the design — the cell's phase (covered/uncovered/flagged) and the game's phase (playing/won/lost) are two different axes, which is exactly the reuse the catalog predicts.

### Thought 6 — a move must be undoable → command

> "'Reveal (3,4)' and 'flag (7,1)' are not just method calls; the user wants to **undo/redo** them. A reveal is especially heavy — one click can flood and flip dozens of cells. So a move is an object that can be stored, reversed, and replayed, not a one-way call."

**Clarifying question #6 — "Are moves plain calls, or objects to be undone/redone?"**

*Observation that birthed it:* the verbs **reveal** and **flag** mutate the board, and undo/redo means remembering *what* each move changed.

**The fork:** plain calls → no undo; objects → each move knows its own inverse.

🧰 **Retrieve: Command [L4]** — `RevealCommand` / `FlagCommand` with `execute()` / `undo()`; a history stack in `Game` holds them for undo/redo. Because one reveal floods many cells, its undo is a **macro command [L3]** — a command grouping the per-cell reveals so a single `undo()` reverts the whole flood.

### Thought 7 — the first click must be safe → defer mine placement

> "If mines are fixed before the first click, the player can lose on move one. Standard Minesweeper guarantees the first revealed cell is never a mine. That means the mine layout cannot be fixed until the first reveal happens."

**Clarifying question #7 — "Is the first revealed cell guaranteed safe?"**

*Observation that birthed it:* the hidden truth (mine positions) only needs to exist *after* the first reveal — and only then does the adjacency count (Thought 3) get computed.

**The fork:** place mines at start → the first click may lose; defer to the first reveal → place mines excluding the clicked cell (and its neighbours, so it also shows a number), then compute adjacency.

🧰 **Retrieve: lazy initialization [L3]** — the mine layout is constructed on first *use* (first reveal), not at board construction; `Board.placeMines(excludeRow, excludeCol)` runs once, guarded, and the win/lose clock only starts after it.

### Thought 8 — who owns whom → relationships

> "The board contains cells; the game holds the board; the game *issues* commands; a command *touches* the board. Those are different strengths of 'has-a': a cell dies with its board, but a command is a transient actor that references the board rather than owning it."

**Clarifying question #8 — "Does the part die with the whole?"**

*Observation that birthed it:* the *lifetime test* — if the whole is deleted, does the part go with it?

**The fork:** yes → ownership; no → a looser reference.

🧰 **Retrieve: Composition [N] vs Aggregation [N] (via the lifetime test [L3])** — `Game *-- Board *-- Cell` (composition, owns lifecycle); `Game ..> Command` (a transient actor that reads/writes the board, not an owner).

---

## The collapse: tree → class diagram

```mermaid
classDiagram
    class Cell {
        -int row
        -int col
        -boolean isMine
        -int adjacentMines
        -CellState state
        +reveal() boolean
        +flag() void
    }
    class CellState {
        <<interface>>
        +onReveal(Cell) boolean
        +onFlag(Cell) void
    }
    class CoveredState
    class UncoveredState
    class FlaggedState
    CellState <|.. CoveredState
    CellState <|.. UncoveredState
    CellState <|.. FlaggedState
    Cell o-- CellState

    class Board {
        -Cell[][] cells
        -int rows
        -int cols
        -int mineCount
        +reveal(row, col) boolean
        +flag(row, col) void
        +floodFill(row, col) void
        -placeMines(excludeRow, excludeCol) void
        -countAdjacent(row, col) int
    }
    Board *-- Cell

    class Game {
        -Board board
        -GameState state
        -List~Command~ history
        +reveal(row, col) void
        +flag(row, col) void
        +undo() void
        +redo() void
        +isWon() boolean
        +isLost() boolean
    }
    class GameState {
        <<interface>>
        +onReveal(Game, row, col) void
        +onFlag(Game, row, col) void
    }
    class NotStartedState
    class PlayingState
    class WonState
    class LostState
    GameState <|.. NotStartedState
    GameState <|.. PlayingState
    GameState <|.. WonState
    GameState <|.. LostState
    Game o-- GameState

    class Command {
        <<interface>>
        +execute() void
        +undo() void
    }
    class RevealCommand
    class FlagCommand
    Command <|.. RevealCommand
    Command <|.. FlagCommand
    Game ..> Command
    Game *-- Board
```

---

## Tool-composition summary

| Fork | Tool retrieved | Level | Why *this* tool |
|---|---|---|---|
| the board is a fixed grid | `list` (2D array) | L2 | `(row, col)` indexing + fixed neighbour geometry |
| a cell is covered/uncovered/flagged | **State** | L4 | reveal/flag legality depends on the cell's phase |
| the number is derived from neighbours | **denormalization** | L3 | store the derivable count once and own its sync |
| an empty cell floods | `queue` / `stack` | L2 | BFS/DFS traversal of the zero-cell component |
| the game ends (won/lost) | **State** (2nd) | L4 | a second axis — terminal condition on the whole game |
| moves must undo/redo | **Command** (+ macro command) | L4 / L3 | a move as an object with its own inverse; flood = grouped undo |
| the first click must be safe | **lazy initialization** | L3 | defer the mine layout to the first reveal |
| who owns whom | **Composition vs Aggregation** (lifetime test) | N / L3 | part-dies-with-whole? |

---

## Rote traps to avoid

- ❌ Opening with "we'll use State + Command + a 2D array" before observing *why* (phase-specific reveal/flag legality, undoable moves, positional neighbour geometry).
- ❌ Modeling a cell as `boolean isRevealed` + `boolean isFlagged` — two booleans admit the impossible state (revealed *and* flagged); it is a three-phase state, not two flags.
- ❌ Revealing only the clicked cell — an empty reveal must flood; forgetting the flood-fill is forgetting the **expand** verb.
- ❌ Recomputing the adjacency count on every reveal — it is a derivable value fixed at setup; store it (denormalization) instead of re-deriving.
- ❌ One State axis only — the cell's phase (covered/uncovered/flagged) and the game's phase (playing/won/lost) are two independent state machines; collapsing them into one is the "both are states" trap.
