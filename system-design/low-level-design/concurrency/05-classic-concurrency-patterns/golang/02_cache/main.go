// Thread-safe LRU in Go, two ways, over the SAME non-thread-safe core.
//
//	MutexLRU  : core + sync.Mutex. Structurally the same as the Java LinkedHashLru.
//	ActorLRU  : core confined to ONE goroutine; every call is a message to it. No lock at all.
//	BrokenRW  : core + sync.RWMutex with RLock in Get. Get calls MoveToFront, a write. `-race` flags it.
//
// Run: go run -race main.go            (asserted checks on the two correct versions)
//
//	go run -race main.go broken     (shows the race detector catching the read-lock mistake)
package main

import (
	"container/list"
	"fmt"
	"os"
	"slices"
	"sync"
	"sync/atomic"
	"time"
)

// core is NOT safe for concurrent use. Whoever wraps it decides how to make it safe.
type core struct {
	cap int
	ll  *list.List // front = most recently used
	idx map[int]*list.Element
}
type entry struct{ key, val int }

func newCore(cap int) *core { return &core{cap: cap, ll: list.New(), idx: map[int]*list.Element{}} }

func (c *core) get(k int) (int, bool) {
	el, ok := c.idx[k]
	if !ok {
		return 0, false
	}
	c.ll.MoveToFront(el) // a "read" that writes
	return el.Value.(*entry).val, true
}

func (c *core) put(k, v int) {
	if el, ok := c.idx[k]; ok {
		el.Value.(*entry).val = v
		c.ll.MoveToFront(el)
		return
	}
	if c.ll.Len() == c.cap {
		victim := c.ll.Back()
		c.ll.Remove(victim)
		delete(c.idx, victim.Value.(*entry).key)
	}
	c.idx[k] = c.ll.PushFront(&entry{k, v})
}

func (c *core) keysOldestFirst() []int {
	var keys []int
	for el := c.ll.Back(); el != nil; el = el.Prev() {
		keys = append(keys, el.Value.(*entry).key)
	}
	return keys
}

type Cache interface {
	Get(k int) (int, bool)
	Put(k, v int)
	Len() int
	KeysOldestFirst() []int
}

// ---- 1. lock it -------------------------------------------------------------------------------

type MutexLRU struct {
	mu sync.Mutex
	c  *core
}

func NewMutexLRU(cap int) *MutexLRU { return &MutexLRU{c: newCore(cap)} }
func (m *MutexLRU) Get(k int) (int, bool) {
	m.mu.Lock()
	defer m.mu.Unlock()
	return m.c.get(k)
}
func (m *MutexLRU) Put(k, v int) { m.mu.Lock(); defer m.mu.Unlock(); m.c.put(k, v) }
func (m *MutexLRU) Len() int     { m.mu.Lock(); defer m.mu.Unlock(); return m.c.ll.Len() }
func (m *MutexLRU) KeysOldestFirst() []int {
	m.mu.Lock()
	defer m.mu.Unlock()
	return m.c.keysOldestFirst()
}

// ---- 2. confine it ----------------------------------------------------------------------------

// ActorLRU: one goroutine owns the core; callers send closures and wait for the reply.
type ActorLRU struct{ reqs chan func(*core) }

func NewActorLRU(cap int) *ActorLRU {
	a := &ActorLRU{reqs: make(chan func(*core))}
	go func() {
		c := newCore(cap) // only this goroutine ever touches c
		for f := range a.reqs {
			f(c)
		}
	}()
	return a
}

func (a *ActorLRU) Close() { close(a.reqs) }

func (a *ActorLRU) Get(k int) (int, bool) {
	type res struct {
		v  int
		ok bool
	}
	reply := make(chan res, 1)
	a.reqs <- func(c *core) { v, ok := c.get(k); reply <- res{v, ok} }
	r := <-reply
	return r.v, r.ok
}
func (a *ActorLRU) Put(k, v int) {
	done := make(chan struct{})
	a.reqs <- func(c *core) { c.put(k, v); close(done) }
	<-done
}
func (a *ActorLRU) Len() int {
	reply := make(chan int, 1)
	a.reqs <- func(c *core) { reply <- c.ll.Len() }
	return <-reply
}
func (a *ActorLRU) KeysOldestFirst() []int {
	reply := make(chan []int, 1)
	a.reqs <- func(c *core) { reply <- c.keysOldestFirst() }
	return <-reply
}

