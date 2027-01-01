package parking.api;

import java.util.List;

/**
 * The wire shapes. Flat, strings and numbers only, and nothing from the domain:
 * the contract can change without touching an entity, and an entity can change
 * without changing the contract (details of the contract: Architecture 2).
 */
public final class Dtos {
    private Dtos() {}

    public record ParkRequest(String plate, String vehicleType) {}

    public record ParkResponse(String ticketId, String spotId, String plate, String vehicleType, String enteredAt) {}

    public record ExitRequest(String ticketId) {}

    public record ExitResponse(String ticketId, String plate, String spotId, String enteredAt, String exitedAt, long feeCents) {}

    public record ErrorResponse(String code, String message, List<String> details) {}
}
