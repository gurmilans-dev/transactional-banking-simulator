package io.github.gurmilansdev.bankingsim.ledger;

import java.time.Instant;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

/**
 * A ledger entry as another module may read it: what it did to which account, in which transfer,
 * and who owns the two sides. The same facts a {@link TransferPosted} event carries, one entry at a
 * time, for whoever rebuilds from the ledger what it normally derives from the events (DI-27).
 *
 * @param ownerUserId the owner of the entry's account; null for a system account
 * @param counterpartyOwnerUserId the owner of the account on the other side of the transfer
 * @param direction {@code DEBIT} or {@code CREDIT}
 */
public record PostedEntry(long entryId, UUID accountId, @Nullable UUID ownerUserId,
        @Nullable UUID counterpartyOwnerUserId, UUID transferId, String transferType, String direction, long amountMinor,
        String currency, @Nullable String category, @Nullable UUID reversesTransferId, Instant postedAt) {
}
