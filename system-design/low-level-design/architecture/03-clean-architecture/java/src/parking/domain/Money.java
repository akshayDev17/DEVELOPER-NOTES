package parking.domain;

import java.util.Locale;

/** Value object: whole cents of one currency; never negative. */
public record Money(long cents) {
    public Money {
        if (cents < 0) throw DomainException.invalidValue("money cannot be negative: " + cents);
    }

    public Money times(long factor) { return new Money(Math.multiplyExact(cents, factor)); }

    @Override
    public String toString() { return String.format(Locale.ROOT, "%d.%02d", cents / 100, cents % 100); }
}
