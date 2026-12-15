package pt.emlinha.live.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;
import pt.emlinha.live.VehicleState;
import pt.emlinha.shared.Confidence;
import pt.emlinha.shared.GeoPoint;

class LiveRegistryTest {

    private static final Instant NOW = Instant.parse("2026-12-15T08:00:00Z");

    private final MutableClock clock = new MutableClock(NOW);
    private final LiveRegistry registry = new LiveRegistry(clock, (ApplicationEventPublisher) event -> { });

    @Test
    void observationOlderThanStaleLimitIsRejectedAndNotStored() {
        Instant tooOld = NOW.minus(LiveRegistry.STALE_AFTER).minusSeconds(1);

        Optional<TrackingResult> result = registry.update("op:bus", tooOld, previous -> resultAt(tooOld));

        assertThat(result).isEmpty();
        assertThat(registry.inBox(-9, 39, -8, 40)).isEmpty();
        assertThat(registry.isStale(tooOld)).isTrue();
    }

    @Test
    void observationExactlyAtTheStaleLimitIsAccepted() {
        Instant edge = NOW.minus(LiveRegistry.STALE_AFTER);

        assertThat(registry.update("op:bus", edge, previous -> resultAt(edge))).isPresent();
        assertThat(registry.isStale(edge)).isFalse();
    }

    @Test
    void observationNotNewerThanTheLastOneIsStillRejected() {
        registry.update("op:bus", NOW, previous -> resultAt(NOW));

        assertThat(registry.update("op:bus", NOW, previous -> resultAt(NOW))).isEmpty();
        assertThat(registry.inBox(-9, 39, -8, 40)).hasSize(1);
    }

    private static TrackingResult resultAt(Instant observedAt) {
        VehicleState state = new VehicleState("op:bus", "op", null, null, null, new GeoPoint(39.5, -8.5), null,
                observedAt, new Confidence(0.8), null, null, null, 1L);
        return new TrackingResult(new TrackedVehicle(null, null, null, observedAt, null, null), state, List.of());
    }
}
