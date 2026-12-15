package pt.emlinha.network.internal;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import javax.sql.DataSource;
import org.postgresql.PGConnection;
import org.postgresql.copy.CopyIn;
import org.springframework.jdbc.UncategorizedSQLException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DataSourceUtils;
import org.springframework.stereotype.Repository;
import pt.emlinha.network.internal.gtfs.GtfsFeed;
import pt.emlinha.shared.GeoPoint;
import pt.emlinha.shared.Polyline;

/**
 * Persists feed versions. Bulk tables are loaded with COPY on the transaction-bound connection, so the
 * caller must run inside a transaction.
 */
@Repository
class NetworkRepository {

    private final JdbcClient jdbc;
    private final DataSource dataSource;

    NetworkRepository(JdbcClient jdbc, DataSource dataSource) {
        this.jdbc = jdbc;
        this.dataSource = dataSource;
    }

    Optional<String> activeDigest(String operatorSlug) {
        return jdbc.sql("""
                        select fv.digest from feed_version fv join operator o on o.id = fv.operator_id
                        where o.slug = :slug and fv.active
                        """)
                .param("slug", operatorSlug)
                .query(String.class)
                .optional();
    }

    long insertInactiveVersion(String operatorSlug, long sourceId, String digest, String timezone) {
        return jdbc.sql("""
                        insert into feed_version (operator_id, source_id, digest, timezone)
                        select o.id, :sourceId, :digest, :timezone from operator o where o.slug = :slug
                        returning id
                        """)
                .param("slug", operatorSlug)
                .param("sourceId", sourceId)
                .param("digest", digest)
                .param("timezone", timezone)
                .query(Long.class)
                .single();
    }

    /** Switches the operator's active version to {@code feedVersionId} and deletes all its other versions. */
    void activateAndDropOthers(String operatorSlug, long feedVersionId) {
        long operatorId = jdbc.sql("select id from operator where slug = :slug")
                .param("slug", operatorSlug).query(Long.class).single();
        jdbc.sql("update feed_version set active = false where operator_id = :op and active")
                .param("op", operatorId).update();
        jdbc.sql("update feed_version set active = true where id = :id").param("id", feedVersionId).update();
        jdbc.sql("delete from feed_version where operator_id = :op and id <> :id")
                .param("op", operatorId).param("id", feedVersionId).update();
    }

    void copyFeed(long feedVersionId, GtfsFeed feed) {
        Connection connection = DataSourceUtils.getConnection(dataSource);
        try {
            PGConnection pg = connection.unwrap(PGConnection.class);
            copy(pg, "route (feed_version_id, gtfs_id, short_name, long_name, route_type, color, text_color)",
                    feed.routes(), (r, row) -> row.number(feedVersionId).text(r.id()).text(r.shortName())
                            .text(r.longName()).number(r.routeType()).text(r.color()).text(r.textColor()));
            copy(pg, "stop (feed_version_id, gtfs_id, name, location, parent_station)", feed.stops(),
                    (s, row) -> row.number(feedVersionId).text(s.id()).text(s.name()).text(pointEwkt(s.location()))
                            .text(s.parentStation()));
            copy(pg, "shape (feed_version_id, gtfs_id, path, length_m)", feed.shapes(), (s, row) -> {
                boolean drawable = s.points().size() >= 2;
                row.number(feedVersionId).text(s.id()).text(drawable ? lineEwkt(s.points()) : null)
                        .number(drawable ? new Polyline(s.points()).lengthMeters() : null);
            });
            copy(pg, "trip (feed_version_id, gtfs_id, route_gtfs_id, service_id, shape_gtfs_id, headsign, "
                            + "direction_id)", feed.trips(),
                    (t, row) -> row.number(feedVersionId).text(t.id()).text(t.routeId()).text(t.serviceId())
                            .text(t.shapeId()).text(t.headsign()).number(t.directionId()));
            copy(pg, "stop_time (feed_version_id, trip_gtfs_id, stop_sequence, stop_gtfs_id, arrival_s, "
                            + "departure_s, shape_dist_m, pickup, drop_off)", feed.stopTimes(),
                    (st, row) -> row.number(feedVersionId).text(st.tripId()).number(st.stopSequence())
                            .text(st.stopId()).number(st.arrivalS()).number(st.departureS())
                            .number(st.shapeDistMeters()).bool(st.pickup()).bool(st.dropOff()));
            copy(pg, "calendar (feed_version_id, service_id, monday, tuesday, wednesday, thursday, friday, "
                            + "saturday, sunday, start_date, end_date)", feed.calendars(),
                    (c, row) -> row.number(feedVersionId).text(c.serviceId()).bool(c.monday()).bool(c.tuesday())
                            .bool(c.wednesday()).bool(c.thursday()).bool(c.friday()).bool(c.saturday())
                            .bool(c.sunday()).date(c.startDate())
                            .date(c.endDate()));
            copy(pg, "calendar_date (feed_version_id, service_id, date, added)", feed.calendarDates(),
                    (c, row) -> row.number(feedVersionId).text(c.serviceId()).date(c.date())
                            .bool(c.added()));
        } catch (SQLException e) {
            throw new UncategorizedSQLException("COPY feed " + feedVersionId, "COPY", e);
        } finally {
            DataSourceUtils.releaseConnection(connection, dataSource);
        }
    }

