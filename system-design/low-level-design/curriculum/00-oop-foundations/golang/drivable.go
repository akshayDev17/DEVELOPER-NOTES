// Port of java/Drivable.java: an interface (a contract with no state).
//
// Go interfaces are satisfied implicitly: a type is Drivable simply by having these methods,
// with no `implements` clause. Go interfaces cannot hold constants, so Java's `double PI = 3.14`
// becomes a package-level constant.
package main

const Pi = 3.14

type Drivable interface {
	GetWheel() int
	SetWheels(numWheels int)
	GetSpeed() float64
	SetSpeed(speed float64)
}
