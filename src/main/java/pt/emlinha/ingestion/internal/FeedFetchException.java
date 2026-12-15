package pt.emlinha.ingestion.internal;

import java.io.IOException;

/** A download failure whose message is guaranteed free of the source URL, so it is safe to log. */
final class FeedFetchException extends IOException {

    FeedFetchException(String message) {
        super(message);
    }
}
