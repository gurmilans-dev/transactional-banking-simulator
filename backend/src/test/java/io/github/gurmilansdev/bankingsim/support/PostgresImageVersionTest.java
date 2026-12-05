package io.github.gurmilansdev.bankingsim.support;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.PropertySource;
import org.springframework.core.io.FileSystemResource;

/**
 * Unit test: the integration tests run on the same PostgreSQL image as the development
 * database (ADR-0013). The two live in different files, Java code and Docker Compose
 * configuration, and nothing else would notice if only one of them were upgraded.
 */
class PostgresImageVersionTest {

    // Relative to backend/, the working directory of Surefire.
    private static final String COMPOSE_FILE = "../infra/compose.yaml";

    @Test
    void testsUseTheImageOfTheDevelopmentDatabase() throws IOException {
        List<PropertySource<?>> documents = new YamlPropertySourceLoader()
                .load("compose", new FileSystemResource(COMPOSE_FILE));

        assertThat(documents).hasSize(1);
        assertThat(documents.getFirst().getProperty("services.db.image"))
                .as("image of service db in %s", COMPOSE_FILE)
                .hasToString(PostgresTestConfiguration.POSTGRES_IMAGE);
    }
}
