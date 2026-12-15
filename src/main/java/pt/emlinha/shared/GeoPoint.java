package pt.emlinha.shared;

public record GeoPoint(double lat, double lon) {

    static final double EARTH_RADIUS_METERS = 6_371_000;

    public GeoPoint {
        if (!(Math.abs(lat) <= 90)) {
            throw new IllegalArgumentException("Latitude out of range [-90, 90]: " + lat);
        }
        if (!(Math.abs(lon) <= 180)) {
            throw new IllegalArgumentException("Longitude out of range [-180, 180]: " + lon);
        }
    }

    /** Great-circle distance using the haversine formula. */
    public double distanceMeters(GeoPoint other) {
        double dLat = Math.toRadians(other.lat - lat);
        double dLon = Math.toRadians(other.lon - lon);
        double a = Math.pow(Math.sin(dLat / 2), 2)
                + Math.cos(Math.toRadians(lat)) * Math.cos(Math.toRadians(other.lat))
                * Math.pow(Math.sin(dLon / 2), 2);
        return 2 * EARTH_RADIUS_METERS * Math.asin(Math.min(1, Math.sqrt(a)));
    }
}
