// Command pacelc demonstrates the "Else" branch of the PACELC theorem:
// when there is NO partition, the remaining trade-off is Latency (L)
// vs Consistency (C).
//
// We replicate writes to two replicas (R1 = local, R2 = remote) using
// two strategies:
//
//   - STRONG: the write waits for BOTH replicas to ack -> higher write
//     latency, but every read is always consistent (fresh).
//   - ASYNC: the write returns after the local ack only; R2 catches up
//     asynchronously -> lower write latency, but reads from R2 may see
//     stale values until it catches up.
//
// A seeded rand makes the run reproducible; timing uses time.Sleep to
// simulate network/replication latency. All replicas are mutex-guarded
// because ASYNC catch-up runs in goroutines.
package main

import (
	"fmt"
	"math/rand"
	"sync"
	"time"
)

const (
	numWrites     = 20
	localLatency  = 5 * time.Millisecond  // ack time of the local replica
	remoteLatency = 20 * time.Millisecond // ack time of the remote replica
	readDelay     = 15 * time.Millisecond // client waits before reading R2
)

// replica is one copy of the key-value store, safe for concurrent use.
type replica struct {
	mu   sync.Mutex
	data map[string]int
}

func newReplica() *replica { return &replica{data: make(map[string]int)} }

func (r *replica) read(key string) (int, bool) {
	r.mu.Lock()
	defer r.mu.Unlock()
	v, ok := r.data[key]
	return v, ok
}

func (r *replica) write(key string, val int) {
	r.mu.Lock()
	defer r.mu.Unlock()
	r.data[key] = val
}

// runStrategy replays numWrites writes under one strategy and reports the
// average write latency and how many of the numWrites reads were stale.
func runStrategy(name string, rng *rand.Rand) (avg time.Duration, stale, fresh int) {
	r1, r2 := newReplica(), newReplica()
	var total time.Duration
	var wg sync.WaitGroup

	for i := 0; i < numWrites; i++ {
		val := i + 1
		start := time.Now()

		switch name {
		case "STRONG":
			// Wait for both replicas to ack, then write both: consistent.
			time.Sleep(localLatency + remoteLatency)
			r1.write("k", val)
			r2.write("k", val)
		case "ASYNC":
			// Local ack only; R2 catches up on its own schedule: fast.
			// Draw the catch-up delay HERE (main goroutine) so the seeded
			// rand is never touched from multiple goroutines.
			time.Sleep(localLatency)
			r1.write("k", val)
			catchUp := time.Duration(10+rng.Intn(30)) * time.Millisecond // 10..39ms
			wg.Add(1)
			go func(v int, d time.Duration) {
				defer wg.Done()
				time.Sleep(d)
				r2.write("k", v)
			}(val, catchUp)
		}
		total += time.Since(start)

		// Client reads R2 after a fixed delay: stale until catch-up lands.
		time.Sleep(readDelay)
		if got, _ := r2.read("k"); got == val {
			fresh++
		} else {
			stale++
		}
	}
	wg.Wait() // make sure every async catch-up finished before we exit
	return total / numWrites, stale, fresh
}

func main() {
	rng := rand.New(rand.NewSource(42)) // seeded -> reproducible run

	fmt.Println("=== PACELC demo: no partition (Else branch) -> Latency vs Consistency ===")
	fmt.Println()

	strongAvg, strongStale, strongFresh := runStrategy("STRONG", rng)
	asyncAvg, asyncStale, asyncFresh := runStrategy("ASYNC", rng)

	ms := func(d time.Duration) string { return fmt.Sprintf("%.1f ms", float64(d)/float64(time.Millisecond)) }

	fmt.Println("strategy   avg write latency   stale reads (of 20)   always-fresh reads")
	fmt.Printf("STRONG     %-19s %-22d %d\n", ms(strongAvg), strongStale, strongFresh)
	fmt.Printf("ASYNC      %-19s %-22d %d\n", ms(asyncAvg), asyncStale, asyncFresh)

	fmt.Println()
	fmt.Println("CONCLUSION: with no partition (the 'E' in PACELC), ASYNC chose low")
	fmt.Printf("latency (%.1f ms avg) and paid for it with %d stale reads out of %d;\n",
		float64(asyncAvg)/float64(time.Millisecond), asyncStale, numWrites)
	fmt.Printf("STRONG chose consistency (0 stale reads) and paid with higher latency\n")
	fmt.Printf("(%.1f ms avg, ~%.1fx slower). That is the E -> L-vs-C trade-off.\n",
		float64(strongAvg)/float64(time.Millisecond),
		float64(strongAvg)/float64(asyncAvg))
}
