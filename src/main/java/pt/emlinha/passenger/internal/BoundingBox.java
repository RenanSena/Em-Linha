package pt.emlinha.passenger.internal;

import java.util.regex.Pattern;

/** Geographic query window. Parsed from {@code minLon,minLat,maxLon,maxLat}; capped at 0.5 degrees per side. */
public record BoundingBox(double minLon, double minLat, double maxLon, double maxLat) {

    static final double MAX_SPAN_DEGREES = 0.5;
    private static final int COORDINATE_COUNT = 4;
    private static final Pattern NUMBER = Pattern.compile("[+-]?(\\d+\\.?\\d*|\\.\\d+)");
    private static final String FORMAT_MESSAGE = "Invalid bbox; expected minLon,minLat,maxLon,maxLat";

    public static BoundingBox parse(String value) {
        if (value == null) {
            throw new IllegalArgumentException(FORMAT_MESSAGE);
        }
        String[] parts = value.split(",", -1);
        if (parts.length != COORDINATE_COUNT) {
            throw new IllegalArgumentException(FORMAT_MESSAGE);
        }
        double[] numbers = new double[COORDINATE_COUNT];
        for (int i = 0; i < COORDINATE_COUNT; i++) {
            numbers[i] = parseNumber(parts[i].trim());
        }
        BoundingBox box = new BoundingBox(numbers[0], numbers[1], numbers[2], numbers[3]);
        box.validate();
        return box;
    }

    private static double parseNumber(String text) {
        if (!NUMBER.matcher(text).matches()) {
            throw new IllegalArgumentException(FORMAT_MESSAGE);
        }
        double number = Double.parseDouble(text);
        if (!Double.isFinite(number)) {
            throw new IllegalArgumentException(FORMAT_MESSAGE);
        }
        return number;
    }

    private void validate() {
        if (Math.abs(minLat) > 90 || Math.abs(maxLat) > 90) {
            throw new IllegalArgumentException("Invalid bbox; latitude must be within [-90, 90]");
        }
        if (Math.abs(minLon) > 180 || Math.abs(maxLon) > 180) {
            throw new IllegalArgumentException("Invalid bbox; longitude must be within [-180, 180]");
        }
        if (minLon > maxLon || minLat > maxLat) {
            throw new IllegalArgumentException("Invalid bbox; minimum must not exceed maximum");
        }
        if (maxLon - minLon > MAX_SPAN_DEGREES || maxLat - minLat > MAX_SPAN_DEGREES) {
            throw new IllegalArgumentException("Invalid bbox; each side must span at most 0.5 degrees");
        }
    }
}
