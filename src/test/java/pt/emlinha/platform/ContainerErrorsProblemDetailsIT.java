package pt.emlinha.platform;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.security.MessageDigest;
import java.util.HexFormat;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import pt.emlinha.PostgisTestcontainer;

/** Framework-level failures (405, 415, bad JSON, unknown path) are RFC 9457 problems too, not Boot's error JSON. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(PostgisTestcontainer.class)
class ContainerErrorsProblemDetailsIT {

    private static final String PROBLEM_JSON = "application/problem+json";

    @LocalServerPort
    private int port;
    @Autowired
    private JdbcClient jdbc;

    @BeforeEach
    void insertSource() throws Exception {
        jdbc.sql("insert into operator (slug, name, kind) values ('op-pd', 'Op', 'PRIVATE') on conflict do nothing")
                .update();
        String hash = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest("key-pd".getBytes()));
        jdbc.sql("""
                insert into source (operator_id, slug, type, trust, api_key_hash, enabled)
                values ((select id from operator where slug = 'op-pd'), 'fleet-pd', 'FLEET_GPS', 0.8, :hash, true)
                on conflict (slug) do update set api_key_hash = :hash, enabled = true
                """).param("hash", hash).update();
    }

    @Test
    void methodNotAllowedIsAProblem() throws Exception {
        HttpResponse<String> response = send(builder("/api/v1/ingest/positions").GET().build());

        assertProblem(response, 405);
    }

    @Test
    void unknownApiPathIsAProblem() throws Exception {
        HttpResponse<String> response = send(builder("/api/v1/nope").GET().build());

        assertProblem(response, 404);
    }

    @Test
    void malformedJsonIsAProblem() throws Exception {
        HttpResponse<String> response = send(builder("/api/v1/ingest/positions")
                .header("X-Api-Key", "key-pd").header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString("{not json")).build());

        assertProblem(response, 400);
        assertThat(response.body()).doesNotContain("not json").doesNotContain("Exception");
    }

    @Test
    void unsupportedMediaTypeIsAProblem() throws Exception {
        HttpResponse<String> response = send(builder("/api/v1/ingest/positions")
                .header("X-Api-Key", "key-pd").header("Content-Type", "text/plain")
                .POST(HttpRequest.BodyPublishers.ofString("x")).build());

        assertProblem(response, 415);
    }

    private static void assertProblem(HttpResponse<String> response, int status) {
        assertThat(response.statusCode()).isEqualTo(status);
        assertThat(response.headers().firstValue("Content-Type").orElse("")).startsWith(PROBLEM_JSON);
        assertThat(response.body()).contains("\"status\":" + status);
    }

    private HttpRequest.Builder builder(String path) {
        return HttpRequest.newBuilder(URI.create("http://localhost:" + port + path));
    }

    private static HttpResponse<String> send(HttpRequest request) throws Exception {
        return HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString());
    }
}
