// Problem: ../../../problems/05_parking_spot_lifecycle.md   (main idea: POLYMORPHISM OVER STATE + COMPOSITION)
//
// WRONG FIRST DESIGN (two of them)
//
//	A) A `state` enum + `switch s.state` inside Reserve(), Park(), Leave(), Cancel(),
//	   ... Five states x six operations = a 30-cell table smeared across six functions.
//	B) Types like ReservedSpot / OccupiedSpot that "extend" ParkingSpot. A value
//	   cannot change its type at runtime, so "becoming occupied" would mean
//	   replacing the spot and fixing every reference to it. (Go has no inheritance
//	   anyway, which makes B a non-starter here, but the Java/C++ versions fall for it.)
//
// WHY IT HURTS
//
//	The behaviour changes over time while the object (and its identity) stays the
//	same. Neither a switch nor subtyping models "same object, different behaviour now".
//
// THE FIX
//
//	The spot HOLDS a state value (composition) and forwards every operation to it
//	(polymorphism via interface). Each state type is one column of the table.
//
// GO DETAIL
//
//	Default behaviour without inheritance: every state EMBEDS baseState, which
//	implements every operation as "not allowed". A state then defines only the
//	operations it allows; those shadow the embedded defaults. Embedding works for
//	defaults because a default only needs its own name, never the outer type.
//	Errors are returned values, not exceptions.
//
// FOLLOW-UP
//
//	Charging (new state) + audit log (one place: to()). Existing states are not
//	re-read. The one honest edit: Occupied gains StartCharging(), because that is the
//	only way into the new state.
//
// Run: go run solution.go
package main

import (
	"fmt"
	"reflect"
	"strings"
)

type Clock interface{ Now() float64 }

type FakeClock struct{ t float64 }

func (c *FakeClock) Now() float64       { return c.t }
func (c *FakeClock) Advance(dt float64) { c.t += dt }

type Vehicle struct{ Plate, Driver string }

// IllegalTransition is returned when an operation is not allowed in the current state.
type IllegalTransition struct{ Op, State, Detail string }

func (e *IllegalTransition) Error() string {
	msg := e.Op + " not allowed in " + e.State
	if e.Detail != "" {
		msg += " (" + e.Detail + ")"
	}
	return msg
}

const reservationSeconds = 5 * 60

type SpotState interface {
	Name() string
	Reserve(s *ParkingSpot, driver string) error
	Park(s *ParkingSpot, v Vehicle) error
	Leave(s *ParkingSpot) (minutes float64, err error)
	Cancel(s *ParkingSpot) error
	MarkOutOfService(s *ParkingSpot) error
	Restore(s *ParkingSpot) error
	StartCharging(s *ParkingSpot) error // follow-up
	StopCharging(s *ParkingSpot) error  // follow-up
	OnTick(s *ParkingSpot)              // time-driven transitions (only Reserved has one)
}

// baseState: the default for every operation is "not allowed".
type baseState struct{ name string }

func (b baseState) Name() string { return b.name }
func (b baseState) no(op string) error {
	return &IllegalTransition{Op: op, State: b.name}
}
func (b baseState) Reserve(*ParkingSpot, string) error  { return b.no("reserve") }
func (b baseState) Park(*ParkingSpot, Vehicle) error    { return b.no("park") }
func (b baseState) Leave(*ParkingSpot) (float64, error) { return 0, b.no("leave") }
func (b baseState) Cancel(*ParkingSpot) error           { return b.no("cancel") }
func (b baseState) MarkOutOfService(*ParkingSpot) error { return b.no("markOutOfService") }
func (b baseState) Restore(*ParkingSpot) error          { return b.no("restore") }
func (b baseState) StartCharging(*ParkingSpot) error    { return b.no("startCharging") }
func (b baseState) StopCharging(*ParkingSpot) error     { return b.no("stopCharging") }
func (b baseState) OnTick(*ParkingSpot)                 {}

type available struct{ baseState }

func newAvailable() *available { return &available{baseState{"Available"}} }
func (*available) Reserve(s *ParkingSpot, driver string) error {
	s.to(&reserved{baseState{"Reserved"}, driver, s.clock.Now()})
	return nil
}
func (*available) Park(s *ParkingSpot, v Vehicle) error {
	s.to(&occupied{baseState{"Occupied"}, v, s.clock.Now()})
	return nil
}
func (*available) MarkOutOfService(s *ParkingSpot) error {
	s.to(&outOfService{baseState{"OutOfService"}})
	return nil
}

type reserved struct {
	baseState
	holder string
	since  float64
}

func (r *reserved) Park(s *ParkingSpot, v Vehicle) error {
	if v.Driver != r.holder {
		return &IllegalTransition{"park", r.name, "held for " + r.holder}
	}
	s.to(&occupied{baseState{"Occupied"}, v, s.clock.Now()})
	return nil
}
func (r *reserved) Cancel(s *ParkingSpot) error { s.to(newAvailable()); return nil }
func (r *reserved) OnTick(s *ParkingSpot) {
	if s.clock.Now()-r.since >= reservationSeconds {
		s.to(newAvailable())
	}
}

