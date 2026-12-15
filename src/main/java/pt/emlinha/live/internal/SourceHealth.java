package pt.emlinha.live.internal;

import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.health.contributor.Health;
import org.springframework.boot.health.contributor.HealthIndicator;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionalEventListener;
import pt.emlinha.ingestion.PositionsReported;
import pt.emlinha.network.Source;
import pt.emlinha.network.SourceRegistry;
import pt.emlinha.network.SourceType;

/**
 * Reports real-time sources that silently stopped, which would leave passengers with timetable-only data.
 * The last reception of each source is kept in memory, fed by a synchronous after-commit listener (an empty batch
 * counts: a feed with no vehicles in service is alive). The health indicator is {@code sources}; it is kept out of
 * the liveness and readiness groups so a silent upstream never gets the application restarted.
 * External uptime monitors should target {@code /actuator/health/liveness} or the {@code readiness} group, not the
 * aggregate.
 * <p>
 * A source never seen is measured from application start, so it is silent only once the grace period has passed.
 * Sources are read from the registry on every evaluation, so enabling or disabling one needs no restart. Gauges
 * are registered once per slug, only for monitored enabled sources, and never removed: a source disabled later keeps a stale gauge.
 */
@Component("sources")
class SourceHealth implements HealthIndicator {

    private static final Logger log = LoggerFactory.getLogger(SourceHealth.class);
    private static final Duration SILENCE_LIMIT = Duration.ofSeconds(300);
    /** Driver and passenger apps report only while someone is on the road, so silence is normal for them. */
    private static final List<SourceType> MONITORED_TYPES = List.of(SourceType.GTFS_RT, SourceType.FLEET_GPS);

    private final SourceRegistry sources;
    private final MeterRegistry meters;
    private final Clock clock;
    private final Instant startedAt;
    private final ConcurrentHashMap<String, Instant> lastReceived = new ConcurrentHashMap<>();
    private final Set<String> silent = ConcurrentHashMap.newKeySet();
    private final Set<String> gauged = ConcurrentHashMap.newKeySet();

    SourceHealth(SourceRegistry sources, MeterRegistry meters, Clock clock) {
        this.sources = sources;
        this.meters = meters;
        this.clock = clock;
        this.startedAt = clock.instant();
    }

    @TransactionalEventListener(fallbackExecution = true)
    void on(PositionsReported batch) {
        lastReceived.merge(batch.sourceSlug(), batch.receivedAt(),
                (current, incoming) -> incoming.isAfter(current) ? incoming : current);
    }

    @Override
    public Health health() {
        Map<String, Object> silentSources = new LinkedHashMap<>();
        evaluate().forEach((slug, age) -> {
            if (isSilent(age)) {
                silentSources.put(slug, age.toSeconds());
            }
        });
        return (silentSources.isEmpty() ? Health.up() : Health.down()).withDetails(silentSources).build();
    }

    /** Logs transitions even when nobody polls the health endpoint. */
    @Scheduled(fixedDelay = 30_000)
    void checkTransitions() {
        evaluate();
    }

    /** Age of each monitored source; logs the transitions of silent state as a side effect. */
    private synchronized Map<String, Duration> evaluate() {
        Map<String, Duration> ages = new LinkedHashMap<>();
        for (SourceType type : MONITORED_TYPES) {
            for (Source source : sources.enabled(type)) {
                ages.put(source.slug(), age(source.slug()));
                registerGauge(source.slug());
            }
        }
        ages.forEach(this::trackTransition);
        silent.retainAll(ages.keySet());
        return ages;
    }

    private void trackTransition(String slug, Duration age) {
        if (isSilent(age)) {
            if (silent.add(slug)) {
                log.warn("Source {} silent for {}s", slug, age.toSeconds());
            }
        } else if (silent.remove(slug)) {
            log.info("Source {} recovered", slug);
        }
    }

    private Duration age(String slug) {
        Instant reference = lastReceived.getOrDefault(slug, startedAt);
        return Duration.between(reference, clock.instant());
    }

    private static boolean isSilent(Duration age) {
        return age.compareTo(SILENCE_LIMIT) > 0;
    }

    private void registerGauge(String slug) {
        if (gauged.add(slug)) {
            Gauge.builder("emlinha.source.last_position_age_seconds", this, health -> health.age(slug).toSeconds())
                    .tag("source", slug).register(meters);
        }
    }
}
