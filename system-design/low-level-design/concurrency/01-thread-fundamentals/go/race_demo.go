// Go: the same lost update, and the race detector that finds it.
//
// `go run race_demo.go`         reports lost updates (a number, nondeterministic)
// `go run -race race_demo.go`   adds "WARNING: DATA RACE" reports for the unsafe counter, and none for the mutex one
//
// The detector reports a race only when the racy accesses actually execute in that run. It cannot prove a program is
// race-free; it can only prove, with a stack trace, that a particular race exists.
package main

import (
	"fmt"
	"sync"
)

const (
	goroutines   = 4
	perGoroutine = 250_000
	expected     = goroutines * perGoroutine
)

func unsafeCount() int {
	counter := 0
	var wg sync.WaitGroup
	for g := 0; g < goroutines; g++ {
		wg.Add(1)
		go func() {
			defer wg.Done()
			for i := 0; i < perGoroutine; i++ {
				counter++ // read, add, write: not atomic
			}
		}()
	}
	wg.Wait()
	return counter
}

func lockedCount() int {
	counter := 0
	var mu sync.Mutex
	var wg sync.WaitGroup
	for g := 0; g < goroutines; g++ {
		wg.Add(1)
		go func() {
			defer wg.Done()
			for i := 0; i < perGoroutine; i++ {
				mu.Lock()
				counter++
				mu.Unlock()
			}
		}()
	}
	wg.Wait()
	return counter
}

func main() {
	fmt.Printf("unsafe: expected %d, observed", expected)
	for run := 0; run < 5; run++ {
		fmt.Printf(" %d", unsafeCount())
	}
	fmt.Println()

	for run := 0; run < 5; run++ {
		if got := lockedCount(); got != expected {
			panic(fmt.Sprintf("locked counter lost updates: %d", got))
		}
	}
	fmt.Printf("locked: expected %d, observed %d in all 5 runs (asserted)\n", expected, expected)
}
