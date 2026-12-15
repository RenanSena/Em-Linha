package pt.emlinha;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;

@SpringBootTest
@Import(PostgisTestcontainer.class)
class SchemaMigrationTest {

    private static final List<String> EXPECTED_TABLES = List.of(
            "operator", "source", "feed_version", "route", "stop", "shape", "trip",
            "stop_time", "calendar", "calendar_date", "vehicle", "vehicle_source_ref",
            "position_log", "stop_passage", "event_publication");

    @Autowired
    private JdbcClient jdbc;

    @Test
    void createsAllTables() {
        List<String> tables = jdbc.sql(
                        "select table_name from information_schema.tables where table_schema = 'public'")
                .query(String.class)
                .list();

        assertThat(tables).containsAll(EXPECTED_TABLES);
    }

    @Test
    void positionLogIsPartitioned() {
        String relkind = jdbc.sql("select relkind::text from pg_class where relname = 'position_log'")
                .query(String.class)
                .single();

        assertThat(relkind).isEqualTo("p");
    }
}
