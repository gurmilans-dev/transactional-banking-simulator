package io.github.gurmilansdev.bankingsim.shared;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Currency;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * An amount of money in the minor units of its currency (cents for the euro): the only type the
 * code uses for money (domain model §5, ADR-0004). No floating point anywhere, sums only between
 * amounts of the same currency, overflow detected, no rounding when parsing.
 */
public record Money(long amountMinor, Currency currency) {

    // API specification §4: digits, an optional dot and decimals; no sign, exponent or separators.
    private static final Pattern DECIMAL = Pattern.compile("\\d{1,18}(\\.\\d{1,18})?");

    public Money {
        Objects.requireNonNull(currency, "currency");
    }

    public static Money of(long amountMinor, String currencyCode) {
        return new Money(amountMinor, Currency.getInstance(currencyCode));
    }

    /**
     * Parses a decimal string such as {@code "125.50"}. Rejects, never rounds, an amount with more
     * decimals than the currency allows ({@code "10.005"} in euro).
     *
     * @throws IllegalArgumentException if the text is not a plain decimal or has too many decimals
     */
    public static Money parse(String amount, String currencyCode) {
        Currency currency = Currency.getInstance(currencyCode);
        if (amount == null || !DECIMAL.matcher(amount).matches()) {
            throw new IllegalArgumentException("Not a plain decimal amount: " + amount);
        }
        try {
            BigDecimal minor = new BigDecimal(amount)
                    .movePointRight(currency.getDefaultFractionDigits())
                    .setScale(0, RoundingMode.UNNECESSARY);
            return new Money(minor.longValueExact(), currency);
        }
        catch (ArithmeticException ex) {
            throw new IllegalArgumentException(
                    "%s allows at most %d decimal places".formatted(currencyCode, currency.getDefaultFractionDigits()), ex);
        }
    }

    public Money plus(Money other) {
        requireSameCurrency(other);
        return new Money(Math.addExact(amountMinor, other.amountMinor), currency);
    }

    public Money minus(Money other) {
        requireSameCurrency(other);
        return new Money(Math.subtractExact(amountMinor, other.amountMinor), currency);
    }

    public boolean isPositive() {
        return amountMinor > 0;
    }

    public String currencyCode() {
        return currency.getCurrencyCode();
    }

    /** The amount as the API writes it: {@code "125.50"}, always with the currency's decimals. */
    public String toDecimalString() {
        return BigDecimal.valueOf(amountMinor, currency.getDefaultFractionDigits()).toPlainString();
    }

    @Override
    public String toString() {
        return toDecimalString() + " " + currencyCode();
    }

    private void requireSameCurrency(Money other) {
        if (!currency.equals(other.currency)) {
            throw new IllegalArgumentException("Currency mismatch: " + currency + " and " + other.currency);
        }
    }
}
