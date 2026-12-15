package pt.emlinha.network.internal.gtfs;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import pt.emlinha.network.internal.gtfs.GtfsFeed.Calendar;
import pt.emlinha.network.internal.gtfs.GtfsFeed.CalendarDate;
import pt.emlinha.network.internal.gtfs.GtfsFeed.Route;
import pt.emlinha.network.internal.gtfs.GtfsFeed.Shape;
import pt.emlinha.network.internal.gtfs.GtfsFeed.Stop;
import pt.emlinha.network.internal.gtfs.GtfsFeed.StopTime;
import pt.emlinha.network.internal.gtfs.GtfsFeed.Trip;
import pt.emlinha.network.internal.gtfs.GtfsArchive.Row;
import pt.emlinha.network.internal.gtfs.StopTimeCompleter.RawStopTime;
import pt.emlinha.shared.GeoPoint;
import pt.emlinha.shared.Polyline;

/** Parses a GTFS static ZIP into a {@link GtfsFeed}. */
public final class GtfsReader {

    static final String DEFAULT_TIMEZONE = "Europe/Lisbon";
    static final String GENERATED_SHAPE_PREFIX = "gen:";

    private static final Logger log = LoggerFactory.getLogger(GtfsReader.class);
    private static final Set<String> BOARDING_VALUES = Set.of("", "0");

    private GtfsReader() {
    }

    /**
     * Reads the feed. An empty {@code routeFilter} imports everything; otherwise only routes whose
     * {@code route_id} is in the filter, plus their trips, stop times, used stops and shapes.
     */
    public static GtfsFeed read(Path zip, Set<String> routeFilter) throws IOException {
        try (GtfsArchive archive = new GtfsArchive(zip)) {
            String timezone = readTimezone(archive);
            List<Route> routes = readRoutes(archive, routeFilter);
            Set<String> routeIds = new HashSet<>();
            routes.forEach(route -> routeIds.add(route.id()));
            Map<String, Stop> allStops = readStops(archive);
            Set<String> frequencyTrips = readFrequencyTrips(archive);
            Map<String, Trip> candidateTrips = readTrips(archive, routeIds, frequencyTrips);
            Map<String, List<RawStopTimeRow>> rawByTrip = readStopTimes(archive, candidateTrips.keySet());
            Map<String, List<GeoPoint>> shapePoints = readShapes(archive, candidateTrips.values());

            List<Trip> trips = new ArrayList<>();
            List<StopTime> stopTimes = new ArrayList<>();
            Map<String, Shape> shapes = new LinkedHashMap<>();
            for (Trip trip : candidateTrips.values()) {
                assemble(trip, rawByTrip.get(trip.id()), allStops, shapePoints).ifPresent(assembled -> {
                    trips.add(assembled.trip());
                    stopTimes.addAll(assembled.stopTimes());
                    shapes.putIfAbsent(assembled.shape().id(), assembled.shape());
                });
            }
            return new GtfsFeed(timezone, routes, usedStops(stopTimes, allStops), List.copyOf(shapes.values()),
                    trips, stopTimes, readCalendars(archive), readCalendarDates(archive));
        }
    }

    /** SHA-256 of the file content, in lowercase hexadecimal. */
    public static String digest(Path zip) throws IOException {
        try (InputStream in = Files.newInputStream(zip)) {
            MessageDigest sha256 = MessageDigest.getInstance("SHA-256");
            byte[] buffer = new byte[8192];
            for (int read = in.read(buffer); read >= 0; read = in.read(buffer)) {
                sha256.update(buffer, 0, read);
            }
            return HexFormat.of().formatHex(sha256.digest());
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is always available", e);
        }
    }

    private record RawStopTimeRow(int stopSequence, RawStopTime raw) {
    }

    private record AssembledTrip(Trip trip, Shape shape, List<StopTime> stopTimes) {
    }

    private static String readTimezone(GtfsArchive archive) throws IOException {
        List<String> zones = new ArrayList<>();
        archive.forEachRow("agency", row -> {
            if (row.has("agency_timezone")) {
                zones.add(row.get("agency_timezone"));
            }
        });
        return zones.isEmpty() ? DEFAULT_TIMEZONE : zones.getFirst();
    }

