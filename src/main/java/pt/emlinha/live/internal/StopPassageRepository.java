package pt.emlinha.live.internal;

import java.sql.Types;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import pt.emlinha.live.StopPassageDetected;
import pt.emlinha.shared.PublicId;

@Component
class StopPassageRepository {

    record Row(long vehicleId, StopPassageDetected passage) {
    }

    private static final String INSERT = """
            insert into stop_passage (vehicle_id, operator_id, route_gtfs_id, trip_gtfs_id, service_date, stop_gtfs_id,
                                      stop_sequence, passed_at, delay_s, source_id)
            select ?, o.id, ?, ?, ?, ?, ?, ?, ?, ? from operator o where o.slug = ?
            """;

    private final JdbcTemplate jdbcTemplate;
    private final JdbcClient jdbc;

    StopPassageRepository(JdbcTemplate jdbcTemplate, JdbcClient jdbc) {
        this.jdbcTemplate = jdbcTemplate;
        this.jdbc = jdbc;
    }

    void save(List<Row> rows) {
        if (rows.isEmpty()) {
            return;
        }
        jdbcTemplate.batchUpdate(INSERT, rows, rows.size(), (statement, row) -> {
            StopPassageDetected passage = row.passage();
            statement.setLong(1, row.vehicleId());
            statement.setString(2, passage.lineId().localId());
            statement.setString(3, passage.tripId().localId());
            statement.setObject(4, passage.serviceDate(), Types.DATE);
            statement.setString(5, passage.stopGtfsId());
            statement.setInt(6, passage.stopSequence());
            statement.setObject(7, OffsetDateTime.ofInstant(passage.passedAt(), ZoneOffset.UTC));
            statement.setObject(8, passage.delaySeconds(), Types.INTEGER);
            statement.setLong(9, passage.sourceId());
            statement.setString(10, passage.operatorSlug());
        });
    }

    /** The most recent passage of each line at the stop since {@code since}, latest first. */
    List<StopPassageDetected> lastPassages(String operatorSlug, String stopGtfsId, Instant since) {
        return jdbc.sql("""
                        select * from (
                            select distinct on (sp.route_gtfs_id)
                                   coalesce(v.label, sp.vehicle_id::text) as vehicle_ref, sp.route_gtfs_id,
                                   sp.trip_gtfs_id, sp.service_date, sp.stop_gtfs_id, sp.stop_sequence, sp.passed_at,
                                   sp.delay_s, sp.source_id
                            from stop_passage sp
                            join operator o on o.id = sp.operator_id
                            left join vehicle v on v.id = sp.vehicle_id
                            where o.slug = :operator and sp.stop_gtfs_id = :stop and sp.passed_at >= :since
                            order by sp.route_gtfs_id, sp.passed_at desc
                        ) latest
                        order by passed_at desc
                        """)
                .param("operator", operatorSlug).param("stop", stopGtfsId)
                .param("since", OffsetDateTime.ofInstant(since, ZoneOffset.UTC))
                .query((rs, rowNum) -> new StopPassageDetected(
                        operatorSlug + ":" + rs.getString("vehicle_ref"),
                        operatorSlug,
                        new PublicId(operatorSlug, rs.getString("route_gtfs_id")),
                        new PublicId(operatorSlug, rs.getString("trip_gtfs_id")),
                        rs.getObject("service_date", LocalDate.class),
                        rs.getString("stop_gtfs_id"),
                        rs.getInt("stop_sequence"),
                        rs.getObject("passed_at", OffsetDateTime.class).toInstant(),
                        rs.getObject("delay_s", Integer.class),
                        rs.getLong("source_id")))
                .list();
    }
}
