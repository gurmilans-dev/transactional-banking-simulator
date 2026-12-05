package io.github.gurmilansdev.bankingsim.ledger.application;

import java.security.SecureRandom;

import io.github.gurmilansdev.bankingsim.ledger.domain.AccountNumber;
import org.springframework.stereotype.Component;

/**
 * Where new account numbers come from: random, so they cannot be guessed in sequence. A separate
 * component so a test can force a collision (RC-10).
 */
@Component
class AccountNumbers {

    private final SecureRandom random = new SecureRandom();

    AccountNumber next() {
        return AccountNumber.random(random);
    }
}
