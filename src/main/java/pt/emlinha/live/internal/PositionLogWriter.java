package pt.emlinha.live.internal;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Types;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import pt.emlinha.live.VehicleState;

/** Appends observations to the day-partitioned {@code position_log}. */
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

    PositionLogWriter(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    void write(List<Row> rows) {
        if (rows.isEmpty()) {
            return;
        }
        jdbc.batchUpdate(INSERT, rows, rows.size(), (statement, row) -> {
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
