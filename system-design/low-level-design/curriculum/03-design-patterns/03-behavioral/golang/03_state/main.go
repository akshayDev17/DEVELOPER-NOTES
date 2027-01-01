/*
STATE: the same object behaves differently depending on where it is in its lifecycle, and the
object itself moves between phases. Each phase becomes a struct (one COLUMN of the
state x operation table); the context forwards every call to the current one.

Port of ../../java/03_state/Main.java. Go has no classes, so the state SUBCLASSES become state
STRUCTS implementing one TicketState interface, and Java's static INSTANCE singletons become
package-level pointers.

The domain is a parking TICKET (ISSUED -> PAID -> EXITED, or LOST); three designs run the SAME
scenario, and the last two contrast State against Strategy:

	A  enum + switch in every operation   (the state x operation table smeared across methods)
	B  State pattern                      (one struct per state)
	C  transition table                   (enum + map; fine while states differ only in which
	                                       transitions are allowed)

The rule that separates C from B: in LOST, Pay needs the penalty fee; in ISSUED any positive
amount will do. That is state-specific BEHAVIOUR, not just an allowed transition, and C has to
smuggle it back in as an `if status == StatusLost`.

GO DETAIL
  - Java's `default` methods on TicketState become methods on a stateBase struct; a state
    embeds stateBase and overrides only what it allows. Embedding promotes the "not allowed"
    defaults, exactly as Java's default methods do.
  - Java's `static final IssuedState INSTANCE` becomes the package-level var IssuedStateInst.
    Stateless states are shared, so one pointer serves every ticket.
  - Java's IllegalTransition RuntimeException becomes an error value; op/status/why reproduce
    the exact message strings the checks assert.
  - Go function values are comparable only to nil, so the Strategy (FeeRule) is wrapped in a
    pointer to make "is it still the same strategy object?" answerable.
  - The context exposes no way to set the state: only operations move it, exactly as in Java.

Run:  go run main.go
*/
package main

import (
	"fmt"
	"strings"
)

type Status int

const (
	StatusIssued Status = iota
	StatusPaid
	StatusExited
	StatusLost
)

var statusNames = map[Status]string{
	StatusIssued: "ISSUED",
	StatusPaid:   "PAID",
	StatusExited: "EXITED",
	StatusLost:   "LOST",
}

func (s Status) String() string { return statusNames[s] }

const lostFeeCents = 2000

// IllegalTransition is the error a state returns when an operation is not allowed.
type IllegalTransition struct {
	op     string
	status Status
	why    string
}

func (e *IllegalTransition) Error() string {
	msg := fmt.Sprintf("%s not allowed in %s", e.op, e.status)
	if e.why != "" {
		msg += " (" + e.why + ")"
	}
	return msg
}

func illegal(op string, status Status, why ...string) *IllegalTransition {
	e := &IllegalTransition{op: op, status: status}
	if len(why) > 0 {
		e.why = why[0]
	}
	return e
}

// TicketLifecycle is the shape all three designs share so one scenario drives all of them.
type TicketLifecycle interface {
	Pay(cents int) error
	Exit() error
	ReportLost() error
	Status() Status
}

// ---------------------------------------------------------------- A: enum + switch

// TicketWithSwitch is A: the state x operation table, smeared across three methods.
type TicketWithSwitch struct {
	status Status
}

func newTicketWithSwitch() *TicketWithSwitch { return &TicketWithSwitch{status: StatusIssued} }

func (t *TicketWithSwitch) Pay(cents int) error {
	switch t.status {
	case StatusIssued:
		if cents <= 0 {
			return illegal("pay", t.status, "amount must be positive")
		}
		t.status = StatusPaid
	case StatusLost:
		if cents < lostFeeCents {
			return illegal("pay", t.status, fmt.Sprintf("lost-ticket fee is %d", lostFeeCents))
		}
		t.status = StatusPaid
	default:
		return illegal("pay", t.status) // a NEW status silently lands here
	}
	return nil
}

func (t *TicketWithSwitch) Exit() error {
	if t.status != StatusPaid {
		return illegal("exit", t.status)
	}
	t.status = StatusExited
	return nil
}

func (t *TicketWithSwitch) ReportLost() error {
	if t.status != StatusIssued {
		return illegal("reportLost", t.status)
	}
	t.status = StatusLost
	return nil
}

func (t *TicketWithSwitch) Status() Status { return t.status }

// ---------------------------------------------------------------- B: State pattern

