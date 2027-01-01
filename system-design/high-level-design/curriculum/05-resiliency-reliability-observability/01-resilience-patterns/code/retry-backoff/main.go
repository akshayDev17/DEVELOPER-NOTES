// Retry with exponential backoff: no jitter vs full jitter.
//
// Why it matters: retrying in lockstep recreates the failure you are retrying
// from — the "thundering herd". When N clients observe the same outage they
// compute the SAME backoff delays, so without jitter they all re-hit the
// service at the same instant, re-creating the burst that broke it. Jitter
// randomizes each delay so the herd is spread out and every retry arrives
// alone. (Pattern source: Marc Brooker, "Exponential Backoff and Jitter", AWS.)
//
// Deterministic: 8 client goroutines, each with its own seeded rand source,
// compute retry schedules on a simulated clock and record the instant of every
// retry. The endpoint is scripted to fail attempts 0-3 and succeed on attempt
// 4, so every client makes exactly 4 retries — a clean histogram. The same
// lockstep-vs-spread pattern holds on a real wall clock.
package main

import (
	"fmt"
	"math"
	"math/rand"
	"sort"
	"strings"
	"sync"
)

const (
	numClients  = 8
	maxAttempts = 5   // attempts 0..4; the endpoint succeeds only on attempt 4
	baseDelay   = 4.0 // base * 2^attempt, in simulated time units
)

// retryEvent records one client's retry landing at a simulated instant.
type retryEvent struct {
	client  int
	attempt int     // 1..4 (attempt 0 is the initial call, not a retry)
	time    float64 // simulated wall-clock instant of this retry
}

// delayNoJitter is the pure exponential backoff: base * 2^attempt. Every
// client computes the same value, which is exactly the problem.
func delayNoJitter(attempt int) float64 {
	return baseDelay * math.Pow(2, float64(attempt))
}

// delayFullJitter randomizes the delay uniformly in [0, delay] so clients stop
// marching in lockstep.
func delayFullJitter(rng *rand.Rand, attempt int) float64 {
	return rng.Float64() * delayNoJitter(attempt)
}

// runClient simulates one client: attempt 0 at t=0, then backoff delays before
// each retry (attempts 1..4). The endpoint call itself always fails until the
// final attempt, so every client performs the same number of retries. Events
// are appended under mu so goroutine scheduling cannot corrupt the data.
func runClient(id int, jitter bool, events *[]retryEvent, mu *sync.Mutex) {
	rng := rand.New(rand.NewSource(int64(42 + id))) // per-client seed -> reproducible
	t := 0.0
	for attempt := 0; attempt < maxAttempts; attempt++ {
		if attempt > 0 {
			var d float64
			if jitter {
				d = delayFullJitter(rng, attempt-1)
			} else {
				d = delayNoJitter(attempt - 1)
			}
			t += d
			mu.Lock()
			*events = append(*events, retryEvent{client: id, attempt: attempt, time: t})
			mu.Unlock()
		}
		// (the endpoint call itself is scripted: fails attempts 0..3, succeeds on 4)
	}
}

// histogram buckets retry instants by integer time unit: bucket k holds the
// retries that landed with time in [k, k+1). A bucket with many retries = many
// clients hammering the service at (nearly) the same instant.
type histogram struct {
	buckets map[int][]int // bucket -> client IDs that retried there
	keys    []int         // sorted bucket keys
}

func buildHistogram(events []retryEvent) histogram {
	h := histogram{buckets: map[int][]int{}}
	for _, e := range events {
		b := int(e.time)
		h.buckets[b] = append(h.buckets[b], e.client)
	}
	for k := range h.buckets {
		h.keys = append(h.keys, k)
	}
	sort.Ints(h.keys)
	return h
}

func (h histogram) maxConcurrent() int {
	m := 0
	for _, k := range h.keys {
		if n := len(h.buckets[k]); n > m {
			m = n
		}
	}
	return m
}

func printHistogram(h histogram) {
	for _, k := range h.keys {
		ids := h.buckets[k]
		fmt.Printf("    t in [%2d,%2d): %2d retries %-8s clients=%v\n",
			k, k+1, len(ids), strings.Repeat("#", len(ids)), ids)
	}
}

func main() {
	// run one strategy to completion: spawn N clients, ALWAYS join before
	// touching the collected events.
	run := func(jitter bool) []retryEvent {
		var events []retryEvent
		var mu sync.Mutex
		var wg sync.WaitGroup
		for id := 0; id < numClients; id++ {
			wg.Add(1)
			go func(id int) {
				defer wg.Done()
				runClient(id, jitter, &events, &mu)
			}(id)
		}
		wg.Wait()
		return events
	}

	fmt.Println("Retry backoff demo: 8 clients, 5 attempts each; endpoint fails attempts 0-3, succeeds on 4")
	fmt.Printf("delay(attempt n) = base * 2^n with base = %.0f simulated time units\n\n", baseDelay)

	noJitter := run(false)
	jitter := run(true)

	fmt.Println("--- NO JITTER  (delay = base*2^attempt, identical for every client) ---")
	// lockstep retry instants = cumulative sums of base*2^i for i in 0..3
	lockstep, delays := []string{}, []string{}
	for i, cum := 0, 0.0; i < maxAttempts-1; i++ {
		d := delayNoJitter(i)
		cum += d
		lockstep = append(lockstep, fmt.Sprintf("%.0f", cum))
		delays = append(delays, fmt.Sprintf("%.0f", d))
	}
	fmt.Printf("all clients retry in lockstep at t = %s (delays %s):\n",
		strings.Join(lockstep, ", "), strings.Join(delays, ", "))
	h1 := buildHistogram(noJitter)
	printHistogram(h1)
	fmt.Printf("    max concurrent retries in one instant-bucket: %d\n", h1.maxConcurrent())

	fmt.Println("\n--- FULL JITTER  (delay uniform in [0, base*2^attempt], per-client seed) ---")
	h2 := buildHistogram(jitter)
	printHistogram(h2)
	fmt.Printf("    max concurrent retries in one instant-bucket: %d\n", h2.maxConcurrent())

	fmt.Printf("\n--- summary: thundering herd effect ---\n")
	fmt.Printf("max retries landing at the same instant: no jitter = %d (ALL %d clients),\n", h1.maxConcurrent(), numClients)
	fmt.Printf("full jitter = %d. Without jitter, every client re-hits the service at the\n", h2.maxConcurrent())
	fmt.Println("same instant — recreating the exact burst that broke it; with jitter the")
	fmt.Println("herd is spread across many instants, so each retry arrives with far fewer")
	fmt.Println("peers. (Retries are also safe only if the operation is idempotent — use")
	fmt.Println("idempotency keys so a replayed request cannot apply its side effect twice.)")
}
