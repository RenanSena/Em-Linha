package pt.emlinha.network.internal;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import pt.emlinha.network.Source;
import pt.emlinha.network.SourceRegistry;
import pt.emlinha.network.SourceType;
import pt.emlinha.shared.Confidence;
import tools.jackson.databind.json.JsonMapper;

@Repository
class JdbcSourceRegistry implements SourceRegistry {

    private static final String SELECT = """
            select s.id, s.slug, o.slug as operator_slug, s.type, s.trust, s.config::text as config
            from source s left join operator o on o.id = s.operator_id
            """;

    private final JdbcClient jdbc;
    private final JsonMapper json;

    JdbcSourceRegistry(JdbcClient jdbc, JsonMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    @Override
    public List<Source> enabled(SourceType type) {
        return jdbc.sql(SELECT + " where s.enabled and s.type = :type order by s.id")
                .param("type", type.name())
                .query(this::map)
                .list();
    }

    @Override
    public Optional<Source> bySlug(String slug) {
        return jdbc.sql(SELECT + " where s.slug = :slug").param("slug", slug).query(this::map).optional();
    }

    @Override
    public Optional<Source> byApiKeyHash(String sha256Hex) {
        return jdbc.sql(SELECT + " where s.api_key_hash = :hash and s.enabled")
                .param("hash", sha256Hex)
                .query(this::map)
                .optional();
    }

    private Source map(ResultSet rs, int row) throws SQLException {
        return new Source(rs.getLong("id"), rs.getString("slug"), rs.getString("operator_slug"),
                SourceType.valueOf(rs.getString("type")), new Confidence(rs.getDouble("trust")),
                json.readTree(rs.getString("config")));
    }
}
