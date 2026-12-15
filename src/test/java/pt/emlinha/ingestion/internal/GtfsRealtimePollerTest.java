package pt.emlinha.ingestion.internal;

import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.google.transit.realtime.GtfsRealtime.FeedEntity;
import com.google.transit.realtime.GtfsRealtime.FeedHeader;
import com.google.transit.realtime.GtfsRealtime.FeedMessage;
import com.google.transit.realtime.GtfsRealtime.Position;
import com.google.transit.realtime.GtfsRealtime.TripDescriptor;
import com.google.transit.realtime.GtfsRealtime.VehiclePosition;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.io.IOException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;
import pt.emlinha.ingestion.PositionsReported;
import pt.emlinha.network.Source;
import pt.emlinha.network.SourceRegistry;
import pt.emlinha.network.SourceType;
import pt.emlinha.shared.Confidence;
import tools.jackson.databind.json.JsonMapper;

class GtfsRealtimePollerTest {

    private static final Instant NOW = Instant.parse("2026-12-15T10:00:00Z");
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final SimpleMeterRegistry registry = new SimpleMeterRegistry();
    private final List<Object> published = new ArrayList<>();
    private final ListAppender<ILoggingEvent> logs = new ListAppender<>();
    private final Logger pollerLogger = (Logger) LoggerFactory.getLogger(GtfsRealtimePoller.class);
    private final Source source = new Source(1, "cm", "cm", SourceType.GTFS_RT, new Confidence(0.9),
            JSON.readTree("{\"vehiclePositionsUrl\":\"https://example.org/secret-key-123\"}"));

    private byte[] nextResponse;
    private IOException nextFailure;
    private boolean publishFailure;

    @BeforeEach
    void captureLogs() {
        pollerLogger.setLevel(Level.DEBUG);
        logs.start();
        pollerLogger.addAppender(logs);
    }

    @AfterEach
    void releaseLogs() {
        pollerLogger.detachAppender(logs);
    }

    @Test
    void pollerKeepsRunningWhenSourceFails() {
        var poller = poller();

        nextFailure = new IOException("HTTP status 500");
        poller.pollOnce(source);
        nextFailure = null;
        nextResponse = "not a protobuf".getBytes();
        poller.pollOnce(source);

        assertThat(published).isEmpty();
        assertThat(rejected("fetch")).isEqualTo(1);
        assertThat(rejected("parse")).isEqualTo(1);
        assertThat(logsAt(Level.WARN)).hasSize(1);

        nextResponse = feed(NOW.minusSeconds(5));
        poller.pollOnce(source);

        assertThat(published).singleElement().isInstanceOfSatisfying(PositionsReported.class, event -> {
            assertThat(event.sourceSlug()).isEqualTo("cm");
            assertThat(event.confidence()).isEqualTo(new Confidence(0.9));
            assertThat(event.positions()).hasSize(1);
        });
        assertThat(logsAt(Level.INFO)).hasSize(1);
        assertThat(logsAt(Level.WARN)).hasSize(1);
        assertThat(registry.get("emlinha.source.last_success").tag("source", "cm").gauge().value())
                .isEqualTo(NOW.getEpochSecond());
        assertThat(logs.list).noneMatch(event -> event.getFormattedMessage().contains("secret-key-123"));
    }

    @Test
    void neverLogsUrlsEchoedInFailureMessages() {
        var poller = poller();

        nextFailure = new IOException("Illegal character in query: https://example.org/feed?key=SECRET-KEY");
        poller.pollOnce(source);

        assertThat(logsAt(Level.WARN)).hasSize(1);
        assertThat(logs.list).noneMatch(event -> event.getFormattedMessage().contains("SECRET-KEY")
                || event.getThrowableProxy() != null);
    }

    @Test
    void publishFailureIsCountedAsPublish() {
        var poller = poller();
        nextResponse = feed(NOW.minusSeconds(5));
        publishFailure = true;

        poller.pollOnce(source);

        assertThat(rejected("publish")).isEqualTo(1);
        assertThat(rejected("parse")).isZero();
    }

    @Test
    void emptyBatchPublishesNothing() {
        var poller = poller();
        nextResponse = feed(NOW.minusSeconds(500));

        poller.pollOnce(source);

        assertThat(published).isEmpty();
        assertThat(registry.get("emlinha.positions.rejected").tag("reason", "stale").counter().count())
                .isEqualTo(1);
    }

