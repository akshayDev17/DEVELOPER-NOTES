// ConcurrentHashMap in Go: map + sync.RWMutex is the idiomatic default; sync.Map is the
// special-case alternative. Java's ConcurrentHashMap offers compound atomic ops
// (putIfAbsent, computeIfAbsent); Go's map has none, so you write the compound op
// under the lock yourself — one lock hold must cover BOTH the read and the write.
//
//   go run concurrent_hash_map.go
package main

import (
	"fmt"
	"sync"
)

func check(cond bool, msg string) {
	if !cond {
		panic(msg)
	}
}

func main() {
	// A — the idiomatic concurrent map: a plain map guarded by a RWMutex
	var mu sync.RWMutex
	m := make(map[string]string)

	mu.Lock()
	m["k1"] = "v1"
	mu.Unlock()

	mu.RLock()
	v, ok := m["k1"]
	mu.RUnlock()
	check(ok && v == "v1", "read-back")

	// B — putIfAbsent (a compound atomic op), written manually under one lock hold
	mu.Lock()
	if _, exists := m["k1"]; !exists {
		m["k1"] = "first" // never runs: key already present
	}
	mu.Unlock()

	mu.RLock()
	v, _ = m["k1"]
	mu.RUnlock()
	check(v == "v1", "putIfAbsent must not overwrite")

	// C — sync.Map: the stdlib's concurrent map, but only for disjoint-key writes or
	// write-once/read-many caches (the docs say to prefer map+RWMutex otherwise)
	var sm sync.Map
	sm.Store("k1", "v1")
	got, _ := sm.Load("k1")
	check(got == "v1", "sync.Map load")
	_, loaded := sm.LoadOrStore("k1", "first") // putIfAbsent
	check(loaded, "LoadOrStore returns the existing value")

	fmt.Println("ok: map+RWMutex for most code; sync.Map only for its special cases")
}
