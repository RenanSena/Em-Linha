package pt.emlinha.network.internal;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.Function;
import java.util.stream.Collectors;
import pt.emlinha.network.LineDetail;
import pt.emlinha.network.LineDetail.Direction;
import pt.emlinha.network.LineSummary;
import pt.emlinha.network.OperatorSummary;
import pt.emlinha.network.StopSummary;
import pt.emlinha.network.internal.gtfs.GtfsFeed;
import pt.emlinha.network.internal.gtfs.GtfsFeed.Route;
import pt.emlinha.network.internal.gtfs.GtfsFeed.Shape;
import pt.emlinha.network.internal.gtfs.GtfsFeed.Stop;
import pt.emlinha.network.internal.gtfs.GtfsFeed.StopTime;
import pt.emlinha.network.internal.gtfs.GtfsFeed.Trip;
import pt.emlinha.shared.GeoPoint;
import pt.emlinha.shared.PublicId;

/** Builds the {@link NetworkViews} of one operator from its {@link GtfsFeed}. */
final class NetworkViewsBuilder {

    /** One trip with its stop ids in sequence order. */
    private record TripPattern(Trip trip, int directionId, List<String> stopIds) {
    }

    /** The smallest trip id of a stop sequence, and how many trips run that sequence. */
    private record Ranked(TripPattern pattern, int frequency) {
    }

    private final String operatorSlug;
    private final GtfsFeed feed;
    private final Map<String, Stop> stopsById;
    private final Map<String, List<GeoPoint>> shapePoints;
    private final Map<String, List<String>> stopIdsByTrip = new HashMap<>();

    private NetworkViewsBuilder(String operatorSlug, GtfsFeed feed) {
        this.operatorSlug = operatorSlug;
        this.feed = feed;
        this.stopsById = feed.stops().stream().collect(Collectors.toMap(Stop::id, Function.identity()));
        this.shapePoints = feed.shapes().stream().collect(Collectors.toMap(Shape::id, Shape::points));
        feed.stopTimes().stream().sorted(Comparator.comparingInt(StopTime::stopSequence))
                .forEach(call -> stopIdsByTrip.computeIfAbsent(call.tripId(), key -> new ArrayList<>())
                        .add(call.stopId()));
    }

    static NetworkViews build(String operatorSlug, String operatorName, String operatorKind, GtfsFeed feed) {
        return new NetworkViewsBuilder(operatorSlug, feed).build(operatorName, operatorKind);
    }

    private NetworkViews build(String operatorName, String operatorKind) {
        List<Integer> routeTypes = feed.routes().stream().map(Route::routeType).filter(Objects::nonNull)
                .distinct().sorted().toList();
        Map<String, StopSummary> stops = stopSummaries();
        List<LineSummary> lines = feed.routes().stream().map(this::lineSummary)
                .sorted(Comparator.comparing(line -> line.id().localId())).toList();
        Map<String, LineDetail> details = new HashMap<>();
        Map<String, List<Trip>> tripsByRoute = feed.trips().stream()
                .filter(this::hasKnownStops)
                .collect(Collectors.groupingBy(Trip::routeId));
        for (LineSummary line : lines) {
            List<Trip> routeTrips = tripsByRoute.getOrDefault(line.id().localId(), List.of());
            List<Direction> directions = mostFrequentPatterns(routeTrips).stream()
                    .map(pattern -> direction(pattern, stops)).toList();
            details.put(line.id().localId(), new LineDetail(line, directions));
        }
        return new NetworkViews(new OperatorSummary(operatorSlug, operatorName, operatorKind, routeTypes),
                List.copyOf(stops.values()), lines, details, stops);
    }

    /** Sorted by stop id; {@code lineIds} are the distinct routes of the trips calling there, sorted. */
    private Map<String, StopSummary> stopSummaries() {
        Map<String, Set<String>> routesByStop = new HashMap<>();
        Map<String, String> routeByTrip = feed.trips().stream()
                .collect(Collectors.toMap(Trip::id, Trip::routeId));
        stopIdsByTrip.forEach((tripId, stopIds) -> stopIds.forEach(stopId ->
                routesByStop.computeIfAbsent(stopId, key -> new TreeSet<>()).add(routeByTrip.get(tripId))));
        Map<String, StopSummary> summaries = new TreeMap<>();
        for (Stop stop : feed.stops()) {
            List<PublicId> lineIds = routesByStop.getOrDefault(stop.id(), Set.of()).stream().map(this::publicId)
                    .toList();
            summaries.put(stop.id(), new StopSummary(publicId(stop.id()), stop.name(), stop.location(), lineIds));
        }
        return summaries;
    }

    /**
     * Per direction, the stop sequence run by most trips; a tie goes to the sequence holding the smallest trip id.
     * The representative is that sequence's smallest trip id. Result is ordered by direction id.
     */
    private List<TripPattern> mostFrequentPatterns(List<Trip> routeTrips) {
        Map<Integer, List<TripPattern>> byDirection = routeTrips.stream()
                .map(trip -> new TripPattern(trip, trip.directionId() == null ? 0 : trip.directionId(),
                        stopIdsByTrip.get(trip.id())))
                .collect(Collectors.groupingBy(TripPattern::directionId, TreeMap::new, Collectors.toList()));
        Comparator<TripPattern> byTripId = Comparator.comparing(pattern -> pattern.trip().id());
        List<TripPattern> result = new ArrayList<>();
        byDirection.values().forEach(directionTrips -> directionTrips.stream()
                .collect(Collectors.groupingBy(TripPattern::stopIds))
                .values().stream()
                .map(group -> new Ranked(group.stream().min(byTripId).orElseThrow(), group.size()))
                .min(Comparator.comparing(Ranked::frequency, Comparator.reverseOrder())
                        .thenComparing(Ranked::pattern, byTripId))
                .ifPresent(ranked -> result.add(ranked.pattern())));
        return result;
    }

    private boolean hasKnownStops(Trip trip) {
        List<String> stopIds = stopIdsByTrip.get(trip.id());
        return stopIds != null && stopIds.size() >= 2 && stopsById.keySet().containsAll(stopIds);
    }

    private Direction direction(TripPattern pattern, Map<String, StopSummary> stops) {
        List<StopSummary> directionStops = pattern.stopIds().stream().map(stops::get).toList();
        return new Direction(pattern.directionId(), blankToNull(pattern.trip().headsign()), directionStops,
                shapeOf(pattern));
    }

    /** The trip's shape, or the path through its stops when the shape is missing or too short to draw. */
    private List<GeoPoint> shapeOf(TripPattern pattern) {
        List<GeoPoint> shape = pattern.trip().shapeId() == null ? null : shapePoints.get(pattern.trip().shapeId());
        if (shape != null && shape.size() >= 2) {
            return shape;
        }
        return pattern.stopIds().stream().map(id -> stopsById.get(id).location()).toList();
    }

    private LineSummary lineSummary(Route route) {
        int routeType = route.routeType() == null ? LineSummary.UNKNOWN_ROUTE_TYPE : route.routeType();
        return new LineSummary(publicId(route.id()), blankToNull(route.shortName()), blankToNull(route.longName()),
                routeType, blankToNull(route.color()), blankToNull(route.textColor()));
    }

    /** The reader yields "" for absent text and the database yields null; the views always use null. */
    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value;
    }

    private PublicId publicId(String gtfsId) {
        return new PublicId(operatorSlug, gtfsId);
    }
}
