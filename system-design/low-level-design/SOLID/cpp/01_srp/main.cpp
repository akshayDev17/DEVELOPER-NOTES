/*
 * SRP: a class should have ONE reason to change (one stakeholder whose requests change it).
 *
 * WRONG FIRST DESIGN
 *   Invoice holds the data AND the print layout. Accounting changes the total rules;
 *   the designer changes the layout. Two different reasons, one class.
 *
 * THE FIX
 *   Invoice (data + total) and InvoicePrinter (layout). A new layout is a new class.
 *
 * C++ DETAIL
 *   * Java's Before/After holder classes are namespaces here; `record Line` is a plain struct.
 *   * Invoice stores a COPY of the lines (value semantics). Java shared a reference to an
 *     immutable List.
 *   * No String.format / std::format before C++20, so the layout uses snprintf.
 *   * The split also pays at build time: put InvoicePrinter in its own header and .cpp, and a
 *     layout request recompiles that file only, not everything that includes Invoice.
 *     (A free function render(const Invoice&) would do as well; a class mirrors the Java.)
 *
 * Build: g++ -std=c++17 -Wall -Wextra -Wpedantic -Werror -o sol main.cpp && ./sol
 */
#include <cstdio>
#include <iostream>
#include <stdexcept>
#include <string>
#include <utility>
#include <vector>

struct Line {
    std::string description;
    int quantity;
    double unitPrice;

    double amount() const { return quantity * unitPrice; }
};

template <typename... Args>
static std::string fmt(const char* format, Args... args) {
    char buf[128];
    std::snprintf(buf, sizeof buf, format, args...);
    return buf;
}

namespace before {

// Reason to change #1: how totals are computed. Reason to change #2: how it is printed.
class Invoice {
public:
    explicit Invoice(std::vector<Line> lines) : lines_(std::move(lines)) {}

    double total() const {
        double sum = 0;
        for (const Line& l : lines_) sum += l.amount();
        return sum;
    }

    std::string print() const {
        std::string out = std::string(32, '-') + "\n";
        for (const Line& l : lines_) {
            out += fmt("| %-8s | %2d | %6.2f |\n", l.description.c_str(), l.quantity, l.amount());
        }
        return out + std::string(32, '-') + "\n" + fmt("total %.2f", total());
    }

private:
    std::vector<Line> lines_;
};

}  // namespace before

namespace after {

// Changes only when the accounting rules change.
class Invoice {
public:
    explicit Invoice(std::vector<Line> lines) : lines_(std::move(lines)) {}

    const std::vector<Line>& lines() const { return lines_; }

    double total() const {
        double sum = 0;
        for (const Line& l : lines_) sum += l.amount();
        return sum;
    }

private:
    std::vector<Line> lines_;
};

// Changes only when the print layout changes.
class InvoicePrinter {
public:
    std::string render(const Invoice& invoice) const {
        std::string out = std::string(32, '-') + "\n";
        for (const Line& l : invoice.lines()) {
            out += fmt("| %-8s | %2d | %6.2f |\n", l.description.c_str(), l.quantity, l.amount());
        }
        return out + std::string(32, '-') + "\n" + fmt("total %.2f", invoice.total());
    }
};

// Feature request: a one-line layout. New class; Invoice and InvoicePrinter are not edited.
class CompactInvoicePrinter {
public:
    std::string render(const Invoice& invoice) const {
        return std::to_string(invoice.lines().size()) + " lines, total " + fmt("%.2f", invoice.total());
    }
};

}  // namespace after

static void check(bool condition, const char* message) {
    if (!condition) throw std::runtime_error(std::string("check failed: ") + message);
}

int main() {
    const std::vector<Line> lines{{"Widget", 2, 5.00}, {"Gadget", 1, 12.50}};

    before::Invoice beforeInvoice(lines);
    after::Invoice afterInvoice(lines);
    std::string printed = after::InvoicePrinter().render(afterInvoice);

    std::cout << printed << "\n";
    check(afterInvoice.total() == 22.5, "total");
    check(beforeInvoice.print() == printed, "same output before and after the split");

    std::string compact = after::CompactInvoicePrinter().render(afterInvoice);
    std::cout << compact << "\n";
    check(compact == "2 lines, total 22.50", "compact layout added without editing Invoice");

    std::cout << "01_srp: all checks passed\n";
}
