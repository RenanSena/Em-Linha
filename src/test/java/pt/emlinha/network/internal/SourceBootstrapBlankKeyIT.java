package pt.emlinha.network.internal;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import pt.emlinha.PostgisTestcontainer;

/** An unset secret (blank key hash) must never create a push source that no key can ever match or that matches "". */
@SpringBootTest(properties = {
        "emlinha.sources[0].slug=demo-push",
        "emlinha.sources[0].operator.slug=demo",
        "emlinha.sources[0].operator.name=Demo Fleet",
        "emlinha.sources[0].operator.kind=PRIVATE",
        "emlinha.sources[0].type=FLEET_GPS",
        "emlinha.sources[0].trust=0.8",
        "emlinha.sources[0].api-key-sha256=",
        "emlinha.sources[1].slug=demo-gtfs",
        "emlinha.sources[1].operator.slug=demo",
        "emlinha.sources[1].operator.name=Demo Fleet",
        "emlinha.sources[1].operator.kind=PRIVATE",
        "emlinha.sources[1].type=GTFS_STATIC",
        "emlinha.sources[1].trust=1.0",
        "emlinha.sources[1].config.url=http://localhost/none.zip"})
@Import(PostgisTestcontainer.class)
class SourceBootstrapBlankKeyIT {

    @Autowired
    private JdbcClient jdbc;

    @Test
    void fleetSourceWithBlankKeyHashIsSkippedAndOthersAreKept() {
        assertThat(jdbc.sql("select slug from source order by slug").query(String.class).list())
                .containsExactly("demo-gtfs");
    }
}
