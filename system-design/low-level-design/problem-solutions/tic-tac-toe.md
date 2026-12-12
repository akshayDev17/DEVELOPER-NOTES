# Tic-Tac-Toe — Thought Tree (with LLD-tool retrieval)

🔙 [Back to LLD Problem Solutions](./README.md) · [Back to the tool catalog](../tool-catalog.md)

> **Problem (verbatim, thin)**: "Design a tic-tac-toe game."

---

## Seed — observe, don't abstract

> "Before a single class, what *does* a tic-tac-toe game do? Two players alternate: one places an X, the other an O, on a 3×3 grid, and after every move you check whether that move completed a row, column, or diagonal — or whether the board is full with no winner, a draw. So the verbs are **place** (a piece on a cell), **check win** (did the last move finish a line?), and **switch turn** (hand control to the other side). And the central object is the **board** — a small, *stateful* grid of nine cells that starts empty and fills move by move until it ends."

Two things to hold: **place / check-win / switch-turn** are the verbs, and the **board** is the stateful thing.

---

## The thought stream (with tool retrieval)

### Thought 1 — a square is X, O, or empty → a closed set

> "The thing I *place* is not an arbitrary string. It is X or O — and a cell that is still empty is 'nothing'. So the piece is a small, closed, known set, and 'nothing' is a legitimate third value that must be representable."

**Clarifying question #1 — "What are the legal values of a square?"**

*Observation that birthed it:* a square is X, O, or empty — three values, never "Z", never a misspelled string.

**The fork:** an open `String`/`char` (`"X"`, `"O"`, `""`) → a closed `enum { X, O, EMPTY }`.

🧰 **Retrieve: `enum` [L1]** — a closed set of named constants; the compiler rejects anything outside {X, O, EMPTY}, and `EMPTY` makes "no piece yet" first-class instead of `null`.

### Thought 2 — nine cells addressed by (row, col) → the board container

> "Nine cells, addressed by a row and a column, each holding a piece. The board is the one thing that changes every move, and it has to answer two questions directly: is a cell free, and what is on a cell."

**Clarifying question #2 — "How do I hold nine cells so 'read cell' and 'is free' are direct?"**

*Observation that birthed it:* cells are addressed by two coordinates and change one at a time — this is a *container* decision, not a class decision.

**The fork:** a sparse `map` from coordinate → piece (general, but overkill for nine cells) → a fixed 2D array (direct index, fixed size).

🧰 **Retrieve: 2D array / `map` [L2]** — `Piece[3][3]`, a `list` of `list`s indexed directly by `[row][col]`. A coordinate `map` is the answer only if the grid becomes sparse or non-rectangular; for a fixed 3×3 the array is the honest shape.

### Thought 3 — "switch turn" means there is a current player → turn order

> "'Switch turn' is a verb, which means there is a *current player* and a rule for who goes next. With two players that is a simple flip; with N players it is a rotation."

**Clarifying question #3 — "Exactly two players, or could there be N?"**

*Observation that birthed it:* "switch turn" hides a piece of state — a pointer that moves among the players after every move.

**The fork:** a `currentPlayer` reference that flips (sufficient for exactly two) → a `queue` of players you rotate (generalizes to N).

🧰 **Retrieve: `queue` (a `Deque` of players you rotate) [L2]** — `ArrayDeque<Player>`; a move is `pollFirst()`, then `offerLast()` to send the mover to the back. For a fixed two-player game a single `currentPlayer` variable is the leaner honest choice, but the queue is the shape that does not break when a third side appears.

### Thought 4 — the win is checked *after* the move → O(1) through the last cell

> "The win is checked *after* a move, not by scanning the whole board each time. Only the lines through the just-placed cell can have newly completed — its row, its column, and, if it sits on a diagonal, the two diagonals."

**Clarifying question #4 — "Do we rescan the whole board, or check only the lines through the last move?"**

*Observation that birthed it:* a win can only be created by the move that was just made — every other line was already checked and was not a win.

**The fork:** rescan all eight lines every move (re-checks lines that cannot have changed) → check only the last cell's row, column, and diagonals (at most four lines).

🧰 **Retrieve: (no tool — it is an algorithm)** — `Board.hasWon(row, col)` checks the one row, one column, and up to two diagonals through the last cell: at most four lines, O(1) regardless of board size. This is plain logic, not a catalog tool; naming it a pattern (a `WinValidator` hierarchy) would be over-abstraction.

### Thought 5 — a full board with no winner → a second terminal state

> "'Check win' returns true or false, but 'false' is two different things: the game is still going, or it is over with no winner. A full board with no line is a draw — and if I do not represent it, the loop hangs on a full board."

**Clarifying question #5 — "How does a game end — only on a win, or also on a draw?"**

*Observation that birthed it:* the result of a move is a small closed set of outcomes, not a boolean.

**The fork:** `hasWon` as a boolean (a full board with no winner is indistinguishable from 'keep playing') → a result enum (win and draw are distinct terminals).

🧰 **Retrieve: `enum` [L1] (again)** — `GameStatus { ONGOING, X_WINS, O_WINS, DRAW }`, computed by checking the win and then fullness. Same tool as Thought 1, second use: a closed set of *outcomes* instead of a closed set of *pieces*.

