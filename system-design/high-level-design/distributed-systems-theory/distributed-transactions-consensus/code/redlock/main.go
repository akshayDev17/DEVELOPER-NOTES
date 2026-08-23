// Command redlock simulates the Redlock distributed-lock algorithm (Salvatore
// Sanfilippo, "Distributed locks with Redis") over 3 independent in-memory
// "lock stores". Acquire on a store succeeds iff no unexpired lock exists;
// AcquireRedlock succeeds iff a MAJORITY (>= 2 of 3) of stores grant it;
// Release deletes the lock on ALL stores.
//
// Scenarios:
//
//	A) Basic cycle: client1 acquires (2/3 - one store is down, majority is
//	   enough), client2 FAILS because the majority is blocked, client1
//	   releases everywhere, client2 then acquires.
//	B) Single-node failure: store #1 "crashes" and loses its lock, but
//	   client2 STILL fails because the 2/3 majority remains held.
//	C) The Kleppmann GC-pause critique: a paused holder's lock expires, a
//	   second client acquires it, and BOTH believe they hold it. The real
//	   fix is a FENCING TOKEN checked at the resource, not just at the lock.
//
// Everything runs on a simulated monotonic clock advanced manually, so the
// demo is fully deterministic. Stdlib only.
package main

import (
	"fmt"
	"sync"
)

// --- Simulated clock and lock stores ----------------------------------------

// SimClock is a monotonic clock shared by all stores and clients; the demo
// advances it manually to simulate TTL expiry and GC pauses.
type SimClock struct {
	now int64
}

func (c *SimClock) Now() int64      { return c.now }
func (c *SimClock) Advance(d int64) { c.now += d }

// lockRecord is one held lock on one store.
type lockRecord struct {
	token  string // who holds the lock
	expiry int64  // monotonic time at which the lock expires (TTL/lease)
}

// LockStore is one independent "Redis node": a mutex-protected map of
// resource -> lockRecord plus an availability flag.
type LockStore struct {
	mu          sync.Mutex
	locks       map[string]lockRecord
	unavailable bool // simulated network outage (scenario A)
}

func newLockStore() *LockStore { return &LockStore{locks: make(map[string]lockRecord)} }

// Acquire locks `resource` on THIS store only: succeeds iff there is no
// unexpired lock on the resource and the store is reachable.
func (s *LockStore) Acquire(resource, token string, ttl int64, clk *SimClock) bool {
	s.mu.Lock()
	defer s.mu.Unlock()
	if s.unavailable {
		return false
	}
	if rec, ok := s.locks[resource]; ok && rec.expiry > clk.Now() {
		return false // held by someone else and still valid
	}
	s.locks[resource] = lockRecord{token: token, expiry: clk.Now() + ttl}
	return true
}

// Release deletes the lock only if the caller still owns it (token matches).
func (s *LockStore) Release(resource, token string) bool {
	s.mu.Lock()
	defer s.mu.Unlock()
	if s.unavailable {
		return false
	}
	rec, ok := s.locks[resource]
	if !ok || rec.token != token {
		return false
	}
	delete(s.locks, resource)
	return true
}

// Crash simulates a node restart: every in-memory lock is lost.
func (s *LockStore) Crash() {
	s.mu.Lock()
	defer s.mu.Unlock()
	s.locks = make(map[string]lockRecord)
}

// --- Redlock client ---------------------------------------------------------

// fencingCounter hands out monotonically increasing fencing tokens. A fencing
// token is the Kleppmann fix for the GC-pause problem: the lock service
// issues it, and the RESOURCE rejects any write whose token is stale.
var fencingCounter int64

// RedlockClient acquires locks across the store majority, Redlock-style.
type RedlockClient struct {
	name   string
	stores []*LockStore
	clk    *SimClock
}

// Acquire implements Redlock: try every store with the same short TTL; the
// lock is held iff a MAJORITY (>= 2 of 3) granted it; partial acquisitions
// are released if the majority is not reached. On success it returns the
// fencing token issued for this lock.
func (c *RedlockClient) Acquire(resource, token string, ttl int64) (bool, int64) {
	fmt.Printf("[%s] acquire lock %q (ttl=%d)\n", c.name, resource, ttl)
	success := 0
	for i, s := range c.stores {
		label := fmt.Sprintf("store#%d", i+1)
		if s.unavailable {
			fmt.Printf("  %s -> STORE DOWN (unreachable)\n", label)
			continue
		}
		if s.Acquire(resource, token, ttl, c.clk) {
			success++
			fmt.Printf("  %s -> OK (token=%s, expires at t=%d)\n", label, token, c.clk.Now()+ttl)
		} else {
			fmt.Printf("  %s -> FAIL (unexpired lock present)\n", label)
		}
	}

	majority := len(c.stores)/2 + 1 // 2 of 3
	if success >= majority {
		fencingCounter++
		fmt.Printf("  >>> %s ACQUIRED %q on %d/%d stores (majority reached) - fencing token = %d\n",
			c.name, resource, success, len(c.stores), fencingCounter)
		return true, fencingCounter
	}
	// Not a majority: undo the partial acquisitions so no store stays locked.
	for _, s := range c.stores {
		if !s.unavailable {
			s.Release(resource, token)
		}
	}
	fmt.Printf("  >>> %s FAILED to acquire %q (%d/%d stores < majority) - releasing partial acquisitions\n",
		c.name, resource, success, len(c.stores))
	return false, 0
}

