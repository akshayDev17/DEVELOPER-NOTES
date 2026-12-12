/*
COMMAND: turn a request ("block spot A1", "set rate to 300") into an object. Once a request is
an object it can be stored, queued, logged, retried and undone.

Port of ../../java/04_command/Main.java. Go has no exceptions, so a failing command panics and
the invoker/queue recover around it — the Go spelling of Java's RuntimeException.

Before: the console edits the lot directly. Nothing remembers what was done, so there is no undo.
After:  Command{Execute, Undo}; History keeps two stacks (undo, redo); CommandQueue defers

	execution; MacroCommand groups steps and rolls back on failure.

Pitfalls reproduced below, each with a check:
 1. capture the "before" value at EXECUTE time, not when the command is created
 2. a new command after an undo must clear the redo stack
 3. a queue that retries needs idempotent commands (absolute value, not "+10")
 4. one failing command must not kill the queue
 5. a macro that fails half-way must undo what it already did

GO DETAIL
  - Java's Command.of(description, doIt, undoIt) becomes commandOf(...) returning a funcCommand.
    The execute-time capture is still YOUR job: a bare func pair has the same stale-capture
    trap as SetRateStale.
  - Java's `int[] before = new int[1]` holder exists because a Java lambda cannot assign a
    captured local. A Go closure CAN (it captures by reference), so no holder is needed: the
    same command is just a closure that reassigns a captured `previous`.
  - The blocked set is a map[string]bool (Go's set idiom; Java's TreeSet keeps it sorted, but
    the demo only ever checks membership and size).
  - Java's IllegalStateException becomes a panic; recover() plays the try/catch in MacroCommand
    and CommandQueue.

Run:  go run main.go
*/
package main

import (
	"fmt"
)

// Lot is the receiver: the thing commands act on.
type Lot struct {
	blocked   map[string]bool
	rateCents int
}

func newLot() *Lot {
	return &Lot{blocked: map[string]bool{}, rateCents: 100}
}

// Command is the interface every command implements.
type Command interface {
	Execute()
	Undo()
	Describe() string
}

// commandOf builds a Command from two funcs, the Go spelling of Java's Command.of.
type funcCommand struct {
	describe string
	doIt     func()
	undoIt   func()
}

func (c *funcCommand) Execute()         { c.doIt() }
func (c *funcCommand) Undo()            { c.undoIt() }
func (c *funcCommand) Describe() string { return c.describe }

func commandOf(description string, doIt, undoIt func()) Command {
	return &funcCommand{describe: description, doIt: doIt, undoIt: undoIt}
}

// setRateDirect is the Before design: it edits the lot directly. Fine until someone asks "undo that".
func setRateDirect(lot *Lot, cents int) { lot.rateCents = cents }

// SetRate captures the previous value when executed, never earlier.
type SetRate struct {
	lot      *Lot
	newRate  int
	previous int
}

func (c *SetRate) Execute() { c.previous = c.lot.rateCents; c.lot.rateCents = c.newRate }
func (c *SetRate) Undo()    { c.lot.rateCents = c.previous }
func (c *SetRate) Describe() string {
	return fmt.Sprintf("set rate %d", c.newRate)
}

// SetRateStale is the bug: it remembers the old value when the command is BUILT.
type SetRateStale struct {
	lot      *Lot
	newRate  int
	previous int
}

func newSetRateStale(lot *Lot, newRate int) *SetRateStale {
	return &SetRateStale{lot: lot, newRate: newRate, previous: lot.rateCents} // captured at BUILD time
}

func (c *SetRateStale) Execute() { c.lot.rateCents = c.newRate }
func (c *SetRateStale) Undo()    { c.lot.rateCents = c.previous }
func (c *SetRateStale) Describe() string {
	return fmt.Sprintf("set rate %d (stale capture)", c.newRate)
}

// RaiseRate is relative on purpose: "+delta" is NOT idempotent, so a retry applies it twice.
type RaiseRate struct {
	lot   *Lot
	delta int
}

func (c *RaiseRate) Execute() { c.lot.rateCents += c.delta }
func (c *RaiseRate) Undo()    { c.lot.rateCents -= c.delta }
func (c *RaiseRate) Describe() string {
	return fmt.Sprintf("raise rate by %d", c.delta)
}

