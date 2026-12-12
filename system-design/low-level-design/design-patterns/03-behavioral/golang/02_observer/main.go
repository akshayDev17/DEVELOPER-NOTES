// OBSERVER: a subject publishes events; any number of listeners react. The subject knows only
// the listener INTERFACE, so adding a reaction never edits the subject.
//
// Before: ParkingLot.park() calls the display, the SMS service and analytics directly. A new
//
//	reaction edits park(); a failing SMS call aborts park() AFTER the car is in.
//
// After:  a Subject with Subscribe/Publish. Each reaction is its own listener.
//
// The hazards are the point of this file. Each is reproduced, not just described:
//  1. naive list: a listener that unsubscribes during delivery silently SKIPS one listener
//     and double-delivers another -- Go's `range` copies the slice header, so the loop keeps
//     reading the original backing array while `append` shifts it in place. No panic, which
//     is worse than Java's ConcurrentModificationException.
//  2. one panicking listener stops the rest
//  3. a listener nobody unsubscribed stays reachable (leak)
//  4. a listener that publishes inside a callback reverses delivery order for later listeners
//  5. threads: a plain slice appended from several goroutines is a data race that loses
//     subscriptions (observed, not asserted: non-deterministic); a mutex makes it exact.
//  6. the same listener subscribed twice is called twice; one Close() removes only one
//
// Go notes: Java's @FunctionalInterface + lambda -> a named func type (ListenerFunc) with the
// one method, since a bare func literal does not implement an interface. Java's
// AutoCloseable/try-with-resources -> defer sub.Close(). Java's WeakReference + System.gc() ->
// runtime.SetFinalizer + runtime.GC(). Java's ArrayDeque -> a slice used as a FIFO. One extra
// Go-only leak lives in hazard 3: removing a slice element with append(s[:i], s[i+1:]...) leaves
// the removed listener in the backing array, so the GC cannot collect it until the last slot is
// nil'd (the fixed Subject does this; Java's CopyOnWriteArrayList reallocates and never has to).
//
// Run:  go run main.go   (run with `go run -race main.go` to see the detector flag hazard 5)
package main

import (
	"fmt"
	"reflect"
	"runtime"
	"sync"
	"time"
)

// ---- events: a sealed interface + records -> an interface with a private marker method ----
type LotEvent interface{ isEvent() }

type Parked struct {
	Plate string
	Slot  string
}

func (Parked) isEvent() {}

type Exited struct {
	Plate string
	Slot  string
}

func (Exited) isEvent() {}

type LotFull struct{}

func (LotFull) isEvent() {}

// ---- the listener interface ----
type Listener interface {
	OnEvent(LotEvent)
}

// ListenerFunc adapts a func literal into a Listener.
type ListenerFunc func(LotEvent)

func (f ListenerFunc) OnEvent(e LotEvent) { f(e) }

// listenerID is identity for a Listener. Go funcs are not ==-comparable, so identity needs
// reflect.ValueOf(...).Pointer(); pointers work the same way. This stands in for Java's
// ArrayList.remove(Object), which compares with equals/identity for free.
func listenerID(l Listener) uintptr { return reflect.ValueOf(l).Pointer() }

// ---- Before: park() calls every reaction directly ----
type SmsService struct {
	down bool
	sent []string
}

func (s *SmsService) send(text string) {
	if s.down {
		panic("sms vendor down")
	}
	s.sent = append(s.sent, text)
}

type BeforeParkingLot struct {
	parked         map[string]bool
	sms            *SmsService
	analyticsCount int
}

func newBeforeParkingLot(sms *SmsService) *BeforeParkingLot {
	return &BeforeParkingLot{parked: map[string]bool{}, sms: sms}
}

func (p *BeforeParkingLot) park(plate string) string {
	p.parked[plate] = true        // state already changed ...
	p.sms.send("parked " + plate) // ... then this panics, so analytics below never runs
	p.analyticsCount++
	return "T-" + plate
}

// ---- Naive: the first version everyone writes. Hazards 1 and 2 live here. ----
type NaiveSubject struct{ listeners []Listener }

func (n *NaiveSubject) Subscribe(l Listener) { n.listeners = append(n.listeners, l) }

func (n *NaiveSubject) Unsubscribe(l Listener) {
	for i, cur := range n.listeners {
		if listenerID(cur) == listenerID(l) {
			n.listeners = append(n.listeners[:i], n.listeners[i+1:]...)
			return
		}
	}
}

func (n *NaiveSubject) Publish(e LotEvent) {
	for _, l := range n.listeners {
		l.OnEvent(e)
	}
}

