// The broken version: a plain int shared between goroutines.
// The race detector flags it reliably in practice; the final number is nondeterministic and is only printed.
//
// Run with the detector:
//
//	go run -race naive_race.go
//
// Run without it (prints whatever number came out):
//
//	go run naive_race.go
package main

import (
	"fmt"
	"sync"
)

func main() {
	freeSpots := 0 // plain int: no atomic, no lock
	var wg sync.WaitGroup
	for g := 0; g < 8; g++ {
		wg.Add(1)
		go func() {
			defer wg.Done()
			for i := 0; i < 100000; i++ {
				freeSpots++ // read-modify-write on shared memory
			}
		}()
	}
	wg.Wait()
	fmt.Printf("expected 800000, got %d\n", freeSpots)
}
