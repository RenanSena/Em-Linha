package pt.emlinha.adapter;

import static pt.emlinha.journey.Timetable.*;

import com.google.transit.realtime.GtfsRealtime.*;
import java.io.*;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.function.Consumer;
import java.util.zip.ZipFile;
import org.apache.commons.csv.*;
import pt.emlinha.journey.Timetable;
import pt.emlinha.journey.Timetable.Stop;

final class TimetableReader {
  private static String value(CSVRecord r, String k) {
    return r.isSet(k) ? r.get(k) : "";
  }

  private static LocalDate date(String s) {
    return LocalDate.parse(s, DateTimeFormatter.BASIC_ISO_DATE);
  }

  private static int seconds(String s) {
    var a = s.split(":");
    return Integer.parseInt(a[0]) * 3600 + Integer.parseInt(a[1]) * 60 + Integer.parseInt(a[2]);
  }

  private static void rows(ZipFile zip, String table, Consumer<CSVRecord> action)
      throws IOException {
    var entry = zip.getEntry(table + ".txt");
    if (entry == null) return;
    if (entry.getSize() > 512000000) throw new IOException("Tabela demasiado grande");
    try (var reader =
        new BufferedReader(
            new InputStreamReader(
                zip.getInputStream(entry), java.nio.charset.StandardCharsets.UTF_8))) {
      reader.mark(1);
      if (reader.read() != 0xfeff) reader.reset();
      try (var csv =
          CSVFormat.DEFAULT.builder().setHeader().setSkipHeaderRecord(true).get().parse(reader)) {
        csv.forEach(action);
      }
    }
  }

  static Timetable read(File file) throws IOException {
    try (var zip = new ZipFile(file)) {
      var stops = new HashMap<String, Stop>();
      var trips = new HashMap<String, Trip>();
      var calls = new ArrayList<Call>();
      var services = new HashMap<String, Service>();
      var exceptions = new HashMap<String, Boolean>();
      var modes = new HashMap<String, String>();
      var names = new HashMap<String, String>();
      var zones = new HashSet<String>();
      rows(zip, "agency", r -> zones.add(r.get("agency_timezone")));
      rows(
          zip,
          "routes",
          r -> {
            var id = r.get("route_id");
            var name = value(r, "route_short_name");
            names.put(id, name.isBlank() ? value(r, "route_long_name") : name);
            modes.put(
                id,
                switch (value(r, "route_type")) {
                  case "3", "700" -> "Autocarro";
                  case "1", "400" -> "Metro";
                  case "2", "100" -> "Comboio";
                  case "0" -> "Elétrico";
                  default -> "Transporte";
                });
          });
      rows(
          zip,
          "trips",
          r -> {
            String id = r.get("route_id");
            trips.put(
                r.get("trip_id"),
                new Trip(
                    id,
                    names.get(id),
                    modes.get(id),
                    value(r, "service_id"),
                    value(r, "trip_headsign")));
          });
      rows(
          zip,
          "stops",
          r -> {
            if (!Set.of("", "0").contains(value(r, "location_type"))) return;
            String id = r.get("stop_id");
            stops.put(
                id,
                new Stop(
                    id,
                    r.get("stop_name"),
                    Double.parseDouble(r.get("stop_lat")),
                    Double.parseDouble(r.get("stop_lon"))));
          });
      rows(
          zip,
          "calendar",
          r -> {
            var days = EnumSet.noneOf(DayOfWeek.class);
            for (var d : DayOfWeek.values())
              if (r.get(d.name().toLowerCase(Locale.ROOT)).equals("1")) days.add(d);
            services.put(
                r.get("service_id"),
                new Service(date(r.get("start_date")), date(r.get("end_date")), days));
          });
      rows(
          zip,
          "calendar_dates",
          r ->
              exceptions.put(
                  r.get("service_id") + "@" + date(r.get("date")),
                  r.get("exception_type").equals("1")));
      var frequency = new HashSet<String>();
      rows(zip, "frequencies", r -> frequency.add(r.get("trip_id")));
      rows(
          zip,
          "stop_times",
          r -> {
            if (frequency.contains(r.get("trip_id"))
                || r.get("departure_time").isBlank()
                || r.get("arrival_time").isBlank()) return;
            calls.add(
                new Call(
                    r.get("trip_id"),
                    r.get("stop_id"),
                    Integer.parseInt(r.get("stop_sequence")),
                    seconds(r.get("arrival_time")),
                    seconds(r.get("departure_time")),
                    Set.of("", "0").contains(value(r, "pickup_type")),
                    Set.of("", "0").contains(value(r, "drop_off_type"))));
          });
      return new Timetable(
          stops,
          trips,
          services,
          exceptions,
          ZoneId.of(zones.stream().findFirst().orElse("Europe/Lisbon")),
          calls);
    }
  }

  static Updates updates(byte[] bytes) throws IOException {
    var feed = FeedMessage.parseFrom(bytes);
    if (feed.getHeader().getIncrementality() != FeedHeader.Incrementality.FULL_DATASET)
      throw new IOException();
    var changes = new HashMap<String, Change>();
    for (var entity : feed.getEntityList()) {
      if (!entity.hasTripUpdate()) continue;
      var u = entity.getTripUpdate();
      var trip = u.getTrip();
      var estimates = new HashMap<String, Prediction>();
      for (var s : u.getStopTimeUpdateList()) {
        String key = s.hasStopSequence() ? "#" + s.getStopSequence() : "@" + s.getStopId();
        for (String type : List.of("A", "D")) {
          var event = type.equals("A") ? s.getArrival() : s.getDeparture();
          boolean skip =
              s.getScheduleRelationship() == TripUpdate.StopTimeUpdate.ScheduleRelationship.SKIPPED;
          if (skip || event.hasTime() || event.hasDelay())
            estimates.put(
                key + type,
                new Prediction(
                    event.hasTime() ? event.getTime() : null,
                    event.hasDelay() ? event.getDelay() : null,
                    skip));
        }
      }
      changes.put(
          trip.getTripId() + "@" + trip.getStartDate(),
          new Change(
              trip.getScheduleRelationship() == TripDescriptor.ScheduleRelationship.CANCELED,
              u.hasDelay() ? u.getDelay() : null,
              estimates));
    }
    return new Updates(Instant.ofEpochSecond(feed.getHeader().getTimestamp()), changes);
  }
}
