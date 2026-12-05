package io.github.gurmilansdev.bankingsim.ledger;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Opening and reading accounts. Balances change only through {@link LedgerPostingApi}. */
public interface LedgerAccountsApi {

    /**
     * Opens a customer account with balance and minimum balance zero. A user has at most five
     * customer accounts (INV-13): {@code ACCOUNT_LIMIT_REACHED} otherwise.
     */
    AccountSummary openCustomerAccount(UUID ownerUserId, AccountProduct product, String displayName, String currency);

    /** Opens a system account, such as a fictitious counterparty: no owner, no minimum balance. */
    AccountSummary openSystemAccount(String systemCode, String displayName, String currency,
            boolean acceptsCustomerTransfers);

    /**
     * The oldest customer account of the user, or a new one if the user has none. Idempotent by
     * owner: concurrent calls for the same user queue on an advisory lock and open one account.
     */
    AccountSummary ensureCustomerAccount(UUID ownerUserId, AccountProduct product, String displayName, String currency);

    /**
     * The system account with this code, or a new one. Idempotent by code: concurrent calls queue on
     * an advisory lock, and the unique constraint on the code remains the last defence.
     */
    AccountSummary ensureSystemAccount(String systemCode, String displayName, String currency,
            boolean acceptsCustomerTransfers);

    Optional<AccountSummary> account(UUID accountId);

    /** A system account by its code, such as {@code WORLD} or {@code CP:employer}. */
    Optional<AccountSummary> systemAccount(String systemCode);

    /** The customer accounts of a user, oldest first. */
    List<AccountSummary> accountsOf(UUID ownerUserId);
}
