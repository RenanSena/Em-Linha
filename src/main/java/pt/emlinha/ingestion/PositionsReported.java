package pt.emlinha.ingestion;

import java.time.Instant;
import java.util.List;
import pt.emlinha.shared.Confidence;

/** One batch of validated positions from one source. */
public record PositionsReported(long sourceId, String sourceSlug, String operatorSlug, Confidence confidence,
                                Instant receivedAt, List<PositionReport> positions) {
}
