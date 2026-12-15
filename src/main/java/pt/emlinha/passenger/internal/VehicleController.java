package pt.emlinha.passenger.internal;

import java.time.Clock;
import java.util.List;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RestController;
import pt.emlinha.api.VehiclesApi;
import pt.emlinha.api.model.Vehicle;
import pt.emlinha.live.LiveQueries;

@RestController
class VehicleController implements VehiclesApi {

    private final LiveQueries live;
    private final ApiMapper mapper;
    private final Clock clock;

    VehicleController(LiveQueries live, ApiMapper mapper, Clock clock) {
        this.live = live;
        this.mapper = mapper;
        this.clock = clock;
    }

    @Override
    public ResponseEntity<List<Vehicle>> listVehicles(String bbox) {
        BoundingBox box = BoundingBox.parse(bbox);
        var now = clock.instant();
        return ResponseEntity.ok(live.vehiclesInBox(box.minLon(), box.minLat(), box.maxLon(), box.maxLat())
                .stream().map(state -> mapper.toVehicle(state, now)).toList());
    }
}
