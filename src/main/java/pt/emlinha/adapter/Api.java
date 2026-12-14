package pt.emlinha.adapter;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Duration;
import java.util.List;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.web.bind.annotation.*;
import pt.emlinha.tracking.Transit;
import pt.emlinha.tracking.Transit.*;

@RestController
@RequestMapping("/api")
public class Api {
  private final Transit transit;
  private final JourneyApi journeys;
  private final StringRedisTemplate redis;
  private final ObjectMapper json;
  static final String KEY = "emlinha:lines:v1";

  public Api(JourneyApi journeys, Transit transit, StringRedisTemplate redis, ObjectMapper json) {
    this.transit = transit;
    this.journeys = journeys;
    this.redis = redis;
    this.json = json;
  }

  @GetMapping("/lines")
  public List<Line> lines() {
    try {
      var cached = redis.opsForValue().get(KEY);
      if (cached != null) return List.of(json.readValue(cached, Line[].class));
    } catch (DataAccessException | JsonProcessingException ignored) {
      return transit.lines();
    }
    var result = transit.lines();
    try {
      redis.opsForValue().set(KEY, json.writeValueAsString(result), Duration.ofSeconds(30));
    } catch (DataAccessException | JsonProcessingException ignored) {
      // A indisponibilidade da cache não impede a consulta.
    }
    return result;
  }

  public record Marker(
      String id,
      double lat,
      double lon,
      java.time.Instant observed,
      String trip,
      String mode,
      pt.emlinha.journey.Timetable.Passage next) {}

  @GetMapping("/vehicles")
  public List<Marker> vehicles(@RequestParam String source, @RequestParam String line) {
    var table = journeys.network(source);
    var now = java.time.Instant.now();
    return transit.vehicles(source, line).stream()
        .map(
            v ->
                new Marker(
                    v.id(),
                    v.lat(),
                    v.lon(),
                    v.observed(),
                    v.trip(),
                    table == null ? null : table.mode(v.trip()),
                    table == null
                        ? null
                        : table.passage(v.trip(), v.date(), v.sequence(), v.stop(), now)))
        .toList();
  }
}
