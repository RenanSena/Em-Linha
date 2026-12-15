package pt.emlinha.network.internal;

import java.sql.Array;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import pt.emlinha.network.LineDetail;
import pt.emlinha.network.LineDetail.Direction;
import pt.emlinha.network.LineSummary;
import pt.emlinha.network.NetworkCatalog;
import pt.emlinha.network.OperatorSummary;
import pt.emlinha.network.StopSummary;
import pt.emlinha.shared.GeoPoint;
import pt.emlinha.shared.PublicId;

/** {@link NetworkCatalog} read straight from the active network version tables. Ids sort in code-point order. */
@Repository
class JdbcNetworkCatalog implements NetworkCatalog {

    private static final String ACTIVE_VERSION = """
            (select fv.id from feed_version fv join operator o on o.id = fv.operator_id
             where o.slug = :slug and fv.active)
            """;

    /** Stops of the active version with the routes calling there; {@code %s} narrows the stops. */
    private static final String STOPS = """
            with served as (
                select distinct st.stop_gtfs_id, t.route_gtfs_id
                from stop_time st
                join trip t on t.feed_version_id = st.feed_version_id and t.gtfs_id = st.trip_gtfs_id
                where st.feed_version_id = %1$s %2$s
            )
            select s.gtfs_id, s.name, st_y(s.location::geometry) as lat, st_x(s.location::geometry) as lon,
                   array_remove(array_agg(sv.route_gtfs_id order by sv.route_gtfs_id collate "C"), null) as line_ids
            from stop s left join served sv on sv.stop_gtfs_id = s.gtfs_id
            where s.feed_version_id = %1$s %3$s
            group by s.feed_version_id, s.gtfs_id
            order by s.gtfs_id collate "C"
            """;

    private final JdbcClient jdbc;

