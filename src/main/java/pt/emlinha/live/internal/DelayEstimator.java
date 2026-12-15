package pt.emlinha.live.internal;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import org.jspecify.annotations.Nullable;
import pt.emlinha.network.Schedules;
import pt.emlinha.network.TripPlan.TripStop;

/** Compares the observation time with the time the timetable has the vehicle at its progress. */
final class DelayEstimator {

    private DelayEstimator() {
    }

    static int delaySeconds(String operatorSlug, LocalDate serviceDate, List<TripStop> stops, double progress,
                            Instant observedAt, Schedules schedules) {
        double scheduledSeconds = scheduledSecondsAt(stops, progress);
        Instant serviceMidnight = schedules.toInstant(operatorSlug, serviceDate, 0);
        double scheduledMillis = serviceMidnight.toEpochMilli() + scheduledSeconds * 1000;
        int delay = (int) Math.round((observedAt.toEpochMilli() - scheduledMillis) / 1000);
        // A bus waiting at the terminal ahead of its first departure is not "early": a negative delay would shift
        // every downstream arrival into the past and drop it from the board.
        return progress <= stops.get(0).alongMeters() ? Math.max(0, delay) : delay;
    }

    /**
     * Clamped to the first departure before the first stop and to the last arrival beyond the last stop;
     * in between, linear from the previous stop's departure to the next stop's arrival.
     */
    static double scheduledSecondsAt(List<TripStop> stops, double progress) {
        TripStop first = stops.get(0);
        if (progress <= first.alongMeters()) {
            return first.departureSeconds();
        }
        TripStop last = stops.get(stops.size() - 1);
        if (progress >= last.alongMeters()) {
            return last.arrivalSeconds();
        }
        TripStop previous = lastStopAtOrBefore(stops, progress);
        TripStop next = firstStopAfter(stops, progress);
        double fraction = (progress - previous.alongMeters()) / (next.alongMeters() - previous.alongMeters());
        return previous.departureSeconds() + fraction * (next.arrivalSeconds() - previous.departureSeconds());
    }

    static @Nullable TripStop nextStop(List<TripStop> stops, double progress) {
        return stops.stream().filter(s -> s.alongMeters() > progress).findFirst().orElse(null);
    }

    private static TripStop lastStopAtOrBefore(List<TripStop> stops, double progress) {
        return stops.stream().filter(s -> s.alongMeters() <= progress).reduce((a, b) -> b).orElseThrow();
    }

    private static TripStop firstStopAfter(List<TripStop> stops, double progress) {
        return nextStop(stops, progress);
    }
}
