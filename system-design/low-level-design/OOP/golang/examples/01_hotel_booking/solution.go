// Problem: ../../../problems/01_hotel_booking.md   (main idea: ENCAPSULATION)
//
// WRONG FIRST DESIGN
//
//	Book(room string, checkIn, checkOut time.Time) storing raw time pairs. The
//	overlap test `aStart < bEnd && bStart < aEnd` is written inside Book(), again
//	inside IsAvailable(), again for maintenance, again for the waitlist. Nobody
//	checks checkOut > checkIn, so a backwards "stay" corrupts the data.
//
// WHY IT HURTS
//
//	Two dates are one concept ("a stay") with a rule ("ends after it starts"), but
//	nothing owns that rule, so every caller has to remember it.
//
// THE FIX
//
//	A small immutable DateRange whose only way in is NewDateRange (which validates)
//	and which owns Overlaps(). The booking service never compares raw dates again.
//	The follow-up (maintenance blocks, first free gap) reuses DateRange unchanged.
//
// GO DETAIL
//
//	Go has no `private` on a type: lowercase fields are private to the whole
//	PACKAGE. In this single-file demo that protects nothing, because all code here
//	is one package. In real code DateRange lives in its own package (say `stay`),
//	and then `start`/`end` really cannot be set from outside, so NewDateRange is
//	the only door.
//
// Run: go run solution.go
package main

import (
	"fmt"
	"sort"
	"time"
)

// DateRange is half-open [start, end): the end day is NOT occupied, so
// back-to-back stays are fine.
type DateRange struct {
	start, end time.Time
}

func NewDateRange(start, end time.Time) (DateRange, error) {
	if !end.After(start) {
		return DateRange{}, fmt.Errorf("end must be after start: %s .. %s",
			start.Format("2006-01-02"), end.Format("2006-01-02"))
	}
	return DateRange{start, end}, nil
}

func (r DateRange) Overlaps(o DateRange) bool { return r.start.Before(o.end) && o.start.Before(r.end) }
func (r DateRange) Nights() int               { return daysBetween(r.start, r.end) }
func (r DateRange) Equal(o DateRange) bool    { return r.start.Equal(o.start) && r.end.Equal(o.end) }

func daysBetween(a, b time.Time) int { return int(b.Sub(a).Hours() / 24) }

type HotelBookings struct {
	byRoom map[string][]DateRange
}

func NewHotelBookings() *HotelBookings {
	return &HotelBookings{byRoom: map[string][]DateRange{}}
}

func (h *HotelBookings) Conflicts(room string, stay DateRange) []DateRange {
	var found []DateRange
	for _, b := range h.byRoom[room] {
		if b.Overlaps(stay) {
			found = append(found, b)
		}
	}
	return found
}

func (h *HotelBookings) IsAvailable(room string, stay DateRange) bool {
	return len(h.Conflicts(room, stay)) == 0
}

func (h *HotelBookings) Book(room string, stay DateRange) bool {
	if !h.IsAvailable(room, stay) {
		return false
	}
	h.byRoom[room] = append(h.byRoom[room], stay)
	return true
}

func (h *HotelBookings) NightsBooked(room string) int {
	total := 0
	for _, b := range h.byRoom[room] {
		total += b.Nights()
	}
	return total
}

// FirstGap is the follow-up: the first free gap of `nights` nights inside the search window.
func (h *HotelBookings) FirstGap(room string, nights int, window DateRange) (DateRange, bool) {
	cursor := window.start
	blocking := h.Conflicts(room, window)
	sort.Slice(blocking, func(i, j int) bool { return blocking[i].start.Before(blocking[j].start) })
	fits := func(until time.Time) (DateRange, bool) {
		if daysBetween(cursor, until) < nights {
			return DateRange{}, false
		}
		r, err := NewDateRange(cursor, cursor.AddDate(0, 0, nights))
		return r, err == nil
	}
	for _, b := range blocking {
		if r, ok := fits(b.start); ok {
			return r, true
		}
		if b.end.After(cursor) {
			cursor = b.end
		}
	}
	return fits(window.end)
}

func check(condition bool, message string) {
	if !condition {
		panic("check failed: " + message)
	}
}

func jun(day int) time.Time { return time.Date(2025, time.June, day, 0, 0, 0, 0, time.UTC) }

func stay(from, to int) DateRange {
	r, err := NewDateRange(jun(from), jun(to))
	if err != nil {
		panic(err)
	}
	return r
}

func main() {
	hotel := NewHotelBookings()
	check(hotel.Book("101", stay(1, 5)), "first booking")
	check(hotel.Book("101", stay(5, 8)), "back-to-back is fine")
	check(!hotel.Book("101", stay(4, 6)), "overlaps both")
	check(hotel.Book("102", stay(4, 6)), "different room")
	check(hotel.NightsBooked("101") == 7, "nights booked")
	check(len(hotel.Conflicts("101", stay(4, 6))) == 2, "two conflicts")

	_, err := NewDateRange(jun(8), jun(8))
	check(err != nil, "zero-night stay must be rejected")

	// follow-up: maintenance is just another booking; FirstGap reuses DateRange
	window := stay(1, 30)
	gap, ok := hotel.FirstGap("101", 2, window)
	check(ok && gap.Equal(stay(8, 10)), "gap 1")
	check(hotel.Book("101", stay(10, 12)), "maintenance block")
	gap, ok = hotel.FirstGap("101", 3, window)
	check(ok && gap.Equal(stay(12, 15)), "gap 2")
	_, ok = hotel.FirstGap("101", 40, window)
	check(!ok, "no gap")

	fmt.Println("01_hotel_booking: all checks passed")
}
