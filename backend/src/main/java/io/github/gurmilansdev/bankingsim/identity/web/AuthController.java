package io.github.gurmilansdev.bankingsim.identity.web;

import java.net.URI;
import java.time.Clock;
import java.time.Duration;

import io.github.gurmilansdev.bankingsim.identity.application.AuthenticationResults.LoginResult;
import io.github.gurmilansdev.bankingsim.identity.application.AuthenticationResults.RefreshResult;
import io.github.gurmilansdev.bankingsim.identity.application.AuthenticationResults.RegistrationResult;
import io.github.gurmilansdev.bankingsim.identity.application.AuthenticationResults.Session;
import io.github.gurmilansdev.bankingsim.identity.application.AuthenticationService;
import io.github.gurmilansdev.bankingsim.identity.web.IdentityDtos.LoginRequest;
import io.github.gurmilansdev.bankingsim.identity.web.IdentityDtos.RegisterRequest;
import io.github.gurmilansdev.bankingsim.identity.web.IdentityDtos.TokenResponse;
import io.github.gurmilansdev.bankingsim.identity.web.IdentityDtos.UserResponse;
import io.github.gurmilansdev.bankingsim.platform.security.OriginPolicy;
import io.github.gurmilansdev.bankingsim.platform.web.ApplicationException;
import io.github.gurmilansdev.bankingsim.platform.web.ErrorCode;
import jakarta.validation.Valid;
import org.jspecify.annotations.Nullable;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * The authentication endpoints (API specification §11.1). The use cases return results; this
 * controller turns them into HTTP, after their transactions have been committed.
 */
@RestController
@RequestMapping("/api/v1/auth")
class AuthController {

    static final String REFRESH_COOKIE = "fb_refresh";

    // The cookie travels only to the authentication endpoints, never to the rest of the API.
    private static final String COOKIE_PATH = "/api/v1/auth";

    private final AuthenticationService authentication;

    private final OriginPolicy origins;

    private final Clock clock;

    AuthController(AuthenticationService authentication, OriginPolicy origins, Clock clock) {
        this.authentication = authentication;
        this.origins = origins;
        this.clock = clock;
    }

    @PostMapping("/register")
    ResponseEntity<UserResponse> register(@Valid @RequestBody RegisterRequest request) {
        return switch (authentication.register(request.email(), request.password(), request.fullName())) {
            case RegistrationResult.Registered registered ->
                    ResponseEntity.created(URI.create("/api/v1/me")).body(UserResponse.of(registered.user()));
            case RegistrationResult.EmailAlreadyRegistered taken ->
                    throw new ApplicationException(ErrorCode.EMAIL_ALREADY_REGISTERED, "The email is already registered.");
            case RegistrationResult.Busy busy -> throw busy();
        };
    }

    @PostMapping("/login")
    ResponseEntity<TokenResponse> login(@Valid @RequestBody LoginRequest request) {
        return switch (authentication.login(request.email(), request.password())) {
            case LoginResult.Authenticated authenticated -> withSession(authenticated.session());
            case LoginResult.InvalidCredentials invalid ->
                    throw new ApplicationException(ErrorCode.INVALID_CREDENTIALS, "Invalid email or password.");
            case LoginResult.Locked locked -> throw new ApplicationException(ErrorCode.LOGIN_TEMPORARILY_LOCKED,
                    "Too many failed sign-ins. Retry later.", Duration.between(clock.instant(), locked.until()));
            case LoginResult.Busy busy -> throw busy();
        };
    }

    @PostMapping("/refresh")
    ResponseEntity<TokenResponse> refresh(@CookieValue(name = REFRESH_COOKIE, required = false) @Nullable String token,
            @RequestHeader(name = HttpHeaders.ORIGIN, required = false) @Nullable String origin) {
        requireAllowedOrigin(origin);
        if (token == null) {
            throw invalidRefreshToken();
        }
        return switch (authentication.refresh(token)) {
            case RefreshResult.Refreshed refreshed -> withSession(refreshed.session());
            // No Set-Cookie: the browser keeps the cookie the winning request has just set (specification §11.1).
            case RefreshResult.Rotated rotated -> throw new ApplicationException(ErrorCode.REFRESH_TOKEN_ROTATED,
                    "The session was renewed by another request. Retry once.");
            case RefreshResult.ReuseDetected reused -> throw invalidRefreshToken();
            case RefreshResult.Invalid invalid -> throw invalidRefreshToken();
        };
    }

    @PostMapping("/logout")
    ResponseEntity<Void> logout(@CookieValue(name = REFRESH_COOKIE, required = false) @Nullable String token,
            @RequestHeader(name = HttpHeaders.ORIGIN, required = false) @Nullable String origin) {
        requireAllowedOrigin(origin);
        if (token != null) {
            authentication.logout(token);
        }
        // 204 even without a valid cookie (specification §11.1), and the cookie is cleared anyway.
        return ResponseEntity.noContent()
                .header(HttpHeaders.SET_COOKIE, cookie("", Duration.ZERO).toString())
                .build();
    }

    private ResponseEntity<TokenResponse> withSession(Session session) {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .header(HttpHeaders.SET_COOKIE, cookie(session.refreshToken(), Duration.ofDays(7)).toString())
                .body(TokenResponse.of(session));
    }

    /** HttpOnly: invisible to JavaScript. Secure and SameSite=Strict, scoped to the auth endpoints. */
    private static ResponseCookie cookie(String value, Duration maxAge) {
        return ResponseCookie.from(REFRESH_COOKIE, value)
                .httpOnly(true)
                .secure(true)
                .sameSite("Strict")
                .path(COOKIE_PATH)
                .maxAge(maxAge)
                .build();
    }

    /** The refresh cookie authenticates these requests, so a cross-site request must not reach them. */
    private void requireAllowedOrigin(@Nullable String origin) {
        if (!origins.isAllowed(origin)) {
            throw new ApplicationException(ErrorCode.ORIGIN_NOT_ALLOWED, "Origin missing or not allowed.");
        }
    }

    private static ApplicationException invalidRefreshToken() {
        return new ApplicationException(ErrorCode.REFRESH_TOKEN_INVALID, "The session is no longer valid.");
    }

    private static ApplicationException busy() {
        return new ApplicationException(ErrorCode.SERVICE_UNAVAILABLE, "Too many sign-ins at the same time. Retry shortly.");
    }
}
