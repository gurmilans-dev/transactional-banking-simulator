package io.github.gurmilansdev.bankingsim.ledger.domain;

import java.util.Optional;
import java.util.random.RandomGenerator;
import java.util.regex.Pattern;

/**
 * An account number of the simulator (domain model §4.6): {@code FB}, two check digits, twelve digits.
 * The check digits use the mod 97 algorithm of IBANs (ISO 7064), so a typing error is recognised
 * before any query; {@code FB} is not a country code, so the number cannot pass for a real IBAN.
 */
public record AccountNumber(String value) {

    private static final Pattern FORMAT = Pattern.compile("FB\\d{14}");

    public AccountNumber {
        if (value == null || !isValid(value)) {
            throw new IllegalArgumentException("Not a valid account number: " + value);
        }
    }

    /** Parses user input, ignoring spaces (API specification §4); empty if the number is not valid. */
    public static Optional<AccountNumber> parse(String input) {
        if (input == null) {
            return Optional.empty();
        }
        String compact = input.replace(" ", "");
        return isValid(compact) ? Optional.of(new AccountNumber(compact)) : Optional.empty();
    }

    /** The number with these twelve digits and the check digits they require. */
    public static AccountNumber ofSerial(String twelveDigits) {
        if (!twelveDigits.matches("\\d{12}")) {
            throw new IllegalArgumentException("Twelve digits expected: " + twelveDigits);
        }
        int checkDigits = 98 - mod97(twelveDigits + "FB00");
        return new AccountNumber("FB%02d%s".formatted(checkDigits, twelveDigits));
    }

    public static AccountNumber random(RandomGenerator random) {
        return ofSerial("%012d".formatted(random.nextLong(1_000_000_000_000L)));
    }

    static boolean isValid(String candidate) {
        // As for IBANs: move the first four characters to the end, then the remainder must be 1.
        return FORMAT.matcher(candidate).matches() && mod97(candidate.substring(4) + candidate.substring(0, 4)) == 1;
    }

    /** The remainder modulo 97 of the number whose digits are these, letters counting as 10 to 35. */
    private static int mod97(String text) {
        int remainder = 0;
        for (int i = 0; i < text.length(); i++) {
            char character = text.charAt(i);
            String digits = Character.isLetter(character) ? Integer.toString(character - 'A' + 10) : String.valueOf(character);
            for (int j = 0; j < digits.length(); j++) {
                remainder = (remainder * 10 + (digits.charAt(j) - '0')) % 97;
            }
        }
        return remainder;
    }

    @Override
    public String toString() {
        return value;
    }
}
