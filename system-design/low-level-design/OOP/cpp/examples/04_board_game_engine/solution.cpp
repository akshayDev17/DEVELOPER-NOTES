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
 *   Game::play() owns the loop once and is NOT virtual (the "non-virtual
 *   interface" form of the template method: subclasses cannot override the
 *   skeleton). A game supplies only what varies: reset, render, apply, hasWon,
 *   isFull. Inheritance is used for the SKELETON only. Players are separate
 *   objects that are passed in (composition), not subclasses.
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
 * Build: g++ -std=c++17 -Wall -Wextra -o sol solution.cpp && ./sol
 */
#include <iostream>
#include <optional>
#include <stdexcept>
#include <string>
#include <utility>
#include <vector>

enum class Result { X_WINS, O_WINS, DRAW };

class Player {
public:
    virtual ~Player() = default;
    virtual std::string nextMove(const std::string& board, char mark) = 0;
};

class ScriptedPlayer : public Player {
public:
    explicit ScriptedPlayer(std::vector<std::string> moves) : moves_(std::move(moves)) {}
    std::string nextMove(const std::string&, char) override {
        if (next_ >= moves_.size()) throw std::runtime_error("scripted player ran out of moves");
        return moves_[next_++];
    }

private:
    std::vector<std::string> moves_;
    size_t next_ = 0;
};

struct Move {
    char mark;
    std::string text;
    bool operator==(const Move& o) const { return mark == o.mark && text == o.text; }
};

using Grid = std::vector<std::string>;      // one string per row

namespace grid {
Grid empty(int rows, int cols) { return Grid(rows, std::string(cols, '.')); }

std::string show(const Grid& g) {
    std::string out;
    for (size_t r = 0; r < g.size(); r++) {
        if (r) out += "\n";
        for (size_t c = 0; c < g[r].size(); c++) {
            if (c) out += " ";
            out += g[r][c];
        }
    }
    return out;
}

bool hasLine(const Grid& g, char mark, int k) {
    int rows = static_cast<int>(g.size()), cols = static_cast<int>(g[0].size());
    const int dirs[4][2] = {{0, 1}, {1, 0}, {1, 1}, {1, -1}};
    for (int r = 0; r < rows; r++)
        for (int c = 0; c < cols; c++)
            for (const auto& d : dirs) {
                int endR = r + d[0] * (k - 1), endC = c + d[1] * (k - 1);
                if (endR < 0 || endR >= rows || endC < 0 || endC >= cols) continue;
                bool all = true;
                for (int i = 0; i < k && all; i++) all = g[r + d[0] * i][c + d[1] * i] == mark;
                if (all) return true;
            }
    return false;
}

bool full(const Grid& g) {
    for (const auto& row : g)
        if (row.find('.') != std::string::npos) return false;
    return true;
}

// "row,col" -> {row, col}, or nullopt if malformed or off the board.
std::optional<std::pair<int, int>> parseCell(const std::string& move, int rows, int cols) {
    size_t comma = move.find(',');
    if (comma == std::string::npos) return std::nullopt;
    try {
        size_t used1 = 0, used2 = 0;
        std::string a = move.substr(0, comma), b = move.substr(comma + 1);
        int r = std::stoi(a, &used1), c = std::stoi(b, &used2);
        if (used1 != a.size() || used2 != b.size()) return std::nullopt;
        if (r < 0 || r >= rows || c < 0 || c >= cols) return std::nullopt;
        return std::make_pair(r, c);
    } catch (const std::exception&) {
        return std::nullopt;
    }
}
}  // namespace grid

class Game {
public:
    virtual ~Game() = default;

    // ---- what never varies: the template method ----
    Result play(Player& x, Player& o, bool verbose) {
        reset();
        log.clear();
        char mark = 'X';
        while (true) {
            if (verbose) std::cout << render() << "\n\n";
            Player& current = (mark == 'X') ? x : o;
            std::string move;
            while (true) {
                move = current.nextMove(render(), mark);
                if (apply(move, mark)) break;
                if (verbose) std::cout << "  illegal move '" << move << "', " << mark << " tries again\n";
            }
            log.push_back({mark, move});
            if (hasWon(mark)) {
                if (verbose) std::cout << render() << "\n\n";
                return mark == 'X' ? Result::X_WINS : Result::O_WINS;
            }
            if (isFull()) return Result::DRAW;
            mark = (mark == 'X') ? 'O' : 'X';
        }
    }

    Result replay(const std::vector<Move>& moves) {
        std::vector<std::string> xs, os;
        for (const auto& m : moves) (m.mark == 'X' ? xs : os).push_back(m.text);
        ScriptedPlayer px(xs), po(os);
        return play(px, po, false);
    }

