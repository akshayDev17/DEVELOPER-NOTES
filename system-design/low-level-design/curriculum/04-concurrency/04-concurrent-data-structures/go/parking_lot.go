// The parking-lot spine in Go: three concurrent data structures, three idioms.
//   spotId -> Ticket   ->  map + sync.RWMutex    (Java: ConcurrentHashMap)
//   waiting lane       ->  buffered channel      (Java: BlockingQueue)
//   display listeners  ->  atomic.Value + slice  (Java: CopyOnWriteArrayList)
//
//   go run parking_lot.go
package main

import (
	"fmt"
	"sync"
	"sync/atomic"
)

func check(cond bool, msg string) {
	if !cond {
		panic(msg)
	}
}

func main() {
	// 1 — spotId -> Ticket: map + RWMutex
	var spotsMu sync.RWMutex
	spots := make(map[string]string)

	assign := func(spot, ticket string) bool { // putIfAbsent
		spotsMu.Lock()
		defer spotsMu.Unlock()
		if _, taken := spots[spot]; taken {
			return false
		}
		spots[spot] = ticket
		return true
	}

	check(assign("L2-17", "T-1"), "first assign wins")
	check(!assign("L2-17", "T-2"), "second assign rejected (no overwrite)")

	// 2 — waiting lane: buffered channel
	lane := make(chan string, 3)
	lane <- "CAR-A"
	lane <- "CAR-B"
	check(len(lane) == 2, "two cars queued")

	// 3 — display-board listeners: atomic.Value + copy-on-write slice
	var listeners atomic.Value
	listeners.Store([]string{})
	addListener := func(name string) {
		old := listeners.Load().([]string)
		listeners.Store(append(append([]string{}, old...), name))
	}

	addListener("board-1")
	addListener("board-2")
	check(len(listeners.Load().([]string)) == 2, "two boards listening")

	fmt.Println("ok: map+RWMutex, a channel, and copy-on-write cover the whole spine")
}
