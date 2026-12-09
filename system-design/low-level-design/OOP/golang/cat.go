// Port of java/Cat.java.
//
// `Cat` embeds `Animals`: it gets the fields and methods (promoted), and can define its own
// WalkAround that SHADOWS the promoted one. This looks like overriding, but embedding is not
// inheritance:
//   - a *Cat is NOT an *Animals; you cannot assign one to the other. Polymorphism goes through
//     the Walker interface instead (both satisfy it).
//   - code inside Animals never sees Cat's WalkAround. That is why composition.go's embedded
//     example does not double-count.
package main

import "fmt"

type Cat struct {
	Animals        // embedded: Cat has a name, FavFood, EatStuff, ...
	FavToy  string // new field the Animals type doesn't have
}

func NewCat() *Cat {
	return &Cat{Animals: *NewAnimals(), FavToy: "Yarn"}
}

func NewCatWith(name, favFood, favToy string) *Cat {
	return &Cat{Animals: *NewAnimalsWith(name, favFood), FavToy: favToy}
}

func (c *Cat) PlayWith() { fmt.Println("Yay " + c.FavToy) }

// WalkAround shadows the promoted Animals.WalkAround (there is no @Override in Go).
func (c *Cat) WalkAround() { fmt.Println(c.getName() + " purrs around") }

func (c *Cat) GetToy() string { return c.FavToy }

func (c *Cat) Clone() *Cat {
	cl := *c
	return &cl
}
