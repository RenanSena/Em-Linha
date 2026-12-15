package pt.emlinha.network.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.slf4j.LoggerFactory;
import pt.emlinha.network.Source;
import pt.emlinha.network.SourceRegistry;
import pt.emlinha.network.SourceType;
import pt.emlinha.shared.Confidence;
import tools.jackson.databind.json.JsonMapper;

class StaticFeedSchedulerTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final ListAppender<ILoggingEvent> logs = new ListAppender<>();
    private final Logger schedulerLogger = (Logger) LoggerFactory.getLogger(StaticFeedScheduler.class);
    private final NetworkImporter importer = mock(NetworkImporter.class);

    @TempDir
    Path dir;

    @BeforeEach
    void captureLogs() {
        logs.start();
        schedulerLogger.addAppender(logs);
    }

    @AfterEach
    void releaseLogs() {
        schedulerLogger.detachAppender(logs);
    }

    @Test
    void missingFileLogsOneWarnWithoutStackTraceAndOtherSourcesStillImport() throws IOException {
        Path present = Files.createFile(dir.resolve("present.zip"));
        Source missing = fileSource(1, "cp-gtfs", dir.resolve("absent/gtfs.zip"));
        Source existing = fileSource(2, "other-gtfs", present);
        var scheduler = new StaticFeedScheduler(registryOf(missing, existing), importer);

        scheduler.importAll();

        verify(importer, never()).importFeed(any(), org.mockito.ArgumentMatchers.eq(dir.resolve("absent/gtfs.zip")));
        verify(importer).importFeed(existing, present);
        List<ILoggingEvent> warnings = logs.list.stream().filter(event -> event.getLevel() == Level.WARN).toList();
        assertThat(warnings).singleElement().satisfies(event -> {
            assertThat(event.getFormattedMessage()).contains("cp-gtfs").contains("not found");
            assertThat(event.getThrowableProxy()).isNull();
        });
    }

    @Test
    void malformedUrlNeverReachesTheLogs() {
        Source bad = new Source(3, "bad-url", "op-3", SourceType.GTFS_STATIC, new Confidence(1.0),
                JSON.createObjectNode().put("url", "http://exa mple.org/gtfs.zip?apikey=SECRET-KEY"));
        var scheduler = new StaticFeedScheduler(registryOf(bad), importer);

        scheduler.importAll();

        assertThat(logs.list).filteredOn(event -> event.getLevel() == Level.WARN).singleElement().satisfies(event -> {
            assertThat(event.getFormattedMessage()).contains("bad-url").doesNotContain("SECRET-KEY");
            assertThat(event.getThrowableProxy()).isNull();
        });
    }

    private static Source fileSource(long id, String slug, Path file) {
        return new Source(id, slug, "op-" + id, SourceType.GTFS_STATIC, new Confidence(1.0),
                JSON.createObjectNode().put("file", file.toString()));
    }

    private static SourceRegistry registryOf(Source... sources) {
        return new SourceRegistry() {
            @Override
            public List<Source> enabled(SourceType type) {
                return List.of(sources);
            }

            @Override
            public Optional<Source> bySlug(String slug) {
                return Optional.empty();
            }

            @Override
            public Optional<Source> byApiKeyHash(String sha256Hex) {
                return Optional.empty();
            }
        };
    }
}
