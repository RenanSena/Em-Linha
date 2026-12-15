package pt.emlinha.live.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.ApplicationContext;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;
import pt.emlinha.PostgisTestcontainer;
import pt.emlinha.ingestion.ArrivalEstimate;
import pt.emlinha.ingestion.ArrivalEstimatesReported;
import pt.emlinha.ingestion.PositionReport;
import pt.emlinha.ingestion.PositionsReported;
import pt.emlinha.live.LiveQueries;
import pt.emlinha.live.StopArrivals;
import pt.emlinha.live.VehicleState;
import pt.emlinha.network.GtfsZipFixture;
import pt.emlinha.network.Schedules;
import pt.emlinha.network.SourceRegistry;
import pt.emlinha.network.internal.NetworkImporterAccess;
import pt.emlinha.shared.Confidence;
import pt.emlinha.shared.GeoPoint;
import pt.emlinha.shared.PublicId;

@SpringBootTest
@Import({PostgisTestcontainer.class, LiveQueriesServiceIT.Config.class})
class LiveQueriesServiceIT {

    private static final String OPERATOR = "mobilis";
    private static final ZoneId FEED_ZONE = ZoneId.of("Europe/Lisbon");
    private static final PublicId LINE = new PublicId(OPERATOR, "r1");
    private static final PublicId STOP_B = new PublicId(OPERATOR, "b");
    /** 20 % of the way from stop a (39.740, -8.810) to stop b (39.745, -8.805). */
    private static final GeoPoint TWENTY_PERCENT_TO_B = new GeoPoint(39.741, -8.809);
    private static final GeoPoint BEFORE_B = new GeoPoint(39.742, -8.808);
    private static final GeoPoint AFTER_B = new GeoPoint(39.747, -8.803);

    @TestConfiguration(proxyBeanMethods = false)
    static class Config {

        @Bean
        @Primary
        MutableClock testClock() {
            return new MutableClock(Instant.now());
        }
    }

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
    private LiveRegistry registry;
    @Autowired
    private EstimatesStore estimatesStore;
    @Autowired
    private MutableClock clock;

    @TempDir
    Path dir;

