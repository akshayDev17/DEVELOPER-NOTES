package parking.domain;

public record SpotId(String value) {
    public SpotId {
        if (value == null || value.isBlank()) throw DomainException.invalidValue("spot id is required");
    }
}
