# Chess — Thought Tree (with LLD-tool retrieval)

🔙 [Back to LLD Problem Solutions](./README.md) · [Back to the tool catalog](../tool-catalog.md)

> **Problem (verbatim, thin)**: "Design a chess game."

---

## Seed — observe, don't abstract

> "Before a single class, what *does* a chess game do? Two players alternate turns on an 8×8 board; each turn one player moves a piece of their own color, and the six piece kinds — king, queen, rook, bishop, knight, pawn — each move by their own rule, until the game must detect **check** (the king is attacked) and **checkmate** (attacked with no legal escape). So the verbs are **move**, **validate move**, and **detect check/checkmate**, and the central object is the **piece** — a closed family of kinds whose distinct move rules share one board and feed one whole-board question."

Three things to hold: **move**/**validate**/**detect** are the verbs, the **piece** is a family of kinds that each move differently, and the **board** is the shared grid that turns six individual rules into one whole-board consequence (check/checkmate).

---

## The thought stream (with tool retrieval)

### Thought 1 — pieces come in six kinds, each with its own move rule → the type hierarchy

> "A king moves one square any direction; a rook slides along a rank or file; a bishop along a diagonal; a queen along either; a knight jumps in an L; a pawn steps forward but captures diagonally. Six kinds, six *different* move rules — so 'piece' is not one thing, it is a closed family of kinds that all sit on the same board and share color/position but move differently."

**Clarifying question #1 — "Do all pieces move alike, or does each kind have its own rule?"**

*Observation that birthed it:* six kinds share position and color but differ in exactly one behaviour — how they move.

**The fork:** one `Piece` with a `switch(pieceType)` → every rule change edits one growing method and the type leaks into the caller; a hierarchy where each kind supplies its own rule → the caller stays type-blind.

🧰 **Retrieve: `abstract class` [L1] + Polymorphism [N] (method overriding)** — `Piece` is abstract, holding `color` and `position`, with abstract `canMove(board, from, to)`; `King/Queen/Rook/Bishop/Knight/Pawn` each override it. Inheritance is justified *because* the subclasses share state and differ only in the move shape they supply.

### Thought 2 — the board is 64 addressed squares → a grid of cells

> "The board is a fixed 8×8 grid of squares, each addressed by (rank, file) — e4, a1, h8. To validate any move the game must constantly answer 'what is on this square' and 'is the path between these two squares clear'. So the board is a *lookup* structure, read on every single move."

**Clarifying question #2 — "How do we address and look up a square?"**

*Observation that birthed it:* "what is on e4" is the most frequent question, and a naive list of pieces answers it in O(n).

**The fork:** a flat `List<Piece>` → every lookup scans all the pieces, and path-clearance becomes a search; a grid → O(1) lookup by coordinate, and path-clearance becomes a walk over cells.

🧰 **Retrieve: `Board` of `Cell`s — a 2D array [L2]** — 64 `Cell`s indexed by (rank, file), each `Cell` holding at most one `Piece`. The board is the shared container both the pieces' rules and the check/checkmate detector read.

### Thought 3 — "is this move legal" is a policy bigger than any one piece → strategy

> "A piece's own shape is not the whole law. A rook 'can' slide to the far rank — but the move is illegal if a piece blocks the path, if the target holds your own piece, if it is not your turn, or if making it leaves your king in check. That *full* legality check is one decision the game applies to every move, and it changes with variants (standard rules, a custom ruleset) without the pieces themselves changing."

**Clarifying question #3 — "Is move-legality one hardcoded method, or a swappable policy?"**

*Observation that birthed it:* legality is more than the piece's shape, and the ruleset is a policy that must vary without editing the pieces.

**The fork:** hardcode the rules into each piece → the whole-board rules (path, turn, king-safety) leak into six classes; a validator the game delegates to → the law lives in one place and is swappable.

🧰 **Retrieve: Strategy [L4]** — `MoveValidator` interface with `isLegal(board, piece, from, to)`; `StandardMoveValidator` implements it by *composing* the piece's intrinsic `canMove` (Thought 1) with the cross-cutting rules (path clear, own-piece, turn, king safety). Swap in a variant validator without touching a single piece.

### Thought 4 — whose turn / check / checkmate / stalemate are phases → state

