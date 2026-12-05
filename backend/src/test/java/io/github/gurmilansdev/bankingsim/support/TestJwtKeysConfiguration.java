package io.github.gurmilansdev.bankingsim.support;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.test.context.DynamicPropertyRegistrar;

/** Signing keys for the integration tests, part of the single configuration of {@link IntegrationTest}. */
@TestConfiguration(proxyBeanMethods = false)
public class TestJwtKeysConfiguration {

    @Bean
    TestJwtKeys testJwtKeys() {
        return new TestJwtKeys();
    }

    @Bean
    DynamicPropertyRegistrar jwtKeyProperties(TestJwtKeys keys) {
        return registry -> {
            registry.add("bankingsim.security.jwt.private-key", keys::privateKeyLocation);
            registry.add("bankingsim.security.jwt.public-key", keys::publicKeyLocation);
        };
    }
}
