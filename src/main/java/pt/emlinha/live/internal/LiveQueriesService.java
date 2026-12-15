package pt.emlinha.live.internal;

import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import org.springframework.stereotype.Service;
import pt.emlinha.live.ArrivalView;
import pt.emlinha.live.LastPassageView;
import pt.emlinha.live.LiveQueries;
import pt.emlinha.live.StopArrivals;
import pt.emlinha.live.VehicleState;
import pt.emlinha.network.ScheduledCall;
import pt.emlinha.network.Schedules;
import pt.emlinha.shared.PublicId;

@Service
class LiveQueriesService implements LiveQueries {

    /**
     * A late bus must stay on the board while it approaches: its call can be scheduled well in the past. The
     * calculator drops calls whose expected time is already past, so a wide window shows no stale entries.
     */
    private static final Duration LOOK_BACK = Duration.ofMinutes(60);
    private static final Duration LOOK_AHEAD = Duration.ofMinutes(90);
    private static final Duration PASSAGE_WINDOW = Duration.ofHours(2);

    private final LiveRegistry registry;
    private final StopPassageRepository passages;
    private final EstimatesStore estimates;
    private final Schedules schedules;
    private final ArrivalCalculator calculator = new ArrivalCalculator();

    LiveQueriesService(LiveRegistry registry, StopPassageRepository passages, EstimatesStore estimates,
                       Schedules schedules) {
        this.registry = registry;
        this.passages = passages;
        this.estimates = estimates;
        this.schedules = schedules;
    }

    @Override
    public List<VehicleState> vehiclesOnLine(PublicId lineId) {
        return registry.onLine(lineId);
    }

    @Override
    public List<VehicleState> vehiclesInBox(double minLon, double minLat, double maxLon, double maxLat) {
        return registry.inBox(minLon, minLat, maxLon, maxLat);
    }

    @Override
    public StopArrivals arrivals(PublicId stopId, Instant now) {
        List<ScheduledCall> calls = schedules.callsAt(stopId, now.minus(LOOK_BACK), now.plus(LOOK_AHEAD));
        List<ArrivalView> arrivals = calculator.calculate(stopId, calls,
                estimates.latest(stopId.operator()),
                call -> registry.byTrip(call.tripId(), call.serviceDate()),
                tripId -> schedules.trip(tripId.operator(), tripId.localId()), now);
        return new StopArrivals(stopId, arrivals, lastPassages(stopId, now));
    }

    private List<LastPassageView> lastPassages(PublicId stopId, Instant now) {
        return passages.lastPassages(stopId.operator(), stopId.localId(), now.minus(PASSAGE_WINDOW)).stream()
                .map(passage -> new LastPassageView(passage.lineId(), passage.passedAt(), passage.delaySeconds()))
                .sorted(Comparator.comparing(LastPassageView::passedAt).reversed())
                .toList();
    }
}
