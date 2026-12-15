package pt.emlinha.live.internal;

import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;
import org.jspecify.annotations.Nullable;
import pt.emlinha.ingestion.ArrivalEstimate;
import pt.emlinha.ingestion.ArrivalEstimatesReported;
import pt.emlinha.live.ArrivalView;
import pt.emlinha.live.VehicleState;
import pt.emlinha.network.ScheduledCall;
import pt.emlinha.network.TripPlan;
import pt.emlinha.shared.PublicId;

/**
 * Expected arrivals at one stop, from the best source per call: a fresh explicit estimate, else the delay of the
 * live vehicle running the trip (only when it has a delay), else the timetable. Pure: no I/O, no clock.
 */
class ArrivalCalculator {

    static final int MAX_ARRIVALS = 20;
    /** A report, or a vehicle observation, is valid while {@code now <= timestamp + 120 s}. */
    static final Duration ESTIMATES_VALID_FOR = Duration.ofSeconds(120);

    private static final Comparator<ArrivalView> ORDER = Comparator.comparing(ArrivalView::expectedAt)
            .thenComparing(view -> view.call().tripId().value());

    /**
     * @param latestReport the operator's latest report, ignored (cancellations included) once older than 120 s
     */
    List<ArrivalView> calculate(PublicId stopId, List<ScheduledCall> calls,
                                Optional<ArrivalEstimatesReported> latestReport,
                                Function<ScheduledCall, Optional<VehicleState>> vehicleOf,
                                Function<PublicId, Optional<TripPlan>> planOf, Instant now) {
        Optional<ArrivalEstimatesReported> estimates = latestReport
                .filter(report -> !now.isAfter(report.feedTime().plus(ESTIMATES_VALID_FOR)));
        return calls.stream()
                .filter(call -> !isCancelled(call, estimates))
                .map(call -> arrival(stopId, call, estimates, vehicleOf, planOf, now))
                .flatMap(Optional::stream)
                .filter(view -> !view.expectedAt().isBefore(now))
                .sorted(ORDER)
                .limit(MAX_ARRIVALS)
                .toList();
    }

    private static boolean isCancelled(ScheduledCall call, Optional<ArrivalEstimatesReported> estimates) {
        return estimates.map(report -> report.cancelledTrips().contains(call.tripId().localId())).orElse(false);
    }

    private static Optional<ArrivalView> arrival(PublicId stopId, ScheduledCall call,
                                                 Optional<ArrivalEstimatesReported> estimates,
                                                 Function<ScheduledCall, Optional<VehicleState>> vehicleOf,
                                                 Function<PublicId, Optional<TripPlan>> planOf, Instant now) {
        Optional<ArrivalEstimate> estimate = estimates.flatMap(report -> matching(report, stopId, call));
        if (estimate.isPresent() && estimate.get().skipped()) {
            return Optional.empty();
        }
        Optional<ArrivalView> explicit = estimate.flatMap(found ->
                explicitView(call, found, estimates.orElseThrow().feedTime(), now));
        if (explicit.isPresent()) {
            return explicit;
        }
        Optional<VehicleState> vehicle = vehicleOf.apply(call)
                .filter(state -> !now.isAfter(state.observedAt().plus(ESTIMATES_VALID_FOR)));
        if (vehicle.isPresent()) {
            return liveView(call, vehicle.get(), planOf, now);
        }
        return Optional.of(new ArrivalView(call, call.scheduledArrival(), false, null, null));
    }

    private static Optional<ArrivalEstimate> matching(ArrivalEstimatesReported report, PublicId stopId,
                                                      ScheduledCall call) {
        return report.estimates().stream()
                .filter(estimate -> estimate.tripRef().equals(call.tripId().localId()))
                .filter(estimate -> estimate.serviceDate() == null
                        || estimate.serviceDate().equals(call.serviceDate()))
                .filter(estimate -> estimate.stopSequence() != null
                        ? estimate.stopSequence() == call.stopSequence()
                        : stopId.localId().equals(estimate.stopRef()))
                .findFirst();
    }

    /** Empty when the estimate carries neither an arrival time nor a delay. */
    private static Optional<ArrivalView> explicitView(ScheduledCall call, ArrivalEstimate estimate, Instant feedTime,
                                                      Instant now) {
        Instant scheduled = call.scheduledArrival();
        Instant arrival = estimate.arrival();
        Integer delay = estimate.delaySeconds();
        if (arrival == null && delay == null) {
            return Optional.empty();
        }
        Instant expectedAt = arrival != null ? arrival : scheduled.plusSeconds(delay);
        int delaySeconds = delay != null ? delay : (int) Duration.between(scheduled, arrival).toSeconds();
        return Optional.of(new ArrivalView(call, expectedAt, true, delaySeconds,
                Duration.between(feedTime, now).toSeconds()));
    }

    private static Optional<ArrivalView> liveView(ScheduledCall call, VehicleState vehicle,
                                                  Function<PublicId, Optional<TripPlan>> planOf, Instant now) {
        if (hasPassed(call, vehicle, planOf)) {
            return Optional.empty();
        }
        Integer delay = vehicle.delaySeconds();
        if (delay == null) {
            // Without a delay the vehicle adds no information: the timetable time must not be presented as live.
            return Optional.of(new ArrivalView(call, call.scheduledArrival(), false, null, null));
        }
        return Optional.of(new ArrivalView(call, call.scheduledArrival().plusSeconds(delay), true, delay,
                Duration.between(vehicle.observedAt(), now).toSeconds()));
    }

    private static boolean hasPassed(ScheduledCall call, VehicleState vehicle,
                                     Function<PublicId, Optional<TripPlan>> planOf) {
        @Nullable Double progress = vehicle.progressMeters();
        if (progress == null) {
            return false;
        }
        return planOf.apply(call.tripId()).stream()
                .flatMap(plan -> plan.stops().stream())
                .filter(stop -> stop.sequence() == call.stopSequence())
                .findFirst()
                .map(stop -> progress >= stop.alongMeters())
                .orElse(false);
    }
}
