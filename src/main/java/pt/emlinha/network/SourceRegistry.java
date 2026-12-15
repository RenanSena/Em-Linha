package pt.emlinha.network;

import java.util.List;
import java.util.Optional;

public interface SourceRegistry {

    List<Source> enabled(SourceType type);

    Optional<Source> bySlug(String slug);

    /** Authentication lookup; disabled sources are never returned. */
    Optional<Source> byApiKeyHash(String sha256Hex);
}
