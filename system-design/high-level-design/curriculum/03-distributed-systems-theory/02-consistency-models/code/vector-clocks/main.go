// Command vector-clocks demonstrates how vector clocks make Lamport's
// happened-before relation EXPLICIT (Mattern 1989).
//
// A vector clock is a map node -> counter:
//   - Increment(node):  bump the local node's counter ("I did work").
//   - Merge(other):     element-wise max — absorb everything the other
//                       replica has seen.
//   - Compare(other):   < / > / == / CONCURRENT — if one clock dominates the
//                       other (all entries <=, at least one <) the events are
//                       causally ordered; if some entries are greater and
//                       some less, the updates are CONCURRENT — a genuine
//                       conflict no wall-clock timestamp can order.
//
// Demo (deterministic, scripted):
//   PART A — R1 updates x=1 and R2 updates x=2 with NO communication between
//   them. Their clocks cross -> CONCURRENT, detected and printed (the conflict
//   vector clocks can detect but Last-Write-Wins cannot).
//   PART B — a causal chain: R1 updates x=1, SENDS its state to R2 (R2
//   merges), then R2 updates. R1's clock dominates R2's pre-update clock and
//   R2's final clock dominates R1's -> causally ordered, printed as <.
package main

import (
	"fmt"
	"sort"
)

// VectorClock maps replica/node ids to per-node counters.
type VectorClock map[string]int

// NewVectorClock returns a clock with one zeroed counter per node id, so
// printing is stable and comparisons never miss a node.
func NewVectorClock(ids ...string) VectorClock {
	vc := VectorClock{}
	for _, id := range ids {
		vc[id] = 0
	}
	return vc
}

// Increment records that the local replica performed an event.
func (vc VectorClock) Increment(node string) {
	vc[node]++
}

// Merge absorbs every counter from other (element-wise max). A replica does
// this when it receives state/messages from another replica, so its clock
// thereafter "knows about" everything the sender had seen.
func (vc VectorClock) Merge(other VectorClock) {
	for node, cnt := range other {
		if cnt > vc[node] {
			vc[node] = cnt
		}
	}
}

// compareResult is a named type so verdict labels read clearly.
type compareResult int

const (
	less       compareResult = -1 // vc <  other: vc happened-before other
	greater    compareResult = 1  // vc >  other: other happened-before vc
	equal      compareResult = 0  // vc == other: identical histories
	concurrent compareResult = 2  // vc || other: neither happened-before the other
)

// Compare returns less, greater, equal, or concurrent for vc vs other.
// Two sweeps (each clock's entries vs the other's) detect any pair of
// crossing counters — that pair means neither clock dominates.
func (vc VectorClock) Compare(other VectorClock) compareResult {
	sawLess, sawGreater := false, false
	for n, a := range vc {
		if b := other[n]; a < b {
			sawLess = true
		} else if a > b {
			sawGreater = true
		}
	}
	for n, b := range other {
		if a := vc[n]; a < b {
			sawLess = true
		} else if a > b {
			sawGreater = true
		}
	}
	switch {
	case sawLess && sawGreater:
		return concurrent // some entries greater, some less -> concurrent
	case sawLess:
		return less
	case sawGreater:
		return greater
	default:
		return equal
	}
}

// String renders the clock with node ids sorted, so output is deterministic.
func (vc VectorClock) String() string {
	ids := make([]string, 0, len(vc))
	for id := range vc {
		ids = append(ids, id)
	}
	sort.Strings(ids)
	s := "{"
	for i, id := range ids {
		if i > 0 {
			s += ", "
		}
		s += fmt.Sprintf("%s:%d", id, vc[id])
	}
	return s + "}"
}

// label turns a compareResult into a human-readable verdict.
func label(v compareResult) string {
	switch v {
	case less:
		return "<  (happened-before: the left clock's events caused the right's)"
	case greater:
		return ">  (happened-before: the right clock's events caused the left's)"
	case equal:
		return "== (identical histories)"
	default:
		return "CONCURRENT (neither happened-before the other — a real conflict)"
	}
}

func main() {
	fmt.Println("=== Vector Clocks: making happened-before explicit ===")
	fmt.Println("(VC = vector clock, printed after every event; Compare() verdict shown each time)")
	fmt.Println()

	// PART A: R1 updates x=1 and R2 updates x=2 with NO communication —
	// their clocks should come out CONCURRENT.
	fmt.Println("--- PART A: two updates with NO communication between replicas ---")
	r1 := NewVectorClock("R1", "R2")
	r2 := NewVectorClock("R1", "R2")

	fmt.Printf("  initial        R1=%v  R2=%v\n", r1, r2)

	r1.Increment("R1") // R1 updates x=1
	fmt.Printf("  R1 updates x=1        R1=%v\n", r1)

	r2.Increment("R2") // R2 updates x=2
	fmt.Printf("  R2 updates x=2        R2=%v\n", r2)

	verdict := r1.Compare(r2)
	fmt.Printf("  Compare(R1, R2) = %s\n", label(verdict))
	if verdict == concurrent {
		fmt.Println("  => DETECTED: the two updates are CONCURRENT — neither 'happened-before' the other, so no")
		fmt.Println("     wall-clock timestamp can correctly order them. LWW would silently pick a loser; vector")
		fmt.Println("     clocks detect the conflict and can surface it to the user.")
	}

	// PART B: causal chain — R1 updates x=1, sends its state to R2 (R2
	// merges), then R2 updates. R1's event must be ordered BEFORE R2's.
	fmt.Println()
	fmt.Println("--- PART B: a causally-related sequence (R1 updates -> sends to R2 -> R2 updates) ---")
	r1 = NewVectorClock("R1", "R2")
	r2 = NewVectorClock("R1", "R2")

	r1.Increment("R1") // R1 updates x=1
	fmt.Printf("  R1 updates x=1        R1=%v\n", r1)

	r2.Merge(r1) // R1 sends its state to R2; R2 absorbs it
	fmt.Printf("  R1 sends state -> R2  R2=%v   (R2 merged R1's clock)\n", r2)

	r2.Increment("R2") // R2 updates (causally AFTER R1's update)
	fmt.Printf("  R2 updates            R2=%v\n", r2)

	verdict = r1.Compare(r2)
	fmt.Printf("  Compare(R1, R2) = %s\n", label(verdict))
	if verdict == less {
		fmt.Println("  => ORDERED: R1's clock is dominated by R2's final clock (R1:1<=R1:1, R2:0<R2:1), so R1's")
		fmt.Println("     update happened-before R2's — every replica will agree on this order, which is exactly")
		fmt.Println("     the guarantee causal consistency needs.")
	}

	fmt.Println()
	fmt.Println("--- SUMMARY ---")
	fmt.Println("Vector clocks turn happened-before into arithmetic: Merge = element-wise max, Compare =")
	fmt.Println("dominance check. Domination -> causally ordered; crossing counters -> CONCURRENT conflict.")
	fmt.Println("Cost: O(#replicas) metadata per value, growing without bound if a replica never retires.")
}
