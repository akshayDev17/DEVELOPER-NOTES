// Chain of Responsibility (GoF): a request passes along a line of handlers; each
// either deals with it, passes it on, or both. The sender knows only the first link.
//
// Two shapes, both common:
//
//	A  "take your share, pass the rest"  ATM cash dispenser (100 -> 50 -> 20 notes)
//	B  "wrap the rest"                   gate middleware (audit -> blacklist -> capacity -> ticket)
//
// Pitfalls reproduced below, each with a check:
//
//  1. the request falls off the end and is silently treated as handled
//  2. a greedy chain can fail on an amount that IS payable (60 with notes 100/50/20)
//  3. order is behaviour: the same links in another order log different things
//  4. a speculative search must not mutate shared state (stock), so the chain is pure
//     and the ATM commits the plan afterwards
//
// WRONG FIRST DESIGN
//
//	The naive note handler's `next` may be nil, and then the leftover amount
//	silently vanishes: 65 dispenses as "one 50, the other 15 lost", and the
//	request is still reported as handled.
//
// THE FIX
//
//	An explicit end sentinel makes "nothing left to pay" the only success; the
//	greedy and backtracking handlers fail loudly on whatever cannot be paid. An
//	Atm builds a fresh, pure chain per request and commits the plan only on
//	success, so a speculative search never mutates the stock.
//
// GO DETAIL
//
//	Java's Optional<Map<Integer,Integer>> is a (map[int]int, bool) pair: ok == false
//	means refusal, ok == true means a (possibly empty) plan. The static
//	Dispenser.END lambda becomes a dispenserFunc value (end). A Go map has no order,
//	so the Atm carries the chain order in a []denom slice instead of a LinkedHashMap.
//	The gate middleware keeps Java's shape: a GateMiddleware interface with
//	Handle(request, next), and a wrapping link uses defer so its "after" step runs
//	even when a later link panics.
//
// Run: go run main.go
package main

import (
	"fmt"
	"maps"
	"slices"
)

// ======================= A. ATM cash dispenser =======================

// Dispenser returns a note->count plan; ok is true only when the amount is
// settled exactly (nothing left over). Building a plan changes nothing.
type Dispenser interface {
	Dispense(amount int) (plan map[int]int, ok bool)
}

// dispenserFunc lets a plain function be a Dispenser (the end sentinel).
type dispenserFunc func(amount int) (map[int]int, bool)

func (f dispenserFunc) Dispense(amount int) (map[int]int, bool) { return f(amount) }

// end is the explicit end of the chain: only "nothing left to pay" counts as success.
var end dispenserFunc = func(amount int) (map[int]int, bool) {
	if amount == 0 {
		return map[int]int{}, true
	}
	return nil, false
}

// NaiveNoteHandler is the classic first version. `next` may be nil, and then
// the leftover vanishes.
type NaiveNoteHandler struct {
	note, stock int
	next        Dispenser // nil at the end: the bug
}

func (h NaiveNoteHandler) Dispense(amount int) (map[int]int, bool) {
	count := min(h.stock, amount/h.note)
	var plan map[int]int
	if h.next == nil {
		plan = map[int]int{} // the leftover (amount - count*h.note) is silently ignored
	} else {
		rest, ok := h.next.Dispense(amount - count*h.note)
		if !ok {
			return nil, false
		}
		plan = rest
	}
	if count > 0 {
		plan[h.note] = count
	}
	return plan, true // at the end: the leftover is ignored
}

// withPlan puts this note first, then the rest -- the Java GreedyNoteHandler.with helper.
func withPlan(note, count int, rest map[int]int) map[int]int {
	plan := map[int]int{}
	if count > 0 {
		plan[note] = count
	}
	for n, c := range rest {
		plan[n] = c
	}
	return plan
}

// GreedyNoteHandler takes as many of its note as it can and passes the rest on.
// It fails when the rest cannot be paid.
type GreedyNoteHandler struct {
	note, stock int
	next        Dispenser
}

func (h GreedyNoteHandler) Dispense(amount int) (map[int]int, bool) {
	count := min(h.stock, amount/h.note)
	rest, ok := h.next.Dispense(amount - count*h.note)
	if !ok {
		return nil, false
	}
	return withPlan(h.note, count, rest), true
}

// BacktrackingNoteHandler is the same chain shape, but it may take FEWER notes
// when the rest of the chain cannot finish.
type BacktrackingNoteHandler struct {
	note, stock int
	next        Dispenser
}

