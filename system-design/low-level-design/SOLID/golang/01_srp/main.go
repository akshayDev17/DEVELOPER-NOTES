// SRP: a type should have ONE reason to change (one stakeholder whose requests change it).
//
// WRONG FIRST DESIGN
//
//	PrintingInvoice holds the data AND the print layout. Accounting changes the
//	total rules; the designer changes the layout. Two reasons, one type.
//
// THE FIX
//
//	Invoice (data + total) and RenderInvoice (layout). A new layout is a new
//	function; Invoice and RenderInvoice are not edited.
//
// GO DETAIL
//
//	No classes, so the stateless "printer class" is just a function, and a layout
//	is a plain func(Invoice) string. Go lets ANY file of a package add methods to a
//	type, so nothing stops Print() from creeping back onto Invoice. The boundary
//	is discipline, or a package of its own (say `render`).
//
// Run: go run main.go
package main

import (
	"fmt"
	"strings"
)

type Line struct {
	Description string
	Quantity    int
	UnitPrice   float64
}

func (l Line) Amount() float64 { return float64(l.Quantity) * l.UnitPrice }

// ---- BEFORE ----

// PrintingInvoice has reason to change #1 (how totals are computed) and
// reason to change #2 (how it is printed).
type PrintingInvoice struct{ lines []Line }

func NewPrintingInvoice(lines []Line) *PrintingInvoice { return &PrintingInvoice{lines} }

func (i *PrintingInvoice) Total() float64 {
	total := 0.0
	for _, l := range i.lines {
		total += l.Amount()
	}
	return total
}

func (i *PrintingInvoice) Print() string {
	var out strings.Builder
	out.WriteString(strings.Repeat("-", 32) + "\n")
	for _, l := range i.lines {
		fmt.Fprintf(&out, "| %-8s | %2d | %6.2f |\n", l.Description, l.Quantity, l.Amount())
	}
	out.WriteString(strings.Repeat("-", 32) + "\n")
	fmt.Fprintf(&out, "total %.2f", i.Total())
	return out.String()
}

// ---- AFTER ----

// Invoice changes only when the accounting rules change.
type Invoice struct{ lines []Line }

func NewInvoice(lines []Line) Invoice { return Invoice{lines} }

func (i Invoice) Lines() []Line { return i.lines }

func (i Invoice) Total() float64 {
	total := 0.0
	for _, l := range i.lines {
		total += l.Amount()
	}
	return total
}

// RenderInvoice changes only when the print layout changes.
func RenderInvoice(inv Invoice) string {
	var out strings.Builder
	out.WriteString(strings.Repeat("-", 32) + "\n")
	for _, l := range inv.Lines() {
		fmt.Fprintf(&out, "| %-8s | %2d | %6.2f |\n", l.Description, l.Quantity, l.Amount())
	}
	out.WriteString(strings.Repeat("-", 32) + "\n")
	fmt.Fprintf(&out, "total %.2f", inv.Total())
	return out.String()
}

// RenderCompact is the feature request: a one-line layout. A new function;
// Invoice and RenderInvoice are not edited.
func RenderCompact(inv Invoice) string {
	return fmt.Sprintf("%d lines, total %.2f", len(inv.Lines()), inv.Total())
}

func check(condition bool, message string) {
	if !condition {
		panic("check failed: " + message)
	}
}

func main() {
	lines := []Line{{"Widget", 2, 5.00}, {"Gadget", 1, 12.50}}

	before := NewPrintingInvoice(lines)
	after := NewInvoice(lines)
	printed := RenderInvoice(after)

	fmt.Println(printed)
	check(after.Total() == 22.5, "total")
	check(before.Print() == printed, "same output before and after the split")

	compact := RenderCompact(after)
	fmt.Println(compact)
	check(compact == "2 lines, total 22.50", "compact layout added without editing Invoice")

	fmt.Println("01_srp: all checks passed")
}
