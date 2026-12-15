package pt.emlinha.ingestion.internal;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * Downloads feeds with one deadline covering headers and body. Every failure is a {@link FeedFetchException}
 * with a fixed message: JDK messages can echo the URL, which may carry an API key.
 */
@Component
class HttpFeedFetcher implements FeedFetcher {

    static final int DEFAULT_MAX_BYTES = 16 * 1024 * 1024;
    static final Duration DEFAULT_TIMEOUT = Duration.ofSeconds(20);

    private static final ScheduledExecutorService WATCHDOG = Executors.newSingleThreadScheduledExecutor(task -> {
        Thread thread = new Thread(task, "gtfs-rt-fetch-watchdog");
        thread.setDaemon(true);
        return thread;
    });

    private final HttpClient client;
    private final Duration timeout;
    private final int maxBytes;

    @Autowired
    HttpFeedFetcher() {
        this(DEFAULT_TIMEOUT, DEFAULT_MAX_BYTES);
    }

    HttpFeedFetcher(Duration timeout, int maxBytes) {
        this.timeout = timeout;
        this.maxBytes = maxBytes;
        this.client = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NORMAL).connectTimeout(timeout)
                .build();
    }

    @Override
    public byte[] fetch(String url) throws IOException, InterruptedException {
        long deadline = System.nanoTime() + timeout.toNanos();
        HttpRequest request = buildRequest(url);
        CompletableFuture<HttpResponse<InputStream>> pending =
                client.sendAsync(request, HttpResponse.BodyHandlers.ofInputStream());
        HttpResponse<InputStream> response;
        try {
            response = pending.get(remaining(deadline), TimeUnit.NANOSECONDS);
        } catch (TimeoutException e) {
            pending.cancel(true);
            throw new FeedFetchException("Timed out waiting for response");
        } catch (ExecutionException e) {
            throw new FeedFetchException("Request failed: " + e.getCause().getClass().getSimpleName());
        }
        return readBody(response, deadline);
    }

    private HttpRequest buildRequest(String url) throws FeedFetchException {
        try {
            return HttpRequest.newBuilder(URI.create(url)).timeout(timeout).GET().build();
        } catch (IllegalArgumentException e) {
            throw new FeedFetchException("Invalid source URL");
        }
    }

    private byte[] readBody(HttpResponse<InputStream> response, long deadline) throws IOException {
        InputStream body = response.body();
        AtomicBoolean timedOut = new AtomicBoolean();
        ScheduledFuture<?> watchdog = WATCHDOG.schedule(() -> {
            timedOut.set(true);
            closeQuietly(body);
        }, remaining(deadline), TimeUnit.NANOSECONDS);
        try (body) {
            if (response.statusCode() / 100 != 2) {
                throw new FeedFetchException("HTTP status " + response.statusCode());
            }
            byte[] data = body.readNBytes(maxBytes + 1);
            if (data.length > maxBytes) {
                throw new FeedFetchException("Feed larger than " + maxBytes + " bytes");
            }
            return data;
        } catch (FeedFetchException e) {
            throw e;
        } catch (IOException e) {
            throw new FeedFetchException(timedOut.get() ? "Timed out reading body" : "Failed reading body");
        } finally {
            watchdog.cancel(false);
        }
    }

    private static long remaining(long deadline) {
        return Math.max(1, deadline - System.nanoTime());
    }

    private static void closeQuietly(InputStream stream) {
        try {
            stream.close();
        } catch (IOException ignored) {
            // closing only exists to unblock the reader
        }
    }
}
