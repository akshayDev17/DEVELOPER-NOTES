// STRATEGY: put each interchangeable algorithm behind one interface; the caller holds the
// interface and is never edited when a new algorithm arrives.
//
// Before: ExitGate.fee(...) switches on a rule tag. Every new pricing rule edits the gate,
//
//	and the gate (which every exit passes through) must be re-tested.
//
// After:  PricingStrategy + one struct per rule. FirstHourFree is added as a NEW struct;
//
//	ExitGate is not touched. The one remaining `if` (weekday vs weekend) lives in one
//	small strategy that is allowed to know both.
//
// Also shown: a func literal is a strategy (via the PricingStrategyFunc adapter); two hourly
// rates are ONE struct with data, not two structs; the parameter struct (ParkingSession) that
// keeps rules independent of the gate; a second strategy family (slot allocation).
//
// Go has no inheritance, so "one class per rule" becomes "one struct per rule" and the context
// holds the interface, swapping it at wiring time. Java's `long priceCents` is a Go `int`:
// money is integer cents, and float money is a rounding bug waiting to happen.
//
// Run:  go run main.go
package main

import "fmt"

type VehicleType string

const (
	Bike VehicleType = "BIKE"
	Car  VehicleType = "CAR"
	EV   VehicleType = "EV"
)

type DayOfWeek int

const (
	Monday DayOfWeek = iota + 1
	Tuesday
	Wednesday
	Thursday
	Friday
	Saturday
	Sunday
)

func (d DayOfWeek) isWeekend() bool { return d == Saturday || d == Sunday }

// ParkingSession is the parameter object: everything any pricing rule may need. Adding a field
// here does not edit existing rules.
type ParkingSession struct {
	Type        VehicleType
	StayMinutes int
	Day         DayOfWeek
}

func (s ParkingSession) billableHours() int { return (s.StayMinutes + 59) / 60 } // round up: 61 min -> 2 h
func (s ParkingSession) isWeekend() bool    { return s.Day.isWeekend() }

// ---- Before: the gate switches on a rule tag ----
type Rule int

const (
	RuleHourly Rule = iota
	RuleWeekendFlat
)

type BeforeExitGate struct{}

func (BeforeExitGate) fee(rule Rule, s ParkingSession) int {
	switch rule {
	case RuleHourly:
		return s.billableHours() * 200
	case RuleWeekendFlat:
		return 500
	default:
		return -1
	}
	// "First hour free" means a new Rule constant AND a new case here: the gate is edited.
}

// ---- After: PricingStrategy + one struct per rule ----
type PricingStrategy interface {
	Price(ParkingSession) int
}

// PricingStrategyFunc adapts a func literal into a PricingStrategy, which is what Java's
// @FunctionalInterface + lambda gives you for free.
type PricingStrategyFunc func(ParkingSession) int

func (f PricingStrategyFunc) Price(s ParkingSession) int { return f(s) }

// HourlyPricing is data, not a new type per rate: 200 and 300 cents/hour are the same rule.
type HourlyPricing struct{ CentsPerHour int }

func (h HourlyPricing) Price(s ParkingSession) int { return s.billableHours() * h.CentsPerHour }

type FlatPricing struct{ Cents int }

func (f FlatPricing) Price(s ParkingSession) int { return f.Cents }

// DayBasedPricing is built from strategies; it is the single place that knows about weekends.
type DayBasedPricing struct {
	Weekday PricingStrategy
	Weekend PricingStrategy
}

func (d DayBasedPricing) Price(s ParkingSession) int {
	if s.isWeekend() {
		return d.Weekend.Price(s)
	}
	return d.Weekday.Price(s)
}

// ExitGate is the context. It depends on the interface only and is never edited for a new rule.
type ExitGate struct{ pricing PricingStrategy }

func NewExitGate(pricing PricingStrategy) *ExitGate {
	if pricing == nil {
		panic("pricing is nil") // fail at wiring time, not at the first exit
	}
	return &ExitGate{pricing: pricing}
}