    private LocalDate serviceDate;
    private long sourceId;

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
        sourceId = sources.bySlug("mobilis-fleet").orElseThrow().id();
        NetworkImporterAccess.importAndAwait(context, sources.bySlug("mobilis-gtfs").orElseThrow(), feed());
        serviceDate = LocalDate.now(FEED_ZONE);
        clock.set(at(8, 0, 0).plus(Duration.ofDays(1)));
        registry.sweep();
        estimatesStore.clear();
    }

    @Test
    void delayedVehicleGivesLiveArrivalAndPassageAfterStop() {
        clock.set(at(8, 3, 10));
        // Segment a-b is straight and the timetable is linear along it (a 08:00:00, b 08:05:00), so a point at
        // 20 % of it is scheduled at 08:01:00. Observed at 08:03:00, the bus is exactly 120 s late.
        publish(report("bus-1", TWENTY_PERCENT_TO_B, at(8, 3, 0)));
        await().atMost(Duration.ofSeconds(10)).untilAsserted(() ->
                assertThat(registry.byTrip(new PublicId(OPERATOR, "t1"), serviceDate)).isPresent());

        StopArrivals before = queries.arrivals(STOP_B, clock.instant());

        assertThat(before.arrivals()).singleElement().satisfies(view -> {
            assertThat(view.live()).isTrue();
            assertThat(view.delaySeconds()).isEqualTo(120);
            assertThat(view.expectedAt()).isEqualTo(at(8, 7, 0));
            assertThat(view.dataAgeSeconds()).isEqualTo(10L);
        });
        assertThat(before.lastPassages()).isEmpty();

        clock.set(at(8, 7, 10));
        publish(report("bus-1", AFTER_B, at(8, 7, 0)));
        await().atMost(Duration.ofSeconds(10)).untilAsserted(() ->
                assertThat(queries.arrivals(STOP_B, clock.instant()).lastPassages()).hasSize(1));

        StopArrivals after = queries.arrivals(STOP_B, clock.instant());
        assertThat(after.arrivals()).isEmpty();
        assertThat(after.lastPassages()).singleElement().satisfies(passage -> {
            assertThat(passage.lineId()).isEqualTo(LINE);
            assertThat(passage.delaySeconds()).isNotNull();
        });
        assertThat(queries.vehiclesOnLine(LINE)).extracting(VehicleState::vehicleId).contains("mobilis:bus-1");
        assertThat(queries.vehiclesInBox(-8.81, 39.74, -8.80, 39.75)).extracting(VehicleState::vehicleId)
                .contains("mobilis:bus-1");
    }

    @Test
    void explicitEstimateIsUsedThenIgnoredWhenStale() {
        clock.set(at(8, 4, 50));
        publishEstimates(at(8, 4, 40), Set.of(), List.of(
                new ArrivalEstimate("t1", serviceDate, 2, null, null, 200, false)));

        assertThat(queries.arrivals(STOP_B, clock.instant()).arrivals()).singleElement().satisfies(view -> {
            assertThat(view.live()).isTrue();
            assertThat(view.expectedAt()).isEqualTo(at(8, 5, 0).plusSeconds(200));
            assertThat(view.dataAgeSeconds()).isEqualTo(10L);
        });

        await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> assertThat(jdbc.sql("""
                select count(*) from event_publication
                where event_type like '%ArrivalEstimatesReported' and completion_date is null
                """).query(Long.class).single()).isZero());

        clock.set(at(8, 6, 40));
        assertThat(queries.arrivals(STOP_B, clock.instant()).arrivals()).singleElement()
                .satisfies(view -> assertThat(view.live()).isTrue());

        clock.set(at(8, 6, 41));
        assertThat(queries.arrivals(STOP_B, clock.instant()).arrivals()).isEmpty();
    }

    @Test
    void scheduledArrivalWhenNothingLive() {
        clock.set(at(8, 4, 0));

        assertThat(queries.arrivals(STOP_B, clock.instant()).arrivals()).singleElement().satisfies(view -> {
            assertThat(view.live()).isFalse();
            assertThat(view.expectedAt()).isEqualTo(at(8, 5, 0));
        });
    }

    private void publishEstimates(Instant feedTime, Set<String> cancelled, List<ArrivalEstimate> estimates) {
        ArrivalEstimatesReported event = new ArrivalEstimatesReported(sourceId, OPERATOR, feedTime, cancelled,
                estimates);
        transactions.executeWithoutResult(status -> publisher.publishEvent(event));
    }

    private void publish(PositionReport... reports) {
        PositionsReported event = new PositionsReported(sourceId, "mobilis-fleet", OPERATOR, new Confidence(0.8),
                clock.instant(), List.of(reports));
        transactions.executeWithoutResult(status -> publisher.publishEvent(event));
    }

    private PositionReport report(String vehicleRef, GeoPoint position, Instant observedAt) {
        return new PositionReport(vehicleRef, position, observedAt, "r1", "t1", serviceDate, null, null, null, null);
    }

    private Instant at(int hours, int minutes, int seconds) {
        return schedules.toInstant(OPERATOR, serviceDate, hours * 3600 + minutes * 60 + seconds);
    }

    /** Line r1 runs trip t1 along shape s0 through stops a, b and c at 08:00, 08:05 and 08:10. */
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
        tables.put("trips", "route_id,service_id,trip_id,shape_id,trip_headsign,direction_id\nr1,svc,t1,s0,Charlie,0\n");
        tables.put("stop_times", """
                trip_id,stop_id,stop_sequence,arrival_time,departure_time
                t1,a,1,08:00:00,08:00:00
                t1,b,2,08:05:00,08:05:00
                t1,c,3,08:10:00,08:10:00
                """);
        tables.put("calendar", """
                service_id,monday,tuesday,wednesday,thursday,friday,saturday,sunday,start_date,end_date
                svc,1,1,1,1,1,1,1,20260101,20991231
                """);
        return GtfsZipFixture.write(dir.resolve("mobilis.zip"), tables);
    }
}
