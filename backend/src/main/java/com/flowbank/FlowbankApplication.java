package com.flowbank;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.core.env.ConfigurableEnvironment;

/**
 * Entry point of the FlowBank One backend.
 *
 * <p>Its package, {@code com.flowbank}, is the root of component scanning and of the application
 * modules: every direct sub-package is a module (ADR-0001), described by the
 * {@code @ApplicationModule} annotation in its {@code package-info.java}.
 */
@SpringBootApplication
public class FlowbankApplication {

    public static void main(String[] args) {
        SpringApplication application = new SpringApplication(FlowbankApplication.class);
        application.addInitializers(context -> requireDatabasePasswords(context.getEnvironment()));
        application.run(args);
    }

    /**
     * When Spring Boot binds configuration properties, an unresolvable {@code ${...}} placeholder
     * is kept as literal text: a missing password would surface only later, as "password
     * authentication failed". Declaring the two passwords as required makes the context refuse to
     * start, naming the missing value, before any bean is created.
     */
    static void requireDatabasePasswords(ConfigurableEnvironment environment) {
        environment.setRequiredProperties("spring.datasource.password", "spring.flyway.password");
    }
}