// ---- 3. the mistake ---------------------------------------------------------------------------

type BrokenRW struct {
	mu sync.RWMutex
	c  *core
}

func NewBrokenRW(cap int) *BrokenRW { return &BrokenRW{c: newCore(cap)} }
func (b *BrokenRW) Get(k int) (int, bool) {
	b.mu.RLock() // WRONG: core.get moves the element to the front
	defer b.mu.RUnlock()
	return b.c.get(k)
}
func (b *BrokenRW) Put(k, v int) { b.mu.Lock(); defer b.mu.Unlock(); b.c.put(k, v) }
func (b *BrokenRW) Len() int     { b.mu.RLock(); defer b.mu.RUnlock(); return b.c.ll.Len() }
func (b *BrokenRW) KeysOldestFirst() []int {
	b.mu.RLock()
	defer b.mu.RUnlock()
	return b.c.keysOldestFirst()
}

// ---- checks -----------------------------------------------------------------------------------

func must(ok bool, msg string) {
	if !ok {
		panic(msg)
	}
}

func valueFor(k int) int { return k*31 + 7 }

func order(name string, c Cache) {
	c.Put(1, 10)
	c.Put(2, 20)
	c.Put(3, 30)
	must(slices.Equal(c.KeysOldestFirst(), []int{1, 2, 3}), name+": insertion order")
	_, _ = c.Get(1)
	must(slices.Equal(c.KeysOldestFirst(), []int{2, 3, 1}), name+": read makes 1 most recent")
	c.Put(4, 40) // evicts 2
	_, ok := c.Get(2)
	must(!ok, name+": 2 evicted")
	must(slices.Equal(c.KeysOldestFirst(), []int{3, 1, 4}), name+": order after eviction")
}

func hammer(c Cache, goroutines, opsEach, keySpace int) (ops int, bad int64) {
	var wg sync.WaitGroup
	var badCount atomic.Int64
	for g := 0; g < goroutines; g++ {
		wg.Add(1)
		go func(seed int) {
			defer wg.Done()
			x := uint32(seed*2654435761 + 1)
			for i := 0; i < opsEach; i++ {
				x ^= x << 13
				x ^= x >> 17
				x ^= x << 5
				k := int(x % uint32(keySpace))
				if x%100 < 20 {
					c.Put(k, valueFor(k))
				} else if v, ok := c.Get(k); ok && v != valueFor(k) {
					badCount.Add(1)
				}
			}
		}(g + 1)
	}
	wg.Wait()
	return goroutines * opsEach, badCount.Load()
}

func main() {
	if len(os.Args) > 1 && os.Args[1] == "broken" {
		b := NewBrokenRW(96)
		for k := 0; k < 96; k++ {
			b.Put(k, valueFor(k))
		}
		hammer(b, 8, 20_000, 96) // gets only touch existing keys: no puts needed to trigger the race
		fmt.Println("broken run finished (if you did not run with -race, nothing is reported)")
		return
	}

	const capacity = 96
	order("MutexLRU", NewMutexLRU(3))
	actor := NewActorLRU(3)
	order("ActorLRU", actor)
	actor.Close()
	fmt.Println("LRU order identical for MutexLRU and ActorLRU [asserted]")

	type subject struct {
		name string
		c    Cache
		stop func()
	}
	actorUnderTest := NewActorLRU(capacity)
	subjects := []subject{
		{"MutexLRU", NewMutexLRU(capacity), func() {}},
		{"ActorLRU", actorUnderTest, actorUnderTest.Close},
	}
	for _, tc := range subjects {
		start := time.Now()
		ops, bad := hammer(tc.c, 8, 100_000, 1_000)
		elapsed := time.Since(start)
		keys := tc.c.KeysOldestFirst()
		must(bad == 0, tc.name+": wrong value returned")
		must(tc.c.Len() <= capacity, tc.name+": over capacity")
		must(len(keys) == tc.c.Len(), tc.name+": list and map disagree")
		seen := map[int]bool{}
		for _, k := range keys {
			must(!seen[k], tc.name+": duplicate key")
			seen[k] = true
		}
		fmt.Printf("%-9s %d ops, size %d <= %d, no wrong values [asserted]; %.0f ops/ms [observed, not asserted; far slower under -race]\n",
			tc.name, ops, tc.c.Len(), capacity, float64(ops)/float64(elapsed.Milliseconds()+1))
		tc.stop()
	}
}
