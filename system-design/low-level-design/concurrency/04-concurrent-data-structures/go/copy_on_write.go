// CopyOnWriteArrayList in Go: an atomic.Value holds an immutable slice. Readers Load()
// the pointer with no lock; writers copy the slice, append, and Store() the new one.
// The copy means an in-flight reader keeps its stable snapshot no matter how many
// writers run concurrently.
//
//   go run copy_on_write.go
package main

import (
	"fmt"
	"sync/atomic"
)

func check(cond bool, msg string) {
	if !cond {
		panic(msg)
	}
}

func main() {
	var list atomic.Value
	list.Store([]string{})

	add := func(s string) {
		old := list.Load().([]string)
		next := append(append([]string{}, old...), s) // copy; never mutate the shared slice
		list.Store(next)                              // atomic swap
	}

	add("a")
	add("b")
	snap := list.Load().([]string) // a reader grabs one immutable snapshot
	add("c")                       // a writer copies-and-swaps; snap is untouched

	check(len(snap) == 2, "snapshot is a stable copy")
	check(len(list.Load().([]string)) == 3, "the list itself grew to 3")

	fmt.Println("ok: copy-on-write via atomic.Value — lock-free readers, copying writers")
}
