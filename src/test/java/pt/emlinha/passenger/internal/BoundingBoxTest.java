package pt.emlinha.passenger.internal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class BoundingBoxTest {

    @Test
    void parsesValidBox() {
        assertEquals(new BoundingBox(-8.81, 39.74, -8.80, 39.75), BoundingBox.parse("-8.81,39.74,-8.80,39.75"));
    }

    @Test
    void containsPointsInsideAndOnEdgesOnly() {
        BoundingBox box = new BoundingBox(-8.81, 39.74, -8.80, 39.75);
        assertEquals(true, box.contains(new pt.emlinha.shared.GeoPoint(39.745, -8.805)));
        assertEquals(true, box.contains(new pt.emlinha.shared.GeoPoint(39.74, -8.81)));
        assertEquals(false, box.contains(new pt.emlinha.shared.GeoPoint(39.751, -8.805)));
        assertEquals(false, box.contains(new pt.emlinha.shared.GeoPoint(39.745, -8.799)));
    }

    @Test
    void acceptsSpanOfExactlyHalfDegree() {
        BoundingBox.parse("-9,39,-8.5,39.5");
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "1,2,3", "1,2,3,4,5", "a,b,c,d", "NaN,1,2,3", "Infinity,1,2,3", "1,2,,4",
            "-8.80,39.74,-8.81,39.75", "-8.81,39.75,-8.80,39.74", "-9,39,-8,39.1", "-8.9,39,-8.8,40",
            "-8,89.9,-7.9,90.1", "179.9,0,180.1,0.1", "-181,0,-180.9,0.1"})
    void rejectsInvalidBoxWithSafeMessage(String value) {
        var exception = assertThrows(IllegalArgumentException.class, () -> BoundingBox.parse(value));
        assertEquals(true, exception.getMessage().startsWith("Invalid bbox"));
    }

    @Test
    void constructorCannotBypassValidation() {
        assertThrows(IllegalArgumentException.class, () -> new BoundingBox(0, 0, 5, 5));
        assertThrows(IllegalArgumentException.class, () -> new BoundingBox(Double.NaN, 0, 0.1, 0.1));
    }

    @Test
    void rejectsNull() {
        assertThrows(IllegalArgumentException.class, () -> BoundingBox.parse(null));
    }
}