### Thought 6 — X and O are not the players → a Player class

> "X and O are not the players — two *sides* play, each with a name and a piece. 'Who just moved?' is a question about a side, not a symbol. And the side outlives any one game: the same person can play again."

**Clarifying question #6 — "Is a player just a piece, or a named side that owns a piece?"**

*Observation that birthed it:* the domain has an actor with identity (a name plus a piece), not just a symbol on the grid.

**The fork:** track only a bare `currentPiece` X/O (loses who-is-who, names, scores) → a `Player` object holding name + piece (the actor is first-class).

🧰 **Retrieve: `Player` class — and the relationship is Aggregation [N] via the lifetime test [L3]** — `Game o-- Player`, because a player outlives a single game (they can start another). Composition would wrongly make the player die with the game.

### Thought 7 — does the win rule vary → Strategy

> "On a fixed 3×3 the win rule is always 'three in a row'. But if the board size or the goal varies — 4×4, four-in-a-row, connect-N — the rule is an algorithm, and the caller should not care which one runs."

**Clarifying question #7 — "Is the win rule fixed at three-in-a-row, or must it vary?"**

*Observation that birthed it:* "what counts as a win" is a policy that can change independently of the board.

**The fork:** hardcode the eight lines of a 3×3 (works today, breaks at 4×4) → a `WinCondition` interface with swappable rules.

🧰 **Retrieve: Strategy [L4]** — a family of win rules behind one `WinCondition` interface (`ThreeInARowCondition`, swappable for an `NInARowCondition`). Only honest if the rule *actually* varies; a fixed 3×3 keeps it as a method on `Board`.

### Thought 8 — who runs the loop → the Game facade

> "Someone must own the fixed sequence: ask the current player for a move, place it, check win or draw, then switch turn — repeat until terminal. If callers each run that loop, they each reimplement the order and one of them will get it wrong (move before check, or switch before check)."

**Clarifying question #8 — "Who owns the sequence place → check → switch?"**

*Observation that birthed it:* the verbs have a fixed order, and that order is the game's only real invariant.

**The fork:** callers drive the loop (the order lives in N places) → one `Game` object owns the loop.

🧰 **Retrieve: Facade [L4]** — `Game` is one simple entry point that runs several collaborators in a fixed order (`move(row, col)` → place → check → advance turn), hiding Board + Players + WinCondition behind one surface.

---

## The collapse: tree → class diagram

```mermaid
classDiagram
    class Piece {
        <<enumeration>>
        X
        O
        EMPTY
    }
    class Player {
        -String name
        -Piece piece
    }
    class Board {
        -Piece[][] cells
        +place(Piece, int row, int col) void
        +hasWon(int row, int col) boolean
        +isFull() boolean
    }
    class Game {
        -Board board
        -Deque~Player~ turnOrder
        -WinCondition winCondition
        +move(int row, int col) GameStatus
        +currentPlayer() Player
        +advanceTurn() void
    }
    class GameStatus {
        <<enumeration>>
        ONGOING
        X_WINS
        O_WINS
        DRAW
    }
    class WinCondition {
        <<interface>>
        +hasWon(Board, int row, int col) boolean
    }
    class ThreeInARowCondition
    WinCondition <|.. ThreeInARowCondition
    Game *-- Board
    Game o-- Player : "turnOrder"
    Game o-- WinCondition
    Game ..> GameStatus
    Board --> Piece
    Player --> Piece
```

---

## Tool-composition summary

| Fork | Tool retrieved | Level | Why *this* tool |
|---|---|---|---|
| a square is X/O/empty | `enum` | L1 | closed set the compiler enforces; `EMPTY` replaces `null` |
| nine cells by (row, col) | 2D array / `map` | L2 | direct O(1) index; fixed 3×3 |
| who goes next | `queue` (`Deque`) | L2 | rotate the mover to the back; generalizes to N |
| win checked after each move | (algorithm — no tool) | — | only the lines through the last cell can newly complete |
| win *or* draw ends it | `enum` (again) | L1 | closed set of outcomes, not a boolean |
| a side vs a symbol | `Player` class + Aggregation (lifetime test) | N / L3 | the actor outlives any one game |
| win rule may vary | **Strategy** | L4 | swappable rule behind `WinCondition` |
| fixed sequence of verbs | **Facade** | L4 | one entry point runs place → check → switch in order |

---

## Rote traps to avoid

- ❌ Opening with "we'll use `enum` + Strategy + Facade" before observing *why* (a closed set of pieces, a swappable win rule, a fixed sequence of verbs).
- ❌ Rescanning the whole board every move instead of noticing only the last move's row, column, and diagonals can have changed.
- ❌ `hasWon` returning a boolean so a full board with no winner is silently treated as "keep playing" — the draw is a distinct terminal state, not the absence of a win.
- ❌ Reaching for Strategy on a fixed 3×3 board where the rule never varies — three-in-a-row stays a method on `Board` until the rule actually changes.
- ❌ Treating X/O as the players — the *player* is a named side that owns a piece and outlives any one game.
