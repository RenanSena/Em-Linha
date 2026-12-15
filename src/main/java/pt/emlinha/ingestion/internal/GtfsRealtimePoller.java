package pt.emlinha.ingestion.internal;

import jakarta.annotation.PreDestroy;
import java.io.IOException;
import java.time.Clock;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import pt.emlinha.ingestion.PositionReport;
import pt.emlinha.ingestion.PositionsReported;
import pt.emlinha.network.Source;
import pt.emlinha.network.SourceRegistry;
import pt.emlinha.network.SourceType;
import tools.jackson.databind.JsonNode;

/**
 * Polls every enabled GTFS_RT source on its own interval. A failing source never stops its own schedule or
 * the others: it logs one WARN when it starts failing, one INFO when it recovers, and counts every failure.
 * URLs are never logged because they may carry API keys.
 */
@Component
class GtfsRealtimePoller {

    private static final Logger log = LoggerFactory.getLogger(GtfsRealtimePoller.class);
    private static final int DEFAULT_INTERVAL_SECONDS = 20;
    private static final String POSITIONS = "positions";
    private static final String TRIP_UPDATES = "trip-updates";

    private final SourceRegistry sources;
    private final FeedFetcher fetcher;
    private final PositionValidator validator;
    private final IngestionMetrics metrics;
    private final ApplicationEventPublisher events;
    private final TransactionTemplate transactions;
    private final Clock clock;
    private final Set<String> failing = ConcurrentHashMap.newKeySet();
    private volatile ScheduledExecutorService executor;

    @Autowired
    GtfsRealtimePoller(SourceRegistry sources, FeedFetcher fetcher, PositionValidator validator,
                       IngestionMetrics metrics, ApplicationEventPublisher events,
                       TransactionTemplate transactions) {
        this(sources, fetcher, validator, metrics, events, transactions, Clock.systemUTC());
    }

    GtfsRealtimePoller(SourceRegistry sources, FeedFetcher fetcher, PositionValidator validator,
                       IngestionMetrics metrics, ApplicationEventPublisher events,
                       TransactionTemplate transactions, Clock clock) {
        this.sources = sources;
        this.fetcher = fetcher;
        this.validator = validator;
        this.metrics = metrics;
        this.events = events;
        this.transactions = transactions;
        this.clock = clock;
    }

    @EventListener(ApplicationReadyEvent.class)
    void start() {
        List<Source> enabled = sources.enabled(SourceType.GTFS_RT);
        if (enabled.isEmpty()) {
            return;
        }
        executor = Executors.newScheduledThreadPool(enabled.size(), Thread.ofVirtual().name("gtfs-rt-", 0).factory());
        for (Source source : enabled) {
            int interval = intervalSeconds(source);
            executor.scheduleWithFixedDelay(() -> pollOnce(source), 0, interval, TimeUnit.SECONDS);
            log.info("Polling GTFS-RT source {} every {}s", source.slug(), interval);
        }
    }

    @PreDestroy
    void stop() {
        ScheduledExecutorService running = executor;
        if (running != null) {
            running.shutdownNow();
        }
    }

    /** One poll cycle. Never throws: an escaped exception would cancel the source's schedule. */
    void pollOnce(Source source) {
        try {
            pollFeed(source, POSITIONS, "vehiclePositionsUrl", data -> ingestPositions(source, data));
            pollFeed(source, TRIP_UPDATES, "tripUpdatesUrl", data -> ingestTripUpdates(source, data));
        } catch (RuntimeException e) {
            log.error("Unexpected failure polling source {}: {}", source.slug(), e.getClass().getSimpleName());
        }
    }

    private void pollFeed(Source source, String feedKind, String urlKey, FeedConsumer consumer) {
        String url = text(source.config(), urlKey);
        if (url == null) {
            return;
        }
        String reason = "fetch";
        try {
            byte[] data = fetcher.fetch(url);
            reason = "parse";
            Runnable publication = consumer.accept(data);
            reason = "publish";
            publication.run();
            recordSuccess(source, feedKind);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (IOException | RuntimeException e) {
            recordFailure(source, feedKind, reason, e);
        }
    }

    private Runnable ingestPositions(Source source, byte[] data) throws IOException {
        Instant now = clock.instant();
        var parsed = VehiclePositionsParser.parse(data, routeFilter(source.config()));
        metrics.rejected(source.slug(), "invalid_coordinates", parsed.invalidCoordinates());
        List<PositionReport> accepted = validator.filter(source.slug(), parsed.positions(), now);
        boolean emptyFeed = parsed.positions().isEmpty() && parsed.invalidCoordinates() == 0
                && PositionValidator.withinFreshnessWindow(parsed.headerTime(), now);
        if (accepted.isEmpty() && !emptyFeed) {
            // Positions existed but all were rejected: a frozen or broken feed must count as silent.
            return () -> { };
        }
        // An empty feed with a fresh header (no vehicles in service, e.g. at night) is a liveness signal;
        // a stale header means a frozen feed, which must count as silent.
        return () -> publish(new PositionsReported(source.id(), source.slug(), source.operatorSlug(),
                source.trust(), now, accepted));
    }

    private Runnable ingestTripUpdates(Source source, byte[] data) throws IOException {
        var reported = TripUpdatesParser.parse(data, source.id(), source.operatorSlug());
        if (reported.estimates().isEmpty() && reported.cancelledTrips().isEmpty()) {
            return () -> { };
        }
        return () -> publish(reported);
    }

    private void publish(Object event) {
        transactions.executeWithoutResult(status -> events.publishEvent(event));
    }

    private void recordSuccess(Source source, String feedKind) {
        metrics.succeeded(source.slug(), clock.instant());
        if (failing.remove(source.slug() + "/" + feedKind)) {
            log.info("Source {} ({}) recovered", source.slug(), feedKind);
        }
    }

    private void recordFailure(Source source, String feedKind, String reason, Exception e) {
        metrics.rejected(source.slug(), reason, 1);
        if (failing.add(source.slug() + "/" + feedKind)) {
            log.warn("Source {} ({}) failed at {}: {}", source.slug(), feedKind, reason, safeDetail(reason, e));
        } else {
            log.debug("Source {} ({}) still failing: {}", source.slug(), feedKind, e.getClass().getSimpleName());
        }
    }

    /**
     * Messages can echo the source URL (which may carry an API key), so only our own fixed messages are
     * logged: fetch failures from {@link FeedFetchException} and parse failures, which describe feed bytes.
     */
    private static String safeDetail(String reason, Exception e) {
        boolean safe = e instanceof FeedFetchException || "parse".equals(reason) && e instanceof IOException;
        return safe ? e.getMessage() : e.getClass().getSimpleName();
    }

    private static int intervalSeconds(Source source) {
        JsonNode node = source.config().get("intervalSeconds");
        return node != null && node.canConvertToInt() && node.asInt() > 0 ? node.asInt() : DEFAULT_INTERVAL_SECONDS;
    }

    private static String text(JsonNode config, String key) {
        JsonNode node = config.get(key);
        return node == null || node.isNull() || node.asString().isBlank() ? null : node.asString();
    }

    /** Accepts a JSON array or an index-keyed object ({"0":"a","1":"b"}), as YAML lists may be stored. */
    static Set<String> routeFilter(JsonNode config) {
        Set<String> routes = new HashSet<>();
        JsonNode node = config.get("routeFilter");
        if (node != null && (node.isArray() || node.isObject())) {
            node.values().forEach(value -> routes.add(value.asString()));
        }
        return routes;
    }

    @FunctionalInterface
    private interface FeedConsumer {

        Runnable accept(byte[] data) throws IOException;
    }
}
