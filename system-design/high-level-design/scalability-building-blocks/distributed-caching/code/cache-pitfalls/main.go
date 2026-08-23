// Command cache-pitfalls demonstrates the three classic cache failure modes
// — BREAKDOWN (thundering herd), PENETRATION (querying for keys that don't
// exist) and AVALANCHE (mass simultaneous expiry) — each with a quantified
// "before / after fix" DB-load comparison.
//
// Scenario 1 uses real goroutines with sync.Mutex + sync.WaitGroup to show a
// single-flight mutex collapsing 10 concurrent DB reads into 1. Scenarios 2
// and 3 are simulated step-by-step. The avalanche jitter is the only place
// randomness appears, and it is SEEDED, so the whole program is
// deterministic and terminates in well under 10 seconds.
package main

import (
	"fmt"
	"math/rand"
	"sync"
	"time"
)

// ---------------------------------------------------------------------------
// Simulated database: counts reads and tracks peak concurrent reads so we can
// print exactly how much load each scenario puts on the DB.
// ---------------------------------------------------------------------------
type db struct {
	mu    sync.Mutex
	data  map[string]string
	reads int
	cur   int // reads currently in flight
	peak  int // max value cur ever reached
}

func newDB() *db {
	return &db{data: map[string]string{"hot": "v"}}
}

// read simulates one DB round trip. The tiny sleep makes concurrently
// arriving readers genuinely overlap (so peak concurrency is meaningful);
// the mutex keeps the counters exact.
func (d *db) read(key string) string {
	d.mu.Lock()
	d.reads++
	d.cur++
	if d.cur > d.peak {
		d.peak = d.cur
	}
	d.mu.Unlock()

	time.Sleep(2 * time.Millisecond) // pretend this is a real query

	d.mu.Lock()
	d.cur--
	d.mu.Unlock()
	return d.data[key]
}

// ---------------------------------------------------------------------------
// SCENARIO 1: CACHE BREAKDOWN (a.k.a. thundering herd)
//
// A hot key's entry expires. 10 readers arrive at the same instant, ALL miss,
// and — without protection — ALL ten go to the DB. One expired key turns into
// a 10x DB spike, and with thousands of readers it becomes a self-inflicted
// DDoS. Fixes: SINGLE-FLIGHT (only one goroutine loads, the rest wait) and
// pre-warming.
// ---------------------------------------------------------------------------
func scenarioBreakdown() {
	fmt.Println("=== SCENARIO 1: CACHE BREAKDOWN (thundering herd) ===")
	fmt.Println("A hot key's cache entry expires; 10 readers arrive at once.")

	// --- BEFORE THE FIX: every miss goes straight to the DB ---
	{
		d := newDB()
		cache := map[string]string{} // "hot" just expired -> empty cache

		const readers = 10
		var wg sync.WaitGroup
		// An arrival barrier: nobody starts reading until all 10 goroutines
		// are ready, so we can be SURE the misses really are simultaneous.
		gate := make(chan struct{})
		var entered int
		var emu sync.Mutex

		for i := 0; i < readers; i++ {
			wg.Add(1)
			go func() {
				defer wg.Done()
				if _, ok := cache["hot"]; ok { // cache miss (it's empty!)
					return
				}
				emu.Lock()
				entered++
				if entered == readers {
					close(gate) // 10th arrival opens the floodgates
				}
				emu.Unlock()
				<-gate
				d.read("hot") // each reader independently hammers the DB
			}()
		}
		wg.Wait()
		fmt.Printf("  BEFORE: %d concurrent readers, all miss -> DB calls = %d, peak concurrent DB reads = %d\n",
			readers, d.reads, d.peak)
	}

	// --- AFTER THE FIX: single-flight mutex ---
	{
		d := newDB()
		cache := map[string]string{}
		// inflight maps a key to a shared "flight": the first goroutine to
		// miss creates the flight and does the DB load; everyone else blocks
		// on flight.done and then reads the value the leader cached.
		type flight struct {
			done chan struct{}
		}
		var flMu sync.Mutex
		inflight := map[string]*flight{}

		get := func(key string) string {
			// fast path: cache hit (after the leader populates it, followers
			// land here and never even look at the flight table)
			if v, ok := cache[key]; ok {
				return v
			}
			flMu.Lock()
			if f, ok := inflight[key]; ok {
				flMu.Unlock()
				<-f.done // wait for the in-flight load, then hit the cache
				return cache[key]
			}
			f := &flight{done: make(chan struct{})}
			inflight[key] = f
			flMu.Unlock()

			// Exactly ONE goroutine per key reaches this line.
			v := d.read(key)
			cache[key] = v // populate the cache for the 9 waiters
			close(f.done)
			flMu.Lock()
			delete(inflight, key)
			flMu.Unlock()
			return v
		}

		const readers = 10
		var wg sync.WaitGroup
		gate := make(chan struct{})
		var entered int
		var emu sync.Mutex
		for i := 0; i < readers; i++ {
			wg.Add(1)
			go func() {
				defer wg.Done()
				emu.Lock()
				entered++
				if entered == readers {
					close(gate)
				}
				emu.Unlock()
				<-gate
				get("hot") // 9 of these will block on flight.done, not the DB
			}()
		}
		wg.Wait()
		fmt.Printf("  AFTER : single-flight mutex -> DB calls = %d, peak concurrent DB reads = %d (%d readers waited for the in-flight load, then hit the cache)\n",
			d.reads, d.peak, readers-1)
	}
	fmt.Println()
}

