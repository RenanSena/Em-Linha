package pt.emlinha.adapter;

import static org.junit.jupiter.api.Assertions.*;

import com.google.transit.realtime.GtfsRealtime.*;
import java.nio.file.*;
import java.time.*;
import java.util.zip.*;
import org.junit.jupiter.api.*;
import pt.emlinha.journey.Timetable;

class JourneyTest {
  static final Instant NOW = Instant.parse("2026-12-15T00:01:00Z");
  Timetable table;

  @BeforeEach
  void setup(@org.junit.jupiter.api.io.TempDir Path dir) throws Exception {
    var file = dir.resolve("timing.zip");
    try (var z = new ZipOutputStream(Files.newOutputStream(file))) {
      add(z, "routes", "route_id,route_type,route_short_name\nr,2,IC");
      add(z, "trips", "route_id,service_id,trip_id\nr,s,t");
      add(z, "calendar_dates", "service_id,date,exception_type\ns,20261214,1\ns,20261215,2");
      add(z, "stops", "stop_id,stop_name,stop_lat,stop_lon\na,A,39,-9\nb,B,39,-8");
      add(
          z,
          "stop_times",
          "trip_id,stop_id,stop_sequence,arrival_time,departure_time\n"
              + "t,a,1,24:05:00,24:05:00\n"
              + "t,b,2,24:35:00,24:35:00");
    }
    table = TimetableReader.read(file.toFile());
  }

  void add(ZipOutputStream zip, String name, String text) throws Exception {
    zip.putNextEntry(new ZipEntry(name + ".txt"));
    zip.write(text.getBytes());
  }

  @Test
  void afterMidnight() {
    assertEquals("Comboio", table.find("a", "b", NOW).getFirst().mode());
    assertTrue(table.find("b", "a", NOW).isEmpty());
    assertTrue(table.find("a", "b", NOW.plusSeconds(86400)).isEmpty());
  }

  void change(boolean cancelled) throws Exception {
    var trip = TripDescriptor.newBuilder().setTripId("t").setStartDate("20261214");
    if (cancelled) trip.setScheduleRelationship(TripDescriptor.ScheduleRelationship.CANCELED);
    var message =
        FeedMessage.newBuilder()
            .setHeader(
                FeedHeader.newBuilder()
                    .setGtfsRealtimeVersion("2.0")
                    .setTimestamp(NOW.getEpochSecond()))
            .addEntity(
                FeedEntity.newBuilder()
                    .setId("1")
                    .setTripUpdate(TripUpdate.newBuilder().setTrip(trip).setDelay(300)))
            .build();
    table.accept(TimetableReader.updates(message.toByteArray()), NOW);
  }

  @Test
  void delayedAndExpired() throws Exception {
    change(false);
    assertEquals(5, table.find("a", "b", NOW).getFirst().delayMinutes());
    assertFalse(table.find("a", "b", NOW.plusSeconds(121)).getFirst().live());
  }

  @Test
  void cancelled() throws Exception {
    change(true);
    assertTrue(table.find("a", null, NOW).isEmpty());
  }

  @Test
  void vehiclePassage() throws Exception {
    var planned = table.passage("t", "20261214", 2, "b", NOW);
    assertEquals("B", planned.stop().name());
    assertFalse(planned.live());
    change(false);
    var next = table.passage("t", "20261214", 2, "b", NOW);
    assertEquals(planned.arrival().plusSeconds(300), next.arrival());
    assertTrue(next.live());
    assertNull(table.passage("t", "20261214", 2, "a", NOW));
    assertNull(table.passage("t", "", null, "", NOW));
  }

  @Test
  void noCancelledEta() throws Exception {
    change(true);
    assertNull(table.passage("t", "20261214", 1, "a", NOW));
  }
}