// ---- After: snapshot iteration, per-listener failure isolation, closable subscriptions ----
type Subject struct {
	mu              sync.Mutex
	listeners       []Listener
	onListenerError func(any)
}

func NewSubject(onListenerError func(any)) *Subject {
	return &Subject{onListenerError: onListenerError}
}

func (s *Subject) Subscribe(l Listener) *Subscription {
	s.mu.Lock()
	defer s.mu.Unlock()
	s.listeners = append(s.listeners, l)
	return &Subscription{close: func() { s.unsubscribe(l) }}
}

func (s *Subject) unsubscribe(l Listener) {
	s.mu.Lock()
	defer s.mu.Unlock()
	for i, cur := range s.listeners {
		if listenerID(cur) == listenerID(l) {
			// copy, then nil the last slot: append(s[:i], s[i+1:]...) leaves the removed
			// listener in the backing array, and the GC cannot collect it until that slot is
			// cleared. Java's CopyOnWriteArrayList reallocates, so it has no such slot to clear.
			copy(s.listeners[i:], s.listeners[i+1:])
			last := len(s.listeners) - 1
			s.listeners[last] = nil
			s.listeners = s.listeners[:last]
			return
		}
	}
}

func (s *Subject) Publish(e LotEvent) {
	s.mu.Lock()
	snapshot := append([]Listener(nil), s.listeners...) // iterate a snapshot: safe against subscribe/unsubscribe
	s.mu.Unlock()
	for _, l := range snapshot {
		func() {
			defer func() {
				if r := recover(); r != nil { // one bad listener must not starve the rest
					s.onListenerError(r)
				}
			}()
			l.OnEvent(e)
		}()
	}
}

func (s *Subject) ListenerCount() int {
	s.mu.Lock()
	defer s.mu.Unlock()
	return len(s.listeners)
}

// Subscription closes to unsubscribe. defer sub.Close() replaces Java's try-with-resources.
type Subscription struct {
	close func()
}

func (sub *Subscription) Close() { sub.close() }

// DedupSubject is hazard 6's option A: Subscribe is a SET -- a second subscribe of the
// same listener is a no-op. It is ONE valid choice, not "the" fix; option B is to document
// that double-subscribe double-delivers (the NaiveSubject above does exactly that).
type DedupSubject struct {
	mu        sync.Mutex
	listeners []Listener
}

func NewDedupSubject() *DedupSubject { return &DedupSubject{} }

func (s *DedupSubject) Subscribe(l Listener) *Subscription {
	s.mu.Lock()
	defer s.mu.Unlock()
	for _, cur := range s.listeners {
		if listenerID(cur) == listenerID(l) {
			return &Subscription{close: func() {}} // already present: no-op
		}
	}
	s.listeners = append(s.listeners, l)
	return &Subscription{close: func() { s.remove(l) }}
}

func (s *DedupSubject) remove(l Listener) {
	s.mu.Lock()
	defer s.mu.Unlock()
	for i, cur := range s.listeners {
		if listenerID(cur) == listenerID(l) {
			copy(s.listeners[i:], s.listeners[i+1:])
			s.listeners[len(s.listeners)-1] = nil
			s.listeners = s.listeners[:len(s.listeners)-1]
			return
		}
	}
}

func (s *DedupSubject) Publish(e LotEvent) {
	s.mu.Lock()
	snapshot := append([]Listener(nil), s.listeners...)
	s.mu.Unlock()
	for _, l := range snapshot {
		l.OnEvent(e)
	}
}

func (s *DedupSubject) ListenerCount() int {
	s.mu.Lock()
	defer s.mu.Unlock()
	return len(s.listeners)
}

// OrderedSubject is the single-threaded fix for hazard 4.
type OrderedSubject struct {
	listeners  []Listener
	pending    []LotEvent
	delivering bool
}

func (s *OrderedSubject) Subscribe(l Listener) { s.listeners = append(s.listeners, l) }

func (s *OrderedSubject) Publish(e LotEvent) {
	s.pending = append(s.pending, e)
	if s.delivering {
		return // the outer loop will pick it up
	}
	s.delivering = true
	defer func() { s.delivering = false }()
	for len(s.pending) > 0 {
		next := s.pending[0]
		s.pending = s.pending[1:]
		for _, l := range s.listeners {
			l.OnEvent(next)
		}
	}
}

// SettingsScreen is a reaction that holds a lot of memory, to make a leak visible.
type SettingsScreen struct{ pixels []byte }

func NewSettingsScreen() *SettingsScreen { return &SettingsScreen{pixels: make([]byte, 1<<20)} }

