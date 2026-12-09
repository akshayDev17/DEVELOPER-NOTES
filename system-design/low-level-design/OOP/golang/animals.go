// Port of java/Animals.java.
//
// Differences from Java worth knowing:
//   - Go has no classes or inheritance. Animals is a struct with methods; Cat (cat.go) EMBEDS it.
//   - Java `protected final`: Go has no `protected`. Lowercase names (changeName, getName) are
//     visible to the whole PACKAGE, which is the nearest thing. There is no overriding, so
//     `final` has nothing to forbid.
//   - Polymorphism is by interface (Walker below). Animals and Cat each satisfy it just by having
//     the method, with no `implements`.
//   - Java's Cloneable has no equivalent. A struct copy (`c := *a`) is a shallow copy, like
//     Object.clone(); strings are immutable values, so nothing is shared by accident here.
//
// Run all the files in this folder with: go run *.go
package main

import "fmt"

// Walker is what "code written against Animals" depends on in Go.
type Walker interface{ WalkAround() }

type Animals struct {
	name    string
	FavFood string
}

func NewAnimals() *Animals { return &Animals{name: "Animal", FavFood: "Food"} }

func NewAnimalsWith(name, favFood string) *Animals {
	a := NewAnimals()
	a.changeName(name)
	a.FavFood = favFood
	return a
}

func (a *Animals) changeName(newName string) { a.name = newName }
func (a *Animals) getName() string           { return a.name }
func (a *Animals) EatStuff()                 { fmt.Println("Yum " + a.FavFood) }
func (a *Animals) WalkAround()               { fmt.Println(a.name + " walks") }

func (a *Animals) Clone() *Animals {
	c := *a
	return &c
}
