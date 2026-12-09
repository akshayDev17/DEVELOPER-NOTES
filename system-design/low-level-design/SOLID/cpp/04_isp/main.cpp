/*
 * ISP: no CLIENT should depend on methods it does not use. Prefer small role interfaces.
 *
 * WRONG FIRST DESIGN
 *   One fat Machine interface. A print-only client depends on scan() and fax(), and the
 *   simple printer is forced to implement them (here by throwing, which is also an LSP
 *   violation).
 *
 * THE FIX
 *   Printable / Scannable / Faxable. Each class and each client names only what it needs.
 *   Names are capabilities (see OOP section 5), not IPrinter-style prefixes.
 *
 * C++ DETAIL
 *   * No `interface` keyword: each role is a class of pure virtual functions only.
 *   * Implementing several roles is plain multiple inheritance. It is safe here because the
 *     bases are stateless interfaces: no data to duplicate, no diamond to resolve.
 *   * The dependency is physical too: a client that includes the fat Machine header is
 *     recompiled when fax() changes; printReport(const Printable&) includes only the small one.
 *   * A SimplePrinter cannot be used as a Scannable: a compile error (snippet in main).
 *   * Methods are const so temporaries can be passed; unused parameters stay unnamed
 *     (-Wextra warns otherwise).
 *
 * Build: g++ -std=c++17 -Wall -Wextra -Wpedantic -Werror -o sol main.cpp && ./sol
 */
#include <iostream>
#include <stdexcept>
#include <string>

namespace before {

class Machine {
public:
    virtual ~Machine() = default;
    virtual std::string print(const std::string& doc) const = 0;
    virtual std::string scan() const = 0;
    virtual std::string fax(const std::string& doc) const = 0;
};

class SimplePrinter : public Machine {
public:
    std::string print(const std::string& doc) const override { return "printed " + doc; }
    std::string scan() const override { throw std::logic_error("not a scanner"); }
    std::string fax(const std::string&) const override { throw std::logic_error("not a fax"); }
};

// Only prints, yet depends on the whole Machine contract: change fax() and this client is affected.
std::string printReport(const Machine& m) { return m.print("report"); }

}  // namespace before

namespace after {

class Printable {
public:
    virtual ~Printable() = default;
    virtual std::string print(const std::string& doc) const = 0;
};

class Scannable {
public:
    virtual ~Scannable() = default;
    virtual std::string scan() const = 0;
};

class Faxable {
public:
    virtual ~Faxable() = default;
    virtual std::string fax(const std::string& doc) const = 0;
};

class SimplePrinter : public Printable {
public:
    std::string print(const std::string& doc) const override { return "printed " + doc; }
};

class AllInOne : public Printable, public Scannable, public Faxable {
public:
    std::string print(const std::string& doc) const override { return "printed " + doc; }
    std::string scan() const override { return "scanned"; }
    std::string fax(const std::string& doc) const override { return "faxed " + doc; }
};

// Depends on exactly one capability. Both classes above can be passed in.
std::string printReport(const Printable& p) { return p.print("report"); }

}  // namespace after

static void check(bool condition, const char* message) {
    if (!condition) throw std::runtime_error(std::string("check failed: ") + message);
}

template <typename F>
static std::string errorOf(F action) {
    try {
        action();
    } catch (const std::exception& e) {
        return e.what();
    }
    throw std::runtime_error("expected an exception");
}

int main() {
    before::SimplePrinter oldPrinter;
    check(before::printReport(oldPrinter) == "printed report", "before: printing works");
    std::string error = errorOf([&] { oldPrinter.scan(); });
    std::cout << "before: SimplePrinter.scan() -> " << error << "\n";
    check(error == "not a scanner", "before: scan() throws");

    after::SimplePrinter simple;
    after::AllInOne combo;
    check(after::printReport(simple) == "printed report", "after: simple printer");
    check(after::printReport(combo) == "printed report", "after: all-in-one");

    const after::Scannable& scanner = combo;           // scanning needs a Scannable
    check(scanner.scan() == "scanned", "after: all-in-one scans");
    // DOES NOT COMPILE: a SimplePrinter is not a Scannable.
    //   const after::Scannable& bad = simple;
    //   error: no viable conversion from 'after::SimplePrinter' to 'const after::Scannable'
    //   (Apple clang 17)

    std::cout << "04_isp: all checks passed\n";
}
