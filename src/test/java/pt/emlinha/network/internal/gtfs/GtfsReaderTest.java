package pt.emlinha.network.internal.gtfs;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import pt.emlinha.network.GtfsZipFixture;
import pt.emlinha.network.internal.gtfs.GtfsFeed.StopTime;
import pt.emlinha.shared.GeoPoint;
import pt.emlinha.shared.Polyline;

class GtfsReaderTest {

    private static final String ROUTES = "route_id,route_type,route_short_name\nr1,3,L1\nr2,3,L2";
    private static final String STOPS = """
            stop_id,stop_name,stop_lat,stop_lon,location_type
            a,A,39.0,-9.00,0
            b,B,39.0,-8.99,
            c,C,39.0,-8.98,0
            station,Station,39.0,-8.99,1
            """;
    private static final String SHAPES = """
            shape_id,shape_pt_lat,shape_pt_lon,shape_pt_sequence
            s1,39.0,-9.00,1
            s1,39.0,-8.98,2
            """;

    @TempDir
    Path dir;

    private Map<String, String> baseTables() {
        Map<String, String> tables = new LinkedHashMap<>();
        tables.put("agency", "agency_id,agency_timezone\nx,Europe/Madrid");
        tables.put("routes", ROUTES);
        tables.put("stops", STOPS);
        tables.put("shapes", SHAPES);
        tables.put("trips", "route_id,service_id,trip_id,shape_id\nr1,s,t1,s1");
        tables.put("stop_times", """
                trip_id,stop_id,stop_sequence,arrival_time,departure_time
                t1,a,1,08:00:00,08:00:00
                t1,b,2,08:05:00,08:05:00
                t1,c,3,08:10:00,08:10:00
                """);
        return tables;
    }

    private GtfsFeed read(Map<String, String> tables, Set<String> filter) throws Exception {
        return GtfsReader.read(GtfsZipFixture.write(dir.resolve("feed.zip"), tables), filter);
    }

    @Test
    void readsTripAfterMidnight() throws Exception {
        Map<String, String> tables = baseTables();
        tables.put("stop_times", """
                trip_id,stop_id,stop_sequence,arrival_time,departure_time
                t1,a,1,24:05:00,24:05:00
                t1,c,2,24:35:00,24:36:00
                """);

        GtfsFeed feed = read(tables, Set.of());

        assertThat(feed.stopTimes().getFirst().arrivalS()).isEqualTo(86700);
        assertThat(feed.stopTimes().getLast().departureS()).isEqualTo(24 * 3600 + 36 * 60);
    }

    @Test
    void stripsUtf8Bom() throws Exception {
        Map<String, String> tables = baseTables();
        tables.put("routes", "\uFEFF" + ROUTES);

        GtfsFeed feed = read(tables, Set.of());

        assertThat(feed.routes()).extracting(GtfsFeed.Route::id).containsExactly("r1", "r2");
    }

    @Test
    void generatesShapeFromStopsWhenShapesMissing() throws Exception {
        Map<String, String> tables = baseTables();
        tables.remove("shapes");
        tables.put("trips", "route_id,service_id,trip_id\nr1,s,t1");

        GtfsFeed feed = read(tables, Set.of());

        assertThat(feed.trips().getFirst().shapeId()).isEqualTo("gen:t1");
        assertThat(feed.shapes()).hasSize(1);
        assertThat(feed.shapes().getFirst().id()).isEqualTo("gen:t1");
        assertThat(feed.shapes().getFirst().points())
                .containsExactly(new GeoPoint(39.0, -9.00), new GeoPoint(39.0, -8.99), new GeoPoint(39.0, -8.98));
    }

    @Test
    void computesShapeDistWhenMissing() throws Exception {
        GtfsFeed feed = read(baseTables(), Set.of());

        Polyline shape = new Polyline(feed.shapes().getFirst().points());
        List<StopTime> times = feed.stopTimes();
        assertThat(times).hasSize(3);
        double previous = -1;
        for (StopTime time : times) {
            GeoPoint stop = feed.stops().stream()
                    .filter(s -> s.id().equals(time.stopId())).findFirst().orElseThrow().location();
            assertThat(time.shapeDistMeters()).isCloseTo(shape.project(stop).alongMeters(),
                    org.assertj.core.data.Offset.offset(1.0));
            assertThat(time.shapeDistMeters()).isGreaterThanOrEqualTo(previous);
            previous = time.shapeDistMeters();
        }
        assertThat(times.getLast().shapeDistMeters()).isGreaterThan(1000);
    }

    @Test
    void convertsShapeDistUnitsToMeters() throws Exception {
        Map<String, String> tables = baseTables();
        tables.put("stop_times", """
                trip_id,stop_id,stop_sequence,arrival_time,departure_time,shape_dist_traveled
                t1,a,1,08:00:00,08:00:00,0
                t1,b,2,08:05:00,08:05:00,0.9
                t1,c,3,08:10:00,08:10:00,1.7
                """);

        GtfsFeed feed = read(tables, Set.of());

        assertThat(feed.stopTimes().get(1).shapeDistMeters()).isBetween(800.0, 900.0);
        assertThat(feed.stopTimes().get(2).shapeDistMeters()).isBetween(1600.0, 1800.0);
    }

