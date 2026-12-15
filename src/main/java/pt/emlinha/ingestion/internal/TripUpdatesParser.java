package pt.emlinha.ingestion.internal;

import com.google.transit.realtime.GtfsRealtime.FeedEntity;
import com.google.transit.realtime.GtfsRealtime.FeedMessage;
import com.google.transit.realtime.GtfsRealtime.TripDescriptor;
import com.google.transit.realtime.GtfsRealtime.TripUpdate;
import com.google.transit.realtime.GtfsRealtime.TripUpdate.StopTimeEvent;
import com.google.transit.realtime.GtfsRealtime.TripUpdate.StopTimeUpdate;
import java.io.IOException;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import pt.emlinha.ingestion.ArrivalEstimate;
import pt.emlinha.ingestion.ArrivalEstimatesReported;

/** Reads a GTFS-RT TripUpdates snapshot into cancelled trips and per-stop (or per-trip) delay estimates. */
final class TripUpdatesParser {

    private TripUpdatesParser() {
    }

    static ArrivalEstimatesReported parse(byte[] data, long sourceId, String operatorSlug) throws IOException {
        FeedMessage feed = FeedMessage.parseFrom(data);
        FeedSupport.requireFullDataset(feed.getHeader());
        Instant feedTime = FeedSupport.requireTimestamp(feed.getHeader());

        Set<String> cancelled = new HashSet<>();
        List<ArrivalEstimate> estimates = new ArrayList<>();
        for (FeedEntity entity : feed.getEntityList()) {
            if (entity.getIsDeleted() || !entity.hasTripUpdate()) {
                continue;
            }
            TripUpdate update = entity.getTripUpdate();
            TripDescriptor trip = update.getTrip();
            if (trip.getTripId().isBlank()) {
                continue;
            }
            if (trip.getScheduleRelationship() == TripDescriptor.ScheduleRelationship.CANCELED) {
                cancelled.add(trip.getTripId());
                continue;
            }
            readEstimates(update, estimates);
        }
        return new ArrivalEstimatesReported(sourceId, operatorSlug, feedTime, Set.copyOf(cancelled),
                List.copyOf(estimates));
    }

    private static void readEstimates(TripUpdate update, List<ArrivalEstimate> out) {
        TripDescriptor trip = update.getTrip();
        LocalDate serviceDate = FeedSupport.serviceDate(trip.getStartDate());
        if (update.getStopTimeUpdateCount() == 0) {
            if (update.hasDelay()) {
                out.add(new ArrivalEstimate(trip.getTripId(), serviceDate, null, null, null, update.getDelay(),
                        false));
            }
            return;
        }
        for (StopTimeUpdate stop : update.getStopTimeUpdateList()) {
            StopTimeEvent event = stop.hasArrival() ? stop.getArrival() : stop.getDeparture();
            out.add(new ArrivalEstimate(trip.getTripId(), serviceDate,
                    stop.hasStopSequence() ? stop.getStopSequence() : null,
                    stop.getStopId().isBlank() ? null : stop.getStopId(),
                    event.hasTime() ? Instant.ofEpochSecond(event.getTime()) : null,
                    event.hasDelay() ? event.getDelay() : null,
                    stop.getScheduleRelationship() == StopTimeUpdate.ScheduleRelationship.SKIPPED));
        }
    }
}
