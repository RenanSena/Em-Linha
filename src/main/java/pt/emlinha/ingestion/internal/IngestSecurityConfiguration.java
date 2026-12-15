package pt.emlinha.ingestion.internal;

import jakarta.servlet.Filter;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import pt.emlinha.network.SourceRegistry;

/** Exposes the API-key filter by bean name for the platform security chain, which cannot see this package. */
@Configuration(proxyBeanMethods = false)
class IngestSecurityConfiguration {

    @Bean("apiKeyAuthenticationFilter")
    Filter apiKeyAuthenticationFilter(SourceRegistry sources) {
        return new ApiKeyAuthenticationFilter(sources);
    }
}
