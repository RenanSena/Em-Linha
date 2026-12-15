package pt.emlinha.ingestion.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.time.Duration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class HttpFeedFetcherTest {

    private HttpServer server;
    private String base;

    @BeforeEach
    void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/ok", exchange -> reply(exchange, 200, new byte[] {1, 2, 3}));
        server.createContext("/error", exchange -> reply(exchange, 500, new byte[] {1}));
        server.createContext("/big", exchange -> reply(exchange, 200, new byte[2048]));
        server.createContext("/stall", exchange -> {
            exchange.sendResponseHeaders(200, 1000);
            exchange.getResponseBody().write(1);
            exchange.getResponseBody().flush();
            try {
                Thread.sleep(5000);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
            exchange.close();
        });
        server.start();
        base = "http://127.0.0.1:" + server.getAddress().getPort();
    }

    @AfterEach
    void stopServer() {
        server.stop(0);
    }

    @Test
    void returnsBodyOnSuccess() throws Exception {
        assertThat(fetcher(1024).fetch(base + "/ok")).containsExactly(1, 2, 3);
    }

    @Test
    void failsOnNon2xx() {
        assertThatThrownBy(() -> fetcher(1024).fetch(base + "/error"))
                .isInstanceOf(IOException.class).hasMessageContaining("500");
    }

    @Test
    void failsWhenBodyExceedsLimit() {
        assertThatThrownBy(() -> fetcher(1024).fetch(base + "/big"))
                .isInstanceOf(IOException.class).hasMessageContaining("larger than");
    }

    @Test
    void failsWithinDeadlineWhenBodyStalls() {
        long start = System.nanoTime();

        assertThatThrownBy(() -> fetcher(1024).fetch(base + "/stall")).isInstanceOf(IOException.class);

        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(4));
    }

    @Test
    void malformedUrlErrorDoesNotEchoTheUrl() {
        assertThatThrownBy(() -> fetcher(1024).fetch("http://example.org/a b?key=SECRET-KEY"))
                .isInstanceOf(IOException.class)
                .satisfies(e -> assertThat(e.getMessage()).doesNotContain("SECRET-KEY"));
    }

    private static HttpFeedFetcher fetcher(int maxBytes) {
        return new HttpFeedFetcher(Duration.ofSeconds(1), maxBytes);
    }

    private static void reply(com.sun.net.httpserver.HttpExchange exchange, int status, byte[] body)
            throws IOException {
        exchange.sendResponseHeaders(status, body.length);
        exchange.getResponseBody().write(body);
        exchange.close();
    }
}
