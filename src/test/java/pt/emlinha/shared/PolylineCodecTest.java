package pt.emlinha.shared;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import org.junit.jupiter.api.Test;

class PolylineCodecTest {

    @Test
    void encodesGoogleReferenceExample() {
        assertEquals("_p~iF~ps|U_ulLnnqC_mqNvxq`@", PolylineCodec.encode(List.of(
                new GeoPoint(38.5, -120.2),
                new GeoPoint(40.7, -120.95),
                new GeoPoint(43.252, -126.453))));
    }
}
