package io.github.gurmilansdev.bankingsim.ledger;

import java.time.Instant;
import java.util.UUID;

import io.github.gurmilansdev.bankingsim.shared.Money;
import org.jspecify.annotations.Nullable;

/** A transfer the ledger has posted: an accomplished, immutable fact. */
public record PostedTransfer(UUID id, TransferType type, UUID sourceAccountId, UUID destinationAccountId,
        Money amount, @Nullable String description, @Nullable String category, Instant postedAt) {
}
