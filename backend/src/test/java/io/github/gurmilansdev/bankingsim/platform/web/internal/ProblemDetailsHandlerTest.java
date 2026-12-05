package io.github.gurmilansdev.bankingsim.platform.web.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.SQLException;
import java.sql.SQLTransientConnectionException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;

import io.github.gurmilansdev.bankingsim.platform.web.ApplicationException;
import io.github.gurmilansdev.bankingsim.platform.web.ErrorCode;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.InsufficientAuthenticationException;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Unit test of the error format, with Spring MVC but without the application context: a few
 * endpoints that fail on purpose, the exception handler, and the request identifier filter.
 */
class ProblemDetailsHandlerTest {

    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-11-14T10:15:30.12Z"), ZoneOffset.UTC);

    private final MockMvcTester mvc = MockMvcTester.create(MockMvcBuilders.standaloneSetup(new FailingEndpoints())
            .setControllerAdvice(new ProblemDetailsHandler(new ProblemDetails(CLOCK)))
            .addFilters(new RequestIdFilter())
            .build());

    @Test
    void anApplicationErrorHasTheFormatOfTheSpecification() {
        MvcTestResult result = mvc.get().uri("/test/application").header("X-Request-Id", "req-1").exchange();

        assertThat(result).hasStatus(422).hasContentType(MediaType.APPLICATION_PROBLEM_JSON);
        assertThat(result).bodyJson().isLenientlyEqualTo("""
                {
                  "type": "urn:bankingsim:problem:insufficient-funds",
                  "title": "Insufficient funds",
                  "status": 422,
                  "detail": "The source account balance does not cover the requested amount.",
                  "instance": "/test/application",
                  "code": "INSUFFICIENT_FUNDS",
                  "requestId": "req-1",
                  "timestamp": "2026-11-14T10:15:30.120Z"
                }
                """);
    }

    @Test
    void anUnexpectedErrorRevealsNothingInternal() {
        MvcTestResult result = mvc.get().uri("/test/unexpected").exchange();

        assertThat(result).hasStatus(500);
        assertThat(result).bodyJson().extractingPath("$.code").isEqualTo("INTERNAL_ERROR");
        assertThat(result).bodyText().doesNotContain("jdbc:", "IllegalStateException");
        assertThat(result).bodyJson().doesNotHavePath("$.detail");
    }

    @Test
    void noConnectionFromThePoolIsServiceUnavailableWithRetryAfter() {
        // As the M10 load test produced it: Hikari's timeout, wrapped by the JPA transaction manager.
        MvcTestResult result = mvc.get().uri("/test/pool-timeout").exchange();

        assertThat(result).hasStatus(503).hasHeader("Retry-After", "1");
        assertThat(result).bodyJson().extractingPath("$.code").isEqualTo("SERVICE_UNAVAILABLE");
        assertThat(result).bodyText().doesNotContain("bankingsim-app", "Connection is not available");
    }

    @Test
    void aDatabaseThatRefusesConnectionsIsStillAnInternalError() {
        MvcTestResult result = mvc.get().uri("/test/database-down").exchange();

        assertThat(result).hasStatus(500);
        assertThat(result).bodyJson().extractingPath("$.code").isEqualTo("INTERNAL_ERROR");
    }

    @Test
    void invalidFieldsAreListedOneByOne() {
        MvcTestResult result = mvc.post().uri("/test/validated")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\": \" \", \"reference\": \"too long\"}")
                .exchange();

        assertThat(result).hasStatus(400);
        assertThat(result).bodyJson().extractingPath("$.code").isEqualTo("VALIDATION_FAILED");
        assertThat(result).bodyJson().extractingPath("$.errors[?(@.field == 'name')].code").asArray()
                .containsExactly("NOT_BLANK");
        assertThat(result).bodyJson().extractingPath("$.errors[?(@.field == 'reference')].code").asArray()
                .containsExactly("SIZE");
        assertThat(result).bodyText().doesNotContain("too long");
    }

    @Test
    void anUnreadableBodyIsAMalformedRequestAndIsNotEchoed() {
        MvcTestResult result = mvc.post().uri("/test/validated")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\": secret-not-json")
                .exchange();

        assertThat(result).hasStatus(400);
        assertThat(result).bodyJson().extractingPath("$.code").isEqualTo("MALFORMED_REQUEST");
        assertThat(result).bodyText().doesNotContain("secret-not-json");
    }

    @Test
    void aWrongContentTypeIsAMalformedRequest() {
        MvcTestResult result = mvc.post().uri("/test/validated").contentType(MediaType.TEXT_PLAIN).content("x").exchange();

        assertThat(result).hasStatus(400);
        assertThat(result).bodyJson().extractingPath("$.code").isEqualTo("MALFORMED_REQUEST");
    }

    @Test
    void aWrongMethodIsRejectedWithTheAllowedOnes() {
        MvcTestResult result = mvc.get().uri("/test/validated").exchange();

        assertThat(result).hasStatus(405).hasHeader("Allow", "POST");
        assertThat(result).bodyJson().extractingPath("$.code").isEqualTo("METHOD_NOT_ALLOWED");
    }

    @Test
    void aRouteWithoutHandlerIsNotFound() {
        MvcTestResult result = mvc.get().uri("/test/no-such-route").exchange();

        assertThat(result).hasStatus(404);
        assertThat(result).bodyJson().extractingPath("$.code").isEqualTo("RESOURCE_NOT_FOUND");
    }

    @Test
    void securityRejectionsHaveTheirOwnCodes() {
        MvcTestResult unauthenticated = mvc.get().uri("/test/unauthenticated").exchange();
        assertThat(unauthenticated).hasStatus(401).hasHeader("WWW-Authenticate", "Bearer");
        assertThat(unauthenticated).bodyJson().extractingPath("$.code").isEqualTo("UNAUTHENTICATED");

        MvcTestResult denied = mvc.get().uri("/test/denied").exchange();
        assertThat(denied).hasStatus(403);
        assertThat(denied).bodyJson().extractingPath("$.code").isEqualTo("ACCESS_DENIED");
    }

    /**
     * Registered only in this test's standalone MockMvc. Component scanning of the integration tests
     * skips it: Spring Boot's TestTypeExcludeFilter excludes classes nested in a test class.
     */
    @RestController
    @RequestMapping("/test")
    static class FailingEndpoints {

        @GetMapping("/application")
        void application() {
            throw new ApplicationException(ErrorCode.INSUFFICIENT_FUNDS,
                    "The source account balance does not cover the requested amount.");
        }

        @GetMapping("/unexpected")
        void unexpected() {
            throw new IllegalStateException("internal detail: jdbc:postgresql://db/bankingsim");
        }

        @GetMapping("/pool-timeout")
        void poolTimeout() {
            throw new CannotCreateTransactionException("Could not open JPA EntityManager for transaction",
                    new SQLTransientConnectionException(
                            "bankingsim-app - Connection is not available, request timed out after 2000ms."));
        }

        @GetMapping("/database-down")
        void databaseDown() {
            throw new CannotCreateTransactionException("Could not open JPA EntityManager for transaction",
                    new SQLException("Connection to localhost:5432 refused.", "08001"));
        }

        @GetMapping("/unauthenticated")
        void unauthenticated() {
            throw new InsufficientAuthenticationException("no token");
        }

        @GetMapping("/denied")
        void denied() {
            throw new AccessDeniedException("no role");
        }

        @PostMapping("/validated")
        void validated(@Valid @RequestBody Payload payload) {
        }
    }

    record Payload(@NotBlank String name, @Size(max = 3) String reference) {
    }
}
