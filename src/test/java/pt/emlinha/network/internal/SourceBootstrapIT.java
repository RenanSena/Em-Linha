package pt.emlinha.network.internal;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import pt.emlinha.PostgisTestcontainer;
import pt.emlinha.network.Source;
import pt.emlinha.network.SourceRegistry;
import pt.emlinha.network.SourceType;

@SpringBootTest(properties = {
        "emlinha.sources[0].slug=fleet-a",
        "emlinha.sources[0].operator.slug=op-a",
        "emlinha.sources[0].operator.name=Operator A",
        "emlinha.sources[0].operator.kind=PRIVATE",
        "emlinha.sources[0].type=FLEET_GPS",
        "emlinha.sources[0].trust=0.9",
        "emlinha.sources[0].api-key-sha256=6ca13d52ca70c883e0f0bb101e425a89e8624de51db2d2392593af6a84118090",
        "emlinha.sources[0].config.foo=bar",
        "emlinha.sources[1].slug=rt-a",
        "emlinha.sources[1].operator.slug=op-a",
        "emlinha.sources[1].operator.name=Operator A",
        "emlinha.sources[1].operator.kind=PRIVATE",
        "emlinha.sources[1].type=GTFS_RT",
        "emlinha.sources[1].trust=0.8",
        "emlinha.sources[1].config.url=http://localhost/rt.pb"})
@Import(PostgisTestcontainer.class)
class SourceBootstrapIT {

    @Autowired
    private JdbcClient jdbc;
    @Autowired
    private SourceBootstrap bootstrap;
    @Autowired
    private SourceRegistry registry;

    @Test
    void bootstrapUpsertsConfiguredSources() {
        bootstrap.upsertAll();
        bootstrap.upsertAll();

        assertThat(jdbc.sql("select count(*) from source").query(Integer.class).single()).isEqualTo(2);
        assertThat(jdbc.sql("select count(*) from operator").query(Integer.class).single()).isEqualTo(1);
    }

    @Test
    void registryReadsConfiguredSources() {
        Source fleet = registry.byApiKeyHash("6ca13d52ca70c883e0f0bb101e425a89e8624de51db2d2392593af6a84118090").orElseThrow();

        assertThat(fleet.slug()).isEqualTo("fleet-a");
        assertThat(fleet.operatorSlug()).isEqualTo("op-a");
        assertThat(fleet.type()).isEqualTo(SourceType.FLEET_GPS);
        assertThat(fleet.trust().value()).isEqualTo(0.9);
        assertThat(fleet.config().path("foo").asString()).isEqualTo("bar");
        assertThat(registry.enabled(SourceType.GTFS_RT)).extracting(Source::slug).containsExactly("rt-a");
    }
}
