package pt.emlinha.live.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import pt.emlinha.PostgisTestcontainer;

@SpringBootTest
@Import(PostgisTestcontainer.class)
class PartitionMaintenanceIT {

    @Autowired
    private JdbcClient jdbc;
    @Autowired
    private PartitionMaintenance maintenance;

    @Test
    void partitionsCreatedAheadAndOldOnesDropped() {
        LocalDate today = LocalDate.now(ZoneOffset.UTC);
        createPartition(today.minusDays(31));
        createPartition(today.minusDays(30));
        // Not in the managed name pattern: never dropped.
        jdbc.sql("""
                create table if not exists position_log_legacy partition of position_log
                for values from ('2000-01-01') to ('2000-01-02')
                """).update();

        maintenance.maintain();
        maintenance.maintain();

        assertThat(partitions()).doesNotContain(name(today.minusDays(31)))
                .contains(name(today.minusDays(30)), name(today), name(today.plusDays(1)), name(today.plusDays(2)),
                        "position_log_legacy");
        assertThat(partitionOf(today + "T00:00:00Z")).isEqualTo(name(today));
        assertThat(partitionOf(today + "T23:59:59.999Z")).isEqualTo(name(today));
        assertThat(partitionOf(today.plusDays(1) + "T00:00:00Z")).isEqualTo(name(today.plusDays(1)));
    }

    @Test
    void publicationsOlderThanRetentionArePurgedIncludingLegacyCompletedOnes() {
        jdbc.sql("delete from event_publication").update();
        insertPublication("old-incomplete", java.time.Duration.ofDays(8), false);
        insertPublication("recent-incomplete", java.time.Duration.ofDays(1), false);
        insertPublication("old-completed", java.time.Duration.ofDays(8), true);

        maintenance.maintain();

        assertThat(jdbc.sql("select listener_id from event_publication").query(String.class).list())
                .containsExactly("recent-incomplete");
    }

    private void insertPublication(String listener, java.time.Duration age, boolean completed) {
        java.time.Instant published = java.time.Instant.now().minus(age);
        jdbc.sql("""
                insert into event_publication (id, listener_id, event_type, serialized_event, publication_date,
                                               completion_date, status)
                values (:id, :listener, 'x.Event', '{}', :published, :completed, :status)
                """)
                .param("id", java.util.UUID.randomUUID())
                .param("listener", listener)
                .param("published", java.sql.Timestamp.from(published))
                .param("completed", completed ? java.sql.Timestamp.from(published) : null, java.sql.Types.TIMESTAMP)
                .param("status", completed ? "COMPLETED" : "FAILED")
                .update();
    }

    /** UTC day boundaries: the partition a row observed at the given instant lands in. */
    private String partitionOf(String observedAt) {
        return jdbc.sql("""
                insert into position_log (observed_at, location)
                values (cast(:at as timestamptz), ST_GeogFromText('SRID=4326;POINT(-8.8 39.7)'))
                returning tableoid::regclass::text
                """).param("at", observedAt).query(String.class).single();
    }

    private void createPartition(LocalDate day) {
        jdbc.sql("create table if not exists %s partition of position_log for values from ('%sT00:00:00Z') to ('%sT00:00:00Z')"
                .formatted(name(day), day, day.plusDays(1))).update();
    }

    private List<String> partitions() {
        return jdbc.sql("""
                select c.relname from pg_inherits i join pg_class c on c.oid = i.inhrelid
                where i.inhparent = 'position_log'::regclass
                """).query(String.class).list();
    }

    private static String name(LocalDate day) {
        return "position_log_" + day.format(DateTimeFormatter.BASIC_ISO_DATE);
    }
}
