package pt.emlinha.ingestion.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.google.transit.realtime.GtfsRealtime.FeedEntity;
import com.google.transit.realtime.GtfsRealtime.FeedHeader;
import com.google.transit.realtime.GtfsRealtime.FeedMessage;
import com.google.transit.realtime.GtfsRealtime.Position;
import com.google.transit.realtime.GtfsRealtime.TripDescriptor;
import com.google.transit.realtime.GtfsRealtime.VehiclePosition;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Set;
import org.junit.jupiter.api.Test;
import pt.emlinha.ingestion.PositionReport;

/*
 * Recorded sample: https://api.carrismetropolitana.pt/v2/vehicles.pb (see carris-vehicles-sample.pb).
 * Recorded 2026-12-15: FULL_DATASET, header timestamp present, 10 vehicle entities. Every entity has trip_id,
 * route_id, stop_id, vehicle.id, timestamp, bearing and speed. NO entity has start_date (service date) or
 * current_stop_sequence, so serviceDate and stopSequence are null for Carris Metropolitana and live must infer
 * the service date from the schedule. No TripUpdates feed exists.
 */
class VehiclePositionsParserTest {

    private static final Instant HEADER_TIME = Instant.parse("2026-12-15T10:00:00Z");

    @Test
    void parsesRecordedCarrisSample() throws IOException {
        byte[] sample = Files.readAllBytes(Path.of("src/test/resources/gtfs-rt/carris-vehicles-sample.pb"));

        var parsed = VehiclePositionsParser.parse(sample, Set.of());

        assertThat(parsed.positions()).isNotEmpty();
        assertThat(parsed.positions()).anyMatch(report -> report.tripRef() != null);
    }

    @Test
    void rejectsNonFullDataset() {
        byte[] feed = feed(FeedHeader.Incrementality.DIFFERENTIAL, HEADER_TIME.getEpochSecond(), vehicle("r1", null));

        assertThatThrownBy(() -> VehiclePositionsParser.parse(feed, Set.of()))
                .isInstanceOf(IOException.class)
                .hasMessageContaining("FULL_DATASET");
    }

    @Test
    void rejectsFeedWithoutHeaderTimestamp() {
        byte[] feed = feed(FeedHeader.Incrementality.FULL_DATASET, 0, vehicle("r1", null));

        assertThatThrownBy(() -> VehiclePositionsParser.parse(feed, Set.of())).isInstanceOf(IOException.class);
    }

    @Test
    void usesHeaderTimestampWhenVehicleHasNone() throws IOException {
        byte[] feed = feed(FeedHeader.Incrementality.FULL_DATASET, HEADER_TIME.getEpochSecond(),
                vehicle("r1", null), vehicle("r2", 1_800_000_000L));

        var positions = VehiclePositionsParser.parse(feed, Set.of()).positions();

        assertThat(positions).extracting(PositionReport::observedAt)
                .containsExactly(HEADER_TIME, Instant.ofEpochSecond(1_800_000_000L));
    }

    @Test
    void routeFilterDropsOtherRoutes() throws IOException {
        byte[] feed = feed(FeedHeader.Incrementality.FULL_DATASET, HEADER_TIME.getEpochSecond(),
                vehicle("r1", null), vehicle("r2", null));

        var positions = VehiclePositionsParser.parse(feed, Set.of("r2")).positions();

        assertThat(positions).extracting(PositionReport::routeRef).containsExactly("r2");
    }

    @Test
    void dropsEntitiesWithInvalidCoordinatesAndCountsThem() throws IOException {
        var broken = FeedEntity.newBuilder().setId("bad").setVehicle(VehiclePosition.newBuilder()
                .setPosition(Position.newBuilder().setLatitude(91f).setLongitude(0f))).build();
        byte[] feed = FeedMessage.newBuilder()
                .setHeader(header(FeedHeader.Incrementality.FULL_DATASET, HEADER_TIME.getEpochSecond()))
                .addEntity(broken).addEntity(vehicle("r1", null)).build().toByteArray();

        var parsed = VehiclePositionsParser.parse(feed, Set.of());

        assertThat(parsed.positions()).hasSize(1);
        assertThat(parsed.invalidCoordinates()).isEqualTo(1);
    }

    private static FeedHeader.Builder header(FeedHeader.Incrementality incrementality, long timestamp) {
        return FeedHeader.newBuilder().setGtfsRealtimeVersion("2.0").setIncrementality(incrementality)
                .setTimestamp(timestamp);
    }

    private static byte[] feed(FeedHeader.Incrementality incrementality, long timestamp, FeedEntity... entities) {
        var message = FeedMessage.newBuilder().setHeader(header(incrementality, timestamp));
        for (FeedEntity entity : entities) {
            message.addEntity(entity);
        }
        return message.build().toByteArray();
    }

    private static FeedEntity vehicle(String routeId, Long timestamp) {
        var vehicle = VehiclePosition.newBuilder()
                .setTrip(TripDescriptor.newBuilder().setRouteId(routeId).setTripId("trip-" + routeId))
                .setPosition(Position.newBuilder().setLatitude(38.7f).setLongitude(-9.1f));
        if (timestamp != null) {
            vehicle.setTimestamp(timestamp);
        }
        return FeedEntity.newBuilder().setId("e-" + routeId).setVehicle(vehicle).build();
    }
}
