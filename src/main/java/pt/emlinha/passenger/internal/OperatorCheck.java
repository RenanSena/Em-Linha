package pt.emlinha.passenger.internal;

import java.util.NoSuchElementException;
import org.springframework.stereotype.Component;
import pt.emlinha.network.NetworkCatalog;

/** Guards operator-scoped endpoints so an unknown slug is a 404 instead of an empty list. */
@Component
class OperatorCheck {

    private final NetworkCatalog catalog;

    OperatorCheck(NetworkCatalog catalog) {
        this.catalog = catalog;
    }

    void requireKnown(String operatorSlug) {
        boolean known = catalog.operators().stream().anyMatch(operator -> operator.slug().equals(operatorSlug));
        if (!known) {
            throw new NoSuchElementException("Unknown operator");
        }
    }
}
