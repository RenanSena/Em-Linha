package pt.emlinha.adapter;

import static java.nio.charset.StandardCharsets.UTF_8;

import java.io.*;
import java.util.*;
import java.util.zip.ZipFile;
import org.apache.commons.csv.*;
import pt.emlinha.catalog.Catalog;

public class Schedule {
  public static Catalog read(File file) throws IOException {
    try (var zip = new ZipFile(file)) {
      return new Catalog(table(zip, true), table(zip, false));
    }
  }

  private static Map<String, String> table(ZipFile zip, boolean routes) throws IOException {
    var entry = zip.getEntry(routes ? "routes.txt" : "trips.txt");
    if (entry == null || entry.getSize() > 64000000) throw new IOException("Tabela inválida");
    var result = new HashMap<String, String>();
    var format = CSVFormat.DEFAULT.builder().setHeader().setSkipHeaderRecord(true).get();
    try (var reader = new BufferedReader(new InputStreamReader(zip.getInputStream(entry), UTF_8))) {
      reader.mark(1);
      if (reader.read() != 0xfeff) reader.reset();
      try (var rows = format.parse(reader)) {
        for (var row : rows) {
          var id = row.get(routes ? "route_id" : "trip_id");
          var value = routes ? name(row) : row.get("route_id");
          if (id.isBlank() || value.isBlank() || result.put(id, value) != null)
            throw new IOException("Registo GTFS inválido");
        }
      }
    }
    return result;
  }

  private static String name(CSVRecord row) {
    if (row.isSet("route_short_name") && !row.get("route_short_name").isBlank())
      return row.get("route_short_name");
    return row.get("route_long_name");
  }
}
