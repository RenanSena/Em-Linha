package pt.emlinha.passenger.internal;

import static org.awaitility.Awaitility.await;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.ApplicationContext;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.support.TransactionTemplate;
import pt.emlinha.PostgisTestcontainer;
import pt.emlinha.ingestion.PositionReport;
import pt.emlinha.ingestion.PositionsReported;
import pt.emlinha.live.LiveQueries;
import pt.emlinha.network.GtfsZipFixture;
import pt.emlinha.network.Schedules;
import pt.emlinha.network.SourceRegistry;
import pt.emlinha.network.internal.NetworkImporterAccess;
import pt.emlinha.shared.Confidence;
import pt.emlinha.shared.GeoPoint;
import pt.emlinha.shared.PolylineCodec;

@SpringBootTest
@AutoConfigureMockMvc
@Import({PostgisTestcontainer.class, PassengerApiIT.Config.class})
class PassengerApiIT {

    private static final String OPERATOR = "mobilis";
    private static final ZoneId FEED_ZONE = ZoneId.of("Europe/Lisbon");
    private static final GeoPoint TWENTY_PERCENT_TO_B = new GeoPoint(39.741, -8.809);

    @TestConfiguration(proxyBeanMethods = false)
    static class Config {

        @Bean
        @Primary
        SettableClock testClock() {
            return new SettableClock(Instant.now());
        }
    }

    @Autowired
    private MockMvc mvc;
    @Autowired
    private JdbcClient jdbc;
    @Autowired
    private SourceRegistry sources;
    @Autowired
    private ApplicationContext context;
    @Autowired
    private Schedules schedules;
    @Autowired
    private TransactionTemplate transactions;
    @Autowired
    private ApplicationEventPublisher publisher;
    @Autowired
    private LiveQueries queries;
    @Autowired
    private SettableClock clock;

    @TempDir
    Path dir;

    private LocalDate serviceDate;
    private long fleetSourceId;

    @BeforeEach
    void importFixture() {
        jdbc.sql("delete from stop_passage").update();
        jdbc.sql("delete from position_log").update();
        jdbc.sql("delete from vehicle_source_ref").update();
        jdbc.sql("delete from vehicle").update();
        jdbc.sql("delete from feed_version").update();
        jdbc.sql("delete from source").update();
        jdbc.sql("delete from operator").update();
        jdbc.sql("insert into operator (slug, name, kind) values ('mobilis', 'MOBILIS', 'PUBLIC')").update();
        jdbc.sql("""
                insert into source (operator_id, slug, type, trust, config)
                select id, s.slug, s.type, 0.9, '{}'::jsonb
                from operator, (values ('mobilis-gtfs', 'GTFS_STATIC'), ('mobilis-fleet', 'FLEET_GPS')) s (slug, type)
                where operator.slug = 'mobilis'
                """).update();
        fleetSourceId = sources.bySlug("mobilis-fleet").orElseThrow().id();
        NetworkImporterAccess.importAndAwait(context, sources.bySlug("mobilis-gtfs").orElseThrow(), feed());
        serviceDate = LocalDate.now(FEED_ZONE);
        clock.set(at(8, 0, 0).plus(Duration.ofDays(1)));
    }

