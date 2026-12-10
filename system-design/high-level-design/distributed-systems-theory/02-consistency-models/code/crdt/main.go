// Command crdt demonstrates two Conflict-free Replicated Data Types (CRDTs)
// (Shapiro et al. 2011): replicas converge WITHOUT coordination because the
// merge function is commutative, associative, and idempotent — the merged
// state is identical no matter the order in which replicas exchange state.
//
//   1. G-Counter (grow-only counter): map node -> count. Inc bumps the local
//      node; Value sums all entries; Merge takes the element-wise max.
//      Three replicas increment CONCURRENTLY (R1:2, R2:3, R3:1), then merge
//      pairwise in DIFFERENT orders — every replica converges to 2+3+1=6.
//
//   2. LWW-Register: a (value, timestamp) pair. Set(ts, v) stores a pair;
//      Merge keeps the higher timestamp (a total order, so the merge is a
//      valid join and convergence needs no user input). Two replicas set
//      CONCURRENTLY; whichever timestamp is higher wins on both.
//
// Fully deterministic: single-threaded, scripted merges.
package main

import (
	"fmt"
	"sort"
)

// G-Counter: grow-only counter CRDT.

// GCounter maps node id -> number of increments that node has performed.
type GCounter struct {
	counters map[string]int
}

// NewGCounter returns an empty grow-only counter.
func NewGCounter() *GCounter {
	return &GCounter{counters: map[string]int{}}
}

// Inc records one increment on behalf of node.
func (g *GCounter) Inc(node string) {
	g.counters[node]++
}

// Value is the counter's total — the SUM of every node's count.
func (g *GCounter) Value() int {
	total := 0
	for _, c := range g.counters {
		total += c
	}
	return total
}

// Merge absorbs other via element-wise max. max is commutative, associative,
// and idempotent, so merging in ANY order converges — this is what makes the
// G-Counter conflict-free.
func (g *GCounter) Merge(other *GCounter) {
	for node, c := range other.counters {
		if c > g.counters[node] {
			g.counters[node] = c
		}
	}
}

// String renders the per-node counts with sorted ids for deterministic output.
func (g *GCounter) String() string {
	ids := make([]string, 0, len(g.counters))
	for id := range g.counters {
		ids = append(ids, id)
	}
	sort.Strings(ids)
	s := "{"
	for i, id := range ids {
		if i > 0 {
			s += ", "
		}
		s += fmt.Sprintf("%s:%d", id, g.counters[id])
	}
	return s + "}"
}

// LWW-Register: last-writer-wins register CRDT.

// LWWRegister holds a value plus a monotonic timestamp; the higher timestamp
// wins on merge.
type LWWRegister struct {
	value     string
	timestamp int64
}

// Set stores v with timestamp ts. (A real LWW-Register would only accept
// ts >= current; here we simply record the pair — the demo's merges decide.)
func (r *LWWRegister) Set(ts int64, v string) {
	r.value = v
	r.timestamp = ts
}

// Merge keeps the pair with the higher timestamp (tie-broken by value so the
// merge stays a total order). Both replicas applying this rule converge.
func (r *LWWRegister) Merge(other *LWWRegister) {
	if other.timestamp > r.timestamp ||
		(other.timestamp == r.timestamp && other.value > r.value) {
		*r = *other
	}
}

func (r *LWWRegister) String() string {
	return fmt.Sprintf("(%q @ ts=%d)", r.value, r.timestamp)
}

// Demo