func (s *SettingsScreen) OnEvent(LotEvent) {}

func check(condition bool, message string) {
	if !condition {
		panic("check failed: " + message)
	}
}

func nameOf(e LotEvent) string {
	switch e.(type) {
	case Parked:
		return "Parked"
	case Exited:
		return "Exited"
	case LotFull:
		return "LotFull"
	}
	return "?"
}

func runConcurrently(n int, task func()) {
	var wg sync.WaitGroup
	for i := 0; i < n; i++ {
		wg.Add(1)
		go func() {
			defer wg.Done()
			task()
		}()
	}
	wg.Wait()
}

func main() {
	// ---- before: the SMS vendor is down ----
	sms := &SmsService{down: true}
	oldLot := newBeforeParkingLot(sms)
	parkFailed := false
	func() {
		defer func() {
			if recover() != nil {
				parkFailed = true
			}
		}()
		oldLot.park("KA-01")
	}()
	check(parkFailed, "before: park() fails because of SMS")
	check(oldLot.parked["KA-01"], "before: ...but the car IS parked (caller thinks it failed)")
	check(oldLot.analyticsCount == 0, "before: analytics never ran")

	// ---- hazard 1: unsubscribe during delivery on a plain slice ----
	full := LotFull{}
	calls := []string{}

	three := &NaiveSubject{}
	var oneShot Listener
	oneShot = ListenerFunc(func(e LotEvent) { calls = append(calls, "oneShot"); three.Unsubscribe(oneShot) })
	three.Subscribe(oneShot)
	three.Subscribe(ListenerFunc(func(e LotEvent) { calls = append(calls, "b") }))
	three.Subscribe(ListenerFunc(func(e LotEvent) { calls = append(calls, "c") }))
	three.Publish(full) // no panic ...
	check(len(calls) == 3 && calls[0] == "oneShot" && calls[1] == "c" && calls[2] == "c",
		"3 listeners: b is SILENTLY skipped and c double-delivered (range copied the slice header)")

	// ---- hazard 2 on the naive list: a panicking listener starves the rest ----
	starving := &NaiveSubject{}
	starved := []string{}
	starving.Subscribe(ListenerFunc(func(e LotEvent) { panic("listener a broke") }))
	starving.Subscribe(ListenerFunc(func(e LotEvent) { starved = append(starved, "b") }))
	publisherSawIt := false
	func() {
		defer func() {
			if recover() != nil {
				publisherSawIt = true
			}
		}()
		starving.Publish(full)
	}()
	check(publisherSawIt && len(starved) == 0, "naive: a panicking listener aborts delivery; b never runs; the publisher sees the panic")

	// ---- the fix for 1 and 2 ----
	errors := []any{}
	subject := NewSubject(func(r any) { errors = append(errors, r) })
	calls = nil
	var once Listener
	var onceSub *Subscription
	once = ListenerFunc(func(e LotEvent) { calls = append(calls, "oneShot"); onceSub.Close() })
	onceSub = subject.Subscribe(once)
	subject.Subscribe(ListenerFunc(func(e LotEvent) { panic("listener b broke") }))
	subject.Subscribe(ListenerFunc(func(e LotEvent) { calls = append(calls, "c") }))
	subject.Publish(full)
	check(len(calls) == 2 && calls[0] == "oneShot" && calls[1] == "c", "snapshot: self-unsubscribe is safe, c still runs after b threw")
	check(len(errors) == 1 && errors[0] == "listener b broke", "the failure was reported, not swallowed")
	calls = nil
	subject.Publish(full)
	check(len(calls) == 1 && calls[0] == "c", "oneShot is gone on the next event")

	// a listener added during delivery misses the current event, sees the next
	late := NewSubject(func(any) {})
	lateCalls := []string{}
	late.Subscribe(ListenerFunc(func(e LotEvent) {
		late.Subscribe(ListenerFunc(func(LotEvent) { lateCalls = append(lateCalls, "late") }))
	}))
	late.Publish(full)
	check(len(lateCalls) == 0, "added during delivery: not called for the current event")
	late.Publish(full)
	check(len(lateCalls) == 1, "added during delivery: called for the next event")

	// ---- hazard 3: the leak ----
	bus := NewSubject(func(any) {})
	screen := NewSettingsScreen()
	collected := make(chan struct{}, 1)
	runtime.SetFinalizer(screen, func(*SettingsScreen) { collected <- struct{}{} })
	screenSub := bus.Subscribe(screen)
	screen = nil // the "screen" is closed; nobody unsubscribed
	runtime.GC()
	check(bus.ListenerCount() == 1, "leak: still subscribed")
	select {
	case <-collected:
		check(false, "leak: the subject's list keeps a closed screen alive")
	default:
		// the finalizer did NOT run: still reachable -- the leak
	}
	screenSub.Close()
	screenSub = nil // the handle also holds the listener: drop it too
	isCollected := false
	for i := 0; i < 30 && !isCollected; i++ {
		runtime.GC()
		time.Sleep(time.Millisecond)
		select {
		case <-collected:
			isCollected = true
		default:
		}
	}
	check(bus.ListenerCount() == 0, "after Close(): unsubscribed")
	fmt.Println("observation: screen collectable after Close() =", isCollected, "(gc is a hint, not asserted)")

	// defer ties the subscription to a scope
	func() {
		scoped := bus.Subscribe(ListenerFunc(func(LotEvent) {}))
		check(bus.ListenerCount() == 1, "subscribed inside the scope")
		defer scoped.Close()
	}()
	check(bus.ListenerCount() == 0, "unsubscribed on scope exit")

	// ---- hazard 4: a listener that publishes from inside a callback ----
	seenByB := []string{}
	reentrant := NewSubject(func(any) {})
	reentrant.Subscribe(ListenerFunc(func(e LotEvent) {
		if _, ok := e.(Parked); ok {
			reentrant.Publish(LotFull{})
		}
	}))
	reentrant.Subscribe(ListenerFunc(func(e LotEvent) { seenByB = append(seenByB, nameOf(e)) }))
	reentrant.Publish(Parked{Plate: "KA-01", Slot: "A1"})
	check(len(seenByB) == 2 && seenByB[0] == "LotFull" && seenByB[1] == "Parked", "B sees LotFull BEFORE the Parked that caused it")

	seenByB2 := []string{}
	ordered := &OrderedSubject{}
	ordered.Subscribe(ListenerFunc(func(e LotEvent) {
		if _, ok := e.(Parked); ok {
			ordered.Publish(LotFull{})
		}
	}))
	ordered.Subscribe(ListenerFunc(func(e LotEvent) { seenByB2 = append(seenByB2, nameOf(e)) }))
	ordered.Publish(Parked{Plate: "KA-01", Slot: "A1"})
	check(len(seenByB2) == 2 && seenByB2[0] == "Parked" && seenByB2[1] == "LotFull", "queued delivery keeps causal order")

	// ---- hazard 5: threads ----
	const threads, perThread = 4, 2000
	plain := []Listener{}
	runConcurrently(threads, func() {
		for i := 0; i < perThread; i++ {
			plain = append(plain, ListenerFunc(func(LotEvent) {})) // data race: loses appends
		}
	})

	// observation: plain slice, 8000 concurrent appends -> size 3234 (data race, non-deterministic, not asserted)
	fmt.Println("observation: plain slice,", threads*perThread, "concurrent appends -> size", len(plain), "(data race, non-deterministic, not asserted)")

	shared := NewSubject(func(any) {})
	runConcurrently(threads, func() {
		for i := 0; i < perThread; i++ {
			shared.Subscribe(ListenerFunc(func(LotEvent) {}))
		}
	})
	check(shared.ListenerCount() == threads*perThread, "mutex subject: no subscription lost")

	// ---- hazard 6: the same listener subscribed twice ----
	// No solution code: the fix is a POLICY (dedupe on subscribe, or document "called twice").
	// The run only reproduces the behaviour so you can decide; both choices are valid.
	twice := NewSubject(func(any) {})
	hits := 0
	counter := ListenerFunc(func(LotEvent) { hits++ })
	s1 := twice.Subscribe(counter)
	twice.Subscribe(counter)
	twice.Publish(full)
	check(hits == 2, "double subscription: double delivery")
	s1.Close()
	twice.Publish(full)
	check(hits == 3, "double subscription: one Close() leaves one")

	// ---- hazard 6, option A in code: dedupe -- subscription is a SET ----
	// (option B is "document that double-subscribe double-delivers"; the NaiveSubject above does that.)
	dedup := NewDedupSubject()
	hits = 0
	d1 := dedup.Subscribe(counter)
	dedup.Subscribe(counter) // second subscribe of the same listener: a no-op
	dedup.Publish(full)
	check(hits == 1, "dedupe: double-subscribe delivers once, not twice")
	check(dedup.ListenerCount() == 1, "dedupe: the list holds one entry, not two")
	d1.Close()
	dedup.Publish(full)
	check(hits == 1, "dedupe: after Close, nothing delivered")

	fmt.Println("02_observer: all checks passed")
}
