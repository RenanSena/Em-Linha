package pt.emlinha.ingestion.internal;

import pt.emlinha.network.Source;

/** The authenticated pushing source, set on the security context by {@link ApiKeyAuthenticationFilter}. */
record SourcePrincipal(Source source) {
}
