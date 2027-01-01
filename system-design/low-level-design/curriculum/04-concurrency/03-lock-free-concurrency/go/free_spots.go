// sync/atomic: the Go counterpart of AtomicInteger, AtomicReference and the CAS retry loop.
//
//	A. atomic.Int64.Add: a ticket-id generator, every id unique.
//	B. free-spots tryAcquire as a CompareAndSwap loop: exactly `capacity` grants.
//	C. atomic.Pointer[T] + immutable snapshot: the AtomicReference<Counts> idea.
//	D. a Treiber stack of spot numbers with a fresh node per push (the GC makes ABA unreachable, as in Java).
//
// Every check is deterministic for correct code. The racy version lives in naive_race.go.
//
// Run:  go run free_spots.go          (also try: go run -race free_spots.go)
package main

import (
	"fmt"
	"sync"
	"sync/atomic"
)

func runTogether(n int, body func(id int)) {
	var ready, done sync.WaitGroup
	start := make(chan struct{})
	ready.Add(n)
	done.Add(n)
	for i := 0; i < n; i++ {
		go func(id int) {
			defer done.Done()
			ready.Done()
			<-start
			body(id)
		}(i)
	}
	ready.Wait()
	close(start)
	done.Wait()
}

func check(cond bool, msg string) {
	if !cond {
		panic("check failed: " + msg)
	}
}

// ---- B ----
type FreeSpots struct{ free atomic.Int64 }

func (f *FreeSpots) TryAcquire() bool {
	for {
		current := f.free.Load()
		if current == 0 {
			return false
		}
		if f.free.CompareAndSwap(current, current-1) { // fails if another goroutine changed it since Load
			return true
		}
	}
}

// ---- C ----
type Counts struct{ Free, Occupied int } // never mutated after it is published

// ---- D ----
type node struct {
	spot int
	next *node
}
type SpotPool struct{ head atomic.Pointer[node] }

func (p *SpotPool) Release(spot int) {
	for {
		old := p.head.Load()
		if p.head.CompareAndSwap(old, &node{spot: spot, next: old}) {
			return
		}
	}
}

func (p *SpotPool) Acquire() (int, bool) {
	for {
		old := p.head.Load()
		if old == nil {
			return 0, false
		}
		if p.head.CompareAndSwap(old, old.next) {
			return old.spot, true
		}
	}
}

func main() {
	// A
	var lastTicket atomic.Int64
	const goroutines, per = 8, 100000
	seen := make([]atomic.Int32, goroutines*per+1)
	runTogether(goroutines, func(int) {
		for i := 0; i < per; i++ {
			seen[lastTicket.Add(1)].Add(1)
		}
	})
	for id := 1; id <= goroutines*per; id++ {
		check(seen[id].Load() == 1, fmt.Sprintf("ticket %d issued %d times", id, seen[id].Load()))
	}
	fmt.Printf("A. atomic.Int64.Add: %d ids from %d goroutines, each exactly once\n", goroutines*per, goroutines)

	// B
	const capacity, rounds = 4, 300
	for r := 0; r < rounds; r++ {
		var lot FreeSpots
		lot.free.Store(capacity)
		var granted atomic.Int64
		runTogether(12, func(int) {
			if lot.TryAcquire() {
				granted.Add(1)
			}
		})
		check(granted.Load() == capacity, fmt.Sprintf("granted %d", granted.Load()))
		check(lot.free.Load() == 0, "free must end at 0")
	}
	fmt.Printf("B. CompareAndSwap tryAcquire: exactly %d granted in all %d rounds\n", capacity, rounds)

	// C: each goroutine parks then unparks a car 20000 times; every Load must see a consistent pair.
	var state atomic.Pointer[Counts]
	state.Store(&Counts{Free: 100})
	update := func(deltaOccupied int) {
		for {
			old := state.Load()
			check(old.Free+old.Occupied == 100, fmt.Sprintf("torn snapshot %+v", *old))
			next := &Counts{Free: old.Free - deltaOccupied, Occupied: old.Occupied + deltaOccupied} // build the next version, never edit the old one
			if state.CompareAndSwap(old, next) {
				return
			}
		}
	}
	runTogether(8, func(int) {
		for i := 0; i < 20000; i++ {
			update(+1)
			update(-1)
		}
	})
	final := state.Load()
	check(*final == Counts{Free: 100, Occupied: 0}, fmt.Sprintf("%+v", *final))
	fmt.Printf("C. atomic.Pointer[Counts]: final %+v after 320000 updates; no reader ever saw a torn pair\n", *final)

	// D
	var pool SpotPool
	for s := 7; s >= 0; s-- {
		pool.Release(s)
	}
	var held [8]atomic.Int32
	var doubles atomic.Int64
	runTogether(16, func(int) {
		for i := 0; i < 50000; i++ {
			spot, ok := pool.Acquire()
			if !ok {
				continue
			}
			if !held[spot].CompareAndSwap(0, 1) {
				doubles.Add(1)
			}
			if !held[spot].CompareAndSwap(1, 0) {
				doubles.Add(1)
			}
			pool.Release(spot)
		}
	})
	check(doubles.Load() == 0, "a spot was held twice")
	back := map[int]bool{}
	for {
		s, ok := pool.Acquire()
		if !ok {
			break
		}
		check(!back[s], "spot in pool twice")
		back[s] = true
	}
	check(len(back) == 8, fmt.Sprintf("pool has %d spots", len(back)))
	fmt.Println("D. Treiber stack of spots: no spot held by two goroutines, pool ends with all 8 spots once each")
	fmt.Println("all deterministic checks passed")
}
