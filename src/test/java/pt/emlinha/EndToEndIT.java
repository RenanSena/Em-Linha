package pt.emlinha;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.google.transit.realtime.GtfsRealtime.FeedEntity;
import com.google.transit.realtime.GtfsRealtime.FeedHeader;
import com.google.transit.realtime.GtfsRealtime.FeedMessage;
import com.google.transit.realtime.GtfsRealtime.Position;
import com.google.transit.realtime.GtfsRealtime.TripDescriptor;
import com.google.transit.realtime.GtfsRealtime.VehicleDescriptor;
import com.google.transit.realtime.GtfsRealtime.VehiclePosition;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import pt.emlinha.network.GtfsZipFixture;
import pt.emlinha.passenger.internal.SettableClock;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The whole pipeline on a real server, with no external network: a GTFS ZIP imported from a file, a GTFS-RT
 * feed served by a local HTTP server and polled by the application, REST and SSE reads, and the health
 * semantics of a silent source.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "emlinha.sse.ping-interval=1s")
@Import({PostgisTestcontainer.class, EndToEndIT.Config.class})
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class EndToEndIT {

    private static final ZoneId FEED_ZONE = ZoneId.of("Europe/Lisbon");
    private static final JsonMapper JSON = JsonMapper.builder().build();
    /** The (fixed) application time: 08:03:10 of today, Lisbon. Trip t1 leaves stop a at 08:00:00. */
    private static final Instant NOW = LocalDate.now(FEED_ZONE).atTime(8, 3, 10).atZone(FEED_ZONE).toInstant();
    /** 20 % of the way from stop a (39.740, -8.810) to stop b (39.745, -8.805). */
    private static final float LAT_20_PERCENT = 39.741f;
    private static final float LON_20_PERCENT = -8.809f;
    private static final Duration WAIT = Duration.ofSeconds(30);

    private static final Path DIR = createTempDir();
    private static final AtomicReference<byte[]> FEED = new AtomicReference<>(feed());
    private static final HttpServer RT_SERVER = startRealtimeServer();

    @TestConfiguration(proxyBeanMethods = false)
    static class Config {

        @Bean
        @Primary
        SettableClock testClock() {
            return new SettableClock(NOW);
        }
    }

    @DynamicPropertySource
    static void sources(DynamicPropertyRegistry registry) {
        Path zip = GtfsZipFixture.write(DIR.resolve("mobilis.zip"), gtfsTables());
        String operator = "emlinha.sources[%d].operator.";
        registry.add("emlinha.sources[0].slug", () -> "mobilis-gtfs");
        registry.add("emlinha.sources[0].type", () -> "GTFS_STATIC");
        registry.add("emlinha.sources[0].trust", () -> "1.0");
        registry.add("emlinha.sources[0].config.file", zip::toString);
        registry.add("emlinha.sources[1].slug", () -> "mobilis-rt");
        registry.add("emlinha.sources[1].type", () -> "GTFS_RT");
        registry.add("emlinha.sources[1].trust", () -> "0.9");
        registry.add("emlinha.sources[1].config.vehiclePositionsUrl",
                () -> "http://localhost:" + RT_SERVER.getAddress().getPort() + "/vehicles.pb");
        registry.add("emlinha.sources[1].config.intervalSeconds", () -> "1");
        registry.add("emlinha.sources[2].slug", () -> "dead-rt");
        registry.add("emlinha.sources[2].type", () -> "GTFS_RT");
        registry.add("emlinha.sources[2].trust", () -> "0.9");
        registry.add("emlinha.sources[2].config.vehiclePositionsUrl", () -> "http://localhost:1/dead.pb");
        registry.add("emlinha.sources[2].config.intervalSeconds", () -> "1");
        for (int i = 0; i < 3; i++) {
            registry.add(operator.formatted(i) + "slug", () -> "mobilis");
            registry.add(operator.formatted(i) + "name", () -> "MOBILIS");
            registry.add(operator.formatted(i) + "kind", () -> "PUBLIC");
        }
    }

    @AfterAll
    static void stopServer() {
        RT_SERVER.stop(0);
    }

    @LocalServerPort
    private int port;
    @Autowired
    private SettableClock clock;

    private final HttpClient client = HttpClient.newHttpClient();

    @Test
    @Order(1)
    void importedFeedIsPolledAndServedOverRestAndSse() throws Exception {
        await().atMost(WAIT).untilAsserted(() ->
                assertThat(getJson("/api/v1/networks/mobilis/lines").path(0).path("id").asString())
                        .isEqualTo("mobilis:r1"));
        List<String> sse = new CopyOnWriteArrayList<>();
        Thread reader = readStream("/api/v1/lines/mobilis:r1/vehicles/stream", sse);
        // Pings every second: once one arrives the subscription is registered.
        await().atMost(WAIT).until(() -> sse.contains(":ping"));

        FEED.set(feed(vehicleAtTwentyPercent()));

        await().atMost(WAIT).untilAsserted(() -> {
            JsonNode vehicles = getJson("/api/v1/lines/mobilis:r1/vehicles");
            assertThat(vehicles).hasSize(1);
            assertThat(vehicles.get(0).path("id").asString()).isEqualTo("mobilis:bus-1");
            assertThat(vehicles.get(0).path("ageSeconds").asInt()).isLessThan(60);
        });
        await().atMost(WAIT).untilAsserted(() -> {
            JsonNode arrivals = getJson("/api/v1/stops/mobilis:b/arrivals").path("arrivals");
            assertThat(arrivals).hasSize(1);
            assertThat(arrivals.get(0).path("status").asString()).isEqualTo("LIVE");
            assertThat(arrivals.get(0).path("delaySeconds").asInt()).isEqualTo(120);
        });
        await().atMost(WAIT).untilAsserted(() -> {
            assertThat(sse).contains("event:vehicle");
            assertThat(sse).anyMatch(line -> line.startsWith("data:") && line.contains("mobilis:bus-1"));
        });
        reader.interrupt();
    }

    @Test
    @Order(2)
    void silentSourceTurnsHealthDownButNeverLiveness() throws Exception {
        assertThat(status("/actuator/health")).isEqualTo(200);

        clock.set(NOW.plusSeconds(400));

        // dead-rt never delivered anything: past the 300 s limit the "sources" indicator is DOWN ...
        await().atMost(WAIT).untilAsserted(() -> assertThat(status("/actuator/health")).isEqualTo(503));
        // ... yet the probes the container healthcheck uses stay UP, so a silent upstream never restarts the app.
        assertThat(status("/actuator/health/liveness")).isEqualTo(200);
        assertThat(getJson("/actuator/health/liveness").path("status").asString()).isEqualTo("UP");
        assertThat(status("/actuator/health/readiness")).isEqualTo(200);
    }

    private Thread readStream(String path, List<String> lines) {
        Thread reader = new Thread(() -> {
            try {
                HttpResponse<Stream<String>> response = client.send(request(path, "text/event-stream"),
                        HttpResponse.BodyHandlers.ofLines());
                assertThat(response.statusCode()).isEqualTo(200);
                response.body().forEach(lines::add);
            } catch (Exception e) {
                // closing the client or interrupting ends the read
            }
        }, "e2e-sse-reader");
        reader.setDaemon(true);
        reader.start();
        return reader;
    }

    private JsonNode getJson(String path) throws Exception {
        return JSON.readTree(client.send(request(path, "application/json"),
                HttpResponse.BodyHandlers.ofString()).body());
    }

    private int status(String path) throws Exception {
        return client.send(request(path, "application/json"), HttpResponse.BodyHandlers.discarding()).statusCode();
    }

    private HttpRequest request(String path, String accept) {
        return HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).header("Accept", accept)
                .GET().build();
    }

    private static FeedEntity vehicleAtTwentyPercent() {
        // Observed at 08:03:00, when the timetable puts the bus at 08:01:00: exactly 120 s late.
        long observedAt = NOW.minusSeconds(10).getEpochSecond();
        return FeedEntity.newBuilder().setId("e1").setVehicle(VehiclePosition.newBuilder()
                .setTrip(TripDescriptor.newBuilder().setTripId("t1").setRouteId("r1"))
                .setVehicle(VehicleDescriptor.newBuilder().setId("bus-1"))
                .setPosition(Position.newBuilder().setLatitude(LAT_20_PERCENT).setLongitude(LON_20_PERCENT))
                .setTimestamp(observedAt)).build();
    }

    private static byte[] feed(FeedEntity... entities) {
        FeedMessage.Builder message = FeedMessage.newBuilder().setHeader(FeedHeader.newBuilder()
                .setGtfsRealtimeVersion("2.0").setTimestamp(NOW.getEpochSecond()));
        for (FeedEntity entity : entities) {
            message.addEntity(entity);
        }
        return message.build().toByteArray();
    }

    private static HttpServer startRealtimeServer() {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
            server.createContext("/vehicles.pb", exchange -> {
                byte[] body = FEED.get();
                exchange.sendResponseHeaders(200, body.length);
                exchange.getResponseBody().write(body);
                exchange.close();
            });
            server.start();
            return server;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static Path createTempDir() {
        try {
            return Files.createTempDirectory("em-linha-e2e");
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Line r1 runs trip t1 along shape s0 through stops a, b and c at 08:00, 08:05 and 08:10. */
    private static Map<String, String> gtfsTables() {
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
        return tables;
    }
}
