package parking.domain;

/**
 * A broken invariant or business rule. The kind lets outer layers choose a reaction
 * (for example an HTTP status) without parsing the message.
 */
public final class DomainException extends RuntimeException {
    private static final long serialVersionUID = 1L;

    public enum Kind {
        /** A value could not even be built: blank id, malformed plate, negative money. */
        INVALID_VALUE,
        /** The values are fine but the operation is not allowed in the current state. */
        RULE_VIOLATION
    }

    private final Kind kind;

    private DomainException(Kind kind, String message) {
        super(message);
        this.kind = kind;
    }

    public static DomainException invalidValue(String message) { return new DomainException(Kind.INVALID_VALUE, message); }

    public static DomainException ruleViolation(String message) { return new DomainException(Kind.RULE_VIOLATION, message); }

    public Kind kind() { return kind; }
}