func (h BacktrackingNoteHandler) Dispense(amount int) (map[int]int, bool) {
	for count := min(h.stock, amount/h.note); count >= 0; count-- {
		rest, ok := h.next.Dispense(amount - count*h.note)
		if ok {
			return withPlan(h.note, count, rest), true
		}
	}
	return nil, false
}

// denom is one entry of the ATM's stock, in chain order (largest note first).
type denom struct{ note, count int }

// Atm owns the stock. It builds a fresh, pure chain per request and commits the
// plan only on success.
type Atm struct {
	stock        []denom // ordered largest-first; this order IS the chain order
	backtracking bool
}

func NewAtm(backtracking bool, stock []denom) *Atm {
	own := make([]denom, len(stock))
	copy(own, stock) // own a copy: two ATMs built from one stock must not share it
	return &Atm{stock: own, backtracking: backtracking}
}

func (a *Atm) Withdraw(amount int) (map[int]int, bool) {
	var chain Dispenser = end
	for i := len(a.stock) - 1; i >= 0; i-- { // build from the tail so each link gets its `next`
		d := a.stock[i]
		if a.backtracking {
			chain = BacktrackingNoteHandler{note: d.note, stock: d.count, next: chain}
		} else {
			chain = GreedyNoteHandler{note: d.note, stock: d.count, next: chain}
		}
	}
	plan, ok := chain.Dispense(amount)
	if ok {
		for n, c := range plan {
			a.decrement(n, c)
		}
	}
	return plan, ok
}

func (a *Atm) Left(note int) int {
	for _, d := range a.stock {
		if d.note == note {
			return d.count
		}
	}
	return 0
}

func (a *Atm) decrement(note, count int) {
	for i := range a.stock {
		if a.stock[i].note == note {
			a.stock[i].count -= count
		}
	}
}

// ======================= B. gate middleware =======================

type GateRequest struct{ plate string }

type GateResponse struct {
	allowed bool
	reason  string
}

// Gate is the folded pipeline: the caller sees a single Gate, not the links.
type Gate interface {
	Handle(r GateRequest) GateResponse
}

// gateFunc lets a plain function be a Gate.
type gateFunc func(r GateRequest) GateResponse

func (f gateFunc) Handle(r GateRequest) GateResponse { return f(r) }

// GateMiddleware is one link. It decides whether, and when, to call the rest.
type GateMiddleware interface {
	Handle(r GateRequest, next Gate) GateResponse
}

// gateMiddlewareFunc lets a plain function be a GateMiddleware.
type gateMiddlewareFunc func(r GateRequest, next Gate) GateResponse

func (f gateMiddlewareFunc) Handle(r GateRequest, next Gate) GateResponse { return f(r, next) }

// Pipeline folds the links into one Gate. The caller sees a single Gate, not the links.
func Pipeline(links []GateMiddleware, terminal Gate) Gate {
	gate := terminal
	for i := len(links) - 1; i >= 0; i-- {
		link := links[i]
		next := gate // fresh locals per iteration: each closure captures its own link and next
		gate = gateFunc(func(r GateRequest) GateResponse { return link.Handle(r, next) })
	}
	return gate
}

type AuditLog struct{ lines []string }

func (a *AuditLog) Handle(r GateRequest, next Gate) GateResponse {
	response := next.Handle(r) // wraps: it sees the outcome too
	if response.allowed {
		a.lines = append(a.lines, r.plate+" -> OK")
	} else {
		a.lines = append(a.lines, r.plate+" -> "+response.reason)
	}
	return response
}

type Blacklist struct{ banned map[string]bool }

func (b Blacklist) Handle(r GateRequest, next Gate) GateResponse {
	if b.banned[r.plate] {
		return GateResponse{allowed: false, reason: "banned"} // short-circuit: next is NOT called
	}
	return next.Handle(r)
}

type CapacityCheck struct{ freeSpots func() int }

func (c CapacityCheck) Handle(r GateRequest, next Gate) GateResponse {
	if c.freeSpots() <= 0 {
		return GateResponse{allowed: false, reason: "lot full"}
	}
	return next.Handle(r)
}

func check(condition bool, message string) {
	if !condition {
		panic("check failed: " + message)
	}
}

