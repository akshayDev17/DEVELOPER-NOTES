// ISP: no CLIENT should depend on methods it does not use. Prefer small role interfaces.
//
// WRONG FIRST DESIGN
//
//	One fat Machine interface (Print, Scan, Fax). A print-only client depends on
//	all three, and the simple printer is forced to implement the other two. It
//	does so by panicking, which is also an LSP violation.
//
// THE FIX
//
//	Printer / Scanner / Faxer. Each type and each client names only what it needs.
//
// GO DETAIL
//
//	ISP is nearly free in Go. Interfaces are small by convention (io.Reader has
//	one method) and satisfied implicitly, so each client declares just the method
//	it needs, next to where it uses it. SimplePrinter and AllInOne never mention
//	Printer. The fat interface is the Java habit of declaring the interface next
//	to the implementation. Bigger roles are composed by embedding interfaces
//	(io.ReadWriter is Reader + Writer). Names are -er (Printer), not -able.
//
// Run: go run main.go
package main

import "fmt"

// ---- BEFORE ----

type Machine interface {
	Print(doc string) string
	Scan() string
	Fax(doc string) string
}

// StubbedPrinter must provide Scan and Fax, because Machine demands them.
type StubbedPrinter struct{}

func (StubbedPrinter) Print(doc string) string { return "printed " + doc }
func (StubbedPrinter) Scan() string            { panic("not a scanner") }
func (StubbedPrinter) Fax(doc string) string   { panic("not a fax") }

// reportOn only prints, yet depends on the whole Machine contract: change Fax()
// and this client is affected.
func reportOn(m Machine) string { return m.Print("report") }

// DOES NOT COMPILE: there is no way to leave the stubs out.
//
//	type JustPrints struct{}
//	func (JustPrints) Print(doc string) string { return "printed " + doc }
//	var _ Machine = JustPrints{}
//
// cannot use JustPrints{} (value of struct type JustPrints) as Machine value in variable declaration: JustPrints does not implement Machine (missing method Fax)

// ---- AFTER ----

type Printer interface{ Print(doc string) string }
type Scanner interface{ Scan() string }
type Faxer interface{ Fax(doc string) string }

type SimplePrinter struct{}

func (SimplePrinter) Print(doc string) string { return "printed " + doc }

type AllInOne struct{}

func (AllInOne) Print(doc string) string { return "printed " + doc }
func (AllInOne) Scan() string            { return "scanned" }
func (AllInOne) Fax(doc string) string   { return "faxed " + doc }

// printReport depends on exactly one capability. Both types above can be passed in.
func printReport(p Printer) string { return p.Print("report") }

// scanPage needs scanning, so only a Scanner is accepted.
func scanPage(s Scanner) string { return s.Scan() }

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
	oldPrinter := StubbedPrinter{}
	check(reportOn(oldPrinter) == "printed report", "before: printing works")
	msg := mustPanic(func() { oldPrinter.Scan() })
	fmt.Println("before: StubbedPrinter.Scan() ->", msg)

	check(printReport(SimplePrinter{}) == "printed report", "after: simple printer")
	check(printReport(AllInOne{}) == "printed report", "after: all-in-one")
	check(scanPage(AllInOne{}) == "scanned", "after: scanning needs a Scanner")

	// DOES NOT COMPILE: SimplePrinter has no Scan, so scanPage refuses it up front.
	//
	//	scanPage(SimplePrinter{})
	//
	// cannot use SimplePrinter{} (value of struct type SimplePrinter) as Scanner value in argument to scanPage: SimplePrinter does not implement Scanner (missing method Scan)

	fmt.Println("04_isp: all checks passed")
}
