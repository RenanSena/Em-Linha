package pt.emlinha.network.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.offset;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import pt.emlinha.network.GtfsZipFixture;
import pt.emlinha.network.Journey;
import pt.emlinha.network.ScheduledCall;
import pt.emlinha.network.TripPlan;
import pt.emlinha.network.internal.gtfs.GtfsReader;
import pt.emlinha.shared.PublicId;

class TimetableTest {

    private static final Instant NOW = Instant.parse("2026-12-15T00:01:00Z");

    @TempDir
    Path dir;

    /** The legacy JourneyTest feed: one train trip running only on 2026-12-14, departing at 24:05. */
    private Timetable afterMidnightFeed(String calendar) throws IOException {
        Map<String, String> tables = new LinkedHashMap<>();
        tables.put("routes", "route_id,route_type,route_short_name\nr,2,IC");
        tables.put("trips", "route_id,service_id,trip_id,trip_headsign\nr,s,t,Bee");
        tables.put("calendar_dates", "service_id,date,exception_type\ns,20261214,1\ns,20261215,2");
        tables.put("stops", "stop_id,stop_name,stop_lat,stop_lon\na,A,39,-9\nb,B,39,-8");
        tables.put("stop_times", """
                trip_id,stop_id,stop_sequence,arrival_time,departure_time
                t,a,1,24:05:00,24:05:00
                t,b,2,24:35:00,24:35:00
                """);
        if (calendar != null) {
            tables.put("calendar", calendar);
        }
        Path zip = GtfsZipFixture.write(dir.resolve("timing.zip"), tables);
        return new Timetable("op", GtfsReader.read(zip, Set.of()), false);
    }

    private Timetable afterMidnightFeed() throws IOException {
        return afterMidnightFeed(null);
    }

    @Test
    void tripAfterMidnightBelongsToPreviousServiceDay() throws IOException {
        List<ScheduledCall> calls = afterMidnightFeed().callsAt("a", NOW, NOW.plusSeconds(3600));

        assertThat(calls).singleElement().satisfies(call -> {
            assertThat(call.tripId()).isEqualTo(new PublicId("op", "t"));
            assertThat(call.lineId()).isEqualTo(new PublicId("op", "r"));
            assertThat(call.headsign()).isEqualTo("Bee");
            assertThat(call.serviceDate()).isEqualTo(LocalDate.of(2026, 12, 14));
            assertThat(call.stopSequence()).isEqualTo(1);
            assertThat(call.scheduledArrival()).isEqualTo(Instant.parse("2026-12-15T00:05:00Z"));
            assertThat(call.scheduledDeparture()).isEqualTo(Instant.parse("2026-12-15T00:05:00Z"));
            assertThat(call.lastStopName()).isEqualTo("B");
        });
    }

    @Test
    void callsAtExcludesDeparturesOutsideWindow() throws IOException {
        Timetable timetable = afterMidnightFeed();

        assertThat(timetable.callsAt("a", NOW, Instant.parse("2026-12-15T00:05:00Z"))).isEmpty();
        assertThat(timetable.callsAt("a", Instant.parse("2026-12-15T00:05:01Z"), NOW.plusSeconds(3600))).isEmpty();
    }

    @Test
    void terminusAndDropOffOnlyStopsYieldNoCall() throws IOException {
        Map<String, String> tables = new LinkedHashMap<>();
        tables.put("routes", "route_id,route_type\nr,3");
        tables.put("trips", "route_id,service_id,trip_id\nr,s,t");
        tables.put("calendar_dates", "service_id,date,exception_type\ns,20261215,1");
        tables.put("stops", "stop_id,stop_name,stop_lat,stop_lon\na,A,39,-9\nb,B,39,-8.9\nc,C,39,-8.8");
        tables.put("stop_times", """
                trip_id,stop_id,stop_sequence,arrival_time,departure_time,pickup_type,drop_off_type
                t,a,1,08:00:00,08:00:00,0,1
                t,b,2,08:05:00,08:05:00,1,0
                t,c,3,08:10:00,08:10:00,0,0
                """);
        Timetable timetable = new Timetable("op",
                GtfsReader.read(GtfsZipFixture.write(dir.resolve("pickup.zip"), tables), Set.of()), false);
        Instant from = Instant.parse("2026-12-15T00:00:00Z");
        Instant to = Instant.parse("2026-12-16T00:00:00Z");

        assertThat(timetable.callsAt("a", from, to)).hasSize(1);
        assertThat(timetable.callsAt("b", from, to)).isEmpty();
        assertThat(timetable.callsAt("c", from, to)).isEmpty();
    }

    @Test
    void resolveServiceDateWithoutStartDate() throws IOException {
        assertThat(afterMidnightFeed().resolveServiceDate("t", Instant.parse("2026-12-15T00:10:00Z")))
                .contains(LocalDate.of(2026, 12, 14));
    }

    @Test
    void resolveServiceDateIsEmptyOutsideEveryWindow() throws IOException {
        assertThat(afterMidnightFeed().resolveServiceDate("t", Instant.parse("2026-12-15T12:00:00Z"))).isEmpty();
    }

