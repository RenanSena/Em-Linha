package pt.emlinha.live;

import org.jspecify.annotations.Nullable;
import pt.emlinha.shared.GeoPoint;
import pt.emlinha.shared.PublicId;

/**
 * A vehicle left the live registry after not being observed for 120 s.
 * <p>
 * In-memory event: published with {@code ApplicationEventPublisher} and consumed with plain {@code @EventListener}.
 * It is never stored in the event publication registry and is lost on restart; do not consume it with
 * {@code @ApplicationModuleListener} or {@code @TransactionalEventListener}.
 */
public record VehicleRemoved(String vehicleId, String operatorSlug, @Nullable PublicId lineId,
                             GeoPoint lastPosition) {
}
