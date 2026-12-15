package pt.emlinha.live;

import java.time.Instant;
import java.time.LocalDate;
import org.jspecify.annotations.Nullable;
import pt.emlinha.shared.PublicId;

public record StopPassageDetected(String vehicleId, String operatorSlug, PublicId lineId, PublicId tripId,
                                  LocalDate serviceDate, String stopGtfsId, int stopSequence, Instant passedAt,
                                  @Nullable Integer delaySeconds, long sourceId) {
}
