package pt.emlinha.network.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.time.Duration;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.simple.JdbcClient;
import pt.emlinha.network.Source;

/** Lets tests of other modules import a GTFS fixture and wait until its schedules are indexed. */
public final class NetworkImporterAccess {

    private NetworkImporterAccess() {
    }

    /** Returns the id of the activated feed version once the schedules index was built from it. */
    public static long importAndAwait(ApplicationContext context, Source source, Path zip) {
        try {
            context.getBean(NetworkImporter.class).importFeed(source, zip);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        long activated = context.getBean(JdbcClient.class)
                .sql("select id from feed_version where active and source_id = :source")
                .param("source", source.id()).query(Long.class).single();
        SchedulesIndex index = context.getBean(SchedulesIndex.class);
        await().atMost(Duration.ofSeconds(10)).untilAsserted(() ->
                assertThat(index.builtVersion(source.operatorSlug())).hasValue(activated));
        return activated;
    }
}
