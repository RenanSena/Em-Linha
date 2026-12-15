package pt.emlinha.network.internal;

import java.sql.ResultSet;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import pt.emlinha.network.internal.gtfs.GtfsFeed;
import pt.emlinha.network.internal.gtfs.GtfsFeed.Calendar;
import pt.emlinha.network.internal.gtfs.GtfsFeed.CalendarDate;
import pt.emlinha.network.internal.gtfs.GtfsFeed.Route;
import pt.emlinha.network.internal.gtfs.GtfsFeed.Shape;
import pt.emlinha.network.internal.gtfs.GtfsFeed.Stop;
import pt.emlinha.network.internal.gtfs.GtfsFeed.StopTime;
import pt.emlinha.network.internal.gtfs.GtfsFeed.Trip;
import pt.emlinha.shared.GeoPoint;

/**
 * Loads an operator's active network version back into a {@link GtfsFeed}. All reads run in one repeatable-read
 * snapshot, so a concurrent activation cannot mix rows of two versions.
 */
@Repository
class ActiveFeedRepository {

    record ActiveFeed(long feedVersionId, String operatorName, String operatorKind, GtfsFeed feed) {
    }

    private record ActiveVersion(long id, String timezone, String operatorName, String operatorKind) {
    }

    private final JdbcClient jdbc;
    private final TransactionTemplate snapshot;

    ActiveFeedRepository(JdbcClient jdbc, PlatformTransactionManager transactionManager) {
        this.jdbc = jdbc;
        this.snapshot = new TransactionTemplate(transactionManager);
        snapshot.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        snapshot.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        snapshot.setReadOnly(true);
    }

    List<String> operatorsWithActiveVersion() {
        return jdbc.sql("""
                        select o.slug from operator o join feed_version fv on fv.operator_id = o.id
                        where fv.active order by o.slug
                        """)
                .query(String.class)
                .list();
    }

    Optional<ActiveFeed> load(String operatorSlug) {
        return snapshot.execute(status -> activeVersion(operatorSlug)
                .map(version -> new ActiveFeed(version.id(), version.operatorName(), version.operatorKind(),
                        readFeed(version))));
    }

    private Optional<ActiveVersion> activeVersion(String operatorSlug) {
        return jdbc.sql("""
                        select fv.id, fv.timezone, o.name, o.kind
                        from feed_version fv join operator o on o.id = fv.operator_id
                        where o.slug = :slug and fv.active
                        """)
                .param("slug", operatorSlug)
                .query((rs, row) -> new ActiveVersion(rs.getLong("id"), rs.getString("timezone"), rs.getString("name"),
                        rs.getString("kind")))
                .optional();
    }

    private GtfsFeed readFeed(ActiveVersion version) {
        long id = version.id();
        return new GtfsFeed(version.timezone(), routes(id), stops(id), shapes(id), trips(id), stopTimes(id),
                calendars(id), calendarDates(id));
    }

    private List<Route> routes(long version) {
        return jdbc.sql("""
                        select gtfs_id, short_name, long_name, route_type, color, text_color
                        from route where feed_version_id = :v
                        """)
                .param("v", version)
                .query((rs, row) -> new Route(rs.getString("gtfs_id"), rs.getString("short_name"),
                        rs.getString("long_name"), rs.getObject("route_type", Integer.class), rs.getString("color"),
                        rs.getString("text_color")))
                .list();
    }

    private List<Stop> stops(long version) {
        return jdbc.sql("""
                        select gtfs_id, name, st_y(location::geometry) as lat, st_x(location::geometry) as lon,
                               parent_station
                        from stop where feed_version_id = :v
                        """)
                .param("v", version)
                .query((rs, row) -> new Stop(rs.getString("gtfs_id"), rs.getString("name"),
                        new GeoPoint(rs.getDouble("lat"), rs.getDouble("lon")), rs.getString("parent_station")))
                .list();
    }

    private List<Shape> shapes(long version) {
        Map<String, List<GeoPoint>> points = new LinkedHashMap<>();
        jdbc.sql("""
                        select s.gtfs_id, st_y(p.geom) as lat, st_x(p.geom) as lon
                        from shape s cross join lateral st_dumppoints(s.path::geometry) p
                        where s.feed_version_id = :v
                        order by s.gtfs_id, p.path[1]
                        """)
                .param("v", version)
                .query((ResultSet rs) -> {
                    points.computeIfAbsent(rs.getString("gtfs_id"), key -> new ArrayList<>())
                            .add(new GeoPoint(rs.getDouble("lat"), rs.getDouble("lon")));
                });
        return points.entrySet().stream().map(entry -> new Shape(entry.getKey(), entry.getValue())).toList();
    }

    private List<Trip> trips(long version) {
        return jdbc.sql("""
                        select gtfs_id, route_gtfs_id, service_id, shape_gtfs_id, headsign, direction_id
                        from trip where feed_version_id = :v
                        """)
                .param("v", version)
                .query((rs, row) -> new Trip(rs.getString("gtfs_id"), rs.getString("route_gtfs_id"),
                        rs.getString("service_id"), rs.getString("shape_gtfs_id"), rs.getString("headsign"),
                        rs.getObject("direction_id", Integer.class)))
                .list();
    }

    private List<StopTime> stopTimes(long version) {
        return jdbc.sql("""
                        select trip_gtfs_id, stop_sequence, stop_gtfs_id, arrival_s, departure_s, shape_dist_m,
                               pickup, drop_off
                        from stop_time where feed_version_id = :v
                        """)
                .param("v", version)
                .query((rs, row) -> new StopTime(rs.getString("trip_gtfs_id"), rs.getInt("stop_sequence"),
                        rs.getString("stop_gtfs_id"), rs.getInt("arrival_s"), rs.getInt("departure_s"),
                        rs.getDouble("shape_dist_m"), rs.getBoolean("pickup"), rs.getBoolean("drop_off")))
                .list();
    }

    private List<Calendar> calendars(long version) {
        return jdbc.sql("""
                        select service_id, monday, tuesday, wednesday, thursday, friday, saturday, sunday,
                               start_date, end_date
                        from calendar where feed_version_id = :v
                        """)
                .param("v", version)
                .query((rs, row) -> new Calendar(rs.getString("service_id"), rs.getBoolean("monday"),
                        rs.getBoolean("tuesday"), rs.getBoolean("wednesday"), rs.getBoolean("thursday"),
                        rs.getBoolean("friday"), rs.getBoolean("saturday"), rs.getBoolean("sunday"),
                        rs.getObject("start_date", LocalDate.class), rs.getObject("end_date", LocalDate.class)))
                .list();
    }

    private List<CalendarDate> calendarDates(long version) {
        return jdbc.sql("select service_id, date, added from calendar_date where feed_version_id = :v")
                .param("v", version)
                .query((rs, row) -> new CalendarDate(rs.getString("service_id"),
                        rs.getObject("date", LocalDate.class), rs.getBoolean("added")))
                .list();
    }
}
