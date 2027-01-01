// OCP: add behaviour by ADDING code, not by editing code that already works.
//
// WRONG FIRST DESIGN
//
//	ProcessByType(kind string, ...) is a switch on a string. A new type edits it,
//	and a typo ("Upi") falls through silently.
//
// THE FIX
//
//	A PaymentMethod interface and one type per method. Bitcoin is a new type;
//	ProcessPayment is not touched.
//
// GO DETAIL
//
//	No inheritance, so there is no "extend by subclass": OCP in Go is interface +
//	composition only. Satisfaction is implicit, so a new method can live in
//	another package and the interface's package never hears about it. A
//	one-method interface can also be a function type (PaymentFunc, like
//	http.HandlerFunc). The registry still grows by one line per method, but a
//	typo there is an explicit `ok == false`, not a silent fall-through.
//
// Run: go run main.go
package main

import "fmt"

// ---- BEFORE ----

// ProcessByType: a new type means editing this function and re-testing card and UPI.
func ProcessByType(kind string, amount float64) string {
	switch kind {
	case "CREDIT_CARD":
		return fmt.Sprintf("card:%.1f", amount)
	case "UPI":
		return fmt.Sprintf("upi:%.1f", amount)
	default:
		return "unsupported payment type: " + kind // silent failure
	}
}

// ---- AFTER ----

// PaymentMethod is owned by the consumer, ProcessPayment.
type PaymentMethod interface{ Pay(amount float64) string }

// ProcessPayment is never edited when a payment method is added.
func ProcessPayment(method PaymentMethod, amount float64) string { return method.Pay(amount) }

type CreditCardPayment struct{}

func (CreditCardPayment) Pay(amount float64) string { return fmt.Sprintf("card:%.1f", amount) }

type UpiPayment struct{}

func (UpiPayment) Pay(amount float64) string { return fmt.Sprintf("upi:%.1f", amount) }

// ---- v2: the new requirement. Nothing above this line changes. ----

type BitcoinPayment struct{}

func (BitcoinPayment) Pay(amount float64) string { return fmt.Sprintf("btc:%.1f", amount) }

// PaymentFunc makes a plain function a PaymentMethod.
type PaymentFunc func(amount float64) string

func (f PaymentFunc) Pay(amount float64) string { return f(amount) }

func check(condition bool, message string) {
	if !condition {
		panic("check failed: " + message)
	}
}

func main() {
	check(ProcessByType("UPI", 100) == "upi:100.0", "before: works")
	check(ProcessByType("BITCOIN", 100) == "unsupported payment type: BITCOIN", "before: new type needs an edit")
	check(ProcessByType("Upi", 100) == "unsupported payment type: Upi", "before: a typo fails silently")

	check(ProcessPayment(UpiPayment{}, 100) == "upi:100.0", "after: UPI")
	check(ProcessPayment(BitcoinPayment{}, 100) == "btc:100.0", "after: bitcoin, ProcessPayment untouched")

	cash := PaymentFunc(func(amount float64) string { return fmt.Sprintf("cash:%.1f", amount) })
	check(ProcessPayment(cash, 5) == "cash:5.0", "after: a plain function is a method too")

	// Something must still choose the implementation. That wiring is the one place that grows.
	registry := map[string]PaymentMethod{
		"CREDIT_CARD": CreditCardPayment{},
		"UPI":         UpiPayment{},
		"BITCOIN":     BitcoinPayment{}, // <- the only line added for bitcoin
	}
	check(ProcessPayment(registry["BITCOIN"], 1) == "btc:1.0", "registry lookup")
	_, ok := registry["Upi"]
	check(!ok, "after: a typo is an explicit miss, not a silent fall-through")

	fmt.Println("02_ocp: all checks passed")
}
