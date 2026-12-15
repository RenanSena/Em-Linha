package pt.emlinha.network.internal.gtfs;

import java.time.LocalDate;
import java.util.List;
import pt.emlinha.shared.GeoPoint;

/** In-memory content of a GTFS static feed, shaped like the network schema tables. */
public record GtfsFeed(
        String timezone,
        List<Route> routes,
        List<Stop> stops,
        List<Shape> shapes,
        List<Trip> trips,
        List<StopTime> stopTimes,
        List<Calendar> calendars,
        List<CalendarDate> calendarDates) {

    public record Route(String id, String shortName, String longName, Integer routeType, String color,
                        String textColor) {
    }

    public record Stop(String id, String name, GeoPoint location, String parentStation) {
    }

    public record Shape(String id, List<GeoPoint> points) {
    }

    public record Trip(String id, String routeId, String serviceId, String shapeId, String headsign,
                       Integer directionId) {
    }

    public record StopTime(String tripId, int stopSequence, String stopId, int arrivalS, int departureS,
                           double shapeDistMeters, boolean pickup, boolean dropOff) {
    }

    public record Calendar(String serviceId, boolean monday, boolean tuesday, boolean wednesday,
                           boolean thursday, boolean friday, boolean saturday, boolean sunday,
                           LocalDate startDate, LocalDate endDate) {
    }

    public record CalendarDate(String serviceId, LocalDate date, boolean added) {
    }
}
