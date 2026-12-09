package parking.domain;

import java.time.Duration;
import java.util.Map;

/** Value object holding the pricing rule: part hours are rounded up, minimum one hour. */
public record Tariff(Map<VehicleType, Money> hourlyRate) {
    public Tariff {
        hourlyRate = Map.copyOf(hourlyRate);
        for (VehicleType type : VehicleType.values()) {
            if (!hourlyRate.containsKey(type)) throw DomainException.invalidValue("no hourly rate for " + type);
        }
    }

    public Money feeFor(VehicleType type, Duration parked) {
        long hours = Math.max(1, (parked.getSeconds() + 3599) / 3600);
        return hourlyRate.get(type).times(hours);
    }
}
