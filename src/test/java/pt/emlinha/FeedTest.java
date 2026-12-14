package pt.emlinha;

import static org.junit.jupiter.api.Assertions.*;

import com.google.transit.realtime.GtfsRealtime.*;
import java.nio.file.*;
import java.time.Instant;
import java.util.zip.*;
import org.junit.jupiter.api.Test;
import pt.emlinha.adapter.*;

class FeedTest {
  static Path zip(Path path) throws Exception {
    try (var out = new ZipOutputStream(Files.newOutputStream(path))) {
      out.putNextEntry(new ZipEntry("routes.txt"));
      out.write("\ufeffroute_id,route_long_name\nr,\"Sul, Norte\"\n".getBytes());
      out.putNextEntry(new ZipEntry("trips.txt"));
      out.write("trip_id,route_id\nt,r\n".getBytes());
    }
    return path;
  }

  static byte[] message(long time) {
    return FeedMessage.newBuilder()
        .setHeader(FeedHeader.newBuilder().setGtfsRealtimeVersion("2.0").setTimestamp(time))
        .addEntity(
            FeedEntity.newBuilder()
                .setId("1")
                .setVehicle(
                    VehiclePosition.newBuilder()
                        .setPosition(Position.newBuilder().setLatitude(39).setLongitude(-9))
                        .setTrip(TripDescriptor.newBuilder().setTripId("t"))))
        .build()
        .toByteArray();
  }

  @Test
  void linksTrip(@org.junit.jupiter.api.io.TempDir Path dir) throws Exception {
    var catalog = Schedule.read(zip(dir.resolve("a.zip")).toFile());
    var snapshot = Realtime.read(message(1000), Instant.ofEpochSecond(1001));
    assertEquals(
        "Sul, Norte",
        catalog.lines().get(snapshot.resolve(snapshot.positions().getFirst(), catalog.trips())));
  }

  @Test
  void expired() {
    assertThrows(
        IllegalArgumentException.class,
        () -> Realtime.read(message(1000), Instant.ofEpochSecond(1120)));
  }
}
