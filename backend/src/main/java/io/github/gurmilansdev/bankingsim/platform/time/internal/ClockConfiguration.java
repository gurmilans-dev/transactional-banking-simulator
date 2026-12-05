package io.github.gurmilansdev.bankingsim.platform.time.internal;

import java.time.Clock;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * The application clock (domain model, "time"): every module asks this bean for the current time,
 * never {@code Instant.now()} or the system clock directly, so that tests can control it.
 *
 * <p>Other modules depend on {@link Clock}, a JDK type: they need no type of the platform module.
 * Business instants are {@code Instant}s in UTC; calendar rules use their own reference zone.
 */
@Configuration(proxyBeanMethods = false)
class ClockConfiguration {

    @Bean
    Clock clock() {
        return Clock.systemUTC();
    }
}
