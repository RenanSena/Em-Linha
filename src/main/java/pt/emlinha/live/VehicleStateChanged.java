package pt.emlinha.live;

/**
 * A vehicle's live state after one of its observations was tracked.
 * <p>
 * In-memory event: published with {@code ApplicationEventPublisher} and consumed with plain {@code @EventListener}.
 * It is never stored in the event publication registry and is lost on restart; do not consume it with
 * {@code @ApplicationModuleListener} or {@code @TransactionalEventListener}.
 */
public record VehicleStateChanged(VehicleState state) {
}
