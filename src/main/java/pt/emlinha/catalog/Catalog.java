package pt.emlinha.catalog;

import java.util.Map;

public record Catalog(Map<String, String> lines, Map<String, String> trips) {
  public Catalog {
    lines = Map.copyOf(lines);
    trips = Map.copyOf(trips);
    if (lines.isEmpty() || trips.isEmpty() || !lines.keySet().containsAll(trips.values()))
      throw new IllegalArgumentException("Catálogo incompleto");
  }
}
