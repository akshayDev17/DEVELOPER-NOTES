// synchronizedMap vs ConcurrentHashMap in Go: the difference is ONE lock for everything
// (sync.Mutex — readers serialize) vs a read/write lock (sync.RWMutex — readers share).
// Java packages this as two classes; Go expresses it as which lock you pick.
//
//   go run synchronized_vs_concurrent.go
package main

import (
	"fmt"
	"sync"
	"sync/atomic"
	"time"
)

func check(cond bool, msg string) {
	if !cond {
		panic(msg)
	}
}

// peakConcurrentReaders runs n readers concurrently under the given lock and reports the
// peak number inside the critical section at once (Mutex -> 1, RWMutex -> n). Each reader
// holds the lock briefly so the overlap is observable rather than a scheduling coin-flip.
func peakConcurrentReaders(n int, exclusive bool) int {
	var peak atomic.Int32
	var current atomic.Int32
	var mu sync.RWMutex
	var wg sync.WaitGroup

	enter := func() {
		c := current.Add(1)
		for {
			p := peak.Load()
			if c <= p || peak.CompareAndSwap(p, c) {
				break
			}
		}
	}
	leave := func() { current.Add(-1) }

	start := make(chan struct{})
	for i := 0; i < n; i++ {
		wg.Add(1)
		go func() {
			defer wg.Done()
			<-start
			if exclusive {
				mu.Lock() // every reader serializes (synchronizedMap)
				enter()
				time.Sleep(10 * time.Millisecond) // hold it so contention is observable
				leave()
				mu.Unlock()
			} else {
				mu.RLock() // readers share (ConcurrentHashMap)
				enter()
				time.Sleep(10 * time.Millisecond)
				leave()
				mu.RUnlock()
			}
		}()
	}
	close(start)
	wg.Wait()
	return int(peak.Load())
}

func main() {
	const readers = 8
	check(peakConcurrentReaders(readers, true) == 1, "Mutex: readers serialize (synchronizedMap)")
	check(peakConcurrentReaders(readers, false) == readers, "RWMutex: readers share (ConcurrentHashMap)")

	fmt.Println("ok: one Mutex serializes readers; one RWMutex lets them share")
}
