package parking.domain;

public record TicketId(String value) {
    public TicketId {
        if (value == null || value.isBlank()) throw DomainException.invalidValue("ticket id is required");
    }
}
