package io.github.gurmilansdev.bankingsim;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.actuate.endpoint.web.PathMappedEndpoints;
import org.springframework.http.HttpStatus;
import org.springframework.test.web.servlet.assertj.MockMvcTester;

import io.github.gurmilansdev.bankingsim.support.IntegrationTest;

/**
 * Starts the whole application context and exercises the health endpoints through the real
 * Spring MVC stack. MockMvc opens no TCP port, but requests go through the same
 * DispatcherServlet, filters and handler mappings used in production.
 */
@IntegrationTest
class BankingSimulatorApplicationIT {

    @Autowired
    private MockMvcTester mvc;

    @Autowired
    private PathMappedEndpoints endpoints;

    @Test
    void healthEndpointReportsUp() {
        assertThat(mvc.get().uri("/actuator/health"))
                .hasStatusOk()
                .bodyJson()
                .extractingPath("$.status").isEqualTo("UP");
    }

    @Test
    void livenessAndReadinessProbesAreExposed() {
        assertThat(mvc.get().uri("/actuator/health/liveness")).hasStatusOk();
        assertThat(mvc.get().uri("/actuator/health/readiness")).hasStatusOk();
    }

    @Test
    void healthDoesNotRevealComponents() {
        assertThat(mvc.get().uri("/actuator/health"))
                .bodyJson()
                .doesNotHavePath("$.components");
    }

    @Test
    void onlyTheHealthAndPrometheusEndpointsAreExposed() {
        // Root paths are relative to the actuator base path, /actuator. Prometheus since M9 (MetricsIT).
        assertThat(endpoints.getAllRootPaths()).containsExactlyInAnyOrder("health", "prometheus");
    }

    @Test
    void otherActuatorEndpointsAreRejectedBeforeReachingActuator() {
        assertThat(mvc.get().uri("/actuator/env")).hasStatus(HttpStatus.UNAUTHORIZED);
        assertThat(mvc.get().uri("/actuator/beans")).hasStatus(HttpStatus.UNAUTHORIZED);
    }
}
