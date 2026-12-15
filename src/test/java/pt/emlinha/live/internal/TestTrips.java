package pt.emlinha.live.internal;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import pt.emlinha.network.Journey;
import pt.emlinha.network.ScheduledCall;
import pt.emlinha.network.Schedules;
import pt.emlinha.network.TripPlan;
import pt.emlinha.network.TripPlan.TripStop;
import pt.emlinha.shared.GeoPoint;
import pt.emlinha.shared.Polyline;
import pt.emlinha.shared.PublicId;

/** Synthetic trip: straight 2500 m shape, stops at 0/1000/2000 m departing 08:00/08:05/08:10 UTC. */
final class TestTrips {

    static final String OPERATOR = "cm";
    static final LocalDate DATE = LocalDate.of(2026, 12, 15);
    static final Polyline SHAPE = new Polyline(List.of(new GeoPoint(39.0, -9.0), new GeoPoint(39.0, -8.97)));
    static final TripPlan PLAN = new TripPlan(new PublicId(OPERATOR, "t1"), new PublicId(OPERATOR, "l1"), "Centro",
            SHAPE, List.of(stop("s1", 1, 8 * 3600, 0), stop("s2", 2, 8 * 3600 + 300, 1000),
            stop("s3", 3, 8 * 3600 + 600, 2000)));
    static final Schedules SCHEDULES = new FakeSchedules(DATE);

    private TestTrips() {
    }

    static TripStop stop(String id, int sequence, int seconds, double along) {
        return new TripStop(id, sequence, seconds, seconds, along);
    }

    static GeoPoint at(double alongMeters) {
        return SHAPE.pointAt(alongMeters);
    }

    static Instant time(String hhmmss) {
        return Instant.parse("2026-12-15T" + hhmmss + "Z");
    }

    private record FakeSchedules(@Nullable LocalDate resolvedDate) implements Schedules {

        @Override
        public Optional<TripPlan> trip(String operatorSlug, String tripGtfsId) {
            return "t1".equals(tripGtfsId) ? Optional.of(PLAN) : Optional.empty();
        }

        @Override
        public Optional<LocalDate> resolveServiceDate(String operatorSlug, String tripGtfsId, Instant observedAt) {
            return Optional.ofNullable(resolvedDate);
        }

        @Override
        public Instant toInstant(String operatorSlug, LocalDate serviceDate, int seconds) {
            return serviceDate.atStartOfDay().toInstant(java.time.ZoneOffset.UTC).plusSeconds(seconds);
        }

        @Override
        public List<ScheduledCall> callsAt(PublicId stopId, Instant from, Instant to) {
            return List.of();
        }

        @Override
        public List<Journey> journeys(PublicId from, @Nullable PublicId to, Instant now) {
            return List.of();
        }
    }

    static Schedules schedulesWithoutServiceDate() {
        return new FakeSchedules(null);
    }
}
