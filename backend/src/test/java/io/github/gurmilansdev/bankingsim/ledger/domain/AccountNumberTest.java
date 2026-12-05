package io.github.gurmilansdev.bankingsim.ledger.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Random;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class AccountNumberTest {

    @Test
    void computesTheMod97CheckDigits() {
        // The WORLD account of migration V2.
        assertThat(AccountNumber.ofSerial("000000000001").value()).isEqualTo("FB97000000000001");
    }

    @Test
    void everyGeneratedNumberIsValid() {
        Random random = new Random(42);
        for (int i = 0; i < 1_000; i++) {
            AccountNumber number = AccountNumber.random(random);
            assertThat(AccountNumber.isValid(number.value())).as(number.value()).isTrue();
        }
    }

    @Test
    void parsingIgnoresSpaces() {
        assertThat(AccountNumber.parse("FB97 0000 0000 0001")).hasValue(new AccountNumber("FB97000000000001"));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "FB97000000000002", // one digit mistyped
            "FB79000000000001", // check digits swapped
            "IT97000000000001", // another prefix
            "FB9700000000001", // too short
            "FB97A00000000001", // a letter in the digits
            "" })
    void recognisesATypingErrorWithoutAnyQuery(String input) {
        assertThat(AccountNumber.parse(input)).isEmpty();
        assertThatThrownBy(() -> new AccountNumber(input)).isInstanceOf(IllegalArgumentException.class);
    }
}
