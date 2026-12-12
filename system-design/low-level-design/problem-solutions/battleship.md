# Battleship — Thought Tree (with LLD-tool retrieval)

🔙 [Back to LLD Problem Solutions](./README.md) · [Back to the tool catalog](../tool-catalog.md)

> **Problem (verbatim, thin)**: "Design the Battleship game."

---

## Seed — observe, don't abstract

> "Before any class, what *is* Battleship? Two players each own a grid; each **secretly places a fleet** of ships of different lengths onto it; then they take turns **guessing a coordinate** on the opponent's grid; every guess is **marked** as a hit (a ship cell was struck) or a miss (empty water); when every cell of one ship is hit it is **sunk**, and the first player to **sink the whole enemy fleet** wins. So the verbs are **place the fleet**, **guess a coordinate**, **mark hit/miss/sunk**, and **declare a winner** — and the central object is the **cell**, a stateful square that is hidden until a guess flips it to hit or missed."

Two things to hold: the verbs are **place / guess / mark / declare**, and the **cell** is the stateful atom everything else is built from.

---

## The thought stream (with tool retrieval)

### Thought 1 — the board is a grid of cells → a 2D array

> "A player's board is a fixed rectangle of squares, each named by a `(row, column)` pair. A ship *occupies* a run of adjacent cells, and a guess *names* one cell. So the board is not a bag of cells — it is an indexed 2D structure where 'is (3,5) inside the board?' and 'what cell is at (3,5)?' are constant-time questions."

**Clarifying question #1 — "How do we hold the board's cells?"**

*Observation that birthed it:* the board is a fixed-size, position-indexed surface — you reach a cell *by its coordinate*, not by searching.

**The fork:** a flat list or keyed map → every lookup scans or hashes; a **2D array** → the coordinate *is* the index.

🧰 **Retrieve: 2D array (Grid) [L2]** — `Cell[][] grid` sized `ROWS × COLS`; `grid[row][col]` is the cell at that coordinate. The structure *is* the indexing, so "is this coordinate on the board" is a bounds check, not a search.

### Thought 2 — ships come in kinds that differ only in length → a closed hierarchy

> "A `Carrier` is 5 cells, a `Battleship` 4, a `Destroyer` 3, a `Submarine` 3, a `PatrolBoat` 2. They are all 'a ship' — they share a name and a set of occupied cells — but each fixes its own length. The set of kinds is closed and known before the game starts."

**Clarifying question #2 — "What are the ship types, and what differs between them?"**

*Observation that birthed it:* the "same" noun (ship) is secretly a family, and the only thing that varies *between* kinds is length.

**The fork:** an open `String name` + `int length` → nothing stops a caller inventing a "MegaShip, length 99"; a **closed hierarchy** → only the known kinds exist.

🧰 **Retrieve: `abstract class` + `enum` [L1], Inheritance (IS-A) [N]** — `Ship` is an abstract base holding `name`, `length`, and its `List<Cell>`; `Carrier` / `Battleship` / `Destroyer` / `Submarine` / `PatrolBoat` extend it and fix their length. Inheritance is justified *because* the subtypes share everything except the length they pin down.

### Thought 3 — "place the fleet" is a policy → strategy

> "'Place the fleet' is not one rule. It could be *random* (shuffle ships onto free cells), *manual* (a human drags each ship), or *a fixed tournament layout*. That rule is an algorithm, and the board should not care which one fills it."

**Clarifying question #3 — "Is fleet placement fixed, or must it vary?"**

*Observation that birthed it:* "place" is a policy that differs by mode (AI vs human vs replay) and will change over time.

**The fork:** hardcode it → brittle, one mode only; make it swappable → an interface with pluggable implementations.

🧰 **Retrieve: Strategy [L4]** — `PlacementStrategy` interface with `RandomPlacementStrategy` / `ManualPlacementStrategy`. A family of swappable placement algorithms behind one interface, picked at runtime.

### Thought 4 — a cell is not a boolean → state

