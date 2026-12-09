/*
 * Problem: ../../../problems/04_board_game_engine.md   (main idea: ABSTRACT CLASS / TEMPLATE METHOD)
 *
 * WRONG FIRST DESIGN
 *   One class per game, each with its own copy of the turn loop:
 *     print board -> ask player -> validate -> apply -> win? -> draw? -> swap.
 *   Or a single Game class with `if (kind == CONNECT4)` in every step.
 *
 * WHY IT HURTS
 *   The loop is the part that is the SAME, so it is the part that gets copy-pasted.
 *   "Add a move log" then has to be added to every game, and a bug fixed in one
 *   loop stays alive in the others.
 *
 * THE FIX
 *   Game.play() owns the loop once and is final (the template method). A game
 *   supplies only what varies: reset, render, apply, hasWon, isFull.
 *   Inheritance is used for the SKELETON only. Players are separate objects that
 *   are passed in (composition), not subclasses.
 *
 * FOLLOW-UP
 *   Gomoku is one new subclass; Game is not edited. The move log lives in Game, so
 *   every present and future game gets it, and replay() works for all of them.
 *   (A per-turn timeout would also go in play(), once.)
 *
 * NOTE ON TicTacToe vs Gomoku
 *   They differ only in size and k. A shared parameterised class is the obvious
 *   refactor, but with two cases it is not yet worth it (rule of three).
 *
 * Run:  javac Main.java && java Main
 */
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Iterator;
import java.util.List;

enum Result { X_WINS, O_WINS, DRAW }

interface Player {
    String nextMove(String board, char mark);
}

class ScriptedPlayer implements Player {
    private final Iterator<String> moves;

    ScriptedPlayer(List<String> moves) { this.moves = moves.iterator(); }

    public String nextMove(String board, char mark) {
        if (!moves.hasNext()) throw new IllegalStateException("scripted player ran out of moves");
        return moves.next();
    }
}

record Move(char mark, String text) { }

abstract class Game {
    final List<Move> log = new ArrayList<>();          // accepted moves

    // ---- what varies per game ----
    abstract void reset();
    abstract String render();
    /** Return false for an illegal or malformed move; the board must be unchanged then. */
    abstract boolean apply(String move, char mark);
    abstract boolean hasWon(char mark);
    abstract boolean isFull();

    // ---- what never varies: the template method ----
    final Result play(Player x, Player o, boolean verbose) {
        reset();
        log.clear();
        char mark = 'X';
        while (true) {
            if (verbose) System.out.println(render() + "\n");
            Player current = (mark == 'X') ? x : o;
            String move;
            while (true) {
                move = current.nextMove(render(), mark);
                if (apply(move, mark)) break;
                if (verbose) System.out.println("  illegal move '" + move + "', " + mark + " tries again");
            }
            log.add(new Move(mark, move));
            if (hasWon(mark)) {
                if (verbose) System.out.println(render() + "\n");
                return mark == 'X' ? Result.X_WINS : Result.O_WINS;
            }
            if (isFull()) return Result.DRAW;
            mark = (mark == 'X') ? 'O' : 'X';
        }
    }

    final Result replay(List<Move> moves) {
        return play(new ScriptedPlayer(textOf(moves, 'X')), new ScriptedPlayer(textOf(moves, 'O')), false);
    }

    private static List<String> textOf(List<Move> moves, char mark) {
        return moves.stream().filter(m -> m.mark() == mark).map(Move::text).toList();
    }

    // ---- helpers shared by grid games ----
    static char[][] emptyGrid(int rows, int cols) {
        char[][] grid = new char[rows][cols];
        for (char[] row : grid) Arrays.fill(row, '.');
        return grid;
    }

    static String show(char[][] grid) {
        StringBuilder out = new StringBuilder();
        for (int r = 0; r < grid.length; r++) {
            if (r > 0) out.append("\n");
            for (int c = 0; c < grid[r].length; c++) out.append(c > 0 ? " " : "").append(grid[r][c]);
        }
        return out.toString();
    }

    static boolean hasLine(char[][] grid, char mark, int k) {
        int rows = grid.length, cols = grid[0].length;
        int[][] directions = {{0, 1}, {1, 0}, {1, 1}, {1, -1}};
        for (int r = 0; r < rows; r++) {
            for (int c = 0; c < cols; c++) {
                for (int[] d : directions) {
                    int endR = r + d[0] * (k - 1), endC = c + d[1] * (k - 1);
                    if (endR < 0 || endR >= rows || endC < 0 || endC >= cols) continue;
                    boolean all = true;
                    for (int i = 0; i < k && all; i++) all = grid[r + d[0] * i][c + d[1] * i] == mark;
                    if (all) return true;
                }
            }
        }
        return false;
    }

