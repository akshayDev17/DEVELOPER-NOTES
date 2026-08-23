// Command twopc simulates Two-Phase Commit (2PC) with one coordinator and
// three participants, using plain function calls and printed traces.
//
// It runs three scenarios:
//
//	A) All participants vote YES  -> COMMIT is broadcast to everyone.
//	B) One participant votes NO   -> ABORT is broadcast to everyone.
//	C) The coordinator "crashes" right after Phase 1 (Prepare): the final
//	   decision never arrives, so every PREPARED participant is stuck
//	   BLOCKED - the classic 2PC blocking bottleneck.
//
// This is a direct state-machine simulation: no goroutines, deterministic.
package main

import "fmt"

// ParticipantState is the state machine of a single participant.
type ParticipantState int

const (
	StateIdle      ParticipantState = iota // not part of the transaction yet
	StatePrepared                          // Phase 1 done: durable but uncommitted, locks held
	StateCommitted                         // Phase 2 COMMIT received and applied
	StateAborted                           // Phase 2 ABORT received and rolled back
	StateBlocked                           // coordinator crashed: cannot decide, locks held forever
)

func (s ParticipantState) String() string {
	switch s {
	case StateIdle:
		return "IDLE"
	case StatePrepared:
		return "PREPARED"
	case StateCommitted:
		return "COMMITTED"
	case StateAborted:
		return "ABORTED"
	case StateBlocked:
		return "BLOCKED (holding locks, waiting for coordinator decision)"
	default:
		return "UNKNOWN"
	}
}

// Participant is one resource manager in the transaction.
type Participant struct {
	name    string
	state   ParticipantState
	voteYes bool // what the participant votes in Phase 1
	fails   bool // if true, the participant crashes *during* Prepare (no vote)
}

// prepare runs the participant's side of Phase 1. It returns the vote:
// true = YES (durable but uncommitted, locks held), false = NO.
// If the participant "crashes" mid-prepare it never returns a vote.
func (p *Participant) prepare() bool {
	if p.fails {
		p.state = StateAborted // the participant is gone; treat as NO
		fmt.Printf("  [%s] CRASH during Prepare - no vote returned\n", p.name)
		return false
	}
	p.state = StatePrepared
	if p.voteYes {
		fmt.Printf("  [%s] PREPARED (wrote changes to durable log, UNCOMMITTED, locks held) - vote YES\n", p.name)
	} else {
		fmt.Printf("  [%s] PREPARED (wrote changes to durable log, UNCOMMITTED, locks held) - vote NO\n", p.name)
	}
	return p.voteYes
}

// commit / abort are the participant's side of Phase 2.
func (p *Participant) commit() {
	p.state = StateCommitted
	fmt.Printf("  [%s] COMMIT received -> committed, locks released\n", p.name)
}

func (p *Participant) abort() {
	p.state = StateAborted
	fmt.Printf("  [%s] ABORT received -> rolled back, locks released\n", p.name)
}

// blocked is invoked in scenario C: the coordinator never sends a decision.
func (p *Participant) blocked() {
	p.state = StateBlocked
	fmt.Printf("  [%s] %s\n", p.name, p.state)
}

// Coordinator drives the two phases.
type Coordinator struct {
	name         string
	participants []*Participant
}

// runPhase1 asks every participant to prepare and collects the votes.
func (c *Coordinator) runPhase1() (allYes bool) {
	fmt.Printf("[%s] PHASE 1 (Prepare): asking every participant to prepare and vote\n", c.name)
	allYes = true
	for _, p := range c.participants {
		if !p.prepare() {
			allYes = false // a NO vote or a crash during prepare
		}
	}
	return allYes
}

// runPhase2 broadcasts the single decision to everyone.
func (c *Coordinator) runPhase2(commit bool) {
	if commit {
		fmt.Printf("[%s] PHASE 2 (Commit): ALL voted YES -> broadcasting COMMIT\n", c.name)
		for _, p := range c.participants {
			p.commit()
		}
	} else {
		fmt.Printf("[%s] PHASE 2 (Abort): at least one NO / timeout -> broadcasting ABORT\n", c.name)
		for _, p := range c.participants {
			p.abort()
		}
	}
}

// crashAfterPrepare simulates the coordinator dying after Phase 1: it simply
// stops sending the final decision, leaving every PREPARED participant blocked.
func (c *Coordinator) crashAfterPrepare() {
	fmt.Printf("[%s] *** COORDINATOR CRASHES right after Phase 1 - the decision (commit/abort) is NEVER sent ***\n", c.name)
	fmt.Printf("[%s] Participants cannot tell COMMIT from ABORT, so they hold their locks and wait forever:\n", c.name)
	for _, p := range c.participants {
		p.blocked()
	}
	fmt.Printf("[%s] -> BLOCKING BOTTLENECK: the transaction makes no progress until the coordinator recovers (or a human intervenes)\n", c.name)
}

func main() {
	// ---------------------------------------------------------------
	// Scenario A: every participant votes YES -> COMMIT.
	// ---------------------------------------------------------------
	fmt.Println("=== SCENARIO A: all participants vote YES -> COMMIT ===")
	coordA := &Coordinator{name: "C1", participants: []*Participant{
		{name: "P1", voteYes: true},
		{name: "P2", voteYes: true},
		{name: "P3", voteYes: true},
	}}
	allYes := coordA.runPhase1()
	coordA.runPhase2(allYes)
	printOutcome(coordA.participants, "Scenario A")

	// ---------------------------------------------------------------
	// Scenario B: one participant votes NO -> ABORT is broadcast.
	// ---------------------------------------------------------------
	fmt.Println("\n=== SCENARIO B: P2 votes NO -> ABORT ===")
	coordB := &Coordinator{name: "C2", participants: []*Participant{
		{name: "P1", voteYes: true},
		{name: "P2", voteYes: false}, // the dissenter
		{name: "P3", voteYes: true},
	}}
	allYes = coordB.runPhase1()
	coordB.runPhase2(allYes)
	printOutcome(coordB.participants, "Scenario B")

	// ---------------------------------------------------------------
	// Scenario C: coordinator crashes after Prepare -> BLOCKED.
	// ---------------------------------------------------------------
	fmt.Println("\n=== SCENARIO C: coordinator crashes after Prepare -> blocking bottleneck ===")
	coordC := &Coordinator{name: "C3", participants: []*Participant{
		{name: "P1", voteYes: true},
		{name: "P2", voteYes: true},
		{name: "P3", voteYes: true},
	}}
	coordC.runPhase1()
	coordC.crashAfterPrepare()
	printOutcome(coordC.participants, "Scenario C")
}

// printOutcome is the final summary line for each scenario.
func printOutcome(participants []*Participant, label string) {
	fmt.Printf(">>> %s summary: ", label)
	for i, p := range participants {
		if i > 0 {
			fmt.Print(" | ")
		}
		fmt.Printf("%s=%s", p.name, p.state)
	}
	fmt.Println()
}
