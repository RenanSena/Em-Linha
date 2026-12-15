package pt.emlinha.network.internal;

import java.util.List;
import java.util.Optional;
import org.springframework.stereotype.Service;
import pt.emlinha.network.LineDetail;
import pt.emlinha.network.LineSummary;
import pt.emlinha.network.NetworkCatalog;
import pt.emlinha.network.OperatorSummary;
import pt.emlinha.network.StopSummary;
import pt.emlinha.shared.PublicId;

/**
 * {@link NetworkCatalog} served from the in-memory views of {@link SchedulesIndex}. Only operators with an
 * active network version are listed.
 */
@Service
class IndexedNetworkCatalog implements NetworkCatalog {

    private final SchedulesIndex index;

    IndexedNetworkCatalog(SchedulesIndex index) {
        this.index = index;
    }

    @Override
    public List<OperatorSummary> operators() {
        return index.allViews().stream().map(NetworkViews::operator).toList();
    }

    @Override
    public List<StopSummary> stops(String operatorSlug) {
        return index.views(operatorSlug).map(NetworkViews::stops).orElse(List.of());
    }

    @Override
    public List<LineSummary> lines(String operatorSlug) {
        return index.views(operatorSlug).map(NetworkViews::lines).orElse(List.of());
    }

    @Override
    public Optional<LineDetail> line(PublicId lineId) {
        return index.views(lineId.operator()).flatMap(views -> views.line(lineId.localId()));
    }

    @Override
    public Optional<StopSummary> stop(PublicId stopId) {
        return index.views(stopId.operator()).flatMap(views -> views.stop(stopId.localId()));
    }
}
