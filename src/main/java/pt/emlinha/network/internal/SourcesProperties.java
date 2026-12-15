package pt.emlinha.network.internal;

import java.util.List;
import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;
import pt.emlinha.network.SourceType;

/** Sources declared under {@code emlinha.sources}, upserted into the database at startup. */
@ConfigurationProperties("emlinha")
public record SourcesProperties(List<SourceDefinition> sources) {

    public SourcesProperties {
        sources = sources == null ? List.of() : List.copyOf(sources);
    }

    public record SourceDefinition(String slug, OperatorDefinition operator, SourceType type, double trust,
                                   Map<String, Object> config, String apiKeySha256) {

        public SourceDefinition {
            config = config == null ? Map.of() : config;
        }
    }

    public record OperatorDefinition(String slug, String name, String kind) {
    }
}
