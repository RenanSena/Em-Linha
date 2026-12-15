package pt.emlinha.shared;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import org.junit.jupiter.api.Test;

class PolylineTest {

    private final Polyline line = new Polyline(List.of(
            new GeoPoint(39.0, -9.0),
            new GeoPoint(39.0, -8.99),
            new GeoPoint(39.01, -8.99)));

    @Test
    void projectsOntoNearestSegment() {
        var projection = line.project(new GeoPoint(39.0001, -8.995));
        assertEquals(432.1, projection.alongMeters(), 2.0);
        assertEquals(11.1, projection.offsetMeters(), 1.0);
    }

    @Test
    void projectionBeyondEndClampsToLength() {
        assertEquals(line.lengthMeters(), line.project(new GeoPoint(39.02, -8.99)).alongMeters(), 0.5);
    }

    @Test
    void pointAtRoundTripsWithProject() {
        var point = line.pointAt(1500);
        assertEquals(1500, line.project(point).alongMeters(), 1.0);
    }

    @Test
    void pointAtClampsToBounds() {
        assertEquals(line.pointAt(0), line.pointAt(-10));
        assertEquals(line.pointAt(line.lengthMeters()), line.pointAt(line.lengthMeters() + 100));
    }
}
