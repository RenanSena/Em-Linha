package pt.emlinha.passenger.internal;

import java.time.Clock;
import java.util.NoSuchElementException;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RestController;
import pt.emlinha.api.StopsApi;
import pt.emlinha.api.model.StopArrivals;
import pt.emlinha.live.LiveQueries;
import pt.emlinha.network.NetworkCatalog;
import pt.emlinha.shared.PublicId;

@RestController
class StopController implements StopsApi {

    private final NetworkCatalog catalog;
    private final LiveQueries live;
    private final OperatorCheck operators;
    private final ApiMapper mapper;
    private final Clock clock;

    StopController(NetworkCatalog catalog, LiveQueries live, OperatorCheck operators, ApiMapper mapper,
                   Clock clock) {
        this.catalog = catalog;
        this.live = live;
        this.operators = operators;
        this.mapper = mapper;
        this.clock = clock;
    }

    @Override
    public ResponseEntity<StopArrivals> getStopArrivals(String stopId) {
        PublicId id = PublicId.parse(stopId);
        operators.requireKnown(id.operator());
        if (catalog.stops(id.operator()).stream().noneMatch(stop -> stop.id().equals(id))) {
            throw new NoSuchElementException("Unknown stop");
        }
        var arrivals = live.arrivals(id, clock.instant());
        return ResponseEntity.ok(mapper.toStopArrivals(arrivals, catalog.lines(id.operator())));
    }
}
