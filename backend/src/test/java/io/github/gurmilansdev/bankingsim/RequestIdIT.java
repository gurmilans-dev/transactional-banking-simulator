package io.github.gurmilansdev.bankingsim;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.UUID;

import io.github.gurmilansdev.bankingsim.support.IntegrationTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.web.servlet.assertj.MockMvcTester;

/**
 * X-Request-Id and the request log line, end to end. Real HTTP requests go through Tomcat, its
 * virtual threads and its ERROR dispatch; MockMvc runs consecutive requests on the test thread.
 */
@IntegrationTest
@ExtendWith(OutputCaptureExtension.class)
class RequestIdIT {

    private static final String UUID_PATTERN = "[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}";

    private final HttpClient http = HttpClient.newHttpClient();

    @LocalServerPort
    private int port;

    @Autowired
    private MockMvcTester mvc;

    @Test
    void returnsTheIdentifierSentByTheClientAndLogsItWithTheRequest(CapturedOutput output) throws Exception {
        String requestId = "it-" + UUID.randomUUID();

        HttpResponse<String> response = get("/actuator/health/liveness", "X-Request-Id", requestId);

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.headers().firstValue("X-Request-Id")).hasValue(requestId);
        assertThat(requestLine(output, requestId)).contains("GET /actuator/health/liveness -> 200");
    }

    @Test
    void generatesAnIdentifierWhenTheClientSendsNone(CapturedOutput output) throws Exception {
        HttpResponse<String> response = get("/actuator/health/liveness");

        String requestId = response.headers().firstValue("X-Request-Id").orElseThrow();
        assertThat(requestId).matches(UUID_PATTERN);
        assertThat(requestLine(output, requestId)).contains("-> 200");
    }

    @Test
    void neverUsesNorLogsAnInvalidIdentifier(CapturedOutput output) throws Exception {
        String invalid = "not valid! " + UUID.randomUUID();

        HttpResponse<String> response = get("/actuator/health/liveness", "X-Request-Id", invalid);

        String requestId = response.headers().firstValue("X-Request-Id").orElseThrow();
        assertThat(requestId).matches(UUID_PATTERN);
        requestLine(output, requestId);
        assertThat(output.getOut()).doesNotContain(invalid);
    }

    @Test
    void keepsTheIdentifierOnAnErrorResponse(CapturedOutput output) throws Exception {
        String requestId = "missing-" + UUID.randomUUID();

        // Rejected by the security chain, which runs after the request identifier filter.
        HttpResponse<String> response = get("/no-such-route", "X-Request-Id", requestId);

        assertThat(response.statusCode()).isEqualTo(401);
        assertThat(response.headers().allValues("X-Request-Id")).containsExactly(requestId);
        assertThat(requestLine(output, requestId)).contains("GET /no-such-route -> 401");
    }

    @Test
    void logsNeitherCredentialsNorTheQueryString(CapturedOutput output) throws Exception {
        String requestId = "secrets-" + UUID.randomUUID();

        get("/no-such-route?password=secret-in-query", "X-Request-Id", requestId,
                "Authorization", "Bearer secret-token", "Cookie", "session=secret-cookie");

        assertThat(requestLine(output, requestId)).contains("GET /no-such-route -> 401");
        assertThat(output.getOut()).doesNotContain("secret-in-query", "secret-token", "secret-cookie");
    }

    @Test
    void consecutiveRequestsOnTheSameThreadGetTheirOwnIdentifier() {
        String first = mvc.get().uri("/actuator/health/liveness").exchange().getResponse().getHeader("X-Request-Id");
        assertThat(MDC.get("requestId")).as("MDC after the first request").isNull();

        String second = mvc.get().uri("/actuator/health/liveness").exchange().getResponse().getHeader("X-Request-Id");
        assertThat(MDC.get("requestId")).as("MDC after the second request").isNull();

        assertThat(first).matches(UUID_PATTERN);
        assertThat(second).matches(UUID_PATTERN).isNotEqualTo(first);
    }

    private HttpResponse<String> get(String path, String... headers) throws IOException, InterruptedException {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path));
        if (headers.length > 0) {
            request.headers(headers);
        }
        return http.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    /** The request's log line: written by the server thread, so it may appear just after the response. */
    private static String requestLine(CapturedOutput output, String requestId) {
        await().atMost(Duration.ofSeconds(5)).until(() -> output.getOut().contains("[" + requestId + "]"));
        return output.getOut().lines()
                .filter(line -> line.contains("[" + requestId + "]") && line.contains("RequestLoggingFilter"))
                .findFirst()
                .orElseThrow();
    }
}
