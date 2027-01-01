/*
 * Problem: ../../../problems/01_hotel_booking.md   (main idea: ENCAPSULATION)
 *
 * WRONG FIRST DESIGN
 *   book(room, int checkIn, int checkOut) storing raw pairs. The overlap test
 *   `aStart < bEnd && bStart < aEnd` is written inside book(), again inside
 *   isAvailable(), again for maintenance, again for the waitlist. Nobody checks
 *   checkOut > checkIn, so a backwards "stay" corrupts the data.
 *
 * WHY IT HURTS
 *   Two dates are one concept ("a stay") with a rule ("ends after it starts"),
 *   but nothing owns that rule, so every caller has to remember it.
 *
 * THE FIX
 *   A small immutable DateRange that validates itself in its constructor and owns
 *   overlaps(). The booking service never compares raw days again. The follow-up
 *   (maintenance blocks, first free gap) reuses DateRange unchanged.
 *
 * Dates are plain day numbers here (June 1 == 1) to avoid <chrono> calendar noise;
 * the design does not depend on that.
 *
 * Build: g++ -std=c++17 -Wall -Wextra -o sol solution.cpp && ./sol
 */
#include <algorithm>
#include <iostream>
#include <map>
#include <optional>
#include <stdexcept>
#include <string>
#include <vector>

using Day = int;

// Half-open [start, end): the end day is NOT occupied, so back-to-back stays are fine.
class DateRange {
public:
    DateRange(Day start, Day end) : start_(start), end_(end) {
        if (end <= start) {
            throw std::invalid_argument("end must be after start: " + std::to_string(start) +
                                        " .. " + std::to_string(end));
        }
    }

    bool overlaps(const DateRange& other) const { return start_ < other.end_ && other.start_ < end_; }
    int nights() const { return end_ - start_; }
    Day start() const { return start_; }
    Day end() const { return end_; }
    bool operator==(const DateRange& o) const { return start_ == o.start_ && end_ == o.end_; }

private:
    Day start_;
    Day end_;
};

class HotelBookings {
public:
    std::vector<DateRange> conflicts(const std::string& room, const DateRange& stay) const {
        std::vector<DateRange> found;
        auto it = byRoom_.find(room);
        if (it == byRoom_.end()) return found;
        for (const auto& b : it->second) {
            if (b.overlaps(stay)) found.push_back(b);
        }
        return found;
    }

    bool isAvailable(const std::string& room, const DateRange& stay) const {
        return conflicts(room, stay).empty();
    }

    bool book(const std::string& room, const DateRange& stay) {
        if (!isAvailable(room, stay)) return false;
        byRoom_[room].push_back(stay);
        return true;
    }

    int nightsBooked(const std::string& room) const {
        auto it = byRoom_.find(room);
        if (it == byRoom_.end()) return 0;
        int total = 0;
        for (const auto& b : it->second) total += b.nights();
        return total;
    }

    // Follow-up: first free gap of `nights` nights inside the search window.
    std::optional<DateRange> firstGap(const std::string& room, int nights, const DateRange& window) const {
        Day cursor = window.start();
        auto blocking = conflicts(room, window);
        std::sort(blocking.begin(), blocking.end(),
                  [](const DateRange& a, const DateRange& b) { return a.start() < b.start(); });
        for (const auto& b : blocking) {
            if (b.start() - cursor >= nights) return DateRange(cursor, cursor + nights);
            cursor = std::max(cursor, b.end());
        }
        if (window.end() - cursor >= nights) return DateRange(cursor, cursor + nights);
        return std::nullopt;
    }

private:
    std::map<std::string, std::vector<DateRange>> byRoom_;
};

static void check(bool condition, const char* message) {
    if (!condition) throw std::runtime_error(std::string("check failed: ") + message);
}

int main() {
    HotelBookings hotel;
    check(hotel.book("101", DateRange(1, 5)), "first booking");
    check(hotel.book("101", DateRange(5, 8)), "back-to-back is fine");
    check(!hotel.book("101", DateRange(4, 6)), "overlaps both");
    check(hotel.book("102", DateRange(4, 6)), "different room");
    check(hotel.nightsBooked("101") == 7, "nights booked");
    check(hotel.conflicts("101", DateRange(4, 6)).size() == 2, "two conflicts");

    bool rejected = false;
    try { DateRange(8, 8); } catch (const std::invalid_argument&) { rejected = true; }
    check(rejected, "zero-night stay must be rejected");

    // follow-up: maintenance is just another booking; firstGap reuses DateRange
    DateRange window(1, 30);
    check(hotel.firstGap("101", 2, window) == DateRange(8, 10), "gap 1");
    check(hotel.book("101", DateRange(10, 12)), "maintenance block");
    check(hotel.firstGap("101", 3, window) == DateRange(12, 15), "gap 2");
    check(!hotel.firstGap("101", 40, window).has_value(), "no gap");

    std::cout << "01_hotel_booking: all checks passed\n";
}
