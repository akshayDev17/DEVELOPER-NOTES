// Problem: ../../../problems/04_board_game_engine.md   (main idea: TEMPLATE METHOD, without inheritance)
//
// WRONG FIRST DESIGN
//
//	One type per game, each with its own copy of the turn loop:
//	print board -> ask player -> validate -> apply -> win? -> draw? -> swap.
//	Or a single Game with `switch g.kind { case connect4: ... }` in every step.
//
// WHY IT HURTS
//
//	The loop is the part that is the SAME, so it is the part that gets copy-pasted.
//	"Add a move log" then has to be added to every game, and a bug fixed in one
//	loop stays alive in the others.
//
// THE FIX IN GO
//
//	Go has no inheritance and no abstract classes, so the template method is built
//	the other way round: Game.Play() owns the loop once, and the steps that vary
//	are an interface (Rules) that Game HOLDS. Same idea as the abstract-class
//	versions in Java/C++/Python, with the hooks passed in instead of overridden.
//
// THE TRAP THIS AVOIDS
//
//	Tempting port: a BaseGame struct with Play(), embedded in TicTacToe, expecting
//	Play() to call TicTacToe's Apply. It will not: embedding is not inheritance, so
//	the embedded BaseGame has no idea which struct embeds it, and its call to
//	b.Apply(...) reaches BaseGame's own (empty) method, never the outer one.
//	Passing the varying part in as an interface value is the idiomatic fix.
//
// FOLLOW-UP
//
//	Gomoku is one new Rules implementation; Game is not edited. The move log lives
//	in Game, so every present and future game gets it, and Replay() works for all.
//	(A per-turn timeout would also go in Play(), once.)
//
// NOTE ON TicTacToe vs Gomoku
//
//	They differ only in size and k. A shared parameterised type is the obvious
//	refactor, but with two cases it is not yet worth it (rule of three).
//
// Run: go run solution.go
package main

import (
	"fmt"
	"strconv"
	"strings"
)

type Result string

const (
	XWins Result = "X_WINS"
	OWins Result = "O_WINS"
	Draw  Result = "DRAW"
)

type Player interface {
	NextMove(board string, mark byte) string
}

// ScriptedPlayer plays a fixed list of moves; it panics if asked for more.
type ScriptedPlayer struct {
	moves []string
	next  int
}

func Scripted(moves ...string) *ScriptedPlayer { return &ScriptedPlayer{moves: moves} }

func (p *ScriptedPlayer) NextMove(string, byte) string {
	if p.next >= len(p.moves) {
		panic("scripted player ran out of moves")
	}
	p.next++
	return p.moves[p.next-1]
}

type Move struct {
	Mark byte
	Text string
}

// Rules is what varies per game.
type Rules interface {
	Reset()
	Render() string
	// Apply returns false for an illegal or malformed move; the board must be unchanged then.
	Apply(move string, mark byte) bool
	HasWon(mark byte) bool
	IsFull() bool
}

// Game is what never varies: the template method.
type Game struct {
	rules Rules
	Log   []Move // accepted moves
}

func NewGame(rules Rules) *Game { return &Game{rules: rules} }

func (g *Game) Play(x, o Player, verbose bool) Result {
	g.rules.Reset()
	g.Log = nil
	mark := byte('X')
	for {
		if verbose {
			fmt.Println(g.rules.Render() + "\n")
		}
		current := x
		if mark == 'O' {
			current = o
		}
		var move string
		for {
			move = current.NextMove(g.rules.Render(), mark)
			if g.rules.Apply(move, mark) {
				break
			}
			if verbose {
				fmt.Printf("  illegal move %q, %c tries again\n", move, mark)
			}
		}
		g.Log = append(g.Log, Move{mark, move})
		if g.rules.HasWon(mark) {
			if verbose {
				fmt.Println(g.rules.Render() + "\n")
			}
			if mark == 'X' {
				return XWins
			}
			return OWins
		}
		if g.rules.IsFull() {
			return Draw
		}
		if mark == 'X' {
			mark = 'O'
		} else {
			mark = 'X'
		}
	}
}

func (g *Game) Replay(log []Move) Result {
	var xs, os []string
	for _, m := range log {
		if m.Mark == 'X' {
			xs = append(xs, m.Text)
		} else {
			os = append(os, m.Text)
		}
	}
	return g.Play(Scripted(xs...), Scripted(os...), false)
}

// ---- helpers shared by grid games ----

type Grid [][]byte

func emptyGrid(rows, cols int) Grid {
	g := make(Grid, rows)
	for r := range g {
		g[r] = []byte(strings.Repeat(".", cols))
	}
	return g
}

func (g Grid) String() string {
	lines := make([]string, len(g))
	for r, row := range g {
		cells := make([]string, len(row))
		for c, cell := range row {
			cells[c] = string(cell)
		}
		lines[r] = strings.Join(cells, " ")
	}
	return strings.Join(lines, "\n")
}

func (g Grid) hasLine(mark byte, k int) bool {
	rows, cols := len(g), len(g[0])
	for r := 0; r < rows; r++ {
		for c := 0; c < cols; c++ {
			for _, d := range [][2]int{{0, 1}, {1, 0}, {1, 1}, {1, -1}} {
				endR, endC := r+d[0]*(k-1), c+d[1]*(k-1)
				if endR < 0 || endR >= rows || endC < 0 || endC >= cols {
					continue
				}
				all := true
				for i := 0; i < k && all; i++ {
					all = g[r+d[0]*i][c+d[1]*i] == mark
				}
				if all {
					return true
				}
			}
		}
	}
	return false
}

