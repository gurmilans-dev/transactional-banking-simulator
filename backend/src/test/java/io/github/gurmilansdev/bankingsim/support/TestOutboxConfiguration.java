package io.github.gurmilansdev.bankingsim.support;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;

/**
 * Adds a consumer for the tests to the outbox. Part of the single integration test configuration
 * ({@link IntegrationTest}): the outbox collects its handlers when the context starts, so a handler
 * a test wants to observe must be a bean of that one context.
 */
@TestConfiguration(proxyBeanMethods = false)
public class TestOutboxConfiguration {

    @Bean
    RecordingOutboxHandler recordingOutboxHandler() {
        return new RecordingOutboxHandler();
    }
}
