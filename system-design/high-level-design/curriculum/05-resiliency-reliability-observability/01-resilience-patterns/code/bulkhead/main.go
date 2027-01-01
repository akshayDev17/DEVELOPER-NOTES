// Bulkhead demo — one shared worker pool vs isolated per-feature pools.
//
// Why it matters: a slow or failing feature must not be able to consume ALL of
// a system's capacity. The bulkhead pattern isolates resources (thread pools,
// connections, queues) per dependency/feature — like the watertight
// compartments of a ship: a leak in one compartment floods only that
// compartment and does not sink the ship. (Named by Michael Nygard in
// "Release It!", 2007.)
//
// Here feature A is slow (200ms/task) and feature B is fast (20ms/task).
//   - Shared pool (4 workers): B's tasks queue behind A's and their latency
//     balloons — starvation.
//   - Bulkhead (2 workers per feature): B finishes quickly, unaffected by A —
//     isolation, at the cost of statically partitioning capacity.
//
// Deterministic: time.Sleep only simulates work; all goroutines are joined
// before any summary is printed, and B latencies are sorted before printing.
package main

import (
	"fmt"
	"sort"
	"sync"
	"time"
)

const (
	aWork   = 200 * time.Millisecond
	bWork   = 20 * time.Millisecond
	numA    = 10 // slow A-tasks
	numB    = 10 // fast B-tasks
	taskBuf = 64 // buffered channels so submits never block the driver
)

type task struct {
	name   string
	work   time.Duration
	onDone func() // optional completion hook (records B-task latency)
}

// workerPool is a fixed-size pool of goroutine workers pulling from a channel.
type workerPool struct {
	jobs chan task
	wg   sync.WaitGroup
}

func newWorkerPool(n int) *workerPool {
	p := &workerPool{jobs: make(chan task, taskBuf)}
	for i := 0; i < n; i++ {
		p.wg.Add(1)
		go func() {
			defer p.wg.Done()
			for t := range p.jobs {
				time.Sleep(t.work) // simulate the work — the ONLY real time use
				if t.onDone != nil {
					t.onDone()
				}
			}
		}()
	}
	return p
}

func (p *workerPool) submit(t task) { p.jobs <- t }

func (p *workerPool) closeAndWait() {
	close(p.jobs)
	p.wg.Wait()
}

// runSetup executes 10 A-tasks + 10 B-tasks on the given pools and returns the
// sorted B-task completion latencies (measured from setup start).
func runSetup(name string, poolA, poolB *workerPool) []time.Duration {
	fmt.Printf("\n=== %s ===\n", name)
	start := time.Now()

	var mu sync.Mutex
	var bLat []time.Duration
	record := func() {
		mu.Lock()
		bLat = append(bLat, time.Since(start))
		mu.Unlock()
	}

	// submit all A-tasks first, then all B-tasks: in the shared pool the B
	// tasks end up queued BEHIND the A tasks in the channel.
	for i := 0; i < numA; i++ {
		poolA.submit(task{name: fmt.Sprintf("A%d", i), work: aWork})
	}
	for i := 0; i < numB; i++ {
		poolB.submit(task{name: fmt.Sprintf("B%d", i), work: bWork, onDone: record})
	}

	// close each DISTINCT pool once and join every worker before summarizing
	pools := []*workerPool{poolA}
	if poolB != poolA {
		pools = append(pools, poolB)
	}
	for _, p := range pools {
		p.closeAndWait()
	}

	sort.Slice(bLat, func(i, j int) bool { return bLat[i] < bLat[j] })
	fmt.Println("B-task completion latencies (sorted, ms):")
	fmt.Print("  ")
	for i, d := range bLat {
		if i > 0 {
			fmt.Print(" ")
		}
		fmt.Printf("%4d", d.Milliseconds())
	}
	fmt.Println()
	return bLat
}

func minMax(lat []time.Duration) (time.Duration, time.Duration) {
	return lat[0], lat[len(lat)-1]
}

func main() {
	fmt.Println("Bulkhead demo: feature A = 10 slow tasks (200ms each), feature B = 10 fast tasks (20ms each)")
	fmt.Println("Same workload, two resource layouts.")

	// Setup 1 — ONE shared 4-worker pool for both features.
	shared := newWorkerPool(4)
	sharedLat := runSetup("SHARED POOL (4 workers for A and B together)", shared, shared)

	// Setup 2 — bulkhead: separate 2-worker pools per feature.
	poolA := newWorkerPool(2)
	poolB := newWorkerPool(2)
	bulkLat := runSetup("BULKHEAD (isolated pools: 2 workers for A, 2 workers for B)", poolA, poolB)

	loS, hiS := minMax(sharedLat)
	loB, hiB := minMax(bulkLat)

	fmt.Println("\n--- summary: starvation vs isolation ---")
	fmt.Printf("shared pool:  B finished between ~%dms and ~%dms — its tasks queued behind\n", loS.Milliseconds(), hiS.Milliseconds())
	fmt.Printf("              the 10 slow A-tasks and starved (A monopolizes all 4 workers).\n")
	fmt.Printf("bulkhead:     B finished between ~%dms and ~%dms — its own 2 workers were\n", loB.Milliseconds(), hiB.Milliseconds())
	fmt.Printf("              never touched by A, so B stays fast even while A is stuck.\n")
	fmt.Println("trade-off:    isolation is static partitioning — if A is idle, B cannot borrow")
	fmt.Println("              A's workers, so bulkhead sizing must match each feature's real")
	fmt.Println("              load profile (too small -> false contention, too big -> no isolation).")
}
