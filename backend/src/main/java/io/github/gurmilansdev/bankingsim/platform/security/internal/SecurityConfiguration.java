package io.github.gurmilansdev.bankingsim.platform.security.internal;

import jakarta.servlet.DispatcherType;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.authorization.AuthorizationEventPublisher;
import org.springframework.security.authorization.SpringAuthorizationEventPublisher;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.oauth2.server.resource.web.BearerTokenResolver;
import org.springframework.security.oauth2.server.resource.web.DefaultBearerTokenResolver;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.AccessDeniedHandler;
import org.springframework.security.web.header.writers.ReferrerPolicyHeaderWriter.ReferrerPolicy;
import org.springframework.web.servlet.HandlerExceptionResolver;

/**
 * The security filter chain (architecture §9, ADR-0008): stateless, denied by default.
 *
 * <ul>
 *   <li>Open: the health probes and the four authentication endpoints, which use the refresh
 *       cookie or credentials, never an access token.</li>
 *   <li>{@code /api/v1/ops/**}: operators and administrators.</li>
 *   <li>Every other {@code /api/v1/**} endpoint: a valid access token.</li>
 *   <li>Anything else: denied.</li>
 * </ul>
 * Rejections are written by the platform's exception handler, in the API error format: the entry
 * point and the access denied handler hand the exception to Spring MVC's resolver.
 */
@Configuration(proxyBeanMethods = false)
class SecurityConfiguration {

    private static final String AUTH_PATHS = "/api/v1/auth/";

    static final String API_CONTENT_SECURITY_POLICY = "default-src 'none'; frame-ancestors 'none'";

    @Bean
    SecurityFilterChain securityFilterChain(HttpSecurity http, JwtAuthenticationConverter jwtAuthenticationConverter,
            @Qualifier("handlerExceptionResolver") HandlerExceptionResolver exceptionResolver) throws Exception {
        AuthenticationEntryPoint entryPoint = (request, response, ex) ->
                exceptionResolver.resolveException(request, response, null, ex);
        AccessDeniedHandler accessDenied = (request, response, ex) ->
                exceptionResolver.resolveException(request, response, null, ex);

        http
            .authorizeHttpRequests(requests -> requests
                // The container's second dispatch that renders an error already rejected or failed.
                .dispatcherTypeMatchers(DispatcherType.ERROR).permitAll()
                .requestMatchers("/actuator/health", "/actuator/health/**").permitAll()
                // Read by Prometheus without credentials. The actuator lives on the management port, bound to
                // this machine and never published by the proxy: on the application's port this path does not exist.
                .requestMatchers(HttpMethod.GET, "/actuator/prometheus").permitAll()
                .requestMatchers(HttpMethod.POST, AUTH_PATHS + "register", AUTH_PATHS + "login",
                        AUTH_PATHS + "refresh", AUTH_PATHS + "logout").permitAll()
                .requestMatchers("/api/v1/ops/**").hasAnyRole("OPERATOR", "ADMIN")
                .requestMatchers("/api/v1/**").authenticated()
                .anyRequest().denyAll())
            .oauth2ResourceServer(resourceServer -> resourceServer
                .bearerTokenResolver(bearerTokenResolver())
                .jwt(jwt -> jwt.jwtAuthenticationConverter(jwtAuthenticationConverter))
                .authenticationEntryPoint(entryPoint)
                .accessDeniedHandler(accessDenied))
            // Stateless API: no HTTP session, no cached request to replay after a login page.
            .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
            .requestCache(AbstractHttpConfigurer::disable)
            // The only cookie, fb_refresh, is SameSite=Strict, scoped to /api/v1/auth, and refresh and
            // logout also require an allowed Origin (ADR-0008): that is the CSRF protection.
            .csrf(AbstractHttpConfigurer::disable)
            .httpBasic(AbstractHttpConfigurer::disable)
            .formLogin(AbstractHttpConfigurer::disable)
            .logout(AbstractHttpConfigurer::disable)
            // On top of Spring Security's defaults (nosniff, X-Frame-Options DENY, no-store, HSTS on HTTPS):
            // the API returns only JSON, so its responses may load nothing, be framed nowhere and leak no
            // referrer. The policy of the web application belongs to whoever serves it (the reverse proxy).
            .headers(headers -> headers
                .contentSecurityPolicy(csp -> csp.policyDirectives(API_CONTENT_SECURITY_POLICY))
                .referrerPolicy(referrer -> referrer.policy(ReferrerPolicy.NO_REFERRER)))
            .exceptionHandling(exceptions -> exceptions
                .authenticationEntryPoint(entryPoint)
                .accessDeniedHandler(accessDenied));
        return http.build();
    }

    /**
     * Publishes an application event for every request the chain refuses (a missing token, a role not
     * held). The platform does not know who listens: the audit module does (ADR-0012), without the
     * platform depending on it.
     */
    @Bean
    AuthorizationEventPublisher authorizationEventPublisher(ApplicationEventPublisher publisher) {
        return new SpringAuthorizationEventPublisher(publisher);
    }

    /**
     * The authentication endpoints ignore the {@code Authorization} header: a client renewing an
     * expired access token may still send it, and it must not turn the refresh into a 401.
     */
    private static BearerTokenResolver bearerTokenResolver() {
        DefaultBearerTokenResolver standard = new DefaultBearerTokenResolver();
        return request -> request.getRequestURI().startsWith(AUTH_PATHS) ? null : standard.resolve(request);
    }
}
