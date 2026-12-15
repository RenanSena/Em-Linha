package pt.emlinha.ingestion.internal;

import com.google.transit.realtime.GtfsRealtime.FeedEntity;
import com.google.transit.realtime.GtfsRealtime.FeedHeader;
import com.google.transit.realtime.GtfsRealtime.FeedMessage;
import com.google.transit.realtime.GtfsRealtime.VehiclePosition;
import java.io.IOException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import pt.emlinha.ingestion.PositionReport;
import pt.emlinha.shared.GeoPoint;

/** Reads a GTFS-RT VehiclePositions snapshot. Rejects partial feeds and feeds without a header timestamp. */
final class VehiclePositionsParser {

    /** Positions kept, plus how many entities were dropped for unusable coordinates. */
    record Parsed(List<PositionReport> positions, int invalidCoordinates) {
    }

    private VehiclePositionsParser() {
    }

    /** @param routeFilter route ids to keep; empty keeps every route */
    static Parsed parse(byte[] data, Set<String> routeFilter) throws IOException {
        FeedMessage feed = FeedMessage.parseFrom(data);
        FeedHeader header = feed.getHeader();
        FeedSupport.requireFullDataset(header);
        Instant headerTime = FeedSupport.requireTimestamp(header);

        List<PositionReport> positions = new ArrayList<>();
        int invalid = 0;
        for (FeedEntity entity : feed.getEntityList()) {
            if (entity.getIsDeleted() || !entity.hasVehicle() || !entity.getVehicle().hasPosition()) {
                continue;
            }
            VehiclePosition vehicle = entity.getVehicle();
            String routeRef = blankToNull(vehicle.getTrip().getRouteId());
            if (!routeFilter.isEmpty() && (routeRef == null || !routeFilter.contains(routeRef))) {
                continue;
            }
            var point = vehicle.getPosition();
            if (!PositionValidator.validCoordinates(point.getLatitude(), point.getLongitude())) {
                invalid++;
                continue;
            }
            positions.add(new PositionReport(vehicleRef(entity, vehicle),
                    new GeoPoint(point.getLatitude(), point.getLongitude()),
                    vehicle.hasTimestamp() ? Instant.ofEpochSecond(vehicle.getTimestamp()) : headerTime,
                    routeRef, blankToNull(vehicle.getTrip().getTripId()),
                    FeedSupport.serviceDate(vehicle.getTrip().getStartDate()),
                    vehicle.hasCurrentStopSequence() ? vehicle.getCurrentStopSequence() : null,
                    blankToNull(vehicle.getStopId()),
                    point.hasBearing() ? (double) point.getBearing() : null,
                    point.hasSpeed() ? (double) point.getSpeed() : null));
        }
        return new Parsed(positions, invalid);
    }

    private static String vehicleRef(FeedEntity entity, VehiclePosition vehicle) {
        String id = vehicle.getVehicle().getId();
        return id.isBlank() ? entity.getId() : id;
    }

    private static @Nullable String blankToNull(String value) {
        return value.isBlank() ? null : value;
    }
}
