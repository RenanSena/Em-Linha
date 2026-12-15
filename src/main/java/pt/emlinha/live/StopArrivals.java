package pt.emlinha.live;

import java.util.List;
import pt.emlinha.shared.PublicId;

public record StopArrivals(PublicId stopId, List<ArrivalView> arrivals, List<LastPassageView> lastPassages) {

    public StopArrivals {
        arrivals = List.copyOf(arrivals);
        lastPassages = List.copyOf(lastPassages);
    }
}
