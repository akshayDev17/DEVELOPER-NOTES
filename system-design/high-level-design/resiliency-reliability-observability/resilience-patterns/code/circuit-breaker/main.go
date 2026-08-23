// Circuit breaker demo — a CLOSED / OPEN / HALF-OPEN state machine wrapping a
// scripted downstream service.
//
// Why it matters: a slow or failing dependency eats resources on every call
// (connections, threads, timeouts) and lets failures cascade system-wide. The
// breaker contains the outage: past a failure threshold it trips OPEN and
// *fails fast*, so callers get an immediate local error instead of hanging on
// a dying dependency. Origin: Michael Nygard's "Release It!" (2007).
//
// Deterministic: the breaker runs on a simulated clock (time.Duration units
// advanced by the driver — never a real sleep) and the downstream follows a
// fixed script: 2 successes, 5 failures, 3 successes.
package main

import (
	"errors"
	"fmt"
	"strings"
	"sync"
	"time"
)

// breakerState is the classic three-state circuit-breaker model.
type breakerState int

const (
	stateClosed   breakerState = iota // normal: calls pass through, failures are counted
	stateOpen                         // tripped: calls fail fast WITHOUT touching the dependency
	stateHalfOpen                     // cooldown elapsed: exactly one probe call is allowed
)

var (
	errDownstream = errors.New("downstream error (simulated outage)")
	errOpen       = errors.New("circuit OPEN: failed fast, dependency NOT called")
)

// circuitBreaker is the state machine. Every field is guarded by mu.
type circuitBreaker struct {
	mu sync.Mutex

	state               breakerState
	consecutiveFailures int           // consecutive failures while CLOSED
	failureThreshold    int           // trip OPEN after this many consecutive failures
	cooldown            time.Duration // how long to stay OPEN before a probe is allowed
	probeInFlight       bool          // HALF-OPEN admits exactly ONE probe at a time

	now      time.Duration // simulated clock, advanced by the driver
	openedAt time.Duration // simulated time at which the breaker last tripped OPEN
}

// newCircuitBreaker returns a breaker that trips after `threshold` consecutive
// failures and cools down for `cooldown` before a probe is allowed.
func newCircuitBreaker(threshold int, cooldown time.Duration) *circuitBreaker {
	return &circuitBreaker{failureThreshold: threshold, cooldown: cooldown, state: stateClosed}
}

// advance moves the simulated clock forward by d (the driver's "wait").
func (cb *circuitBreaker) advance(d time.Duration) {
	cb.mu.Lock()
	cb.now += d
	cb.mu.Unlock()
}

// call executes fn() according to the breaker's state and reports what the
// driver needs to tell the story: state before and after, whether the call
// really reached the downstream (false = failed fast), and the error.
func (cb *circuitBreaker) call(fn func() error) (before, after breakerState, reached bool, err error) {
	cb.mu.Lock()
	before = cb.state

	switch cb.state {
	case stateClosed:
		// Normal path: let the call through, count its outcome afterwards.
		reached = true
		cb.mu.Unlock()
		err = fn()
		cb.mu.Lock()
		if err != nil {
			cb.consecutiveFailures++
			if cb.consecutiveFailures >= cb.failureThreshold {
				cb.tripLocked()
			}
		} else {
			cb.consecutiveFailures = 0 // any success resets the counter
		}

	case stateOpen:
		// Tripped: fail fast unless the cooldown has elapsed.
		if cb.now-cb.openedAt < cb.cooldown {
			after = cb.state
			cb.mu.Unlock()
			return before, after, false, errOpen
		}
		// Cooldown elapsed: THIS call becomes the single HALF-OPEN probe.
		reached = true
		cb.state = stateHalfOpen
		cb.probeInFlight = true
		cb.mu.Unlock()
		err = fn() // the probe really touches the dependency
		cb.mu.Lock()
		cb.probeInFlight = false
		if err != nil {
			cb.tripLocked() // probe failed -> OPEN again, cooldown restarts
		} else {
			cb.state = stateClosed // probe succeeded -> dependency recovered
			cb.consecutiveFailures = 0
		}

	case stateHalfOpen:
		// A probe is already in flight: exactly one probe at a time, so every
		// other call arriving now fails fast too.
		after = cb.state
		cb.mu.Unlock()
		return before, after, false, errOpen
	}

	after = cb.state
	cb.mu.Unlock()
	return before, after, reached, err
}

// tripLocked flips the breaker to OPEN and records when — the cooldown runs
// from this instant. Caller must hold mu.
func (cb *circuitBreaker) tripLocked() {
	cb.state = stateOpen
	cb.openedAt = cb.now
}

