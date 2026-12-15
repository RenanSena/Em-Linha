package pt.emlinha.network.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.reset;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.context.event.ApplicationEvents;
import org.springframework.test.context.event.RecordApplicationEvents;
import pt.emlinha.PostgisTestcontainer;
import pt.emlinha.network.GtfsZipFixture;
import pt.emlinha.network.NetworkVersionActivated;
import pt.emlinha.network.Source;
import pt.emlinha.network.SourceRegistry;

@SpringBootTest
@Import(PostgisTestcontainer.class)
@RecordApplicationEvents
@ExtendWith(OutputCaptureExtension.class)
class NetworkImporterIT {

    private static final String SLUG = "test-gtfs";

    @Autowired
    private JdbcClient jdbc;
    @Autowired
    private SourceRegistry registry;
    @Autowired
    private NetworkImporter importer;
    @Autowired
    private StaticFeedScheduler scheduler;
    @MockitoSpyBean
    private NetworkRepository repository;
    @Autowired
    private ApplicationEvents events;

    @TempDir
    Path dir;

    @BeforeEach
    void resetDatabase() {
        // Vehicles created by the live pipeline reference sources and operators.
        jdbc.sql("delete from vehicle_source_ref").update();
        jdbc.sql("delete from vehicle").update();
        jdbc.sql("delete from feed_version").update();
        jdbc.sql("delete from source").update();
        jdbc.sql("delete from operator").update();
        jdbc.sql("insert into operator (slug, name, kind) values ('op', 'Op', 'PUBLIC')").update();
    }

    private Source registerSource(String config) {
        jdbc.sql("""
                insert into source (operator_id, slug, type, trust, config)
                select id, :slug, 'GTFS_STATIC', 0.9, cast(:config as jsonb) from operator where slug = 'op'
                """).param("slug", SLUG).param("config", config).update();
        return registry.bySlug(SLUG).orElseThrow();
    }

    private Path feed(String name, String routeId) {
        Map<String, String> tables = new LinkedHashMap<>();
        tables.put("agency", "agency_id,agency_timezone\nx,Europe/Lisbon");
        tables.put("routes", "route_id,route_type,route_short_name,route_color\n" + routeId + ",3,L1,");
        tables.put("stops", "stop_id,stop_name,stop_lat,stop_lon,location_type\n"
                + "a,\"Stop \"\"A\"\"\",39.0,-9.00,0\n"
                + "b,B,39.0,-8.99,0\n");
        tables.put("shapes", """
                shape_id,shape_pt_lat,shape_pt_lon,shape_pt_sequence
                s1,39.0,-9.00,1
                s1,39.0,-8.99,2
                """);
        tables.put("trips", "route_id,service_id,trip_id,shape_id\n" + routeId + ",svc,t1,s1");
        tables.put("stop_times", """
                trip_id,stop_id,stop_sequence,arrival_time,departure_time
                t1,a,1,08:00:00,08:00:00
                t1,b,2,08:05:00,08:05:00
                """);
        tables.put("calendar", """
                service_id,monday,tuesday,wednesday,thursday,friday,saturday,sunday,start_date,end_date
                svc,1,1,1,1,1,0,0,20260101,20261231
                """);
        tables.put("calendar_dates", "service_id,date,exception_type\nsvc,20260501,2");
        return GtfsZipFixture.write(dir.resolve(name), tables);
    }

    private int count(String table) {
        return jdbc.sql("select count(*) from " + table).query(Integer.class).single();
    }

