package pt.emlinha.live;

import java.time.Instant;
import java.time.LocalDate;
import org.jspecify.annotations.Nullable;
import pt.emlinha.shared.PublicId;

/**
 * A vehicle passed a stop of its trip; {@code passedAt} is interpolated between two observations.
 * <p>
 * In-memory event: published with {@code ApplicationEventPublisher} and consumed with plain {@code @EventListener}.
 * It is never stored in the event publication registry and is lost on restart; do not consume it with
 * {@code @ApplicationModuleListener} or {@code @TransactionalEventListener}.
 */
public record StopPassageDetected(String vehicleId, String operatorSlug, PublicId lineId, PublicId tripId,
                                  LocalDate serviceDate, String stopGtfsId, int stopSequence, Instant passedAt,
                                  @Nullable Integer delaySeconds, long sourceId) {
}
