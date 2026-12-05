package io.github.gurmilansdev.bankingsim;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Properties;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.boot.Banner;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Configuration;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Unit test of the log format of each profile: it starts a minimal application (no auto-configuration,
 * no web server, no database) that reads the real configuration files, logs one line with a request
 * identifier in the MDC, and reads what reached the console.
 */
@ExtendWith(OutputCaptureExtension.class)
class LoggingConfigurationTest {

    private Properties systemProperties;

    // Spring Boot passes the log format to Logback through system properties, and sets one only if
    // it is not set yet: without this, the first application started in this JVM would decide the
    // format of all the others.
    @BeforeEach
    void saveSystemProperties() {
        systemProperties = (Properties) System.getProperties().clone();
    }

    @AfterEach
    void restoreSystemProperties() {
        System.setProperties(systemProperties);
    }

    @ParameterizedTest
    @ValueSource(strings = { "local", "test" })
    void developmentAndTestsWriteReadableTextWithTheRequestIdentifier(String profile, CapturedOutput output) {
        String requestId = "text-" + UUID.randomUUID();

        String line = logOneLine(output, requestId, profile);

        assertThat(line).doesNotStartWith("{")
                .contains("[" + requestId + "]")
                .contains(" INFO ")
                // The text layout shortens logger names over 39 characters: i.g.g.bankingsim.LoggingProbe.
                .contains(" i.g.g.bankingsim.LoggingProbe ")
                .endsWith("probe " + requestId);
    }

    @ParameterizedTest
    @ValueSource(strings = { "demo", "" })
    void otherEnvironmentsWriteOneJsonObjectPerLine(String profile, CapturedOutput output) {
        String requestId = "json-" + UUID.randomUUID();

        JsonNode line = JsonMapper.builder().build().readTree(logOneLine(output, requestId, profile));

        assertThat(line.path("@timestamp").asString()).isNotBlank();
        assertThat(line.path("log").path("level").asString()).isEqualTo("INFO");
        assertThat(line.path("log").path("logger").asString()).isEqualTo("io.github.gurmilansdev.bankingsim.LoggingProbe");
        assertThat(line.path("message").asString()).isEqualTo("probe " + requestId);
        assertThat(line.path("requestId").asString()).isEqualTo(requestId);
        assertThat(line.path("service").path("name").asString()).isEqualTo("bankingsim-backend");
    }

    /** Starts the application with the given profile ("" for none) and returns the probe's line. */
    private static String logOneLine(CapturedOutput output, String requestId, String profile) {
        SpringApplicationBuilder application = new SpringApplicationBuilder(NoBeans.class)
                .web(WebApplicationType.NONE)
                .bannerMode(Banner.Mode.OFF)
                .logStartupInfo(false)
                // The local profile imports infra/.env, which a build machine does not have: the
                // database settings it holds play no part in the log format.
                .properties("spring.config.on-not-found=ignore");
        if (!profile.isEmpty()) {
            application.profiles(profile);
        }
        try (ConfigurableApplicationContext context = application.run()) {
            MDC.put("requestId", requestId);
            try {
                LoggerFactory.getLogger("io.github.gurmilansdev.bankingsim.LoggingProbe").info("probe {}", requestId);
            }
            finally {
                MDC.remove("requestId");
            }
        }
        List<String> lines = output.getOut().lines().filter(line -> line.contains("probe " + requestId)).toList();
        assertThat(lines).as("lines logged by the probe").hasSize(1);
        return lines.getFirst();
    }

    @Configuration(proxyBeanMethods = false)
    static class NoBeans {
    }
}
