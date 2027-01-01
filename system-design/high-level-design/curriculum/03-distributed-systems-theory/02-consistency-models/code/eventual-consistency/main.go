// Command eventual-consistency simulates asynchronous replication between two
// replicas (A and B) with a background sync goroutine.
//
// Timeline (deterministic, scripted):
//
//	t=0ms    write k=v on replica A -> ACCEPTED and acknowledged immediately
//	         (the write path never blocks — availability over coordination)
//	t=30ms   read k on replica B    -> STALE (key not replicated yet)
//	t=200ms  background sync goroutine pushes A's state to B -> applied
//	t=260ms  read k on replica B    -> FRESH (v)
//
// The sync delay is simulated with time.Sleep in the background goroutine;
// timeline sleeps guarantee the printed ordering, and wg.Wait() before the
// final summary ensures the sync goroutine has finished.
package main

import (
	"fmt"
	"sync"
	"time"
)

// syncDelay is how often the background goroutine replicates A's state to B.
const syncDelay = 200 * time.Millisecond

// replica is a tiny single-key-value store.
type replica struct {
	mu    sync.Mutex
	name  string
	store map[string]string
}

// write stores k=v locally and returns immediately (async replication).
func (r *replica) write(k, v string) {
	r.mu.Lock()
	defer r.mu.Unlock()
	r.store[k] = v
}

// read returns the value of k, or ok=false if the key is not (yet) present.
func (r *replica) read(k string) (string, bool) {
	r.mu.Lock()
	defer r.mu.Unlock()
	v, ok := r.store[k]
	return v, ok
}

// snapshot returns a copy of the replica's whole store (safe to hand to
// another goroutine without holding this replica's lock).
func (r *replica) snapshot() map[string]string {
	r.mu.Lock()
	defer r.mu.Unlock()
	s := make(map[string]string, len(r.store))
	for k, v := range r.store {
		s[k] = v
	}
	return s
}

// apply overwrites the local store with the given snapshot.
func (r *replica) apply(s map[string]string) {
	r.mu.Lock()
	defer r.mu.Unlock()
	for k, v := range s {
		r.store[k] = v
	}
}

// msSince labels timeline events with elapsed milliseconds.
func msSince(start time.Time) int {
	return int(time.Since(start) / time.Millisecond)
}

func main() {
	fmt.Println("=== Eventual Consistency: async replication between two replicas ===")
	fmt.Println("(write returns immediately; the replica catches up in the background)")
	fmt.Println()

	start := time.Now()

	replicaA := &replica{name: "A", store: map[string]string{}}
	replicaB := &replica{name: "B", store: map[string]string{}}

	// Background async-replication goroutine: after syncDelay, push A's full
	// state to B. (A real system would do this periodically / on write; one
	// round is enough to show the convergence behavior.)
	var wg sync.WaitGroup
	wg.Add(1)
	go func() {
		defer wg.Done()
		time.Sleep(syncDelay) // simulated replication lag
		replicaB.apply(replicaA.snapshot())
		fmt.Printf("t=%3dms  sync applied: background goroutine pushed replica A's state to B\n", msSince(start))
	}()

	// t=0ms: write accepted on A — acknowledged immediately, nothing blocks.
	replicaA.write("k", "v")
	fmt.Printf("t=%3dms  write k=v accepted on replica A (returns immediately; NOT yet on B)\n", msSince(start))

	// t=30ms: read on B -> stale (replication hasn't happened yet).
	time.Sleep(30 * time.Millisecond)
	if _, ok := replicaB.read("k"); !ok {
		fmt.Printf("t=%3dms  read k on replica B -> STALE (key not yet replicated; read sees nothing)\n", msSince(start))
	}

	// t=260ms: after the sync lands, read on B -> fresh.
	time.Sleep(230 * time.Millisecond) // 30ms + 230ms = 260ms > 200ms sync delay
	if v, ok := replicaB.read("k"); ok {
		fmt.Printf("t=%3dms  read k on replica B -> fresh: %q\n", msSince(start), v)
	}

	// Wait for the background goroutine so the final summary is always
	// printed after the "sync applied" line.
	wg.Wait()

	fmt.Println()
	fmt.Println("--- SUMMARY ---")
	fmt.Println("Writes never block: replica A acknowledged k=v at t=0 with ZERO coordination, which is why")
	fmt.Println("eventually-consistent systems (Cassandra, DynamoDB, DNS) can serve writes during partitions.")
	fmt.Println("The cost: reads on other replicas are STALE until the async replication lands (here ~200ms).")
	fmt.Println("Once writes stop and replication catches up, both replicas CONVERGE on k=v — eventual")
	fmt.Println("consistency guarantees convergence, not freshness at every instant.")
}
