package pt.emlinha.adapter;

import java.nio.file.*;
import java.security.*;
import java.time.Instant;
import java.util.*;
import org.slf4j.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import pt.emlinha.tracking.Transit;

@Component
public class Importer {
  private static final Logger log = LoggerFactory.getLogger(Importer.class);
  private final Transit transit;
  private final JourneyApi journeys;
  private final Path root;
  private final Map<Path, Object> versions = new HashMap<>();

  public Importer(JourneyApi journeys, Transit transit, @Value("${feeds:feeds}") Path root) {
    this.transit = transit;
    this.journeys = journeys;
    this.root = root;
  }

  @Scheduled(fixedDelay = 15000)
  public synchronized void poll() throws java.io.IOException {
    if (!Files.isDirectory(root)) return;
    try (var dirs = Files.list(root)) {
      dirs.filter(p -> Files.isDirectory(p, LinkOption.NOFOLLOW_LINKS)).forEach(this::load);
    }
  }

  private void load(Path dir) {
    String source = dir.getFileName().toString();
    if (!source.matches("[a-z0-9_-]{1,60}")) return;
    try {
      Path zip = dir.resolve("gtfs.zip");
      var version = Files.getLastModifiedTime(zip);
      if (!version.equals(versions.get(zip))) {
        var hash = MessageDigest.getInstance("SHA-256");
        try (var stream = new DigestInputStream(Files.newInputStream(zip), hash)) {
          stream.transferTo(java.io.OutputStream.nullOutputStream());
        }
        var digest = HexFormat.of().formatHex(hash.digest());
        if (!transit.known(source, digest))
          transit.replace(source, digest, Schedule.read(zip.toFile()));
        try {
          journeys.publish(source, TimetableReader.read(zip.toFile()));
        } catch (Exception e) {
          log.warn("Horários inválidos em {}", source);
          journeys.clear(source);
        }
        versions.put(zip, version);
      }
      Path updates = dir.resolve("updates.pb");
      if (Files.isRegularFile(updates) && Files.size(updates) <= 16000000)
        try {
          journeys.update(source, TimetableReader.updates(Files.readAllBytes(updates)));
        } catch (Exception e) {
          log.warn("TripUpdates inválido em {}", source);
        }
      Path pb = dir.resolve("vehicles.pb");
      if (Files.isRegularFile(pb) && Files.size(pb) <= 16000000)
        transit.update(source, Realtime.read(Files.readAllBytes(pb), Instant.now()));
    } catch (Exception failure) {
      log.warn("Falha na importação de {} ({})", source, failure.getClass().getSimpleName());
    }
  }
}
