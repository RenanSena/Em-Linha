package pt.emlinha.ingestion.internal;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.RestController;
import pt.emlinha.api.IngestApi;
import pt.emlinha.api.model.PositionBatch;
import pt.emlinha.ingestion.PositionReport;
import pt.emlinha.ingestion.PositionsReported;
import pt.emlinha.network.Source;
import pt.emlinha.shared.GeoPoint;

/** Receives pushed positions from an authenticated source. Rejected reports are counted, never an error. */
@RestController
class IngestController implements IngestApi {

    private final PositionValidator validator;
    private final IngestionMetrics metrics;
    private final ApplicationEventPublisher events;
    private final TransactionTemplate transactions;
    private final Clock clock;

    IngestController(PositionValidator validator, IngestionMetrics metrics, ApplicationEventPublisher events,
                     TransactionTemplate transactions, Clock clock) {
        this.validator = validator;
        this.metrics = metrics;
        this.events = events;
        this.transactions = transactions;
        this.clock = clock;
    }

    @Override
    public ResponseEntity<Void> ingestPositions(PositionBatch positionBatch) {
        Source source = authenticatedSource();
        Instant now = clock.instant();
        List<PositionReport> accepted = validator.filter(source.slug(), toReports(source, positionBatch), now);
        if (!accepted.isEmpty()) {
            PositionsReported event = new PositionsReported(source.id(), source.slug(), source.operatorSlug(),
                    source.trust(), now, accepted);
            transactions.executeWithoutResult(status -> events.publishEvent(event));
        }
        return ResponseEntity.accepted().build();
    }

    private List<PositionReport> toReports(Source source, PositionBatch batch) {
        List<PositionReport> reports = new ArrayList<>(batch.getPositions().size());
        for (var report : batch.getPositions()) {
            if (!PositionValidator.validCoordinates(report.getLat(), report.getLon())) {
                metrics.rejected(source.slug(), "invalid_coordinates", 1);
                continue;
            }
            reports.add(new PositionReport(report.getVehicleRef(), new GeoPoint(report.getLat(), report.getLon()),
                    report.getObservedAt().toInstant(), report.getRouteRef(), report.getTripRef(),
                    report.getServiceDate(), null, null, report.getBearing(), report.getSpeed()));
        }
        return reports;
    }

    private static Source authenticatedSource() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication != null && authentication.getPrincipal() instanceof SourcePrincipal principal) {
            return principal.source();
        }
        throw new IllegalStateException("Ingest request reached the controller unauthenticated");
    }
}
