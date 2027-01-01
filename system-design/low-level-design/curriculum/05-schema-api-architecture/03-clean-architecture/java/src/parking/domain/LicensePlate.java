package parking.domain;

import java.util.Locale;
import java.util.regex.Pattern;

/** Value object: equal when the text is equal; impossible to build malformed. */
public record LicensePlate(String value) {
    private static final Pattern FORMAT = Pattern.compile("[A-Z0-9]{4,10}");

    public LicensePlate {
        if (value == null) throw DomainException.invalidValue("plate is required");
        value = value.strip().toUpperCase(Locale.ROOT);
        if (!FORMAT.matcher(value).matches()) {
            throw DomainException.invalidValue("plate must be 4-10 letters or digits: '" + value + "'");
        }
    }
}