    @Test
    void operatorsListed() throws Exception {
        mvc.perform(get("/api/v1/operators"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value(OPERATOR))
                .andExpect(jsonPath("$[0].name").value("MOBILIS"))
                .andExpect(jsonPath("$[0].kind").value("PUBLIC"));
    }

    @Test
    void linesOfNetworkListed() throws Exception {
        mvc.perform(get("/api/v1/networks/mobilis/lines"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value("mobilis:r1"))
                .andExpect(jsonPath("$[0].operatorId").value(OPERATOR))
                .andExpect(jsonPath("$[0].shortName").value("1"));
    }

    @Test
    void stopsOfNetworkIncludeLineIds() throws Exception {
        mvc.perform(get("/api/v1/networks/mobilis/stops"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(3))
                .andExpect(jsonPath("$[?(@.id=='mobilis:b')].lineIds[0]").value("mobilis:r1"))
                .andExpect(jsonPath("$[?(@.id=='mobilis:b')].name").value("Bravo"));
    }

    @Test
    void unknownOperatorIs404Problem() throws Exception {
        mvc.perform(get("/api/v1/networks/nobody/stops"))
                .andExpect(status().isNotFound())
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"));
        mvc.perform(get("/api/v1/networks/nobody/lines")).andExpect(status().isNotFound());
    }

    @Test
    void lineDetailHasEncodedShapePerDirection() throws Exception {
        String expectedShape = PolylineCodec.encode(List.of(
                new GeoPoint(39.740, -8.810), new GeoPoint(39.745, -8.805), new GeoPoint(39.750, -8.800)));

        mvc.perform(get("/api/v1/lines/mobilis:r1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.line.id").value("mobilis:r1"))
                .andExpect(jsonPath("$.directions.length()").value(1))
                .andExpect(jsonPath("$.directions[0].directionId").value(0))
                .andExpect(jsonPath("$.directions[0].headsign").value("Charlie Terminal"))
                .andExpect(jsonPath("$.directions[0].shape").value(expectedShape))
                .andExpect(jsonPath("$.directions[0].stops.length()").value(3));
    }

    @Test
    void unknownLineIs404Problem() throws Exception {
        mvc.perform(get("/api/v1/lines/mobilis:nope"))
                .andExpect(status().isNotFound())
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
                .andExpect(jsonPath("$.status").value(404));
        mvc.perform(get("/api/v1/lines/mobilis:nope/vehicles")).andExpect(status().isNotFound());
    }

    @Test
    void malformedIdIs400Problem() throws Exception {
        mvc.perform(get("/api/v1/lines/semdoispontos"))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
                .andExpect(jsonPath("$.detail").value("Invalid id format; expected operator:id"));
        mvc.perform(get("/api/v1/stops/mobilis:/arrivals")).andExpect(status().isBadRequest());
    }

    @Test
    void arrivalsMarkLiveAndScheduled() throws Exception {
        clock.set(at(8, 3, 10));
        publish(report("bus-1", TWENTY_PERCENT_TO_B, at(8, 3, 0), "t1"));
        awaitLiveVehicle();

        mvc.perform(get("/api/v1/stops/mobilis:b/arrivals"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.stopId").value("mobilis:b"))
                .andExpect(jsonPath("$.arrivals.length()").value(2))
                .andExpect(jsonPath("$.arrivals[0].status").value("LIVE"))
                .andExpect(jsonPath("$.arrivals[0].tripId").value("mobilis:t1"))
                .andExpect(jsonPath("$.arrivals[0].delaySeconds").value(120))
                .andExpect(jsonPath("$.arrivals[0].lineShortName").value("1"))
                .andExpect(jsonPath("$.arrivals[0].routeType").value(3))
                .andExpect(jsonPath("$.arrivals[0].destination").value("Charlie Terminal"))
                .andExpect(jsonPath("$.arrivals[1].status").value("SCHEDULED"))
                .andExpect(jsonPath("$.arrivals[1].tripId").value("mobilis:t2"))
                .andExpect(jsonPath("$.arrivals[1].delaySeconds").doesNotExist())
                .andExpect(jsonPath("$.arrivals[1].dataAgeSeconds").doesNotExist())
                .andExpect(result -> assertThat(result.getResponse().getContentAsString())
                        .doesNotContain("\"delaySeconds\":null", "\"dataAgeSeconds\":null"))
                .andExpect(jsonPath("$.arrivals[1].scheduledAt").isNotEmpty());
    }

    @Test
    void unknownStopIs404Problem() throws Exception {
        mvc.perform(get("/api/v1/stops/mobilis:zzz/arrivals"))
                .andExpect(status().isNotFound())
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"));
    }

    @Test
    void vehiclesInBboxIncludeVehiclesWithoutLine() throws Exception {
        clock.set(at(8, 3, 10));
        publish(report("bus-1", TWENTY_PERCENT_TO_B, at(8, 3, 0), "t1"),
                new PositionReport("loose", new GeoPoint(39.742, -8.808), at(8, 3, 5), null, null, null, null,
                        null, null, null));
        awaitLiveVehicle();
        await().atMost(Duration.ofSeconds(10)).untilAsserted(() ->
                assertThat(queries.vehiclesInBox(-8.81, 39.74, -8.80, 39.75)).hasSize(2));

        mvc.perform(get("/api/v1/vehicles").param("bbox", "-8.81,39.74,-8.80,39.75"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[?(@.id=='mobilis:loose')].lineId").isEmpty())
                .andExpect(jsonPath("$[?(@.id=='mobilis:loose')].ageSeconds").value(5))
                .andExpect(jsonPath("$[?(@.id=='mobilis:loose')].operatorId").value(OPERATOR))
                .andExpect(jsonPath("$[?(@.id=='mobilis:bus-1')].lineId").value("mobilis:r1"))
                .andExpect(jsonPath("$[?(@.id=='mobilis:bus-1')].ageSeconds").value(10))
                .andExpect(jsonPath("$[?(@.id=='mobilis:bus-1')].confidence").value(0.8));
    }

    @Test
    void vehiclesOfLineListed() throws Exception {
        clock.set(at(8, 3, 10));
        publish(report("bus-1", TWENTY_PERCENT_TO_B, at(8, 3, 0), "t1"));
        awaitLiveVehicle();

        mvc.perform(get("/api/v1/lines/mobilis:r1/vehicles"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].id").value("mobilis:bus-1"));
    }

    @Test
    void bboxTooLargeIs400() throws Exception {
        mvc.perform(get("/api/v1/vehicles").param("bbox", "-9,39,-8,40"))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"));
    }

    @Test
    void missingBboxIs400Problem() throws Exception {
        mvc.perform(get("/api/v1/vehicles"))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
                .andExpect(jsonPath("$.detail").value("Missing required parameter: bbox"));
    }

    @Test
    void journeysDelegateToSchedules() throws Exception {
        clock.set(at(7, 50, 0));

        mvc.perform(get("/api/v1/journeys").param("from", "mobilis:a").param("to", "mobilis:c"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].lineId").value("mobilis:r1"))
                .andExpect(jsonPath("$[0].destination").value("Charlie"))
                .andExpect(jsonPath("$[0].live").value(false));
        mvc.perform(get("/api/v1/journeys").param("from", "mobilis:a"))
                .andExpect(status().isOk());
        mvc.perform(get("/api/v1/journeys").param("from", "semdoispontos"))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"));
    }

    private void awaitLiveVehicle() {
        await().atMost(Duration.ofSeconds(10)).untilAsserted(() ->
                assertThat(queries.vehiclesInBox(-8.81, 39.74, -8.80, 39.75)).isNotEmpty());
    }

    private void publish(PositionReport... reports) {
        PositionsReported event = new PositionsReported(fleetSourceId, "mobilis-fleet", OPERATOR,
                new Confidence(0.8), clock.instant(), List.of(reports));
        transactions.executeWithoutResult(status -> publisher.publishEvent(event));
    }

    private PositionReport report(String vehicleRef, GeoPoint position, Instant observedAt, String trip) {
        return new PositionReport(vehicleRef, position, observedAt, "r1", trip, serviceDate, null, null, null, null);
    }

    private Instant at(int hours, int minutes, int seconds) {
        return schedules.toInstant(OPERATOR, serviceDate, hours * 3600 + minutes * 60 + seconds);
    }

    /** Line r1 runs t1 (live in the arrivals test) and t2 (timetable only) along shape s0 through a, b and c. */
    private Path feed() {
        Map<String, String> tables = new LinkedHashMap<>();
        tables.put("agency", "agency_id,agency_timezone\nx,Europe/Lisbon");
        tables.put("routes", "route_id,route_type,route_short_name\nr1,3,1\n");
        tables.put("stops", """
                stop_id,stop_name,stop_lat,stop_lon,location_type
                a,Alpha,39.740,-8.810,0
                b,Bravo,39.745,-8.805,0
                c,Charlie,39.750,-8.800,0
                """);
        tables.put("shapes", """
                shape_id,shape_pt_lat,shape_pt_lon,shape_pt_sequence
                s0,39.740,-8.810,1
                s0,39.745,-8.805,2
                s0,39.750,-8.800,3
                """);
        tables.put("trips", """
                route_id,service_id,trip_id,shape_id,trip_headsign,direction_id
                r1,svc,t1,s0,Charlie Terminal,0
                r1,svc,t2,s0,Charlie Terminal,0
                """);
        tables.put("stop_times", """
                trip_id,stop_id,stop_sequence,arrival_time,departure_time
                t1,a,1,08:00:00,08:00:00
                t1,b,2,08:05:00,08:05:00
                t1,c,3,08:10:00,08:10:00
                t2,a,1,08:10:00,08:10:00
                t2,b,2,08:15:00,08:15:00
                t2,c,3,08:20:00,08:20:00
                """);
        tables.put("calendar", """
                service_id,monday,tuesday,wednesday,thursday,friday,saturday,sunday,start_date,end_date
                svc,1,1,1,1,1,1,1,20260101,20991231
                """);
        return GtfsZipFixture.write(dir.resolve("mobilis.zip"), tables);
    }
}
