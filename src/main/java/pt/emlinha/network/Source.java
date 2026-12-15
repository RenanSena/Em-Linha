package pt.emlinha.network;

import tools.jackson.databind.JsonNode;
import pt.emlinha.shared.Confidence;

/** A configured data source. {@code operatorSlug} is null for sources not tied to an operator. */
public record Source(long id, String slug, String operatorSlug, SourceType type, Confidence trust,
                     JsonNode config) {
}
