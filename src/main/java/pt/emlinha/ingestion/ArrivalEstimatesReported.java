package pt.emlinha.ingestion;

import java.time.Instant;
import java.util.List;
import java.util.Set;

/** Trip updates of one feed snapshot: cancelled trips and per-stop estimates. */
public record ArrivalEstimatesReported(long sourceId, String operatorSlug, Instant feedTime,
                                       Set<String> cancelledTrips, List<ArrivalEstimate> estimates) {

    public ArrivalEstimatesReported {
        cancelledTrips = Set.copyOf(cancelledTrips);
        estimates = List.copyOf(estimates);
    }
}
