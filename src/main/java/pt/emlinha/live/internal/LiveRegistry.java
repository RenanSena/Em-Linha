package pt.emlinha.live.internal;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import java.util.function.Predicate;
import org.jspecify.annotations.Nullable;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import pt.emlinha.live.VehicleRemoved;
import pt.emlinha.live.VehicleState;
import pt.emlinha.shared.GeoPoint;
import pt.emlinha.shared.PublicId;

/**
 * Current state of every live vehicle, keyed by public vehicle id ({@code operatorSlug:vehicleRef}).
 * Internal: other modules read through {@link pt.emlinha.live.LiveQueries}.
 */
@Component
class LiveRegistry {

    static final Duration STALE_AFTER = Duration.ofSeconds(120);

    private record Entry(TrackedVehicle tracked, VehicleState state) {
    }

    private final ConcurrentHashMap<String, Entry> vehicles = new ConcurrentHashMap<>();
    private final Clock clock;
    private final ApplicationEventPublisher events;

    LiveRegistry(Clock clock, ApplicationEventPublisher events) {
        this.clock = clock;
        this.events = events;
    }

    /**
     * Runs the tracker on the vehicle's previous state, serialized with any other update of the same vehicle.
     * Empty, and the vehicle unchanged, when {@code observedAt} is already {@linkplain #isStale stale} or is not
     * after the vehicle's last observation.
     */
    Optional<TrackingResult> update(String vehicleId, Instant observedAt,
                                    Function<@Nullable TrackedVehicle, TrackingResult> tracker) {
        if (isStale(observedAt)) {
            return Optional.empty();
        }
        TrackingResult[] result = new TrackingResult[1];
        vehicles.compute(vehicleId, (key, current) -> {
            if (current != null && !observedAt.isAfter(current.state().observedAt())) {
                return current;
            }
            TrackingResult tracked = tracker.apply(current == null ? null : current.tracked());
            result[0] = tracked;
            return new Entry(tracked.next(), tracked.state());
        });
        return Optional.ofNullable(result[0]);
    }

    /** An observation older than {@link #STALE_AFTER} would be swept at once: it must not flash on the map. */
    boolean isStale(Instant observedAt) {
        return observedAt.isBefore(clock.instant().minus(STALE_AFTER));
    }

    List<VehicleState> onLine(PublicId lineId) {
        return states(state -> lineId.equals(state.lineId()));
    }

    List<VehicleState> inBox(double minLon, double minLat, double maxLon, double maxLat) {
        return states(state -> {
            GeoPoint position = state.position();
            return position.lon() >= minLon && position.lon() <= maxLon
                    && position.lat() >= minLat && position.lat() <= maxLat;
        });
    }

    Optional<VehicleState> byTrip(PublicId tripId, LocalDate serviceDate) {
        return states(state -> tripId.equals(state.tripId()) && serviceDate.equals(state.serviceDate())).stream()
                .max(Comparator.comparing(VehicleState::observedAt));
    }

    /** Removes vehicles not observed for {@link #STALE_AFTER} and publishes {@link VehicleRemoved} for each. */
    @Scheduled(fixedDelay = 10_000)
    void sweep() {
        Instant cutoff = clock.instant().minus(STALE_AFTER);
        vehicles.forEach((vehicleId, entry) -> {
            // Conditional remove: a concurrent update replaced the entry, so the vehicle is not stale.
            if (entry.state().observedAt().isBefore(cutoff) && vehicles.remove(vehicleId, entry)) {
                VehicleState state = entry.state();
                events.publishEvent(new VehicleRemoved(state.vehicleId(), state.operatorSlug(), state.lineId(),
                        state.position()));
            }
        });
    }

    private List<VehicleState> states(Predicate<VehicleState> filter) {
        return vehicles.values().stream().map(Entry::state).filter(filter).toList();
    }
}
