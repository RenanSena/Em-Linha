package pt.emlinha.platform;

import jakarta.servlet.DispatcherType;
import jakarta.servlet.Filter;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.AccessDeniedHandler;
import org.springframework.security.web.access.intercept.AuthorizationFilter;
import tools.jackson.databind.json.JsonMapper;

/**
 * Public read API, API-key protected push ingestion, everything else denied. The API-key filter is looked up
 * by bean name because it belongs to the ingestion module's internals.
 */
@Configuration
class SecurityConfig {

  private static final String API_KEY_FILTER = "apiKeyAuthenticationFilter";

  /** The filter belongs to the security chain only; stop Boot from also registering it as a servlet filter. */
  @Bean
  FilterRegistrationBean<Filter> apiKeyFilterRegistration(@Qualifier(API_KEY_FILTER) Filter filter) {
    FilterRegistrationBean<Filter> registration = new FilterRegistrationBean<>(filter);
    registration.setEnabled(false);
    return registration;
  }

  @Bean
  @Order(2)
  SecurityFilterChain mainChain(HttpSecurity http, @Qualifier(API_KEY_FILTER) Filter apiKeyFilter,
                                JsonMapper json) throws Exception {
    http
        .csrf(AbstractHttpConfigurer::disable)
        .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
        .addFilterBefore(apiKeyFilter, AuthorizationFilter.class)
        .authorizeHttpRequests(authorize -> authorize
            // Container error dispatches (bad JSON, 405, 500) carry no credentials and must reach the error page.
            .dispatcherTypeMatchers(DispatcherType.ERROR).permitAll()
            // Reserved for the JWT chain; closed while that chain is inactive.
            .requestMatchers("/api/v1/operator/**").denyAll()
            .requestMatchers(HttpMethod.GET, "/api/v1/**").permitAll()
            .requestMatchers(HttpMethod.POST, "/api/v1/ingest/**").authenticated()
            .requestMatchers(HttpMethod.GET, "/actuator/health/**", "/actuator/prometheus").permitAll()
            .anyRequest().denyAll())
        .exceptionHandling(errors -> errors
            .authenticationEntryPoint(entryPoint(json))
            .accessDeniedHandler(accessDenied(json)));
    return http.build();
  }

  /** Prepared for operator accounts; inactive until an issuer is configured. */
  @Bean
  @Order(1)
  @ConditionalOnProperty(name = "spring.security.oauth2.resourceserver.jwt.issuer-uri")
  SecurityFilterChain operatorChain(HttpSecurity http, JsonMapper json) throws Exception {
    http
        .securityMatcher("/api/v1/operator/**")
        .csrf(AbstractHttpConfigurer::disable)
        .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
        .authorizeHttpRequests(authorize -> authorize.anyRequest().authenticated())
        .oauth2ResourceServer(oauth2 -> oauth2.jwt(Customizer.withDefaults()))
        .exceptionHandling(errors -> errors.accessDeniedHandler(accessDenied(json)));
    return http.build();
  }

  private static AuthenticationEntryPoint entryPoint(JsonMapper json) {
    return (request, response, exception) ->
        writeProblem(json, response, HttpStatus.UNAUTHORIZED, "Authentication required");
  }

  private static AccessDeniedHandler accessDenied(JsonMapper json) {
    return (request, response, exception) ->
        writeProblem(json, response, HttpStatus.FORBIDDEN, "Access denied");
  }

  private static void writeProblem(JsonMapper json, HttpServletResponse response, HttpStatus status,
                                   String detail) throws IOException {
    ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, detail);
    problem.setTitle(status.getReasonPhrase());
    response.setStatus(status.value());
    response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
    response.getWriter().write(json.writeValueAsString(problem));
  }
}
