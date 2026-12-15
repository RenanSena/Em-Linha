package pt.emlinha.live.internal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static pt.emlinha.live.internal.TestTrips.SHAPE;
import static pt.emlinha.live.internal.TestTrips.at;

import org.junit.jupiter.api.Test;
import pt.emlinha.shared.GeoPoint;

class ShapeMatcherTest {

    @Test
    void projectsOnRoutePosition() {
        var match = ShapeMatcher.match(SHAPE, at(700), null);
        assertFalse(match.offRoute());
        assertEquals(700, match.progressMeters(), 1.0);
    }

    @Test
    void ignoresSmallRegression() {
        assertEquals(700.0, ShapeMatcher.match(SHAPE, at(670), 700.0).progressMeters(), 0.001);
    }

    @Test
    void ignoresLargeRegressionInSameTrip() {
        assertEquals(700.0, ShapeMatcher.match(SHAPE, at(300), 700.0).progressMeters(), 0.001);
    }

    @Test
    void offRouteKeepsPreviousProgress() {
        GeoPoint far = new GeoPoint(39.002, -8.99);
        var match = ShapeMatcher.match(SHAPE, far, 700.0);
        assertTrue(match.offRoute());
        assertEquals(700.0, match.progressMeters());
    }

    @Test
    void offRouteWithoutPreviousProgressHasNoProgress() {
        var match = ShapeMatcher.match(SHAPE, new GeoPoint(39.002, -8.99), null);
        assertTrue(match.offRoute());
        assertNull(match.progressMeters());
    }
}
