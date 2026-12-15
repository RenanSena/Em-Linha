package pt.emlinha.passenger.internal;

import java.util.List;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RestController;
import pt.emlinha.api.NetworkApi;
import pt.emlinha.api.model.Line;
import pt.emlinha.api.model.Operator;
import pt.emlinha.api.model.Stop;
import pt.emlinha.network.NetworkCatalog;

@RestController
class NetworkController implements NetworkApi {

    private final NetworkCatalog catalog;
    private final OperatorCheck operators;
    private final ApiMapper mapper;

    NetworkController(NetworkCatalog catalog, OperatorCheck operators, ApiMapper mapper) {
        this.catalog = catalog;
        this.operators = operators;
        this.mapper = mapper;
    }

    @Override
    public ResponseEntity<List<Operator>> listOperators() {
        return ResponseEntity.ok(catalog.operators().stream().map(mapper::toOperator).toList());
    }

    @Override
    public ResponseEntity<List<Line>> listLines(String operator) {
        operators.requireKnown(operator);
        return ResponseEntity.ok(catalog.lines(operator).stream().map(mapper::toLine).toList());
    }

    @Override
    public ResponseEntity<List<Stop>> listStops(String operator) {
        operators.requireKnown(operator);
        return ResponseEntity.ok(catalog.stops(operator).stream().map(mapper::toStop).toList());
    }
}
