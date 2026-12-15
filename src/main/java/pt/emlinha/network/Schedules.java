package pt.emlinha.network;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import pt.emlinha.shared.PublicId;

/**
 * Scheduled service of each operator's active network version. Unknown operators, stops or trips yield empty
 * results, never exceptions.
 */
public interface Schedules {

    Optional<TripPlan> trip(String operatorSlug, String tripGtfsId);

    /**
     * The service date (yesterday, today or tomorrow in the feed's time zone) on which the trip runs and whose
     * window [first departure - 30 min, last arrival + 30 min] contains {@code observedAt}. When several do,
     * the one whose window midpoint is closest to {@code observedAt}.
     */
    Optional<LocalDate> resolveServiceDate(String operatorSlug, String tripGtfsId, Instant observedAt);

    /** "Noon minus 12 h" of {@code serviceDate} in the feed's time zone, plus the given seconds. */
    Instant toInstant(String operatorSlug, LocalDate serviceDate, int secondsSinceServiceMidnight);

    /**
     * Boardable calls at the stop whose scheduled departure is in [from, to), ordered by departure. Calls where
     * pickup is not allowed (drop-off-only stops) and each trip's last stop are excluded.
     */
    List<ScheduledCall> callsAt(PublicId stopId, Instant from, Instant to);

    /** Up to 40 direct rides leaving {@code from} within 24 h of {@code now}; any destination when {@code to} is null. */
    List<Journey> journeys(PublicId from, @Nullable PublicId to, Instant now);
}
