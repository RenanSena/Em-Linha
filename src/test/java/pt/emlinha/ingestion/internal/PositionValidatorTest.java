package pt.emlinha.ingestion.internal;

import static org.assertj.core.api.Assertions.assertThat;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import pt.emlinha.ingestion.PositionReport;
import pt.emlinha.shared.GeoPoint;

class PositionValidatorTest {

    private static final Instant NOW = Instant.parse("2026-12-15T10:00:00Z");

    private final SimpleMeterRegistry registry = new SimpleMeterRegistry();
    private final PositionValidator validator = new PositionValidator(new IngestionMetrics(registry));

    @Test
    void validatorDropsStaleFutureAndRegressing() {
        var fresh = report("v1", NOW.minusSeconds(10));
        var stale = report("v2", NOW.minusSeconds(121));
        var future = report("v3", NOW.plusSeconds(31));
        var regressing = report("v1", NOW.minusSeconds(20));
        var edgeOld = report("v4", NOW.minusSeconds(120));
        var edgeNew = report("v5", NOW.plusSeconds(30));

        var accepted = validator.filter("cm", List.of(fresh, stale, future, regressing, edgeOld, edgeNew), NOW);

        assertThat(accepted).containsExactly(fresh, edgeOld, edgeNew);
        assertThat(rejected("stale")).isEqualTo(1);
        assertThat(rejected("future")).isEqualTo(1);
        assertThat(rejected("regressing")).isEqualTo(1);
    }

    @Test
    void equalTimestampForSameVehicleIsRegressing() {
        var first = report("v1", NOW.minusSeconds(10));

        validator.filter("cm", List.of(first), NOW);
        var again = validator.filter("cm", List.of(first), NOW);

        assertThat(again).isEmpty();
        assertThat(rejected("regressing")).isEqualTo(1);
    }

    @Test
    void sameVehicleRefInAnotherSourceIsIndependent() {
        var report = report("v1", NOW.minusSeconds(10));

        validator.filter("cm", List.of(report), NOW);

        assertThat(validator.filter("other", List.of(report), NOW)).containsExactly(report);
    }

    @Test
    void dropsNullIslandCoordinates() {
        var nullIsland = new PositionReport("v1", new GeoPoint(0, 0), NOW, null, null, null, null, null, null, null);

        assertThat(validator.filter("cm", List.of(nullIsland), NOW)).isEmpty();
        assertThat(rejected("invalid_coordinates")).isEqualTo(1);
    }

    @Test
    void validCoordinatesRejectsNaNAndOutOfRange() {
        assertThat(PositionValidator.validCoordinates(Double.NaN, 1)).isFalse();
        assertThat(PositionValidator.validCoordinates(91, 1)).isFalse();
        assertThat(PositionValidator.validCoordinates(1, -181)).isFalse();
        assertThat(PositionValidator.validCoordinates(38.7, -9.1)).isTrue();
    }

    private double rejected(String reason) {
        var counter = registry.find("emlinha.positions.rejected").tag("source", "cm").tag("reason", reason).counter();
        return counter == null ? 0 : counter.count();
    }

    private static PositionReport report(String vehicle, Instant observedAt) {
        return new PositionReport(vehicle, new GeoPoint(38.7, -9.1), observedAt, null, null, null, null, null,
                null, null);
    }
}
