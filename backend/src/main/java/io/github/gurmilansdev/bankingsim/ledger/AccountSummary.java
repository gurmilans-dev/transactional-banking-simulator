package io.github.gurmilansdev.bankingsim.ledger;

import java.time.Instant;
import java.util.UUID;

import io.github.gurmilansdev.bankingsim.shared.Money;
import org.jspecify.annotations.Nullable;

/** What other modules may know about an account: a read-only snapshot. */
public record AccountSummary(UUID id, String accountNumber, AccountType type, @Nullable AccountProduct product,
        String displayName, Money balance, AccountStatus status, long entrySeq, @Nullable UUID ownerUserId,
        Instant openedAt) {
}
