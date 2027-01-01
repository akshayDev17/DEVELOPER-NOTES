// Port of java/Composition.java.
//
// Reuse by inheritance vs reuse by composition: count the vehicles that come through an entry gate.
//
// THE GO TWIST: the "inheritance" version below uses struct EMBEDDING, the closest Go has to
// extending a class. It does NOT double-count, unlike Java/C++/Python. EntryGate.AdmitAll calls
// g.Admit, and g is a *EntryGate: the embedded value has no idea it sits inside an
// EmbeddedCountingGate, so its call goes to EntryGate.Admit and never to the outer Admit.
// So embedding is not inheritance, and the fragile base class problem mostly cannot occur.
//
// Run all the files in this folder with: go run *.go
package main

import "fmt"

type Parkable interface{ Assign(vehicle string) }

type RegularSpot struct{ vehicle string }

func (s *RegularSpot) Assign(vehicle string) { s.vehicle = vehicle }

type EvSpot struct{ RegularSpot }

func (s *EvSpot) Assign(vehicle string) {
	s.RegularSpot.Assign(vehicle)
	fmt.Println("charging")
}

type Arrival struct {
	Spot    Parkable
	Vehicle string
}

type Admitting interface {
	Admit(spot Parkable, vehicle string)
	AdmitAll(arrivals []Arrival)
}

// EntryGate is the type being reused. Note: AdmitAll is implemented by calling g.Admit.
type EntryGate struct{}

func (g *EntryGate) Admit(spot Parkable, vehicle string) { spot.Assign(vehicle) }

func (g *EntryGate) AdmitAll(arrivals []Arrival) {
	for _, a := range arrivals {
		g.Admit(a.Spot, a.Vehicle) // static call on *EntryGate, never the outer type's Admit
	}
}

// EmbeddedCountingGate: the nearest Go gets to "extends EntryGate".
type EmbeddedCountingGate struct {
	*EntryGate
	entries int
}

func (c *EmbeddedCountingGate) Admit(spot Parkable, vehicle string) {
	c.entries++
	c.EntryGate.Admit(spot, vehicle)
}

func (c *EmbeddedCountingGate) AdmitAll(arrivals []Arrival) {
	c.entries += len(arrivals)
	c.EntryGate.AdmitAll(arrivals) // inside, g.Admit is EntryGate.Admit, so no second count
}

// CountingGate is composition proper: it holds an Admitting (by interface) and delegates.
type CountingGate struct {
	inner   Admitting
	entries int
}

func (c *CountingGate) Admit(spot Parkable, vehicle string) {
	c.entries++
	c.inner.Admit(spot, vehicle)
}

func (c *CountingGate) AdmitAll(arrivals []Arrival) {
	c.entries += len(arrivals)
	c.inner.AdmitAll(arrivals)
}

func main() {
	arriving := []Arrival{{&RegularSpot{}, "KA-01"}, {&EvSpot{}, "KA-02"}, {&RegularSpot{}, "KA-03"}}

	embedded := &EmbeddedCountingGate{EntryGate: &EntryGate{}}
	embedded.AdmitAll(arriving)
	fmt.Printf("embedding:   entries = %d  (expected 3, no double count in Go)\n", embedded.entries)

	composed := &CountingGate{inner: &EntryGate{}}
	composed.AdmitAll(arriving)
	fmt.Printf("composition: entries = %d  (expected 3)\n", composed.entries)
}
