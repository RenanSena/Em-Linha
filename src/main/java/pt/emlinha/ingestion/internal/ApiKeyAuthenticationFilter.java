package pt.emlinha.ingestion.internal;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.EnumSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.springframework.http.HttpMethod;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;
import org.springframework.web.filter.OncePerRequestFilter;
import pt.emlinha.network.Source;
import pt.emlinha.network.SourceRegistry;
import pt.emlinha.network.SourceType;

/**
 * Authenticates {@code POST /api/v1/ingest/**} by the {@code X-Api-Key} header. Only the SHA-256 of the key
 * is looked up; the key and its hash are never logged. A missing or unknown key leaves the request
 * unauthenticated, so the security entry point answers 401 without revealing which check failed.
 */
class ApiKeyAuthenticationFilter extends OncePerRequestFilter {

    static final String HEADER = "X-Api-Key";
    private static final RequestMatcher INGEST_REQUEST =
            PathPatternRequestMatcher.withDefaults().matcher(HttpMethod.POST, "/api/v1/ingest/**");
    private static final Set<SourceType> PUSH_TYPES =
            EnumSet.of(SourceType.FLEET_GPS, SourceType.DRIVER_APP, SourceType.PASSENGER);

    private final SourceRegistry sources;

    ApiKeyAuthenticationFilter(SourceRegistry sources) {
        this.sources = sources;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !INGEST_REQUEST.matches(request);
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        authenticate(request.getHeader(HEADER)).ifPresent(this::bind);
        chain.doFilter(request, response);
    }

    private Optional<Source> authenticate(String apiKey) {
        if (apiKey == null || apiKey.isBlank()) {
            return Optional.empty();
        }
        return sources.byApiKeyHash(sha256Hex(apiKey)).filter(source -> PUSH_TYPES.contains(source.type()));
    }

    private void bind(Source source) {
        SecurityContext context = SecurityContextHolder.getContextHolderStrategy().createEmptyContext();
        context.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(
                new SourcePrincipal(source), null, List.of(new SimpleGrantedAuthority("ROLE_SOURCE"))));
        SecurityContextHolder.getContextHolderStrategy().setContext(context);
    }

    static String sha256Hex(String value) {
        try {
            return HexFormat.of().formatHex(
                    MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is always available", e);
        }
    }
}
