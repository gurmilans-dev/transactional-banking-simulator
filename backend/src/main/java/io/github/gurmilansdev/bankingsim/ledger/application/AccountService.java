package io.github.gurmilansdev.bankingsim.ledger.application;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

import io.github.gurmilansdev.bankingsim.audit.AuditEvent;
import io.github.gurmilansdev.bankingsim.audit.AuditLog;
import io.github.gurmilansdev.bankingsim.ledger.AccountProduct;
import io.github.gurmilansdev.bankingsim.ledger.AccountSummary;
import io.github.gurmilansdev.bankingsim.ledger.AccountType;
import io.github.gurmilansdev.bankingsim.ledger.LedgerAccountsApi;
import io.github.gurmilansdev.bankingsim.ledger.domain.Account;
import io.github.gurmilansdev.bankingsim.ledger.domain.AccountNumber;
import io.github.gurmilansdev.bankingsim.ledger.domain.LedgerErrors;
import io.github.gurmilansdev.bankingsim.ledger.persistence.AccountRepository;
import io.github.gurmilansdev.bankingsim.ledger.persistence.TransactionLimits;
import io.github.gurmilansdev.bankingsim.shared.Uuids;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Opens and reads accounts. Reads take no lock: MVCC gives a consistent view (domain model §8.3). */
@Service
class AccountService implements LedgerAccountsApi {

    private static final int MAX_CUSTOMER_ACCOUNTS = 5;

    static final int NUMBER_ATTEMPTS = 5;

    private final AccountRepository accounts;

    private final AccountNumbers numbers;

    private final TransactionLimits limits;

    private final LedgerProperties properties;

    private final Clock clock;

    private final AuditLog audit;

    private final TransactionTemplate transaction;

    private final TransactionTemplate readOnly;

    AccountService(AccountRepository accounts, AccountNumbers numbers, TransactionLimits limits,
            LedgerProperties properties, Clock clock, AuditLog audit, PlatformTransactionManager transactionManager) {
        this.accounts = accounts;
        this.numbers = numbers;
        this.limits = limits;
        this.properties = properties;
        this.clock = clock;
        this.audit = audit;
        this.transaction = new TransactionTemplate(transactionManager);
        this.readOnly = new TransactionTemplate(transactionManager);
        this.readOnly.setReadOnly(true);
    }

    @Override
    public AccountSummary openCustomerAccount(UUID ownerUserId, AccountProduct product, String displayName,
            String currency) {
        return customerAccount(ownerUserId, product, displayName, currency, false);
    }

    @Override
    public AccountSummary ensureCustomerAccount(UUID ownerUserId, AccountProduct product, String displayName,
            String currency) {
        return customerAccount(ownerUserId, product, displayName, currency, true);
    }

    @Override
    public AccountSummary openSystemAccount(String systemCode, String displayName, String currency,
            boolean acceptsCustomerTransfers) {
        return systemAccount(systemCode, displayName, currency, acceptsCustomerTransfers, false);
    }

    @Override
    public AccountSummary ensureSystemAccount(String systemCode, String displayName, String currency,
            boolean acceptsCustomerTransfers) {
        return systemAccount(systemCode, displayName, currency, acceptsCustomerTransfers, true);
    }

    private AccountSummary customerAccount(UUID ownerUserId, AccountProduct product, String displayName,
            String currency, boolean reuseExisting) {
        requireEnabled(currency);
        return Objects.requireNonNull(transaction.execute(status -> {
            limits.apply(properties.lockTimeout(), properties.statementTimeout());
            // INV-13 is a rule on a set of rows: counting is safe only if openings of the same user queue
            // up. No row lock helps, the rows do not exist yet (RC-08, write skew).
            limits.lockKey("ledger.customer-accounts:" + ownerUserId);
            List<Account> existing = accounts.findByOwnerUserIdAndTypeOrderByOpenedAtAsc(ownerUserId, AccountType.CUSTOMER);
            if (reuseExisting && !existing.isEmpty()) {
                return summary(existing.getFirst());
            }
            if (existing.size() >= MAX_CUSTOMER_ACCOUNTS) {
                throw LedgerErrors.accountLimitReached();
            }
            Instant now = clock.instant();
            AccountSummary opened = summary(accounts.save(Account.openCustomer(Uuids.v7(now), freeNumber(), ownerUserId,
                    product, displayName, currency, now)));
            audit.record(AuditEvent.success(ownerUserId, "ACCOUNT_OPENED", "ACCOUNT", opened.id())
                    .with(Map.of("product", product.name(), "currency", currency)));
            return opened;
        }));
    }

    private AccountSummary systemAccount(String systemCode, String displayName, String currency,
            boolean acceptsCustomerTransfers, boolean reuseExisting) {
        requireEnabled(currency);
        return Objects.requireNonNull(transaction.execute(status -> {
            limits.apply(properties.lockTimeout(), properties.statementTimeout());
            limits.lockKey("ledger.system-account:" + systemCode);
            Optional<Account> existing = accounts.findBySystemCode(systemCode);
            if (reuseExisting && existing.isPresent()) {
                return summary(existing.get());
            }
            Instant now = clock.instant();
            AccountSummary opened = summary(accounts.save(Account.openSystem(Uuids.v7(now), freeNumber(), systemCode,
                    displayName, currency, acceptsCustomerTransfers, now)));
            audit.record(AuditEvent.success(null, "SYSTEM_ACCOUNT_OPENED", "ACCOUNT", opened.id())
                    .with(Map.of("systemCode", systemCode, "currency", currency)));
            return opened;
        }));
    }

    @Override
    public Optional<AccountSummary> account(UUID accountId) {
        return readOnly.execute(status -> accounts.findById(accountId).map(AccountService::summary));
    }

    @Override
    public Optional<AccountSummary> systemAccount(String systemCode) {
        return readOnly.execute(status -> accounts.findBySystemCode(systemCode).map(AccountService::summary));
    }

    @Override
    public List<AccountSummary> accountsOf(UUID ownerUserId) {
        return readOnly.execute(status -> accounts
                .findByOwnerUserIdAndTypeOrderByOpenedAtAsc(ownerUserId, AccountType.CUSTOMER)
                .stream()
                .map(AccountService::summary)
                .toList());
    }

    /** A random number not in use yet; the unique constraint stays the last defence (RC-10). */
    private AccountNumber freeNumber() {
        for (int attempt = 0; attempt < NUMBER_ATTEMPTS; attempt++) {
            AccountNumber number = numbers.next();
            if (!accounts.existsByAccountNumber(number.value())) {
                return number;
            }
        }
        throw new IllegalStateException("No free account number after " + NUMBER_ATTEMPTS + " attempts");
    }

    private void requireEnabled(String currency) {
        if (!properties.enabledCurrencies().contains(currency)) {
            throw LedgerErrors.unsupportedCurrency(currency);
        }
    }

    static AccountSummary summary(Account account) {
        return new AccountSummary(account.getId(), account.accountNumber(), account.type(), account.product(),
                account.displayName(), account.balance(), account.status(), account.entrySeq(),
                account.ownerUserId(), account.openedAt());
    }
}
