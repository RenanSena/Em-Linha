package pt.emlinha.network.internal;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import pt.emlinha.network.Journey;
import pt.emlinha.network.LineSummary;
import pt.emlinha.network.ScheduledCall;
import pt.emlinha.network.TripPlan;
import pt.emlinha.network.TripPlan.TripStop;
import pt.emlinha.network.internal.gtfs.GtfsFeed;
import pt.emlinha.network.internal.gtfs.GtfsFeed.Route;
import pt.emlinha.network.internal.gtfs.GtfsFeed.Stop;
import pt.emlinha.network.internal.gtfs.GtfsFeed.StopTime;
import pt.emlinha.network.internal.gtfs.GtfsFeed.Trip;
import pt.emlinha.shared.GeoPoint;
import pt.emlinha.shared.Polyline;
import pt.emlinha.shared.PublicId;

/**
 * Immutable scheduled service of one operator's network version, indexed by trip ({@code callsByTrip}) and by
 * stop, boardable calls only ({@code callsByStop}). Clock times are seconds since "noon minus 12 h" of the
 * service date in the feed's time zone, which keeps times past 24:00 and daylight-saving days correct.
 * Ids are GTFS ids of this operator.
 */
final class Timetable {

    private static final Duration SERVICE_DATE_MARGIN = Duration.ofMinutes(30);
    private static final Duration JOURNEY_HORIZON = Duration.ofHours(24);
    private static final int MAX_JOURNEYS = 40;
    private static final long HALF_DAY_SECONDS = 12 * 3600;

    private final String operatorSlug;
    private final ZoneId zone;
    private final ServiceCalendar calendar;
    private final Map<String, Stop> stops = new HashMap<>();
    private final Map<String, Route> routes = new HashMap<>();
    private final Map<String, Trip> trips = new HashMap<>();
    private final Map<String, Polyline> shapes = new HashMap<>();
    private final Map<String, List<StopTime>> callsByTrip = new HashMap<>();
    private final Map<String, List<StopTime>> callsByStop = new HashMap<>();

    Timetable(String operatorSlug, GtfsFeed feed, boolean devCalendarShift) {
        this.operatorSlug = operatorSlug;
        this.zone = ZoneId.of(feed.timezone());
        this.calendar = new ServiceCalendar(feed.calendars(), feed.calendarDates(), devCalendarShift);
        feed.stops().forEach(stop -> stops.put(stop.id(), stop));
        feed.routes().forEach(route -> routes.put(route.id(), route));
        feed.trips().stream().filter(trip -> routes.containsKey(trip.routeId()))
                .forEach(trip -> trips.put(trip.id(), trip));
        feed.shapes().stream().filter(shape -> shape.points().size() >= 2)
                .forEach(shape -> shapes.put(shape.id(), new Polyline(shape.points())));
        for (StopTime call : feed.stopTimes()) {
            if (trips.containsKey(call.tripId()) && stops.containsKey(call.stopId())) {
                callsByTrip.computeIfAbsent(call.tripId(), key -> new ArrayList<>()).add(call);
            }
        }
        callsByTrip.values().forEach(calls -> calls.sort(Comparator.comparingInt(StopTime::stopSequence)));
        callsByTrip.values().removeIf(calls -> calls.size() < 2);
        callsByTrip.values().forEach(this::indexBoardableCalls);
    }

    /** Only calls where passengers can board: pickup allowed and not the trip's last stop. */
    private void indexBoardableCalls(List<StopTime> tripCalls) {
        tripCalls.subList(0, tripCalls.size() - 1).stream().filter(StopTime::pickup)
                .forEach(call -> callsByStop.computeIfAbsent(call.stopId(), key -> new ArrayList<>()).add(call));
    }

    Optional<TripPlan> trip(String tripId) {
        List<StopTime> calls = callsByTrip.get(tripId);
        if (calls == null) {
            return Optional.empty();
        }
        Trip trip = trips.get(tripId);
        List<TripStop> tripStops = calls.stream()
                .map(call -> new TripStop(call.stopId(), call.stopSequence(), call.arrivalS(), call.departureS(),
                        call.shapeDistMeters()))
                .toList();
        return Optional.of(new TripPlan(publicId(tripId), publicId(trip.routeId()), headsign(trip),
                shapeOf(trip, calls), tripStops));
    }

    Optional<LocalDate> resolveServiceDate(String tripId, Instant observedAt) {
        List<StopTime> calls = callsByTrip.get(tripId);
        if (calls == null) {
            return Optional.empty();
        }
        String serviceId = trips.get(tripId).serviceId();
        int firstDeparture = calls.getFirst().departureS();
        int lastArrival = calls.getLast().arrivalS();
        return datesAround(LocalDate.ofInstant(observedAt, zone), 1, 1)
                .filter(date -> calendar.runs(serviceId, date))
                .map(date -> new Window(date, toInstant(date, firstDeparture).minus(SERVICE_DATE_MARGIN),
                        toInstant(date, lastArrival).plus(SERVICE_DATE_MARGIN)))
                .filter(window -> window.contains(observedAt))
                .min(Comparator.comparing(window -> window.distanceFromMidpoint(observedAt)))
                .map(Window::serviceDate);
    }

    Instant toInstant(LocalDate serviceDate, int secondsSinceServiceMidnight) {
        return toInstant(zone, serviceDate, secondsSinceServiceMidnight);
    }

    /** "Noon minus 12 h": never {@code date.atTime(...)}, which breaks past 24:00 and on daylight-saving days. */
    static Instant toInstant(ZoneId zone, LocalDate serviceDate, int secondsSinceServiceMidnight) {
        return serviceDate.atTime(LocalTime.NOON).atZone(zone).toInstant()
                .plusSeconds(secondsSinceServiceMidnight - HALF_DAY_SECONDS);
    }

