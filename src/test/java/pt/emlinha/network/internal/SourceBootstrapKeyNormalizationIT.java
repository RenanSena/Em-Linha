package pt.emlinha.network.internal;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import pt.emlinha.PostgisTestcontainer;
import pt.emlinha.network.SourceRegistry;

/** An uppercase, padded hash is normalized; a malformed one disables the push source. */
@SpringBootTest(properties = {
        "emlinha.sources[0].slug=fleet-upper",
        "emlinha.sources[0].operator.slug=op",
        "emlinha.sources[0].operator.name=Op",
        "emlinha.sources[0].operator.kind=PRIVATE",
        "emlinha.sources[0].type=FLEET_GPS",
        "emlinha.sources[0].trust=0.8",
        "emlinha.sources[0].api-key-sha256= ABCDEF0123456789ABCDEF0123456789ABCDEF0123456789ABCDEF0123456789 ",
        "emlinha.sources[1].slug=fleet-bad",
        "emlinha.sources[1].operator.slug=op",
        "emlinha.sources[1].operator.name=Op",
        "emlinha.sources[1].operator.kind=PRIVATE",
        "emlinha.sources[1].type=FLEET_GPS",
        "emlinha.sources[1].trust=0.8",
        "emlinha.sources[1].api-key-sha256=not-a-hash"})
@Import(PostgisTestcontainer.class)
class SourceBootstrapKeyNormalizationIT {

    private static final String NORMALIZED = "abcdef0123456789".repeat(4);

    @Autowired
    private SourceRegistry registry;

    @Test
    void hashIsLowercasedAndStrippedAndMalformedHashDisablesTheSource() {
        assertThat(registry.byApiKeyHash(NORMALIZED)).hasValueSatisfying(source ->
                assertThat(source.slug()).isEqualTo("fleet-upper"));
        assertThat(registry.bySlug("fleet-bad")).isEmpty();
    }
}
