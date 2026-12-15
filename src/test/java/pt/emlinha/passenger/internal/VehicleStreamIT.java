package pt.emlinha.passenger.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.ApplicationContext;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import pt.emlinha.PostgisTestcontainer;
import pt.emlinha.live.VehicleState;
import pt.emlinha.live.VehicleStateChanged;
import pt.emlinha.network.GtfsZipFixture;
import pt.emlinha.network.SourceRegistry;
import pt.emlinha.network.internal.NetworkImporterAccess;
import pt.emlinha.shared.Confidence;
import pt.emlinha.shared.GeoPoint;
import pt.emlinha.shared.PublicId;

/** Real server: SSE over servlet async dispatch, security, validation problems and cleanup on disconnect. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "emlinha.sse.ping-interval=1s")
@Import(PostgisTestcontainer.class)
class VehicleStreamIT {

    private static final String LINE = "mobilis:r1";
    private static final String BOX = "-8.81,39.74,-8.80,39.75";

    @LocalServerPort
    private int port;
    @Autowired
    private JdbcClient jdbc;
    @Autowired
    private SourceRegistry sources;
    @Autowired
    private ApplicationContext context;
    @Autowired
    private ApplicationEventPublisher publisher;
    @Autowired
    private VehicleStreamHub hub;

    @TempDir
    Path dir;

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
                select id, 'mobilis-gtfs', 'GTFS_STATIC', 0.9, '{}'::jsonb from operator where slug = 'mobilis'
                """).update();
        NetworkImporterAccess.importAndAwait(context, sources.bySlug("mobilis-gtfs").orElseThrow(), feed());
    }

    @Test
    void lineStreamDeliversVehicleEventAndCleansUpOnDisconnect() throws Exception {
        List<String> lines = new CopyOnWriteArrayList<>();
        HttpClient client = HttpClient.newHttpClient();
        Thread reader = readStream(client, "/api/v1/lines/" + LINE + "/vehicles/stream", lines);
        await().atMost(Duration.ofSeconds(10)).until(() -> hub.subscriptionCount() == 1);

        publisher.publishEvent(new VehicleStateChanged(state("bus-1", new GeoPoint(39.745, -8.805))));

        await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> {
            assertThat(lines).contains("event:vehicle");
            assertThat(lines).anyMatch(line -> line.startsWith("data:") && line.contains("mobilis:bus-1"));
        });

        client.shutdownNow();
        reader.interrupt();
        await().atMost(Duration.ofSeconds(20)).until(() -> hub.subscriptionCount() == 0);
    }

    @Test
    void bboxStreamDeliversVehicleInsideOnly() throws Exception {
        List<String> lines = new CopyOnWriteArrayList<>();
        HttpClient client = HttpClient.newHttpClient();
        Thread reader = readStream(client, "/api/v1/vehicles/stream?bbox=" + BOX, lines);
        await().atMost(Duration.ofSeconds(10)).until(() -> hub.subscriptionCount() == 1);

        publisher.publishEvent(new VehicleStateChanged(state("far", new GeoPoint(39.9, -8.1))));
        publisher.publishEvent(new VehicleStateChanged(state("near", new GeoPoint(39.745, -8.805))));

        await().atMost(Duration.ofSeconds(10)).untilAsserted(() ->
                assertThat(lines).anyMatch(line -> line.startsWith("data:") && line.contains("mobilis:near")));
        assertThat(lines).noneMatch(line -> line.contains("mobilis:far"));

        client.shutdownNow();
        reader.interrupt();
        await().atMost(Duration.ofSeconds(20)).until(() -> hub.subscriptionCount() == 0);
    }

    @Test
    void oversizedBboxIs400Problem() throws Exception {
        HttpResponse<String> response = get("/api/v1/vehicles/stream?bbox=-9,39,-8,40");

        assertThat(response.statusCode()).isEqualTo(400);
        assertThat(response.headers().firstValue("Content-Type").orElse("")).contains("application/problem+json");
    }

    @Test
    void unknownLineIs404Problem() throws Exception {
        HttpResponse<String> response = get("/api/v1/lines/mobilis:nope/vehicles/stream");

        assertThat(response.statusCode()).isEqualTo(404);
        assertThat(response.headers().firstValue("Content-Type").orElse("")).contains("application/problem+json");
        assertThat(hub.subscriptionCount()).isZero();
    }

    private HttpResponse<String> get(String path) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .header("Accept", "text/event-stream").GET().build();
        return HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString());
    }

    private Thread readStream(HttpClient client, String path, List<String> lines) {
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .header("Accept", "text/event-stream").GET().build();
        Thread reader = new Thread(() -> {
            try {
                HttpResponse<Stream<String>> response = client.send(request, HttpResponse.BodyHandlers.ofLines());
                assertThat(response.statusCode()).isEqualTo(200);
                response.body().forEach(lines::add);
            } catch (Exception e) {
                // closing the client ends the read
            }
        }, "sse-reader");
        reader.setDaemon(true);
        reader.start();
        return reader;
    }

    private static VehicleState state(String vehicleRef, GeoPoint position) {
        return new VehicleState("mobilis:" + vehicleRef, "mobilis", new PublicId("mobilis", "r1"), null, null,
                position, null, Instant.now(), new Confidence(0.8), null, null, null, 1L);
    }

    private Path feed() {
        Map<String, String> tables = new LinkedHashMap<>();
        tables.put("agency", "agency_id,agency_timezone\nx,Europe/Lisbon");
        tables.put("routes", "route_id,route_type,route_short_name\nr1,3,1\n");
        tables.put("stops", """
                stop_id,stop_name,stop_lat,stop_lon,location_type
                a,Alpha,39.740,-8.810,0
                b,Bravo,39.745,-8.805,0
                """);
        tables.put("trips", "route_id,service_id,trip_id,trip_headsign,direction_id\nr1,svc,t1,Bravo,0\n");
        tables.put("stop_times", """
                trip_id,stop_id,stop_sequence,arrival_time,departure_time
                t1,a,1,08:00:00,08:00:00
                t1,b,2,08:05:00,08:05:00
                """);
        tables.put("calendar", """
                service_id,monday,tuesday,wednesday,thursday,friday,saturday,sunday,start_date,end_date
                svc,1,1,1,1,1,1,1,20260101,20991231
                """);
        return GtfsZipFixture.write(dir.resolve("mobilis.zip"), tables);
    }
}