    private static String pointEwkt(GeoPoint p) {
        return p == null ? null : "SRID=4326;POINT(" + p.lon() + " " + p.lat() + ")";
    }

    private static String lineEwkt(List<GeoPoint> points) {
        StringBuilder sb = new StringBuilder("SRID=4326;LINESTRING(");
        for (int i = 0; i < points.size(); i++) {
            sb.append(i == 0 ? "" : ", ").append(points.get(i).lon()).append(' ').append(points.get(i).lat());
        }
        return sb.append(')').toString();
    }

    private <T> void copy(PGConnection pg, String tableAndColumns, List<T> rows, RowWriter<T> writer)
            throws SQLException {
        CopyIn copyIn = pg.getCopyAPI().copyIn("COPY " + tableAndColumns + " FROM STDIN WITH (FORMAT csv)");
        boolean finished = false;
        try {
            CsvRow row = new CsvRow(copyIn);
            for (T item : rows) {
                writer.write(item, row);
                row.endLine();
            }
            row.flush();
            copyIn.endCopy();
            finished = true;
        } finally {
            if (!finished && copyIn.isActive()) {
                copyIn.cancelCopy();
            }
        }
    }

    @FunctionalInterface
    private interface RowWriter<T> {
        void write(T item, CsvRow row);
    }

    /** Buffered CSV line builder. Null becomes an unquoted empty field; text is always quoted. */
    private static final class CsvRow {

        private static final int FLUSH_THRESHOLD = 64 * 1024;

        private final CopyIn target;
        private final ByteArrayOutputStream buffer = new ByteArrayOutputStream(FLUSH_THRESHOLD * 2);
        private boolean firstField = true;

        CsvRow(CopyIn target) {
            this.target = target;
        }

        CsvRow text(String value) {
            separator();
            if (value != null && !value.isBlank()) {
                append("\"" + value.replace("\"", "\"\"") + "\"");
            }
            return this;
        }

        CsvRow number(Number value) {
            separator();
            if (value != null) {
                append(value.toString());
            }
            return this;
        }

        CsvRow date(LocalDate value) {
            return text(value == null ? null : value.toString());
        }

        CsvRow bool(boolean value) {
            separator();
            append(value ? "t" : "f");
            return this;
        }

        void endLine() throws SQLException {
            append("\n");
            firstField = true;
            if (buffer.size() >= FLUSH_THRESHOLD) {
                flush();
            }
        }

        void flush() throws SQLException {
            byte[] bytes = buffer.toByteArray();
            target.writeToCopy(bytes, 0, bytes.length);
            buffer.reset();
        }

        private void separator() {
            if (!firstField) {
                append(",");
            }
            firstField = false;
        }

        private void append(String s) {
            buffer.writeBytes(s.getBytes(StandardCharsets.UTF_8));
        }
    }
}
