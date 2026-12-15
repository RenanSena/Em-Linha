package pt.emlinha.ingestion.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.HexFormat;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.event.ApplicationEvents;
import org.springframework.test.context.event.RecordApplicationEvents;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import pt.emlinha.PostgisTestcontainer;
import pt.emlinha.ingestion.PositionsReported;

@SpringBootTest
@AutoConfigureMockMvc
@RecordApplicationEvents
@Import(PostgisTestcontainer.class)
class IngestControllerIT {

    private static final String PATH = "/api/v1/ingest/positions";

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private JdbcClient jdbc;
    @Autowired
    private ApplicationEvents events;

    @BeforeEach
    void insertSources() {
        jdbc.sql("insert into operator (slug, name, kind) values ('op-ingest', 'Op', 'PRIVATE') on conflict do nothing")
                .update();
        upsertSource("fleet-ok", "FLEET_GPS", "key-ok", true);
        upsertSource("fleet-off", "FLEET_GPS", "key-off", false);
        upsertSource("rt-feed", "GTFS_RT", "key-rt", true);
    }

    @Test
    void validKeyAccepts202AndPublishesEvent() throws Exception {
        mockMvc.perform(push("key-ok", batch("v-valid", 38.72, -9.14)))
                .andExpect(status().isAccepted());

        var published = events.stream(PositionsReported.class).toList();
        assertThat(published).hasSize(1);
        PositionsReported event = published.getFirst();
        assertThat(event.sourceSlug()).isEqualTo("fleet-ok");
        assertThat(event.operatorSlug()).isEqualTo("op-ingest");
        assertThat(event.positions()).extracting("vehicleRef").containsExactly("v-valid");
    }

    @Test
    void allRejectedReportsStillAccept202WithoutEvent() throws Exception {
        mockMvc.perform(push("key-ok", batch("v-bad", 95.0, -9.14)))
                .andExpect(status().isAccepted());

        assertThat(events.stream(PositionsReported.class).count()).isZero();
    }

    @Test
    void missingOrWrongKeyIs401() throws Exception {
        mockMvc.perform(post(PATH).contentType(MediaType.APPLICATION_JSON).content(batch("v1", 38.7, -9.1)))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"));
        mockMvc.perform(push("wrong-key", batch("v1", 38.7, -9.1)))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"));
        assertThat(events.stream(PositionsReported.class).count()).isZero();
    }

    @Test
    void keyOfDisabledSourceIs401() throws Exception {
        mockMvc.perform(push("key-off", batch("v1", 38.7, -9.1)))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void keyOfNonPushSourceTypeIs401() throws Exception {
        mockMvc.perform(push("key-rt", batch("v1", 38.7, -9.1)))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void batchOver1000Is400() throws Exception {
        String reports = IntStream.range(0, 1001)
                .mapToObj(i -> report("v-" + i, 38.7, -9.1))
                .collect(Collectors.joining(","));

        mockMvc.perform(push("key-ok", "{\"positions\":[" + reports + "]}"))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"));
    }

    @Test
    void getEndpointsArePublic() throws Exception {
        int status = mockMvc.perform(get("/api/v1/operators")).andReturn().getResponse().getStatus();
        assertThat(status).isNotIn(401, 403);
    }

    @Test
    void unknownPathsAreDenied() throws Exception {
        int status = mockMvc.perform(delete("/api/v1/operators")).andReturn().getResponse().getStatus();
        assertThat(status).isIn(401, 403, 405);
    }

    private MockHttpServletRequestBuilder push(String key, String body) {
        return post(PATH).header("X-Api-Key", key).contentType(MediaType.APPLICATION_JSON).content(body);
    }

    private static String batch(String vehicle, double lat, double lon) {
        return "{\"positions\":[" + report(vehicle, lat, lon) + "]}";
    }

    private static String report(String vehicle, double lat, double lon) {
        return "{\"vehicleRef\":\"%s\",\"lat\":%s,\"lon\":%s,\"observedAt\":\"%s\"}"
                .formatted(vehicle, lat, lon, Instant.now());
    }

    private void upsertSource(String slug, String type, String key, boolean enabled) {
        jdbc.sql("""
                insert into source (operator_id, slug, type, trust, api_key_hash, enabled)
                values ((select id from operator where slug = 'op-ingest'), :slug, :type, 0.8, :hash, :enabled)
                on conflict (slug) do update set api_key_hash = :hash, enabled = :enabled
                """)
                .param("slug", slug).param("type", type).param("hash", sha256(key)).param("enabled", enabled)
                .update();
    }

    static String sha256(String value) {
        try {
            return HexFormat.of().formatHex(
                    MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
