package pt.emlinha.passenger.internal;

import java.util.regex.Pattern;
import pt.emlinha.shared.GeoPoint;
import pt.emlinha.shared.InvalidRequestException;

/** Geographic query window, capped at 0.5 degrees per side. Parsed from {@code minLon,minLat,maxLon,maxLat}. */
public record BoundingBox(double minLon, double minLat, double maxLon, double maxLat) {

    static final double MAX_SPAN_DEGREES = 0.5;
    private static final int COORDINATE_COUNT = 4;
    private static final Pattern NUMBER = Pattern.compile("[+-]?(\\d+\\.?\\d*|\\.\\d+)");
    private static final String FORMAT_MESSAGE = "Invalid bbox; expected minLon,minLat,maxLon,maxLat";

    public BoundingBox {
        if (!finite(minLon, minLat, maxLon, maxLat)) {
            throw new InvalidRequestException(FORMAT_MESSAGE);
        }
        if (Math.abs(minLat) > 90 || Math.abs(maxLat) > 90) {
            throw new InvalidRequestException("Invalid bbox; latitude must be within [-90, 90]");
        }
        if (Math.abs(minLon) > 180 || Math.abs(maxLon) > 180) {
            throw new InvalidRequestException("Invalid bbox; longitude must be within [-180, 180]");
        }
        if (minLon > maxLon || minLat > maxLat) {
            throw new InvalidRequestException("Invalid bbox; minimum must not exceed maximum");
        }
        if (maxLon - minLon > MAX_SPAN_DEGREES || maxLat - minLat > MAX_SPAN_DEGREES) {
            throw new InvalidRequestException("Invalid bbox; each side must span at most 0.5 degrees");
        }
    }

    public static BoundingBox parse(String value) {
        if (value == null) {
            throw new InvalidRequestException(FORMAT_MESSAGE);
        }
        String[] parts = value.split(",", -1);
        if (parts.length != COORDINATE_COUNT) {
            throw new InvalidRequestException(FORMAT_MESSAGE);
        }
        return new BoundingBox(parseNumber(parts[0]), parseNumber(parts[1]), parseNumber(parts[2]),
                parseNumber(parts[3]));
    }

    /** Edges are inclusive. */
    public boolean contains(GeoPoint point) {
        return point.lon() >= minLon && point.lon() <= maxLon && point.lat() >= minLat && point.lat() <= maxLat;
    }

    private static double parseNumber(String part) {
        String text = part.trim();
        if (!NUMBER.matcher(text).matches()) {
            throw new InvalidRequestException(FORMAT_MESSAGE);
        }
        return Double.parseDouble(text);
    }

    private static boolean finite(double... values) {
        for (double value : values) {
            if (!Double.isFinite(value)) {
                return false;
            }
        }
        return true;
    }
}
