package pt.emlinha.live.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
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
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;
import pt.emlinha.PostgisTestcontainer;
import pt.emlinha.ingestion.PositionReport;
import pt.emlinha.ingestion.PositionsReported;
import pt.emlinha.live.StopPassageDetected;
import pt.emlinha.live.VehicleRemoved;
import pt.emlinha.live.VehicleState;
import pt.emlinha.live.VehicleStateChanged;
import pt.emlinha.network.GtfsZipFixture;
import pt.emlinha.network.Schedules;
import pt.emlinha.network.SourceRegistry;
import pt.emlinha.network.internal.NetworkImporterAccess;
import pt.emlinha.shared.Confidence;
import pt.emlinha.shared.GeoPoint;
import pt.emlinha.shared.PublicId;

@SpringBootTest
@Import({PostgisTestcontainer.class, LivePipelineIT.Config.class})
class LivePipelineIT {

    private static final String OPERATOR = "mobilis";
    private static final ZoneId FEED_ZONE = ZoneId.of("Europe/Lisbon");
    /** The in-memory consumer below throws for this vehicle. */
    private static final String FAILING_CONSUMER_VEHICLE = "mobilis:bus-boom";
    private static final PublicId LINE = new PublicId(OPERATOR, "r1");
    private static final PublicId TRIP = new PublicId(OPERATOR, "t1");
    /** On shape s0 between stops a and b, and between b and c. */
    private static final GeoPoint BEFORE_B = new GeoPoint(39.742, -8.808);
    private static final GeoPoint AFTER_B = new GeoPoint(39.747, -8.803);

    @TestConfiguration(proxyBeanMethods = false)
    static class Config {

        @Bean
        @Primary
        MutableClock testClock() {
            return new MutableClock(Instant.now());
        }

        @Bean
        EventCollector eventCollector() {
            return new EventCollector();
        }
    }

    /** Collects in-memory live events from any thread. */
    static class EventCollector {

        final List<Object> events = new CopyOnWriteArrayList<>();

        @EventListener
        void on(VehicleStateChanged event) {
            events.add(event);
            if (event.state().vehicleId().equals(FAILING_CONSUMER_VEHICLE)) {
                throw new IllegalStateException("consumer failure");
            }
        }

        @EventListener
        void on(StopPassageDetected event) {
            events.add(event);
        }

        @EventListener
        void on(VehicleRemoved event) {
            events.add(event);
        }

        <T> List<T> of(Class<T> type) {
            return events.stream().filter(type::isInstance).map(type::cast).toList();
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
    private LiveRegistry registry;
    @Autowired
    private StopPassageRepository passages;
    @Autowired
    private MutableClock clock;
    @Autowired
    private EventCollector collector;
    @Autowired
    private MeterRegistry meters;
    @Autowired
    private PartitionMaintenance maintenance;
    @Autowired
    private LivePipeline pipeline;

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
        // Empty the shared registry: every vehicle is stale a day later.
        clock.set(at(8, 0, 0).plus(Duration.ofDays(1)));
        registry.sweep();
        collector.events.clear();
    }

    @Test
    void positionsBecomeLiveStateAndHistory() {
        clock.set(at(8, 6, 10));

        publish(report("bus-1", BEFORE_B, at(8, 5, 30)), report("bus-1", AFTER_B, at(8, 6, 0)));

        await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> assertThat(registry.onLine(LINE))
                .filteredOn(state -> state.vehicleId().equals("mobilis:bus-1"))
                .singleElement()
                .satisfies(state -> {
                    assertThat(state.observedAt()).isEqualTo(at(8, 6, 0));
                    assertThat(state.delaySeconds()).isNotNull();
                    assertThat(state.tripId()).isEqualTo(TRIP);
                }));
        await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> {
            assertThat(positionLogRows("bus-1")).isEqualTo(2);
            assertThat(jdbc.sql("select count(*) from stop_passage where stop_gtfs_id = 'b' and route_gtfs_id = 'r1'")
                    .query(Long.class).single()).isEqualTo(1);
        });

