package pt.emlinha.network.internal;

import java.util.Locale;
import java.util.regex.Pattern;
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
    private static final Pattern SHA256_HEX = Pattern.compile("[0-9a-f]{64}");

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
        int upserted = 0;
        for (SourceDefinition source : properties.sources()) {
            String keyHash = normalizedKeyHash(source);
            if (source.type() == SourceType.FLEET_GPS && keyHash == null) {
                disable(source.slug());
            } else {
                upsert(source, keyHash);
                upserted++;
            }
        }
        int removed = disableUnconfigured();
        log.info("Upserted {} configured sources, disabled {} no longer configured", upserted, removed);
    }

    /**
     * A source removed from the YAML must stop ingesting and its key stop authenticating. An empty configuration
     * disables every source ({@code <> all('{}')} holds for every slug).
     */
    private int disableUnconfigured() {
        String[] configured = properties.sources().stream().map(SourceDefinition::slug).toArray(String[]::new);
        return jdbc.sql("""
                        update source set enabled = false, api_key_hash = null
                        where slug <> all(cast(:configured as text[])) and (enabled or api_key_hash is not null)
                        """)
                .param("configured", configured)
                .update();
    }

    /** Lowercase hex SHA-256, or null when blank or malformed (the value itself is never logged). */
    private static String normalizedKeyHash(SourceDefinition source) {
        if (source.apiKeySha256() == null) {
            return null;
        }
        String hash = source.apiKeySha256().strip().toLowerCase(Locale.ROOT);
        if (hash.isEmpty()) {
            return null;
        }
        if (!SHA256_HEX.matcher(hash).matches()) {
            log.warn("Source {}: api-key-sha256 is not a 64-character hex SHA-256, treating it as unset", source.slug());
            return null;
        }
        return hash;
    }

    /** A push source without a key (unset secret) is revoked, so a key from an earlier run stops working. */
    private void disable(String slug) {
        int updated = jdbc.sql("update source set enabled = false, api_key_hash = null where slug = :slug")
                .param("slug", slug).update();
        if (updated > 0) {
            log.info("Source {} disabled: no API key configured", slug);
        } else {
            log.warn("Skipping source {}: FLEET_GPS needs a valid api-key-sha256", slug);
        }
    }

    private void upsert(SourceDefinition source, String keyHash) {
        Long operatorId = source.operator() == null ? null : upsertOperator(source.operator());
        jdbc.sql("""
                        insert into source (slug, operator_id, type, trust, config, api_key_hash)
                        values (:slug, :operatorId, :type, :trust, cast(:config as jsonb), :apiKeyHash)
                        on conflict (slug) do update set
                            operator_id = excluded.operator_id, type = excluded.type, trust = excluded.trust,
                            config = excluded.config, api_key_hash = excluded.api_key_hash,
                            enabled = true
                        """)
                .param("slug", source.slug())
                .param("operatorId", operatorId)
                .param("type", source.type().name())
                .param("trust", source.trust())
                .param("config", json.writeValueAsString(source.config()))
                .param("apiKeyHash", keyHash)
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
