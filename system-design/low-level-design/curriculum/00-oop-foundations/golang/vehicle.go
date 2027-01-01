// Port of java/Vehicle.java.
//
// Java: `extends Crashable implements Drivable, Cloneable`.
// Go:   embed CrashBase (shared behaviour) and have the methods that satisfy both interfaces.
// The two `var _` lines make the compiler check that Vehicle really satisfies them, which is
// what Java's `implements` does for free.
package main

type Vehicle struct {
	CrashBase
	numWheels   int
	theSpeed    float64
	carStrength int
}

var (
	_ Crashable = (*Vehicle)(nil)
	_ Drivable  = (*Vehicle)(nil)
)

func NewVehicle() *Vehicle {
	return &Vehicle{CrashBase: NewCrashBase(), numWheels: 2}
}

func NewVehicleWith(numWheels int, speed float64) *Vehicle {
	v := NewVehicle()
	v.SetSpeed(speed)
	v.SetWheels(numWheels)
	return v
}

func (v *Vehicle) GetWheel() int        { return v.numWheels }
func (v *Vehicle) SetWheels(n int)      { v.numWheels = n }
func (v *Vehicle) GetSpeed() float64    { return v.theSpeed }
func (v *Vehicle) SetSpeed(s float64)   { v.theSpeed = s }
func (v *Vehicle) SetCarStrength(s int) { v.carStrength = s }
func (v *Vehicle) GetCarStrength() int  { return v.carStrength }

func (v *Vehicle) Clone() *Vehicle {
	c := *v
	return &c
}
