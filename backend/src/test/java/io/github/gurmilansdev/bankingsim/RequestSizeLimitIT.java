package io.github.gurmilansdev.bankingsim;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublisher;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;

import io.github.gurmilansdev.bankingsim.support.IntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.web.server.LocalServerPort;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * API specification §13: no request body over 64 KB reaches a controller, whether its length is
 * declared or not. Over real HTTP, on an endpoint open without authentication.
 */
@IntegrationTest
class RequestSizeLimitIT {

    private static final int LIMIT = 64 * 1024;

    private final HttpClient http = HttpClient.newHttpClient();

    @LocalServerPort
    private int port;

    @Test
    void aDeclaredLengthOverTheLimitIsRefusedBeforeReading() throws Exception {
        byte[] body = loginBody(LIMIT + 1);

        HttpResponse<String> response = login(HttpRequest.BodyPublishers.ofByteArray(body), "size-it-1");

        assertThat(response.statusCode()).isEqualTo(413);
        assertThat(response.headers().firstValue("Content-Type")).hasValue("application/problem+json");
        JsonNode problem = JsonMapper.builder().build().readTree(response.body());
        assertThat(problem.path("code").asString()).isEqualTo("PAYLOAD_TOO_LARGE");
        assertThat(problem.path("requestId").asString()).isEqualTo("size-it-1");
    }

    @Test
    void aChunkedBodyIsCutOffAtTheLimit() throws Exception {
        byte[] body = loginBody(LIMIT + 1);
        // An input stream has no known length: the client sends the body chunked, without Content-Length.
        BodyPublisher chunked = HttpRequest.BodyPublishers.ofInputStream(() -> new ByteArrayInputStream(body));

        HttpResponse<String> response = login(chunked, "size-it-2");

        assertThat(response.statusCode()).isEqualTo(413);
        assertThat(code(response)).isEqualTo("PAYLOAD_TOO_LARGE");
    }

    @Test
    void aBodyWithinTheLimitReachesTheController() throws Exception {
        byte[] body = loginBody(LIMIT);
        BodyPublisher chunked = HttpRequest.BodyPublishers.ofInputStream(() -> new ByteArrayInputStream(body));

        HttpResponse<String> declared = login(HttpRequest.BodyPublishers.ofByteArray(body), "size-it-3");
        HttpResponse<String> undeclared = login(chunked, "size-it-4");

        // Read in full and judged by the endpoint: an email of 64 KB is not valid.
        assertThat(declared.statusCode()).isEqualTo(400);
        assertThat(code(declared)).isEqualTo("VALIDATION_FAILED");
        assertThat(undeclared.statusCode()).isEqualTo(400);
        assertThat(code(undeclared)).isEqualTo("VALIDATION_FAILED");
    }

    /** A login request of exactly {@code size} bytes, made long by its email. */
    private static byte[] loginBody(int size) {
        String prefix = "{\"email\":\"";
        String suffix = "@example.test\",\"password\":\"not-a-real-password\"}";
        String body = prefix + "a".repeat(size - prefix.length() - suffix.length()) + suffix;
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        assertThat(bytes).hasSize(size);
        return bytes;
    }

    private HttpResponse<String> login(BodyPublisher body, String requestId) throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/v1/auth/login"))
                .header("Content-Type", "application/json")
                .header("X-Request-Id", requestId)
                .POST(body)
                .build();
        return http.send(request, HttpResponse.BodyHandlers.ofString());
    }

    private static String code(HttpResponse<String> response) {
        return JsonMapper.builder().build().readTree(response.body()).path("code").asString();
    }
}
