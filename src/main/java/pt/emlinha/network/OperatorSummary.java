package pt.emlinha.network;

import java.util.List;

/** {@code routeTypes} are the distinct GTFS route types of the active version, sorted. */
public record OperatorSummary(String slug, String name, String kind, List<Integer> routeTypes) {

    public OperatorSummary {
        routeTypes = List.copyOf(routeTypes);
    }
}
