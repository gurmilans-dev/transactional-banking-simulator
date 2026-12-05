package io.github.gurmilansdev.bankingsim;

import static org.assertj.core.api.Assertions.assertThatNoException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.springframework.core.env.MissingRequiredPropertiesException;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.util.PlaceholderResolutionException;

/**
 * Unit test, no Spring context: the database passwords must resolve before the application starts.
 *
 * <p>{@link MockEnvironment} holds only the properties each test puts in it, so the outcome does
 * not depend on the environment variables of the machine running the build.
 */
class BankingSimulatorApplicationTest {

    @Test
    void acceptsAnEnvironmentWhereBothPasswordsResolve() {
        MockEnvironment environment = new MockEnvironment()
                // As in application.yml: the passwords are placeholders, resolved from other properties.
                .withProperty("spring.datasource.password", "${BANKINGSIM_DB_APP_PASSWORD}")
                .withProperty("spring.flyway.password", "${BANKINGSIM_DB_OWNER_PASSWORD}")
                .withProperty("BANKINGSIM_DB_APP_PASSWORD", "app-secret")
                .withProperty("BANKINGSIM_DB_OWNER_PASSWORD", "owner-secret");

        BankingSimulatorApplication.requireDatabasePasswords(environment);

        assertThatNoException().isThrownBy(environment::validateRequiredProperties);
    }

    @Test
    void namesEveryMissingPassword() {
        MockEnvironment environment = new MockEnvironment();

        BankingSimulatorApplication.requireDatabasePasswords(environment);

        assertThatThrownBy(environment::validateRequiredProperties)
                .isInstanceOf(MissingRequiredPropertiesException.class)
                .hasMessageContaining("spring.datasource.password")
                .hasMessageContaining("spring.flyway.password");
    }

    @Test
    void namesThePlaceholderThatCannotBeResolved() {
        // The real failure: application.yml refers to an environment variable that is not set.
        MockEnvironment environment = new MockEnvironment()
                .withProperty("spring.datasource.password", "${BANKINGSIM_DB_APP_PASSWORD}")
                .withProperty("spring.flyway.password", "owner-secret");

        BankingSimulatorApplication.requireDatabasePasswords(environment);

        assertThatThrownBy(environment::validateRequiredProperties)
                .isInstanceOf(PlaceholderResolutionException.class)
                .hasMessageContaining("BANKINGSIM_DB_APP_PASSWORD");
    }
}
