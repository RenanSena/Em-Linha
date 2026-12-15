package pt.emlinha.live.internal;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Keeps one {@code position_log_YYYYMMDD} partition per UTC day, covering [day 00:00Z, next day 00:00Z), from
 * today to {@link #DAYS_AHEAD} days ahead, and drops those whose upper bound is older than {@link #RETENTION}.
 * Also purges stale event registry rows. Runs once all singletons, Flyway included, are initialized and before the web server and pollers start, so the
 * first positions always find their partition; then daily.
 */
@Component
class PartitionMaintenance implements SmartInitializingSingleton {

    private static final Logger log = LoggerFactory.getLogger(PartitionMaintenance.class);

    static final int DAYS_AHEAD = 2;
    static final Duration RETENTION = Duration.ofDays(30);
    /** Failed publications of durable listeners older than this are discarded: nobody resubmits them. */
    static final Duration PUBLICATION_RETENTION = Duration.ofDays(7);
    private static final String PREFIX = "position_log_";
    private static final Pattern MANAGED_NAME = Pattern.compile("position_log_(\\d{8})");

    private final JdbcClient jdbc;
    private final Clock clock;

    PartitionMaintenance(JdbcClient jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    @Override
    public void afterSingletonsInstantiated() {
        maintain();
    }

    @Scheduled(cron = "0 10 0 * * *", zone = "UTC")
    void scheduledMaintenance() {
        try {
            maintain();
        } catch (RuntimeException e) {
            log.warn("position_log partition maintenance failed: {}", e.toString());
        }
    }

    void maintain() {
        Instant now = clock.instant();
        LocalDate today = LocalDate.ofInstant(now, ZoneOffset.UTC);
        for (int offset = 0; offset <= DAYS_AHEAD; offset++) {
            create(today.plusDays(offset));
        }
        Instant oldestKept = now.minus(RETENTION);
        for (String table : existingPartitions()) {
            managedDay(table)
                    .filter(day -> startOf(day.plusDays(1)).isBefore(oldestKept))
                    .ifPresent(this::drop);
        }
        purgeStalePublications(now);
    }

    /**
     * Deletes event registry rows older than {@link #PUBLICATION_RETENTION}. With completion mode {@code delete}
     * only failed publications remain; Modulith has no purge API for those (only for completed or abandoned ones),
     * so this is a plain delete. It also clears completed rows left over from the former {@code update} mode.
     */
    private void purgeStalePublications(Instant now) {
        int purged = jdbc.sql("delete from event_publication where publication_date < :cutoff")
                .param("cutoff", java.sql.Timestamp.from(now.minus(PUBLICATION_RETENTION))).update();
        if (purged > 0) {
            log.info("Purged {} stale event publications", purged);
        }
    }

    /**
     * Start of the oldest day whose partition a maintenance run at {@code now} keeps: the day of {@code now} minus
     * {@link #RETENTION}. Its upper bound is a day later, so it is not yet older than the retention.
     */
    static Instant windowStart(Instant now) {
        return startOf(LocalDate.ofInstant(now, ZoneOffset.UTC).minusDays(RETENTION.toDays()));
    }

    /**
     * End (exclusive) of the partitions guaranteed to exist at {@code now}: today and tomorrow. The last one ahead is
     * only created by today's run at 00:10 UTC, so it is excluded.
     */
    static Instant windowEnd(Instant now) {
        return startOf(LocalDate.ofInstant(now, ZoneOffset.UTC).plusDays(DAYS_AHEAD));
    }

    private void create(LocalDate day) {
        // Every interpolated value is derived from a LocalDate, never from external input.
        jdbc.sql("create table if not exists %s partition of position_log for values from ('%s') to ('%s')"
                .formatted(tableName(day), startOf(day), startOf(day.plusDays(1)))).update();
    }

    private void drop(LocalDate day) {
        jdbc.sql("drop table if exists %s".formatted(tableName(day))).update();
        log.info("Dropped position_log partition {}", tableName(day));
    }

    private List<String> existingPartitions() {
        return jdbc.sql("""
                select c.relname from pg_inherits i join pg_class c on c.oid = i.inhrelid
                where i.inhparent = 'position_log'::regclass
                """).query(String.class).list();
    }

    /** The day of a partition named exactly {@code position_log_YYYYMMDD} with a valid date; others are skipped. */
    private static Optional<LocalDate> managedDay(String table) {
        Matcher matcher = MANAGED_NAME.matcher(table);
        if (!matcher.matches()) {
            return Optional.empty();
        }
        try {
            return Optional.of(LocalDate.parse(matcher.group(1), DateTimeFormatter.BASIC_ISO_DATE));
        } catch (DateTimeParseException e) {
            return Optional.empty();
        }
    }

    private static String tableName(LocalDate day) {
        String name = PREFIX + day.format(DateTimeFormatter.BASIC_ISO_DATE);
        if (!MANAGED_NAME.matcher(name).matches()) {
            throw new IllegalArgumentException("Unexpected partition name: " + name);
        }
        return name;
    }

    private static Instant startOf(LocalDate day) {
        return day.atStartOfDay(ZoneOffset.UTC).toInstant();
    }
}
