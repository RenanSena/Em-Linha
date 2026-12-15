package pt.emlinha.network;

import java.util.List;
import java.util.Optional;
import pt.emlinha.shared.PublicId;

/** Read side of the active network of each operator: operators, stops and lines. */
public interface NetworkCatalog {

    List<OperatorSummary> operators();

    /** Boarding stops of the operator's active version; empty for an unknown operator. */
    List<StopSummary> stops(String operatorSlug);

    /** Lines of the operator's active version; empty for an unknown operator. */
    List<LineSummary> lines(String operatorSlug);

    /** One direction per {@code direction_id}, described by its most frequent stop pattern. */
    Optional<LineDetail> line(PublicId lineId);

    Optional<StopSummary> stop(PublicId stopId);
}
