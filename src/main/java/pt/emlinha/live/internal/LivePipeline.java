package pt.emlinha.live.internal;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.OptionalLong;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import pt.emlinha.ingestion.PositionReport;
import pt.emlinha.ingestion.PositionsReported;
import pt.emlinha.live.StopPassageDetected;
import pt.emlinha.live.VehicleStateChanged;
import pt.emlinha.network.Schedules;

/**
 * Turns each batch of positions into live state, in-memory events and history. Live state comes first: it is
 * updated and published before anything is written, and a write failure is counted and logged, never thrown, so
 * the publication completes and is not replayed on restart.
 */
@Component
class LivePipeline {

    private static final Logger log = LoggerFactory.getLogger(LivePipeline.class);

    private record Tracked(PositionReport report, TrackingResult result) {
    }

    private final LiveRegistry registry;
    private final Schedules schedules;
    private final ApplicationEventPublisher events;
    private final VehicleResolver vehicles;
    private final PositionLogWriter positionLog;
    private final StopPassageRepository passages;
    private final TransactionTemplate ownTransaction;
    private final MeterRegistry meters;

    LivePipeline(LiveRegistry registry, Schedules schedules, ApplicationEventPublisher events,
                 VehicleResolver vehicles, PositionLogWriter positionLog, StopPassageRepository passages,
                 PlatformTransactionManager transactionManager, MeterRegistry meters) {
        this.registry = registry;
        this.schedules = schedules;
        this.events = events;
        this.vehicles = vehicles;
        this.positionLog = positionLog;
        this.passages = passages;
        // Writes run apart from the listener's transaction, so a failed statement cannot abort it.
        this.ownTransaction = new TransactionTemplate(transactionManager);
        this.ownTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.meters = meters;
    }

    @ApplicationModuleListener
    void on(PositionsReported batch) {
        if (batch.operatorSlug() == null) {
            dropped("no_operator", batch.positions().size());
            return;
        }
        List<Tracked> tracked = track(batch);
        publish(tracked);
        persist(batch, tracked);
    }

    private List<Tracked> track(PositionsReported batch) {
        List<Tracked> tracked = new ArrayList<>();
        List<PositionReport> chronological = batch.positions().stream()
                .sorted(Comparator.comparing(PositionReport::observedAt)).toList();
        for (PositionReport report : chronological) {
            String vehicleId = batch.operatorSlug() + ":" + report.vehicleRef();
            try {
                registry.update(vehicleId, report.observedAt(), previous -> VehicleTracker.track(previous, report,
                                batch.operatorSlug(), batch.confidence(), batch.sourceId(), schedules))
                        .ifPresentOrElse(result -> tracked.add(new Tracked(report, result)),
                                () -> dropped("out_of_order", 1));
            } catch (RuntimeException e) {
                dropped("tracking_error", 1);
                log.warn("Could not track vehicle {} from source {}: {}", vehicleId, batch.sourceSlug(), e.toString());
            }
        }
        return tracked;
    }

    private void publish(List<Tracked> tracked) {
        for (Tracked each : tracked) {
            events.publishEvent(new VehicleStateChanged(each.result().state()));
            each.result().passages().forEach(events::publishEvent);
        }
    }

    private void persist(PositionsReported batch, List<Tracked> tracked) {
        if (tracked.isEmpty()) {
            return;
        }
        try {
            List<PositionLogWriter.Row> positions = new ArrayList<>();
            List<StopPassageRepository.Row> passageRows = new ArrayList<>();
            for (Tracked each : tracked) {
                OptionalLong vehicleId = vehicles.resolve(batch.sourceId(), batch.operatorSlug(),
                        each.report().vehicleRef());
                if (vehicleId.isEmpty()) {
                    continue;
                }
                positions.add(new PositionLogWriter.Row(vehicleId.getAsLong(), each.result().state()));
                for (StopPassageDetected passage : each.result().passages()) {
                    passageRows.add(new StopPassageRepository.Row(vehicleId.getAsLong(), passage));
                }
            }
            ownTransaction.executeWithoutResult(status -> {
                positionLog.write(positions);
                passages.save(passageRows);
            });
        } catch (RuntimeException e) {
            Counter.builder("emlinha.live.persist_failures").register(meters).increment();
            log.warn("Could not persist {} positions from source {}: {}", tracked.size(), batch.sourceSlug(),
                    e.getClass().getSimpleName());
        }
    }

    private void dropped(String reason, int count) {
        Counter.builder("emlinha.live.dropped").tag("reason", reason).register(meters).increment(count);
    }
}
