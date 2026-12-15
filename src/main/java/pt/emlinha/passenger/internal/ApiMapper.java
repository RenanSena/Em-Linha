package pt.emlinha.passenger.internal;

import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;
import pt.emlinha.api.model.Arrival;
import pt.emlinha.api.model.Direction;
import pt.emlinha.api.model.Journey;
import pt.emlinha.api.model.LastPassage;
import pt.emlinha.api.model.Line;
import pt.emlinha.api.model.LineDetail;
import pt.emlinha.api.model.Operator;
import pt.emlinha.api.model.Stop;
import pt.emlinha.api.model.StopArrivals;
import pt.emlinha.api.model.Vehicle;
import pt.emlinha.live.ArrivalView;
import pt.emlinha.live.LastPassageView;
import pt.emlinha.live.VehicleState;
import pt.emlinha.network.LineSummary;
import pt.emlinha.network.OperatorSummary;
import pt.emlinha.network.ScheduledCall;
import pt.emlinha.network.StopSummary;
import pt.emlinha.shared.PolylineCodec;
import pt.emlinha.shared.PublicId;

/** Maps domain records to the generated API models. */
@Component
class ApiMapper {

    Operator toOperator(OperatorSummary operator) {
        return new Operator(operator.slug(), operator.name(), operator.kind(), operator.routeTypes());
    }

    Line toLine(LineSummary line) {
        return new Line(line.id().value(), line.id().operator(), line.shortName(), line.routeType())
                .longName(line.longName())
                .color(line.color())
                .textColor(line.textColor());
    }

    Stop toStop(StopSummary stop) {
        return new Stop(stop.id().value(), stop.name(), stop.location().lat(), stop.location().lon(),
                stop.lineIds().stream().map(PublicId::value).toList());
    }

    LineDetail toLineDetail(pt.emlinha.network.LineDetail detail) {
        return new LineDetail(toLine(detail.line()),
                detail.directions().stream().map(this::toDirection).toList());
    }

    private Direction toDirection(pt.emlinha.network.LineDetail.Direction direction) {
        return new Direction(direction.directionId(), direction.stops().stream().map(this::toStop).toList())
                .headsign(direction.headsign())
                .shape(PolylineCodec.encode(direction.shape()));
    }

    StopArrivals toStopArrivals(pt.emlinha.live.StopArrivals arrivals, List<LineSummary> lines) {
        Map<PublicId, LineSummary> linesById = lines.stream()
                .collect(Collectors.toMap(LineSummary::id, Function.identity(), (first, second) -> first));
        return new StopArrivals(arrivals.stopId().value(),
                arrivals.arrivals().stream().map(view -> toArrival(view, linesById)).toList(),
                arrivals.lastPassages().stream().map(this::toLastPassage).toList());
    }

    private Arrival toArrival(ArrivalView view, Map<PublicId, LineSummary> linesById) {
        ScheduledCall call = view.call();
        LineSummary line = linesById.get(call.lineId());
        String destination = call.lastStopName() != null ? call.lastStopName() : call.headsign();
        return new Arrival(call.tripId().value(), call.lineId().value(),
                line == null ? "" : line.shortName(),
                line == null ? LineSummary.UNKNOWN_ROUTE_TYPE : line.routeType(),
                destination, utc(view.expectedAt()), utc(call.scheduledArrival()),
                view.live() ? Arrival.StatusEnum.LIVE : Arrival.StatusEnum.SCHEDULED)
                .delaySeconds(view.delaySeconds())
                .dataAgeSeconds(view.dataAgeSeconds() == null ? null : Math.toIntExact(view.dataAgeSeconds()));
    }

    private LastPassage toLastPassage(LastPassageView passage) {
        return new LastPassage(passage.lineId().value(), utc(passage.passedAt()))
                .delaySeconds(passage.delaySeconds());
    }

    Vehicle toVehicle(VehicleState state, Instant now) {
        long ageSeconds = Math.max(0, Duration.between(state.observedAt(), now).toSeconds());
        return new Vehicle(state.vehicleId(), state.operatorSlug(), state.position().lat(), state.position().lon(),
                utc(state.observedAt()), Math.toIntExact(ageSeconds),
                String.valueOf(state.confidence().value()))
                .lineId(state.lineId() == null ? null : state.lineId().value())
                .tripId(state.tripId() == null ? null : state.tripId().value())
                .bearing(state.bearing())
                .nextStopId(state.nextStopGtfsId() == null
                        ? null : new PublicId(state.operatorSlug(), state.nextStopGtfsId()).value())
                .delaySeconds(state.delaySeconds())
                .progressMeters(state.progressMeters());
    }

    Journey toJourney(pt.emlinha.network.Journey journey) {
        return new Journey(journey.lineId().value(), journey.name(), journey.routeType(), journey.destination(),
                utc(journey.departure()), utc(journey.arrival()), journey.live(), journey.arrivalLive(),
                Math.toIntExact(journey.delayMinutes()));
    }

    private static OffsetDateTime utc(Instant instant) {
        return instant.atOffset(ZoneOffset.UTC);
    }
}
