package pt.emlinha.ingestion.internal;

import com.google.transit.realtime.GtfsRealtime.FeedHeader;
import java.io.IOException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import org.jspecify.annotations.Nullable;

/** Header rules and field conversions shared by the GTFS-RT parsers. */
final class FeedSupport {

    private static final DateTimeFormatter START_DATE = DateTimeFormatter.BASIC_ISO_DATE;

    private FeedSupport() {
    }

    static void requireFullDataset(FeedHeader header) throws IOException {
        if (header.getIncrementality() != FeedHeader.Incrementality.FULL_DATASET) {
            throw new IOException("Only FULL_DATASET feeds are accepted");
        }
    }

    static Instant requireTimestamp(FeedHeader header) throws IOException {
        if (header.getTimestamp() == 0) {
            throw new IOException("Feed header has no timestamp");
        }
        return Instant.ofEpochSecond(header.getTimestamp());
    }

    static @Nullable LocalDate serviceDate(String startDate) {
        if (startDate.isBlank()) {
            return null;
        }
        try {
            return LocalDate.parse(startDate, START_DATE);
        } catch (DateTimeParseException e) {
            return null;
        }
    }
}
