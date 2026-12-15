package pt.emlinha.live.internal;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import pt.emlinha.ingestion.PositionReport;
import pt.emlinha.live.StopPassageDetected;
import pt.emlinha.live.VehicleState;
import pt.emlinha.network.Schedules;
import pt.emlinha.network.TripPlan;
import pt.emlinha.network.TripPlan.TripStop;
import pt.emlinha.shared.Confidence;
import pt.emlinha.shared.PublicId;

/** Pure function: one report plus the previous tracker state in, public state, passages and next state out. */
public final class VehicleTracker {

    private static final double NO_TRIP_FACTOR = 0.5;
    private static final double OFF_ROUTE_FACTOR = 0.7;

    private VehicleTracker() {
    }

    public static TrackingResult track(@Nullable TrackedVehicle previous, PositionReport report,
                                       String operatorSlug, Confidence sourceTrust, long sourceId,
                                       Schedules schedules) {
        Optional<TripPlan> plan = Optional.ofNullable(report.tripRef())
                .flatMap(tripRef -> schedules.trip(operatorSlug, tripRef));
        Optional<LocalDate> serviceDate = plan.flatMap(p -> Optional.ofNullable(report.serviceDate())
                .or(() -> schedules.resolveServiceDate(operatorSlug, report.tripRef(), report.observedAt())));
        if (plan.isEmpty() || serviceDate.isEmpty()) {
            return untracked(report, operatorSlug, sourceTrust, sourceId, plan.map(TripPlan::lineId).orElse(null));
        }
        return onTrip(previous, report, operatorSlug, sourceTrust, sourceId, schedules,
                plan.get(), serviceDate.get());
    }

    private static TrackingResult untracked(PositionReport report, String operatorSlug, Confidence sourceTrust,
                                            long sourceId, @Nullable PublicId planLineId) {
        PublicId lineId = planLineId != null ? planLineId
                : report.routeRef() != null ? new PublicId(operatorSlug, report.routeRef()) : null;
        VehicleState state = new VehicleState(vehicleId(operatorSlug, report), operatorSlug, lineId, null, null,
                report.position(), report.bearing(), report.observedAt(), sourceTrust.times(NO_TRIP_FACTOR),
                null, null, null, sourceId);
        TrackedVehicle next = new TrackedVehicle(null, null, null, report.observedAt(), null, null);
        return new TrackingResult(next, state, List.of());
    }

    private static TrackingResult onTrip(@Nullable TrackedVehicle previous, PositionReport report,
                                         String operatorSlug, Confidence sourceTrust, long sourceId,
                                         Schedules schedules, TripPlan plan, LocalDate serviceDate) {
        boolean sameTrip = previous != null && previous.isOnTrip(plan.tripId(), serviceDate);
        TrackedVehicle carried = sameTrip ? previous : null;
        Double previousProgress = carried == null ? null : carried.progressMeters();

        ShapeMatcher.Match match = ShapeMatcher.match(plan.shape(), report.position(), previousProgress);
        TrackedVehicle next;
        Confidence confidence = sourceTrust;
        List<StopPassageDetected> passages = List.of();
        if (match.offRoute()) {
            confidence = sourceTrust.times(OFF_ROUTE_FACTOR);
            next = new TrackedVehicle(plan.tripId(), serviceDate, match.progressMeters(),
                    carried != null ? carried.progressObservedAt() : report.observedAt(),
                    carried != null ? carried.delaySeconds() : null,
                    carried != null ? carried.nextStopGtfsId() : null);
        } else {
            double progress = match.progressMeters();
            List<TripStop> stops = plan.stops();
            int delay = DelayEstimator.delaySeconds(operatorSlug, serviceDate, stops, progress,
                    report.observedAt(), schedules);
            TripStop nextStop = DelayEstimator.nextStop(stops, progress);
            if (carried != null && previousProgress != null) {
                passages = PassageDetector.detect(operatorSlug, serviceDate, stops, previousProgress,
                                carried.progressObservedAt(), progress, report.observedAt(), schedules)
                        .stream()
                        .map(p -> new StopPassageDetected(vehicleId(operatorSlug, report), operatorSlug,
                                plan.lineId(), plan.tripId(), serviceDate, p.stop().stopGtfsId(),
                                p.stop().sequence(), p.passedAt(), p.delaySeconds(), sourceId))
                        .toList();
            }
            next = new TrackedVehicle(plan.tripId(), serviceDate, progress, report.observedAt(), delay,
                    nextStop == null ? null : nextStop.stopGtfsId());
        }
        VehicleState state = new VehicleState(vehicleId(operatorSlug, report), operatorSlug, plan.lineId(),
                plan.tripId(), serviceDate, report.position(), report.bearing(), report.observedAt(), confidence,
                next.progressMeters(), next.delaySeconds(), next.nextStopGtfsId(), sourceId);
        return new TrackingResult(next, state, passages);
    }

    private static String vehicleId(String operatorSlug, PositionReport report) {
        return operatorSlug + ":" + report.vehicleRef();
    }
}
