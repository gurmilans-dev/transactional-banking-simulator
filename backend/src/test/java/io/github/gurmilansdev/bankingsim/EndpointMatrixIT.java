package io.github.gurmilansdev.bankingsim;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import java.util.TreeMap;

import io.github.gurmilansdev.bankingsim.platform.security.RequiresCurrentAuthorization;
import io.github.gurmilansdev.bankingsim.support.IntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

/**
 * The matrix of endpoints (API specification §12, NFR-S1): every endpoint the application registers
 * is listed here with who may call it. A new endpoint fails this test until someone classifies it
 * on purpose; a protected one must refuse a request without a token; and every endpoint that
 * changes something must also refuse an outdated token (DI-19).
 */
@IntegrationTest
class EndpointMatrixIT {

    private enum Access {
        /** No token: authentication itself, and the error page. */
        PUBLIC,
        /** Any signed-in user, on their own data. */
        AUTHENTICATED
    }

    private static final Map<String, Access> MATRIX = Map.ofEntries(
            Map.entry("POST /api/v1/auth/register", Access.PUBLIC),
            Map.entry("POST /api/v1/auth/login", Access.PUBLIC),
            Map.entry("POST /api/v1/auth/refresh", Access.PUBLIC),
            Map.entry("POST /api/v1/auth/logout", Access.PUBLIC),
            Map.entry("* /error", Access.PUBLIC),
            Map.entry("GET /api/v1/me", Access.AUTHENTICATED),
            Map.entry("PATCH /api/v1/me", Access.AUTHENTICATED),
            Map.entry("POST /api/v1/me/password", Access.AUTHENTICATED),
            Map.entry("GET /api/v1/accounts", Access.AUTHENTICATED),
            Map.entry("POST /api/v1/accounts", Access.AUTHENTICATED),
            Map.entry("GET /api/v1/accounts/{accountId}", Access.AUTHENTICATED),
            Map.entry("GET /api/v1/accounts/{accountId}/movements", Access.AUTHENTICATED),
            Map.entry("POST /api/v1/transfers", Access.AUTHENTICATED),
            Map.entry("GET /api/v1/transfers/{transferId}", Access.AUTHENTICATED),
            Map.entry("GET /api/v1/payees/{accountNumber}", Access.AUTHENTICATED),
            Map.entry("GET /api/v1/idempotency-keys/{key}", Access.AUTHENTICATED),
            Map.entry("GET /api/v1/analytics/spending", Access.AUTHENTICATED),
            Map.entry("GET /api/v1/analytics/cashflow", Access.AUTHENTICATED));

    @Autowired
    private MockMvcTester mvc;

    @Autowired
    @Qualifier("requestMappingHandlerMapping")
    private RequestMappingHandlerMapping handlerMapping;

    @Test
    void everyRegisteredEndpointIsClassifiedAndNothingClassifiedIsMissing() {
        assertThat(registered().keySet()).containsExactlyInAnyOrderElementsOf(MATRIX.keySet());
    }

    @Test
    void aProtectedEndpointRefusesARequestWithoutAToken() {
        MATRIX.forEach((endpoint, access) -> {
            if (access != Access.AUTHENTICATED) {
                return;
            }
            String[] parts = endpoint.split(" ", 2);
            // Any value in place of a path variable: the refusal comes before the path is looked at.
            String path = parts[1].replaceAll("\\{[^}]+}", "00000000-0000-7000-8000-000000000000");
            assertThat(mvc.method(HttpMethod.valueOf(parts[0])).uri(path).contentType(MediaType.APPLICATION_JSON).content("{}"))
                    .as(endpoint)
                    .hasStatus(401)
                    .hasHeader("WWW-Authenticate", "Bearer");
        });
    }

    @Test
    void anEndpointThatChangesSomethingRequiresACurrentAuthorization() {
        // Sign-in, renewal and sign-out are how a current authorization is obtained or given up.
        registered().forEach((endpoint, handler) -> {
            boolean changes = !endpoint.startsWith("GET ") && !endpoint.startsWith("* ");
            boolean authentication = endpoint.contains(" /api/v1/auth/");
            if (changes && !authentication) {
                assertThat(handler.hasMethodAnnotation(RequiresCurrentAuthorization.class))
                        .as("%s must be annotated with @RequiresCurrentAuthorization", endpoint)
                        .isTrue();
            }
        });
    }

    @Test
    void theOperatorsSectionIsDeniedToARequestWithoutATokenWhateverThePath() {
        assertThat(mvc.get().uri("/api/v1/ops/users")).hasStatus(401);
        assertThat(mvc.post().uri("/api/v1/ops/accounts/1/freeze")).hasStatus(401);
    }

    private Map<String, HandlerMethod> registered() {
        Map<String, HandlerMethod> endpoints = new TreeMap<>();
        handlerMapping.getHandlerMethods().forEach((info, handler) -> info.getPatternValues().forEach(pattern -> {
            var methods = info.getMethodsCondition().getMethods();
            if (methods.isEmpty()) {
                endpoints.put("* " + pattern, handler);
            }
            methods.forEach(method -> endpoints.put(method.name() + " " + pattern, handler));
        }));
        return endpoints;
    }
}