// Release deletes the lock on ALL stores (Redlock's release step).
func (c *RedlockClient) Release(resource, token string) {
	fmt.Printf("[%s] release lock %q on all stores\n", c.name, resource)
	for i, s := range c.stores {
		label := fmt.Sprintf("store#%d", i+1)
		if s.unavailable {
			fmt.Printf("  %s -> STORE DOWN (skipped)\n", label)
			continue
		}
		if s.Release(resource, token) {
			fmt.Printf("  %s -> OK\n", label)
		} else {
			fmt.Printf("  %s -> nothing to release (not the owner, or already gone)\n", label)
		}
	}
}

// --- The protected resource (fencing enforcement) ---------------------------

// Resource is the thing the lock protects. It accepts a write only if the
// client's fencing token is newer than any token it has already seen - i.e.
// safety is enforced at the resource, which is what makes stale lock holders
// harmless even after a GC pause.
type Resource struct {
	name        string
	lastFencing int64
}

func (r *Resource) Write(client string, fencing int64, value string) {
	if fencing <= r.lastFencing {
		fmt.Printf("  [%s] write %q REJECTED by %s: fencing token %d is stale (resource already accepted %d)\n",
			client, value, r.name, fencing, r.lastFencing)
		return
	}
	r.lastFencing = fencing
	fmt.Printf("  [%s] write %q ACCEPTED by %s (fencing token %d)\n", client, value, r.name, fencing)
}

// --- main -------------------------------------------------------------------

func main() {
	fmt.Println("=== REDLOCK SIMULATION (3 independent lock stores, majority = 2/3) ===")

	clk := &SimClock{}
	stores := []*LockStore{newLockStore(), newLockStore(), newLockStore()}
	c1 := &RedlockClient{name: "client1", stores: stores, clk: clk}
	c2 := &RedlockClient{name: "client2", stores: stores, clk: clk}

	// --- Scenario A: basic acquire/release; majority (not all) is enough. ---
	fmt.Println("\n=== SCENARIO A: basic acquire / release, majority suffices ===")
	stores[2].unavailable = true // store #3 is temporarily unreachable
	fmt.Println("(store#3 is DOWN - Redlock only needs a majority, not all nodes)")

	c1.Acquire("stage", "t1", 100) // -> 2/3, ACQUIRED
	c2.Acquire("stage", "t2", 100) // -> 0/3, FAILED (majority of stores still locked)
	c1.Release("stage", "t1")      // release on all reachable stores

	stores[2].unavailable = false  // store #3 comes back
	c2.Acquire("stage", "t2", 100) // -> 3/3, ACQUIRED
	c2.Release("stage", "t2")

	// --- Scenario B: a single store crash cannot break the lock. ------------
	fmt.Println("\n=== SCENARIO B: store #1 crashes, lock survives (majority held) ===")
	c1.Acquire("stage", "t1", 100) // -> 3/3, ACQUIRED

	stores[0].Crash() // node restart: store #1 forgets the lock
	fmt.Println("  *** store#1 CRASHED and restarted - its copy of the lock is lost ***")

	c2.Acquire("stage", "t2", 100) // -> 1/3 (only the crashed store is free), STILL FAILED
	fmt.Println("  >>> single-node failure cannot break the lock: the 2/3 majority held by client1 still blocks client2")

	c1.Release("stage", "t1") // store#1 has nothing to release, others released
	c2.Acquire("stage", "t2", 100)
	c2.Release("stage", "t2")

	// --- Scenario C: Kleppmann GC-pause critique -> fencing tokens. ---------
	fmt.Println("\n=== SCENARIO C: GC pause (Kleppmann critique) -> fencing tokens ===")
	stage := &Resource{name: "stage"}

	_, f1 := c1.Acquire("stage", "t1", 100) // -> 3/3, ACQUIRED (fencing token f1)
	fmt.Println("  *** client1 is now PAUSED by a long GC pause - longer than the lock TTL ***")
	clk.Advance(200)                        // all locks expire while client1 is paused
	_, f2 := c2.Acquire("stage", "t2", 100) // -> 3/3, ACQUIRED (fencing token f2)

	fmt.Println("  !!! SAFETY VIOLATION: client1 (resumed from GC) and client2 BOTH believe they hold the lock.")
	fmt.Println("  !!! Redlock alone cannot prevent this - the lock only proves 'someone held it recently'.")
	fmt.Println("  !!! Fix: fencing tokens checked at the RESOURCE:")

	stage.Write("client2", f2, "write-B") // newer fencing token -> accepted
	stage.Write("client1", f1, "write-A") // stale fencing token -> REJECTED
	fmt.Println("  >>> the stale holder's write was rejected at the resource, so the data stays consistent")

	c2.Release("stage", "t2")
	c1.Release("stage", "t1")

	// ------------------------------------------------------------------------
	fmt.Println("\n=== SUMMARY ===")
	fmt.Println(">>> Redlock: acquire needs a majority (2/3), release needs all - tolerates one node failing.")
	fmt.Println(">>> But Redlock is a lease/failure-detector, not strict mutual exclusion: under long GC")
	fmt.Println(">>> pauses or clock jumps two clients can hold the lock at once (Kleppmann).")
	fmt.Println(">>> The robust fix is a fencing token enforced by the resource itself, as shown in Scenario C.")
}
