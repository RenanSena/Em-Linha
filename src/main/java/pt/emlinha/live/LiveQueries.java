package pt.emlinha.live;

import java.time.Instant;
import java.util.List;
import pt.emlinha.shared.PublicId;

/** The live module's public read API: current vehicles and stop arrivals. Results are immutable snapshots. */
public interface LiveQueries {

    List<VehicleState> vehiclesOnLine(PublicId lineId);

    /** Vehicles whose position lies within the box, bounds inclusive. */
    List<VehicleState> vehiclesInBox(double minLon, double minLat, double maxLon, double maxLat);

    /**
     * Upcoming arrivals (at most 20, soonest first) and the latest passage of each line at the stop.
     * {@code now} must come from the application Clock: data freshness is judged against it.
     */
    StopArrivals arrivals(PublicId stopId, Instant now);
}
