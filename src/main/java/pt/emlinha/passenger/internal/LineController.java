package pt.emlinha.passenger.internal;

import java.time.Clock;
import java.util.List;
import java.util.NoSuchElementException;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RestController;
import pt.emlinha.api.LinesApi;
import pt.emlinha.api.model.LineDetail;
import pt.emlinha.api.model.Vehicle;
import pt.emlinha.live.LiveQueries;
import pt.emlinha.network.NetworkCatalog;
import pt.emlinha.shared.PublicId;

@RestController
class LineController implements LinesApi {

    private final NetworkCatalog catalog;
    private final LiveQueries live;
    private final ApiMapper mapper;
    private final Clock clock;

    LineController(NetworkCatalog catalog, LiveQueries live, ApiMapper mapper, Clock clock) {
        this.catalog = catalog;
        this.live = live;
        this.mapper = mapper;
        this.clock = clock;
    }

    @Override
    public ResponseEntity<LineDetail> getLine(String lineId) {
        return ResponseEntity.ok(mapper.toLineDetail(requireLine(PublicId.parse(lineId))));
    }

    @Override
    public ResponseEntity<List<Vehicle>> listLineVehicles(String lineId) {
        PublicId id = PublicId.parse(lineId);
        requireLine(id);
        var now = clock.instant();
        return ResponseEntity.ok(live.vehiclesOnLine(id).stream().map(state -> mapper.toVehicle(state, now)).toList());
    }

    private pt.emlinha.network.LineDetail requireLine(PublicId id) {
        return catalog.line(id).orElseThrow(() -> new NoSuchElementException("Unknown line"));
    }
}