    /** Boardable calls at the stop whose scheduled departure is in [from, to), ordered by departure. */
    List<ScheduledCall> callsAt(String stopId, Instant from, Instant to) {
        List<StopTime> calls = callsByStop.getOrDefault(stopId, List.of());
        if (calls.isEmpty() || !from.isBefore(to)) {
            return List.of();
        }
        LocalDate firstDate = LocalDate.ofInstant(from, zone).minusDays(1);
        LocalDate lastDate = LocalDate.ofInstant(to, zone);
        List<ScheduledCall> result = new ArrayList<>();
        for (LocalDate date = firstDate; !date.isAfter(lastDate); date = date.plusDays(1)) {
            for (StopTime call : calls) {
                Instant departure = toInstant(date, call.departureS());
                if (!departure.isBefore(from) && departure.isBefore(to)
                        && calendar.runs(trips.get(call.tripId()).serviceId(), date)) {
                    result.add(scheduledCall(call, date, departure));
                }
            }
        }
        result.sort(Comparator.comparing(ScheduledCall::scheduledDeparture)
                .thenComparing(call -> call.tripId().localId()));
        return List.copyOf(result);
    }

    /**
     * Direct rides boarding at {@code fromStopId} within 24 h after {@code now}, alighting at {@code toStopId}
     * or, when it is null, at the trip's last stop. At most 40, ordered by departure.
     */
    List<Journey> journeys(String fromStopId, @Nullable String toStopId, Instant now) {
        List<Journey> result = new ArrayList<>();
        Instant horizon = now.plus(JOURNEY_HORIZON);
        datesAround(LocalDate.ofInstant(now, zone), 1, 1).forEach(date -> {
            for (StopTime boarding : callsByStop.getOrDefault(fromStopId, List.of())) {
                Trip trip = trips.get(boarding.tripId());
                if (!calendar.runs(trip.serviceId(), date)) {
                    continue;
                }
                Instant departure = toInstant(date, boarding.departureS());
                if (departure.isBefore(now) || departure.isAfter(horizon)) {
                    continue;
                }
                alighting(boarding, toStopId).ifPresent(end -> {
                    Instant arrival = toInstant(date, end.arrivalS());
                    if (toStopId == null || !arrival.isBefore(departure)) {
                        result.add(journey(trip, end, toStopId == null, departure, arrival));
                    }
                });
            }
        });
        return result.stream().sorted(Comparator.comparing(Journey::departure)).limit(MAX_JOURNEYS).toList();
    }

    private record Window(LocalDate serviceDate, Instant start, Instant end) {

        boolean contains(Instant instant) {
            return !instant.isBefore(start) && !instant.isAfter(end);
        }

        Duration distanceFromMidpoint(Instant instant) {
            Instant midpoint = start.plus(Duration.between(start, end).dividedBy(2));
            return Duration.between(midpoint, instant).abs();
        }
    }

    private static Stream<LocalDate> datesAround(LocalDate day, int before, int after) {
        return Stream.iterate(day.minusDays(before), date -> !date.isAfter(day.plusDays(after)),
                date -> date.plusDays(1));
    }

    private Optional<StopTime> alighting(StopTime boarding, @Nullable String toStopId) {
        List<StopTime> calls = callsByTrip.get(boarding.tripId());
        if (toStopId == null) {
            StopTime last = calls.getLast();
            return last.stopSequence() > boarding.stopSequence() ? Optional.of(last) : Optional.empty();
        }
        return calls.stream()
                .filter(call -> call.stopSequence() > boarding.stopSequence())
                .filter(call -> call.stopId().equals(toStopId) && call.dropOff())
                .findFirst();
    }

    private Journey journey(Trip trip, StopTime end, boolean anyDestination, Instant departure, Instant arrival) {
        Route route = routes.get(trip.routeId());
        String headsign = headsign(trip);
        String destination = anyDestination && headsign != null ? headsign : stops.get(end.stopId()).name();
        return new Journey(publicId(route.id()), lineName(route), routeType(route), destination, departure,
                arrival, false, false, 0);
    }

    private ScheduledCall scheduledCall(StopTime call, LocalDate serviceDate, Instant departure) {
        Trip trip = trips.get(call.tripId());
        String lastStopId = callsByTrip.get(trip.id()).getLast().stopId();
        return new ScheduledCall(publicId(trip.id()), publicId(trip.routeId()), headsign(trip), serviceDate,
                call.stopSequence(), toInstant(serviceDate, call.arrivalS()), departure,
                stops.get(lastStopId).name());
    }

    private Polyline shapeOf(Trip trip, List<StopTime> calls) {
        Polyline shape = trip.shapeId() == null ? null : shapes.get(trip.shapeId());
        if (shape != null) {
            return shape;
        }
        List<GeoPoint> stopPath = calls.stream().map(call -> stops.get(call.stopId()).location()).toList();
        return new Polyline(stopPath);
    }

    private PublicId publicId(String gtfsId) {
        return new PublicId(operatorSlug, gtfsId);
    }

    private static @Nullable String headsign(Trip trip) {
        return trip.headsign() == null || trip.headsign().isBlank() ? null : trip.headsign();
    }

    private static String lineName(Route route) {
        return route.shortName() == null || route.shortName().isBlank() ? route.longName() : route.shortName();
    }

    private static int routeType(Route route) {
        return route.routeType() == null ? LineSummary.UNKNOWN_ROUTE_TYPE : route.routeType();
    }
}
