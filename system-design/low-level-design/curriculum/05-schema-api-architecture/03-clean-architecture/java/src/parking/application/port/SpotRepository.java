package parking.application.port;

import java.util.Optional;
import parking.domain.Spot;
import parking.domain.SpotId;
import parking.domain.VehicleType;

/**
 * Owned by the application layer: it says what the use cases need, in business words.
 * Implementations live outside and return fresh copies, never an instance they still hold.
 */
public interface SpotRepository {
    Optional<Spot> findFirstFreeFor(VehicleType type);

    Optional<Spot> findById(SpotId id);

    void save(Spot spot);

    int count();
}
