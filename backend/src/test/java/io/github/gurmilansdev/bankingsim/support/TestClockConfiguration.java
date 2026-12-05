package io.github.gurmilansdev.bankingsim.support;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

/**
 * Replaces the application clock, for injection, with a {@link TestClock}. Part of the single
 * integration test configuration ({@link IntegrationTest}): controlling the time needs no
 * {@code @MockitoBean}, which would create a second context and a second database container.
 */
@TestConfiguration(proxyBeanMethods = false)
public class TestClockConfiguration {

    // @Primary: the application's own Clock bean stays in the context, but injection picks this one.
    @Bean
    @Primary
    TestClock testClock() {
        return new TestClock();
    }
}
