package pt.emlinha.network.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import pt.emlinha.PostgisTestcontainer;
import pt.emlinha.network.SourceRegistry;
import pt.emlinha.network.SourceType;
import pt.emlinha.network.internal.SourcesProperties.OperatorDefinition;
import pt.emlinha.network.internal.SourcesProperties.SourceDefinition;
import tools.jackson.databind.json.JsonMapper;

/** A source dropped from the configuration is disabled and its key stops authenticating. */
@SpringBootTest(properties = {
        "emlinha.sources[0].slug=fleet-a",
        "emlinha.sources[0].operator.slug=op",
        "emlinha.sources[0].operator.name=Op",
        "emlinha.sources[0].operator.kind=PRIVATE",
        "emlinha.sources[0].type=FLEET_GPS",
        "emlinha.sources[0].trust=0.8",
        "emlinha.sources[0].api-key-sha256=" + SourceBootstrapRemovalIT.HASH_A,
        "emlinha.sources[1].slug=fleet-b",
        "emlinha.sources[1].operator.slug=op",
        "emlinha.sources[1].operator.name=Op",
        "emlinha.sources[1].operator.kind=PRIVATE",
        "emlinha.sources[1].type=FLEET_GPS",
        "emlinha.sources[1].trust=0.8",
        "emlinha.sources[1].api-key-sha256=" + SourceBootstrapRemovalIT.HASH_B})
@Import(PostgisTestcontainer.class)
class SourceBootstrapRemovalIT {

    static final String HASH_A = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa";
    static final String HASH_B = "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb";

    @Autowired
    private JdbcClient jdbc;
    @Autowired
    private JsonMapper json;
    @Autowired
    private SourceRegistry registry;

    @Test
    void sourceRemovedFromConfigurationIsDisabledAndItsKeyRevoked() {
        bootstrapWith(fleet("fleet-a", HASH_A), fleet("fleet-b", HASH_B));
        assertThat(registry.byApiKeyHash(HASH_B)).isPresent();

        bootstrapWith(fleet("fleet-a", HASH_A));

        assertThat(registry.byApiKeyHash(HASH_A)).isPresent();
        assertThat(registry.byApiKeyHash(HASH_B)).isEmpty();
        assertThat(registry.enabled(SourceType.FLEET_GPS)).extracting(source -> source.slug())
                .containsExactly("fleet-a");
        assertThat(jdbc.sql("select enabled from source where slug = 'fleet-b'").query(Boolean.class).single())
                .isFalse();
        assertThat(jdbc.sql("select api_key_hash is null from source where slug = 'fleet-b'")
                .query(Boolean.class).single()).isTrue();
    }

    @Test
    void emptyConfigurationDisablesEverySource() {
        bootstrapWith(fleet("fleet-a", HASH_A), fleet("fleet-b", HASH_B));
        bootstrapWith();

        assertThat(jdbc.sql("select count(*) from source where enabled").query(Integer.class).single()).isZero();
        assertThat(registry.byApiKeyHash(HASH_A)).isEmpty();
    }

    private void bootstrapWith(SourceDefinition... sources) {
        new SourceBootstrap(new SourcesProperties(List.of(sources)), jdbc, json).upsertAll();
    }

    private static SourceDefinition fleet(String slug, String hash) {
        return new SourceDefinition(slug, new OperatorDefinition("op", "Op", "PRIVATE"), SourceType.FLEET_GPS, 0.8,
                Map.of(), hash);
    }
}
