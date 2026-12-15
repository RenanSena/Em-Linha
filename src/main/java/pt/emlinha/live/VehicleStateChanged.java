package pt.emlinha.live;

/**
 * A vehicle's live state after one of its observations was tracked.
 * <p>
 * In-memory event: published with {@code ApplicationEventPublisher} and consumed with plain {@code @EventListener}.
 * It is never stored in the event publication registry and is lost on restart; do not consume it with
 * {@code @ApplicationModuleListener} or {@code @TransactionalEventListener}.
 * <p>
 * Batches are processed concurrently, so events of one vehicle may reach consumers out of order: keep a vehicle's
 * state only if its {@code observedAt} is newer than the one already held.
 */
public record VehicleStateChanged(VehicleState state) {
}
