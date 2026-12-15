package pt.emlinha.ingestion.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import pt.emlinha.PostgisTestcontainer;

/** Real server: container error dispatches to /error must not be turned into 401 by the security chain. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(PostgisTestcontainer.class)
class IngestErrorDispatchIT {

    @LocalServerPort
    private int port;
    @Autowired
    private JdbcClient jdbc;

    @BeforeEach
    void insertSource() {
        jdbc.sql("insert into operator (slug, name, kind) values ('op-err', 'Op', 'PRIVATE') on conflict do nothing")
                .update();
        jdbc.sql("""
                insert into source (operator_id, slug, type, trust, api_key_hash, enabled)
                values ((select id from operator where slug = 'op-err'), 'fleet-err', 'FLEET_GPS', 0.8, :hash, true)
                on conflict (slug) do update set api_key_hash = :hash, enabled = true
                """).param("hash", ApiKeyAuthenticationFilter.sha256Hex("key-err")).update();
    }

    @Test
    void validKeyWithMalformedJsonIs400Not401() throws Exception {
        assertThat(post("/api/v1/ingest/positions", "{not json").statusCode()).isEqualTo(400);
    }

    @Test
    void validKeyWithUnsupportedMediaTypeIs415Not401() throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/v1/ingest/positions"))
                .header("X-Api-Key", "key-err").header("Content-Type", "text/plain")
                .POST(HttpRequest.BodyPublishers.ofString("x")).build();
        int status = HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString()).statusCode();
        assertThat(status).isEqualTo(415);
    }

    private HttpResponse<String> post(String path, String body) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .header("X-Api-Key", "key-err").header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body)).build();
        return HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString());
    }
}
