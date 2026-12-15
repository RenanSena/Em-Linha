package pt.emlinha.network.internal.gtfs;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import pt.emlinha.network.internal.gtfs.GtfsFeed.StopTime;
import pt.emlinha.shared.GeoPoint;
import pt.emlinha.shared.Polyline;

/** Turns the raw stop times of one trip into complete ones: shape distances and no blank times. */
final class StopTimeCompleter {

    /** A stop time as read from the file; times are null when blank. */
    record RawStopTime(String stopId, int stopSequence, Integer arrivalS, Integer departureS,
                       boolean pickup, boolean dropOff) {
    }

    private StopTimeCompleter() {
    }

    /**
     * Returns the completed stop times, or empty when the trip cannot be completed (its first or last
     * stop has no time at all).
     */
    static Optional<List<StopTime>> complete(String tripId, List<RawStopTime> raw, List<GeoPoint> stopLocations,
                                             Polyline shape) {
        double[] distances = projectMonotonic(stopLocations, shape);
        int[] arrivals = new int[raw.size()];
        int[] departures = new int[raw.size()];
        if (!fillTimes(raw, distances, arrivals, departures)) {
            return Optional.empty();
        }
        List<StopTime> completed = new ArrayList<>(raw.size());
        for (int i = 0; i < raw.size(); i++) {
            RawStopTime r = raw.get(i);
            completed.add(new StopTime(tripId, r.stopSequence(), r.stopId(), arrivals[i], departures[i],
                    distances[i], r.pickup(), r.dropOff()));
        }
        return Optional.of(completed);
    }

    /**
     * Projects every stop onto the shape. On loops or self-overlapping shapes a stop may project behind the
     * previous one; the previous value is used instead so distances never decrease along the trip.
     */
    private static double[] projectMonotonic(List<GeoPoint> stopLocations, Polyline shape) {
        double[] distances = new double[stopLocations.size()];
        double previous = 0;
        for (int i = 0; i < distances.length; i++) {
            previous = Math.max(previous, shape.project(stopLocations.get(i)).alongMeters());
            distances[i] = previous;
        }
        return distances;
    }

    private static boolean fillTimes(List<RawStopTime> raw, double[] distances, int[] arrivals, int[] departures) {
        int count = raw.size();
        Integer[] known = new Integer[count];
        for (int i = 0; i < count; i++) {
            known[i] = firstNonNull(raw.get(i).arrivalS(), raw.get(i).departureS());
        }
        if (known[0] == null || known[count - 1] == null) {
            return false;
        }
        int previousTimed = 0;
        for (int i = 0; i < count; i++) {
            RawStopTime r = raw.get(i);
            if (known[i] != null) {
                arrivals[i] = r.arrivalS() != null ? r.arrivalS() : r.departureS();
                departures[i] = r.departureS() != null ? r.departureS() : r.arrivalS();
                previousTimed = i;
                continue;
            }
            int nextTimed = nextTimedIndex(known, i);
            int interpolated = interpolate(distances, i, previousTimed, nextTimed,
                    departures[previousTimed], raw.get(nextTimed));
            arrivals[i] = interpolated;
            departures[i] = interpolated;
        }
        return true;
    }

    private static int nextTimedIndex(Integer[] known, int from) {
        int index = from + 1;
        while (known[index] == null) {
            index++;
        }
        return index;
    }

    private static int interpolate(double[] distances, int index, int before, int after, int timeBefore,
                                   RawStopTime next) {
        int timeAfter = next.arrivalS() != null ? next.arrivalS() : next.departureS();
        double span = distances[after] - distances[before];
        if (span <= 0) {
            return timeBefore;
        }
        double fraction = (distances[index] - distances[before]) / span;
        return (int) Math.round(timeBefore + fraction * (timeAfter - timeBefore));
    }

    private static Integer firstNonNull(Integer first, Integer second) {
        return first != null ? first : second;
    }
}
