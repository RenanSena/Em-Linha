package pt.emlinha.shared;

import java.util.List;

/** Google Encoded Polyline Algorithm Format, precision 5. */
public final class PolylineCodec {

    private static final double PRECISION = 1e5;

    private PolylineCodec() {
    }

    public static String encode(List<GeoPoint> points) {
        var encoded = new StringBuilder();
        long previousLat = 0;
        long previousLon = 0;
        for (GeoPoint point : points) {
            long lat = Math.round(point.lat() * PRECISION);
            long lon = Math.round(point.lon() * PRECISION);
            appendValue(encoded, lat - previousLat);
            appendValue(encoded, lon - previousLon);
            previousLat = lat;
            previousLon = lon;
        }
        return encoded.toString();
    }

    private static void appendValue(StringBuilder out, long delta) {
        long remaining = delta < 0 ? ~(delta << 1) : delta << 1;
        while (remaining >= 0x20) {
            out.append((char) ((0x20 | (remaining & 0x1f)) + 63));
            remaining >>= 5;
        }
        out.append((char) (remaining + 63));
    }
}
