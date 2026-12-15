package pt.emlinha.ingestion.internal;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.stereotype.Component;
import pt.emlinha.ingestion.PositionReport;

/** Applies the freshness window and per-vehicle monotonicity (per source), counting each rejection. */
@Component
class PositionValidator {

    static final Duration MAX_AGE = Duration.ofSeconds(120);
    static final Duration MAX_FUTURE = Duration.ofSeconds(30);

    private record VehicleKey(String sourceSlug, String vehicleRef) {
    }

    private final IngestionMetrics metrics;
    private final ConcurrentHashMap<VehicleKey, Instant> lastAccepted = new ConcurrentHashMap<>();

    PositionValidator(IngestionMetrics metrics) {
        this.metrics = metrics;
    }

    /** Out of range, NaN and exactly (0,0) are invalid. Checked before building a GeoPoint, which throws. */
    static boolean validCoordinates(double lat, double lon) {
        return Math.abs(lat) <= 90 && Math.abs(lon) <= 180 && !(lat == 0 && lon == 0);
    }

    /** Whether an observation time lies within the freshness window accepted for positions. */
    static boolean withinFreshnessWindow(Instant observedAt, Instant now) {
        return !observedAt.isBefore(now.minus(MAX_AGE)) && !observedAt.isAfter(now.plus(MAX_FUTURE));
    }

    List<PositionReport> filter(String sourceSlug, List<PositionReport> reports, Instant now) {
        List<PositionReport> accepted = new ArrayList<>(reports.size());
        for (PositionReport report : reports) {
            String reason = rejectionReason(sourceSlug, report, now);
            if (reason == null) {
                accepted.add(report);
            } else {
                metrics.rejected(sourceSlug, reason, 1);
            }
        }
        metrics.accepted(sourceSlug, accepted.size());
        return accepted;
    }

    private String rejectionReason(String sourceSlug, PositionReport report, Instant now) {
        if (!validCoordinates(report.position().lat(), report.position().lon())) {
            return "invalid_coordinates";
        }
        if (report.observedAt().isBefore(now.minus(MAX_AGE))) {
            return "stale";
        }
        if (report.observedAt().isAfter(now.plus(MAX_FUTURE))) {
            return "future";
        }
        boolean[] regressing = {false};
        lastAccepted.compute(new VehicleKey(sourceSlug, report.vehicleRef()), (key, last) -> {
            if (last != null && !report.observedAt().isAfter(last)) {
                regressing[0] = true;
                return last;
            }
            return report.observedAt();
        });
        return regressing[0] ? "regressing" : null;
    }
}
