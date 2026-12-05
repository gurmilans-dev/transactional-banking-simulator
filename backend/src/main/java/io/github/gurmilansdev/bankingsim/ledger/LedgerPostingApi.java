package io.github.gurmilansdev.bankingsim.ledger;

import java.time.Instant;

import io.github.gurmilansdev.bankingsim.platform.web.ApplicationException;

/**
 * The only way money moves (INV-01, domain model §6.3): every posting writes one transfer, one
 * DEBIT on the source and one CREDIT on the destination, and updates both balances, atomically.
 *
 * <p>A rejected posting changes nothing. Rejections are {@link ApplicationException}s with the
 * codes of the API specification §7.1, among which {@code ACCOUNT_BUSY} when an account stays
 * locked longer than the lock timeout: the posting can be retried.
 */
public interface LedgerPostingApi {

    /**
     * Posts the command in a transaction. When the caller already has a transaction, the posting
     * joins it, and is committed or rolled back with it.
     */
    PostedTransfer post(PostingCommand command);

    /**
     * Posts a transfer dated in the past, to build a history (domain model §12, DI-29). For the
     * simulator only: an internal possibility of the ledger, not reachable through REST.
     *
     * <p>Allowed only as the next step of an ordered walk on one customer account: that account must
     * have exactly {@code expectedEntrySeq} entries (checked under its lock, so a second or concurrent
     * run finds it further on and gets {@code CONCURRENT_MODIFICATION}), and {@code postedAt} must not
     * precede its latest entry, nor be in the future. The other side must be a system account.
     *
     * @throws IllegalArgumentException if the date is in the future or out of order, or if a transfer
     *         goes to a customer account
     */
    PostedTransfer postHistorical(PostingCommand command, Instant postedAt, long expectedEntrySeq);
}
