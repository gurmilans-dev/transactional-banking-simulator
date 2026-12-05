package io.github.gurmilansdev.bankingsim.simulation.internal;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * The demo users have a published password: with it, the application refuses to listen anywhere but
 * on this machine.
 */
class DemoSeedExposureTest {

    @ParameterizedTest
    @ValueSource(strings = { "127.0.0.1", "::1", "localhost", "127.0.0.2" })
    void thePublishedPasswordIsAcceptedOnALoopbackAddress(String address) {
        assertThatCode(() -> DemoSeed.requireLoopbackForThePublicPassword(address, DemoSeed.PUBLIC_DEMO_PASSWORD))
                .doesNotThrowAnyException();
    }

    @ParameterizedTest
    // Empty: no server.address, so the server listens on every interface.
    @ValueSource(strings = { "", "0.0.0.0", "::", "192.0.2.10" })
    void thePublishedPasswordIsRefusedOnAnyOtherAddress(String address) {
        assertThatThrownBy(() -> DemoSeed.requireLoopbackForThePublicPassword(address, DemoSeed.PUBLIC_DEMO_PASSWORD))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("loopback")
                .hasMessageContaining("BANKINGSIM_DEMO_PASSWORD");
    }

    @ParameterizedTest
    @ValueSource(strings = { "", "0.0.0.0", "192.0.2.10" })
    void aReplacedPasswordIsTheOperatorsDecision(String address) {
        assertThatCode(() -> DemoSeed.requireLoopbackForThePublicPassword(address, "a-password-set-on-purpose"))
                .doesNotThrowAnyException();
    }
}
