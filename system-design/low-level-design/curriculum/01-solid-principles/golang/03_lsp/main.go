// LSP: code written against a type must keep working when given ANY subtype.
// The compiler checks signatures; LSP is about BEHAVIOUR, which it cannot check.
//
// WRONG FIRST DESIGN
//
//	Birds: BrokenPenguin has Fly(), so it is a Bird, but Fly() panics and
//	migrateBirds crashes. Shapes: MutableSquare satisfies Resizable, but its
//	setters change BOTH sides, so a client that sets 5 x 4 expects area 20 and
//	gets 16.
//
// THE FIX
//
//	Birds: only types that can fly have Fly(); the client asks for a Flyer.
//	Shapes: immutable Rectangle and Square behind a Shape interface, with no
//	shared state to break.
//
// GO DETAIL
//
//	No inheritance, so "subtype" just means "satisfies the interface", and the
//	compiler accepts BrokenPenguin as a Bird exactly as Java accepted its Penguin.
//	Embedding is reuse, not subtyping: MutableSquare embeds MutableRectangle to
//	reuse Area(), yet it is NOT accepted where a MutableRectangle is expected.
//	What Go adds is the compile error in the fix (Penguin is not a Flyer).
//
// Run: go run main.go
package main

import "fmt"

// ---- BEFORE: example 1 ----

// Bird promises that every bird flies.
type Bird interface{ Fly() string }

type Sparrow struct{}

func (Sparrow) Fly() string { return "flies" }

// BrokenPenguin compiles as a Bird: the signature matches. The contract does not.
type BrokenPenguin struct{}

func (BrokenPenguin) Fly() string { panic("penguins cannot fly") }

// migrateBirds is written against Bird, as the interface promises.
func migrateBirds(flock []Bird) int {
	flew := 0
	for _, b := range flock {
		b.Fly()
		flew++
	}
	return flew
}

// ---- BEFORE: example 2 ----

// Resizable is what stretch needs, and it promises independent width and height.
type Resizable interface {
	SetWidth(w int)
	SetHeight(h int)
	Area() int
}

type MutableRectangle struct{ width, height int }

func (r *MutableRectangle) SetWidth(w int)  { r.width = w }
func (r *MutableRectangle) SetHeight(h int) { r.height = h }
func (r *MutableRectangle) Area() int       { return r.width * r.height }

// MutableSquare is mathematically a rectangle; as a MUTABLE type it breaks the
// "width and height are independent" assumption.
type MutableSquare struct{ MutableRectangle }

func (s *MutableSquare) SetWidth(w int)  { s.width, s.height = w, w }
func (s *MutableSquare) SetHeight(h int) { s.width, s.height = h, h }

// stretch's assumption: after setting 5 x 4 the area is 20.
func stretch(r Resizable) int {
	r.SetWidth(5)
	r.SetHeight(4)
	return r.Area()
}

// DOES NOT COMPILE: embedding is not subtyping.
//
//	func stretchRect(r *MutableRectangle) int { return r.Area() }
//	var _ = stretchRect(&MutableSquare{})
//
// cannot use &MutableSquare{} (value of type *MutableSquare) as *MutableRectangle value in argument to stretchRect

// ---- AFTER: example 1 ----

// Flyer is declared where it is needed: migrateFlyers only asks "can it fly?".
type Flyer interface{ Fly() string }

type Penguin struct{}

func (Penguin) Swim() string { return "swims" }

// migrateFlyers needs flying, so it asks for a Flyer.
func migrateFlyers(flock []Flyer) int {
	flew := 0
	for _, b := range flock {
		b.Fly()
		flew++
	}
	return flew
}

// ---- AFTER: example 2 ----

// Shape: each type states exactly what it is. Nothing is shared or mutable.
type Shape interface{ Area() int }

type Rectangle struct{ width, height int }

func NewRectangle(width, height int) Rectangle { return Rectangle{width, height} }
func (r Rectangle) Area() int                  { return r.width * r.height }

type Square struct{ side int }

func NewSquare(side int) Square { return Square{side} }
func (s Square) Area() int      { return s.side * s.side }

func check(condition bool, message string) {
	if !condition {
		panic("check failed: " + message)
	}
}

// mustPanic runs f and returns what it panicked with. No panic fails the check.
func mustPanic(f func()) (msg string) {
	defer func() {
		r := recover()
		check(r != nil, "expected a panic")
		msg = fmt.Sprint(r)
	}()
	f()
	return ""
}

func main() {
	// Example 1: before. Sparrow is fine; the penguin crashes the client.
	msg := mustPanic(func() { migrateBirds([]Bird{Sparrow{}, BrokenPenguin{}}) })
	fmt.Println("before: migrateBirds() crashed:", msg)

	// Example 1: after. Sparrow and Penguin each state what they can do.
	check(migrateFlyers([]Flyer{Sparrow{}, Sparrow{}}) == 2, "after: only flyers are accepted")
	check(Penguin{}.Swim() == "swims", "penguin keeps its own abilities")

	// DOES NOT COMPILE: a crash at run time became an error at compile time.
	//
	//	migrateFlyers([]Flyer{Sparrow{}, Penguin{}})
	//
	// cannot use Penguin{} (value of struct type Penguin) as Flyer value in array or slice literal: Penguin does not implement Flyer (missing method Fly)

	// Example 2: before.
	rectangleArea := stretch(&MutableRectangle{})
	squareArea := stretch(&MutableSquare{})
	fmt.Printf("before: stretch(Rectangle) = %d, stretch(Square) = %d\n", rectangleArea, squareArea)
	check(rectangleArea == 20 && squareArea == 16, "Square breaks the client's assumption")

	// Example 2: after.
	check(NewRectangle(5, 4).Area() == 20, "after: rectangle")
	check(NewSquare(4).Area() == 16, "after: square")
	shapes := []Shape{NewRectangle(5, 4), NewSquare(4)}
	check(shapes[0].Area() == 20 && shapes[1].Area() == 16, "after: both are Shapes")

	fmt.Println("03_lsp: all checks passed")
}
