package pt.emlinha.live.internal;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.List;
import pt.emlinha.network.Schedules;
import pt.emlinha.network.TripPlan.TripStop;

/** Finds the stops crossed between two observations and when each was passed. */
final class PassageDetector {

    record Passage(TripStop stop, Instant passedAt, int delaySeconds) {
    }

    private PassageDetector() {
    }

    static List<Passage> detect(String operatorSlug, LocalDate serviceDate, List<TripStop> stops,
                                double previousProgress, Instant previousObservedAt,
                                double progress, Instant observedAt, Schedules schedules) {
        Duration elapsed = Duration.between(previousObservedAt, observedAt);
        double travelled = progress - previousProgress;
        return stops.stream()
                .filter(stop -> stop.alongMeters() > previousProgress && stop.alongMeters() <= progress)
                .map(stop -> {
                    double fraction = (stop.alongMeters() - previousProgress) / travelled;
                    Instant passedAt = previousObservedAt
                            .plusMillis(Math.round(fraction * elapsed.toMillis()))
                            .truncatedTo(ChronoUnit.SECONDS);
                    Instant scheduled = schedules.toInstant(operatorSlug, serviceDate, stop.arrivalSeconds());
                    int delay = (int) Duration.between(scheduled, passedAt).toSeconds();
                    return new Passage(stop, passedAt, delay);
                })
                .toList();
    }
}