    @Test
    void routeFilterKeepsOnlySelectedRoutes() throws Exception {
        Map<String, String> tables = baseTables();
        tables.put("shapes", SHAPES + "s2,40.0,-8.00,1\ns2,40.0,-7.98,2\n");
        tables.put("stops", STOPS + "d,D,40.0,-8.00,0\ne,E,40.0,-7.98,0\n");
        tables.put("trips", "route_id,service_id,trip_id,shape_id\nr1,s,t1,s1\nr2,s,t2,s2");
        tables.put("stop_times", """
                trip_id,stop_id,stop_sequence,arrival_time,departure_time
                t1,a,1,08:00:00,08:00:00
                t1,c,2,08:10:00,08:10:00
                t2,d,1,09:00:00,09:00:00
                t2,e,2,09:10:00,09:10:00
                """);

        GtfsFeed feed = read(tables, Set.of("r1"));

        assertThat(feed.routes()).extracting(GtfsFeed.Route::id).containsExactly("r1");
        assertThat(feed.trips()).extracting(GtfsFeed.Trip::id).containsExactly("t1");
        assertThat(feed.shapes()).extracting(GtfsFeed.Shape::id).containsExactly("s1");
        assertThat(feed.stops()).extracting(GtfsFeed.Stop::id).containsExactlyInAnyOrder("a", "c");
        assertThat(feed.stopTimes()).extracting(StopTime::tripId).containsOnly("t1");
    }

    @Test
    void skipsFrequencyBasedTrips() throws Exception {
        Map<String, String> tables = baseTables();
        tables.put("trips", "route_id,service_id,trip_id,shape_id\nr1,s,t1,s1\nr1,s,t2,s1");
        tables.put("stop_times", """
                trip_id,stop_id,stop_sequence,arrival_time,departure_time
                t1,a,1,08:00:00,08:00:00
                t1,c,2,08:10:00,08:10:00
                t2,a,1,09:00:00,09:00:00
                t2,c,2,09:10:00,09:10:00
                """);
        tables.put("frequencies", "trip_id,start_time,end_time,headway_secs\nt2,06:00:00,22:00:00,600");

        GtfsFeed feed = read(tables, Set.of());

        assertThat(feed.trips()).extracting(GtfsFeed.Trip::id).containsExactly("t1");
        assertThat(feed.stopTimes()).extracting(StopTime::tripId).containsOnly("t1");
    }

    @Test
    void interpolatesBlankIntermediateTimes() throws Exception {
        Map<String, String> tables = baseTables();
        tables.put("stop_times", """
                trip_id,stop_id,stop_sequence,arrival_time,departure_time
                t1,a,1,08:00:00,08:00:00
                t1,b,2,,
                t1,c,3,08:10:00,08:10:00
                """);

        GtfsFeed feed = read(tables, Set.of());

        StopTime middle = feed.stopTimes().get(1);
        assertThat(middle.arrivalS()).isEqualTo(8 * 3600 + 5 * 60);
        assertThat(middle.departureS()).isEqualTo(8 * 3600 + 5 * 60);
    }

    @Test
    void copiesSingleBlankTimeToTheOtherColumn() throws Exception {
        Map<String, String> tables = baseTables();
        tables.put("stop_times", """
                trip_id,stop_id,stop_sequence,arrival_time,departure_time
                t1,a,1,,08:00:00
                t1,c,2,08:10:00,
                """);

        GtfsFeed feed = read(tables, Set.of());

        assertThat(feed.stopTimes().getFirst().arrivalS()).isEqualTo(8 * 3600);
        assertThat(feed.stopTimes().getLast().departureS()).isEqualTo(8 * 3600 + 600);
    }

    @Test
    void readsTimezoneAndDefaultsToLisbon() throws Exception {
        assertThat(read(baseTables(), Set.of()).timezone()).isEqualTo("Europe/Madrid");

        Map<String, String> tables = baseTables();
        tables.put("agency", "agency_id,agency_name\nx,Operator");
        assertThat(read(tables, Set.of()).timezone()).isEqualTo("Europe/Lisbon");
    }

    @Test
    void parsesPickupDropOffAndStopsOnlyBoardingLocations() throws Exception {
        Map<String, String> tables = baseTables();
        tables.put("stop_times", """
                trip_id,stop_id,stop_sequence,arrival_time,departure_time,pickup_type,drop_off_type
                t1,a,1,08:00:00,08:00:00,0,1
                t1,c,2,08:10:00,08:10:00,1,
                """);

        GtfsFeed feed = read(tables, Set.of());

        assertThat(feed.stopTimes().getFirst().pickup()).isTrue();
        assertThat(feed.stopTimes().getFirst().dropOff()).isFalse();
        assertThat(feed.stopTimes().getLast().pickup()).isFalse();
        assertThat(feed.stopTimes().getLast().dropOff()).isTrue();
        assertThat(feed.stops()).extracting(GtfsFeed.Stop::id).doesNotContain("station");
    }

    /** The published MOBILIS feed has a header and one row of bare commas in every table. */
    @Test
    void ignoresRowsWithOnlyBlankValues() throws Exception {
        Map<String, String> tables = baseTables();
        tables.put("routes", ROUTES + "\n,,");
        tables.put("stops", STOPS + ",,,,\n");
        tables.put("trips", "route_id,service_id,trip_id,shape_id\nr1,s,t1,s1\n,,,");

        GtfsFeed feed = read(tables, Set.of());

        assertThat(feed.routes()).extracting(GtfsFeed.Route::id).containsExactly("r1", "r2");
        assertThat(feed.trips()).hasSize(1);
    }

    @Test
    void digestIsSha256Hex() throws Exception {
        Path zip = GtfsZipFixture.write(dir.resolve("feed.zip"), baseTables());

        assertThat(GtfsReader.digest(zip)).matches("[0-9a-f]{64}").isEqualTo(GtfsReader.digest(zip));
    }
}
