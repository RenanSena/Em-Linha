package pt.emlinha.live.internal;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Types;
import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import pt.emlinha.live.VehicleState;

/**
 * Appends observations to the day-partitioned {@code position_log}. Observations outside the partition window kept
 * by {@link PartitionMaintenance} are skipped and counted, so one bad timestamp cannot fail the whole batch.
 */
@Component
class PositionLogWriter {

    record Row(long vehicleId, VehicleState state) {
    }

    private static final String INSERT = """
            insert into position_log (vehicle_id, observed_at, location, source_id, trip_gtfs_id, service_date,
                                      along_m, confidence)
            values (?, ?, ST_SetSRID(ST_MakePoint(?, ?), 4326)::geography, ?, ?, ?, ?, ?)
            """;

    private final JdbcTemplate jdbc;
    private final Clock clock;
    private final Counter outsidePartitions;

    PositionLogWriter(JdbcTemplate jdbc, Clock clock, MeterRegistry meters) {
        this.jdbc = jdbc;
        this.clock = clock;
        this.outsidePartitions = Counter.builder("emlinha.live.persist_skipped").tag("reason", "outside_partitions")
                .register(meters);
    }

    void write(List<Row> rows) {
        Instant now = clock.instant();
        Instant windowStart = PartitionMaintenance.windowStart(now);
        Instant windowEnd = PartitionMaintenance.windowEnd(now);
        List<Row> writable = rows.stream().filter(row -> {
            Instant observedAt = row.state().observedAt();
            return !observedAt.isBefore(windowStart) && observedAt.isBefore(windowEnd);
        }).toList();
        if (writable.size() < rows.size()) {
            outsidePartitions.increment(rows.size() - writable.size());
        }
        if (writable.isEmpty()) {
            return;
        }
        jdbc.batchUpdate(INSERT, writable, writable.size(), (statement, row) -> {
            VehicleState state = row.state();
            statement.setLong(1, row.vehicleId());
            statement.setObject(2, OffsetDateTime.ofInstant(state.observedAt(), ZoneOffset.UTC));
            statement.setDouble(3, state.position().lon());
            statement.setDouble(4, state.position().lat());
            statement.setLong(5, state.sourceId());
            statement.setObject(6, state.tripId() == null ? null : state.tripId().localId(), Types.VARCHAR);
            statement.setObject(7, state.serviceDate(), Types.DATE);
            statement.setObject(8, state.progressMeters(), Types.DOUBLE);
            statement.setBigDecimal(9, BigDecimal.valueOf(state.confidence().value()).setScale(2, RoundingMode.HALF_UP));
        });
    }
}
