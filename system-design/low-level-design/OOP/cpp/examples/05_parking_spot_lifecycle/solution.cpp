/*
 * Problem: ../../../problems/05_parking_spot_lifecycle.md   (main idea: POLYMORPHISM OVER STATE + COMPOSITION)
 *
 * WRONG FIRST DESIGN (two of them)
 *   A) enum State + `switch (state_)` inside reserve(), park(), leave(), cancel(),
 *      ... Five states x six operations = a 30-cell table smeared across six
 *      functions.
 *   B) `class ReservedSpot : public ParkingSpot`, `class OccupiedSpot : ...`.
 *      An object cannot change its class at runtime, so "becoming occupied" would
 *      mean replacing the spot object and fixing every reference to it.
 *
 * WHY IT HURTS
 *   The behaviour changes over time while the object (and its identity) stays the
 *   same. Neither a switch nor subclassing models "same object, different
 *   behaviour now".
 *
 * THE FIX
 *   The spot HOLDS a state object (composition, via unique_ptr) and forwards every
 *   operation to it (polymorphism). Each state class is one column of the table.
 *   Unlisted operations inherit a default that throws, so a state only writes the
 *   operations it actually allows.
 *
 * C++ DETAIL: a state must not destroy itself while one of its own member functions
 *   is running. So states never replace themselves directly; they ask the spot to
 *   move to a new state (to()), and the spot swaps only AFTER the call returns
 *   (commit()). In Java/Python the garbage collector hides this hazard.
 *
 * FOLLOW-UP
 *   Charging (new state) + audit log (one place: commit()). Existing states are not
 *   re-read. The one honest edit: Occupied gains startCharging(), because that is
 *   the only way into the new state.
 *
 * Build: g++ -std=c++17 -Wall -Wextra -o sol solution.cpp && ./sol
 */
#include <iostream>
#include <memory>
#include <stdexcept>
#include <string>
#include <vector>

class Clock {
public:
    virtual ~Clock() = default;
    virtual double now() const = 0;
};

class FakeClock : public Clock {
public:
    double now() const override { return t_; }
    void advance(double seconds) { t_ += seconds; }

private:
    double t_ = 0;
};

struct Vehicle {
    std::string plate;
    std::string driver;
};

class IllegalTransition : public std::runtime_error {
public:
    IllegalTransition(const std::string& op, const std::string& state, const std::string& detail = "")
        : std::runtime_error(op + " not allowed in " + state + (detail.empty() ? "" : " (" + detail + ")")) {}
};

class ParkingSpot;

// Default for every operation is "not allowed". States override what they allow.
class SpotState {
public:
    virtual ~SpotState() = default;
    virtual std::string name() const = 0;

    virtual void reserve(ParkingSpot&, const std::string&) { throw IllegalTransition("reserve", name()); }
    virtual void park(ParkingSpot&, const Vehicle&) { throw IllegalTransition("park", name()); }
    virtual double leave(ParkingSpot&) { throw IllegalTransition("leave", name()); }
    virtual void cancel(ParkingSpot&) { throw IllegalTransition("cancel", name()); }
    virtual void markOutOfService(ParkingSpot&) { throw IllegalTransition("markOutOfService", name()); }
    virtual void restore(ParkingSpot&) { throw IllegalTransition("restore", name()); }
    virtual void startCharging(ParkingSpot&) { throw IllegalTransition("startCharging", name()); }  // follow-up
    virtual void stopCharging(ParkingSpot&) { throw IllegalTransition("stopCharging", name()); }    // follow-up
    // Time-driven transitions (only Reserved has one).
    virtual void onTick(ParkingSpot&) {}
};

class ParkingSpot {
public:
    explicit ParkingSpot(const Clock& clock);

    const Clock& clock() const { return clock_; }
    void to(std::unique_ptr<SpotState> next) { pending_ = std::move(next); }   // applied by commit()

    std::string stateName() { tick(); return state_->name(); }
    void reserve(const std::string& driver) { tick(); state_->reserve(*this, driver); commit(); }
    void park(const Vehicle& v) { tick(); state_->park(*this, v); commit(); }
    double leave() { tick(); double minutes = state_->leave(*this); commit(); return minutes; }
    void cancel() { tick(); state_->cancel(*this); commit(); }
    void markOutOfService() { tick(); state_->markOutOfService(*this); commit(); }
    void restore() { tick(); state_->restore(*this); commit(); }
    void startCharging() { tick(); state_->startCharging(*this); commit(); }
    void stopCharging() { tick(); state_->stopCharging(*this); commit(); }

    std::vector<std::string> audit;          // follow-up: "from->to"

private:
    void tick() { state_->onTick(*this); commit(); }
    void commit() {
        if (!pending_) return;
        audit.push_back(state_->name() + "->" + pending_->name());
        state_ = std::move(pending_);        // the old state dies here, after its method returned
    }

    const Clock& clock_;
    std::unique_ptr<SpotState> state_;
    std::unique_ptr<SpotState> pending_;
};

class Occupied;
class Available : public SpotState {
public:
    std::string name() const override { return "Available"; }
    void reserve(ParkingSpot&, const std::string&) override;
    void park(ParkingSpot&, const Vehicle&) override;
    void markOutOfService(ParkingSpot&) override;
};

