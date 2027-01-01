// Template Method (GoF): a base class owns the ORDER of an algorithm (one final
// method); subclasses supply only the steps that differ. "Don't call us, we'll
// call you": the base calls the subclass.
//
// Full worked example, a board-game turn loop shared by Tic-Tac-Toe / Connect Four
// / Gomoku: ../../../00-oop-foundations/golang/examples/04_board_game_engine/solution.go
// This file uses the parking EXIT GATE: validate -> computeFee -> collect ->
// afterPayment -> open gate.
//
// WRONG FIRST DESIGN
//
//	One function per variant copies the whole gate flow: validate -> computeFee ->
//	collect -> open. Two axes (fee rule x payment method) mean 2 x 2 = 4 copies, and
//	a policy change (e.g. log the plate before opening) is four edits, with one
//	forgotten copy silently skipping the step.
//
// THE FIX
//
//	One ExitFlow struct owns the order and the failure policy in Process(); the
//	varying steps are FUNCTION FIELDS. A variant is an ExitFlow value, not a subclass.
//
// GO DETAIL
//
//	Go has NO inheritance, so there is no "final template method" and no "abstract
//	step" to override. The idiomatic port is a struct holding FUNCTION FIELDS for the
//	varying steps plus one fixed method that calls them in order. That makes the Java
//	file's two solutions collapse into one: its Template Method (subclass ExitFlow)
//	and its Strategy comparison (ConfigurableExit) are the SAME thing in Go -- a fixed
//	skeleton plus injected parts. A hook is a nil-able function field (nil = no-op); a
//	mandatory step is a function that returns an error. The alternative -- an interface
//	held by the struct (like Rules in the board-game example) -- is the right tool when
//	the varying steps share state and belong together; here the steps are independent
//	axes, so function fields decompose them into 2 + 2 parts. Java's pitfall 4 (a base
//	constructor calling an overridable method) cannot occur: Go has no virtual
//	dispatch, so a NewX() function can never reach into an unfinished "subclass".
//
// Run: go run main.go
package main

import (
	"errors"
	"fmt"
	"slices"
)

type Ticket struct {
	plate   string
	minutes int
}

type Receipt struct {
	plate    string
	feeCents int
}

// ---- BEFORE ----
// No template: the ORDER (validate, fee, collect, open) is hard-coded into each
// function. hourlyCash and flatCard are two of the four copies; hourlyCard and
// flatCash are the other two. The `cash`/`card` and `hourly`/`flat` bodies are
// each written twice, and a policy edit is four edits.

func beforeHourlyCash(t Ticket) (Receipt, []string, error) {
	if t.minutes < 0 {
		return Receipt{}, nil, errors.New("negative stay")
	}
	fee := (t.minutes + 59) / 60 * 200
	return Receipt{plate: t.plate, feeCents: fee}, []string{"validated", fmt.Sprintf("cash %d", fee), "gate opens"}, nil
}

func beforeFlatCard(t Ticket) (Receipt, []string, error) {
	if t.minutes < 0 {
		return Receipt{}, nil, errors.New("negative stay")
	}
	fee := 500
	return Receipt{plate: t.plate, feeCents: fee}, []string{"validated", fmt.Sprintf("card %d", fee), "gate opens"}, nil
}

// ---- AFTER ----
// ExitFlow is the Template Method in Go: function fields are the varying steps and
// the fixed Process() owns the order and the failure policy. There is no
// subclassing -- a variant is an ExitFlow value with different function fields.
type ExitFlow struct {
	trace     []string
	feeRule   func(Ticket) int                  // mandatory step (computeFee)
	collector func(int) (string, error)         // mandatory step (collect); an error keeps the gate shut
	after     func(Ticket, int) (string, error) // optional hook; nil = no-op
}

// Process is the template method: it owns the order and the failure policy.
func (e *ExitFlow) Process(t Ticket) (Receipt, error) {
	// invariant step: not overridable -- there are no subclasses to override it
	if t.minutes < 0 {
		return Receipt{}, errors.New("negative stay")
	}
	e.trace = append(e.trace, "validated")

	fee := e.feeRule(t)

	line, err := e.collector(fee) // mandatory step
	if err != nil {
		return Receipt{}, err // the gate stays shut; the hook does not run
	}
	e.trace = append(e.trace, line)

	if e.after != nil { // optional hook; nil = no-op
		line, err := e.after(t, fee)
		if err != nil {
			e.trace = append(e.trace, "hook failed: "+err.Error()) // policy lives here, once: a paid car is not held up by an SMS
		} else if line != "" {
			e.trace = append(e.trace, line)
		}
	}
	e.trace = append(e.trace, "gate opens")
	return Receipt{plate: t.plate, feeCents: fee}, nil
}