// demoGCounter runs the G-Counter convergence scenario and reports a
// "CONVERGED" verdict when all three replicas agree.
func demoGCounter() {
	fmt.Println("--- G-Counter: 3 replicas increment CONCURRENTLY, then merge in DIFFERENT orders ---")

	// Three independent replicas, each having performed its local increments
	// with no communication: R1:2, R2:3, R3:1.
	r1 := NewGCounter()
	r2 := NewGCounter()
	r3 := NewGCounter()
	r1.Inc("R1")
	r1.Inc("R1")
	r2.Inc("R2")
	r2.Inc("R2")
	r2.Inc("R2")
	r3.Inc("R3")
	fmt.Printf("  replica R1 after 2 local increments: %v  value=%d\n", r1, r1.Value())
	fmt.Printf("  replica R2 after 3 local increments: %v  value=%d\n", r2, r2.Value())
	fmt.Printf("  replica R3 after 1 local increment : %v  value=%d\n", r3, r3.Value())
	fmt.Println("  (diverged: each replica only knows its own increments — yet no coordination happened)")

	// Each replica now merges with the others, but in a DIFFERENT pairwise
	// order. Order-independence (commutativity + associativity) is the point.
	// Replica A: R1 <- R2 <- R3
	a := NewGCounter()
	a.Merge(r1)
	fmt.Printf("  A = R1            -> %v  value=%d\n", a, a.Value())
	a.Merge(r2)
	fmt.Printf("  A.Merge(R2)       -> %v  value=%d\n", a, a.Value())
	a.Merge(r3)
	fmt.Printf("  A.Merge(R3)       -> %v  value=%d\n", a, a.Value())

	// Replica B: R2 <- R3 <- R1 (different order)
	b := NewGCounter()
	b.Merge(r2)
	fmt.Printf("  B = R2            -> %v  value=%d\n", b, b.Value())
	b.Merge(r3)
	fmt.Printf("  B.Merge(R3)       -> %v  value=%d\n", b, b.Value())
	b.Merge(r1)
	fmt.Printf("  B.Merge(R1)       -> %v  value=%d\n", b, b.Value())

	// Replica C: R3 <- R1 <- R2 (yet another order)
	c := NewGCounter()
	c.Merge(r3)
	fmt.Printf("  C = R3            -> %v  value=%d\n", c, c.Value())
	c.Merge(r1)
	fmt.Printf("  C.Merge(R1)       -> %v  value=%d\n", c, c.Value())
	c.Merge(r2)
	fmt.Printf("  C.Merge(R2)       -> %v  value=%d\n", c, c.Value())

	if a.Value() == 6 && b.Value() == 6 && c.Value() == 6 {
		fmt.Println("  => CONVERGED: all three replicas agree on total = 6 (2+3+1), despite merging in different")
		fmt.Println("     orders and never coordinating. Element-wise max made the merge harmless by construction.")
	}
}

// demoLWWRegister runs the LWW-Register convergence scenario.
func demoLWWRegister() {
	fmt.Println()
	fmt.Println("--- LWW-Register: two CONCURRENT sets, merge -> higher timestamp wins on both replicas ---")

	// Two replicas start with the same initial value and timestamp.
	ra := &LWWRegister{value: "initial", timestamp: 0}
	rb := &LWWRegister{value: "initial", timestamp: 0}
	fmt.Printf("  replica A: %v\n", ra)
	fmt.Printf("  replica B: %v\n", rb)

	// Concurrent writes with NO communication: A writes at ts=10, B at ts=20.
	ra.Set(10, "value-from-A")
	rb.Set(20, "value-from-B")
	fmt.Printf("  A.Set(ts=10, \"value-from-A\")   -> A: %v\n", ra)
	fmt.Printf("  B.Set(ts=20, \"value-from-B\")   -> B: %v\n", rb)
	fmt.Println("  (concurrent: neither replica knows about the other's write — a genuine conflict)")

	// Both replicas merge the other's state; the higher timestamp wins, so
	// each ends up with the SAME winning pair.
	ra.Merge(rb)
	rb.Merge(ra)
	fmt.Printf("  A.Merge(B) -> A: %v\n", ra)
	fmt.Printf("  B.Merge(A) -> B: %v\n", rb)

	if ra.timestamp == 20 && rb.timestamp == 20 && ra.value == "value-from-B" && rb.value == "value-from-B" {
		fmt.Println("  => CONVERGED: both replicas now hold (\"value-from-B\" @ ts=20) — the higher timestamp won")
		fmt.Println("     deterministically. (Caveat: LWW's 'winner' is the clock, not correctness; a fast-skewed")
		fmt.Println("     clock can win unfairly.)")
	}
}

func main() {
	fmt.Println("=== CRDTs: Conflict-free Replicated Data Types — convergence WITHOUT coordination ===")
	fmt.Println("(merge = commutative + associative + idempotent, so any merge order converges)")
	fmt.Println()

	demoGCounter()
	demoLWWRegister()

	fmt.Println()
	fmt.Println("--- SUMMARY ---")
	fmt.Println("G-Counter:  merge = element-wise max (a join); Value = sum. No lost increments, ever — but it")
	fmt.Println("            only grows, so decrements need a PN-Counter. LWW-Register: merge = higher timestamp")
	fmt.Println("            (a total order); converges, but the 'winner' is decided by the clock, not correctness.")
	fmt.Println("Mental model: instead of detecting conflicts and asking the user (vector clocks), CRDTs design")
	fmt.Println("the merge so every replica computes the same answer — merging is harmless BY CONSTRUCTION.")
}
