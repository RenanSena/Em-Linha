package pt.emlinha.live;

import java.time.Instant;
import java.time.LocalDate;
import org.jspecify.annotations.Nullable;
import pt.emlinha.shared.Confidence;
import pt.emlinha.shared.GeoPoint;
import pt.emlinha.shared.PublicId;

/** Public state of one vehicle. {@code vehicleId} is {@code operatorSlug:vehicleRef}. */
public record VehicleState(String vehicleId, String operatorSlug, @Nullable PublicId lineId,
                           @Nullable PublicId tripId, @Nullable LocalDate serviceDate, GeoPoint position,
                           @Nullable Double bearing, Instant observedAt, Confidence confidence,
                           @Nullable Double progressMeters, @Nullable Integer delaySeconds,
                           @Nullable String nextStopGtfsId, long sourceId) {
}