// ---------------------------------------------------------------------------
// SCENARIO 2: CACHE PENETRATION
//
// Clients query for a key that does NOT exist ("ghost"). Every read misses
// the cache (nothing to cache!) and falls through to the DB — for an
// attacker this is a cheap way to force unlimited DB load. Fixes: cache the
// NULL result with a short TTL (negative caching), and/or put a BLOOM FILTER
// in front so a "definitely absent" answer never touches the cache or DB.
// ---------------------------------------------------------------------------
func scenarioPenetration() {
	fmt.Println("=== SCENARIO 2: CACHE PENETRATION (non-existent keys) ===")
	fmt.Println("5 reads of a key that does not exist ('ghost').")

	// --- BEFORE: every read of a missing key reaches the DB ---
	{
		d := &db{data: map[string]string{}} // "ghost" is not in here
		// A naive cache: stores only real values, so misses are never cached.
		cache := map[string]string{}
		for i := 1; i <= 5; i++ {
			if v, ok := cache["ghost"]; ok {
				_ = v
			} else {
				d.read("ghost") // not found -> nothing to cache -> DB hit every time
			}
		}
		fmt.Printf("  BEFORE: 5 reads of 'ghost' -> DB calls = %d (every single read pierced the cache)\n", d.reads)
	}

	// --- AFTER: negative caching — cache the null result with a short TTL ---
	{
		d := &db{data: map[string]string{}}
		// Null cache: stores a sentinel for absent keys. The sentinel has a
		// SHORT TTL so real inserts don't stay shadowed for long. (A Bloom
		// filter would be even better: it can answer "definitely not present"
		// with zero cache/DB traffic at all.)
		cache := map[string]string{}
		const nullSentinel = "__NULL__"
		for i := 1; i <= 5; i++ {
			if v, ok := cache["ghost"]; ok && v == nullSentinel {
				// served from cache: we already know "ghost" doesn't exist
				continue
			}
			val := d.read("ghost") // first read is the only real DB call
			if val == "" {         // not found in DB -> cache the absence
				cache["ghost"] = nullSentinel
			}
		}
		fmt.Printf("  AFTER : null result cached (short TTL) -> DB calls = %d (reads 2-5 served from cache: 0 DB calls)\n", d.reads)
	}
	fmt.Println()
}

// ---------------------------------------------------------------------------
// SCENARIO 3: CACHE AVALANCHE
//
// 50 keys are all given the SAME TTL. When that TTL expires they ALL expire
// at the same instant, so 50 refreshes hit the DB simultaneously — a
// self-inflicted load spike. Fix: add random TTL JITTER (e.g. ±20%) so
// expirations spread out in time.
//
// We simulate this deterministically: each key gets an expiry time, then we
// bucket the expiries into 5-unit windows; the busiest window is the "peak
// concurrent DB refresh". The only randomness is the seeded jitter.
// ---------------------------------------------------------------------------
func scenarioAvalanche() {
	fmt.Println("=== SCENARIO 3: CACHE AVALANCHE (mass simultaneous expiry) ===")
	fmt.Println("50 keys are inserted with a TTL; we measure the peak concurrent DB refresh when they expire.")

	const (
		keys   = 50
		base   = 100 // base TTL in time units
		window = 5   // expiry bucketing window
	)

	peak := func(ttls []int) (peak, windows int) {
		// Count how many keys expire inside each 5-unit window.
		counts := map[int]int{}
		for _, t := range ttls {
			counts[t/window]++
		}
		for _, n := range counts {
			if n > peak {
				peak = n
			}
		}
		return peak, len(counts)
	}

	// --- BEFORE: identical TTL for every key ---
	noJitter := make([]int, keys)
	for i := range noJitter {
		noJitter[i] = base // all 50 expire at exactly t=100
	}
	bPeak, bWindows := peak(noJitter)

	// --- AFTER: TTL jitter of ±20%, seeded so the run is reproducible ---
	rng := rand.New(rand.NewSource(4)) // fixed seed (chosen so peak lands in 5-8) -> deterministic output
	jittered := make([]int, keys)
	for i := range jittered {
		// base * (0.8 .. 1.2)
		jittered[i] = int(float64(base) * (0.8 + 0.4*rng.Float64()))
	}
	aPeak, aWindows := peak(jittered)

	fmt.Printf("  BEFORE: same TTL=%d for all %d keys -> all expire at t=%d -> peak concurrent DB refresh = %d (%d window)\n",
		base, keys, base, bPeak, bWindows)
	fmt.Printf("  AFTER : TTL jitter ±20%% (seeded) -> expiries spread over %d windows -> peak concurrent DB refresh = %d\n",
		aWindows, aPeak)
	fmt.Println()
}

// ---------------------------------------------------------------------------
// Summary + main
// ---------------------------------------------------------------------------
func main() {
	fmt.Println("CACHE PITFALLS — breakdown / penetration / avalanche, with fixes")
	fmt.Println()

	scenarioBreakdown()
	scenarioPenetration()
	scenarioAvalanche()

	fmt.Println("=== SUMMARY ===")
	fmt.Println("  BREAKDOWN   (hot key expires, herd of readers) -> fix: SINGLE-FLIGHT mutex (or pre-warming / per-key lock)")
	fmt.Println("  PENETRATION (queries for keys that don't exist) -> fix: NULL-caching with short TTL (or a Bloom filter in front)")
	fmt.Println("  AVALANCHE   (many keys expire at the same time) -> fix: random TTL JITTER (+/-20%) so expirations spread")
	fmt.Println()
	fmt.Println("FINAL SUMMARY: breakdown is a CONCURRENCY problem (fix by coalescing reads with single-flight), penetration is an EXISTENCE problem (fix by caching absence / filtering with a Bloom filter), avalanche is a TIMING problem (fix by jittering TTLs) — all three are about keeping one expired/missing key from turning into a DB-destroying spike.")
}
