package io.github.gurmilansdev.bankingsim.support;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

import org.springframework.boot.micrometer.metrics.test.autoconfigure.AutoConfigureMetrics;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;

/**
 * An integration test: the whole application context, the {@code test} profile and a real
 * PostgreSQL database in a container, reached as {@code bankingsim_app} (Flyway as
 * {@code bankingsim_owner}). The application also listens on a random port, so tests can send real
 * HTTP requests through Tomcat (servlet error dispatches included) as well as use MockMvc. The
 * clock is a {@link TestClock}.
 *
 * <p>Every integration test uses exactly this configuration, so they all share one cached
 * application context and one database container. Adding {@code @MockitoBean},
 * {@code @DirtiesContext}, {@code @TestPropertySource} or another {@code @Import} to a test class
 * changes the configuration and therefore creates a new context and a new container: do it
 * only with a written reason.
 *
 * <p>Rules for the tests (ADR-0013):
 * <ul>
 *   <li>No {@code @Transactional} on tests, so the code under test really commits.</li>
 *   <li>Each test creates its own data with unique keys and never depends on the execution order.</li>
 *   <li>Structural fixtures (DDL) run as the owner, in one of two ways depending on who uses them:
 *     <ul>
 *       <li>Used only by the transaction that creates them: create and check, then roll back.
 *           DDL is transactional in PostgreSQL, so no other session ever sees the fixture.</li>
 *       <li>Used by another connection, for example the application's: commit the DDL and its
 *           {@code GRANT}s together, because uncommitted changes, catalog included, are invisible
 *           to other sessions. Give the objects unique names and drop them as the owner in a
 *           {@code finally} block, with a {@code lock_timeout} so the drop fails instead of
 *           waiting.</li>
 *     </ul>
 *   </li>
 *   <li>Statements expected to fail run on dedicated connections ({@link TestDatabase}), never on
 *       the application's pool.</li>
 *   <li>A test that fixes or advances the {@link TestClock} resets it afterwards.</li>
 * </ul>
 */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@Documented
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc
// Without it a Spring Boot test replaces the Prometheus registry with an in-memory one and has no
// /actuator/prometheus: the scrape, and the labels it exposes, would go untested (MetricsIT).
@AutoConfigureMetrics
@ActiveProfiles("test")
@Import({ PostgresTestConfiguration.class, TestClockConfiguration.class, TestJwtKeysConfiguration.class,
        TestOutboxConfiguration.class })
public @interface IntegrationTest {
}
