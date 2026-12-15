package pt.emlinha.network.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import pt.emlinha.PostgisTestcontainer;
import pt.emlinha.network.GtfsZipFixture;
import pt.emlinha.network.LineDetail;
import pt.emlinha.network.LineDetail.Direction;
import pt.emlinha.network.LineSummary;
import pt.emlinha.network.NetworkCatalog;
import pt.emlinha.network.OperatorSummary;
import pt.emlinha.network.Schedules;
import pt.emlinha.network.StopSummary;
import pt.emlinha.network.TripPlan;
import pt.emlinha.network.SourceRegistry;
import pt.emlinha.shared.GeoPoint;
import pt.emlinha.shared.PublicId;

@SpringBootTest
@Import(PostgisTestcontainer.class)
class SchedulesIndexIT {

    private static final String OPERATOR = "mobilis";

    @Autowired
    private JdbcClient jdbc;
    @Autowired
    private SourceRegistry registry;
    @Autowired
    private NetworkImporter importer;
    @Autowired
    private NetworkCatalog catalog;
    @Autowired
    private Schedules schedules;
    @Autowired
    private SchedulesIndex index;

    @TempDir
    Path dir;

    @BeforeEach
    void importFixture() throws Exception {
        // Vehicles created by the live pipeline reference sources and operators.
        jdbc.sql("delete from vehicle_source_ref").update();
        jdbc.sql("delete from vehicle").update();
        jdbc.sql("delete from feed_version").update();
        jdbc.sql("delete from source").update();
        jdbc.sql("delete from operator").update();
        jdbc.sql("insert into operator (slug, name, kind) values ('mobilis', 'MOBILIS', 'PUBLIC')").update();
        jdbc.sql("""
                insert into source (operator_id, slug, type, trust, config)
                select id, 'mobilis-gtfs', 'GTFS_STATIC', 0.9, '{}'::jsonb from operator where slug = 'mobilis'
                """).update();
        importer.importFeed(registry.bySlug("mobilis-gtfs").orElseThrow(), feed());
        long activated = jdbc.sql("select id from feed_version where active").query(Long.class).single();
        // Version ids are unique across tests, so a stale entry from an earlier import cannot satisfy this.
        await().atMost(Duration.ofSeconds(10)).untilAsserted(() ->
                assertThat(index.builtVersion(OPERATOR)).hasValue(activated));
    }

    /**
     * Route r1: direction 0 has two trips a-b-c (t1, t2) and one short trip a-b (t3); direction 1 has c-b-a.
     * Route r2 (tram) also calls at b.
     */
    private Path feed() {
        Map<String, String> tables = new LinkedHashMap<>();
        tables.put("agency", "agency_id,agency_timezone\nx,Europe/Madrid");
        tables.put("routes", """
                route_id,route_type,route_short_name,route_long_name,route_color,route_text_color
                r1,3,1,Leiria Circular,FF0000,FFFFFF
                r2,0,E,Tram,,
                """);
        tables.put("stops", """
                stop_id,stop_name,stop_lat,stop_lon,location_type
                a,Alpha,39.740,-8.810,0
                b,Bravo,39.745,-8.805,0
                c,Charlie,39.750,-8.800,0
                d,Delta,39.755,-8.795,0
                """);
        tables.put("shapes", """
                shape_id,shape_pt_lat,shape_pt_lon,shape_pt_sequence
                s0,39.740,-8.810,1
                s0,39.745,-8.805,2
                s0,39.750,-8.800,3
                s1,39.750,-8.800,1
                s1,39.745,-8.805,2
                s1,39.740,-8.810,3
                """);
        tables.put("trips", """
                route_id,service_id,trip_id,shape_id,trip_headsign,direction_id
                r1,svc,t1,s0,Charlie,0
                r1,svc,t2,s0,Charlie,0
                r1,svc,t3,,Bravo,0
                r1,svc,t4,s1,Alpha,1
                r2,svc,t5,,Delta,0
                """);
        tables.put("stop_times", """
                trip_id,stop_id,stop_sequence,arrival_time,departure_time
                t1,a,1,08:00:00,08:00:00
                t1,b,2,08:05:00,08:05:00
                t1,c,3,08:10:00,08:10:00
                t2,a,1,09:00:00,09:00:00
                t2,b,2,09:05:00,09:05:00
                t2,c,3,09:10:00,09:10:00
                t3,a,1,10:00:00,10:00:00
                t3,b,2,10:05:00,10:05:00
                t4,c,1,11:00:00,11:00:00
                t4,b,2,11:05:00,11:05:00
                t4,a,3,11:10:00,11:10:00
                t5,b,1,12:00:00,12:00:00
                t5,d,2,12:05:00,12:05:00
                """);
        tables.put("calendar", """
                service_id,monday,tuesday,wednesday,thursday,friday,saturday,sunday,start_date,end_date
                svc,1,1,1,1,1,1,1,20260101,20261231
                """);
        return GtfsZipFixture.write(dir.resolve("mobilis.zip"), tables);
    }