func main() {
	cb := newCircuitBreaker(3, 300*time.Millisecond)

	// Scripted downstream: 2 successes, 5 failures, 3 successes. A call that
	// actually reaches the downstream pops the next outcome; fail-fast calls
	// never invoke the function, so they never consume the script.
	script := []error{nil, nil, errDownstream, errDownstream, errDownstream,
		errDownstream, errDownstream, nil, nil, nil}
	next := func() error {
		e := script[0]
		script = script[1:]
		return e
	}
	stateName := func(s breakerState) string {
		return [...]string{"CLOSED", "OPEN", "HALF-OPEN"}[s]
	}

	// stats are computed (not hardcoded) for the summary
	var stats struct{ calls, failFast, trips, probes, probeOK, probeFail int }

	printCall := func(n int, before, after breakerState, reached bool, err error, note string) {
		route, res := "-> downstream", "OK"
		if !reached {
			route = "-- FAILED FAST"
		}
		if err != nil {
			res = "FAIL"
		}
		fmt.Printf("call %2d  %-9s %-14s result=%-4s %-9s  %s\n",
			n, stateName(before), route, res, stateName(after), note)
	}

	// doCall runs one ordinary call through the breaker and prints its row.
	doCall := func(note string) {
		stats.calls++
		b, a, r, e := cb.call(next)
		if !r {
			stats.failFast++
		}
		if b != stateOpen && a == stateOpen {
			stats.trips++
		}
		printCall(stats.calls, b, a, r, e, note)
	}

	// probeFn is used for HALF-OPEN probes: while a probe is in flight a second
	// caller arrives and must fail fast (exactly one probe at a time).
	probeFn := func() error {
		stats.calls++
		b, a, r, e := cb.call(next) // fails fast; next is NOT consumed
		if !r {
			stats.failFast++
		}
		printCall(stats.calls, b, a, r, e, "concurrent caller during probe -> FAILED FAST")
		stats.probes++
		out := next() // the probe's own outcome comes from the script
		if out != nil {
			stats.probeFail++
			stats.trips++ // a failed probe RE-TRIPS the breaker to OPEN
		} else {
			stats.probeOK++
		}
		return out
	}

	fmt.Println("Circuit breaker demo: threshold=3 consecutive failures, cooldown=300ms (simulated clock)")
	fmt.Println("downstream script: 2 successes, 5 failures, 3 successes")
	fmt.Printf("%-4s %-9s %-14s %-11s %-9s  %s\n", "#", "before", "route", "result", "after", "note")
	fmt.Println(strings.Repeat("-", 78))

	// Driver script: advance simulated time, then either a normal call or a
	// HALF-OPEN probe. The breaker trips at the 3rd consecutive failure, fails
	// fast while OPEN, probes at each cooldown expiry (the first two probes
	// FAIL and re-trip; the third SUCCEEDS and recovers to CLOSED), then
	// traffic flows normally again.
	steps := []struct {
		advance time.Duration
		probe   bool
		note    string
	}{
		{0, false, ""}, {0, false, ""}, {0, false, ""}, {0, false, ""},
		{0, false, "3rd consecutive failure -> TRIP to OPEN"},
		{0, false, "open: 0ms of 300ms elapsed"},
		{100 * time.Millisecond, false, "open: 100ms of 300ms elapsed"},
		{100 * time.Millisecond, false, "open: 200ms of 300ms elapsed"},
		{100 * time.Millisecond, true, "cooldown elapsed -> HALF-OPEN probe #1 fails -> OPEN"},
		{0, false, "open: 0ms of 300ms elapsed"},
		{300 * time.Millisecond, true, "cooldown elapsed -> HALF-OPEN probe #2 fails -> OPEN"},
		{0, false, "open: 0ms of 300ms elapsed"},
		{300 * time.Millisecond, true, "cooldown elapsed -> HALF-OPEN probe #3 succeeds -> CLOSED"},
		{0, false, "recovered"},
		{0, false, "recovered"},
	}
	for _, s := range steps {
		cb.advance(s.advance)
		if s.probe {
			stats.calls++
			n := stats.calls // the probe's number; probeFn prints the concurrent caller as n+1
			b, a, r, e := cb.call(probeFn)
			printCall(n, b, a, r, e, s.note)
		} else {
			doCall(s.note)
		}
	}

	// Summary of the trip -> fail-fast -> half-open probe -> recovery cycle.
	fmt.Printf("\n--- summary: trip -> fail-fast -> half-open probe -> recovery ---\n")
	fmt.Printf("trips:              %d  (%d CLOSED->OPEN on the failure threshold, %d re-trips from failed probes)\n",
		stats.trips, stats.trips-stats.probeFail, stats.probeFail)
	fmt.Printf("fail-fast calls:    %d  (OPEN/HALF-OPEN: dependency never called)\n", stats.failFast)
	fmt.Printf("half-open probes:   %d  (exactly one probe at a time; concurrent callers failed fast)\n", stats.probes)
	fmt.Printf("  probes failed:    %d  -> back to OPEN, cooldown restarts\n", stats.probeFail)
	fmt.Printf("  probes succeeded: %d  -> CLOSED, failure counters reset\n", stats.probeOK)
	fmt.Printf("outcome: a dependency outage becomes a contained local error (fail fast), and\n")
	fmt.Printf("         recovery is verified by a single probe instead of a full-traffic gamble.\n")
}
