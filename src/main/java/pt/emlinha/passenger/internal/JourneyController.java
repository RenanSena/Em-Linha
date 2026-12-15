package pt.emlinha.passenger.internal;

import java.time.Clock;
import java.util.List;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RestController;
import pt.emlinha.api.JourneysApi;
import pt.emlinha.api.model.Journey;
import pt.emlinha.network.Schedules;
import pt.emlinha.shared.PublicId;

@RestController
class JourneyController implements JourneysApi {

    private final Schedules schedules;
    private final ApiMapper mapper;
    private final Clock clock;

    JourneyController(Schedules schedules, ApiMapper mapper, Clock clock) {
        this.schedules = schedules;
        this.mapper = mapper;
        this.clock = clock;
    }

    @Override
    public ResponseEntity<List<Journey>> planJourneys(String from, String to) {
        var journeys = schedules.journeys(PublicId.parse(from), to == null ? null : PublicId.parse(to), clock.instant());
        return ResponseEntity.ok(journeys.stream().map(mapper::toJourney).toList());
    }
}