    @Test
    void importsAndActivatesNewVersion() throws Exception {
        Source source = registerSource("{}");

        importer.importFeed(source, feed("a.zip", "r1"));

        assertThat(jdbc.sql("select count(*) from feed_version where active").query(Integer.class).single())
                .isEqualTo(1);
        assertThat(count("route")).isEqualTo(1);
        assertThat(count("stop")).isEqualTo(2);
        assertThat(count("shape")).isEqualTo(1);
        assertThat(count("trip")).isEqualTo(1);
        assertThat(count("stop_time")).isEqualTo(2);
        assertThat(count("calendar")).isEqualTo(1);
        assertThat(count("calendar_date")).isEqualTo(1);
        assertThat(jdbc.sql("select count(*) from route where color is null").query(Integer.class).single())
                .isEqualTo(1);
        assertThat(jdbc.sql("select count(*) from stop where parent_station is null").query(Integer.class).single())
                .isEqualTo(2);
        assertThat(jdbc.sql("select name from stop where gtfs_id = 'a'").query(String.class).single())
                .isEqualTo("Stop \"A\"");
        assertThat(jdbc.sql("select st_x(location::geometry) from stop where gtfs_id = 'a'")
                .query(Double.class).single()).isEqualTo(-9.0);
        assertThat(jdbc.sql("select length_m from shape").query(Double.class).single()).isGreaterThan(800);
        long versionId = jdbc.sql("select id from feed_version").query(Long.class).single();
        assertThat(events.stream(NetworkVersionActivated.class))
                .containsExactly(new NetworkVersionActivated("op", versionId));
    }

    @Test
    void reimportOfSameDigestIsSkipped() throws Exception {
        Source source = registerSource("{}");
        Path zip = feed("a.zip", "r1");

        importer.importFeed(source, zip);
        importer.importFeed(source, zip);

        assertThat(count("feed_version")).isEqualTo(1);
        assertThat(events.stream(NetworkVersionActivated.class)).hasSize(1);
    }

    @Test
    void failedImportKeepsPreviousVersionActive(CapturedOutput output) throws Exception {
        Source source = registerSource("{}");
        importer.importFeed(source, feed("a.zip", "r1"));
        long activeBefore = jdbc.sql("select id from feed_version where active").query(Long.class).single();
        Path corrupt = Files.writeString(dir.resolve("broken.zip"), "this is not a zip");
        jdbc.sql("update source set config = cast(:c as jsonb)")
                .param("c", "{\"file\": \"" + corrupt.toString().replace("\\", "\\\\") + "\"}").update();

        scheduler.importAll();

        assertThat(jdbc.sql("select id from feed_version where active").query(Long.class).single())
                .isEqualTo(activeBefore);
        assertThat(events.stream(NetworkVersionActivated.class)).hasSize(1);
        assertThat(output.getOut()).containsPattern("WARN.*GTFS import failed for source " + SLUG);
    }

    @Test
    void failureInsideTransactionRollsBackAndKeepsPreviousVersion() throws Exception {
        Source source = registerSource("{}");
        importer.importFeed(source, feed("a.zip", "r1"));
        long activeBefore = jdbc.sql("select id from feed_version where active").query(Long.class).single();
        doThrow(new IllegalStateException("boom")).when(repository).activateAndDropOthers(anyString(), anyLong());

        try {
            assertThatThrownBy(() -> importer.importFeed(source, feed("b.zip", "r2")))
                    .isInstanceOf(IllegalStateException.class);
        } finally {
            reset(repository);
        }

        assertThat(jdbc.sql("select id from feed_version where active").query(Long.class).single())
                .isEqualTo(activeBefore);
        assertThat(count("feed_version")).isEqualTo(1);
        assertThat(jdbc.sql("select gtfs_id from route").query(String.class).single()).isEqualTo("r1");
        assertThat(events.stream(NetworkVersionActivated.class)).hasSize(1);
    }

    @Test
    void activationIsAtomic() throws Exception {
        Source source = registerSource("{}");
        importer.importFeed(source, feed("a.zip", "r1"));
        long first = jdbc.sql("select id from feed_version").query(Long.class).single();

        importer.importFeed(source, feed("b.zip", "r2"));

        assertThat(count("feed_version")).isEqualTo(1);
        long second = jdbc.sql("select id from feed_version where active").query(Long.class).single();
        assertThat(second).isNotEqualTo(first);
        assertThat(jdbc.sql("select gtfs_id from route").query(String.class).single()).isEqualTo("r2");
        assertThat(events.stream(NetworkVersionActivated.class)).hasSize(2);
    }
}
