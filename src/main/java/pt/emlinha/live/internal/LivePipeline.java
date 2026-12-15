package pt.emlinha.live.internal;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.OptionalLong;
import java.util.concurrent.Semaphore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.transaction.support.TransactionTemplate;
import pt.emlinha.ingestion.PositionReport;
import pt.emlinha.ingestion.PositionsReported;
import pt.emlinha.live.StopPassageDetected;
import pt.emlinha.live.VehicleStateChanged;
import pt.emlinha.network.Schedules;

/**
 * Turns each batch of positions into live state, in-memory events and history. Live state comes first: it is
 * updated and published before anything is written, and a write failure is counted and logged, never thrown.
 * <p>
 * Deliberately not an {@code @ApplicationModuleListener}: that runs the whole listener in a transaction, holding a
 * connection while tracking and while every write asks for another. As a plain {@code @TransactionalEventListener}
 * it is not tracked by the event registry ({@code registry-trigger-annotation} is {@code @ApplicationModuleListener}):
 * a lost batch is not replayed, since the next poll or push carries fresher positions. Here each step takes a
 * connection only for its own statement or transaction.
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
    private final TransactionTemplate transaction;
    private final MeterRegistry meters;
    /**
     * Bounds concurrent batches below the connection pool size. It lives here, not on the task executor: an
     * executor limit blocks the submitting thread, which is the publisher's after-commit callback still holding its
     * connection, so blocked publishers could take the whole pool. Waiting here happens on the async virtual thread
     * before any database access, and the publisher returns at once.
     */
    static final int MAX_CONCURRENT_BATCHES = 8;
    private final Semaphore batchPermits = new Semaphore(MAX_CONCURRENT_BATCHES);

    LivePipeline(LiveRegistry registry, Schedules schedules, ApplicationEventPublisher events,
                 VehicleResolver vehicles, PositionLogWriter positionLog, StopPassageRepository passages,
                 PlatformTransactionManager transactionManager, MeterRegistry meters) {
        this.registry = registry;
        this.schedules = schedules;
        this.events = events;
        this.vehicles = vehicles;
        this.positionLog = positionLog;
        this.passages = passages;
        this.transaction = new TransactionTemplate(transactionManager);
        this.meters = meters;
    }

    @Async
    @TransactionalEventListener
    void on(PositionsReported batch) {
        if (batch.positions().isEmpty()) {
            return; // liveness signal only: nothing to track, and no permit or database work needed
        }
        if (batch.operatorSlug() == null) {
            dropped("no_operator", batch.positions().size());
            return;
        }
        try {
            batchPermits.acquire();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            // Thrown, not swallowed: surfaces through the async exception handler. The batch is not replayed.
            throw new IllegalStateException("Interrupted while waiting to process positions", e);
        }
        try {
            List<Tracked> tracked = track(batch);
            publish(tracked);
            persist(batch, tracked);
        } finally {
            batchPermits.release();
        }
    }

    /** Test hook: the permits bounding concurrent batches. */
    Semaphore batchPermits() {
        return batchPermits;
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
                                () -> dropped(registry.isStale(report.observedAt()) ? "stale" : "out_of_order", 1));
            } catch (RuntimeException e) {
                dropped("tracking_error", 1);
                log.warn("Could not track vehicle {} from source {}: {}", vehicleId, batch.sourceSlug(), e.toString());
            }
        }
        return tracked;
    }

    private void publish(List<Tracked> tracked) {
        for (Tracked each : tracked) {
            publishSafely(new VehicleStateChanged(each.result().state()));
            each.result().passages().forEach(this::publishSafely);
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
            transaction.executeWithoutResult(status -> {
                positionLog.write(positions);
                passages.save(passageRows);
            });
        } catch (RuntimeException e) {
            Counter.builder("emlinha.live.persist_failures").register(meters).increment();
            log.warn("Could not persist {} positions from source {}: {}", tracked.size(), batch.sourceSlug(),
                    e.getClass().getSimpleName());
        }
    }

    /** A failing in-memory consumer must not abort the batch or its persistence. */
    private void publishSafely(Object event) {
        try {
            events.publishEvent(event);
        } catch (RuntimeException e) {
            Counter.builder("emlinha.live.listener_failures").register(meters).increment();
            log.warn("Listener of {} failed: {}", event.getClass().getSimpleName(), e.toString());
        }
    }

    private void dropped(String reason, int count) {
        Counter.builder("emlinha.live.dropped").tag("reason", reason).register(meters).increment(count);
    }
}
