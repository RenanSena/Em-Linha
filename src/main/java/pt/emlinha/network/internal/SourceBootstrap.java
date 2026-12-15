package pt.emlinha.network.internal;

import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import pt.emlinha.network.SourceType;
import pt.emlinha.network.internal.SourcesProperties.OperatorDefinition;
import pt.emlinha.network.internal.SourcesProperties.SourceDefinition;
import tools.jackson.databind.json.JsonMapper;

/** Upserts the sources (and their operators) configured in YAML, by slug. Runs before the first import. */
@Component
@Transactional
@EnableConfigurationProperties(SourcesProperties.class)
class SourceBootstrap implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(SourceBootstrap.class);

    private final SourcesProperties properties;
    private final JdbcClient jdbc;
    private final JsonMapper json;

    SourceBootstrap(SourcesProperties properties, JdbcClient jdbc, JsonMapper json) {
        this.properties = properties;
        this.jdbc = jdbc;
        this.json = json;
    }

    @Override
    public void run(ApplicationArguments args) {
        upsertAll();
    }

    public void upsertAll() {
        List<SourceDefinition> usable = properties.sources().stream().filter(SourceBootstrap::isUsable).toList();
        usable.forEach(this::upsert);
        log.info("Upserted {} configured sources", usable.size());
    }

    /** A push source without a key hash comes from an unset secret: skipping it beats a source nobody can use. */
    private static boolean isUsable(SourceDefinition source) {
        boolean missingKey = source.type() == SourceType.FLEET_GPS
                && (source.apiKeySha256() == null || source.apiKeySha256().isBlank());
        if (missingKey) {
            log.warn("Skipping source {}: FLEET_GPS needs a non-blank api-key-sha256", source.slug());
        }
        return !missingKey;
    }

    private void upsert(SourceDefinition source) {
        Long operatorId = source.operator() == null ? null : upsertOperator(source.operator());
        jdbc.sql("""
                        insert into source (slug, operator_id, type, trust, config, api_key_hash)
                        values (:slug, :operatorId, :type, :trust, cast(:config as jsonb), :apiKeyHash)
                        on conflict (slug) do update set
                            operator_id = excluded.operator_id, type = excluded.type, trust = excluded.trust,
                            config = excluded.config, api_key_hash = excluded.api_key_hash
                        """)
                .param("slug", source.slug())
                .param("operatorId", operatorId)
                .param("type", source.type().name())
                .param("trust", source.trust())
                .param("config", json.writeValueAsString(source.config()))
                .param("apiKeyHash", source.apiKeySha256())
                .update();
    }

    private long upsertOperator(OperatorDefinition operator) {
        return jdbc.sql("""
                        insert into operator (slug, name, kind) values (:slug, :name, :kind)
                        on conflict (slug) do update set name = excluded.name, kind = excluded.kind
                        returning id
                        """)
                .param("slug", operator.slug())
                .param("name", operator.name())
                .param("kind", operator.kind())
                .query(Long.class)
                .single();
    }
}