    std::vector<Move> log;                  // accepted moves

protected:
    // ---- what varies per game ----
    virtual void reset() = 0;
    virtual std::string render() const = 0;
    // Return false for an illegal or malformed move; the board must be unchanged then.
    virtual bool apply(const std::string& move, char mark) = 0;
    virtual bool hasWon(char mark) const = 0;
    virtual bool isFull() const = 0;
};

class TicTacToe : public Game {
protected:
    void reset() override { g_ = grid::empty(3, 3); }
    std::string render() const override { return grid::show(g_); }
    bool apply(const std::string& move, char mark) override {
        auto cell = grid::parseCell(move, 3, 3);
        if (!cell || g_[cell->first][cell->second] != '.') return false;
        g_[cell->first][cell->second] = mark;
        return true;
    }
    bool hasWon(char mark) const override { return grid::hasLine(g_, mark, 3); }
    bool isFull() const override { return grid::full(g_); }

private:
    Grid g_;
};

class ConnectFour : public Game {
protected:
    void reset() override { g_ = grid::empty(kRows, kCols); }
    std::string render() const override { return grid::show(g_) + "\n0 1 2 3 4 5 6"; }
    bool apply(const std::string& move, char mark) override {
        int col;
        try {
            size_t used = 0;
            col = std::stoi(move, &used);
            if (used != move.size()) return false;
        } catch (const std::exception&) {
            return false;
        }
        if (col < 0 || col >= kCols) return false;
        for (int r = kRows - 1; r >= 0; r--) {          // the piece falls to the lowest free cell
            if (g_[r][col] == '.') { g_[r][col] = mark; return true; }
        }
        return false;                                    // column full
    }
    bool hasWon(char mark) const override { return grid::hasLine(g_, mark, 4); }
    bool isFull() const override { return g_[0].find('.') == std::string::npos; }

private:
    static constexpr int kRows = 6, kCols = 7;
    Grid g_;
};

// ---- follow-up: a whole new game, Game is not edited ----
class Gomoku : public Game {
protected:
    void reset() override { g_ = grid::empty(kSize, kSize); }
    std::string render() const override { return grid::show(g_); }
    bool apply(const std::string& move, char mark) override {
        auto cell = grid::parseCell(move, kSize, kSize);
        if (!cell || g_[cell->first][cell->second] != '.') return false;
        g_[cell->first][cell->second] = mark;
        return true;
    }
    bool hasWon(char mark) const override { return grid::hasLine(g_, mark, kK); }
    bool isFull() const override { return grid::full(g_); }

private:
    static constexpr int kSize = 15, kK = 5;
    Grid g_;
};

static void check(bool condition, const char* message) {
    if (!condition) throw std::runtime_error(std::string("check failed: ") + message);
}

int main() {
    // Tic-Tac-Toe: X wins on the anti-diagonal; O makes two bad moves first
    TicTacToe ttt;
    {
        ScriptedPlayer x({"1,1", "0,2", "2,0"}), o({"abc", "1,1", "0,0", "2,2"});
        check(ttt.play(x, o, true) == Result::X_WINS, "ttt win");
    }
    {   // draw
        TicTacToe game;
        ScriptedPlayer x({"0,0", "0,2", "1,0", "2,1", "2,2"}), o({"0,1", "1,1", "1,2", "2,0"});
        check(game.play(x, o, false) == Result::DRAW, "ttt draw");
    }

    // Connect Four: X stacks column 0; O's first move is out of range
    ConnectFour c4;
    {
        ScriptedPlayer x({"0", "0", "0", "0"}), o({"9", "1", "1", "1"});
        check(c4.play(x, o, false) == Result::X_WINS, "c4 win");
    }

    // follow-up: Gomoku, five in a row on row 7
    Gomoku gomoku;
    {
        ScriptedPlayer x({"7,0", "7,1", "7,2", "7,3", "7,4"}), o({"0,0", "0,1", "0,2", "0,3"});
        check(gomoku.play(x, o, false) == Result::X_WINS, "gomoku win");
    }

    // follow-up: the move log replays in every game
    check(ttt.log.size() == 5, "3 X moves + 2 accepted O moves");
    check((ttt.log[0] == Move{'X', "1,1"}), "first logged move");
    check(TicTacToe().replay(ttt.log) == Result::X_WINS, "replay ttt");
    check(ConnectFour().replay(c4.log) == Result::X_WINS, "replay c4");
    check(Gomoku().replay(gomoku.log) == Result::X_WINS, "replay gomoku");

    std::cout << "04_board_game_engine: all checks passed\n";
}
