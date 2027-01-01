// Problem: ../../../problems/03_rate_limiter.md   (main idea: INTERFACE)
//
// WRONG FIRST DESIGN
//
//	Allow(clientID) calls time.Now() directly.
//
// WHY IT HURTS
//
//	To test "the request at t=0 has left the window at t=10" you must sleep 10 real
//	seconds. Tests are slow and flaky, and you cannot replay a production log
//	through the limiter at all.
//
// THE FIX
//
//	Time is a dependency, not a fact. The limiter asks a Clock, and Clock is an
//	interface: SystemClock in production, FakeClock in tests. Nothing in the
//	limiter changed to make it testable; it only stopped reaching out to the world.
//
// GO DETAIL
//
//	Go interfaces are satisfied implicitly. Neither SystemClock nor FakeClock says
//	it implements Clock, and the interface is declared by the CONSUMER (the
//	limiter), which is the Go convention: "accept interfaces, return structs".
//
// FOLLOW-UP (token bucket): write TokenBucket with the same Allow(clientID) and the
// same injected Clock. Callers then depend on "something with Allow()", which is
// another interface; omitted here to keep the file short.
//
// Run: go run solution.go
package main

import (
	"fmt"
	"time"
)

type Clock interface {
	// Now is in seconds from any fixed origin; only differences matter.
	Now() float64
}

type SystemClock struct{ origin time.Time }

func NewSystemClock() SystemClock  { return SystemClock{origin: time.Now()} }
func (c SystemClock) Now() float64 { return time.Since(c.origin).Seconds() }

type FakeClock struct{ t float64 }

func (c *FakeClock) Now() float64       { return c.t }
func (c *FakeClock) Set(t float64)      { c.t = t }
func (c *FakeClock) Advance(dt float64) { c.t += dt }

// RateLimiter is a sliding-window log: at most maxRequests accepted requests in
// any (t - window, t].
type RateLimiter struct {
	maxRequests   int
	windowSeconds float64
	clock         Clock
	accepted      map[string][]float64
}

func NewRateLimiter(maxRequests int, windowSeconds float64, clock Clock) *RateLimiter {
	return &RateLimiter{maxRequests, windowSeconds, clock, map[string][]float64{}}
}

func (r *RateLimiter) Allow(clientID string) bool {
	now := r.clock.Now()
	log := r.accepted[clientID]
	for len(log) > 0 && log[0] <= now-r.windowSeconds {
		log = log[1:]
	}
	if len(log) >= r.maxRequests {
		r.accepted[clientID] = log
		return false // rejected requests do not count
	}
	r.accepted[clientID] = append(log, now)
	return true
}

func check(condition bool, message string) {
	if !condition {
		panic("check failed: " + message)
	}
}

func main() {
	clock := &FakeClock{}
	limiter := NewRateLimiter(3, 10, clock)

	wall := NewSystemClock()
	started := wall.Now()

	clock.Set(0)
	check(limiter.Allow("a"), "t=0")
	clock.Set(1)
	check(limiter.Allow("a"), "t=1")
	clock.Set(2)
	check(limiter.Allow("a"), "t=2")
	clock.Set(3)
	check(!limiter.Allow("a"), "t=3 rejected")
	clock.Set(9)
	check(!limiter.Allow("a"), "t=9 rejected")
	clock.Set(10)
	check(limiter.Allow("a"), "t=10: the request at t=0 left the window")
	check(limiter.Allow("b"), "clients are independent")

	clock.Set(1000)
	for i := 0; i < 3; i++ {
		check(limiter.Allow("c"), "burst")
	}
	check(!limiter.Allow("c"), "burst over the limit")
	check(wall.Now()-started < 0.1, "no sleeping anywhere")

	fmt.Println("03_rate_limiter: all checks passed")
}
