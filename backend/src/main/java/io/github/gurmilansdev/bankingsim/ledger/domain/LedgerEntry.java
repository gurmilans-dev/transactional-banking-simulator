package io.github.gurmilansdev.bankingsim.ledger.domain;

import java.time.Instant;
import java.util.UUID;

import io.github.gurmilansdev.bankingsim.ledger.EntryDirection;
import io.github.gurmilansdev.bankingsim.shared.Money;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.SequenceGenerator;
import jakarta.persistence.Table;
import org.hibernate.annotations.Immutable;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/**
 * The effect of a transfer on one account (domain model §2.2): direction, amount, position in the
 * account and resulting balance. Created only by {@link Account#debit} and {@link Account#credit}.
 *
 * <p>The association with the transfer tells Hibernate that the transfer must be inserted first:
 * the foreign key from {@code ledger_entry} to {@code transfer} is not deferred.
 */
@Entity
@Immutable
@Table(name = "ledger_entry", schema = "ledger")
public class LedgerEntry {

    // A sequence, not an identity column, so Hibernate can reserve identifiers in blocks of 50.
    @Id
    @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "ledger_entry_id")
    @SequenceGenerator(name = "ledger_entry_id", schema = "ledger", sequenceName = "ledger_entry_id_seq",
            allocationSize = 50)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "transfer_id", nullable = false)
    @SuppressWarnings("UnusedVariable") // Never read by the code: used by Hibernate to order the inserts (above).
    private Transfer transfer;

    @Column(name = "account_id", nullable = false)
    private UUID accountId;

    @Column(name = "account_seq", nullable = false)
    private long accountSeq;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 6)
    private EntryDirection direction;

    @Column(name = "amount_minor", nullable = false)
    private long amountMinor;

    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(nullable = false, length = 3)
    private String currency;

    @Column(name = "balance_after_minor", nullable = false)
    private long balanceAfterMinor;

    @Column(name = "posted_at", nullable = false)
    private Instant postedAt;

    protected LedgerEntry() {
        // for JPA
    }

    LedgerEntry(Transfer transfer, UUID accountId, long accountSeq, EntryDirection direction, Money amount,
            long balanceAfterMinor, Instant postedAt) {
        this.transfer = transfer;
        this.accountId = accountId;
        this.accountSeq = accountSeq;
        this.direction = direction;
        this.amountMinor = amount.amountMinor();
        this.currency = amount.currencyCode();
        this.balanceAfterMinor = balanceAfterMinor;
        this.postedAt = postedAt;
    }

    public Long id() {
        return id;
    }

    public UUID accountId() {
        return accountId;
    }

    public long accountSeq() {
        return accountSeq;
    }

    public EntryDirection direction() {
        return direction;
    }

    public Money amount() {
        return Money.of(amountMinor, currency);
    }

    public Money balanceAfter() {
        return Money.of(balanceAfterMinor, currency);
    }
}
