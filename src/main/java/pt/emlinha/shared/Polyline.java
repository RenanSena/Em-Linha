package pt.emlinha.shared;

import java.util.List;

/**
 * Ordered path over the Earth's surface. Distances along the path use a local equirectangular
 * approximation per segment, which is accurate at urban scale. Both {@link #project} and
 * {@link #pointAt} use the same approximation, so they are consistent with {@link #lengthMeters()}.
 */
public final class Polyline {

    private static final double METERS_PER_RADIAN = GeoPoint.EARTH_RADIUS_METERS;

    public record Projection(double alongMeters, double offsetMeters) {
    }

    private final List<GeoPoint> points;
    private final double[] cumulativeMeters;

    public Polyline(List<GeoPoint> points) {
        if (points == null || points.size() < 2) {
            throw new IllegalArgumentException("A polyline needs at least 2 points");
        }
        this.points = List.copyOf(points);
        this.cumulativeMeters = new double[this.points.size()];
        for (int i = 1; i < this.points.size(); i++) {
            cumulativeMeters[i] = cumulativeMeters[i - 1] + segmentLength(i - 1);
        }
    }

    public double lengthMeters() {
        return cumulativeMeters[cumulativeMeters.length - 1];
    }

    public Projection project(GeoPoint p) {
        Projection best = null;
        for (int i = 0; i < points.size() - 1; i++) {
            Projection candidate = projectOntoSegment(i, p);
            if (best == null || candidate.offsetMeters() < best.offsetMeters()) {
                best = candidate;
            }
        }
        return best;
    }

    public GeoPoint pointAt(double alongMeters) {
        double along = Math.max(0, Math.min(alongMeters, lengthMeters()));
        int segment = segmentContaining(along);
        double segmentLength = cumulativeMeters[segment + 1] - cumulativeMeters[segment];
        double fraction = segmentLength == 0 ? 0 : (along - cumulativeMeters[segment]) / segmentLength;
        GeoPoint a = points.get(segment);
        GeoPoint b = points.get(segment + 1);
        return new GeoPoint(a.lat() + fraction * (b.lat() - a.lat()), a.lon() + fraction * (b.lon() - a.lon()));
    }

    private int segmentContaining(double along) {
        int segment = 0;
        while (segment < points.size() - 2 && cumulativeMeters[segment + 1] < along) {
            segment++;
        }
        return segment;
    }

    private Projection projectOntoSegment(int index, GeoPoint p) {
        GeoPoint a = points.get(index);
        GeoPoint b = points.get(index + 1);
        double cosLat = cosOfMeanLatitude(a, b);
        double bx = deltaX(a, b, cosLat);
        double by = deltaY(a, b);
        double px = deltaX(a, p, cosLat);
        double py = deltaY(a, p);

        double squaredLength = bx * bx + by * by;
        double fraction = squaredLength == 0 ? 0 : clamp((px * bx + py * by) / squaredLength);
        double offset = Math.hypot(px - fraction * bx, py - fraction * by);
        double along = cumulativeMeters[index] + fraction * Math.sqrt(squaredLength);
        return new Projection(along, offset);
    }

    private double segmentLength(int index) {
        GeoPoint a = points.get(index);
        GeoPoint b = points.get(index + 1);
        return Math.hypot(deltaX(a, b, cosOfMeanLatitude(a, b)), deltaY(a, b));
    }

    private static double cosOfMeanLatitude(GeoPoint a, GeoPoint b) {
        return Math.cos(Math.toRadians((a.lat() + b.lat()) / 2));
    }

    private static double deltaX(GeoPoint from, GeoPoint to, double cosLat) {
        return Math.toRadians(to.lon() - from.lon()) * cosLat * METERS_PER_RADIAN;
    }

    private static double deltaY(GeoPoint from, GeoPoint to) {
        return Math.toRadians(to.lat() - from.lat()) * METERS_PER_RADIAN;
    }

    private static double clamp(double fraction) {
        return Math.max(0, Math.min(1, fraction));
    }
}