> "A cell is not `hit: true/false`. It is `EMPTY` (hidden, a ship may sit on it), then a guess makes it `HIT` (a ship cell was struck) or `MISS` (empty water). Each phase allows different actions: only an `EMPTY` cell can be shot, and a `HIT`/`MISS` cell must refuse a second shot. And 'sunk' is *not* a cell state — it is a ship-level condition reached when every one of a ship's cells is `HIT`."

**Clarifying question #4 — "Is a cell a flag, or does it have phases with phase-specific rules?"**

*Observation that birthed it:* the cell has a small lifecycle — hidden → revealed-as-hit or revealed-as-miss — and what is legal depends on the phase.

**The fork:** `boolean isHit` → too weak (can't express EMPTY vs MISS, and lets you re-shoot a cell); phases → each phase is its own state.

🧰 **Retrieve: State [L4]** — `Cell` holds a `CellState` (interface) and delegates to `EmptyState` / `HitState` / `MissState`. `Ship.isSunk()` then derives SUNK from the ship's own cells, because sunk-ness belongs to the ship, not to any single cell.

### Thought 5 — a guess is a coordinate, and it must be validated → a value object checked at the boundary

> "A guess like `B7` is a `(row, column)` pair. Two raw `int`s carry no rules — nothing stops `(99, -4)`. Before the guess ever touches a `Cell`, it must be checked for being on the board and not already targeted."

**Clarifying question #5 — "Is a guess two loose ints, or a value with its own invariants?"**

*Observation that birthed it:* a coordinate is a small, self-contained value that must never be constructible out of range.

**The fork:** pass `int row, int col` everywhere → every method re-validates, and a bad pair slips through; an **immutable coordinate** validated once → the invariant lives in one place.

🧰 **Retrieve: `record` [L1] + validation at the boundary [L3]** — `Coordinate` is an immutable `(row, col)` carrier; the board's `receiveShot(Coordinate)` (or the `Coordinate` factory) rejects out-of-bounds and repeat shots *at the edge*, before any cell changes state.

### Thought 6 — the game itself has phases → state (a second axis)

> "The whole game is also not one thing. It is `PLACEMENT` (both players set ships) → `IN_PLAY` (they alternate guesses) → `GAME_OVER` (one fleet is sunk). A guess during `PLACEMENT` is illegal; after `GAME_OVER` there is nothing left to shoot."

**Clarifying question #6 — "Is the game a boolean, or does it have phases with phase-specific rules?"**

*Observation that birthed it:* the game has a lifecycle, and the legal verbs differ per phase — the same shape as Thought 4, but a *different* object.

**The fork:** a `boolean gameOver` + scattered `if` checks → fragile; phases → each phase is its own state.

🧰 **Retrieve: State [L4] (again)** — `Game` holds a `GameState` (interface) and delegates to `PlacementState` / `PlayingState` / `GameOverState`. Note this is the *second* State in the design — the tool is reused on a different axis, which is exactly what the catalog predicts.

### Thought 7 — who owns whom → relationships

> "The board contains ships and cells; a ship *occupies* cells; the board *uses* a placement strategy. Those are different strengths of 'has-a': a cell dies with its board, but a strategy outlives it."

**Clarifying question #7 — "Does the part die with the whole?"**

*Observation that birthed it:* the *lifetime test* — if the whole is deleted, does the part go with it?

**The fork:** yes → ownership; no → a looser reference.

🧰 **Retrieve: Composition [N] vs Aggregation [N] (via the lifetime test [L3])** — `Board *-- Cell` and `Board *-- Ship` (composition, owns lifecycle); `Ship o-- Cell` (the cell outlives the ship that occupied it, and is still on the board after the ship is sunk); `Board o-- PlacementStrategy` (aggregation, outlives).

### Thought 8 — when a ship sinks, who needs to know → observer

> "A hit that sinks a ship must be announced to the player, the opponent, the UI, the scoreboard. The board must not know any of them, and they must not know each other — one event, many listeners."

**Clarifying question #8 — "Does the board call its observers directly, or publish events?"**

*Observation that birthed it:* the outcome of a shot is one-to-many and the listeners are decoupled from the board.

**The fork:** the board calls the UI directly → every new consumer edits the board; a **subscription model** → publish an event, subscribers receive it.

🧰 **Retrieve: Observer [L4]** — a `GameEvent` (`SHIP_SUNK`, `GAME_OVER`) and a `GameListener` interface; the `Game`/`Board` publishes to listeners known only by interface.

---

## The collapse: tree → class diagram

```mermaid
classDiagram
    class Board {
        -Cell[][] grid
        -List~Ship~ ships
        -PlacementStrategy placement
        +place(Ship, Coordinate) boolean
        +receiveShot(Coordinate) ShotResult
        +allShipsSunk() boolean
    }
    class Cell {
        -Coordinate coordinate
        -Ship ship
        -CellState state
        +shoot() ShotResult
    }
    class CellState {
        <<interface>>
        +onShoot(Cell) ShotResult
    }
    class EmptyState
    class HitState
    class MissState
    CellState <|.. EmptyState
    CellState <|.. HitState
    CellState <|.. MissState
    Cell o-- CellState
    Board *-- Cell

    class Ship {
        <<abstract>>
        -String name
        -int length
        -List~Cell~ cells
        +isSunk() boolean
    }
    class Carrier
    class Battleship
    class Destroyer
    class Submarine
    class PatrolBoat
    Ship <|-- Carrier
    Ship <|-- Battleship
    Ship <|-- Destroyer
    Ship <|-- Submarine
    Ship <|-- PatrolBoat
    Board *-- Ship
    Ship o-- Cell : occupies

    class Coordinate {
        -int row
        -int column
    }

    class PlacementStrategy {
        <<interface>>
        +placeFleet(Board, List~Ship~) void
    }
    class RandomPlacementStrategy
    class ManualPlacementStrategy
    PlacementStrategy <|.. RandomPlacementStrategy
    PlacementStrategy <|.. ManualPlacementStrategy
    Board o-- PlacementStrategy

    class Game {
        -Board playerBoard
        -Board opponentBoard
        -GameState state
        -List~GameListener~ listeners
        +shoot(Coordinate) void
        +notify(GameEvent) void
    }
    class GameState {
        <<interface>>
    }
    class PlacementState
    class PlayingState
    class GameOverState
    GameState <|.. PlacementState
    GameState <|.. PlayingState
    GameState <|.. GameOverState
    Game o-- GameState

    class GameListener {
        <<interface>>
        +onEvent(GameEvent) void
    }
    Game o-- GameListener : notifies
```

---

## Tool-composition summary

| Fork | Tool retrieved | Level | Why *this* tool |
|---|---|---|---|
| the board is an indexed surface of squares | **2D array (Grid)** | L2 | the coordinate *is* the index; lookup is O(1) |
| ships differ only in length | `abstract class` + `enum`, Inheritance | L1 / N | closed family sharing everything but length |
| fleet placement is a policy | **Strategy** | L4 | swappable placement algorithm behind one interface |
| a cell has phases | **State** | L4 | legal actions differ per phase; SUNK is ship-level, not cell-level |
| a guess is a coordinate | `record` + validation at the boundary | L1 / L3 | immutable value, checked once at the edge |
| the game has phases | **State** (2nd) | L4 | second independent lifecycle axis |
| who owns whom | **Composition vs Aggregation** (lifetime test) | N / L3 | part-dies-with-whole? |
| a sink must reach many listeners | **Observer** | L4 | decoupled one-to-many event delivery |

---

## Rote traps to avoid

- ❌ Opening with "we'll use State + Strategy + Observer" before observing *why* (a cell flips hidden→hit/miss, placement is a swappable policy, a sink fans out to many listeners).
- ❌ Modeling a cell as `boolean isHit` — it cannot express `EMPTY` vs `MISS`, and it lets a player shoot the same square twice.
- ❌ Making `SUNK` a cell state — sunk-ness is a *ship*-level condition (every cell `HIT`); a single cell can never be "sunk".
- ❌ Passing a guess as two raw `int`s — an out-of-bounds or repeat coordinate has no home until a `Coordinate` value is validated at the boundary.
- ❌ A `boolean gameOver` for the game's own lifecycle — it cannot distinguish "still placing ships" from "mid-game" from "over", so phase-specific rules leak into `if` checks.

(End of file)
