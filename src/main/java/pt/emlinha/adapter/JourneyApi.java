package pt.emlinha.adapter;

import java.time.Instant;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.web.bind.annotation.*;
import pt.emlinha.journey.Timetable;

@RestController
@RequestMapping("/api")
public class JourneyApi {
  private final Map<String, Timetable> networks = new ConcurrentHashMap<>();

  Timetable network(String source) {
    return networks.get(source);
  }

  void clear(String source) {
    networks.remove(source);
  }

  void publish(String source, Timetable table) {
    networks.put(source, table);
  }

  void update(String source, Timetable.Updates change) {
    var table = networks.get(source);
    if (table != null) table.accept(change, Instant.now());
  }

  @GetMapping("/stops")
  public Collection<Timetable.Stop> stops(@RequestParam String source) {
    var table = networks.get(source);
    return table == null ? List.of() : table.stops();
  }

  @GetMapping("/journeys")
  public List<Timetable.Ride> find(
      @RequestParam String source,
      @RequestParam String from,
      @RequestParam(required = false) String to) {
    var table = networks.get(source);
    return table == null ? List.of() : table.find(from, to, Instant.now());
  }
}
