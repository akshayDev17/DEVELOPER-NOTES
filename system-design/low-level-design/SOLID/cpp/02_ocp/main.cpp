/*
 * OCP: add behaviour by ADDING code, not by editing code that already works.
 *
 * WRONG FIRST DESIGN
 *   processPayment(const std::string& type, ...) is an if/else chain. A new type edits it,
 *   and a typo ("Upi") falls through silently.
 *
 * THE FIX
 *   PaymentMethod interface + one class per method. Bitcoin is a new class; the processor
 *   is not touched. (Same code as the notes in ../../OCP Violation/, made runnable.)
 *
 * C++ DETAIL
 *   * No `interface` keyword: PaymentMethod is a class with only pure virtual functions (= 0).
 *   * The virtual destructor is not optional: the registry owns its objects through
 *     unique_ptr<PaymentMethod>, and deleting a derived object through a base pointer whose
 *     destructor is not virtual is undefined behaviour. Java's GC has no such rule.
 *   * `override` makes the compiler reject a mistyped pay() (say, a forgotten const). Without
 *     it you add a new function; at most a warning, and the base version still runs.
 *   * The processor only BORROWS the method (const PaymentMethod&), so a temporary is fine.
 *   * Java's Map.of(...) cannot hold unique_ptr (initializer lists copy), so the registry
 *     is filled one assignment at a time.
 *   * Java prints a double as "100.0", a C++ stream as "100"; text() restores the Java form.
 *   * std::function<std::string(double)> could replace this one-method interface. Kept as a
 *     named class so the Java/README names carry over.
 *
 * Build: g++ -std=c++17 -Wall -Wextra -Wpedantic -Werror -o sol main.cpp && ./sol
 */
#include <iostream>
#include <memory>
#include <sstream>
#include <stdexcept>
#include <string>
#include <unordered_map>

static std::string text(double amount) {
    std::ostringstream out;
    out << amount;
    std::string s = out.str();
    if (s.find_first_not_of("-0123456789") == std::string::npos) s += ".0";
    return s;
}

namespace before {

class PaymentProcessor {
public:
    std::string processPayment(const std::string& type, double amount) const {
        if (type == "CREDIT_CARD") return "card:" + text(amount);
        else if (type == "UPI") return "upi:" + text(amount);
        // New requirement (bitcoin) means editing this method and re-testing card and UPI.
        else return "unsupported payment type: " + type;        // silent failure
    }
};

}  // namespace before

namespace after {

class PaymentMethod {
public:
    virtual ~PaymentMethod() = default;
    virtual std::string pay(double amount) const = 0;
};

class CreditCardPayment : public PaymentMethod {
public:
    std::string pay(double amount) const override { return "card:" + text(amount); }
};

class UpiPayment : public PaymentMethod {
public:
    std::string pay(double amount) const override { return "upi:" + text(amount); }
};

// Never edited when a payment method is added.
class PaymentProcessor {
public:
    std::string processPayment(const PaymentMethod& method, double amount) const { return method.pay(amount); }
};

// ---- v2: the new requirement. Nothing above this line changes. ----
class BitcoinPayment : public PaymentMethod {
public:
    std::string pay(double amount) const override { return "btc:" + text(amount); }
};

}  // namespace after

static void check(bool condition, const char* message) {
    if (!condition) throw std::runtime_error(std::string("check failed: ") + message);
}

int main() {
    before::PaymentProcessor oldProcessor;
    check(oldProcessor.processPayment("UPI", 100) == "upi:100.0", "before: works");
    check(oldProcessor.processPayment("BITCOIN", 100).rfind("unsupported", 0) == 0, "before: new type needs an edit");
    check(oldProcessor.processPayment("Upi", 100).rfind("unsupported", 0) == 0, "before: a typo fails silently");

    after::PaymentProcessor processor;
    check(processor.processPayment(after::UpiPayment(), 100) == "upi:100.0", "after: UPI");
    check(processor.processPayment(after::BitcoinPayment(), 100) == "btc:100.0", "after: bitcoin, processor untouched");

    // Something must still choose the implementation. That wiring is the one place that grows.
    std::unordered_map<std::string, std::unique_ptr<after::PaymentMethod>> registry;
    registry["CREDIT_CARD"] = std::make_unique<after::CreditCardPayment>();
    registry["UPI"] = std::make_unique<after::UpiPayment>();
    registry["BITCOIN"] = std::make_unique<after::BitcoinPayment>();     // <- the only line added for bitcoin
    // at() throws on an unknown key; operator[] would quietly insert a null pointer.
    check(processor.processPayment(*registry.at("BITCOIN"), 1) == "btc:1.0", "registry lookup");

    std::cout << "02_ocp: all checks passed\n";
}