// The varying parts, once each. Two fee rules + two collectors = 4 combinations
// with 2 + 2 parts and 0 copies of the skeleton.
func hourlyFee(t Ticket) int { return (t.minutes + 59) / 60 * 200 }
func flatFee(t Ticket) int   { return 500 }

func cashCollect(fee int) (string, error) { return fmt.Sprintf("cash %d", fee), nil }
func cardCollect(fee int) (string, error) { return fmt.Sprintf("card %d", fee), nil }

func smsHook(smsDown bool) func(Ticket, int) (string, error) {
	return func(t Ticket, fee int) (string, error) {
		if smsDown {
			return "", errors.New("sms vendor down")
		}
		return "sms receipt", nil
	}
}

func newExitFlow(feeRule func(Ticket) int, collector func(int) (string, error)) *ExitFlow {
	return &ExitFlow{feeRule: feeRule, collector: collector}
}

// Java pitfall 4: Base's constructor calls init(), and virtual dispatch runs
// Sub.init() before Sub.label is assigned, so it sees null. Go cannot reproduce
// this: there is no virtual dispatch. NewBase builds a *Base, so Base.Init runs --
// it can never reach an "outer" type that embeds Base later.
type Base struct{ log []string }

func NewBase() *Base {
	b := &Base{}
	b.Init() // resolved to Base.Init at compile time
	return b
}

func (b *Base) Init() { b.log = append(b.log, "base init") }

type Sub struct {
	Base  // reuse Base.Init, but it is NOT an override
	label string
}

func NewSub() *Sub {
	s := &Sub{}
	s.Init() // still Base.Init: static dispatch, so label is never read too early
	s.label = "ready"
	return s
}

func check(condition bool, message string) {
	if !condition {
		panic("check failed: " + message)
	}
}

func main() {
	ninety := Ticket{plate: "KA-01", minutes: 90}

	// ---- BEFORE: the flow is copied per variant ----
	r, trace, err := beforeHourlyCash(ninety)
	check(err == nil && r.feeCents == 400 && slices.Equal(trace, []string{"validated", "cash 400", "gate opens"}),
		"before: hourly+cash (order hard-coded in this one variant)")
	r, _, err = beforeFlatCard(ninety)
	check(err == nil && r.feeCents == 500, "before: flat+card (one of three sibling copies)")

	// ---- AFTER: one template owns the order ----
	cash := newExitFlow(hourlyFee, cashCollect)
	receipt, err := cash.Process(ninety)
	check(err == nil && receipt.feeCents == 400, "hourly: 90 min = 2 hours = 400")
	check(slices.Equal(cash.trace, []string{"validated", "cash 400", "gate opens"}), "step order is fixed by ExitFlow.Process")

	// failure policy lives once, in the template
	smsDown := &ExitFlow{feeRule: hourlyFee, collector: cardCollect, after: smsHook(true)}
	smsDown.Process(ninety)
	check(slices.Equal(smsDown.trace, []string{"validated", "card 400", "hook failed: sms vendor down", "gate opens"}),
		"a failing hook is recorded and the gate still opens")

	smsUp := &ExitFlow{feeRule: hourlyFee, collector: cardCollect, after: smsHook(false)}
	smsUp.Process(ninety)
	check(slices.Equal(smsUp.trace, []string{"validated", "card 400", "sms receipt", "gate opens"}), "hook ran")

	declined := &ExitFlow{
		feeRule:   func(t Ticket) int { return 100 },
		collector: func(fee int) (string, error) { return "", errors.New("card declined") },
		after:     func(t Ticket, fee int) (string, error) { return "should never run", nil },
	}
	_, err = declined.Process(ninety)
	check(err != nil, "a failing mandatory step aborts the flow")
	check(slices.Equal(declined.trace, []string{"validated"}), "the gate did not open and the hook did not run")

	_, err = newExitFlow(flatFee, cashCollect).Process(Ticket{plate: "KA-02", minutes: -5})
	check(err != nil, "the invariant step cannot be skipped by a variant")

	// two axes: 2 + 2 parts, 0 subclasses
	hr, _ := newExitFlow(hourlyFee, cashCollect).Process(ninety)
	check(hr.feeCents == 400, "hourly + cash")
	hc, _ := newExitFlow(hourlyFee, cardCollect).Process(ninety)
	check(hc.feeCents == 400, "hourly + card")
	fr, _ := newExitFlow(flatFee, cashCollect).Process(ninety)
	check(fr.feeCents == 500, "flat + cash")
	fc, _ := newExitFlow(flatFee, cardCollect).Process(ninety)
	check(fc.feeCents == 500, "flat + card")

	// Java pitfall 4 cannot occur in Go: no virtual dispatch
	s := NewSub()
	check(slices.Equal(s.log, []string{"base init"}), "no virtual dispatch: the base's Init never reaches a 'subclass'")
	check(s.label == "ready", "the field is set only after the base is built")

	fmt.Println("06_template_method: all checks passed")
}
