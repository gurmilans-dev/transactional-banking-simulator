package io.github.gurmilansdev.bankingsim.platform.security.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import io.github.gurmilansdev.bankingsim.platform.security.RequiresCurrentAuthorization;
import io.github.gurmilansdev.bankingsim.platform.web.ApplicationException;
import io.github.gurmilansdev.bankingsim.platform.web.ErrorCode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.method.HandlerMethod;

/**
 * The check of DI-19 in isolation: which requests it applies to, and that it asks about the user and
 * the version of the token, not about anything in the request.
 */
class CurrentAuthorizationInterceptorTest {

    private static final UUID USER = UUID.fromString("0191f3a2-7c1e-7a44-9b5d-2f6f0c1e8a01");

    private UUID askedUser;

    private long askedVersion = -1;

    private boolean current = true;

    private final CurrentAuthorizationInterceptor interceptor = new CurrentAuthorizationInterceptor((userId, version) -> {
        askedUser = userId;
        askedVersion = version;
        return current;
    });

    @BeforeEach
    void signedInWithATokenOfVersionSeven() {
        Jwt jwt = Jwt.withTokenValue("token").header("alg", "RS256").subject(USER.toString())
                .claim(JwtConfiguration.ROLES, List.of("OPERATOR")).claim(JwtConfiguration.SECURITY_VERSION, 7L)
                .issuedAt(Instant.now()).expiresAt(Instant.now().plusSeconds(600)).build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt));
    }

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void anAnnotatedEndpointAsksWhetherTheTokensVersionIsStillCurrent() throws Exception {
        assertThat(handle("POST", "/api/v1/transfers", "sensitive")).isTrue();

        assertThat(askedUser).isEqualTo(USER);
        assertThat(askedVersion).isEqualTo(7L);
    }

    @Test
    void anOutdatedTokenIsRefusedBeforeTheOperationStarts() {
        current = false;

        assertThatThrownBy(() -> handle("POST", "/api/v1/transfers", "sensitive"))
                .isInstanceOfSatisfying(ApplicationException.class,
                        ex -> assertThat(ex.code()).isEqualTo(ErrorCode.ACCESS_TOKEN_OUTDATED));
    }

    @Test
    void everythingUnderTheOperatorsSectionIsCheckedEvenWithoutTheAnnotation() {
        current = false;

        assertThatThrownBy(() -> handle("GET", "/api/v1/ops/users", "plain"))
                .isInstanceOfSatisfying(ApplicationException.class,
                        ex -> assertThat(ex.code()).isEqualTo(ErrorCode.ACCESS_TOKEN_OUTDATED));
    }

    @Test
    void aPlainReadOfOnesOwnDataIsNotChecked() throws Exception {
        current = false;

        assertThat(handle("GET", "/api/v1/accounts", "plain")).isTrue();
        assertThat(askedUser).as("the directory of versions was not even asked").isNull();
    }

    private boolean handle(String method, String path, String handlerMethod) throws Exception {
        HandlerMethod handler = new HandlerMethod(new Endpoints(), Endpoints.class.getDeclaredMethod(handlerMethod));
        return interceptor.preHandle(new MockHttpServletRequest(method, path), new MockHttpServletResponse(), handler);
    }

    static class Endpoints {

        @RequiresCurrentAuthorization
        void sensitive() {
        }

        void plain() {
        }
    }
}