type occupied struct {
	baseState
	vehicle Vehicle
	since   float64
}

func (o *occupied) Leave(s *ParkingSpot) (float64, error) {
	minutes := (s.clock.Now() - o.since) / 60
	s.to(newAvailable())
	return minutes, nil
}
func (o *occupied) StartCharging(s *ParkingSpot) error { // follow-up: the one edit
	s.to(&charging{baseState{"Charging"}, o.vehicle, o.since})
	return nil
}

type outOfService struct{ baseState }

func (*outOfService) Restore(s *ParkingSpot) error { s.to(newAvailable()); return nil }

// follow-up: new state, new type
type charging struct {
	baseState
	vehicle Vehicle
	since   float64
}

func (c *charging) StopCharging(s *ParkingSpot) error {
	s.to(&occupied{baseState{"Occupied"}, c.vehicle, c.since})
	return nil
}

type ParkingSpot struct {
	clock Clock
	state SpotState
	Audit []string // follow-up: "from->to"
}

func NewParkingSpot(clock Clock) *ParkingSpot {
	return &ParkingSpot{clock: clock, state: newAvailable()}
}

func (s *ParkingSpot) to(next SpotState) {
	s.Audit = append(s.Audit, s.state.Name()+"->"+next.Name())
	s.state = next
}

func (s *ParkingSpot) tick() { s.state.OnTick(s) }

func (s *ParkingSpot) StateName() string { s.tick(); return s.state.Name() }
func (s *ParkingSpot) Reserve(driver string) error {
	s.tick()
	return s.state.Reserve(s, driver)
}
func (s *ParkingSpot) Park(v Vehicle) error { s.tick(); return s.state.Park(s, v) }
func (s *ParkingSpot) Leave() (float64, error) {
	s.tick()
	return s.state.Leave(s)
}
func (s *ParkingSpot) Cancel() error           { s.tick(); return s.state.Cancel(s) }
func (s *ParkingSpot) MarkOutOfService() error { s.tick(); return s.state.MarkOutOfService(s) }
func (s *ParkingSpot) Restore() error          { s.tick(); return s.state.Restore(s) }
func (s *ParkingSpot) StartCharging() error    { s.tick(); return s.state.StartCharging(s) }
func (s *ParkingSpot) StopCharging() error     { s.tick(); return s.state.StopCharging(s) }

func check(condition bool, message string) {
	if !condition {
		panic("check failed: " + message)
	}
}

func mustOK(err error) {
	if err != nil {
		panic(err)
	}
}

func errText(err error) string {
	if err == nil {
		return "<nil>"
	}
	return err.Error()
}

func main() {
	clock := &FakeClock{}
	spot := NewParkingSpot(clock)
	aliceCar, bobCar := Vehicle{"KA-01", "alice"}, Vehicle{"KA-02", "bob"}

	check(spot.StateName() == "Available", "starts Available")
	mustOK(spot.Reserve("alice"))
	check(spot.StateName() == "Reserved", "reserved")
	check(errText(spot.Park(bobCar)) == "park not allowed in Reserved (held for alice)", "wrong driver")
	check(strings.Contains(errText(spot.MarkOutOfService()), "markOutOfService"), "held spot cannot go out of service")
	mustOK(spot.Park(aliceCar))
	check(spot.StateName() == "Occupied", "occupied")
	clock.Advance(600)
	minutes, err := spot.Leave()
	mustOK(err)
	check(minutes == 10.0, "ten minutes parked")
	check(spot.StateName() == "Available", "available again")

	// reservation expires on its own
	mustOK(spot.Reserve("carol"))
	clock.Advance(reservationSeconds)
	check(spot.StateName() == "Available", "reservation expired")

	// a few illegal operations from the table
	_, err = spot.Leave()
	check(errText(err) == "leave not allowed in Available", "leave when free")
	check(errText(spot.Restore()) == "restore not allowed in Available", "restore when free")
	mustOK(spot.MarkOutOfService())
	check(errText(spot.Reserve("dave")) == "reserve not allowed in OutOfService", "reserve when broken")
	mustOK(spot.Restore())

	// follow-up: charging, and the audit log recorded every transition
	mustOK(spot.Park(bobCar))
	mustOK(spot.StartCharging())
	_, err = spot.Leave()
	check(errText(err) == "leave not allowed in Charging", "must stop charging first")
	mustOK(spot.StopCharging())
	_, err = spot.Leave()
	mustOK(err)
	last4 := spot.Audit[len(spot.Audit)-4:]
	check(reflect.DeepEqual(last4, []string{"Available->Occupied", "Occupied->Charging",
		"Charging->Occupied", "Occupied->Available"}), "audit log")

	fmt.Println("05_parking_spot_lifecycle: all checks passed")
}
