package pt.emlinha.network;

import java.util.List;
import pt.emlinha.shared.Polyline;
import pt.emlinha.shared.PublicId;

/** Scheduled pattern of one trip. Times are seconds since the service day's "noon minus 12 h". */
public record TripPlan(PublicId tripId, PublicId lineId, String headsign, Polyline shape, List<TripStop> stops) {

    public TripPlan {
        stops = List.copyOf(stops);
    }

    /** {@code alongMeters} is the stop's distance along {@code shape}. */
    public record TripStop(String stopGtfsId, int sequence, int arrivalSeconds, int departureSeconds,
                           double alongMeters) {
    }
}