// TicketState is the interface every state struct implements. Go replaces the state SUBCLASSES
// with state STRUCTS implementing this one interface; the context holds the current one and
// forwards every call to it.
type TicketState interface {
	Status() Status
	Pay(cents int) (TicketState, error)
	Exit() (TicketState, error)
	ReportLost() (TicketState, error)
}

// stateBase is Go's spelling of Java's default methods: every operation is "not allowed"
// unless a state overrides it. Embedding promotes these defaults onto each concrete state.
type stateBase struct{ status Status }

func (s stateBase) Status() Status { return s.status }

func (s stateBase) Pay(int) (TicketState, error) { return nil, illegal("pay", s.status) }

func (s stateBase) Exit() (TicketState, error) { return nil, illegal("exit", s.status) }

func (s stateBase) ReportLost() (TicketState, error) { return nil, illegal("reportLost", s.status) }

type IssuedState struct{ stateBase }

// IssuedStateInst: no per-ticket data, so one shared pointer serves every ticket.
var IssuedStateInst = &IssuedState{stateBase{StatusIssued}}

func (s *IssuedState) Pay(cents int) (TicketState, error) {
	if cents <= 0 {
		return nil, illegal("pay", s.Status(), "amount must be positive")
	}
	return PaidStateInst, nil // the state names its successor
}

func (s *IssuedState) ReportLost() (TicketState, error) { return LostStateInst, nil }

type PaidState struct{ stateBase }

var PaidStateInst = &PaidState{stateBase{StatusPaid}}

func (s *PaidState) Exit() (TicketState, error) { return ExitedStateInst, nil }

type LostState struct{ stateBase }

var LostStateInst = &LostState{stateBase{StatusLost}}

func (s *LostState) Pay(cents int) (TicketState, error) {
	if cents < lostFeeCents {
		return nil, illegal("pay", s.Status(), fmt.Sprintf("lost-ticket fee is %d", lostFeeCents))
	}
	return PaidStateInst, nil
}

type ExitedState struct{ stateBase } // terminal: everything stays illegal

var ExitedStateInst = &ExitedState{stateBase{StatusExited}}

// FeeRule is a Strategy held next to the state, for the contrast. Go function values are
// comparable only to nil, so the rule is wrapped in a pointer to answer "still the same object?".
type FeeRule struct {
	compute func(minutes int) int
}

func (r *FeeRule) FeeFor(minutes int) int { return r.compute(minutes) }

// TicketWithStates is the context for B. There is NO public way to set the state; only
// operations move it.
type TicketWithStates struct {
	state   TicketState
	feeRule *FeeRule
}

func NewTicketWithStates(feeRule *FeeRule) *TicketWithStates {
	return &TicketWithStates{state: IssuedStateInst, feeRule: feeRule}
}

func (t *TicketWithStates) Pay(cents int) error {
	next, err := t.state.Pay(cents)
	if err != nil {
		return err
	}
	t.state = next
	return nil
}

func (t *TicketWithStates) Exit() error {
	next, err := t.state.Exit()
	if err != nil {
		return err
	}
	t.state = next
	return nil
}

func (t *TicketWithStates) ReportLost() error {
	next, err := t.state.ReportLost()
	if err != nil {
		return err
	}
	t.state = next
	return nil
}

func (t *TicketWithStates) Status() Status { return t.state.Status() }

// SetFeeRule lets the CLIENT replace the strategy, on purpose.
func (t *TicketWithStates) SetFeeRule(rule *FeeRule) { t.feeRule = rule }

func (t *TicketWithStates) FeeRule() *FeeRule { return t.feeRule }

func (t *TicketWithStates) CurrentState() TicketState { return t.state }

func (t *TicketWithStates) FeeFor(minutes int) int { return t.feeRule.FeeFor(minutes) }

// ---------------------------------------------------------------- C: transition table

type Event int

const (
	EventPay Event = iota
	EventExit
	EventReportLost
)

// transitionTable is C: which transitions exist is data; behaviour that varies per state is not.
var transitionTable = map[Status]map[Event]Status{
	StatusIssued: {EventPay: StatusPaid, EventReportLost: StatusLost},
	StatusPaid:   {EventExit: StatusExited},
	StatusLost:   {EventPay: StatusPaid},
	StatusExited: {},
}

type TicketWithTable struct {
	status Status
}

func newTicketWithTable() *TicketWithTable { return &TicketWithTable{status: StatusIssued} }