        assertThat(collector.of(StopPassageDetected.class)).singleElement()
                .satisfies(passage -> assertThat(passage.stopGtfsId()).isEqualTo("b"));
        assertThat(collector.of(VehicleStateChanged.class)).hasSize(2);
        assertThat(registry.byTrip(TRIP, serviceDate)).hasValueSatisfying(
                state -> assertThat(state.vehicleId()).isEqualTo("mobilis:bus-1"));
        assertThat(registry.byTrip(TRIP, serviceDate.minusDays(1))).isEmpty();
        assertThat(registry.inBox(-8.81, 39.74, -8.80, 39.75)).extracting(VehicleState::vehicleId)
                .contains("mobilis:bus-1");
        assertThat(registry.inBox(-9.2, 38.7, -9.1, 38.8)).isEmpty();
        assertThat(passages.lastPassages(OPERATOR, "b", at(8, 0, 0))).singleElement().satisfies(passage -> {
            assertThat(passage.vehicleId()).isEqualTo("mobilis:bus-1");
            assertThat(passage.lineId()).isEqualTo(LINE);
            assertThat(passage.tripId()).isEqualTo(TRIP);
            assertThat(passage.serviceDate()).isEqualTo(serviceDate);
            assertThat(passage.delaySeconds()).isNotNull();
        });
        assertThat(passages.lastPassages(OPERATOR, "b", at(8, 7, 0))).isEmpty();
        assertNoPublicationRows();
    }

    @Test
    void sameVehicleRefFromSameSourceReusesVehicle() {
        clock.set(at(8, 6, 10));

        publish(report("bus-2", BEFORE_B, at(8, 5, 30)));
        publish(report("bus-2", AFTER_B, at(8, 6, 0)));

        await().atMost(Duration.ofSeconds(10)).untilAsserted(() ->
                assertThat(positionLogRows("bus-2")).isEqualTo(2));
        assertThat(jdbc.sql("select count(*) from vehicle_source_ref where external_ref = 'bus-2'")
                .query(Long.class).single()).isEqualTo(1);
        assertThat(jdbc.sql("""
                select count(*) from vehicle v join operator o on o.id = v.operator_id
                where o.slug = 'mobilis' and v.label = 'bus-2'
                """).query(Long.class).single()).isEqualTo(1);
    }

    @Test
    void olderReportThanLastObservationIsDropped() {
        clock.set(at(8, 6, 10));
        double droppedBefore = dropped();

        publish(report("bus-3", AFTER_B, at(8, 6, 0)));
        await().atMost(Duration.ofSeconds(10)).untilAsserted(() ->
                assertThat(positionLogRows("bus-3")).isEqualTo(1));
        publish(report("bus-3", BEFORE_B, at(8, 5, 30)));

        await().atMost(Duration.ofSeconds(10)).untilAsserted(() ->
                assertThat(dropped()).isEqualTo(droppedBefore + 1));
        assertThat(registry.onLine(LINE)).filteredOn(state -> state.vehicleId().equals("mobilis:bus-3"))
                .singleElement()
                .satisfies(state -> assertThat(state.observedAt()).isEqualTo(at(8, 6, 0)));
        assertThat(positionLogRows("bus-3")).isEqualTo(1);
        assertThat(collector.of(VehicleStateChanged.class)).hasSize(1);
    }

    @Test
    void sweeperRemovesStaleVehiclesAndPublishesRemoval() {
        clock.set(at(8, 5, 40));
        publish(report("bus-4", BEFORE_B, at(8, 5, 30)));
        await().atMost(Duration.ofSeconds(10)).untilAsserted(() ->
                assertThat(registry.onLine(LINE)).extracting(VehicleState::vehicleId).contains("mobilis:bus-4"));

        clock.set(at(8, 7, 29));
        registry.sweep();
        assertThat(registry.onLine(LINE)).extracting(VehicleState::vehicleId).contains("mobilis:bus-4");

        clock.set(at(8, 7, 31));
        registry.sweep();

        assertThat(registry.onLine(LINE)).extracting(VehicleState::vehicleId).doesNotContain("mobilis:bus-4");
        assertThat(collector.of(VehicleRemoved.class)).singleElement().satisfies(removed -> {
            assertThat(removed.vehicleId()).isEqualTo("mobilis:bus-4");
            assertThat(removed.lineId()).isEqualTo(LINE);
            assertThat(removed.lastPosition()).isEqualTo(BEFORE_B);
        });
    }

    @Test
    void persistenceFailureKeepsLiveStateAndIsCounted() {
        clock.set(at(8, 6, 10));
        double failuresBefore = count("emlinha.live.persist_failures");
        String partition = "position_log_"
                + LocalDate.ofInstant(at(8, 6, 0), ZoneOffset.UTC).format(DateTimeFormatter.BASIC_ISO_DATE);
        jdbc.sql("drop table " + partition).update();
        try {
            publish(report("bus-5", AFTER_B, at(8, 6, 0)));

            await().atMost(Duration.ofSeconds(10)).untilAsserted(() ->
                    assertThat(count("emlinha.live.persist_failures")).isEqualTo(failuresBefore + 1));
            assertThat(registry.onLine(LINE)).extracting(VehicleState::vehicleId).contains("mobilis:bus-5");
            assertThat(collector.of(VehicleStateChanged.class)).hasSize(1);
            assertNoPublicationRows();
        } finally {
            maintenance.maintain();
        }
        assertThat(positionLogRows("bus-5")).isZero();
    }

    @Test
    void publicationsOfEphemeralListenersLeaveNoRegistryRows() {
        clock.set(at(8, 6, 10));
        for (int i = 0; i < 5; i++) {
            publish(report("bus-reg" + i, AFTER_B, at(8, 6, 0)));
        }

        await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> {
            for (int i = 0; i < 5; i++) {
                assertThat(positionLogRows("bus-reg" + i)).isEqualTo(1);
            }
        });
        assertNoPublicationRows();
    }

    @Test
    void observationAlreadyOlderThanTheStaleLimitIsDroppedAsStale() {
        clock.set(at(8, 6, 10));
        double staleBefore = droppedFor("stale");

        publish(report("bus-old", AFTER_B, at(8, 6, 10).minusSeconds(121)));

        await().atMost(Duration.ofSeconds(10)).untilAsserted(() ->
                assertThat(droppedFor("stale")).isEqualTo(staleBefore + 1));
        assertThat(registry.onLine(LINE)).extracting(VehicleState::vehicleId).doesNotContain("mobilis:bus-old");
        assertThat(positionLogRows("bus-old")).isZero();
    }

    @Test
    void failingInMemoryConsumerDoesNotStopTheBatch() {
        clock.set(at(8, 6, 10));
        double failuresBefore = count("emlinha.live.listener_failures");

        publish(report("bus-boom", BEFORE_B, at(8, 5, 30)), report("bus-6", AFTER_B, at(8, 6, 0)));

        await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> {
            assertThat(positionLogRows("bus-boom")).isEqualTo(1);
            assertThat(positionLogRows("bus-6")).isEqualTo(1);
        });
        assertThat(count("emlinha.live.listener_failures")).isEqualTo(failuresBefore + 1);
        assertThat(registry.onLine(LINE)).extracting(VehicleState::vehicleId)
                .contains(FAILING_CONSUMER_VEHICLE, "mobilis:bus-6");
    }

    @Test
    void publisherIsNotBlockedWhileAllBatchPermitsAreTaken() throws InterruptedException {
        clock.set(at(8, 6, 10));
        pipeline.batchPermits().acquire(LivePipeline.MAX_CONCURRENT_BATCHES);
        try {
            long started = System.nanoTime();
            publish(report("bus-7", AFTER_B, at(8, 6, 0)));
            assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(5));

            // The bound holds: the batch waits for a permit.
            await().during(Duration.ofMillis(500)).atMost(Duration.ofSeconds(2)).untilAsserted(() ->
                    assertThat(registry.onLine(LINE)).extracting(VehicleState::vehicleId)
                            .doesNotContain("mobilis:bus-7"));
        } finally {
            pipeline.batchPermits().release(LivePipeline.MAX_CONCURRENT_BATCHES);
        }
        await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> {
            assertThat(registry.onLine(LINE)).extracting(VehicleState::vehicleId).contains("mobilis:bus-7");
            assertThat(positionLogRows("bus-7")).isEqualTo(1);
        });
        assertNoPublicationRows();
    }

    /** Ephemeral listeners are not tracked by the event registry: no row is ever written for them. */
    private void assertNoPublicationRows() {
        assertThat(jdbc.sql("""
                select count(*) from event_publication
                where event_type like '%PositionsReported' or event_type like '%ArrivalEstimatesReported'
                """).query(Long.class).single()).isZero();
    }

    private double count(String meter) {
        Counter counter = meters.find(meter).counter();
        return counter == null ? 0 : counter.count();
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

    private long positionLogRows(String vehicleRef) {
        return jdbc.sql("""
                select count(*) from position_log p join vehicle_source_ref r on r.vehicle_id = p.vehicle_id
                where r.external_ref = :ref
                """).param("ref", vehicleRef).query(Long.class).single();
    }

    private double droppedFor(String reason) {
        Counter counter = meters.find("emlinha.live.dropped").tag("reason", reason).counter();
        return counter == null ? 0 : counter.count();
    }

    private double dropped() {
        Counter counter = meters.find("emlinha.live.dropped").tag("reason", "out_of_order").counter();
        return counter == null ? 0 : counter.count();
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
