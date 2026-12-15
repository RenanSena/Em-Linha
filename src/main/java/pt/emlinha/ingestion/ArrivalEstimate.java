package pt.emlinha.ingestion;

import java.time.Instant;
import java.time.LocalDate;
import org.jspecify.annotations.Nullable;

/** A source-provided arrival estimate. A skipped stop is never reached by the trip. */
public record ArrivalEstimate(String tripRef, @Nullable LocalDate serviceDate, @Nullable Integer stopSequence,
                              @Nullable String stopRef, @Nullable Instant arrival,
                              @Nullable Integer delaySeconds, boolean skipped) {
}
