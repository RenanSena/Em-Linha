package pt.emlinha;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import java.nio.file.*;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.context.*;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.containers.*;
import org.testcontainers.junit.jupiter.*;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.utility.DockerImageName;
import pt.emlinha.adapter.Importer;

@Testcontainers
@SpringBootTest(
    properties = {"springdoc.api-docs.enabled=true", "springdoc.swagger-ui.enabled=true"})
@AutoConfigureMockMvc
class ApiTest {
  @Container
  static PostgreSQLContainer<?> db =
      new PostgreSQLContainer<>(
          DockerImageName.parse("postgis/postgis:16-3.5-alpine")
              .asCompatibleSubstituteFor("postgres"));

  @Container
  static GenericContainer<?> redis =
      new GenericContainer<>("redis:7-alpine").withExposedPorts(6379);

  static Path feeds;

  @DynamicPropertySource
  static void properties(DynamicPropertyRegistry props) throws Exception {
    feeds = Files.createTempDirectory("feeds");
    props.add("feeds", feeds::toString);
    props.add("spring.datasource.url", db::getJdbcUrl);
    props.add("spring.datasource.username", db::getUsername);
    props.add("spring.datasource.password", db::getPassword);
    props.add("spring.data.redis.host", redis::getHost);
    props.add("spring.data.redis.port", redis::getFirstMappedPort);
  }

  @Test
  void imports(
      @Autowired Importer importer, @Autowired MockMvc api, @Autowired StringRedisTemplate cache)
      throws Exception {
    var dir = Files.createDirectory(feeds.resolve("test"));
    FeedTest.zip(dir.resolve("gtfs.zip"));
    Files.write(dir.resolve("vehicles.pb"), FeedTest.message(Instant.now().getEpochSecond()));
    importer.poll();
    api.perform(get("/api/lines")).andExpect(jsonPath("$[0].name").value("Sul, Norte"));
    assertTrue(cache.hasKey("emlinha:lines:v1"));
    api.perform(get("/api/vehicles?source=test&line=r"))
        .andExpect(jsonPath("$[0].lon").value(-9.0));
    api.perform(get("/api/stops?source=test")).andExpect(status().isOk());
    api.perform(get("/api/journeys?source=test&from=a")).andExpect(status().isOk());
    api.perform(get("/v3/api-docs")).andExpect(status().isOk());
    api.perform(get("/swagger-ui/index.html")).andExpect(status().isOk());
  }
}
