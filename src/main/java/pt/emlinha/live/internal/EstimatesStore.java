package pt.emlinha.live.internal;

import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionalEventListener;
import pt.emlinha.ingestion.ArrivalEstimatesReported;

/**
 * Latest trip-update report of each operator, in memory. Consumed with a plain synchronous
 * {@code @TransactionalEventListener}: nothing is persisted and the event registry does not track it (see
 * {@code registry-trigger-annotation}), so nothing is replayed on restart (a stale report would be ignored anyway).
 */
@Component
class EstimatesStore {

    private final ConcurrentHashMap<String, ArrivalEstimatesReported> latest = new ConcurrentHashMap<>();

    @TransactionalEventListener(fallbackExecution = true)
    void on(ArrivalEstimatesReported report) {
        latest.merge(report.operatorSlug(), report,
                (current, incoming) -> incoming.feedTime().isBefore(current.feedTime()) ? current : incoming);
    }

    /** The operator's latest report; the caller checks its freshness. */
    Optional<ArrivalEstimatesReported> latest(String operatorSlug) {
        return Optional.ofNullable(latest.get(operatorSlug));
    }

    /** Forgets every report; for tests sharing one application context. */
    void clear() {
        latest.clear();
    }
}