    private static List<Route> readRoutes(GtfsArchive archive, Set<String> routeFilter) throws IOException {
        List<Route> routes = new ArrayList<>();
        archive.forEachRow("routes", row -> {
            String id = row.get("route_id");
            if (routeFilter.isEmpty() || routeFilter.contains(id)) {
                routes.add(new Route(id, row.get("route_short_name"), row.get("route_long_name"),
                        parseInteger(row.get("route_type")), row.get("route_color"), row.get("route_text_color")));
            }
        });
        return routes;
    }

    private static Map<String, Stop> readStops(GtfsArchive archive) throws IOException {
        Map<String, Stop> stops = new HashMap<>();
        archive.forEachRow("stops", row -> {
            if (!BOARDING_VALUES.contains(row.get("location_type"))) {
                return;
            }
            String id = row.get("stop_id");
            GeoPoint location = new GeoPoint(Double.parseDouble(row.get("stop_lat")),
                    Double.parseDouble(row.get("stop_lon")));
            stops.put(id, new Stop(id, row.get("stop_name"), location, row.get("parent_station")));
        });
        return stops;
    }

    private static Set<String> readFrequencyTrips(GtfsArchive archive) throws IOException {
        Set<String> tripIds = new HashSet<>();
        archive.forEachRow("frequencies", row -> tripIds.add(row.get("trip_id")));
        return tripIds;
    }

    private static Map<String, Trip> readTrips(GtfsArchive archive, Set<String> routeIds,
                                               Set<String> frequencyTrips) throws IOException {
        Map<String, Trip> trips = new LinkedHashMap<>();
        archive.forEachRow("trips", row -> {
            String id = row.get("trip_id");
            if (routeIds.contains(row.get("route_id")) && !frequencyTrips.contains(id)) {
                trips.put(id, new Trip(id, row.get("route_id"), row.get("service_id"), row.get("shape_id"),
                        row.get("trip_headsign"), parseInteger(row.get("direction_id"))));
            }
        });
        return trips;
    }

    private static Map<String, List<RawStopTimeRow>> readStopTimes(GtfsArchive archive, Set<String> tripIds)
            throws IOException {
        Map<String, List<RawStopTimeRow>> byTrip = new HashMap<>();
        archive.forEachRow("stop_times", row -> {
            String tripId = row.get("trip_id");
            if (!tripIds.contains(tripId)) {
                return;
            }
            int sequence = Integer.parseInt(row.get("stop_sequence"));
            RawStopTime raw = new RawStopTime(row.get("stop_id"), sequence, parseSeconds(row.get("arrival_time")),
                    parseSeconds(row.get("departure_time")), BOARDING_VALUES.contains(row.get("pickup_type")),
                    BOARDING_VALUES.contains(row.get("drop_off_type")));
            byTrip.computeIfAbsent(tripId, key -> new ArrayList<>()).add(new RawStopTimeRow(sequence, raw));
        });
        byTrip.values().forEach(rows -> rows.sort(Comparator.comparingInt(RawStopTimeRow::stopSequence)));
        return byTrip;
    }

    private static Map<String, List<GeoPoint>> readShapes(GtfsArchive archive, Iterable<Trip> trips)
            throws IOException {
        Set<String> wanted = new HashSet<>();
        trips.forEach(trip -> wanted.add(trip.shapeId()));
        Map<String, TreeMap<Integer, GeoPoint>> bySequence = new HashMap<>();
        archive.forEachRow("shapes", row -> {
            String id = row.get("shape_id");
            if (wanted.contains(id)) {
                GeoPoint point = new GeoPoint(Double.parseDouble(row.get("shape_pt_lat")),
                        Double.parseDouble(row.get("shape_pt_lon")));
                bySequence.computeIfAbsent(id, key -> new TreeMap<>())
                        .put(Integer.parseInt(row.get("shape_pt_sequence")), point);
            }
        });
        Map<String, List<GeoPoint>> shapes = new HashMap<>();
        bySequence.forEach((id, points) -> shapes.put(id, List.copyOf(points.values())));
        return shapes;
    }