    private static PublicId id(String localId) {
        return new PublicId(OPERATOR, localId);
    }

    @Test
    void lineDetailHasDirectionsWithOrderedStopsAndShape() {
        LineDetail detail = catalog.line(id("r1")).orElseThrow();

        assertThat(detail.line()).isEqualTo(new LineSummary(id("r1"), "1", "Leiria Circular", 3, "FF0000", "FFFFFF"));
        assertThat(detail.directions()).extracting(Direction::directionId).containsExactly(0, 1);
        Direction outbound = detail.directions().getFirst();
        assertThat(outbound.headsign()).isEqualTo("Charlie");
        assertThat(outbound.stops()).extracting(StopSummary::id).containsExactly(id("a"), id("b"), id("c"));
        assertThat(outbound.shape()).containsExactly(new GeoPoint(39.740, -8.810), new GeoPoint(39.745, -8.805),
                new GeoPoint(39.750, -8.800));
        Direction inbound = detail.directions().getLast();
        assertThat(inbound.headsign()).isEqualTo("Alpha");
        assertThat(inbound.stops()).extracting(StopSummary::id).containsExactly(id("c"), id("b"), id("a"));
        assertThat(inbound.shape().getFirst()).isEqualTo(new GeoPoint(39.750, -8.800));
    }

    @Test
    void directionWithoutShapeFollowsItsStops() {
        Direction tram = catalog.line(id("r2")).orElseThrow().directions().getFirst();

        assertThat(tram.headsign()).isEqualTo("Delta");
        assertThat(tram.shape()).containsExactly(new GeoPoint(39.745, -8.805), new GeoPoint(39.755, -8.795));
    }

    @Test
    void unknownLineIsEmpty() {
        assertThat(catalog.line(id("nope"))).isEmpty();
        assertThat(catalog.line(new PublicId("nobody", "r1"))).isEmpty();
    }

    @Test
    void stopsListTheLinesCallingThere() {
        List<StopSummary> stops = catalog.stops(OPERATOR);

        assertThat(stops).extracting(StopSummary::id).containsExactly(id("a"), id("b"), id("c"), id("d"));
        StopSummary bravo = stops.get(1);
        assertThat(bravo.name()).isEqualTo("Bravo");
        assertThat(bravo.location()).isEqualTo(new GeoPoint(39.745, -8.805));
        assertThat(bravo.lineIds()).containsExactly(id("r1"), id("r2"));
        assertThat(stops.get(3).lineIds()).containsExactly(id("r2"));
        assertThat(catalog.stops("nobody")).isEmpty();
    }

    @Test
    void operatorsAndLines() {
        assertThat(catalog.operators())
                .containsExactly(new OperatorSummary(OPERATOR, "MOBILIS", "PUBLIC", List.of(0, 3)));
        assertThat(catalog.lines(OPERATOR)).extracting(LineSummary::id).containsExactly(id("r1"), id("r2"));
        assertThat(catalog.lines(OPERATOR).getLast().color()).isNull();
    }

    @Test
    void schedulesAreRebuiltAfterActivationInFeedTimezone() {
        TripPlan plan = schedules.trip(OPERATOR, "t1").orElseThrow();
        assertThat(plan.lineId()).isEqualTo(id("r1"));
        assertThat(plan.stops()).extracting(TripPlan.TripStop::stopGtfsId).containsExactly("a", "b", "c");
        assertThat(jdbc.sql("select timezone from feed_version where active").query(String.class).single())
                .isEqualTo("Europe/Madrid");
        // Madrid is UTC+1 in December: 08:00 local = 07:00Z.
        assertThat(schedules.toInstant(OPERATOR, LocalDate.of(2026, 12, 15), 8 * 3600))
                .isEqualTo(Instant.parse("2026-12-15T07:00:00Z"));
        assertThat(schedules.callsAt(id("b"), Instant.parse("2026-12-15T07:00:00Z"),
                Instant.parse("2026-12-15T07:30:00Z")))
                .singleElement()
                .satisfies(call -> assertThat(call.lastStopName()).isEqualTo("Charlie"));
        assertThat(schedules.trip("nobody", "t1")).isEmpty();
        assertThat(schedules.trip(OPERATOR, "nope")).isEmpty();
    }
}
