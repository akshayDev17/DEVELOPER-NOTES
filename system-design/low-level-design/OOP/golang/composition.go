// Port of java/Composition.java.
//
// Reuse by inheritance vs reuse by composition: count how many elements were added.
//
// THE GO TWIST: the "inheritance" version below uses struct EMBEDDING, the closest Go has to
// extending a class. It does NOT double-count, unlike Java/C++/Python. HashBag.AddAll calls
// h.Add, and h is a *HashBag: the embedded value has no idea it sits inside a
// EmbeddedCountingBag, so its call goes to HashBag.Add and never to the outer Add.
// So embedding is not inheritance, and the fragile base class problem mostly cannot occur.
//
// Run all the files in this folder with: go run *.go
package main

import "fmt"

type Bag[E comparable] interface {
	Add(e E) bool
	AddAll(items []E) bool
	Size() int
}

// HashBag is the type being reused. Note: AddAll is implemented by calling h.Add.
type HashBag[E comparable] struct{ items map[E]struct{} }

func NewHashBag[E comparable]() *HashBag[E] { return &HashBag[E]{items: map[E]struct{}{}} }

func (h *HashBag[E]) Add(e E) bool {
	_, exists := h.items[e]
	h.items[e] = struct{}{}
	return !exists
}

func (h *HashBag[E]) AddAll(items []E) bool {
	changed := false
	for _, e := range items {
		added := h.Add(e) // static call on *HashBag, never the outer type's Add
		changed = changed || added
	}
	return changed
}

func (h *HashBag[E]) Size() int { return len(h.items) }

// EmbeddedCountingBag: the nearest Go gets to "extends HashBag".
type EmbeddedCountingBag[E comparable] struct {
	*HashBag[E]
	addCount int
}

func (b *EmbeddedCountingBag[E]) Add(e E) bool {
	b.addCount++
	return b.HashBag.Add(e)
}

func (b *EmbeddedCountingBag[E]) AddAll(items []E) bool {
	b.addCount += len(items)
	return b.HashBag.AddAll(items) // inside, h.Add is HashBag.Add, so no second count
}

// CountingBag is composition proper: it holds a Bag (by interface) and delegates.
type CountingBag[E comparable] struct {
	inner    Bag[E]
	addCount int
}

func (b *CountingBag[E]) Add(e E) bool {
	b.addCount++
	return b.inner.Add(e)
}

func (b *CountingBag[E]) AddAll(items []E) bool {
	b.addCount += len(items)
	return b.inner.AddAll(items)
}

func (b *CountingBag[E]) Size() int { return b.inner.Size() }

func main() {
	embedded := &EmbeddedCountingBag[string]{HashBag: NewHashBag[string]()}
	embedded.AddAll([]string{"a", "b", "c"})
	fmt.Printf("embedding:   addCount = %d  (expected 3, no double count in Go)\n", embedded.addCount)

	composed := &CountingBag[string]{inner: NewHashBag[string]()}
	composed.AddAll([]string{"a", "b", "c"})
	fmt.Printf("composition: addCount = %d  (expected 3)\n", composed.addCount)
}
