package pt.emlinha.network;

import java.util.List;
import pt.emlinha.shared.GeoPoint;
import pt.emlinha.shared.PublicId;

/** {@code lineIds} are the distinct lines calling at the stop, sorted by id. */
public record StopSummary(PublicId id, String name, GeoPoint location, List<PublicId> lineIds) {

    public StopSummary {
        lineIds = List.copyOf(lineIds);
    }
}
