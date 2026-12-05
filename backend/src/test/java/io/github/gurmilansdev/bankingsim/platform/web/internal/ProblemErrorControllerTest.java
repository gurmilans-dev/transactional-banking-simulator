package io.github.gurmilansdev.bankingsim.platform.web.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;

import jakarta.servlet.DispatcherType;
import jakarta.servlet.RequestDispatcher;
import org.junit.jupiter.api.Test;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;

/** Unit test: the ERROR dispatch of the container, simulated with the attributes it sets. */
class ProblemErrorControllerTest {

    private final ProblemErrorController controller = new ProblemErrorController(
            new ProblemDetails(Clock.fixed(Instant.parse("2026-11-14T10:15:30Z"), ZoneOffset.UTC)));

    @Test
    void rendersTheErrorOfTheOriginalRequestInTheApiFormat() {
        MockHttpServletRequest request = errorDispatch(404, "/api/v1/accounts/42");

        ResponseEntity<ProblemDetail> response = controller.error(request);

        assertThat(response.getStatusCode().value()).isEqualTo(404);
        ProblemDetail problem = response.getBody();
        assertThat(problem.getInstance()).hasToString("/api/v1/accounts/42");
        assertThat(problem.getProperties()).containsEntry("code", "RESOURCE_NOT_FOUND")
                .containsEntry("requestId", "chosen-by-the-filter")
                .containsEntry("timestamp", "2026-11-14T10:15:30.000Z");
    }

    @Test
    void anErrorWithoutStatusIsAnInternalError() {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/error");

        ResponseEntity<ProblemDetail> response = controller.error(request);

        assertThat(response.getStatusCode().value()).isEqualTo(500);
        assertThat(response.getBody().getProperties()).containsEntry("code", "INTERNAL_ERROR");
    }

    private static MockHttpServletRequest errorDispatch(int status, String originalPath) {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/error");
        request.setDispatcherType(DispatcherType.ERROR);
        request.setAttribute(RequestDispatcher.ERROR_STATUS_CODE, status);
        request.setAttribute(RequestDispatcher.ERROR_REQUEST_URI, originalPath);
        request.setAttribute(RequestIdFilter.ATTRIBUTE, "chosen-by-the-filter");
        return request;
    }
}
