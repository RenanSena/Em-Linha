package pt.emlinha.network.internal.gtfs;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import pt.emlinha.network.GtfsZipFixture;

class GtfsArchiveTest {

    @TempDir
    Path dir;

    @Test
    void failsWithIoExceptionNamingTheEntryWhenTableExceedsLimit() throws Exception {
        Path zip = GtfsZipFixture.write(dir.resolve("feed.zip"),
                Map.of("stops", "stop_id,stop_name\n" + "a,Stop A\n".repeat(5000)));

        try (GtfsArchive archive = new GtfsArchive(zip, 20_000)) {
            assertThatThrownBy(() -> archive.forEachRow("stops", row -> { }))
                    .isExactlyInstanceOf(IOException.class)
                    .hasMessageContaining("stops.txt");
        }
    }
}
