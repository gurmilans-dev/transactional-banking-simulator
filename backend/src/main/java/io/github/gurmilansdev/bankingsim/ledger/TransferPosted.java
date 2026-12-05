package io.github.gurmilansdev.bankingsim.ledger;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

/**
 * The event "a transfer was posted", version 1 (DI-22). Published through the outbox in the
 * transaction of the posting: it exists if and only if the transfer does (INV-17).
 *
 * <p>This record <strong>is</strong> the contract with the consumers, and a test pins its JSON. Within
 * version 1 only compatible additions are allowed (a new optional field); an incompatible change is a
 * new version published alongside. Consumers ignore the fields they do not know.
 *
 * <p>It carries identifiers and amounts, no names: who an owner is belongs to the identity module.
 *
 * @param type the kind of transfer: {@code TRANSFER}, {@code DEPOSIT}, {@code WITHDRAWAL}, {@code REVERSAL}
 * @param source the debited account; its owner is null for a system account
 * @param destination the credited account
 * @param amountMinor the amount in minor units of the currency, always positive
 * @param reversesTransferId for a reversal, the transfer it reverses
 * @param initiatedByUserId who ordered it; null for a system action
 * @param entries the two ledger entries of the transfer
 */
public record TransferPosted(UUID transferId, String type, Party source, Party destination, long amountMinor,
        String currency, @Nullable String category, @Nullable String description, @Nullable UUID reversesTransferId,
        Instant postedAt, String channel, @Nullable UUID initiatedByUserId, List<Entry> entries) {

    public static final String EVENT_TYPE = "TransferPosted";

    public static final int SCHEMA_VERSION = 1;

    public static final String AGGREGATE_TYPE = "TRANSFER";

    public record Party(UUID accountId, @Nullable UUID ownerUserId) {
    }

    /**
     * One of the entries of the transfer.
     *
     * @param entryId the identifier of the ledger entry, unique in the ledger
     * @param direction {@code DEBIT} or {@code CREDIT}
     * @param accountSeq the number of the entry on its account: 1, 2, 3…
     */
    public record Entry(long entryId, UUID accountId, String direction, long accountSeq) {
    }
}
