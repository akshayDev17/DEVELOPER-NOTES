/*
 * Problem: ../../../problems/03_rate_limiter.md   (main idea: INTERFACE)
 *
 * WRONG FIRST DESIGN
 *   allow(clientId) calls std::chrono::steady_clock::now() directly.
 *
 * WHY IT HURTS
 *   To test "the request at t=0 has left the window at t=10" you must sleep 10
 *   real seconds. Tests are slow and flaky, and you cannot replay a production
 *   log through the limiter at all.
 *
 * THE FIX
 *   Time is a dependency, not a fact. The limiter asks a Clock, and Clock is an
 *   interface (an abstract class with only pure virtual functions): SystemClock in
 *   production, FakeClock in tests. Nothing in the limiter changed to make it
 *   testable; it only stopped reaching out to the world.
 *
 * C++ detail: the limiter holds a Clock& (a non-owning reference), so the caller
 * decides the clock's lifetime and it must outlive the limiter.
 *
 * FOLLOW-UP (token bucket): write TokenBucket with the same allow(clientId) and
 *   the same injected Clock. Callers then depend on "something with allow()",
 *   which is another interface; omitted here to keep the file short.
 *
 * Build: g++ -std=c++17 -Wall -Wextra -o sol solution.cpp && ./sol
 */
#include <chrono>
#include <deque>
#include <iostream>
#include <stdexcept>
#include <string>
#include <unordered_map>

class Clock {
public:
    virtual ~Clock() = default;
    // Seconds from any fixed origin; only differences matter.
    virtual double now() const = 0;
};

class SystemClock : public Clock {
public:
    double now() const override {
        using namespace std::chrono;
        return duration<double>(steady_clock::now().time_since_epoch()).count();
    }
};

class FakeClock : public Clock {
public:
    explicit FakeClock(double start = 0) : t_(start) {}
    double now() const override { return t_; }
    void set(double t) { t_ = t; }
    void advance(double seconds) { t_ += seconds; }

private:
    double t_;
};

// Sliding-window log: at most maxRequests accepted requests in any (t - window, t].
class RateLimiter {
public:
    RateLimiter(int maxRequests, double windowSeconds, const Clock& clock)
        : maxRequests_(maxRequests), windowSeconds_(windowSeconds), clock_(clock) {}

    bool allow(const std::string& clientId) {
        double now = clock_.now();
        auto& log = accepted_[clientId];
        while (!log.empty() && log.front() <= now - windowSeconds_) log.pop_front();
        if (static_cast<int>(log.size()) >= maxRequests_) return false;   // rejected requests do not count
        log.push_back(now);
        return true;
    }

private:
    int maxRequests_;
    double windowSeconds_;
    const Clock& clock_;
    std::unordered_map<std::string, std::deque<double>> accepted_;
};

static void check(bool condition, const char* message) {
    if (!condition) throw std::runtime_error(std::string("check failed: ") + message);
}

int main() {
    FakeClock clock;
    RateLimiter limiter(3, 10, clock);

    SystemClock wall;
    double started = wall.now();

    clock.set(0);  check(limiter.allow("a"), "t=0");
    clock.set(1);  check(limiter.allow("a"), "t=1");
    clock.set(2);  check(limiter.allow("a"), "t=2");
    clock.set(3);  check(!limiter.allow("a"), "t=3 rejected");
    clock.set(9);  check(!limiter.allow("a"), "t=9 rejected");
    clock.set(10); check(limiter.allow("a"), "t=10: the request at t=0 left the window");
    check(limiter.allow("b"), "clients are independent");

    clock.set(1000);
    for (int i = 0; i < 3; i++) check(limiter.allow("c"), "burst");
    check(!limiter.allow("c"), "burst over the limit");
    check(wall.now() - started < 0.1, "no sleeping anywhere");

    std::cout << "03_rate_limiter: all checks passed\n";
}
