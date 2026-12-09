"""Problem: ../../../problems/04_board_game_engine.md   (main idea: ABSTRACT CLASS / TEMPLATE METHOD)

WRONG FIRST DESIGN
    One class per game, each with its own copy of the turn loop:
        print board -> ask player -> validate -> apply -> win? -> draw? -> swap.
    Or a single Game class with `if self.kind == "connect4": ...` in every step.

WHY IT HURTS
    The loop is the part that is the SAME, so it is the part that gets copy-pasted.
    "Add a move log" then has to be added to every game, and a bug fixed in one
    loop stays alive in the others.

THE FIX
    Game.play() owns the loop once (the template method). A game supplies only
    what actually varies: reset, render, apply, has_won, is_full.
    Inheritance is used for the SKELETON only. Players are separate objects that
    are passed in (composition), not subclasses.

FOLLOW-UP
    Gomoku is one new subclass; Game is not edited. The move log lives in Game,
    so every present and future game gets it, and replay() works for all of them.
    (A per-turn timeout would also go in play(), once.)

NOTE ON TicTacToe vs Gomoku
    They differ only in size and k. A shared parameterised class is the obvious
    refactor, but with two cases it is not yet worth it (rule of three).
"""
from __future__ import annotations

from abc import ABC, abstractmethod
from enum import Enum
from typing import Protocol


class Result(Enum):
    X_WINS = "X_WINS"
    O_WINS = "O_WINS"
    DRAW = "DRAW"


class Player(Protocol):
    def next_move(self, board: str, mark: str) -> str: ...


class ScriptedPlayer:
    def __init__(self, moves: list[str]) -> None:
        self._moves = iter(moves)

    def next_move(self, board: str, mark: str) -> str:
        try:
            return next(self._moves)
        except StopIteration:
            raise RuntimeError("scripted player ran out of moves") from None


class ConsolePlayer:
    def next_move(self, board: str, mark: str) -> str:
        return input(f"{mark} move: ")


class Game(ABC):
    def __init__(self) -> None:
        self.log: list[tuple[str, str]] = []          # accepted moves: (mark, move)

    # ---- what varies per game ----
    @abstractmethod
    def reset(self) -> None: ...
    @abstractmethod
    def render(self) -> str: ...
    @abstractmethod
    def apply(self, move: str, mark: str) -> bool:
        """Return False for an illegal or malformed move; the board must be unchanged then."""
    @abstractmethod
    def has_won(self, mark: str) -> bool: ...
    @abstractmethod
    def is_full(self) -> bool: ...

    # ---- what never varies: the template method ----
    def play(self, x: Player, o: Player, verbose: bool = True) -> Result:
        self.reset()
        self.log.clear()
        players = {"X": x, "O": o}
        mark = "X"
        while True:
            if verbose:
                print(self.render(), "\n")
            while True:
                move = players[mark].next_move(self.render(), mark)
                if self.apply(move, mark):
                    break
                if verbose:
                    print(f"  illegal move {move!r}, {mark} tries again")
            self.log.append((mark, move))
            if self.has_won(mark):
                if verbose:
                    print(self.render(), "\n")
                return Result.X_WINS if mark == "X" else Result.O_WINS
            if self.is_full():
                return Result.DRAW
            mark = "O" if mark == "X" else "X"

    def replay(self, log: list[tuple[str, str]]) -> Result:
        xs = ScriptedPlayer([m for mark, m in log if mark == "X"])
        os_ = ScriptedPlayer([m for mark, m in log if mark == "O"])
        return self.play(xs, os_, verbose=False)


def has_line(grid: list[list[str]], mark: str, k: int) -> bool:
    rows, cols = len(grid), len(grid[0])
    for r in range(rows):
        for c in range(cols):
            for dr, dc in ((0, 1), (1, 0), (1, 1), (1, -1)):
                end_r, end_c = r + dr * (k - 1), c + dc * (k - 1)
                if 0 <= end_r < rows and 0 <= end_c < cols:
                    if all(grid[r + dr * i][c + dc * i] == mark for i in range(k)):
                        return True
    return False


