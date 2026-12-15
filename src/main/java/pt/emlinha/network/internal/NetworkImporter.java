package pt.emlinha.network.internal;

import java.io.IOException;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import pt.emlinha.network.NetworkVersionActivated;
import pt.emlinha.network.Source;
import pt.emlinha.network.internal.gtfs.GtfsFeed;
import pt.emlinha.network.internal.gtfs.GtfsReader;
import tools.jackson.databind.JsonNode;

@Service
class NetworkImporter {

    private static final Logger log = LoggerFactory.getLogger(NetworkImporter.class);

    private final NetworkRepository repository;
    private final ApplicationEventPublisher events;
    private final TransactionTemplate transaction;

    NetworkImporter(NetworkRepository repository, ApplicationEventPublisher events,
                    PlatformTransactionManager transactionManager) {
        this.repository = repository;
        this.events = events;
        this.transaction = new TransactionTemplate(transactionManager);
    }

    /**
     * Imports the feed unless the operator's active version already has the same digest. Parsing happens
     * before the transaction; loading, activation and cleanup of the old version are one transaction, so any
     * failure leaves the previous version active.
     */
    void importFeed(Source source, Path zip) throws IOException {
        String operatorSlug = source.operatorSlug();
        String digest = GtfsReader.digest(zip);
        if (repository.activeDigest(operatorSlug).filter(digest::equals).isPresent()) {
            log.info("Feed of source {} unchanged (digest {}), skipping import", source.slug(), digest);
            return;
        }
        GtfsFeed feed = GtfsReader.read(zip, routeFilter(source.config()));
        long feedVersionId = transaction.execute(status -> {
            long id = repository.insertInactiveVersion(operatorSlug, source.id(), digest, feed.timezone());
            repository.copyFeed(id, feed);
            repository.activateAndDropOthers(operatorSlug, id);
            events.publishEvent(new NetworkVersionActivated(operatorSlug, id));
            return id;
        });
        log.info("Activated feed version {} for operator {} (source {})", feedVersionId, operatorSlug,
                source.slug());
    }

    private static Set<String> routeFilter(JsonNode config) {
        Set<String> filter = new HashSet<>();
        config.path("routeFilter").forEach(node -> filter.add(node.asString()));
        return filter;
    }
}
