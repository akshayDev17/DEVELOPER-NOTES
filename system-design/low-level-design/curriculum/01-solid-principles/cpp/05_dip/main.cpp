/*
 * DIP: high-level policy must not depend on low-level detail; BOTH depend on an abstraction,
 * and the abstraction is shaped by what the high-level side needs.
 *
 * WRONG FIRST DESIGN
 *   ReportGenerator holds a Database member and builds it itself. It cannot be tested without
 *   a database, and switching the source means editing it.
 *
 * THE FIX
 *   ReportGenerator takes a DataSource through its constructor. DatabaseSource, FileSource
 *   and a test fake all plug in; ReportGenerator is never edited.
 *
 * C++ DETAIL: who owns the injected dependency?
 *   * Java's GC hides the question. Here the generator stores `const DataSource&`: it
 *     BORROWS. The caller (main, the wiring code) owns the source and must keep it alive
 *     longer than the generator.
 *   * A temporary source would dangle, since it dies at the end of the statement that built
 *     the generator. So the rvalue constructor is deleted and the source needs a name
 *     (snippet in main). To let the generator own its source, take std::unique_ptr<DataSource>
 *     by value instead; then main can no longer inspect a fake after handing it over.
 *   * Before, Database is a by-value member: ReportGenerator needs its full definition
 *     (#include) and its size. DIP shows in the includes: DataSource lives in the report
 *     module and the database module includes it, never the other way round.
 *   * DataSource has a virtual destructor, as every interface must that can be deleted
 *     through a base pointer (e.g. if someone injects a unique_ptr).
 *   * Java's String.join has no standard C++17 twin; join() is a small helper.
 *
 * Build: g++ -std=c++17 -Wall -Wextra -Wpedantic -Werror -o sol main.cpp && ./sol
 */
#include <cstddef>
#include <iostream>
#include <stdexcept>
#include <string>
#include <vector>

static std::string join(const std::vector<std::string>& items, const std::string& separator) {
    std::string out;
    for (std::size_t i = 0; i < items.size(); i++) out += (i ? separator : "") + items[i];
    return out;
}

namespace before {

class Database {
public:
    std::vector<std::string> rows() const { throw std::runtime_error("no database available in this environment"); }
};

class ReportGenerator {
public:
    std::string generate() const { return "report: " + join(db_.rows(), ", "); }

private:
    Database db_;                                   // hard-wired to the concrete class
};

}  // namespace before

namespace after {

// Owned by the report side: it says what ReportGenerator needs, nothing about databases.
class DataSource {
public:
    virtual ~DataSource() = default;
    virtual std::vector<std::string> rows() const = 0;
};

class ReportGenerator {
public:
    explicit ReportGenerator(const DataSource& source) : source_(source) {}   // dependency injected
    ReportGenerator(const DataSource&&) = delete;                             // a temporary would dangle

    std::string generate() const { return "report: " + join(source_.rows(), ", "); }

private:
    const DataSource& source_;                      // borrowed: the caller owns it
};

// Low-level details that implement the high-level side's interface.
class DatabaseSource : public DataSource {
public:
    std::vector<std::string> rows() const override { return {"db-1", "db-2"}; }   // stands in for a real query
};

class FileSource : public DataSource {
public:
    std::vector<std::string> rows() const override { return {"file-1"}; }
};

class FakeSource : public DataSource {
public:
    std::vector<std::string> rows() const override { return {"fake-1", "fake-2", "fake-3"}; }
};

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
    std::string error = errorOf([] { before::ReportGenerator().generate(); });
    std::cout << "before: cannot even test it: " << error << "\n";
    check(error == "no database available in this environment", "the hard-wired database fails");

    // main owns the sources; each generator only borrows one.
    after::FakeSource fake;
    after::DatabaseSource database;
    after::FileSource file;
    check(after::ReportGenerator(fake).generate() == "report: fake-1, fake-2, fake-3", "after: test with a fake");
    check(after::ReportGenerator(database).generate() == "report: db-1, db-2", "after: database");
    check(after::ReportGenerator(file).generate() == "report: file-1", "after: file, no edit to the generator");
    // DOES NOT COMPILE: the temporary source would be gone when generate() runs.
    //   after::ReportGenerator gen(after::FakeSource{});
    //   error: call to deleted constructor of 'after::ReportGenerator'
    //   (Apple clang 17)

    std::cout << "05_dip: all checks passed\n";
}
