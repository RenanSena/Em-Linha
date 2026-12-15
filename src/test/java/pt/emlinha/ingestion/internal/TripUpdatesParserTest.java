package pt.emlinha.ingestion.internal;

import static org.assertj.core.api.Assertions.assertThat;

import com.google.transit.realtime.GtfsRealtime.FeedEntity;
import com.google.transit.realtime.GtfsRealtime.FeedHeader;
import com.google.transit.realtime.GtfsRealtime.FeedMessage;
import com.google.transit.realtime.GtfsRealtime.TripDescriptor;
import com.google.transit.realtime.GtfsRealtime.TripUpdate;
import java.io.IOException;
import java.time.Instant;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;

class TripUpdatesParserTest {

    private static final Instant NOW = Instant.parse("2026-12-14T10:00:00Z");

    @Test
    void tripUpdatesParserReadsCancellationAndDelay() throws IOException {
        var delayed = change(false);
        var cancelled = change(true);

        assertThat(delayed.cancelledTrips()).isEmpty();
        assertThat(delayed.feedTime()).isEqualTo(NOW);
        assertThat(delayed.estimates()).singleElement().satisfies(estimate -> {
            assertThat(estimate.tripRef()).isEqualTo("t");
            assertThat(estimate.serviceDate()).isEqualTo(LocalDate.of(2026, 12, 14));
            assertThat(estimate.delaySeconds()).isEqualTo(300);
            assertThat(estimate.skipped()).isFalse();
        });
        assertThat(cancelled.cancelledTrips()).containsExactly("t");
        assertThat(cancelled.estimates()).isEmpty();
    }

    @Test
    void readsPerStopEstimatesAndSkippedStops() throws IOException {
        var update = TripUpdate.newBuilder().setTrip(TripDescriptor.newBuilder().setTripId("t"))
                .addStopTimeUpdate(TripUpdate.StopTimeUpdate.newBuilder().setStopSequence(2).setStopId("b")
                        .setArrival(TripUpdate.StopTimeEvent.newBuilder().setTime(NOW.getEpochSecond() + 60)))
                .addStopTimeUpdate(TripUpdate.StopTimeUpdate.newBuilder().setStopSequence(3).setStopId("c")
                        .setScheduleRelationship(TripUpdate.StopTimeUpdate.ScheduleRelationship.SKIPPED));

        var reported = TripUpdatesParser.parse(feed(update), 7, "cm");

        assertThat(reported.sourceId()).isEqualTo(7);
        assertThat(reported.operatorSlug()).isEqualTo("cm");
        assertThat(reported.estimates()).hasSize(2);
        assertThat(reported.estimates().get(0).arrival()).isEqualTo(NOW.plusSeconds(60));
        assertThat(reported.estimates().get(0).stopSequence()).isEqualTo(2);
        assertThat(reported.estimates().get(1).skipped()).isTrue();
    }

    private static pt.emlinha.ingestion.ArrivalEstimatesReported change(boolean cancelled) throws IOException {
        var trip = TripDescriptor.newBuilder().setTripId("t").setStartDate("20261214");
        if (cancelled) {
            trip.setScheduleRelationship(TripDescriptor.ScheduleRelationship.CANCELED);
        }
        return TripUpdatesParser.parse(feed(TripUpdate.newBuilder().setTrip(trip).setDelay(300)), 1, "cm");
    }

    private static byte[] feed(TripUpdate.Builder update) {
        return FeedMessage.newBuilder()
                .setHeader(FeedHeader.newBuilder().setGtfsRealtimeVersion("2.0").setTimestamp(NOW.getEpochSecond()))
                .addEntity(FeedEntity.newBuilder().setId("1").setTripUpdate(update))
                .build().toByteArray();
    }
}