def parse_cell(move: str, rows: int, cols: int) -> tuple[int, int] | None:
    try:
        r, c = (int(part) for part in move.split(","))
    except ValueError:
        return None
    return (r, c) if 0 <= r < rows and 0 <= c < cols else None


class TicTacToe(Game):
    def reset(self) -> None:
        self.grid = [["."] * 3 for _ in range(3)]

    def render(self) -> str:
        return "\n".join(" ".join(row) for row in self.grid)

    def apply(self, move: str, mark: str) -> bool:
        cell = parse_cell(move, 3, 3)
        if cell is None or self.grid[cell[0]][cell[1]] != ".":
            return False
        self.grid[cell[0]][cell[1]] = mark
        return True

    def has_won(self, mark: str) -> bool:
        return has_line(self.grid, mark, 3)

    def is_full(self) -> bool:
        return all(c != "." for row in self.grid for c in row)


class ConnectFour(Game):
    ROWS, COLS = 6, 7

    def reset(self) -> None:
        self.grid = [["."] * self.COLS for _ in range(self.ROWS)]

    def render(self) -> str:
        return "\n".join(" ".join(row) for row in self.grid) + "\n" + " ".join(map(str, range(self.COLS)))

    def apply(self, move: str, mark: str) -> bool:
        if not move.isdigit() or int(move) >= self.COLS:
            return False
        col = int(move)
        for r in range(self.ROWS - 1, -1, -1):       # the piece falls to the lowest free cell
            if self.grid[r][col] == ".":
                self.grid[r][col] = mark
                return True
        return False                                  # column full

    def has_won(self, mark: str) -> bool:
        return has_line(self.grid, mark, 4)

    def is_full(self) -> bool:
        return all(c != "." for c in self.grid[0])


# ---- follow-up: a whole new game, Game is not edited ----
class Gomoku(Game):
    SIZE, K = 15, 5

    def reset(self) -> None:
        self.grid = [["."] * self.SIZE for _ in range(self.SIZE)]

    def render(self) -> str:
        return "\n".join(" ".join(row) for row in self.grid)

    def apply(self, move: str, mark: str) -> bool:
        cell = parse_cell(move, self.SIZE, self.SIZE)
        if cell is None or self.grid[cell[0]][cell[1]] != ".":
            return False
        self.grid[cell[0]][cell[1]] = mark
        return True

    def has_won(self, mark: str) -> bool:
        return has_line(self.grid, mark, self.K)

    def is_full(self) -> bool:
        return all(c != "." for row in self.grid for c in row)


if __name__ == "__main__":
    # Tic-Tac-Toe: X wins on the anti-diagonal; O makes two bad moves first
    ttt = TicTacToe()
    result = ttt.play(ScriptedPlayer(["1,1", "0,2", "2,0"]),
                      ScriptedPlayer(["abc", "1,1", "0,0", "2,2"]))
    assert result is Result.X_WINS

    # draw
    assert TicTacToe().play(
        ScriptedPlayer(["0,0", "0,2", "1,0", "2,1", "2,2"]),
        ScriptedPlayer(["0,1", "1,1", "1,2", "2,0"]),
        verbose=False,
    ) is Result.DRAW

    # Connect Four: X stacks column 0; O's first move is out of range
    c4 = ConnectFour()
    assert c4.play(ScriptedPlayer(["0"] * 4), ScriptedPlayer(["9", "1", "1", "1"]), verbose=False) is Result.X_WINS

    # follow-up: Gomoku, five in a row on row 7
    g = Gomoku()
    assert g.play(ScriptedPlayer([f"7,{c}" for c in range(5)]),
                  ScriptedPlayer([f"0,{c}" for c in range(4)]), verbose=False) is Result.X_WINS

    # follow-up: the move log replays in every game
    assert len(ttt.log) == 5                                 # 3 X moves + 2 accepted O moves
    assert ttt.log[0] == ("X", "1,1") and ttt.log[-1] == ("X", "2,0")
    assert TicTacToe().replay(ttt.log) is Result.X_WINS
    assert ConnectFour().replay(c4.log) is Result.X_WINS
    assert Gomoku().replay(g.log) is Result.X_WINS

    print("04_board_game_engine: all checks passed")