    @Test
    void emptyFeedPublishesEmptyBatchAsLivenessSignal() {
        var poller = poller();
        nextResponse = FeedMessage.newBuilder()
                .setHeader(FeedHeader.newBuilder().setGtfsRealtimeVersion("2.0").setTimestamp(NOW.getEpochSecond()))
                .build().toByteArray();

        poller.pollOnce(source);

        assertThat(published).singleElement().isInstanceOfSatisfying(PositionsReported.class, event -> {
            assertThat(event.sourceSlug()).isEqualTo("cm");
            assertThat(event.positions()).isEmpty();
        });
    }

    @Test
    void staleHeaderEmptyFeedPublishesNothing() {
        var poller = poller();
        nextResponse = FeedMessage.newBuilder()
                .setHeader(FeedHeader.newBuilder().setGtfsRealtimeVersion("2.0")
                        .setTimestamp(NOW.minusSeconds(500).getEpochSecond()))
                .build().toByteArray();

        poller.pollOnce(source);

        assertThat(published).isEmpty();
    }

    @Test
    void allRejectedFeedPublishesNothing() {
        var poller = poller();
        nextResponse = feed(NOW.minusSeconds(500));

        poller.pollOnce(source);

        assertThat(published).isEmpty();
    }

    @Test
    void routeFilterAcceptsArraysAndIndexKeyedObjects() {
        assertThat(GtfsRealtimePoller.routeFilter(JSON.readTree("{\"routeFilter\":[\"a\",\"b\"]}")))
                .containsExactlyInAnyOrder("a", "b");
        assertThat(GtfsRealtimePoller.routeFilter(JSON.readTree("{\"routeFilter\":{\"0\":\"a\",\"1\":\"b\"}}")))
                .containsExactlyInAnyOrder("a", "b");
        assertThat(GtfsRealtimePoller.routeFilter(JSON.readTree("{}"))).isEmpty();
    }

    private double rejected(String reason) {
        var counter = registry.find("emlinha.positions.rejected").tag("source", "cm").tag("reason", reason).counter();
        return counter == null ? 0 : counter.count();
    }

    private List<ILoggingEvent> logsAt(Level level) {
        return logs.list.stream().filter(event -> event.getLevel() == level).toList();
    }

    private GtfsRealtimePoller poller() {
        FeedFetcher fetcher = url -> {
            if (nextFailure != null) {
                throw nextFailure;
            }
            return nextResponse;
        };
        SourceRegistry registryStub = new SourceRegistry() {
            @Override
            public List<Source> enabled(SourceType type) {
                return List.of(source);
            }

            @Override
            public Optional<Source> bySlug(String slug) {
                return Optional.empty();
            }

            @Override
            public Optional<Source> byApiKeyHash(String sha256Hex) {
                return Optional.empty();
            }
        };
        ApplicationEventPublisher publisher = event -> {
            if (publishFailure) {
                throw new IllegalStateException("db down");
            }
            published.add(event);
        };
        var metrics = new IngestionMetrics(registry);
        return new GtfsRealtimePoller(registryStub, fetcher, new PositionValidator(metrics), metrics, publisher,
                new TransactionTemplate(new NoopTransactionManager()), Clock.fixed(NOW, ZoneOffset.UTC));
    }

    private static byte[] feed(Instant observedAt) {
        var vehicle = VehiclePosition.newBuilder()
                .setTrip(TripDescriptor.newBuilder().setTripId("t").setRouteId("r"))
                .setPosition(Position.newBuilder().setLatitude(38.7f).setLongitude(-9.1f))
                .setTimestamp(observedAt.getEpochSecond());
        return FeedMessage.newBuilder()
                .setHeader(FeedHeader.newBuilder().setGtfsRealtimeVersion("2.0").setTimestamp(NOW.getEpochSecond()))
                .addEntity(FeedEntity.newBuilder().setId("1").setVehicle(vehicle))
                .build().toByteArray();
    }

    private static final class NoopTransactionManager implements PlatformTransactionManager {

        @Override
        public TransactionStatus getTransaction(TransactionDefinition definition) {
            return new SimpleTransactionStatus();
        }

        @Override
        public void commit(TransactionStatus status) {
        }

        @Override
        public void rollback(TransactionStatus status) {
        }
    }
}
