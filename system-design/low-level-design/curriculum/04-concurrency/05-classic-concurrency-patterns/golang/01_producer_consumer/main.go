// Producer-consumer in Go: the bounded buffer IS the channel. No lock, no condition variable, no poison pill.
//
//	make(chan Ticket, 8)   bounded buffer: send blocks when full, receive blocks when empty
//	close(ch)              "no more items": consumers drain what is queued, then `range` ends
//
// Rule that replaces "one pill per consumer": only the side that KNOWS all sends are finished closes
// the channel (here: one goroutine that waits for every producer). Sending on a closed channel panics.
//
// Run: go run -race main.go
package main

import (
	"fmt"
	"sync"
	"sync/atomic"
)

type Ticket struct{ ID int }

func main() {
	const (
		producers   = 4
		perProducer = 20_000
		consumers   = 3
		capacity    = 8
		total       = producers * perProducer
	)
	ch := make(chan Ticket, capacity)
	seen := make([]atomic.Int32, total)

	var producerWG sync.WaitGroup
	for p := 0; p < producers; p++ {
		producerWG.Add(1)
		go func(base int) {
			defer producerWG.Done()
			for i := 0; i < perProducer; i++ {
				ch <- Ticket{ID: base + i} // blocks while the buffer is full: backpressure
			}
		}(p * perProducer)
	}
	go func() { // the single closer
		producerWG.Wait()
		close(ch)
	}()

	var consumerWG sync.WaitGroup
	for c := 0; c < consumers; c++ {
		consumerWG.Add(1)
		go func() {
			defer consumerWG.Done()
			for t := range ch { // ends when ch is closed AND empty
				seen[t.ID].Add(1)
			}
		}()
	}
	consumerWG.Wait()

	for id := range seen {
		if n := seen[id].Load(); n != 1 {
			panic(fmt.Sprintf("ticket %d consumed %d times", id, n))
		}
	}
	if len(ch) != 0 {
		panic("channel not drained")
	}
	fmt.Printf("%d tickets, each consumed exactly once; capacity %d; shutdown by close(ch), no poison pill\n", total, capacity)
}
