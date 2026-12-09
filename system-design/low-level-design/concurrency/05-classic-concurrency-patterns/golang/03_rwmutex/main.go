// Go's sync.RWMutex and the writer-starvation question.
//
// Documented behaviour (checked here): once a writer is WAITING in Lock(), new RLock() calls block.
// So a continuous stream of overlapping readers cannot starve the writer, unlike the reader-preference
// lock in the Java example. The price is that a goroutine must not take RLock twice (recursively):
// the second RLock can block behind a waiting writer while the first RLock is still held.
//
// Run: go run -race main.go
package main

import (
	"fmt"
	"sync"
	"time"
)

func main() {
	var mu sync.RWMutex

	mu.RLock() // reader A holds the lock

	writerGotIn := make(chan struct{})
	go func() {
		mu.Lock() // writer waits for A
		close(writerGotIn)
		mu.Unlock()
	}()

	// While A is inside, new readers are admitted ... until the writer starts waiting.
	deadline := time.Now().Add(2 * time.Second)
	blocked := false
	for time.Now().Before(deadline) {
		if mu.TryRLock() {
			mu.RUnlock()
			time.Sleep(time.Millisecond)
			continue
		}
		blocked = true // a new reader was refused because a writer is queued
		break
	}
	if !blocked {
		panic("a new reader was never refused while a writer waited")
	}

	mu.RUnlock() // A leaves; the writer may now proceed
	select {
	case <-writerGotIn:
		fmt.Println("writer got in after reader A left; new readers were refused while it waited")
	case <-time.After(2 * time.Second):
		panic("writer never got in")
	}
}
