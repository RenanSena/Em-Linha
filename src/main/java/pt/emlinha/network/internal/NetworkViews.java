package pt.emlinha.network.internal;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import pt.emlinha.network.LineDetail;
import pt.emlinha.network.LineSummary;
import pt.emlinha.network.OperatorSummary;
import pt.emlinha.network.StopSummary;

/** Catalog views of one operator's network version, built once per rebuild. Lists are sorted by id. */
record NetworkViews(OperatorSummary operator, List<StopSummary> stops, List<LineSummary> lines,
                    Map<String, LineDetail> lineDetails) {

    NetworkViews {
        stops = List.copyOf(stops);
        lines = List.copyOf(lines);
        lineDetails = Map.copyOf(lineDetails);
    }

    Optional<LineDetail> line(String routeId) {
        return Optional.ofNullable(lineDetails.get(routeId));
    }
}
