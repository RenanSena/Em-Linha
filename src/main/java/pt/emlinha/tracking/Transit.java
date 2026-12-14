package pt.emlinha.tracking;

import java.time.Instant;
import java.util.List;
import pt.emlinha.catalog.Catalog;

public interface Transit {
  record Line(String source, String id, String name) {}

  record Vehicle(
      String id,
      double lat,
      double lon,
      Instant observed,
      String trip,
      String date,
      Integer sequence,
      String stop) {}

  boolean known(String source, String digest);

  void replace(String source, String digest, Catalog catalog);

  void update(String source, Snapshot snapshot);

  List<Line> lines();

  List<Vehicle> vehicles(String source, String line);
}
