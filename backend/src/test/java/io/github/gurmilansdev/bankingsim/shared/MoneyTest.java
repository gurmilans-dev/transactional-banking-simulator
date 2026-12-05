package io.github.gurmilansdev.bankingsim.shared;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class MoneyTest {

    @ParameterizedTest
    @CsvSource({ "125.50, 12550", "0.01, 1", "10, 1000", "10.5, 1050", "1000000.00, 100000000" })
    void parsesAPlainDecimalIntoMinorUnits(String text, long minor) {
        assertThat(Money.parse(text, "EUR")).isEqualTo(Money.of(minor, "EUR"));
    }

    @Test
    void neverRoundsAnAmountWithTooManyDecimals() {
        assertThatThrownBy(() -> Money.parse("10.005", "EUR"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("at most 2 decimal places");
    }

    @ParameterizedTest
    @ValueSource(strings = { "-1.00", "+1.00", "1e3", "1,000.00", "1.000,00", " 1.00", ".50", "1.", "" })
    void rejectsAnythingButAPlainDecimal(String text) {
        assertThatThrownBy(() -> Money.parse(text, "EUR")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void addsAndSubtractsOnlyTheSameCurrency() {
        Money ten = Money.of(1000, "EUR");

        assertThat(ten.plus(Money.of(250, "EUR"))).isEqualTo(Money.of(1250, "EUR"));
        assertThat(ten.minus(Money.of(1500, "EUR"))).isEqualTo(Money.of(-500, "EUR"));
        assertThatThrownBy(() -> ten.plus(Money.of(1, "USD"))).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void detectsOverflowInsteadOfWrappingAround() {
        Money largest = Money.of(Long.MAX_VALUE, "EUR");

        assertThatThrownBy(() -> largest.plus(Money.of(1, "EUR"))).isInstanceOf(ArithmeticException.class);
    }

    @Test
    void writesTheDecimalsOfTheCurrency() {
        assertThat(Money.of(12550, "EUR").toDecimalString()).isEqualTo("125.50");
        assertThat(Money.of(5, "EUR").toDecimalString()).isEqualTo("0.05");
        assertThat(Money.of(-5000, "EUR").toDecimalString()).isEqualTo("-50.00");
    }
}
