package io.github.gurmilansdev.bankingsim.platform.web;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import java.util.Currency;

import io.github.gurmilansdev.bankingsim.shared.Money;
import jakarta.validation.Constraint;
import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;
import jakarta.validation.Payload;
import jakarta.validation.constraints.NotNull;

/**
 * The {@code Money} type of the API (specification §10.1): {@code {"amount": "125.50", "currency":
 * "EUR"}}, the amount always a decimal string, never a JSON number.
 */
@MoneyJson.ValidAmount
public record MoneyJson(@NotNull String amount, @NotNull String currency) {

    public static MoneyJson of(Money money) {
        return new MoneyJson(money.toDecimalString(), money.currencyCode());
    }

    /** Only after validation: a valid amount in an ISO 4217 currency. */
    public Money toMoney() {
        return Money.parse(amount, currency);
    }

    /**
     * A known ISO 4217 currency, and a plain decimal amount with no more decimals than the currency
     * allows: {@code "10.005"} in euro is rejected, never rounded (specification §4).
     */
    @Documented
    @Target(ElementType.TYPE)
    @Retention(RetentionPolicy.RUNTIME)
    @Constraint(validatedBy = AmountValidator.class)
    public @interface ValidAmount {

        String message() default "Not a valid amount for the currency.";

        Class<?>[] groups() default {};

        Class<? extends Payload>[] payload() default {};
    }

    public static final class AmountValidator implements ConstraintValidator<ValidAmount, MoneyJson> {

        @Override
        public boolean isValid(MoneyJson money, ConstraintValidatorContext context) {
            if (money == null || money.amount() == null || money.currency() == null) {
                return true; // @NotNull reports the missing fields
            }
            if (!money.currency().matches("[A-Z]{3}") || !isKnown(money.currency())) {
                return violation(context, "currency", "Not an ISO 4217 currency code.");
            }
            try {
                money.toMoney();
                return true;
            }
            catch (IllegalArgumentException ex) {
                // A fixed message: the validator interprets templates, so user input must never be one.
                int decimals = Currency.getInstance(money.currency()).getDefaultFractionDigits();
                return violation(context, "amount",
                        "Must be a plain decimal amount with at most " + decimals + " decimal places.");
            }
        }

        private static boolean isKnown(String code) {
            try {
                Currency.getInstance(code);
                return true;
            }
            catch (IllegalArgumentException ex) {
                return false;
            }
        }

        private static boolean violation(ConstraintValidatorContext context, String field, String message) {
            context.disableDefaultConstraintViolation();
            context.buildConstraintViolationWithTemplate(message).addPropertyNode(field).addConstraintViolation();
            return false;
        }
    }
}