// BlockSpot undoes only what execute actually did.
type BlockSpot struct {
	lot               *Lot
	spot              string
	wasAlreadyBlocked bool
}

func (c *BlockSpot) Execute() {
	c.wasAlreadyBlocked = c.lot.blocked[c.spot]
	c.lot.blocked[c.spot] = true
}

func (c *BlockSpot) Undo() {
	if !c.wasAlreadyBlocked {
		delete(c.lot.blocked, c.spot) // undo only what execute actually did
	}
}

func (c *BlockSpot) Describe() string { return "block " + c.spot }

// History is the invoker with two stacks. It knows nothing about lots, spots or rates.
type History struct {
	undoStack []Command
	redoStack []Command
}

func (h *History) Run(c Command) {
	c.Execute()
	h.undoStack = append(h.undoStack, c)
	h.redoStack = nil // history branched: the old "future" is gone
}

func (h *History) Undo() bool {
	if len(h.undoStack) == 0 {
		return false
	}
	c := h.undoStack[len(h.undoStack)-1]
	h.undoStack = h.undoStack[:len(h.undoStack)-1]
	c.Undo()
	h.redoStack = append(h.redoStack, c)
	return true
}

func (h *History) Redo() bool {
	if len(h.redoStack) == 0 {
		return false
	}
	c := h.redoStack[len(h.redoStack)-1]
	h.redoStack = h.redoStack[:len(h.redoStack)-1]
	c.Execute() // re-executes: captures "before" again, so redo-after-undo is exact
	h.undoStack = append(h.undoStack, c)
	return true
}

func (h *History) undoDepth() int { return len(h.undoStack) }
func (h *History) redoDepth() int { return len(h.redoStack) }

// MacroCommand is several commands as one undo step. If a step panics, the steps that ran are
// undone before the panic is re-raised.
type MacroCommand struct {
	name     string
	steps    []Command
	executed int
}

func (m *MacroCommand) Execute() {
	m.executed = 0
	defer func() {
		if r := recover(); r != nil {
			m.Undo() // roll back only the steps that ran
			panic(r) // the failure still propagates
		}
	}()
	for _, step := range m.steps {
		step.Execute()
		m.executed++
	}
}

func (m *MacroCommand) Undo() {
	for i := m.executed - 1; i >= 0; i-- {
		m.steps[i].Undo() // reverse order
	}
	m.executed = 0
}

func (m *MacroCommand) Describe() string { return m.name }

// CommandQueue defers execution: producers enqueue, a worker drains. A failure is recorded and
// the queue continues.
type CommandQueue struct {
	pending  []Command
	failures []string
}

func (q *CommandQueue) Submit(c Command) { q.pending = append(q.pending, c) }

func (q *CommandQueue) Drain(h *History) (ok int) {
	for len(q.pending) > 0 {
		c := q.pending[0]
		q.pending = q.pending[1:]
		func() {
			defer func() {
				if r := recover(); r != nil {
					q.failures = append(q.failures, fmt.Sprintf("%s: %v", c.Describe(), r))
				}
			}()
			h.Run(c)
			ok++
		}()
	}
	return ok
}

func check(cond bool, msg string) {
	if !cond {
		panic("ASSERT: " + msg)
	}
}

