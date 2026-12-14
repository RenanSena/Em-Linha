package pt.emlinha.adapter;

import com.google.transit.realtime.GtfsRealtime.*;
import java.io.IOException;
import java.time.Instant;
import java.util.ArrayList;
import pt.emlinha.tracking.Snapshot;

public class Realtime {
  public static Snapshot read(byte[] data, Instant now) throws IOException {
    var feed = FeedMessage.parseFrom(data);
    var header = feed.getHeader();
    if (header.getIncrementality() != FeedHeader.Incrementality.FULL_DATASET)
      throw new IOException("É necessário um snapshot completo");
    var positions = new ArrayList<Snapshot.Position>();
    for (var entity : feed.getEntityList()) {
      var v = entity.getVehicle();
      if (!v.hasPosition() || entity.getIsDeleted()) continue;
      var point = v.getPosition();
      positions.add(
          new Snapshot.Position(
              entity.getId(),
              v.getTrip().getRouteId(),
              v.getTrip().getTripId(),
              point.getLatitude(),
              point.getLongitude(),
              Instant.ofEpochSecond(v.hasTimestamp() ? v.getTimestamp() : header.getTimestamp()),
              v.getTrip().getStartDate(),
              v.hasCurrentStopSequence() ? v.getCurrentStopSequence() : null,
              v.getStopId()));
    }
    return new Snapshot(Instant.ofEpochSecond(header.getTimestamp()), positions).validated(now);
  }
}
