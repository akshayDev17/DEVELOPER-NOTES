// Port of java/Crashable.java: an abstract class.
//
// Go has no abstract classes. The same idea is split in two:
//   - Crashable: an interface for the "abstract" methods every implementer must provide.
//   - CrashBase: a struct with the shared state and the already-implemented method. Types that
//     want the shared behaviour embed it (see vehicle.go).
//
// The split is the main lesson: in Java the abstract class bundles "contract + default
// behaviour"; in Go they are two separate things you combine.
package main

type Crashable interface {
	YouCrashed()
	SetCarStrength(strength int)
	GetCarStrength() int
}

// CrashBase is the shared, already-implemented part.
type CrashBase struct {
	CarDrivable bool
}

func NewCrashBase() CrashBase { return CrashBase{CarDrivable: true} }

func (c *CrashBase) YouCrashed() { c.CarDrivable = false }