    JdbcNetworkCatalog(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** One trip of a route with its stop ids in sequence order. */
    private record TripPattern(String tripId, int directionId, String headsign, String shapeId,
                               List<String> stopIds) {
    }

    /** The smallest trip id of a stop sequence, and how many trips run that sequence. */
    private record Ranked(TripPattern pattern, int frequency) {
    }

    @Override
    public List<OperatorSummary> operators() {
        return jdbc.sql("""
                        select o.slug, o.name, o.kind,
                               array(select distinct r.route_type from route r
                                     where r.feed_version_id = fv.id and r.route_type is not null
                                     order by 1) as route_types
                        from operator o left join feed_version fv on fv.operator_id = o.id and fv.active
                        order by o.slug collate "C"
                        """)
                .query((rs, row) -> new OperatorSummary(rs.getString("slug"), rs.getString("name"),
                        rs.getString("kind"), List.of((Integer[]) rs.getArray("route_types").getArray())))
                .list();
    }

    @Override
    public List<StopSummary> stops(String operatorSlug) {
        return jdbc.sql(STOPS.formatted(ACTIVE_VERSION, "", ""))
                .param("slug", operatorSlug)
                .query((rs, row) -> stopSummary(operatorSlug, rs))
                .list();
    }

    @Override
    public List<LineSummary> lines(String operatorSlug) {
        return jdbc.sql("""
                        select gtfs_id, short_name, long_name, route_type, color, text_color from route
                        where feed_version_id = %s order by gtfs_id collate "C"
                        """.formatted(ACTIVE_VERSION))
                .param("slug", operatorSlug)
                .query((rs, row) -> lineSummary(operatorSlug, rs))
                .list();
    }

    @Override
    public Optional<LineDetail> line(PublicId lineId) {
        return jdbc.sql("""
                        select gtfs_id, short_name, long_name, route_type, color, text_color from route
                        where feed_version_id = %s and gtfs_id = :route
                        """.formatted(ACTIVE_VERSION))
                .param("slug", lineId.operator())
                .param("route", lineId.localId())
                .query((rs, row) -> lineSummary(lineId.operator(), rs))
                .optional()
                .map(line -> new LineDetail(line, directions(lineId)));
    }

    private List<Direction> directions(PublicId lineId) {
        List<TripPattern> representatives = mostFrequentPatterns(tripPatterns(lineId));
        List<String> stopIds = representatives.stream().flatMap(pattern -> pattern.stopIds().stream())
                .distinct().toList();
        Map<String, StopSummary> stops = stopsById(lineId.operator(), stopIds);
        return representatives.stream()
                .map(pattern -> new Direction(pattern.directionId(), pattern.headsign(),
                        pattern.stopIds().stream().map(stops::get).toList(),
                        shapePoints(lineId.operator(), pattern.shapeId())))
                .toList();
    }

    /**
     * Per direction, the stop sequence run by most trips; a tie goes to the sequence holding the smallest trip id.
     * The representative is that sequence's smallest trip id. Result is ordered by direction id.
     */
    private static List<TripPattern> mostFrequentPatterns(List<TripPattern> trips) {
        Map<Integer, List<TripPattern>> byDirection = trips.stream()
                .collect(Collectors.groupingBy(TripPattern::directionId, TreeMap::new, Collectors.toList()));
        List<TripPattern> result = new ArrayList<>();
        byDirection.values().forEach(directionTrips -> directionTrips.stream()
                .collect(Collectors.groupingBy(TripPattern::stopIds))
                .values().stream()
                .map(group -> new Ranked(group.stream().min(Comparator.comparing(TripPattern::tripId))
                        .orElseThrow(), group.size()))
                .min(Comparator.comparing(Ranked::frequency, Comparator.reverseOrder())
                        .thenComparing(ranked -> ranked.pattern().tripId()))
                .ifPresent(ranked -> result.add(ranked.pattern())));
        return result;
    }

    private List<TripPattern> tripPatterns(PublicId lineId) {
        return jdbc.sql("""
                        select t.gtfs_id, coalesce(t.direction_id, 0) as direction_id, t.headsign, t.shape_gtfs_id,
                               array_agg(st.stop_gtfs_id order by st.stop_sequence) as stop_ids
                        from trip t
                        join stop_time st on st.feed_version_id = t.feed_version_id and st.trip_gtfs_id = t.gtfs_id
                        where t.feed_version_id = %s and t.route_gtfs_id = :route
                        group by t.feed_version_id, t.gtfs_id
                        """.formatted(ACTIVE_VERSION))
                .param("slug", lineId.operator())
                .param("route", lineId.localId())
                .query((rs, row) -> new TripPattern(rs.getString("gtfs_id"), rs.getInt("direction_id"),
                        rs.getString("headsign"), rs.getString("shape_gtfs_id"), strings(rs.getArray("stop_ids"))))
                .list();
    }

    private Map<String, StopSummary> stopsById(String operatorSlug, List<String> stopIds) {
        String[] ids = stopIds.toArray(String[]::new);
        return jdbc.sql(STOPS.formatted(ACTIVE_VERSION, "and st.stop_gtfs_id = any(:ids)",
                        "and s.gtfs_id = any(:ids)"))
                .param("slug", operatorSlug)
                .param("ids", ids)
                .query((rs, row) -> stopSummary(operatorSlug, rs))
                .list().stream()
                .collect(Collectors.toMap(stop -> stop.id().localId(), Function.identity()));
    }

    private List<GeoPoint> shapePoints(String operatorSlug, String shapeId) {
        return jdbc.sql("""
                        select st_y(p.geom) as lat, st_x(p.geom) as lon
                        from shape s cross join lateral st_dumppoints(s.path::geometry) p
                        where s.feed_version_id = %s and s.gtfs_id = :shape
                        order by p.path[1]
                        """.formatted(ACTIVE_VERSION))
                .param("slug", operatorSlug)
                .param("shape", shapeId)
                .query((rs, row) -> new GeoPoint(rs.getDouble("lat"), rs.getDouble("lon")))
                .list();
    }

    private static StopSummary stopSummary(String operatorSlug, ResultSet rs) throws SQLException {
        List<PublicId> lineIds = strings(rs.getArray("line_ids")).stream()
                .map(routeId -> new PublicId(operatorSlug, routeId)).toList();
        return new StopSummary(new PublicId(operatorSlug, rs.getString("gtfs_id")), rs.getString("name"),
                new GeoPoint(rs.getDouble("lat"), rs.getDouble("lon")), lineIds);
    }

    private static LineSummary lineSummary(String operatorSlug, ResultSet rs) throws SQLException {
        Integer routeType = rs.getObject("route_type", Integer.class);
        return new LineSummary(new PublicId(operatorSlug, rs.getString("gtfs_id")), rs.getString("short_name"),
                rs.getString("long_name"), routeType == null ? LineSummary.UNKNOWN_ROUTE_TYPE : routeType,
                rs.getString("color"), rs.getString("text_color"));
    }

    private static List<String> strings(Array array) throws SQLException {
        return Arrays.asList((String[]) array.getArray());
    }
}