> "The game is not a pile of booleans. It cycles White-to-move → Black-to-move, and at the end of every move it must re-derive the position's status: ongoing, check, checkmate, or stalemate. What is legal depends on the phase — you cannot move after checkmate, and stalemate ends the game with no winner."

**Clarifying question #4 — "Is the game a flag, or does it have phases with phase-specific rules?"**

*Observation that birthed it:* the game has a lifecycle, and the same object behaves differently per phase.

**The fork:** `boolean isWhiteTurn, isCheck, isOver` → cannot express 'checkmate vs stalemate' or enforce 'no moves after the game ends'; phases → each phase is its own state.

🧰 **Retrieve: State [L4]** — `GameStatus` holds the current `GameState` (`WhiteTurnState` / `BlackTurnState` / `CheckmateState` / `StalemateState`) and delegates to it; the turn states re-derive terminal status after every move. (Check itself is an *attribute* a turn-state carries — the king is under attack but it is still that side's turn — not a separate state.)

### Thought 5 — two sides, a closed color set → player + enum

> "Every piece belongs to one of two colors, and a move may only touch the mover's own color. 'White' and 'black' are a closed, known-up-front set — not open strings — and the game alternates between exactly two players."

**Clarifying question #5 — "Are colors/players open strings, or a closed enumerated set?"**

*Observation that birthed it:* two fixed sides; touching a piece of the wrong color is the most common illegal move.

**The fork:** `String color = "white"` → typos and open values; an enum → the two values are fixed and exhaustively checked.

🧰 **Retrieve: `enum` [L1] (Color) + Association [N]** — `Color { WHITE, BLACK }`; a `Player` holds a `Color` (plus identity/name for a real game), every `Piece` carries the `Color` saying whose side it is on, and the two `Player`s alternate through the `GameStatus`.

### Thought 6 — a move is an event that must be recorded and reversible → command

> "A move is not just 'a piece moved'. To undo, to show history, and to bookkeep castling and en passant (which both depend on *what happened before*), the game must remember moves as first-class objects — a move knows what it did and how to take it back."

**Clarifying question #6 — "Is a move a bare method call, or a stored, reversible object?"**

*Observation that birthed it:* undo/history and the stateful rules (castling, en passant, threefold repetition) all need the *past*, not just the current board.

**The fork:** `board.move(from, to)` that mutates and forgets → no undo, no history, no stateful rules; a `Move` object that `execute()`s and `undo()`s → the past is reconstructable.

🧰 **Retrieve: Command [L4]** — `Move` (a `record` [L1] carrying `from`, `to`, `piece`, `captured`, and castling/en-passant flags) is a command with `execute()` and `undo()`; the game keeps a `List<Move>` history, and castling/en passant read that history.

### Thought 7 — making a piece from its type is construction → factory

> "'Given a piece type and a color, make the right piece' is a *creation* decision that appears in two places — board setup (32 pieces) and pawn promotion (choose a new piece). Scattering `new Queen(...)` couples callers to concrete classes and repeats the type switch."

**Clarifying question #7 — "Where does piece creation live?"**

*Observation that birthed it:* the type→concrete mapping is a repeated switch that should live in exactly one place.

**The fork:** scattered `new` → every caller knows every concrete piece; centralize → one factory owns the type switch.

🧰 **Retrieve: Factory [L4]** — `PieceFactory.create(PieceType, Color)`; the single tolerated place that maps a type to a concrete piece (also the OCP-friendly shape: a new piece kind touches only the factory).

### Thought 8 — check/checkmate is a whole-board consequence enforced by a contract → design by contract

> "After any move, the mover's own king must be safe — that is an *invariant*, and a move that violates it is illegal even if the piece's shape allows it. Checkmate is the same question reversed: the king is attacked *and* no legal move makes it safe. So legality is defined by a postcondition (own king not in check) that the validator must simulate before accepting a move."

**Clarifying question #8 — "Is 'own king not left in check' a rule of the move, or an invariant the move must satisfy?"**

*Observation that birthed it:* 'legal move' and 'king safety' are two different things — the second is a global invariant, not a piece rule.

**The fork:** fold king-safety into each piece's `canMove` → every piece must know the whole board's consequences; state it as a contract → the validator checks the invariant once, uniformly, for every move.

🧰 **Retrieve: Design by Contract [L3]** (precondition / postcondition / invariant) — the `MoveValidator`'s contract: preconditions (source holds a piece of the mover's color, target is not an own piece) and the postcondition (the mover's king is not in check after the move). Checkmate = the king is in check and the contract is unsatisfiable, which `GameStatus` detects by exhausting the validator.

---

## The collapse: tree → class diagram

```mermaid
classDiagram
    class Piece {
        <<abstract>>
        -Color color
        -Cell position
        +canMove(Board, Cell, Cell) boolean
    }
    class King
    class Queen
    class Rook
    class Bishop
    class Knight
    class Pawn
    Piece <|-- King
    Piece <|-- Queen
    Piece <|-- Rook
    Piece <|-- Bishop
    Piece <|-- Knight
    Piece <|-- Pawn

    class Board {
        -Cell[][] cells
        +getCell(rank, file) Cell
        +isPathClear(Cell, Cell) boolean
    }
    class Cell {
        -Piece piece
        +getPiece() Piece
        +isOccupied() boolean
    }
    Board *-- Cell
    Cell o-- Piece

    class MoveValidator {
        <<interface>>
        +isLegal(Board, Piece, Cell, Cell) boolean
    }
    class StandardMoveValidator
    class VariantMoveValidator
    MoveValidator <|.. StandardMoveValidator
    MoveValidator <|.. VariantMoveValidator
    Board ..> MoveValidator

    class GameStatus {
        -GameState state
        +applyMove(Move) void
    }
    class GameState {
        <<interface>>
    }
    class WhiteTurnState
    class BlackTurnState
    class CheckmateState
    class StalemateState
    GameState <|.. WhiteTurnState
    GameState <|.. BlackTurnState
    GameState <|.. CheckmateState
    GameState <|.. StalemateState
    GameStatus o-- GameState

    class Color {
        <<enum>>
        WHITE
        BLACK
    }
    class Player {
        -Color color
        -String name
    }
    Player --> Color
    Piece --> Color

    class Move {
        -Cell from
        -Cell to
        -Piece piece
        -Piece captured
        +execute() void
        +undo() void
    }
    class PieceFactory {
        +create(PieceType, Color) Piece
    }
    PieceFactory ..> Piece

    class Game {
        -Board board
        -Player white
        -Player black
        -GameStatus status
        -MoveValidator validator
        -List~Move~ history
        +makeMove(Cell, Cell) boolean
    }
    Game *-- Board
    Game o-- GameStatus
    Game o-- MoveValidator
    Game *-- Move
    Game o-- Player
```

---

## Tool-composition summary

| Fork | Tool retrieved | Level | Why *this* tool |
|---|---|---|---|
| six kinds, six move rules | `abstract class` + Polymorphism | L1 / N | closed family sharing color/position, differing in the move shape |
| 64 addressed squares | `Board` of `Cell`s (2D array) | L2 | O(1) square lookup; path-clearance becomes a cell walk |
| full legality is a policy | **Strategy** | L4 | one swappable validator composing shape + cross-cutting rules |
| whose turn / check / checkmate / stalemate | **State** | L4 | behavior varies by game phase; terminal phases forbid moves |
| two fixed sides | `enum` (Color) + Association | L1 / N | closed color set; wrong-color is the common illegal move |
| move must be recorded/reversible | **Command** | L4 | `execute`/`undo` powers history, castling, en passant |
| type → concrete piece | **Factory** | L4 | one place owns the type switch (setup + promotion) |
| king-safety is a global rule | **Design by Contract** | L3 | postcondition "own king not in check" enforced uniformly |

---

## Rote traps to avoid

- ❌ Opening with "we'll use Strategy + Factory + State" before observing *why* (swappable legality, centralized piece creation, phase-specific game status).
- ❌ One `Piece` class with a `switch(pieceType)` on `canMove` — that collapses the six kinds into one method that grows with every rule; the hierarchy (or a per-piece strategy) is the honest shape.
- ❌ Treating check/checkmate as piece rules instead of a whole-board invariant — a move that "can" be made but leaves your own king in check is illegal *by contract*, not by the piece's shape.
- ❌ `boolean isWhiteTurn + isCheck + isOver` where the game has real phases — that cannot say "checkmate vs stalemate" or stop moves after the game ends.
- ❌ A `String color` instead of a `Color enum` — two closed sides are an enumerated set, and open strings invite the wrong-color move that a compile-checked type would refuse.