class Reserved : public SpotState {
public:
    static constexpr double kHoldSeconds = 5 * 60;
    Reserved(std::string holder, double since) : holder_(std::move(holder)), since_(since) {}
    std::string name() const override { return "Reserved"; }
    void park(ParkingSpot&, const Vehicle&) override;
    void cancel(ParkingSpot& spot) override;
    void onTick(ParkingSpot& spot) override;

private:
    std::string holder_;
    double since_;
};

class Occupied : public SpotState {
public:
    Occupied(Vehicle vehicle, double since) : vehicle_(std::move(vehicle)), since_(since) {}
    std::string name() const override { return "Occupied"; }
    double leave(ParkingSpot& spot) override;
    void startCharging(ParkingSpot& spot) override;      // follow-up: the one edit

private:
    Vehicle vehicle_;
    double since_;
};

class OutOfService : public SpotState {
public:
    std::string name() const override { return "OutOfService"; }
    void restore(ParkingSpot& spot) override;
};

class Charging : public SpotState {                      // follow-up: new state, new class
public:
    Charging(Vehicle vehicle, double since) : vehicle_(std::move(vehicle)), since_(since) {}
    std::string name() const override { return "Charging"; }
    void stopCharging(ParkingSpot& spot) override;

private:
    Vehicle vehicle_;
    double since_;
};

ParkingSpot::ParkingSpot(const Clock& clock) : clock_(clock), state_(std::make_unique<Available>()) {}

void Available::reserve(ParkingSpot& spot, const std::string& driver) {
    spot.to(std::make_unique<Reserved>(driver, spot.clock().now()));
}
void Available::park(ParkingSpot& spot, const Vehicle& v) {
    spot.to(std::make_unique<Occupied>(v, spot.clock().now()));
}
void Available::markOutOfService(ParkingSpot& spot) { spot.to(std::make_unique<OutOfService>()); }

void Reserved::park(ParkingSpot& spot, const Vehicle& v) {
    if (v.driver != holder_) throw IllegalTransition("park", name(), "held for " + holder_);
    spot.to(std::make_unique<Occupied>(v, spot.clock().now()));
}
void Reserved::cancel(ParkingSpot& spot) { spot.to(std::make_unique<Available>()); }
void Reserved::onTick(ParkingSpot& spot) {
    if (spot.clock().now() - since_ >= kHoldSeconds) spot.to(std::make_unique<Available>());
}

double Occupied::leave(ParkingSpot& spot) {
    double minutes = (spot.clock().now() - since_) / 60;
    spot.to(std::make_unique<Available>());
    return minutes;
}
void Occupied::startCharging(ParkingSpot& spot) { spot.to(std::make_unique<Charging>(vehicle_, since_)); }

void OutOfService::restore(ParkingSpot& spot) { spot.to(std::make_unique<Available>()); }

void Charging::stopCharging(ParkingSpot& spot) { spot.to(std::make_unique<Occupied>(vehicle_, since_)); }

static void check(bool condition, const char* message) {
    if (!condition) throw std::runtime_error(std::string("check failed: ") + message);
}

template <typename F>
static std::string errorOf(F action) {
    try {
        action();
    } catch (const IllegalTransition& e) {
        return e.what();
    }
    throw std::runtime_error("expected IllegalTransition");
}

int main() {
    FakeClock clock;
    ParkingSpot spot(clock);
    Vehicle aliceCar{"KA-01", "alice"}, bobCar{"KA-02", "bob"};

    check(spot.stateName() == "Available", "starts Available");
    spot.reserve("alice");
    check(spot.stateName() == "Reserved", "reserved");
    check(errorOf([&] { spot.park(bobCar); }) == "park not allowed in Reserved (held for alice)", "wrong driver");
    check(errorOf([&] { spot.markOutOfService(); }).find("markOutOfService") != std::string::npos,
          "held spot cannot go out of service");
    spot.park(aliceCar);
    check(spot.stateName() == "Occupied", "occupied");
    clock.advance(600);
    check(spot.leave() == 10.0, "ten minutes parked");
    check(spot.stateName() == "Available", "available again");

    // reservation expires on its own
    spot.reserve("carol");
    clock.advance(Reserved::kHoldSeconds);
    check(spot.stateName() == "Available", "reservation expired");

    // a few illegal operations from the table
    check(errorOf([&] { spot.leave(); }) == "leave not allowed in Available", "leave when free");
    check(errorOf([&] { spot.restore(); }) == "restore not allowed in Available", "restore when free");
    spot.markOutOfService();
    check(errorOf([&] { spot.reserve("dave"); }) == "reserve not allowed in OutOfService", "reserve when broken");
    spot.restore();

    // follow-up: charging, and the audit log recorded every transition
    spot.park(bobCar);
    spot.startCharging();
    check(errorOf([&] { spot.leave(); }) == "leave not allowed in Charging", "must stop charging first");
    spot.stopCharging();
    spot.leave();
    const std::vector<std::string> expected{"Available->Occupied", "Occupied->Charging",
                                            "Charging->Occupied", "Occupied->Available"};
    check(std::vector<std::string>(spot.audit.end() - 4, spot.audit.end()) == expected, "audit log");

    std::cout << "05_parking_spot_lifecycle: all checks passed\n";
}
