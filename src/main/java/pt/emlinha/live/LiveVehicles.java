package pt.emlinha.live;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import pt.emlinha.shared.PublicId;

/**
 * Read access to the current state of every live vehicle, kept in memory. This is the module's only public read
 * API; its implementation stays internal. Results are immutable snapshots.
 */
public interface LiveVehicles {

    List<VehicleState> onLine(PublicId lineId);

    /** Vehicles whose position lies within the box, bounds inclusive. */
    List<VehicleState> inBox(double minLon, double minLat, double maxLon, double maxLat);

    /** The vehicle running the trip on that service date; the most recently observed one if several are. */
    Optional<VehicleState> byTrip(PublicId tripId, LocalDate serviceDate);
}
