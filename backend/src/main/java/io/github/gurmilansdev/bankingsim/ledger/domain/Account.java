package io.github.gurmilansdev.bankingsim.ledger.domain;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

import io.github.gurmilansdev.bankingsim.ledger.AccountProduct;
import io.github.gurmilansdev.bankingsim.ledger.AccountStatus;
import io.github.gurmilansdev.bankingsim.ledger.AccountType;
import io.github.gurmilansdev.bankingsim.ledger.EntryDirection;
import io.github.gurmilansdev.bankingsim.shared.Money;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.PostLoad;
import jakarta.persistence.PostPersist;
import jakarta.persistence.Table;
import jakarta.persistence.Transient;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Persistable;

/**
 * An account (domain model §2.2): the only place where a balance changes, through {@link #debit}
 * and {@link #credit}, which enforce the invariants and produce the ledger entry.
 *
 * <p>Only balance, entry sequence, status and closing time are updatable (INV-19). Every other
 * column is {@code updatable = false}: without it Hibernate would include them in each UPDATE, and
 * the column privileges of the database would reject the statement. It is also what makes them safe
 * to read without a lock (domain model §6.3).
 */
@Entity
@Table(name = "account", schema = "ledger")
public class Account implements Persistable<UUID> {

    @Id
    private UUID id;

    @Column(name = "account_number", nullable = false, updatable = false, length = 16)
    private String accountNumber;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, updatable = false, length = 16)
    private AccountType type;

    @Column(name = "owner_user_id", updatable = false)
    private @Nullable UUID ownerUserId;

    @Column(name = "system_code", updatable = false, length = 64)
    private @Nullable String systemCode;

    @Enumerated(EnumType.STRING)
    @Column(updatable = false, length = 16)
    private @Nullable AccountProduct product;

    @Column(name = "display_name", nullable = false, updatable = false, length = 120)
    private String displayName;

    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(nullable = false, updatable = false, length = 3)
    private String currency;

    @Column(name = "accepts_customer_transfers", nullable = false, updatable = false)
    private boolean acceptsCustomerTransfers;

    @Column(name = "balance_minor", nullable = false)
    private long balanceMinor;

    @Column(name = "min_balance_minor", updatable = false)
    private @Nullable Long minBalanceMinor;

    @Column(name = "entry_seq", nullable = false)
    private long entrySeq;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private AccountStatus status;

    @Column(name = "opened_at", nullable = false, updatable = false)
    private Instant openedAt;

    @Column(name = "closed_at")
    private @Nullable Instant closedAt;

    @Transient
    private boolean isNew;

    protected Account() {
        // for JPA
    }

    private Account(UUID id, AccountNumber number, AccountType type, @Nullable UUID ownerUserId,
            @Nullable String systemCode, @Nullable AccountProduct product, String displayName, String currency,
            boolean acceptsCustomerTransfers, @Nullable Long minBalanceMinor, Instant openedAt) {
        this.id = id;
        this.accountNumber = number.value();
        this.type = type;
        this.ownerUserId = ownerUserId;
        this.systemCode = systemCode;
        this.product = product;
        this.displayName = displayName;
        this.currency = currency;
        this.acceptsCustomerTransfers = acceptsCustomerTransfers;
        this.minBalanceMinor = minBalanceMinor;
        this.status = AccountStatus.ACTIVE;
        this.openedAt = openedAt;
        this.isNew = true;
    }

    /** A customer account: an owner, a minimum balance of zero, and open to transfers from customers. */
    public static Account openCustomer(UUID id, AccountNumber number, UUID ownerUserId, AccountProduct product,
            String displayName, String currency, Instant openedAt) {
        return new Account(id, number, AccountType.CUSTOMER, Objects.requireNonNull(ownerUserId), null,
                Objects.requireNonNull(product), displayName, currency, true, 0L, openedAt);
    }

    /** A system account: a code, no owner and no minimum balance. */
    public static Account openSystem(UUID id, AccountNumber number, String systemCode, String displayName,
            String currency, boolean acceptsCustomerTransfers, Instant openedAt) {
        return new Account(id, number, AccountType.SYSTEM, null, Objects.requireNonNull(systemCode), null,
                displayName, currency, acceptsCustomerTransfers, null, openedAt);
    }

    /**
     * Takes the amount out of this account: the entry that records it, with the next sequence number
     * and the resulting balance. Must be called with the account locked.
     *
     * @throws io.github.gurmilansdev.bankingsim.platform.web.ApplicationException {@code INSUFFICIENT_FUNDS} if the
     *         balance would go below the minimum, {@code ACCOUNT_NOT_ACTIVE} if the account is closed
     */
    public LedgerEntry debit(Transfer transfer, Money amount, Instant postedAt) {
        requireOpenIn(amount);
        long newBalance = Math.subtractExact(balanceMinor, amount.amountMinor());
        if (minBalanceMinor != null && newBalance < minBalanceMinor) {
            throw LedgerErrors.insufficientFunds();
        }
        return record(transfer, EntryDirection.DEBIT, amount, newBalance, postedAt);
    }

    /** Adds the amount to this account. Must be called with the account locked. */
    public LedgerEntry credit(Transfer transfer, Money amount, Instant postedAt) {
        requireOpenIn(amount);
        return record(transfer, EntryDirection.CREDIT, amount, Math.addExact(balanceMinor, amount.amountMinor()),
                postedAt);
    }

    public boolean canDebit(Money amount) {
        return minBalanceMinor == null || balanceMinor - amount.amountMinor() >= minBalanceMinor;
    }

    private void requireOpenIn(Money amount) {
        if (status == AccountStatus.CLOSED) {
            throw LedgerErrors.accountNotActive();
        }
        if (!currency.equals(amount.currencyCode())) {
            throw LedgerErrors.currencyMismatch();
        }
    }

    private LedgerEntry record(Transfer transfer, EntryDirection direction, Money amount, long newBalance,
            Instant postedAt) {
        balanceMinor = newBalance;
        entrySeq = Math.incrementExact(entrySeq);
        return new LedgerEntry(transfer, id, entrySeq, direction, amount, newBalance, postedAt);
    }

    @PostLoad
    @PostPersist
    void markNotNew() {
        isNew = false;
    }

    @Override
    public UUID getId() {
        return id;
    }

    /** Persistable: the identifier is assigned by the application, so Spring Data asks the entity. */
    @Override
    public boolean isNew() {
        return isNew;
    }

    public String accountNumber() {
        return accountNumber;
    }

    public AccountType type() {
        return type;
    }

    public @Nullable UUID ownerUserId() {
        return ownerUserId;
    }

    public @Nullable String systemCode() {
        return systemCode;
    }

    public @Nullable AccountProduct product() {
        return product;
    }

    public String displayName() {
        return displayName;
    }

    public String currency() {
        return currency;
    }

    public boolean acceptsCustomerTransfers() {
        return acceptsCustomerTransfers;
    }

    public Money balance() {
        return Money.of(balanceMinor, currency);
    }

    public long entrySeq() {
        return entrySeq;
    }

    public AccountStatus status() {
        return status;
    }

    public Instant openedAt() {
        return openedAt;
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof Account account && id.equals(account.id);
    }

    @Override
    public int hashCode() {
        return id.hashCode();
    }
}
