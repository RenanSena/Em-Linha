package pt.emlinha.tracking;

import java.time.Instant;
import java.util.*;

public record Snapshot(Instant time, List<Position> positions) {
  public record Position(
      String id,
      String route,
      String trip,
      double lat,
      double lon,
      Instant observed,
      String date,
      Integer sequence,
      String stop) {
    public boolean valid(Instant now) {
      return !id.isBlank() && Math.abs(lat) <= 90 && Math.abs(lon) <= 180 && fresh(observed, now);
    }
  }

  private static boolean fresh(Instant time, Instant now) {
    return !time.isAfter(now.plusSeconds(30)) && time.isAfter(now.minusSeconds(120));
  }

  public Snapshot validated(Instant now) {
    if (!fresh(time, now)) throw new IllegalArgumentException("Snapshot expirado");
    return new Snapshot(time, positions.stream().filter(p -> p.valid(now)).toList());
  }

  public String resolve(Position p, Map<String, String> trips) {
    return p.route().isBlank() ? trips.get(p.trip()) : p.route();
  }
}
