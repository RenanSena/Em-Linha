package pt.emlinha.network.internal;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import pt.emlinha.network.Source;
import pt.emlinha.network.SourceRegistry;
import pt.emlinha.network.SourceType;
import tools.jackson.databind.JsonNode;

/** Imports every enabled GTFS_STATIC source at startup and daily at 04:00 Lisbon time. */
@Component
class StaticFeedScheduler {

    private static final Logger log = LoggerFactory.getLogger(StaticFeedScheduler.class);
    private static final Duration TIMEOUT = Duration.ofSeconds(60);

    private final SourceRegistry sources;
    private final NetworkImporter importer;
    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(TIMEOUT)
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build();

    StaticFeedScheduler(SourceRegistry sources, NetworkImporter importer) {
        this.sources = sources;
        this.importer = importer;
    }

    @EventListener(ApplicationReadyEvent.class)
    void importOnStartup() {
        importAll();
    }

    @Scheduled(cron = "0 0 4 * * *", zone = "Europe/Lisbon")
    void importDaily() {
        importAll();
    }

    void importAll() {
        for (Source source : sources.enabled(SourceType.GTFS_STATIC)) {
            try {
                importSource(source);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                log.warn("GTFS import interrupted while processing source {}, stopping", source.slug());
                return;
            } catch (Exception e) {
                // Only our own messages are logged: those of other exceptions can quote the (key-bearing) URL.
                log.warn("GTFS import failed for source {}: {}", source.slug(),
                        e instanceof SafeMessageException ? e.getMessage() : e.getClass().getSimpleName());
            }
        }
    }

    private void importSource(Source source) throws IOException, InterruptedException {
        JsonNode url = source.config().path("url");
        JsonNode file = source.config().path("file");
        if (url.isMissingNode() == file.isMissingNode()) {
            throw new SafeMessageException("Exactly one of 'url' or 'file' must be configured");
        }
        if (!file.isMissingNode()) {
            Path path = Path.of(file.asString());
            if (Files.notExists(path)) {
                // Expected for hand-downloaded feeds that were not provided: one line, no stack trace.
                log.warn("GTFS file of source {} not found at {}, skipping import", source.slug(), path);
                return;
            }
            importer.importFeed(source, path);
            return;
        }
        Path temp = Files.createTempFile("gtfs-" + source.slug() + "-", ".zip");
        try {
            download(parse(url.asString()), temp);
            importer.importFeed(source, temp);
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    /** Host and path only: query strings may carry API keys. */
    private static String redact(URI uri) {
        return uri.getHost() + uri.getPath();
    }

    /** A malformed URL is rethrown without it: the parser's message quotes the input, which may hold a key. */
    private static URI parse(String url) {
        try {
            return URI.create(url);
        } catch (IllegalArgumentException e) {
            throw new SafeMessageException("Configured GTFS url is not a valid URI");
        }
    }

    /** Its message is built here, never from input, so it is safe to log. */
    private static final class SafeMessageException extends RuntimeException {

        SafeMessageException(String message) {
            super(message);
        }
    }

    private void download(URI url, Path target) throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder(url).timeout(TIMEOUT).GET().build();
        HttpResponse<Path> response = http.send(request, HttpResponse.BodyHandlers.ofFile(target));
        if (response.statusCode() != 200) {
            throw new SafeMessageException("Download of " + redact(url) + " returned HTTP " + response.statusCode());
        }
    }
}
