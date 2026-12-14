package pt.emlinha.journey;

import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;

public final class Timetable {
  public record Stop(String id, String name, double lat, double lon) {}

  public record Service(LocalDate first, LocalDate last, Set<DayOfWeek> days) {}

  public record Trip(String line, String name, String mode, String service, String destination) {}

  public record Call(
      String trip,
      String stop,
      int sequence,
      int arrival,
      int departure,
      boolean board,
      boolean exit) {}

  public record Prediction(Long epoch, Integer delay, boolean skipped) {}

  public record Change(boolean cancelled, Integer delay, Map<String, Prediction> predictions) {}

  public record Updates(Instant time, Map<String, Change> changes) {}

  public record Ride(
      String line,
      String name,
      String mode,
      String destination,
      Instant departure,
      Instant arrival,
      boolean live,
      boolean arrivalLive,
      long delayMinutes) {}

  private final Map<String, Stop> stops;
  private final Map<String, Trip> trips;
  private final Map<String, Service> services;
  private final Map<String, Boolean> exceptions;
  private final ZoneId zone;
  private final Map<String, List<Call>> departures = new HashMap<>(), journeys = new HashMap<>();
  private volatile Updates latest = new Updates(Instant.EPOCH, Map.of());

  public Timetable(
      Map<String, Stop> stops,
      Map<String, Trip> trips,
      Map<String, Service> services,
      Map<String, Boolean> exceptions,
      ZoneId zone,
      List<Call> calls) {
    this.stops = Map.copyOf(stops);
    this.trips = Map.copyOf(trips);
    this.services = Map.copyOf(services);
    this.exceptions = Map.copyOf(exceptions);
    this.zone = zone;
    for (var c : calls) {
      if (!stops.containsKey(c.stop) || !trips.containsKey(c.trip)) continue;
      if (c.board) departures.computeIfAbsent(c.stop, k -> new ArrayList<>()).add(c);
      journeys.computeIfAbsent(c.trip, k -> new ArrayList<>()).add(c);
    }
    journeys.values().forEach(l -> l.sort(Comparator.comparingInt(Call::sequence)));
  }

  public Collection<Stop> stops() {
    return stops.values();
  }

  public synchronized void accept(Updates u, Instant now) {
    if (u.time.isAfter(latest.time) && !u.time.isAfter(now.plusSeconds(30))) latest = u;
  }

  private boolean runs(String service, LocalDate date) {
    var s = services.get(service);
    return exceptions.getOrDefault(
        service + "@" + date,
        s != null
            && !date.isBefore(s.first)
            && !date.isAfter(s.last)
            && s.days.contains(date.getDayOfWeek()));
  }

  private Prediction estimate(Change change, Call c, boolean departure) {
    if (change == null) return null;
    String suffix = departure ? "D" : "A";
    return change.predictions.getOrDefault(
        "#" + c.sequence + suffix,
        change.predictions.getOrDefault(
            "@" + c.stop + suffix,
            change.delay == null ? null : new Prediction(null, change.delay, false)));
  }

  private Instant actual(Instant scheduled, Prediction p) {
    if (p == null) return scheduled;
    return p.epoch != null
        ? Instant.ofEpochSecond(p.epoch)
        : scheduled.plusSeconds(p.delay == null ? 0 : p.delay);
  }

  public List<Ride> find(String from, String to, Instant now) {
    var result = new ArrayList<Ride>();
    var data = latest;
    boolean fresh = data.time.isAfter(now.minusSeconds(120));
    for (int i = -1; i <= 1; i++) {
      var date = now.atZone(zone).toLocalDate().plusDays(i);
      var day = date.atTime(12, 0).atZone(zone).toInstant().minusSeconds(43200);
      var key = date.format(DateTimeFormatter.BASIC_ISO_DATE);
      for (var c : departures.getOrDefault(from, List.of())) {
        var trip = trips.get(c.trip);
        if (!runs(trip.service, date)) continue;
        var change =
            fresh
                ? data.changes.getOrDefault(
                    c.trip + "@" + key, i == 0 ? data.changes.get(c.trip + "@") : null)
                : null;
        if (change != null && change.cancelled) continue;
        var p = estimate(change, c, true);
        if (p != null && p.skipped) continue;
        var scheduled = day.plusSeconds(c.departure);
        var start = actual(scheduled, p);
        if (start.isBefore(now) || start.isAfter(now.plusSeconds(86400))) continue;
        var calls = journeys.get(c.trip);
        var end =
            to == null
                ? calls.getLast()
                : calls.stream()
                    .filter(x -> x.sequence > c.sequence && x.stop.equals(to) && x.exit)
                    .findFirst()
                    .orElse(null);
        if (end == null || end.sequence <= c.sequence) continue;
        var q = estimate(change, end, false);
        if (q != null && q.skipped) continue;
        var arrival = actual(day.plusSeconds(end.arrival), q);
        if (arrival.isBefore(start) && to != null) continue;
        String label =
            to == null && !trip.destination.isBlank() ? trip.destination : stops.get(end.stop).name;
        result.add(
            new Ride(
                trip.line,
                trip.name,
                trip.mode,
                label,
                start,
                arrival,
                p != null,
                q != null,
                Duration.between(scheduled, start).toMinutes()));
      }
    }
    return result.stream().sorted(Comparator.comparing(Ride::departure)).limit(40).toList();
  }

  public record Passage(Stop stop, Instant arrival, boolean live) {}

  public String mode(String id) {
    return id != null && trips.containsKey(id) ? trips.get(id).mode : null;
  }

  public Passage passage(String id, String serviceDay, Integer sequence, String stop, Instant now) {
    if (id == null || !trips.containsKey(id)) return null;
    var matches =
        journeys.getOrDefault(id, List.of()).stream()
            .filter(c -> sequence == null || c.sequence == sequence)
            .filter(c -> stop == null || stop.isBlank() || c.stop.equals(stop))
            .toList();
    if (matches.size() != 1 || (sequence == null && (stop == null || stop.isBlank()))) return null;
    var call = matches.getFirst();
    var location = stops.get(call.stop);
    var data = latest;
    boolean dated = serviceDay != null && !serviceDay.isBlank();
    for (int i = -1; i <= 1; i++) {
      var day = now.atZone(zone).toLocalDate().plusDays(i);
      var key = day.format(DateTimeFormatter.BASIC_ISO_DATE);
      if (dated && !key.equals(serviceDay) || !runs(trips.get(id).service, day)) continue;
      var scheduled = day.atTime(12, 0).atZone(zone).toInstant().plusSeconds(call.arrival - 43200);
      var change =
          data.time.isAfter(now.minusSeconds(120))
              ? data.changes.getOrDefault(id + "@" + key, data.changes.get(id + "@"))
              : null;
      if (change != null && change.cancelled) return null;
      var prediction = estimate(change, call, false);
      if (prediction != null && prediction.skipped) return null;
      var eta = actual(scheduled, prediction);
      if (!eta.isBefore(now) && eta.isBefore(now.plusSeconds(10800)))
        return new Passage(location, eta, prediction != null);
    }
    return new Passage(location, null, false);
  }
}
