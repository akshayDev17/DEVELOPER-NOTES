// Command linearizability demonstrates WHY real-time ordering matters.
//
// Two single-register types are compared:
//   - LinearizableRegister: the mutex makes a write visible BEFORE Write()
//     returns — the return instant IS the linearization point, so any later
//     read sees the new value.
//   - EventuallyConsistentRegister: Write() acknowledges immediately, but a
//     background goroutine makes the value VISIBLE to readers only after a
//     simulated 150ms propagation delay. Reads in between return the OLD
//     value even though the write completed in real time long ago — a
//     real-time-ordering violation, legal under eventual consistency.
//
// Scripted, deterministic timeline:
//
//	t=0ms   write(1)   -> acknowledged by BOTH registers
//	t=50ms  read()     -> linearizable=1   eventually-consistent=0 (STALE)
//	t=300ms read()     -> linearizable=1   eventually-consistent=1
//
// At t=50ms the EC register returns 0 for a read that STARTED AND COMPLETED
// after an acknowledged write — exactly what linearizability forbids.
package main

import (
	"fmt"
	"sync"
	"time"
)

// propagationDelay simulates how long a write to the EC register takes to
// become visible (async replication to the readable copy).
const propagationDelay = 150 * time.Millisecond

// LinearizableRegister is a single-register object whose operations are
// atomic: Write mutates the visible value under a mutex and only THEN
// returns, so the write takes effect at a single instant (its linearization
// point) between start and end — every read that starts later sees it.
type LinearizableRegister struct {
	mu    sync.Mutex
	value int
}

// Write stores v and returns only when v is already visible to Read.
func (r *LinearizableRegister) Write(v int) {
	r.mu.Lock()
	defer r.mu.Unlock()
	r.value = v // <- linearization point: visible to any later Read
}

// Read returns the current visible value.
func (r *LinearizableRegister) Read() int {
	r.mu.Lock()
	defer r.mu.Unlock()
	return r.value
}

// EventuallyConsistentRegister acknowledges writes immediately but makes them
// visible only after a propagation delay. Write() returns right away ("done"),
// while a background goroutine applies the pending value to the readable
// field later — readers keep seeing the OLD value in between.
type EventuallyConsistentRegister struct {
	mu      sync.Mutex
	value   int  // the VISIBLE value returned by Read
	pending *int // non-nil while a write is still propagating
	delay   time.Duration
}

// NewEventuallyConsistentRegister creates a register with the given delay.
func NewEventuallyConsistentRegister(delay time.Duration) *EventuallyConsistentRegister {
	return &EventuallyConsistentRegister{delay: delay}
}

// Write acknowledges v immediately and schedules a background goroutine that
// makes v visible after the propagation delay.
func (r *EventuallyConsistentRegister) Write(v int) {
	r.mu.Lock()
	p := v
	r.pending = &p // staged, but NOT yet visible
	r.mu.Unlock()

	go func() {
		time.Sleep(r.delay) // simulated network/replication latency
		r.mu.Lock()
		if r.pending != nil {
			r.value = *r.pending // <- NOW visible to readers
			r.pending = nil
		}
		r.mu.Unlock()
	}()
}

// Read returns the currently visible value — possibly stale.
func (r *EventuallyConsistentRegister) Read() int {
	r.mu.Lock()
	defer r.mu.Unlock()
	return r.value
}

// msSince labels timeline events with elapsed milliseconds.
func msSince(start time.Time) int {
	return int(time.Since(start) / time.Millisecond)
}

func main() {
	fmt.Println("=== Why Real-Time Ordering Matters: Linearizable vs Eventually-Consistent Register ===")
	fmt.Println("(all times are elapsed milliseconds from program start; the timeline is scripted)")
	fmt.Println()

	lin := &LinearizableRegister{}
	ec := NewEventuallyConsistentRegister(propagationDelay)

	start := time.Now()

	// --- t=0ms: write(1) — acknowledged by both registers. The linearizable
	// register is already showing 1; the EC register only staged it.
	lin.Write(1)
	ec.Write(1)
	fmt.Printf("t=%3dms  write(1)  -> ACKNOWLEDGED by both registers (value staged, not yet visible on EC)\n", msSince(start))

	// --- t=50ms: read — starts AND completes after the acknowledged write.
	// Linearizable: 1 (visible at write completion). EC: 0 (still stale).
	time.Sleep(50 * time.Millisecond)
	lv := lin.Read()
	ev := ec.Read()
	fmt.Printf("t=%3dms  read()    -> linearizable=%d   eventually-consistent=%d\n", msSince(start), lv, ev)
	if ev == 0 {
		fmt.Println("             ^ a read that STARTED AND COMPLETED after the acknowledged write saw the OLD value")
		fmt.Println("               -> real-time ordering VIOLATED (legal under eventual consistency, illegal under linearizability)")
	}

	// --- t=300ms: read — the 150ms propagation is long over; both agree now.
	time.Sleep(250 * time.Millisecond)
	lv2 := lin.Read()
	ev2 := ec.Read()
	fmt.Printf("t=%3dms  read()    -> linearizable=%d   eventually-consistent=%d\n", msSince(start), lv2, ev2)

	fmt.Println()
	fmt.Println("--- SUMMARY ---")
	fmt.Println("LinearizableRegister:     Write returns ONLY when the value is visible; the mutex gives every")
	fmt.Println("                          operation a single atomic instant (linearization point) between start")
	fmt.Println("                          and end, so a read after an acknowledged write ALWAYS sees it.")
	fmt.Println("EventuallyConsistentReg.: Write returns immediately (low latency!) but visibility lags by the")
	fmt.Println("                          propagation delay, so a read can return the old value for a read that")
	fmt.Println("                          began after the write completed in real time — linearizability is")
	fmt.Println("                          traded away for availability. That is the CAP 'C vs A' choice.")
}