func main() {
	// ---- before: no way back ----
	plain := newLot()
	setRateDirect(plain, 300)
	check(plain.rateCents == 300, "before: edit works") // ...and the old value is gone

	// ---- undo / redo ----
	lot := newLot()
	history := &History{}
	history.Run(&SetRate{lot: lot, newRate: 200})
	history.Run(&BlockSpot{lot: lot, spot: "A1"})
	history.Run(&SetRate{lot: lot, newRate: 300})
	check(lot.rateCents == 300 && lot.blocked["A1"], "three commands applied")

	check(history.Undo(), "undo succeeds")
	check(lot.rateCents == 200, "undo restores the value from execute time")
	check(history.Undo(), "undo succeeds")
	check(len(lot.blocked) == 0, "undo of block")
	check(history.Redo(), "redo succeeds")
	check(lot.blocked["A1"], "redo of block")

	history.Run(&SetRate{lot: lot, newRate: 999}) // a new command after undo
	check(history.redoDepth() == 0, "new command clears redo: the old future is gone")
	check(!history.Redo(), "nothing to redo")

	for history.Undo() {
	}
	check(lot.rateCents == 100 && len(lot.blocked) == 0, "undoing everything restores the starting state")
	check(!history.Undo(), "undo on empty history is a no-op, not a panic")

	// undo only what execute did: blocking an already-blocked spot must not unblock it on undo
	lot2 := newLot()
	lot2.blocked["B1"] = true
	block := &BlockSpot{lot: lot2, spot: "B1"}
	block.Execute()
	block.Undo()
	check(lot2.blocked["B1"], "undo did not remove a block it never made")

	// ---- pitfall 1: capture at execute time ----
	l1 := newLot()                                                         // rate starts at 100
	built := []Command{newSetRateStale(l1, 200), newSetRateStale(l1, 300)} // both built while rate == 100
	built[0].Execute()
	built[1].Execute()
	built[1].Undo()
	check(l1.rateCents == 100, "stale capture: undo of the 2nd command jumps to 100, not to 200 (bug reproduced)")

	l2 := newLot()
	right := []Command{&SetRate{lot: l2, newRate: 200}, &SetRate{lot: l2, newRate: 300}}
	right[0].Execute()
	right[1].Execute()
	right[1].Undo()
	check(l2.rateCents == 200, "execute-time capture: undo of the 2nd command gives 200")

	// ---- queue: deferred execution, failure isolation, retry ----
	l3 := newLot()
	h3 := &History{}
	queue := &CommandQueue{}
	queue.Submit(&SetRate{lot: l3, newRate: 150})
	queue.Submit(commandOf("boom", func() { panic("device offline") }, func() {}))
	queue.Submit(&BlockSpot{lot: l3, spot: "C1"})
	check(l3.rateCents == 100, "submitted but not run yet: execution is deferred")
	check(queue.Drain(h3) == 2, "two commands succeeded")
	check(len(queue.failures) == 1 && queue.failures[0] == "boom: device offline", "failure recorded; the queue kept going")
	check(l3.rateCents == 150 && l3.blocked["C1"], "later commands still ran")

	// retry: absolute commands are safe to repeat, relative ones are not
	l4 := newLot()
	absolute := &SetRate{lot: l4, newRate: 150}
	absolute.Execute()
	absolute.Execute() // "retry" after a lost acknowledgement
	check(l4.rateCents == 150, "retry of an absolute command is harmless")
	l5 := newLot()
	relative := &RaiseRate{lot: l5, delta: 50}
	relative.Execute()
	relative.Execute()
	check(l5.rateCents == 200, "retry of a relative command applies twice (100 + 50 + 50)")

	// ---- macro: all-or-nothing ----
	l6 := newLot()
	opening := &MacroCommand{name: "open for the weekend", steps: []Command{
		&SetRate{lot: l6, newRate: 500},
		&BlockSpot{lot: l6, spot: "D1"},
		&BlockSpot{lot: l6, spot: "D2"},
	}}
	h6 := &History{}
	h6.Run(opening)
	check(l6.rateCents == 500 && len(l6.blocked) == 2, "macro applied")
	check(h6.Undo(), "macro undo succeeds")
	check(l6.rateCents == 100 && len(l6.blocked) == 0, "one undo reverts the whole macro, in reverse order")

	l7 := newLot()
	broken := &MacroCommand{name: "half-failing", steps: []Command{
		&SetRate{lot: l7, newRate: 700},
		&BlockSpot{lot: l7, spot: "E1"},
		commandOf("fail", func() { panic("gate stuck") }, func() {}),
	}}
	threw := false
	func() {
		defer func() {
			if recover() != nil {
				threw = true
			}
		}()
		broken.Execute()
	}()
	check(threw, "the failure still propagates")
	check(l7.rateCents == 100 && len(l7.blocked) == 0, "steps that ran were rolled back")

	// ---- commandOf: a func pair is a command, but the execute-time capture is now YOUR job ----
	l8 := newLot()
	h8 := &History{}
	previous := 0
	h8.Run(commandOf("rate 250",
		func() { previous = l8.rateCents; l8.rateCents = 250 }, // Go closures capture by reference: no int[1] holder
		func() { l8.rateCents = previous }))
	check(l8.rateCents == 250, "closure command executed")
	check(h8.Undo(), "undo succeeds")
	check(l8.rateCents == 100, "closure command undone from the value captured at execute time")

	fmt.Println("04_command: all checks passed")
}
