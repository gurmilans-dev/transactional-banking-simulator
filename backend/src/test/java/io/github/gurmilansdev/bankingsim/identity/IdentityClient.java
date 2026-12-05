package io.github.gurmilansdev.bankingsim.identity;

import java.util.UUID;

import jakarta.servlet.http.Cookie;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** The authentication API as a client sees it, over MockMvc with the real security chain. */
public final class IdentityClient {

    public static final String ORIGIN = "http://localhost:5173";

    public static final String PASSWORD = "a-long-test-passphrase";

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final MockMvcTester mvc;

    public IdentityClient(MockMvcTester mvc) {
        this.mvc = mvc;
    }

    public static String uniqueEmail() {
        return "user-" + UUID.randomUUID() + "@example.com";
    }

    public MvcTestResult register(String email, String password) {
        return register(email, password, "Test User");
    }

    public MvcTestResult register(String email, String password, String fullName) {
        return mvc.post().uri("/api/v1/auth/register").contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"email": "%s", "password": "%s", "fullName": "%s"}""".formatted(email, password, fullName))
                .exchange();
    }

    public MvcTestResult login(String email, String password) {
        return mvc.post().uri("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"email": "%s", "password": "%s"}""".formatted(email, password))
                .exchange();
    }

    public MvcTestResult refresh(String refreshToken, String origin) {
        var request = mvc.post().uri("/api/v1/auth/refresh").cookie(new Cookie("fb_refresh", refreshToken));
        if (origin != null) {
            request.header("Origin", origin);
        }
        return request.exchange();
    }

    public MvcTestResult logout(String refreshToken, String origin) {
        var request = mvc.post().uri("/api/v1/auth/logout").cookie(new Cookie("fb_refresh", refreshToken));
        if (origin != null) {
            request.header("Origin", origin);
        }
        return request.exchange();
    }

    public MvcTestResult me(String accessToken) {
        return mvc.get().uri("/api/v1/me").header("Authorization", "Bearer " + accessToken).exchange();
    }

    /** PATCH /me with a raw JSON body, so a test can send what a client should not. */
    public MvcTestResult patchProfile(String accessToken, String json) {
        return mvc.patch().uri("/api/v1/me").header("Authorization", "Bearer " + accessToken)
                .contentType(MediaType.APPLICATION_JSON).content(json).exchange();
    }

    public MvcTestResult changePassword(String accessToken, String currentPassword, String newPassword) {
        return mvc.post().uri("/api/v1/me/password").header("Authorization", "Bearer " + accessToken)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"currentPassword": "%s", "newPassword": "%s"}""".formatted(currentPassword, newPassword))
                .exchange();
    }

    public Signed signIn(String email, String password) {
        MvcTestResult result = login(email, password);
        JsonNode body = json(result);
        return new Signed(email, body.path("user").path("id").asString(), body.path("accessToken").asString(),
                refreshCookie(result));
    }

    /** A registered user, signed in: its tokens. */
    public Signed signUp() {
        return signUp("Test User");
    }

    /** A registered user with this full name, signed in. */
    public Signed signUp(String fullName) {
        String email = uniqueEmail();
        register(email, PASSWORD, fullName);
        return signIn(email);
    }

    public Signed signIn(String email) {
        MvcTestResult result = login(email, PASSWORD);
        JsonNode body = json(result);
        return new Signed(email, body.path("user").path("id").asString(), body.path("accessToken").asString(),
                refreshCookie(result));
    }

    public static JsonNode json(MvcTestResult result) {
        try {
            return JSON.readTree(result.getResponse().getContentAsString());
        }
        catch (java.io.UnsupportedEncodingException ex) {
            throw new IllegalStateException(ex);
        }
    }

    /** The value of the fb_refresh cookie set by the response. */
    public static String refreshCookie(MvcTestResult result) {
        String header = result.getResponse().getHeader("Set-Cookie");
        if (header == null || !header.startsWith("fb_refresh=")) {
            throw new IllegalStateException("No refresh cookie in " + header);
        }
        return header.substring("fb_refresh=".length(), header.indexOf(';'));
    }

    public record Signed(String email, String userId, String accessToken, String refreshToken) {
    }
}
