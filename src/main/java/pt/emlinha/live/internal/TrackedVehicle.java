package pt.emlinha.live.internal;

import java.time.Instant;
import java.time.LocalDate;
import org.jspecify.annotations.Nullable;
import pt.emlinha.shared.PublicId;

/**
 * Tracker state carried between observations of one vehicle. {@code progressObservedAt} is the instant at which
 * {@code progressMeters} was last updated from an on-route observation.
 */
public record TrackedVehicle(@Nullable PublicId tripId, @Nullable LocalDate serviceDate,
                             @Nullable Double progressMeters, Instant progressObservedAt,
                             @Nullable Integer delaySeconds, @Nullable String nextStopGtfsId) {

    boolean isOnTrip(PublicId otherTripId, LocalDate otherServiceDate) {
        return otherTripId.equals(tripId) && otherServiceDate.equals(serviceDate);
    }
}
