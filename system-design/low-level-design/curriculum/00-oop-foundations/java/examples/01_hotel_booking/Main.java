/*
 * Problem: ../../../problems/01_hotel_booking.md   (main idea: ENCAPSULATION)
 *
 * WRONG FIRST DESIGN
 *   book(room, LocalDate checkIn, LocalDate checkOut) storing raw date pairs.
 *   The overlap test `aStart < bEnd && bStart < aEnd` is written inside book(),
 *   again inside isAvailable(), again for maintenance, again for the waitlist.
 *   Nobody checks checkOut > checkIn, so a backwards "stay" corrupts the data.
 *
 * WHY IT HURTS
 *   Two dates are one concept ("a stay") with a rule ("ends after it starts"),
 *   but nothing owns that rule, so every caller has to remember it.
 *
 * THE FIX
 *   A small immutable DateRange that validates itself and owns overlaps().
 *   The booking service never compares raw dates again. The follow-up
 *   (maintenance blocks, first free gap) reuses DateRange unchanged.
 *
 * Run:  javac Main.java && java Main
 */
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Half-open [start, end): the end date is NOT occupied, so back-to-back stays are fine. */
record DateRange(LocalDate start, LocalDate end) {
    DateRange {                                   // compact constructor: the invariant lives here
        if (!end.isAfter(start)) {
            throw new IllegalArgumentException("end must be after start: " + start + " .. " + end);
        }
    }

    boolean overlaps(DateRange other) {
        return start.isBefore(other.end) && other.start.isBefore(end);
    }

    long nights() {
        return ChronoUnit.DAYS.between(start, end);
    }
}

class HotelBookings {
    private final Map<String, List<DateRange>> byRoom = new HashMap<>();

    List<DateRange> conflicts(String room, DateRange stay) {
        return byRoom.getOrDefault(room, List.of()).stream().filter(b -> b.overlaps(stay)).toList();
    }

    boolean isAvailable(String room, DateRange stay) {
        return conflicts(room, stay).isEmpty();
    }

    boolean book(String room, DateRange stay) {
        if (!isAvailable(room, stay)) return false;
        byRoom.computeIfAbsent(room, r -> new ArrayList<>()).add(stay);
        return true;
    }

    long nightsBooked(String room) {
        return byRoom.getOrDefault(room, List.of()).stream().mapToLong(DateRange::nights).sum();
    }

    /** Follow-up: first free gap of `nights` nights inside the search window. */
    Optional<DateRange> firstGap(String room, int nights, DateRange window) {
        LocalDate cursor = window.start();
        List<DateRange> blocking = new ArrayList<>(conflicts(room, window));
        blocking.sort(Comparator.comparing(DateRange::start));
        for (DateRange b : blocking) {
            if (ChronoUnit.DAYS.between(cursor, b.start()) >= nights) {
                return Optional.of(new DateRange(cursor, cursor.plusDays(nights)));
            }
            if (b.end().isAfter(cursor)) cursor = b.end();
        }
        if (ChronoUnit.DAYS.between(cursor, window.end()) >= nights) {
            return Optional.of(new DateRange(cursor, cursor.plusDays(nights)));
        }
        return Optional.empty();
    }
}

public class Main {
    static LocalDate jun(int day) { return LocalDate.of(2025, 6, day); }

    static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    public static void main(String[] args) {
        HotelBookings hotel = new HotelBookings();
        check(hotel.book("101", new DateRange(jun(1), jun(5))), "first booking");
        check(hotel.book("101", new DateRange(jun(5), jun(8))), "back-to-back is fine");
        check(!hotel.book("101", new DateRange(jun(4), jun(6))), "overlaps both");
        check(hotel.book("102", new DateRange(jun(4), jun(6))), "different room");
        check(hotel.nightsBooked("101") == 7, "nights booked");
        check(hotel.conflicts("101", new DateRange(jun(4), jun(6))).size() == 2, "two conflicts");

        try {
            new DateRange(jun(8), jun(8));
            throw new AssertionError("zero-night stay must be rejected");
        } catch (IllegalArgumentException expected) { }

        // follow-up: maintenance is just another booking; firstGap reuses DateRange
        DateRange window = new DateRange(jun(1), jun(30));
        check(hotel.firstGap("101", 2, window).equals(Optional.of(new DateRange(jun(8), jun(10)))), "gap 1");
        check(hotel.book("101", new DateRange(jun(10), jun(12))), "maintenance block");
        check(hotel.firstGap("101", 3, window).equals(Optional.of(new DateRange(jun(12), jun(15)))), "gap 2");
        check(hotel.firstGap("101", 40, window).isEmpty(), "no gap");

        System.out.println("01_hotel_booking: all checks passed");
    }
}
