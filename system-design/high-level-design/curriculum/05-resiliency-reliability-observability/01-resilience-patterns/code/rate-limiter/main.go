// Rate limiting demo — Token Bucket and Sliding Window Log on a simulated clock.
//
// Why it matters: rate limiting protects a service from overuse (an abusive
// client, a bug, or a viral spike). The token bucket admits bursts up to its
// capacity B and then enforces a steady refill rate r; the sliding window log
// admits at most `limit` requests in ANY window of size W — exactly, but at
// the cost of remembering every timestamp. In a distributed deployment the
// counter must be shared (Redis + Lua) because each instance only sees its own
// traffic.
//
// Deterministic: a simulated clock (float time units) replaces real time, so
// the run is fully reproducible.
package main

import (
	"fmt"
	"math"
)

// ---- Token Bucket ----

type tokenBucket struct {
	capacity   float64 // bucket size B: max tokens == max burst size
	rate       float64 // r tokens added per simulated time unit
	tokens     float64 // current token count
	lastRefill float64 // simulated time of the last refill
}

func newTokenBucket(capacity, rate float64) *tokenBucket {
	return &tokenBucket{capacity: capacity, rate: rate, tokens: capacity}
}

// refill adds tokens for the elapsed time, capped at the bucket capacity.
func (tb *tokenBucket) refill(now float64) {
	tb.tokens = math.Min(tb.capacity, tb.tokens+(now-tb.lastRefill)*tb.rate)
	tb.lastRefill = now
}

// allow consumes one token if one is available.
func (tb *tokenBucket) allow(now float64) bool {
	tb.refill(now)
	if tb.tokens >= 1 {
		tb.tokens--
		return true
	}
	return false
}

// ---- Sliding Window Log ----

type slidingWindowLog struct {
	window float64   // window size W (time units)
	limit  int       // max requests per window
	times  []float64 // timestamps of admitted requests
}

func newSlidingWindowLog(window float64, limit int) *slidingWindowLog {
	return &slidingWindowLog{window: window, limit: limit}
}

// allow admits the request only if fewer than `limit` requests are recorded in
// the last `window` time units. It keeps the exact timestamps (no batching),
// which is why the log is exact but memory-heavy: O(requests) per key.
func (s *slidingWindowLog) allow(now float64) bool {
	cutoff := now - s.window
	kept := s.times[:0]
	for _, t := range s.times {
		if t >= cutoff {
			kept = append(kept, t)
		}
	}
	s.times = kept
	if len(s.times) < s.limit {
		s.times = append(s.times, now)
		return true
	}
	return false
}

func verdict(ok bool) string {
	if ok {
		return "ALLOWED"
	}
	return "REJECTED"
}

func main() {
	// ---------- Token Bucket: B=5, refill r=1 token per unit ----------
	fmt.Println("=== Token Bucket  (capacity B=5, refill r=1 token per time unit) ===")
	tb := newTokenBucket(5, 1)

	fmt.Println("\n-- burst of 10 requests at t=0 (bucket starts full) --")
	now, allowed := 0.0, 0
	for i := 1; i <= 10; i++ {
		ok := tb.allow(now)
		if ok {
			allowed++
		}
		fmt.Printf("  req %2d at t=%.0f: %-8s  tokens left = %.1f\n", i, now, verdict(ok), tb.tokens)
	}
	fmt.Printf("  -> burst drains the bucket: %d allowed (burst up to B), %d rejected\n", allowed, 10-allowed)

	fmt.Println("\n-- time passes: +2 units -> 2 tokens refilled, so 2 of 3 requests pass --")
	now = 2
	for i := 1; i <= 3; i++ {
		ok := tb.allow(now)
		fmt.Printf("  req %2d at t=%.0f: %-8s  tokens left = %.1f\n", i, now, verdict(ok), tb.tokens)
	}

	fmt.Println("\n-- time passes: +8 more units -> bucket refills to capacity --")
	now = 10
	for i := 1; i <= 5; i++ {
		ok := tb.allow(now)
		fmt.Printf("  req %2d at t=%.0f: %-8s  tokens left = %.1f\n", i, now, verdict(ok), tb.tokens)
	}

	// ---------- Sliding Window Log: W=5, limit=3 ----------
	fmt.Println("\n=== Sliding Window Log  (window W=5 units, limit=3 requests per window) ===")
	sw := newSlidingWindowLog(5, 3)

	fmt.Println("\n-- 5 requests arriving at t=0,1,2,3,3 --")
	burst := []float64{0, 1, 2, 3, 3}
	for i, t := range burst {
		ok := sw.allow(t)
		fmt.Printf("  req %2d at t=%.0f: %-8s  window=[%.0f, %.0f], %d in window\n",
			i+1, t, verdict(ok), t-5, t, len(sw.times))
	}

	fmt.Println("\n-- time passes to t=6: old timestamps (t=0) slide out, capacity returns --")
	for _, t := range []float64{6, 6, 6.5} {
		ok := sw.allow(t)
		fmt.Printf("  req    at t=%.1f: %-8s  window=[%.1f, %.1f], %d in window\n",
			t, verdict(ok), t-5, t, len(sw.times))
	}

	// ---------- Summary ----------
	fmt.Println("\n--- summary: burst tolerance ---")
	fmt.Println("Token Bucket:       instant burst up to B=5, then steady rate r=1/unit;")
	fmt.Println("                    smooth + bursty, memory O(1) per key -> the usual choice.")
	fmt.Println("Sliding Window Log: at most `limit` in ANY window of W — exact accounting,")
	fmt.Println("                    no bursting past the limit, but O(requests) memory per key.")
	fmt.Println("Leaky Bucket (not demoed): fixed-rate outflow smooths bursts completely —")
	fmt.Println("                    no bursting at all, but bursts must wait in the buffer.")
	fmt.Println("Distributed:        per-instance counters are wrong (each instance sees only its")
	fmt.Println("                    own traffic) -> share the counter in Redis with an atomic")
	fmt.Println("                    Lua check-and-increment (INCR + EXPIRE).")
}