    /** "row,col" -> {row, col}, or null if malformed or off the board. */
    static int[] parseCell(String move, int rows, int cols) {
        String[] parts = move.split(",");
        if (parts.length != 2) return null;
        try {
            int r = Integer.parseInt(parts[0].trim()), c = Integer.parseInt(parts[1].trim());
            return (r >= 0 && r < rows && c >= 0 && c < cols) ? new int[]{r, c} : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    static boolean full(char[][] grid) {
        for (char[] row : grid) for (char cell : row) if (cell == '.') return false;
        return true;
    }
}

class TicTacToe extends Game {
    private char[][] grid;

    void reset() { grid = emptyGrid(3, 3); }
    String render() { return show(grid); }

    boolean apply(String move, char mark) {
        int[] cell = parseCell(move, 3, 3);
        if (cell == null || grid[cell[0]][cell[1]] != '.') return false;
        grid[cell[0]][cell[1]] = mark;
        return true;
    }

    boolean hasWon(char mark) { return hasLine(grid, mark, 3); }
    boolean isFull() { return full(grid); }
}

class ConnectFour extends Game {
    private static final int ROWS = 6, COLS = 7;
    private char[][] grid;

    void reset() { grid = emptyGrid(ROWS, COLS); }
    String render() { return show(grid) + "\n0 1 2 3 4 5 6"; }

    boolean apply(String move, char mark) {
        int col;
        try { col = Integer.parseInt(move.trim()); } catch (NumberFormatException e) { return false; }
        if (col < 0 || col >= COLS) return false;
        for (int r = ROWS - 1; r >= 0; r--) {              // the piece falls to the lowest free cell
            if (grid[r][col] == '.') { grid[r][col] = mark; return true; }
        }
        return false;                                       // column full
    }

    boolean hasWon(char mark) { return hasLine(grid, mark, 4); }
    boolean isFull() {
        for (char cell : grid[0]) if (cell == '.') return false;
        return true;
    }
}

// ---- follow-up: a whole new game, Game is not edited ----
class Gomoku extends Game {
    private static final int SIZE = 15, K = 5;
    private char[][] grid;

    void reset() { grid = emptyGrid(SIZE, SIZE); }
    String render() { return show(grid); }

    boolean apply(String move, char mark) {
        int[] cell = parseCell(move, SIZE, SIZE);
        if (cell == null || grid[cell[0]][cell[1]] != '.') return false;
        grid[cell[0]][cell[1]] = mark;
        return true;
    }

    boolean hasWon(char mark) { return hasLine(grid, mark, K); }
    boolean isFull() { return full(grid); }
}

public class Main {
    static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    static Player scripted(String... moves) { return new ScriptedPlayer(List.of(moves)); }

    public static void main(String[] args) {
        // Tic-Tac-Toe: X wins on the anti-diagonal; O makes two bad moves first
        TicTacToe ttt = new TicTacToe();
        check(ttt.play(scripted("1,1", "0,2", "2,0"), scripted("abc", "1,1", "0,0", "2,2"), true) == Result.X_WINS, "ttt win");

        // draw
        check(new TicTacToe().play(scripted("0,0", "0,2", "1,0", "2,1", "2,2"),
                scripted("0,1", "1,1", "1,2", "2,0"), false) == Result.DRAW, "ttt draw");

        // Connect Four: X stacks column 0; O's first move is out of range
        ConnectFour c4 = new ConnectFour();
        check(c4.play(scripted("0", "0", "0", "0"), scripted("9", "1", "1", "1"), false) == Result.X_WINS, "c4 win");

        // follow-up: Gomoku, five in a row on row 7
        Gomoku gomoku = new Gomoku();
        check(gomoku.play(scripted("7,0", "7,1", "7,2", "7,3", "7,4"),
                scripted("0,0", "0,1", "0,2", "0,3"), false) == Result.X_WINS, "gomoku win");

        // follow-up: the move log replays in every game
        check(ttt.log.size() == 5, "3 X moves + 2 accepted O moves");
        check(ttt.log.get(0).equals(new Move('X', "1,1")), "first logged move");
        check(new TicTacToe().replay(ttt.log) == Result.X_WINS, "replay ttt");
        check(new ConnectFour().replay(c4.log) == Result.X_WINS, "replay c4");
        check(new Gomoku().replay(gomoku.log) == Result.X_WINS, "replay gomoku");

        System.out.println("04_board_game_engine: all checks passed");
    }
}