    /** Completes one trip, or returns empty (after a WARN) when it cannot be used. */
    private static Optional<AssembledTrip> assemble(Trip trip, List<RawStopTimeRow> rows,
                                                    Map<String, Stop> allStops,
                                                    Map<String, List<GeoPoint>> shapePoints) {
        if (rows == null || rows.size() < 2) {
            log.warn("Skipping trip {}: fewer than 2 stop times", trip.id());
            return Optional.empty();
        }
        List<RawStopTime> raw = rows.stream().map(RawStopTimeRow::raw).toList();
        List<GeoPoint> stopLocations = new ArrayList<>();
        for (RawStopTime stopTime : raw) {
            Stop stop = allStops.get(stopTime.stopId());
            if (stop == null) {
                log.warn("Skipping trip {}: unknown stop {}", trip.id(), stopTime.stopId());
                return Optional.empty();
            }
            stopLocations.add(stop.location());
        }
        Shape shape = shapeFor(trip, shapePoints.get(trip.shapeId()), stopLocations);
        Optional<List<StopTime>> completed = StopTimeCompleter.complete(trip.id(), raw, stopLocations,
                new Polyline(shape.points()));
        if (completed.isEmpty()) {
            log.warn("Skipping trip {}: first or last stop has no time", trip.id());
            return Optional.empty();
        }
        Trip withShape = new Trip(trip.id(), trip.routeId(), trip.serviceId(), shape.id(), trip.headsign(),
                trip.directionId());
        return Optional.of(new AssembledTrip(withShape, shape, completed.get()));
    }

    private static Shape shapeFor(Trip trip, List<GeoPoint> points, List<GeoPoint> stopLocations) {
        if (points != null && points.size() >= 2) {
            return new Shape(trip.shapeId(), points);
        }
        return new Shape(GENERATED_SHAPE_PREFIX + trip.id(), List.copyOf(stopLocations));
    }

    private static List<Stop> usedStops(List<StopTime> stopTimes, Map<String, Stop> allStops) {
        Set<String> used = new HashSet<>();
        stopTimes.forEach(stopTime -> used.add(stopTime.stopId()));
        return allStops.values().stream().filter(stop -> used.contains(stop.id())).toList();
    }

    private static List<Calendar> readCalendars(GtfsArchive archive) throws IOException {
        List<Calendar> calendars = new ArrayList<>();
        archive.forEachRow("calendar", row -> calendars.add(new Calendar(row.get("service_id"),
                flag(row, "monday"), flag(row, "tuesday"), flag(row, "wednesday"), flag(row, "thursday"),
                flag(row, "friday"), flag(row, "saturday"), flag(row, "sunday"),
                parseDate(row.get("start_date")), parseDate(row.get("end_date")))));
        return calendars;
    }

    private static List<CalendarDate> readCalendarDates(GtfsArchive archive) throws IOException {
        List<CalendarDate> dates = new ArrayList<>();
        archive.forEachRow("calendar_dates", row -> dates.add(new CalendarDate(row.get("service_id"),
                parseDate(row.get("date")), "1".equals(row.get("exception_type")))));
        return dates;
    }

    private static boolean flag(Row row, String column) {
        return "1".equals(row.get(column));
    }

    private static LocalDate parseDate(String value) {
        return LocalDate.parse(value, DateTimeFormatter.BASIC_ISO_DATE);
    }

    private static Integer parseInteger(String value) {
        return value.isEmpty() ? null : Integer.valueOf(value);
    }

    /** Parses H:MM:SS (hours may exceed 23); blank means unspecified. */
    private static Integer parseSeconds(String value) {
        if (value.isEmpty()) {
            return null;
        }
        String[] parts = value.split(":");
        return Integer.parseInt(parts[0]) * 3600 + Integer.parseInt(parts[1]) * 60 + Integer.parseInt(parts[2]);
    }
}
