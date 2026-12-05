package io.github.gurmilansdev.bankingsim;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;

import io.github.gurmilansdev.bankingsim.support.IntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.web.server.LocalServerPort;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The provisional security chain over real HTTP: everything but health is rejected, and every
 * rejection is in the API error format with the request identifier.
 */
@IntegrationTest
class SecurityIT {

    private final HttpClient http = HttpClient.newHttpClient();

    @LocalServerPort
    private int port;

    @Test
    void theHealthProbesNeedNoAuthentication() throws Exception {
        assertThat(send("GET", "/actuator/health/liveness").statusCode()).isEqualTo(200);
        assertThat(send("GET", "/actuator/health/readiness").statusCode()).isEqualTo(200);
    }

    @Test
    void anyOtherRequestIsRejectedInTheApiErrorFormat() throws Exception {
        HttpResponse<String> response = send("GET", "/api/v1/accounts", "X-Request-Id", "security-it-1");

        assertThat(response.statusCode()).isEqualTo(401);
        assertThat(response.headers().firstValue("Content-Type")).hasValue("application/problem+json");
        assertThat(response.headers().firstValue("WWW-Authenticate")).hasValue("Bearer");
        assertThat(response.headers().firstValue("X-Request-Id")).hasValue("security-it-1");
        assertThat(response.headers().firstValue("Cache-Control")).hasValueSatisfying(value -> assertThat(value).contains("no-store"));

        JsonNode problem = JsonMapper.builder().build().readTree(response.body());
        assertThat(problem.path("type").asString()).isEqualTo("urn:bankingsim:problem:unauthenticated");
        assertThat(problem.path("status").asInt()).isEqualTo(401);
        assertThat(problem.path("code").asString()).isEqualTo("UNAUTHENTICATED");
        assertThat(problem.path("instance").asString()).isEqualTo("/api/v1/accounts");
        assertThat(problem.path("requestId").asString()).isEqualTo("security-it-1");
        assertThat(problem.path("timestamp").asString()).matches("\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}\\.\\d{3}Z");
    }

    @Test
    void everyResponseCarriesTheSecurityHeadersOfAJsonApi() throws Exception {
        // A rejection by the security chain and a response of a permitted endpoint alike.
        for (HttpResponse<String> response : List.of(send("GET", "/api/v1/accounts"),
                send("GET", "/actuator/health/liveness"))) {
            assertThat(response.headers().firstValue("Content-Security-Policy"))
                    .hasValue("default-src 'none'; frame-ancestors 'none'");
            assertThat(response.headers().firstValue("Referrer-Policy")).hasValue("no-referrer");
            assertThat(response.headers().firstValue("X-Content-Type-Options")).hasValue("nosniff");
            assertThat(response.headers().firstValue("X-Frame-Options")).hasValue("DENY");
        }
    }

    @Test
    void aRouteThatDoesNotExistIsRejectedTheSameWay() throws Exception {
        // Without authentication the API does not reveal which routes exist.
        HttpResponse<String> response = send("GET", "/no-such-route");

        assertThat(response.statusCode()).isEqualTo(401);
        assertThat(code(response)).isEqualTo("UNAUTHENTICATED");
    }

    @Test
    void theErrorPageCannotBeRequestedDirectly() throws Exception {
        assertThat(send("GET", "/error").statusCode()).isEqualTo(401);
    }

    @Test
    void aWrongMethodOnAPermittedPathIsAProblemToo() throws Exception {
        HttpResponse<String> response = send("POST", "/actuator/health/liveness");

        assertThat(response.statusCode()).isEqualTo(405);
        assertThat(code(response)).isEqualTo("METHOD_NOT_ALLOWED");
    }

    private HttpResponse<String> send(String method, String path, String... headers)
            throws IOException, InterruptedException {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .method(method, HttpRequest.BodyPublishers.noBody());
        if (headers.length > 0) {
            request.headers(headers);
        }
        return http.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private static String code(HttpResponse<String> response) {
        return JsonMapper.builder().build().readTree(response.body()).path("code").asString();
    }
}