func (g *ExitGate) charge(s ParkingSession) int { return g.pricing.Price(s) }

// ---- v2: the new requirement. Nothing above this line changes. ----
type FirstHourFreePricing struct{ CentsPerHour int }

func (f FirstHourFreePricing) Price(s ParkingSession) int {
	return max(0, s.billableHours()-1) * f.CentsPerHour
}

// ---- a second strategy family: which slot to hand out ----
type Slot struct {
	ID                   string
	DistanceFromEntrance int
	Free                 bool
}

// SlotAllocation is a func type; Java's Optional<Slot> becomes a (Slot, bool) return.
type SlotAllocation func([]Slot) (Slot, bool)

func nearest(slots []Slot) (Slot, bool) {
	best, found := Slot{}, false
	for _, s := range slots {
		if !s.Free {
			continue
		}
		if !found || s.DistanceFromEntrance < best.DistanceFromEntrance {
			best, found = s, true
		}
	}
	return best, found
}

func farthest(slots []Slot) (Slot, bool) {
	best, found := Slot{}, false
	for _, s := range slots {
		if !s.Free {
			continue
		}
		if !found || s.DistanceFromEntrance > best.DistanceFromEntrance {
			best, found = s, true
		}
	}
	return best, found
}

func session(day DayOfWeek, minutes int) ParkingSession {
	return ParkingSession{Type: Car, StayMinutes: minutes, Day: day}
}

func check(condition bool, message string) {
	if !condition {
		panic("check failed: " + message)
	}
}

func main() {
	// ---- before: works, but a new rule means editing the gate ----
	var oldGate BeforeExitGate
	check(oldGate.fee(RuleHourly, session(Monday, 90)) == 400, "before: hourly")
	check(oldGate.fee(RuleWeekendFlat, session(Sunday, 90)) == 500, "before: flat")

	// ---- after ----
	standard := DayBasedPricing{Weekday: HourlyPricing{200}, Weekend: FlatPricing{500}}
	gate := NewExitGate(standard)

	check(gate.charge(session(Monday, 60)) == 200, "60 min is exactly 1 hour")
	check(gate.charge(session(Monday, 61)) == 400, "61 min rounds up to 2 hours")
	check(gate.charge(session(Saturday, 600)) == 500, "weekend is flat however long")

	// v2: a new rule is a new struct. The gate struct is not edited; only the wiring line changes.
	promoGate := NewExitGate(FirstHourFreePricing{200})
	check(promoGate.charge(session(Monday, 30)) == 0, "first hour free: 30 min")
	check(promoGate.charge(session(Monday, 90)) == 200, "first hour free: 90 min = 1 paid hour")

	// two hourly rates are ONE struct with different data, not two structs
	check(HourlyPricing{300}.Price(session(Monday, 60)) == 300, "same rule, other rate")

	// a func literal is a strategy (via the adapter)
	evNight := PricingStrategyFunc(func(s ParkingSession) int {
		if s.Type == EV {
			return 0
		}
		return 300
	})
	lambdaGate := NewExitGate(evNight)
	check(lambdaGate.charge(ParkingSession{Type: EV, StayMinutes: 180, Day: Monday}) == 0, "func: EV free")
	check(lambdaGate.charge(session(Monday, 180)) == 300, "func: car pays")

	// wiring-time failure, not first-exit failure
	threw := false
	func() {
		defer func() {
			if recover() != nil {
				threw = true
			}
		}()
		NewExitGate(nil)
	}()
	check(threw, "nil strategy rejected at construction")

	// second family: allocation
	slots := []Slot{{"A1", 5, true}, {"A2", 1, false}, {"B1", 9, true}, {"B2", 3, true}}
	near, ok := nearest(slots)
	check(ok && near.ID == "B2", "nearest free skips occupied A2")
	far, ok := farthest(slots)
	check(ok && far.ID == "B1", "farthest free")
	_, ok = nearest(nil)
	check(!ok, "no slots: not found, not a crash")

	fmt.Println("01_strategy: all checks passed")
}
