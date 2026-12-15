package pt.emlinha.live.internal;

import org.jspecify.annotations.Nullable;
import pt.emlinha.shared.GeoPoint;
import pt.emlinha.shared.Polyline;

/** Projects a position onto the trip shape and applies the "progress never goes backwards" rule. */
final class ShapeMatcher {

    static final double OFF_ROUTE_METERS = 100;
    /** Regressions up to this size are GPS noise. */
    static final double GPS_NOISE_METERS = 50;

    /** {@code progressMeters} is null when off route and there was no previous progress. */
    record Match(boolean offRoute, @Nullable Double progressMeters) {
    }

    private ShapeMatcher() {
    }

    static Match match(Polyline shape, GeoPoint position, @Nullable Double previousProgress) {
        Polyline.Projection projection = shape.project(position);
        if (projection.offsetMeters() > OFF_ROUTE_METERS) {
            return new Match(true, previousProgress);
        }
        return new Match(false, monotonic(projection.alongMeters(), previousProgress));
    }

    private static double monotonic(double projected, @Nullable Double previousProgress) {
        if (previousProgress == null || projected >= previousProgress) {
            return projected;
        }
        double regression = previousProgress - projected;
        if (regression <= GPS_NOISE_METERS) {
            return previousProgress;
        }
        // Larger regressions within the same trip are ignored too: progress never decreases in a trip.
        return previousProgress;
    }
}
