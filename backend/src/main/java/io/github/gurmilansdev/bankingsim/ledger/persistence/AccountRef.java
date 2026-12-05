package io.github.gurmilansdev.bankingsim.ledger.persistence;

import java.util.UUID;

import io.github.gurmilansdev.bankingsim.ledger.AccountType;
import org.jspecify.annotations.Nullable;

/**
 * A projection of the immutable columns of an account (domain model §6.3, step 3): read before the
 * lock without putting an {@code Account} entity in the persistence context, which would make the
 * locking query return that stale instance instead of the current balance (RC-03).
 */
public record AccountRef(UUID id, String accountNumber, AccountType type, @Nullable UUID ownerUserId,
        String currency, boolean acceptsCustomerTransfers) {
}
