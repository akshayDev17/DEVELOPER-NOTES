// Port of java/Composition.java.
//
// Reuse by inheritance vs reuse by composition: count the vehicles that come through an entry gate.
// The fragile base class bites here only because admit() is `virtual`. If it were not virtual,
// EntryGate::admitAll would call EntryGate::admit directly (no double count). That is the
// "make it non-overridable" fix, but the parent has to decide it upfront.
//
// Build: c++ -std=c++17 -Wall -Wextra -o composition Composition.cpp && ./composition
#include <iostream>
#include <memory>
#include <string>
#include <utility>
#include <vector>

struct Parkable {
    virtual ~Parkable() = default;
    virtual void assign(const std::string& vehicle) = 0;
};
struct RegularSpot : Parkable {
    std::string parked;
    void assign(const std::string& vehicle) override { parked = vehicle; }
};
struct EvSpot : RegularSpot {
    void assign(const std::string& vehicle) override {
        RegularSpot::assign(vehicle);
        std::cout << "charging\n";
    }
};

struct Arrival {
    std::shared_ptr<Parkable> spot;
    std::string vehicle;
};
using Arrivals = std::vector<Arrival>;

struct Admitting {
    virtual ~Admitting() = default;
    virtual void admit(Parkable& spot, const std::string& vehicle) = 0;
    virtual void admitAll(const Arrivals& arrivals) = 0;
};

// The class being reused. Note: admitAll() is implemented by calling admit() (a private detail).
class EntryGate : public Admitting {
public:
    void admit(Parkable& spot, const std::string& vehicle) override { spot.assign(vehicle); }
    void admitAll(const Arrivals& arrivals) override {
        for (const auto& a : arrivals) admit(*a.spot, a.vehicle);   // self-use: this->admit(), virtual
    }
};

// INHERITANCE: counts entries by overriding admit() and admitAll().
struct InheritedCountingGate : EntryGate {
    int entries() const { return entries_; }
    void admit(Parkable& spot, const std::string& vehicle) override {
        ++entries_;
        EntryGate::admit(spot, vehicle);
    }
    void admitAll(const Arrivals& arrivals) override {
        entries_ += static_cast<int>(arrivals.size());
        EntryGate::admitAll(arrivals);               // calls this->admit() -> counts AGAIN
    }

private:
    int entries_ = 0;
};

// COMPOSITION: holds a gate and delegates. The held gate never calls back into this wrapper.
class CountingGate : public Admitting {
public:
    explicit CountingGate(std::unique_ptr<Admitting> inner) : inner_(std::move(inner)) {}
    int entries() const { return entries_; }
    void admit(Parkable& spot, const std::string& vehicle) override {
        ++entries_;
        inner_->admit(spot, vehicle);
    }
    void admitAll(const Arrivals& arrivals) override {
        entries_ += static_cast<int>(arrivals.size());
        inner_->admitAll(arrivals);                  // calls inner->admit(), NOT this->admit()
    }

private:
    std::unique_ptr<Admitting> inner_;
    int entries_ = 0;
};

int main() {
    const Arrivals arriving = {{std::make_shared<RegularSpot>(), "KA-01"},
                               {std::make_shared<EvSpot>(), "KA-02"},
                               {std::make_shared<RegularSpot>(), "KA-03"}};

    InheritedCountingGate byInheritance;
    byInheritance.admitAll(arriving);
    std::cout << "inheritance: entries = " << byInheritance.entries() << "  (expected 3)\n";

    CountingGate byComposition(std::make_unique<EntryGate>());
    byComposition.admitAll(arriving);
    std::cout << "composition: entries = " << byComposition.entries() << "  (expected 3)\n";
}
