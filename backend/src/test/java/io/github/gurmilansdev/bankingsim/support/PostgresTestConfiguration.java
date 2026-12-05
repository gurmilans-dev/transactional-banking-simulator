package io.github.gurmilansdev.bankingsim.support;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.test.context.DynamicPropertyRegistrar;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;
import org.testcontainers.utility.MountableFile;

/**
 * The PostgreSQL database of the integration tests, as beans of the test application context.
 *
 * <p>The container is a bean, so its lifecycle is the context's: it starts when the context is
 * created and stops when the context is closed (evicted from the context cache, or at the end
 * of the test JVM). A cached context can therefore never point at a container that has already
 * been stopped, and every test class that shares the context shares the container too.
 *
 * <p>The container runs the same initialisation script as the development database
 * ({@code infra/postgres/init}): the application connects as {@code bankingsim_app}, Flyway as
 * {@code bankingsim_owner}. Nothing is read from the developer's {@code infra/.env}.
 */
@TestConfiguration(proxyBeanMethods = false)
public class PostgresTestConfiguration {

    /** Must match the image in {@code infra/compose.yaml} (ADR-0013); see {@code PostgresImageVersionTest}. */
    public static final String POSTGRES_IMAGE =
            "postgres:18.7@sha256:64c8b0d31e4ab6ea665e8426ea406a94bf52de3c05b3a4a8bf713704eefa9328";

    // Relative to backend/, the working directory of Surefire and Failsafe.
    private static final String INIT_SCRIPT = "../infra/postgres/init/01-create-roles.sh";

    // Valid only inside the throwaway container.
    private static final String OWNER_PASSWORD = "test-only-owner";
    private static final String APP_PASSWORD = "test-only-app";

    @Bean(initMethod = "start", destroyMethod = "stop")
    PostgreSQLContainer postgresContainer() {
        // Tag and digest: Testcontainers reads "postgres:18.7" as the image name, so it is declared a postgres image.
        return new PostgreSQLContainer(DockerImageName.parse(POSTGRES_IMAGE).asCompatibleSubstituteFor("postgres"))
                .withEnv("BANKINGSIM_DB_OWNER_PASSWORD", OWNER_PASSWORD)
                .withEnv("BANKINGSIM_DB_APP_PASSWORD", APP_PASSWORD)
                // 0755: executable, so the image's entrypoint runs it as a script instead of sourcing it.
                .withCopyFileToContainer(MountableFile.forHostPath(INIT_SCRIPT, 0755),
                        "/docker-entrypoint-initdb.d/01-create-roles.sh");
    }

    // The parameter makes Spring create (and start, through initMethod) the container first.
    @Bean
    TestDatabase testDatabase(PostgreSQLContainer postgresContainer) {
        String jdbcUrl = "jdbc:postgresql://%s:%d/bankingsim".formatted(postgresContainer.getHost(),
                postgresContainer.getMappedPort(PostgreSQLContainer.POSTGRESQL_PORT));
        return new TestDatabase(jdbcUrl, OWNER_PASSWORD, APP_PASSWORD);
    }

    // Only what depends on the container; users and every other setting come from application.yml.
    @Bean
    DynamicPropertyRegistrar databaseProperties(TestDatabase database) {
        return registry -> {
            registry.add("spring.datasource.url", database::jdbcUrl);
            registry.add("spring.datasource.password", database::appPassword);
            registry.add("spring.flyway.password", database::ownerPassword);
        };
    }
}
