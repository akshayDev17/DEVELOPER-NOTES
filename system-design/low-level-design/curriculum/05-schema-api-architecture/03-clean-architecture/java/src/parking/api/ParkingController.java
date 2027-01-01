package parking.api;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.function.Supplier;
import parking.application.ExitVehicle;
import parking.application.ParkVehicle;
import parking.application.UseCaseException;
import parking.domain.DomainException;
import parking.domain.LicensePlate;
import parking.domain.TicketId;
import parking.domain.VehicleType;

/**
 * Parse, validate the SHAPE, map to domain values, call one use case, map the result,
 * translate failures into statuses. No business rule is decided here.
 */
public final class ParkingController {
    private final ParkVehicle parkVehicle;
    private final ExitVehicle exitVehicle;
    private final Consumer<RuntimeException> logUnexpected;

    public ParkingController(ParkVehicle parkVehicle, ExitVehicle exitVehicle, Consumer<RuntimeException> logUnexpected) {
        this.parkVehicle = parkVehicle;
        this.exitVehicle = exitVehicle;
        this.logUnexpected = logUnexpected;
    }

    public ApiResponse<?> park(Dtos.ParkRequest request) {
        List<String> problems = new ArrayList<>();
        Optional<VehicleType> type = Optional.empty();
        if (request == null) {
            problems.add("body is required");
        } else {
            if (isBlank(request.plate())) problems.add("plate is required");
            if (isBlank(request.vehicleType())) {
                problems.add("vehicleType is required");
            } else {
                type = Mapping.vehicleType(request.vehicleType());
                if (type.isEmpty()) problems.add("vehicleType must be one of " + Arrays.toString(VehicleType.values()));
            }
        }
        if (!problems.isEmpty()) return badRequest(problems);

        VehicleType vehicleType = type.orElseThrow();
        return guarded(() -> new ApiResponse<>(201, Mapping.parkResponse(
                parkVehicle.execute(new LicensePlate(request.plate()), vehicleType))));
    }

    public ApiResponse<?> exit(Dtos.ExitRequest request) {
        if (request == null || isBlank(request.ticketId())) return badRequest(List.of("ticketId is required"));
        return guarded(() -> new ApiResponse<>(200, Mapping.exitResponse(
                exitVehicle.execute(new TicketId(request.ticketId().strip())))));
    }

    private ApiResponse<?> guarded(Supplier<ApiResponse<?>> call) {
        try {
            return call.get();
        } catch (DomainException e) {
            return switch (e.kind()) {
                case INVALID_VALUE -> error(400, "invalid_value", e.getMessage());
                case RULE_VIOLATION -> error(409, "rule_violation", e.getMessage());
            };
        } catch (UseCaseException e) {
            return switch (e.reason()) {
                case LOT_FULL -> error(409, "lot_full", e.getMessage());
                case ALREADY_PARKED -> error(409, "already_parked", e.getMessage());
                case TICKET_NOT_FOUND -> error(404, "ticket_not_found", e.getMessage());
            };
        } catch (RuntimeException e) {
            logUnexpected.accept(e);                         // the cause goes to the log, never to the client
            return error(500, "internal_error", "unexpected error");
        }
    }

    private static boolean isBlank(String s) { return s == null || s.isBlank(); }

    private static ApiResponse<Dtos.ErrorResponse> badRequest(List<String> problems) {
        return new ApiResponse<>(400, new Dtos.ErrorResponse("invalid_request", "request is not valid", problems));
    }

    private static ApiResponse<Dtos.ErrorResponse> error(int status, String code, String message) {
        return new ApiResponse<>(status, new Dtos.ErrorResponse(code, message, List.of()));
    }
}