func (g Grid) full() bool {
	for _, row := range g {
		if strings.IndexByte(string(row), '.') >= 0 {
			return false
		}
	}
	return true
}

// parseCell turns "row,col" into (row, col); ok is false if malformed or off the board.
func parseCell(move string, rows, cols int) (r, c int, ok bool) {
	parts := strings.Split(move, ",")
	if len(parts) != 2 {
		return 0, 0, false
	}
	r, err1 := strconv.Atoi(strings.TrimSpace(parts[0]))
	c, err2 := strconv.Atoi(strings.TrimSpace(parts[1]))
	if err1 != nil || err2 != nil || r < 0 || r >= rows || c < 0 || c >= cols {
		return 0, 0, false
	}
	return r, c, true
}

// ---- the games: each is just Rules ----

type TicTacToe struct{ grid Grid }

func (t *TicTacToe) Reset()             { t.grid = emptyGrid(3, 3) }
func (t *TicTacToe) Render() string     { return t.grid.String() }
func (t *TicTacToe) HasWon(m byte) bool { return t.grid.hasLine(m, 3) }
func (t *TicTacToe) IsFull() bool       { return t.grid.full() }
func (t *TicTacToe) Apply(move string, mark byte) bool {
	r, c, ok := parseCell(move, 3, 3)
	if !ok || t.grid[r][c] != '.' {
		return false
	}
	t.grid[r][c] = mark
	return true
}

const (
	c4Rows = 6
	c4Cols = 7
)

type ConnectFour struct{ grid Grid }

func (c *ConnectFour) Reset()             { c.grid = emptyGrid(c4Rows, c4Cols) }
func (c *ConnectFour) Render() string     { return c.grid.String() + "\n0 1 2 3 4 5 6" }
func (c *ConnectFour) HasWon(m byte) bool { return c.grid.hasLine(m, 4) }
func (c *ConnectFour) IsFull() bool       { return strings.IndexByte(string(c.grid[0]), '.') < 0 }
func (c *ConnectFour) Apply(move string, mark byte) bool {
	col, err := strconv.Atoi(strings.TrimSpace(move))
	if err != nil || col < 0 || col >= c4Cols {
		return false
	}
	for r := c4Rows - 1; r >= 0; r-- { // the piece falls to the lowest free cell
		if c.grid[r][col] == '.' {
			c.grid[r][col] = mark
			return true
		}
	}
	return false // column full
}

// ---- follow-up: a whole new game, Game is not edited ----

const (
	gomokuSize = 15
	gomokuK    = 5
)

type Gomoku struct{ grid Grid }

func (g *Gomoku) Reset()             { g.grid = emptyGrid(gomokuSize, gomokuSize) }
func (g *Gomoku) Render() string     { return g.grid.String() }
func (g *Gomoku) HasWon(m byte) bool { return g.grid.hasLine(m, gomokuK) }
func (g *Gomoku) IsFull() bool       { return g.grid.full() }
func (g *Gomoku) Apply(move string, mark byte) bool {
	r, c, ok := parseCell(move, gomokuSize, gomokuSize)
	if !ok || g.grid[r][c] != '.' {
		return false
	}
	g.grid[r][c] = mark
	return true
}

func check(condition bool, message string) {
	if !condition {
		panic("check failed: " + message)
	}
}

func main() {
	// Tic-Tac-Toe: X wins on the anti-diagonal; O makes two bad moves first
	ttt := NewGame(&TicTacToe{})
	check(ttt.Play(Scripted("1,1", "0,2", "2,0"), Scripted("abc", "1,1", "0,0", "2,2"), true) == XWins, "ttt win")

	// draw
	check(NewGame(&TicTacToe{}).Play(
		Scripted("0,0", "0,2", "1,0", "2,1", "2,2"),
		Scripted("0,1", "1,1", "1,2", "2,0"), false) == Draw, "ttt draw")

	// Connect Four: X stacks column 0; O's first move is out of range
	c4 := NewGame(&ConnectFour{})
	check(c4.Play(Scripted("0", "0", "0", "0"), Scripted("9", "1", "1", "1"), false) == XWins, "c4 win")

	// follow-up: Gomoku, five in a row on row 7
	gomoku := NewGame(&Gomoku{})
	check(gomoku.Play(
		Scripted("7,0", "7,1", "7,2", "7,3", "7,4"),
		Scripted("0,0", "0,1", "0,2", "0,3"), false) == XWins, "gomoku win")

	// follow-up: the move log replays in every game
	check(len(ttt.Log) == 5, "3 X moves + 2 accepted O moves")
	check(ttt.Log[0] == Move{'X', "1,1"}, "first logged move")
	check(NewGame(&TicTacToe{}).Replay(ttt.Log) == XWins, "replay ttt")
	check(NewGame(&ConnectFour{}).Replay(c4.Log) == XWins, "replay c4")
	check(NewGame(&Gomoku{}).Replay(gomoku.Log) == XWins, "replay gomoku")

	fmt.Println("04_board_game_engine: all checks passed")
}
