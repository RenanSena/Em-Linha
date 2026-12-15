package pt.emlinha.network;

import pt.emlinha.shared.PublicId;

/**
 * {@code routeType} is the GTFS value (basic or extended), kept as data; {@link #UNKNOWN_ROUTE_TYPE} when the
 * feed left it blank. Colours are hex without '#', or null.
 */
public record LineSummary(PublicId id, String shortName, String longName, int routeType, String color,
                          String textColor) {

    public static final int UNKNOWN_ROUTE_TYPE = -1;
}
