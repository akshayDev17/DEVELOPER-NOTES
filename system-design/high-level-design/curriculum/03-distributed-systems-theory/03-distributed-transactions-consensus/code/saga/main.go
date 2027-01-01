// Command saga simulates an ORCHESTRATED saga for a booking flow:
//
//	CreateOrder -> ReservePayment -> ReserveInventory -> ConfirmShipping
//
// Every step has a compensating action. In this run, ReserveInventory fails
// ("out of stock"), so the orchestrator runs the compensations of the
// already-completed steps IN REVERSE ORDER:
//
//	ReleaseInventory (skipped - it never ran) -> ReleasePayment -> CancelOrder
//
// The orchestration loop is generic: steps are a slice of {name, run,
// compensate}, so adding a step means appending one element.
package main

import (
	"errors"
	"fmt"
)

// Step is one local transaction inside the saga: a forward action and the
// compensating action that undoes it.
type Step struct {
	name       string
	run        func() error
	compensate func()
}

// Saga orchestrates the steps in order and, on failure, compensates the
// completed steps in reverse order.
type Saga struct {
	steps []Step
}

// Execute runs the saga. It returns true if every step succeeded.
func (s *Saga) Execute() bool {
	completed := []Step{} // steps that ran successfully and may need compensation

	fmt.Println(">>> FORWARD: executing saga steps in order")
	for _, step := range s.steps {
		fmt.Printf("  -> %s\n", step.name)
		if err := step.run(); err != nil {
			fmt.Printf("  !!! %s FAILED: %v\n", step.name, err)
			fmt.Println(">>> COMPENSATING: running compensating transactions in REVERSE order")
			for i := len(completed) - 1; i >= 0; i-- {
				fmt.Printf("  <- %s (compensating %s)\n", completed[i].name, completed[i].name)
				completed[i].compensate()
			}
			fmt.Println(">>> SAGA ROLLED BACK - state consistent (no partial booking)")
			return false
		}
		completed = append(completed, step)
	}
	fmt.Println(">>> SAGA COMPLETED - all steps committed")
	return true
}

// The four services of the booking flow. Each forward action returns an error
// on failure; each compensating action prints what it undoes.
var (
	orderID    = "ORD-1001"
	paymentID  = "PAY-77"
	inventoryQ = 0 // warehouse stock level - drives the failure
)

func createOrder() error {
	fmt.Printf("      [OrderService]     created order %s\n", orderID)
	return nil
}

func cancelOrder() {
	fmt.Printf("      [OrderService]     cancelled order %s\n", orderID)
}

func reservePayment() error {
	fmt.Printf("      [PaymentService]   reserved payment %s (card authorized, funds held)\n", paymentID)
	return nil
}

func releasePayment() {
	fmt.Printf("      [PaymentService]   released payment %s (authorization voided)\n", paymentID)
}

func reserveInventory() error {
	if inventoryQ <= 0 {
		return errors.New("out of stock for item SKU-42")
	}
	inventoryQ--
	fmt.Printf("      [InventoryService] reserved 1 unit (stock left: %d)\n", inventoryQ)
	return nil
}

func releaseInventory() {
	inventoryQ++
	fmt.Printf("      [InventoryService] released 1 unit (stock back to: %d)\n", inventoryQ)
}

func confirmShipping() error {
	fmt.Printf("      [ShippingService]  confirmed shipping for %s\n", orderID)
	return nil
}

func cancelShipping() {
	fmt.Printf("      [ShippingService]  cancelled shipping for %s\n", orderID)
}

func main() {
	fmt.Println("=== ORCHESTRATED SAGA: booking flow ===")
	fmt.Println("Flow: CreateOrder -> ReservePayment -> ReserveInventory -> ConfirmShipping")
	fmt.Println("(each step has a compensating transaction; ReserveInventory will fail)")
	fmt.Println()

	saga := &Saga{steps: []Step{
		{name: "CreateOrder", run: createOrder, compensate: cancelOrder},
		{name: "ReservePayment", run: reservePayment, compensate: releasePayment},
		{name: "ReserveInventory", run: reserveInventory, compensate: releaseInventory},
		{name: "ConfirmShipping", run: confirmShipping, compensate: cancelShipping},
	}}

	ok := saga.Execute()

	fmt.Println("\n=== FINAL SUMMARY ===")
	if ok {
		fmt.Println("Booking committed: order confirmed, payment charged, stock reserved, shipping scheduled.")
	} else {
		fmt.Println("Booking failed: every completed step was compensated -> no orphaned resources.")
	}
}
