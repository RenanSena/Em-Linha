package pt.emlinha.ingestion.internal;

import java.io.IOException;

/** Downloads a feed. Implementations must fail with {@link IOException} on non-2xx or oversized bodies. */
@FunctionalInterface
interface FeedFetcher {

    byte[] fetch(String url) throws IOException, InterruptedException;
}
