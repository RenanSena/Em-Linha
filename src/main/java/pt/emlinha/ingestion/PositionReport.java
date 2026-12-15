package pt.emlinha.ingestion;

import java.time.Instant;
import java.time.LocalDate;
import org.jspecify.annotations.Nullable;
import pt.emlinha.shared.GeoPoint;

/** One validated vehicle observation, independent of the source it came from. */
public record PositionReport(String vehicleRef, GeoPoint position, Instant observedAt,
                             @Nullable String routeRef, @Nullable String tripRef,
                             @Nullable LocalDate serviceDate, @Nullable Integer stopSequence,
                             @Nullable String stopRef, @Nullable Double bearing, @Nullable Double speed) {
}
