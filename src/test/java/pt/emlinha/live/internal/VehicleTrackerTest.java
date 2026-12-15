package pt.emlinha.live.internal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static pt.emlinha.live.internal.TestTrips.DATE;
import static pt.emlinha.live.internal.TestTrips.OPERATOR;
import static pt.emlinha.live.internal.TestTrips.SCHEDULES;
import static pt.emlinha.live.internal.TestTrips.at;
import static pt.emlinha.live.internal.TestTrips.time;

import java.time.Instant;
import org.junit.jupiter.api.Test;
import pt.emlinha.ingestion.PositionReport;
import pt.emlinha.network.Schedules;
import pt.emlinha.shared.Confidence;
import pt.emlinha.shared.GeoPoint;
import pt.emlinha.shared.PublicId;

class VehicleTrackerTest {

    private static final Confidence TRUST = new Confidence(0.8);

    private static PositionReport report(GeoPoint position, String observedAt, String tripRef, String routeRef) {
        return new PositionReport("v1", position, time(observedAt), routeRef, tripRef, null, null, null, null, null);
    }

    private static TrackingResult track(TrackedVehicle previous, PositionReport report) {
        return VehicleTracker.track(previous, report, OPERATOR, TRUST, 7L, SCHEDULES);
    }

    private static TrackingResult onTrip(TrackedVehicle previous, double along, String observedAt) {
        return track(previous, report(at(along), observedAt, "t1", "l1"));
    }

    @Test
    void delayIsZeroWhenOnSchedule() {
        var result = onTrip(null, 500, "08:02:30");
        assertEquals(0, result.state().delaySeconds());
        assertEquals("cm:v1", result.state().vehicleId());
        assertEquals("s2", result.state().nextStopGtfsId());
        assertEquals(DATE, result.state().serviceDate());
        assertEquals(7L, result.state().sourceId());
        assertEquals(TRUST, result.state().confidence());
    }

    @Test
    void delayIsPositiveWhenLate() {
        assertEquals(120, onTrip(null, 500, "08:04:30").state().delaySeconds());
    }

    @Test
    void detectsPassageBetweenObservations() {
        var first = onTrip(null, 900, "08:04:00");
        assertTrue(first.passages().isEmpty());
        var second = onTrip(first.next(), 1100, "08:05:00");
        assertEquals(1, second.passages().size());
        var passage = second.passages().get(0);
        assertEquals("s2", passage.stopGtfsId());
        assertEquals(2, passage.stopSequence());
        assertEquals(time("08:04:30"), passage.passedAt());
        assertEquals(-30, passage.delaySeconds());
        assertEquals(new PublicId(OPERATOR, "t1"), passage.tripId());
        assertEquals(new PublicId(OPERATOR, "l1"), passage.lineId());
    }

    @Test
    void noPassageWhenProgressRegressesSlightly() {
        var first = onTrip(null, 1010, "08:05:10");
        var second = onTrip(first.next(), 990, "08:05:20");
        assertTrue(second.passages().isEmpty());
        assertEquals(first.state().progressMeters(), second.state().progressMeters());
    }

    @Test
    void offRouteKeepsProgressAndLowersConfidence() {
        var first = onTrip(null, 500, "08:02:30");
        var second = track(first.next(), report(new GeoPoint(39.002, -8.99), "08:03:00", "t1", "l1"));
        assertEquals(first.state().progressMeters(), second.state().progressMeters());
        assertEquals(first.state().delaySeconds(), second.state().delaySeconds());
        assertEquals(first.state().nextStopGtfsId(), second.state().nextStopGtfsId());
        assertEquals(0.8 * 0.7, second.state().confidence().value(), 1e-9);
        assertTrue(second.passages().isEmpty());
    }

    @Test
    void unknownTripShownWithoutTrip() {
        var result = track(null, report(at(500), "08:02:30", "ghost", "l9"));
        assertNull(result.state().tripId());
        assertEquals(new PublicId(OPERATOR, "l9"), result.state().lineId());
        assertEquals(0.8 * 0.5, result.state().confidence().value(), 1e-9);
        assertNull(result.state().progressMeters());
        assertTrue(result.passages().isEmpty());
    }

    @Test
    void noRefsMeansNoLine() {
        var result = track(null, report(at(500), "08:02:30", null, null));
        assertNull(result.state().lineId());
        assertNull(result.state().tripId());
        assertEquals(0.4, result.state().confidence().value(), 1e-9);
    }

    @Test
    void knownTripWithoutResolvableServiceDateBehavesAsUnknownTrip() {
        Schedules noDate = TestTrips.schedulesWithoutServiceDate();
        var result = VehicleTracker.track(null, report(at(500), "08:02:30", "t1", null), OPERATOR, TRUST, 7L,
                noDate);
        assertNull(result.state().tripId());
        assertEquals(new PublicId(OPERATOR, "l1"), result.state().lineId());
        assertEquals(0.4, result.state().confidence().value(), 1e-9);
        assertNull(result.state().delaySeconds());
    }

    @Test
    void tripChangeStartsFreshWithoutPassages() {
        var other = new TrackedVehicle(new PublicId(OPERATOR, "other"), DATE, 100.0, time("08:00:00"), 0, "s2");
        var result = onTrip(other, 1500, "08:07:00");
        assertTrue(result.passages().isEmpty());
        assertEquals(1500, result.state().progressMeters(), 1.0);
    }

    @Test
    void serviceDateChangeStartsFresh() {
        var yesterday = new TrackedVehicle(new PublicId(OPERATOR, "t1"), DATE.minusDays(1), 1900.0,
                time("08:00:00"), 0, "s3");
        var result = onTrip(yesterday, 300, "08:01:00");
        assertEquals(300, result.state().progressMeters(), 1.0);
        assertTrue(result.passages().isEmpty());
    }

    @Test
    void clampsDelayBeyondLastStop() {
        var result = onTrip(null, 2300, "08:11:30");
        assertEquals(90, result.state().delaySeconds());
        assertNull(result.state().nextStopGtfsId());
    }

    @Test
    void usesReportServiceDateWhenPresent() {
        var report = new PositionReport("v1", at(500), Instant.parse("2026-12-15T08:02:30Z"), null, "t1",
                DATE, null, null, 90.0, null);
        var result = VehicleTracker.track(null, report, OPERATOR, TRUST, 7L,
                TestTrips.schedulesWithoutServiceDate());
        assertEquals(DATE, result.state().serviceDate());
        assertEquals(90.0, result.state().bearing());
    }
}
