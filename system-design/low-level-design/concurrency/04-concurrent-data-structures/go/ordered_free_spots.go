// ConcurrentSkipListSet in Go: there is NO sorted concurrent set in stdlib. The idiomatic
// substitute is a sorted []string guarded by a sync.Mutex, searched with
// sort.SearchStrings (O(log n)). This is the one place Java's library clearly wins.
//
//   go run ordered_free_spots.go
package main

import (
	"fmt"
	"sort"
	"sync"
)

func check(cond bool, msg string) {
	if !cond {
		panic(msg)
	}
}

type FreeSpots struct {
	mu sync.Mutex
	s  []string // sorted ascending
}

func (f *FreeSpots) Add(id string) {
	f.mu.Lock()
	defer f.mu.Unlock()
	i := sort.SearchStrings(f.s, id)
	if i < len(f.s) && f.s[i] == id {
		return // already present (set semantics)
	}
	f.s = append(f.s, "")
	copy(f.s[i+1:], f.s[i:])
	f.s[i] = id
}

// Nearest returns the first spot whose id is >= at (the "nearest free spot" lookup).
func (f *FreeSpots) Nearest(at string) (string, bool) {
	f.mu.Lock()
	defer f.mu.Unlock()
	i := sort.SearchStrings(f.s, at)
	if i < len(f.s) {
		return f.s[i], true
	}
	return "", false
}

func (f *FreeSpots) Remove(id string) {
	f.mu.Lock()
	defer f.mu.Unlock()
	i := sort.SearchStrings(f.s, id)
	if i < len(f.s) && f.s[i] == id {
		f.s = append(f.s[:i], f.s[i+1:]...)
	}
}

func main() {
	f := &FreeSpots{}
	f.Add("L2-17")
	f.Add("L1-02")
	f.Add("L2-03")

	n, ok := f.Nearest("L2-00")
	check(ok && n == "L2-03", "nearest >= L2-00 is L2-03")

	f.Remove("L2-03")
	n, _ = f.Nearest("L2-00")
	check(n == "L2-17", "after removal, nearest >= L2-00 is L2-17")

	fmt.Println("ok: mutex + sorted slice replaces ConcurrentSkipListSet")
}
