"""Problem: ../../../problems/01_hotel_booking.md   (main idea: ENCAPSULATION)

WRONG FIRST DESIGN
    book(room, check_in, check_out) with raw (date, date) pairs stored in a dict.
    The overlap test `a_start < b_end and b_start < a_end` gets written inside
    book(), again inside is_available(), again for maintenance blocks, again for
    the waitlist. Nobody checks check_out > check_in, so a (Jun 8, Jun 3) "stay"
    quietly corrupts the data.

WHY IT HURTS
    Two dates are one concept ("a stay") with a rule ("ends after it starts"), but
    nothing owns that rule, so every caller has to remember it.

THE FIX
    A small immutable DateRange that validates itself and owns overlaps().
    The booking service never compares raw dates again.
    Follow-up (maintenance blocks, first free gap) reuses DateRange unchanged.
"""
from __future__ import annotations

from dataclasses import dataclass
from datetime import date, timedelta


@dataclass(frozen=True)
class DateRange:
    """Half-open [start, end): the end date is NOT occupied, so back-to-back stays are fine."""

    start: date
    end: date

    def __post_init__(self) -> None:
        if self.end <= self.start:
            raise ValueError(f"end must be after start: {self.start} .. {self.end}")

    def overlaps(self, other: DateRange) -> bool:
        return self.start < other.end and other.start < self.end

    def nights(self) -> int:
        return (self.end - self.start).days


class HotelBookings:
    def __init__(self) -> None:
        self._by_room: dict[str, list[DateRange]] = {}

    def conflicts(self, room: str, stay: DateRange) -> list[DateRange]:
        return [b for b in self._by_room.get(room, []) if b.overlaps(stay)]

    def is_available(self, room: str, stay: DateRange) -> bool:
        return not self.conflicts(room, stay)

    def book(self, room: str, stay: DateRange) -> bool:
        if not self.is_available(room, stay):
            return False
        self._by_room.setdefault(room, []).append(stay)
        return True

    def nights_booked(self, room: str) -> int:
        return sum(b.nights() for b in self._by_room.get(room, []))

    # --- follow-up: first free gap of N nights inside a search window ---
    def first_gap(self, room: str, nights: int, window: DateRange) -> DateRange | None:
        cursor = window.start
        for b in sorted(self.conflicts(room, window), key=lambda b: b.start):
            if (b.start - cursor).days >= nights:
                return DateRange(cursor, cursor + timedelta(days=nights))
            cursor = max(cursor, b.end)
        if (window.end - cursor).days >= nights:
            return DateRange(cursor, cursor + timedelta(days=nights))
        return None


def jun(day: int) -> date:
    return date(2025, 6, day)


if __name__ == "__main__":
    hotel = HotelBookings()
    assert hotel.book("101", DateRange(jun(1), jun(5)))
    assert hotel.book("101", DateRange(jun(5), jun(8)))          # back-to-back is fine
    assert not hotel.book("101", DateRange(jun(4), jun(6)))      # overlaps both
    assert hotel.book("102", DateRange(jun(4), jun(6)))          # different room
    assert hotel.nights_booked("101") == 7
    assert len(hotel.conflicts("101", DateRange(jun(4), jun(6)))) == 2

    try:
        DateRange(jun(8), jun(8))
        raise AssertionError("zero-night stay must be rejected")
    except ValueError:
        pass

    # follow-up: maintenance is just another booking; first_gap reuses DateRange
    window = DateRange(jun(1), jun(30))
    assert hotel.first_gap("101", 2, window) == DateRange(jun(8), jun(10))
    assert hotel.book("101", DateRange(jun(10), jun(12)))        # e.g. a maintenance block
    assert hotel.first_gap("101", 3, window) == DateRange(jun(12), jun(15))
    assert hotel.first_gap("101", 40, window) is None

    print("01_hotel_booking: all checks passed")
