package pt.emlinha.live.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.health.contributor.Health;
import org.springframework.boot.health.contributor.Status;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import pt.emlinha.ingestion.PositionReport;
import pt.emlinha.ingestion.PositionsReported;
import pt.emlinha.network.Source;
import pt.emlinha.network.SourceRegistry;
import pt.emlinha.network.SourceType;
import pt.emlinha.shared.Confidence;
import pt.emlinha.shared.GeoPoint;
import tools.jackson.databind.json.JsonMapper;

@ExtendWith(OutputCaptureExtension.class)
class SourceHealthTest {

    private static final Instant START = Instant.parse("2026-12-15T10:00:00Z");

    private final MutableClock clock = new MutableClock(START);
    private final SourceRegistry registry = mock(SourceRegistry.class);
    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
    private final Source gtfs = source(1, "cm-rt", SourceType.GTFS_RT);
    private final Source fleet = source(2, "fleet", SourceType.FLEET_GPS);
    private SourceHealth health;

    @BeforeEach
    void setUp() {
        when(registry.enabled(SourceType.GTFS_RT)).thenReturn(List.of(gtfs));
        when(registry.enabled(SourceType.FLEET_GPS)).thenReturn(List.of(fleet));
        health = new SourceHealth(registry, meters, clock);
    }

    @Test
    void upWhenAllSourcesRecent() {
        clock.set(START.plusSeconds(1000));
        health.on(batch(gtfs, clock.instant()));
        health.on(batch(fleet, clock.instant()));
        clock.set(START.plusSeconds(1300));

        Health result = health.health();

        assertThat(result.getStatus()).isEqualTo(Status.UP);
        assertThat(result.getDetails()).isEmpty();
    }

    @Test
    void downAfter300sSilence() {
        health.on(batch(gtfs, START));
        health.on(batch(fleet, START));
        clock.set(START.plusSeconds(300));
        assertThat(health.health().getStatus()).isEqualTo(Status.UP);

        health.on(batch(fleet, clock.instant()));
        clock.set(START.plusSeconds(301));
        Health result = health.health();

        assertThat(result.getStatus()).isEqualTo(Status.DOWN);
        assertThat(result.getDetails()).containsOnlyKeys("cm-rt").containsEntry("cm-rt", 301L);
    }

    @Test
    void warnLoggedOncePerTransition(CapturedOutput output) {
        health.on(batch(gtfs, START));
        health.on(batch(fleet, START));
        clock.set(START.plusSeconds(400));

        health.health();
        health.checkTransitions();
        health.health();

        assertThat(count(output, "Source cm-rt silent for")).isEqualTo(1);

        health.on(batch(gtfs, clock.instant()));
        health.checkTransitions();
        assertThat(count(output, "Source cm-rt silent for")).isEqualTo(1);

        clock.set(START.plusSeconds(800));
        health.checkTransitions();
        assertThat(count(output, "Source cm-rt silent for 400s")).isEqualTo(2);
    }

    @Test
    void infoLoggedOnRecovery(CapturedOutput output) {
        clock.set(START.plusSeconds(400));
        health.checkTransitions();
        assertThat(output).doesNotContain("recovered");

        health.on(batch(gtfs, clock.instant()));
        health.checkTransitions();
        health.checkTransitions();

        assertThat(count(output, "Source cm-rt recovered")).isEqualTo(1);
        assertThat(health.health().getStatus()).isEqualTo(Status.DOWN); // fleet is still silent
    }

    @Test
    void neverSeenSourceDownOnlyAfterStartupGrace() {
        clock.set(START.plusSeconds(300));
        assertThat(health.health().getStatus()).isEqualTo(Status.UP);

        clock.set(START.plusSeconds(301));
        Health result = health.health();

        assertThat(result.getStatus()).isEqualTo(Status.DOWN);
        assertThat(result.getDetails()).containsOnlyKeys("cm-rt", "fleet");
    }

    @Test
    void unmonitoredTypesIgnored() {
        when(registry.enabled(SourceType.DRIVER_APP)).thenReturn(List.of(source(3, "driver", SourceType.DRIVER_APP)));
        when(registry.enabled(SourceType.PASSENGER)).thenReturn(List.of(source(4, "pax", SourceType.PASSENGER)));
        when(registry.enabled(SourceType.GTFS_STATIC)).thenReturn(List.of(source(5, "static", SourceType.GTFS_STATIC)));
        Source passenger = source(4, "pax", SourceType.PASSENGER);
        health.on(batch(gtfs, START.plusSeconds(1000)));
        health.on(batch(fleet, START.plusSeconds(1000)));
        health.on(batch(passenger, START.plusSeconds(1000)));
        clock.set(START.plusSeconds(1100));

        assertThat(health.health().getStatus()).isEqualTo(Status.UP);
        assertThat(meters.find("emlinha.source.last_position_age_seconds").tag("source", "pax").gauge()).isNull();
        assertThat(meters.find("emlinha.source.last_position_age_seconds").gauges())
                .extracting(gauge -> gauge.getId().getTag("source")).containsExactlyInAnyOrder("cm-rt", "fleet");
    }

    @Test
    void emptyBatchCountsAsAlive() {
        health.on(new PositionsReported(1, "cm-rt", "op", new Confidence(0.9), START.plusSeconds(1000), List.of()));
        health.on(batch(fleet, START.plusSeconds(1000)));
        clock.set(START.plusSeconds(1200));

        assertThat(health.health().getStatus()).isEqualTo(Status.UP);
    }

    @Test
    void gaugeReportsAgeAndSecondsSinceStartupForNeverSeenSource() {
        clock.set(START.plusSeconds(50));
        health.health();
        assertThat(age("cm-rt")).isEqualTo(50);

        health.on(batch(gtfs, clock.instant()));
        clock.set(START.plusSeconds(80));

        assertThat(age("cm-rt")).isEqualTo(30);
        assertThat(meters.find("emlinha.source.last_position_age_seconds").tag("source", "cm-rt").gauges())
                .hasSize(1);
    }

    private double age(String slug) {
        return meters.get("emlinha.source.last_position_age_seconds").tag("source", slug).gauge().value();
    }

    private static int count(CapturedOutput output, String text) {
        return output.getAll().split(java.util.regex.Pattern.quote(text), -1).length - 1;
    }

    private static PositionsReported batch(Source source, Instant receivedAt) {
        var position = new PositionReport("v1", new GeoPoint(38.7, -9.1), receivedAt, null, null, null, null, null, null, null);
        return new PositionsReported(source.id(), source.slug(), source.operatorSlug(), new Confidence(0.9),
                receivedAt, List.of(position));
    }

    private static Source source(long id, String slug, SourceType type) {
        return new Source(id, slug, "op", type, new Confidence(0.9), JsonMapper.builder().build().readTree("{}"));
    }
}
