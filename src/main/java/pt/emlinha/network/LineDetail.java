package pt.emlinha.network;

import java.util.List;
import pt.emlinha.shared.GeoPoint;

public record LineDetail(LineSummary line, List<Direction> directions) {

    public LineDetail {
        directions = List.copyOf(directions);
    }

    /** Stops in sequence order and the shape of the direction's most frequent trip pattern. */
    public record Direction(int directionId, String headsign, List<StopSummary> stops, List<GeoPoint> shape) {

        public Direction {
            stops = List.copyOf(stops);
            shape = List.copyOf(shape);
        }
    }
}