func (t *TicketWithTable) fire(event Event, op string, cents int) error {
	next, ok := transitionTable[t.status][event]
	if !ok {
		return illegal(op, t.status)
	}
	// The table cannot express this. It is the `if (status == ...)` coming back:
	if event == EventPay && t.status == StatusIssued && cents <= 0 {
		return illegal(op, t.status, "amount must be positive")
	}
	if event == EventPay && t.status == StatusLost && cents < lostFeeCents {
		return illegal(op, t.status, fmt.Sprintf("lost-ticket fee is %d", lostFeeCents))
	}
	t.status = next
	return nil
}

func (t *TicketWithTable) Pay(cents int) error { return t.fire(EventPay, "pay", cents) }

func (t *TicketWithTable) Exit() error { return t.fire(EventExit, "exit", 0) }

func (t *TicketWithTable) ReportLost() error { return t.fire(EventReportLost, "reportLost", 0) }

func (t *TicketWithTable) Status() Status { return t.status }

// ---------------------------------------------------------------- harness

func check(cond bool, msg string) {
	if !cond {
		panic("ASSERT: " + msg)
	}
}

func errorOf(fn func() error) string {
	if err := fn(); err != nil {
		return err.Error()
	}
	panic("expected an error")
}

// runScenario drives the same scenario against any implementation.
func runScenario(label string, factory func() TicketLifecycle) {
	// happy path
	t := factory()
	check(t.Status() == StatusIssued, label+": starts ISSUED")
	check(errorOf(t.Exit) == "exit not allowed in ISSUED", label+": cannot exit before paying")
	check(t.Pay(300) == nil, label+": paid")
	check(t.Status() == StatusPaid, label+": paid status")
	check(errorOf(func() error { return t.Pay(300) }) == "pay not allowed in PAID", label+": no double payment")
	check(t.Exit() == nil, label+": exited")
	check(t.Status() == StatusExited, label+": exited status")
	check(errorOf(t.Exit) == "exit not allowed in EXITED", label+": terminal")
	check(errorOf(t.ReportLost) == "reportLost not allowed in EXITED", label+": terminal")

	// lost path: Pay behaves differently in LOST than in ISSUED
	lost := factory()
	check(strings.Contains(errorOf(func() error { return lost.Pay(0) }), "amount must be positive"),
		label+": ISSUED rejects 0")
	check(lost.ReportLost() == nil, label+": lost")
	check(lost.Status() == StatusLost, label+": lost status")
	check(strings.Contains(errorOf(func() error { return lost.Pay(300) }), "lost-ticket fee is 2000"),
		label+": LOST needs the penalty, 300 is not enough")
	check(lost.Pay(2000) == nil, label+": penalty accepted")
	check(lost.Status() == StatusPaid, label+": penalty accepted status")
	check(errorOf(lost.ReportLost) == "reportLost not allowed in PAID", label+": cannot lose a paid ticket")
	check(lost.Exit() == nil, label+": exited after penalty")
	check(lost.Status() == StatusExited, label+": exited after penalty status")
}

func main() {
	hourly := &FeeRule{compute: func(minutes int) int { return (minutes + 59) / 60 * 200 }}

	runScenario("A switch", func() TicketLifecycle { return newTicketWithSwitch() })
	runScenario("B state ", func() TicketLifecycle { return NewTicketWithStates(hourly) })
	runScenario("C table ", func() TicketLifecycle { return newTicketWithTable() })

	// ---- Strategy vs State: identical shape, different owner of the change ----
	ticket := NewTicketWithStates(hourly)
	stateBefore := ticket.CurrentState()
	ruleBefore := ticket.FeeRule()
	check(ticket.Pay(300) == nil && ticket.Exit() == nil, "ticket paid and exited")
	check(ticket.CurrentState() != stateBefore, "State: the held object changed as a SIDE EFFECT of operations")
	check(ticket.FeeRule() == ruleBefore, "Strategy: the held object did not change; nothing the client did asked for it")
	check(ticket.FeeFor(90) == 400, "strategy still computes")
	ticket.SetFeeRule(&FeeRule{compute: func(int) int { return 0 }}) // only a deliberate client call replaces a strategy
	check(ticket.FeeRule() != ruleBefore && ticket.FeeFor(90) == 0, "Strategy: replaced only by an explicit set")

	// States know each other (Issued names Paid); strategies never name their siblings.
	next, _ := IssuedStateInst.Pay(300)
	check(next == PaidStateInst, "state objects name their successors")

	// stateless states are shared, so one pointer serves every ticket
	check(NewTicketWithStates(hourly).CurrentState() == NewTicketWithStates(hourly).CurrentState(), "shared state instance")

	fmt.Println("03_state: all checks passed")
}