func main() {
	// ---- A. pitfall 1: falling off the end ----
	naive := NaiveNoteHandler{100, 10, NaiveNoteHandler{50, 10, NaiveNoteHandler{20, 10, nil}}}
	wrong, ok := naive.Dispense(65) // 65 is not payable with 100/50/20 at all
	check(ok && maps.Equal(wrong, map[int]int{50: 1}),
		"naive chain 'succeeds' for 65 by handing out only 50: 15 vanished (bug reproduced)")

	explicitEnd := GreedyNoteHandler{100, 10, GreedyNoteHandler{50, 10, GreedyNoteHandler{20, 10, end}}}
	_, ok = explicitEnd.Dispense(65)
	check(!ok, "explicit end: 65 is refused, not under-paid")

	// ---- A. happy path ----
	full := []denom{{100, 10}, {50, 10}, {20, 10}}

	greedy := NewAtm(false, full)
	plan, ok := greedy.Withdraw(270)
	check(ok && maps.Equal(plan, map[int]int{100: 2, 50: 1, 20: 1}), "270 = 2x100 + 50 + 20")
	check(greedy.Left(100) == 8, "stock committed after success")

	// ---- A. pitfall 2: greedy refuses an amount that is payable ----
	_, ok = greedy.Withdraw(60)
	check(!ok, "greedy: 100 skipped, 50 taken, 10 left over -> refused")
	check(greedy.Left(50) == 9 && greedy.Left(20) == 9, "a refused request leaves the stock untouched")

	search := NewAtm(true, full)
	plan, ok = search.Withdraw(60)
	check(ok && maps.Equal(plan, map[int]int{20: 3}), "backtracking: 60 = 3 x 20")
	check(search.Left(20) == 7 && search.Left(50) == 10, "backtracking commits only the winning plan")
	_, ok = search.Withdraw(65)
	check(!ok, "backtracking still refuses what truly cannot be paid")

	// stock limits matter too: only two 20s left, so 60 cannot be 3 x 20
	lowStock := []denom{{100, 0}, {50, 0}, {20, 2}}
	_, ok = NewAtm(true, lowStock).Withdraw(60)
	check(!ok, "2 x 20 cannot make 60")

	// ---- B. middleware ----
	free := 1
	issued := 0
	issue := gateFunc(func(r GateRequest) GateResponse {
		issued++
		free--
		return GateResponse{allowed: true, reason: "ticket"}
	})

	auditFirst := &AuditLog{}
	gate1 := Pipeline([]GateMiddleware{auditFirst, Blacklist{map[string]bool{"BAD-1": true}}, CapacityCheck{func() int { return free }}}, issue)
	check(gate1.Handle(GateRequest{"KA-01"}).allowed, "first car gets a ticket")
	check(gate1.Handle(GateRequest{"KA-02"}).reason == "lot full", "capacity link short-circuits")
	check(gate1.Handle(GateRequest{"BAD-1"}).reason == "banned", "blacklist link short-circuits")
	check(issued == 1, "the terminal ran once: short-circuited requests never reach it")
	check(slices.Equal(auditFirst.lines, []string{"KA-01 -> OK", "KA-02 -> lot full", "BAD-1 -> banned"}),
		"audit FIRST sees every request, including rejected ones")

	// ---- B. pitfall 3: same links, different order ----
	auditSecond := &AuditLog{}
	gate2 := Pipeline([]GateMiddleware{Blacklist{map[string]bool{"BAD-1": true}}, auditSecond, CapacityCheck{func() int { return free }}}, issue)
	gate2.Handle(GateRequest{"BAD-1"})
	check(len(auditSecond.lines) == 0, "audit AFTER blacklist never sees banned plates: order is behaviour")

	// a link can act around the rest: this is what a plain `for check in checks` loop cannot do
	var trace []string
	timing := gateMiddlewareFunc(func(r GateRequest, next Gate) (resp GateResponse) {
		trace = append(trace, "before "+r.plate)
		defer func() { trace = append(trace, "after "+r.plate) }()
		return next.Handle(r)
	})
	boom := gateFunc(func(r GateRequest) GateResponse { panic("printer jam") })
	threw := false
	func() {
		defer func() {
			if recover() != nil {
				threw = true
			}
		}()
		Pipeline([]GateMiddleware{timing}, boom).Handle(GateRequest{"KA-09"})
	}()
	check(threw && slices.Equal(trace, []string{"before KA-09", "after KA-09"}),
		"a wrapping link still runs its 'after' when a later link throws")

	fmt.Println("05_chain_of_responsibility: all checks passed")
}