    @Test
    void resolveServiceDatePicksClosestMidpointWhenWindowsOverlap() throws IOException {
        Map<String, String> tables = new LinkedHashMap<>();
        tables.put("routes", "route_id,route_type\nr,3");
        tables.put("trips", "route_id,service_id,trip_id\nr,s,t");
        tables.put("calendar", """
                service_id,monday,tuesday,wednesday,thursday,friday,saturday,sunday,start_date,end_date
                s,1,1,1,1,1,1,1,20261201,20261231
                """);
        tables.put("stops", "stop_id,stop_name,stop_lat,stop_lon\na,A,39,-9\nb,B,39,-8");
        tables.put("stop_times", """
                trip_id,stop_id,stop_sequence,arrival_time,departure_time
                t,a,1,12:00:00,12:00:00
                t,b,2,36:00:00,36:00:00
                """);
        Timetable timetable = new Timetable("op",
                GtfsReader.read(GtfsZipFixture.write(dir.resolve("long.zip"), tables), Set.of()), false);

        // Windows of the 14th (11:30 14th .. 12:30 15th, midpoint 00:00 15th) and the 15th (11:30 15th ..
        // 12:30 16th, midpoint 00:00 16th) overlap between 11:30 and 12:30 on the 15th.
        assertThat(timetable.resolveServiceDate("t", Instant.parse("2026-12-15T11:45:00Z")))
                .contains(LocalDate.of(2026, 12, 14));
        assertThat(timetable.resolveServiceDate("t", Instant.parse("2026-12-15T12:15:00Z")))
                .contains(LocalDate.of(2026, 12, 15));
    }

    @Test
    void exceptionRemovesService() throws IOException {
        Timetable timetable = afterMidnightFeed("""
                service_id,monday,tuesday,wednesday,thursday,friday,saturday,sunday,start_date,end_date
                s,1,1,1,1,1,1,1,20261201,20261231
                """);

        List<ScheduledCall> calls = timetable.callsAt("a", Instant.parse("2026-12-15T12:00:00Z"),
                Instant.parse("2026-12-17T12:00:00Z"));

        assertThat(calls).extracting(ScheduledCall::serviceDate).containsExactly(LocalDate.of(2026, 12, 16));
    }

    @Test
    void journeysKeepCurrentBehaviour() throws IOException {
        Timetable timetable = afterMidnightFeed();

        List<Journey> journeys = timetable.journeys("a", "b", NOW);
        assertThat(journeys.getFirst().routeType()).isEqualTo(2);
        assertThat(journeys.getFirst().name()).isEqualTo("IC");
        assertThat(journeys.getFirst().departure()).isEqualTo(Instant.parse("2026-12-15T00:05:00Z"));
        assertThat(journeys.getFirst().arrival()).isEqualTo(Instant.parse("2026-12-15T00:35:00Z"));
        assertThat(timetable.journeys("b", "a", NOW)).isEmpty();
        assertThat(timetable.journeys("a", "b", NOW.plusSeconds(86400))).isEmpty();
    }

    @Test
    void journeysWithoutDestinationUseHeadsign() throws IOException {
        assertThat(afterMidnightFeed().journeys("a", null, NOW))
                .extracting(Journey::destination).containsExactly("Bee");
    }

    @Test
    void dstTransitionUsesNoonMinusTwelve() throws IOException {
        assertThat(afterMidnightFeed().toInstant(LocalDate.of(2026, 3, 29), 8 * 3600))
                .isEqualTo(Instant.parse("2026-03-29T07:00:00Z"));
        assertThat(afterMidnightFeed().toInstant(LocalDate.of(2026, 3, 28), 25 * 3600 + 600))
                .isEqualTo(Instant.parse("2026-03-29T01:10:00Z"));
    }

    @Test
    void tripPlanHasStopsAlongShape() throws IOException {
        TripPlan plan = afterMidnightFeed().trip("t").orElseThrow();

        assertThat(plan.tripId()).isEqualTo(new PublicId("op", "t"));
        assertThat(plan.lineId()).isEqualTo(new PublicId("op", "r"));
        assertThat(plan.headsign()).isEqualTo("Bee");
        assertThat(plan.stops()).extracting(TripPlan.TripStop::stopGtfsId).containsExactly("a", "b");
        assertThat(plan.stops().getFirst().departureSeconds()).isEqualTo(24 * 3600 + 300);
        assertThat(plan.stops().getLast().alongMeters()).isCloseTo(plan.shape().lengthMeters(), offset(1.0));
    }

    @Test
    void unknownTripOrStopYieldsEmpty() throws IOException {
        Timetable timetable = afterMidnightFeed();

        assertThat(timetable.trip("nope")).isEmpty();
        assertThat(timetable.resolveServiceDate("nope", NOW)).isEmpty();
        assertThat(timetable.callsAt("nope", NOW, NOW.plusSeconds(3600))).isEmpty();
        assertThat(timetable.journeys("nope", null, NOW)).isEmpty();
    }
}
